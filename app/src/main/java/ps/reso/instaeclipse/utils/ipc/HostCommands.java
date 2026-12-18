package ps.reso.instaeclipse.utils.ipc;

import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;

import java.util.function.Consumer;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.core.IpcSecurity;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Things the InstaEclipse app asks the module inside Instagram to do, without any special rights:
 * restart (optionally clearing its DexKit cache first) and save the crash reports still waiting
 * there. Sent to Instagram's companion-only receiver (signature permission, checked against our
 * signed companion at every command); answered over a private Binder reply.
 *
 * <p>Restart: an app can't stop another one, but Instagram can quit itself. It answers with a
 * token that lives as long as its process, then quits; the app, which is on screen and so may
 * start activities, opens Instagram again as soon as that process is gone.
 */
public final class HostCommands {
    public static final String ACTION_RESTART = BuildConfig.APPLICATION_ID + ".ACTION_RESTART";
    public static final String ACTION_FLUSH_CRASHES = BuildConfig.APPLICATION_ID + ".ACTION_FLUSH_CRASHES";
    static final String EXTRA_CLEAR_DEXKIT = "clearDexKit";
    static final String EXTRA_ALIVE = "alive";
    static final String EXTRA_SAVED = "saved";

    /** A running Instagram with this InstaEclipse answers at once. */
    private static final long ANSWER_MS = 1500;
    /** Open it anyway after this, if the end of the old process was never seen. */
    private static final long GIVE_UP_MS = 5000;
    /** Instagram quits this long after answering, so the answer gets out first. */
    private static final long QUIT_AFTER_MS = 300;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Module side: lives as long as this Instagram process. */
    private static IBinder alive;

    private HostCommands() {}

    /** Result of {@link #restart}. */
    public enum Outcome { RESTARTED, OPENED, NOT_RUNNING }

    /**
     * Companion: restarts {@code pkg}. No answer (not running, or an older InstaEclipse inside a
     * patched Instagram that doesn't know this command): opens it ({@link Outcome#OPENED}), or with
     * {@code clearDexKit} leaves it closed ({@link Outcome#NOT_RUNNING}: only a running Instagram
     * can clear its own cache). {@code done} runs on the main thread.
     */
    public static void restart(Context ctx, String pkg, boolean clearDexKit, @Nullable Consumer<Outcome> done) {
        Context app = ctx.getApplicationContext();
        boolean[] over = {false};
        ModuleReplies.Pending[] pending = {null};
        Runnable noAnswer = () -> {
            if (over[0]) return;
            over[0] = true;
            if (pending[0] != null) pending[0].cancel();
            ModuleLog.line("(InstaEclipse) restart " + pkg + ": no answer (not running, or an older module)");
            if (!clearDexKit) open(app, pkg);
            if (done != null) done.accept(clearDexKit ? Outcome.NOT_RUNNING : Outcome.OPENED);
        };
        Intent request = new Intent(ACTION_RESTART).setPackage(pkg)
                .putExtra(EXTRA_CLEAR_DEXKIT, clearDexKit)
                .putExtra(IpcSecurity.EXTRA_NONCE, IpcSecurity.newNonce());
        try {
            pending[0] = ModuleReplies.request(app, request, data -> {
                if (over[0]) return;
                over[0] = true;
                MAIN.removeCallbacks(noAnswer);
                ModuleLog.line("(InstaEclipse) restart " + pkg + ": quitting" + (clearDexKit ? " after clearing its cache" : ""));
                reopenWhenGone(app, pkg, data.getBinder(EXTRA_ALIVE));
                if (done != null) done.accept(Outcome.RESTARTED);
            });
        } catch (RuntimeException ignored) { }
        if (pending[0] == null) noAnswer.run();
        else MAIN.postDelayed(noAnswer, ANSWER_MS);
    }

