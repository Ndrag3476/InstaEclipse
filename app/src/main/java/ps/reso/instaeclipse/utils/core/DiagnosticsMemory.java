package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Instagram's last patch diagnostics report, kept by the companion. Instagram sends it through
 * {@link PrefsSyncProvider} (the call starts the companion if needed) a little after it starts and
 * when it comes back to the front. So "Run patch diagnostics" still has something to show, and
 * knows that this Instagram runs InstaEclipse, when Instagram can't answer right now: closed,
 * paused by Android in the background, or running in another profile that broadcasts don't reach.
 */
public final class DiagnosticsMemory {
    public static final String EXTRA_REPORT = "ie_diag_report";
    /** In a report made before the hooks were all installed. */
    public static final String STILL_INSTALLING = "(hooks are still being installed)";
    private static final String PREFS = "instaeclipse_diagnostics";
    private static final int MAX_CHARS = 64 * 1024;
    /** Hooks are installed by then. */
    private static final long FIRST_SEND_MS = 15_000;
    private static final long MIN_INTERVAL_MS = 60_000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "InstaEclipse-Diagnostics");
        t.setDaemon(true);
        return t;
    });
    private static long lastSent;

    private DiagnosticsMemory() { }

    // ── Instagram side ───────────────────────────────────────────────────────

    /** Sends the report a little after startup. {@code report} runs on the main thread. */
    public static void sendAfterStart(@NonNull Context context, @NonNull Callable<String> report) {
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        MAIN.postDelayed(() -> sendWhenInstalled(app, report, 12), FIRST_SEND_MS);
    }

    /** A report from before the hooks are all installed says little: wait for them a while. */
    private static void sendWhenInstalled(Context app, Callable<String> report, int triesLeft) {
        if (triesLeft > 0 && !ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.isInstallFinished()) {
            MAIN.postDelayed(() -> sendWhenInstalled(app, report, triesLeft - 1), 5_000);
            return;
        }
        send(app, report, true);
    }

    /** On a screen resume; at most once a minute. Call on the main thread. */
    public static void sendSoon(@NonNull Context context, @NonNull Callable<String> report) {
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        send(app, report, false);
    }

    private static void send(Context app, Callable<String> report, boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && lastSent != 0 && now - lastSent < MIN_INTERVAL_MS) return;
        lastSent = now;
        String text;
        try { text = report.call(); } catch (Throwable t) { return; }
        if (text == null || text.isEmpty()) return;
        String capped = text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
        WORKER.execute(() -> {
            try {
                android.content.pm.ProviderInfo pi = app.getPackageManager()
                        .resolveContentProvider(PrefsSyncProvider.AUTHORITY, 0);
                if (pi == null || !CommonUtils.MY_PACKAGE_NAME.equals(pi.packageName)
                        || !ps.reso.instaeclipse.utils.ipc.CompanionTrust.isGenuine(app)) return;
                Bundle b = new Bundle();
                b.putString(EXTRA_REPORT, capped);
                app.getContentResolver().call(PrefsSyncProvider.URI, PrefsSyncProvider.METHOD_DIAGNOSTICS, null, b);
            } catch (SecurityException refused) {
                // The settings sync already explains a refusal.
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse) Diagnostics: could not leave the report with the app: " + t.getClass().getSimpleName());
            }
        });
    }

    // ── Companion side ───────────────────────────────────────────────────────

    /** Provider: keeps what {@code pkg} sent. */
    static void remember(@NonNull Context companion, @NonNull String pkg, @Nullable Bundle extras) {
        String report = extras == null ? null : extras.getString(EXTRA_REPORT);
        if (report == null || report.isEmpty() || !CommonUtils.SUPPORTED_PACKAGES.contains(pkg)) return;
        if (report.length() > MAX_CHARS) report = report.substring(0, MAX_CHARS);
        prefs(companion).edit().putString("report:" + pkg, report)
                .putLong("at:" + pkg, System.currentTimeMillis()).apply();
    }

    /** The last report {@code pkg} sent, or null. */
    @Nullable
    public static String report(@NonNull Context companion, @Nullable String pkg) {
        return pkg == null ? null : prefs(companion).getString("report:" + pkg, null);
    }

    /** When {@code pkg} last sent one (wall clock), or 0 for never. */
    public static long sentAt(@NonNull Context companion, @Nullable String pkg) {
        return pkg == null ? 0 : prefs(companion).getLong("at:" + pkg, 0);
    }

    /**
     * Another installed copy that sent a report more recently than {@code pkg} (and within a day),
     * so it is probably the one running InstaEclipse; null otherwise.
     */
    @Nullable
    public static String newerCopy(@NonNull Context companion, @Nullable String pkg) {
        long mine = sentAt(companion, pkg);
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        String best = null;
        long bestAt = Math.max(mine, cutoff);
        for (String other : CommonUtils.SUPPORTED_PACKAGES) {
            if (other.equals(pkg)) continue;
            try { companion.getPackageManager().getPackageInfo(other, 0); } catch (Exception e) { continue; }
            long at = sentAt(companion, other);
            if (at > bestAt) { best = other; bestAt = at; }
        }
        return best;
    }

    private static SharedPreferences prefs(Context companion) {
        return companion.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
