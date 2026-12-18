package ps.reso.instaeclipse.utils.update;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Process-wide update state, so a check or download survives rotation and the screen being
 * closed. All network/file/hash work runs on one background thread; listeners are called on the
 * main thread. Only the application context is retained.
 */
public final class UpdateController {
    public enum State { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY, FAILED, UNAVAILABLE }

    public interface Listener { void onUpdateState(UpdateController c); }

    private static UpdateController instance;

    public static synchronized UpdateController get(Context ctx) {
        if (instance == null) instance = new UpdateController(ctx.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ie-update");
        t.setDaemon(true);
        return t;
    });
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private Future<?> task;
    private AtomicBoolean cancel = new AtomicBoolean();

    // State, read on the main thread.
    public State state = State.IDLE;
    public UpdateRepository.Result result;
    public ReleaseInfo target;
    public long done, total;
    public File apk;
    public ApkDownloader.Failure failure = ApkDownloader.Failure.NONE;

    private UpdateController(Context app) { this.app = app; }

    public void setListener(Listener l) { listener = l; if (l != null) l.onUpdateState(this); }

    public boolean includePrerelease() { return prefs().getBoolean("prerelease", false); }

    public void setIncludePrerelease(boolean on) {
        prefs().edit().putBoolean("prerelease", on).apply();
        if (result != null) applyResult(result);
    }

    public String installedVersion() {
        try { return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName; }
        catch (Exception e) { return "0"; }
    }

    private long installedCode() {
        try { return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).getLongVersionCode(); }
        catch (Exception e) { return 0; }
    }

    public void check(long maxAgeMs) {
        if (state == State.CHECKING || state == State.DOWNLOADING) return;
        post(State.CHECKING);
        task = worker.submit(() -> {
            UpdateRepository.Result r = UpdateRepository.load(app, maxAgeMs);
            main.post(() -> applyResult(r));
        });
    }

    private void applyResult(UpdateRepository.Result r) {
        result = r;
        ReleaseInfo latest = ReleaseParser.latest(r.releases, includePrerelease());
        target = latest;
        if (state == State.DOWNLOADING || state == State.READY) { notifyListener(); return; }
        if (latest == null) // a list without a release for this phone is an answer: there is nothing newer
            state = r.fetchedAt > 0 ? State.UP_TO_DATE : State.UNAVAILABLE;
        else state = ReleaseParser.isNewer(latest, installedVersion(), installedCode()) ? State.AVAILABLE : State.UP_TO_DATE;
        notifyListener();
    }

    public void download() {
        if (!UpdateSource.available()) return;
        if (target == null || !target.installable() || state == State.DOWNLOADING) return;
        cancel = new AtomicBoolean();
        final AtomicBoolean myCancel = cancel;
        final ReleaseInfo r = target;
        done = 0; total = r.apkSize; apk = null; failure = ApkDownloader.Failure.NONE;
        post(State.DOWNLOADING);
        final long[] lastPost = {0};
        task = worker.submit(() -> {
            ApkDownloader.Outcome o = ApkDownloader.download(app, r, myCancel, (d, t) -> {
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastPost[0] < 150 && d < t) return;
                lastPost[0] = now;
                main.post(() -> { done = d; total = t; notifyListener(); });
            });
            main.post(() -> {
                if (o.failure == ApkDownloader.Failure.NONE) { apk = o.apk; state = State.READY; }
                else { failure = o.failure; state = o.failure == ApkDownloader.Failure.CANCELLED ? State.AVAILABLE : State.FAILED; }
                notifyListener();
            });
        });
    }

    public void cancelDownload() { cancel.set(true); }

    /** Removes APKs left from an earlier session (installed or abandoned), off the main thread. */
    public void cleanIfIdle() {
        if (state != State.IDLE) return;
        worker.execute(() -> ApkDownloader.clean(app));
    }

    /** "Later" on the automatic prompt: no automatic prompt for ReminderPolicy.SNOOZE_MS. */
    public void snooze(String version) {
        prefs().edit().putLong("snoozedAt", System.currentTimeMillis()).putString("snoozedVersion", version).apply();
    }

    public boolean shouldAutoPrompt(ReleaseInfo r) {
        SharedPreferences p = prefs();
        return ReminderPolicy.shouldPrompt(System.currentTimeMillis(), p.getLong("snoozedAt", 0),
                p.getString("snoozedVersion", null), r == null ? null : r.version);
    }

    private SharedPreferences prefs() { return UpdateRepository.prefs(app); }

    private void post(State s) { state = s; notifyListener(); }

    private void notifyListener() { if (listener != null) listener.onUpdateState(this); }
}