    private static void reopenWhenGone(Context app, String pkg, @Nullable IBinder token) {
        boolean[] opened = {false};
        Runnable go = () -> {
            if (opened[0]) return;
            opened[0] = true;
            open(app, pkg);
        };
        MAIN.postDelayed(go, GIVE_UP_MS);
        try {
            if (token == null) throw new android.os.DeadObjectException();
            token.linkToDeath(() -> MAIN.postDelayed(go, 200), 0);
        } catch (android.os.RemoteException gone) {
            MAIN.postDelayed(go, 200 + QUIT_AFTER_MS);
        }
    }

    private static void open(Context app, String pkg) {
        Intent launch = app.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) return;
        try {
            app.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        } catch (RuntimeException e) {
            ModuleLog.line("(InstaEclipse) could not open " + pkg + ": " + e);
        }
    }

    /**
     * Companion: asks a running {@code pkg} to save the crash reports waiting in it now.
     * {@code done} gets how many were saved, or -1 when it didn't answer (not running).
     */
    public static void flushCrashes(Context ctx, String pkg, Consumer<Integer> done) {
        Context app = ctx.getApplicationContext();
        boolean[] over = {false};
        ModuleReplies.Pending[] pending = {null};
        Runnable noAnswer = () -> {
            if (over[0]) return;
            over[0] = true;
            if (pending[0] != null) pending[0].cancel();
            done.accept(-1);
        };
        Intent request = new Intent(ACTION_FLUSH_CRASHES).setPackage(pkg)
                .putExtra(IpcSecurity.EXTRA_NONCE, IpcSecurity.newNonce());
        try {
            pending[0] = ModuleReplies.request(app, request, data -> {
                if (over[0]) return;
                over[0] = true;
                MAIN.removeCallbacks(noAnswer);
                done.accept(Math.max(0, data.getInt(EXTRA_SAVED, 0)));
            });
        } catch (RuntimeException ignored) { }
        if (pending[0] == null) noAnswer.run();
        else MAIN.postDelayed(noAnswer, 8000); // saving goes through the crash provider, one by one
    }

    // ── Instagram side (called from the companion-only receiver) ─────────────

    /** Clears the DexKit cache when asked, answers with the life token, then quits. */
    public static void onRestart(Context ctx, Intent intent) {
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (intent.getBooleanExtra(EXTRA_CLEAR_DEXKIT, false)) {
            try { ps.reso.instaeclipse.utils.core.DexKitCache.clearCache(); } catch (Throwable ignored) { }
        }
        ModuleLog.line("(InstaEclipse) restart asked by the app" + (intent.getBooleanExtra(EXTRA_CLEAR_DEXKIT, false) ? " (cache cleared)" : ""));
        if (alive == null) alive = new Binder();
        Bundle b = new Bundle();
        b.putBinder(EXTRA_ALIVE, alive);
        echo(intent, b);
        ModuleReplies.reply(intent, b);
        try { ps.reso.instaeclipse.ota.Ota.restarting(app); } catch (Throwable ignored) { }
        MAIN.postDelayed(() -> Runtime.getRuntime().exit(0), QUIT_AFTER_MS);
    }

    /** Saves the waiting crash reports, off the main thread, and answers how many. */
    public static void onFlushCrashes(Context ctx, Intent intent) {
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        Thread t = new Thread(() -> {
            int saved = 0;
            try { saved = ps.reso.instaeclipse.utils.crash.CrashReporter.flushNow(app); } catch (Throwable ignored) { }
            Bundle b = new Bundle();
            b.putInt(EXTRA_SAVED, saved);
            echo(intent, b);
            ModuleReplies.reply(intent, b);
        }, "IE-FlushCrashes");
        t.setDaemon(true);
        t.start();
    }

    private static void echo(Intent intent, Bundle b) {
        String nonce = intent.getStringExtra(IpcSecurity.EXTRA_NONCE);
        if (nonce != null && nonce.matches("[0-9a-f]{32}")) b.putString(IpcSecurity.EXTRA_NONCE, nonce);
    }
}
