package ps.reso.instaeclipse.utils.crash;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.utils.hooks.HookGuardPolicy;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * File-backed wiring for {@link HookGuardPolicy} at startup-segment scope.
 *
 * <p>The segment that matters is the DexKit init + feature-hook sweep: a native abort inside
 * {@code DexKitBridge.create()} or a DexKit query kills the process with no Java stack, so the
 * only signal left behind is the persisted in-flight marker this class writes before the
 * segment starts and clears when it completes. On the next start a leftover marker strikes
 * the segment (2 strikes pause it, 3 consecutive early deaths open core-only safe mode);
 * a leftover marker after a user kill / low-memory exit is not counted, because the previous
 * process did not crash.
 *
 * <p>State lives in Instagram's files dir ({@code instaeclipse/hook_guard.txt} +
 * {@code instaeclipse/hook_inflight.txt}), keyed by Instagram versionCode + module build inside
 * the policy. Every failure here is swallowed: the guard must never become a startup risk
 * of its own. Java crashes are reported through {@link #onJavaCrash} from
 * {@link CrashReporter}; there is no second crash pipeline.
 */
public final class StartupGuard {

    private static final String DIR = "instaeclipse";
    private static final String STATE_FILE = "hook_guard.txt";
    private static final String INFLIGHT_FILE = "hook_inflight.txt";

    private static volatile HookGuardPolicy policy = new HookGuardPolicy();
    private static volatile File dir;
    private static volatile boolean initialized;
    private static volatile String activeSegment = "";
    private static long startNanos;

    private StartupGuard() { }

    /**
     * Load persisted state once per process, before any DexKit work. {@code buildKey} is
     * Instagram versionCode + module build; a change clears all strikes/quarantine.
     * A leftover in-flight marker from a crashed previous process is struck here, unless
     * the system reported a non-crash exit (user swipe, force-stop, low memory) for it.
     */
    public static synchronized void init(Context context, String buildKey) {
        if (initialized || context == null) return;
        startNanos = System.nanoTime();
        try {
            File d = new File(context.getFilesDir(), DIR);
            if (!d.isDirectory() && !d.mkdirs()) return;
            dir = d;
            HookGuardPolicy p = HookGuardPolicy.parse(read(new File(d, STATE_FILE)));
            String inflight = read(new File(d, INFLIGHT_FILE)).trim();
            if (!inflight.isEmpty()) {
                String exit = lastExitReason(context);
                if (exit == null || HookGuardPolicy.isCrashExit(exit)) {
                    p.beginInstall(inflight); // replayed into onProcessStart below
                } else {
                    ModuleLog.line("(InstaEclipse | StartupGuard): previous process ended (" + exit
                            + ") during " + inflight + "; not counted as a crash");
                }
            }
            p.onProcessStart(buildKey);
            policy = p;
            write(new File(d, INFLIGHT_FILE), "");
            persist();
            initialized = true;
            if (p.isSafeMode()) ModuleLog.line("(InstaEclipse | StartupGuard): safe mode is on, only core hooks install");
            for (String q : p.describe()) ModuleLog.line("(InstaEclipse | StartupGuard): " + q);
            try {
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    policy.onSurvivedEarlyWindow();
                    persist();
                }, HookGuardPolicy.EARLY_WINDOW_MS);
            } catch (Throwable ignored) {
                // No main looper here: the early-crash count simply is not forgiven early.
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | StartupGuard): init failed: " + t);
        }
    }

    /** Mark a startup segment in-flight on disk before it runs. */
    public static void beginSegment(String name) {
        activeSegment = name == null ? "" : name;
        policy.beginInstall(activeSegment);
        File d = dir;
        if (d != null && !activeSegment.isEmpty()) write(new File(d, INFLIGHT_FILE), activeSegment);
    }

    /** Clear the in-flight marker; only the segment that set it may clear it. */
    public static void endSegment(String name) {
        if (name != null && name.equals(activeSegment)) activeSegment = "";
        policy.endInstall(name);
        File d = dir;
        if (d != null) write(new File(d, INFLIGHT_FILE), "");
    }

    /**
     * From {@link CrashReporter}: blame the active segment if one is running, else the first
     * {@code mods} frame in the stack. Persists before the process dies.
     */
    public static void onJavaCrash(Throwable error) {
        if (!initialized || error == null) return;
        try {
            long uptimeMs = startNanos == 0L ? -1L : (System.nanoTime() - startNanos) / 1_000_000L;
            String blamed;
            String segment = activeSegment;
            if (!segment.isEmpty()) {
                blamed = policy.onCrashInSegment(segment, uptimeMs);
            } else {
                List<String> classes = new ArrayList<>();
                for (Throwable t = error; t != null && classes.size() < 400; t = t.getCause()) {
                    for (StackTraceElement e : t.getStackTrace()) classes.add(e.getClassName());
                    if (t.getCause() == t) break;
                }
                blamed = policy.onCrash(classes, uptimeMs);
            }
            if (blamed != null) ModuleLog.line("(InstaEclipse | StartupGuard): crash blamed on " + blamed);
            persist();
        } catch (Throwable ignored) { }
    }

    public static boolean isSafeMode() { return initialized && policy.isSafeMode(); }

    /** True when the segment is quarantined (2 strikes) or safe mode is on. */
    public static boolean isSegmentSkipped(String name) {
        return initialized && policy.shouldSkip(name, false);
    }

    public static String skipReason(String name) {
        return initialized ? policy.skipReason(name) : "";
    }

    /** Human-readable guard state for the diagnostics report. */
    public static List<String> describe() {
        return initialized ? policy.describe() : List.of();
    }

    /** True when something is paused right now (safe mode or a quarantined segment). */
    public static boolean hasPausedWork() {
        return initialized && !policy.describe().isEmpty();
    }

    /**
     * User-initiated reset from the in-Instagram menu: clears every strike, quarantine
     * and safe mode for the current build and persists that, so the next start retries
     * the paused work. Runs in this process - the menu is reachable in safe mode
     * because the lifecycle hooks install before the guard is ever consulted.
     */
    public static synchronized void resetAll() {
        try {
            policy.resetAll();
            activeSegment = "";
            File d = dir;
            if (d != null) write(new File(d, INFLIGHT_FILE), "");
            persist();
            ModuleLog.line("(InstaEclipse | StartupGuard): user reset all pauses (strikes, quarantine, safe mode)");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | StartupGuard): reset failed: " + t);
        }
    }

    /** Why this package's previous process ended (API 30+), e.g. "crash-native" or "user"; null if unknown. */
    private static String lastExitReason(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 30) return null;
        try {
            android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
            List<android.app.ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 1);
            if (list == null || list.isEmpty()) return null;
            return HookGuardPolicy.exitName(list.get(0).getReason());
        } catch (Throwable t) {
            return null;
        }
    }

    private static void persist() {
        File d = dir;
        if (d != null) write(new File(d, STATE_FILE), policy.serialize());
    }

    private static String read(File f) {
        if (!f.isFile()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 256 * 1024)];
            int n = in.read(buf);
            return n <= 0 ? "" : new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static void write(File f, String text) {
        try (FileOutputStream out = new FileOutputStream(f, false)) {
            // No fsync: a crashed process does not lose page-cache writes, and fsyncing
            // the marker on the startup path would cost more than it protects.
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) { }
    }
}
