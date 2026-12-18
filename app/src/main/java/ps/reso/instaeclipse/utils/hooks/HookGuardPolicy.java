package ps.reso.instaeclipse.utils.hooks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Crash-guard state for hook loading. This class has no Android dependencies, so it can be unit-tested.
 *
 * <ul>
 *   <li><b>In-flight marker.</b> The loader records the hook it is about to install. If the
 *       process dies before the install returns (a native crash inside the hook framework, say),
 *       the marker is still there on the next start, and that hook gets a strike.</li>
 *   <li><b>Crash attribution.</b> A Java crash whose stack goes through one of our {@code mods}
 *       classes gives that class a strike.</li>
 *   <li><b>Quarantine.</b> {@link #STRIKES_TO_QUARANTINE} strikes in a row quarantine the hook. It
 *       is skipped until Instagram or the module changes, or until the user resets it.</li>
 *   <li><b>Safe mode.</b> {@link #EARLY_CRASHES_FOR_SAFE_MODE} crashes in a row, each within
 *       {@link #EARLY_WINDOW_MS} of process start, put the module in safe mode. Only core hooks
 *       (menu, settings bridge, crash reporter) install until the user resumes.</li>
 *   <li><b>Startup segments.</b> A named segment (the DexKit init + hook sweep) marks itself
 *       in-flight for its whole run. A native death inside it - which no Java handler can
 *       catch - leaves the marker behind, so the next start strikes the segment like a died
 *       install; three such consecutive deaths also enter safe mode.</li>
 * </ul>
 *
 * A strike count resets when that hook installs and the process then survives the early window.
 * Any change of {@code buildKey} (Instagram versionCode or module build) clears everything,
 * because a new build can fix the cause.
 */
public final class HookGuardPolicy {

    public static final int STRIKES_TO_QUARANTINE = 2;
    public static final int EARLY_CRASHES_FOR_SAFE_MODE = 3;
    public static final long EARLY_WINDOW_MS = 60_000L;
    static final String MODS_PACKAGE = "ps.reso.instaeclipse.mods.";

    private String buildKey = "";
    private String inFlight = "";
    private int earlyCrashes;
    private boolean safeMode;
    private final Map<String, Integer> strikes = new LinkedHashMap<>();
    private final Map<String, String> quarantined = new LinkedHashMap<>();

    /** Called once per process start, before any install. Returns true if state changed. */
    public synchronized boolean onProcessStart(String currentBuildKey) {
        String key = currentBuildKey == null ? "" : currentBuildKey;
        boolean changed = false;
        if (!key.equals(buildKey)) {
            buildKey = key;
            inFlight = "";
            earlyCrashes = 0;
            safeMode = false;
            strikes.clear();
            quarantined.clear();
            return true;
        }
        if (!inFlight.isEmpty()) {
            // The previous process died while installing this hook / running this segment.
            // That death was by definition during startup work, so it also counts toward
            // the early-crash run that opens safe mode.
            strike(baseName(inFlight), "process died while installing " + inFlight);
            countEarlyCrash(true);
            inFlight = "";
            changed = true;
        }
        return changed;
    }

    /** ApplicationExitInfo reason codes (android.app.ApplicationExitInfo.REASON_*), as names. */
    public static String exitName(int reason) {
        switch (reason) {
            case 4: return "crash";
            case 5: return "crash-native";
            case 6: return "anr";
            case 7: return "init-failure";
            case 2: return "signaled";
            case 3: return "low-memory";
            case 10: return "user";
            case 11: return "user-stopped";
            case 13: return "other";
            case 1: return "exit-self";
            default: return "reason-" + reason;
        }
    }

    /** True for exits that a hook install can cause; kills by the user or the system are not. */
    public static boolean isCrashExit(String name) {
        return "crash".equals(name) || "crash-native".equals(name) || "anr".equals(name)
                || "init-failure".equals(name) || (name != null && name.startsWith("reason-"));
    }

    /** True if {@code name} must not install in this process (quarantined, or safe mode). */
    public synchronized boolean shouldSkip(String name, boolean core) {
        if (core) return false;
        if (safeMode) return true;
        return quarantined.containsKey(baseName(name));
    }

    public synchronized String skipReason(String name) {
        if (safeMode) return "safe mode";
        String r = quarantined.get(baseName(name));
        return r == null ? "" : "quarantined: " + r;
    }

    public synchronized void beginInstall(String name) { inFlight = name == null ? "" : name; }

    public synchronized void endInstall(String name) {
        if (name != null && name.equals(inFlight)) inFlight = "";
    }

    /**
     * Records an uncaught crash. {@code stackClassNames} are the class names of the crash's stack
     * frames, innermost first, including causes. {@code uptimeMs} is the time since process start.
     * Returns the hook name the crash was blamed on, or null.
     */
    public synchronized String onCrash(List<String> stackClassNames, long uptimeMs) {
        countEarlyCrash(uptimeMs >= 0 && uptimeMs < EARLY_WINDOW_MS);
        String blamed = blame(stackClassNames);
        if (blamed != null) strike(blamed, "crashed in " + blamed);
        return blamed;
    }

    /**
     * Records an uncaught crash while a named startup segment was in flight: the segment is
     * blamed directly, whatever the stack says (a crash inside a DexKit query names no
     * {@code mods} class). Returns the segment name, or null for an empty one.
     */
    public synchronized String onCrashInSegment(String segment, long uptimeMs) {
        String base = baseName(segment);
        if (base.isEmpty()) return null;
        countEarlyCrash(uptimeMs >= 0 && uptimeMs < EARLY_WINDOW_MS);
        strike(base, "crashed during " + segment);
        return base;
    }

    private void countEarlyCrash(boolean early) {
        if (early) {
            earlyCrashes++;
            if (earlyCrashes >= EARLY_CRASHES_FOR_SAFE_MODE) safeMode = true;
        } else {
            earlyCrashes = 0;
        }
    }

    /** The process survived the early window: crashes are no longer "in a row". */
    public synchronized void onSurvivedEarlyWindow() {
        earlyCrashes = 0;
        strikes.keySet().removeIf(k -> !quarantined.containsKey(k));
    }

    public synchronized void resetQuarantine() {
        strikes.clear();
        quarantined.clear();
    }

    /**
     * User-initiated full reset (the menu's "Reset paused features"): every strike,
     * quarantine and the safe-mode flag are forgiven for the current build, so the
     * paused segment retries on the next process start. The build key is kept, so a
     * later start on the same build does not resurrect anything.
     */
    public synchronized void resetAll() {
        strikes.clear();
        quarantined.clear();
        safeMode = false;
        earlyCrashes = 0;
        inFlight = "";
    }

    public synchronized void exitSafeMode() {
        safeMode = false;
        earlyCrashes = 0;
    }

    public synchronized boolean isSafeMode() { return safeMode; }

    public synchronized Map<String, String> quarantined() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(quarantined));
    }

    public synchronized int strikes(String name) {
        Integer s = strikes.get(baseName(name));
        return s == null ? 0 : s;
    }

    /** "Hook" for "Hook.part": parts share their hook's quarantine. */
    public static String baseName(String name) {
        if (name == null) return "";
        int dot = name.indexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** The first frame inside our mods package, as its outer class's simple name. */
    static String blame(List<String> stackClassNames) {
        if (stackClassNames == null) return null;
        for (String cls : stackClassNames) {
            if (cls == null || !cls.startsWith(MODS_PACKAGE)) continue;
            String simple = cls.substring(cls.lastIndexOf('.') + 1);
            int inner = simple.indexOf('$');
            if (inner > 0) simple = simple.substring(0, inner);
            if (!simple.isEmpty()) return simple;
        }
        return null;
    }

    private void strike(String base, String reason) {
        if (base == null || base.isEmpty()) return;
        int s = strikes.containsKey(base) ? strikes.get(base) + 1 : 1;
        strikes.put(base, s);
        if (s >= STRIKES_TO_QUARANTINE) quarantined.put(base, reason);
    }

    // ---- persistence: a line-based format that is easy to read in a bug report ----

    public synchronized String serialize() {
        StringBuilder out = new StringBuilder();
        out.append("build=").append(esc(buildKey)).append('\n');
        out.append("inflight=").append(esc(inFlight)).append('\n');
        out.append("early=").append(earlyCrashes).append('\n');
        out.append("safe=").append(safeMode ? 1 : 0).append('\n');
        for (Map.Entry<String, Integer> e : strikes.entrySet())
            out.append("strike=").append(esc(e.getKey())).append('\t').append(e.getValue()).append('\n');
        for (Map.Entry<String, String> e : quarantined.entrySet())
            out.append("quarantine=").append(esc(e.getKey())).append('\t').append(esc(e.getValue())).append('\n');
        return out.toString();
    }

    public static HookGuardPolicy parse(String text) {
        HookGuardPolicy p = new HookGuardPolicy();
        if (text == null) return p;
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq), v = line.substring(eq + 1);
            try {
                switch (k) {
                    case "build": p.buildKey = unesc(v); break;
                    case "inflight": p.inFlight = unesc(v); break;
                    case "early": p.earlyCrashes = Integer.parseInt(v.trim()); break;
                    case "safe": p.safeMode = "1".equals(v.trim()); break;
                    case "strike": {
                        String[] kv = v.split("\t", 2);
                        if (kv.length == 2) p.strikes.put(unesc(kv[0]), Integer.parseInt(kv[1].trim()));
                        break;
                    }
                    case "quarantine": {
                        String[] kv = v.split("\t", 2);
                        p.quarantined.put(unesc(kv[0]), kv.length == 2 ? unesc(kv[1]) : "");
                        break;
                    }
                    default: break;
                }
            } catch (RuntimeException ignored) {
                // A damaged line loses only itself.
            }
        }
        return p;
    }

    public synchronized List<String> describe() {
        List<String> out = new ArrayList<>();
        if (safeMode) out.add("Safe mode: on (" + earlyCrashes + " early crashes in a row)");
        for (Map.Entry<String, String> e : quarantined.entrySet()) out.add(e.getKey() + ": " + e.getValue());
        return out;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t");
    }

    private static String unesc(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                out.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
            } else out.append(c);
        }
        return out.toString();
    }
}
