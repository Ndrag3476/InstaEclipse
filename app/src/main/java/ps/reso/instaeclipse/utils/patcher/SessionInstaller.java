package ps.reso.instaeclipse.utils.patcher;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Installs one apk, or a base with its parts. With root or Shizuku switched on it installs right
 * away; otherwise, or when that doesn't work, through a {@link PackageInstaller} session where
 * Android asks first.
 */
public final class SessionInstaller {

    public interface Listener {
        /** Share of the files handed to Android so far, 0 to 100. Called on the worker thread. */
        void onProgress(int percent);

        /** Called on the main thread. {@code problem} is null when it installed. */
        void onResult(@Nullable InstallProblem problem);
    }

    private static final String ACTION = "ps.reso.instaeclipse.INSTALL_STATUS";
    /** Android counts to 0.8 while files are handed over, and goes on once the user said yes. */
    private static final float ACCEPTED = 0.85f;
    private static volatile Listener listener;
    /** The session Android is asking about, or -1. */
    private static volatile int asking = -1;
    /** The newest session. Answers about older ones, which were cleared away, don't count. */
    private static volatile int current = -1;

    private SessionInstaller() { }

    /** The screen went away: results are only logged from now on. */
    public static void forget(@NonNull Listener l) {
        if (listener == l) listener = null;
    }

    /**
     * Call when the screen comes back during an install. Android reports nothing when its question
     * goes away without an answer, so {@code then} runs if that is what happened.
     */
    public static void ifUnanswered(@NonNull Context context, @NonNull Runnable then) {
        int id = asking;
        if (id < 0) return;
        PackageInstaller installer = context.getApplicationContext().getPackageManager().getPackageInstaller();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (asking != id) return;
            PackageInstaller.SessionInfo info = installer.getSessionInfo(id);
            if (info == null || info.getProgress() > ACCEPTED) return;
            ModuleLog.line("[install] Android's question was left without an answer");
            then.run();
        }, 2500);
    }

    /** Sessions nobody answered keep a full copy of the app on the phone. */
    private static void dropOld(PackageInstaller installer) {
        asking = -1;
        for (PackageInstaller.SessionInfo old : installer.getMySessions()) {
            try { installer.abandonSession(old.getSessionId()); } catch (RuntimeException ignored) { }
        }
    }

    /** @return true when Android is now asking the user; false when the result is already on its way */
    @WorkerThread
    public static boolean install(@NonNull Context context, @NonNull List<File> apks, @NonNull Listener l)
            throws IOException {
        if (apks.isEmpty()) throw new IOException("nothing to install");
        Context app = context.getApplicationContext();
        listener = l;
        InstallWay way = InstallWay.now(app);
        if (way != InstallWay.ANDROID) {
            try {
                InstallProblem problem = way.install(app, apks, l::onProgress);
                ModuleLog.line("[install] " + way + (problem == null ? " ok" : " " + problem.kind + " " + problem.detail));
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> tell(problem));
                return false;
            } catch (IOException | RuntimeException e) {
                ModuleLog.line("[install] " + way + " did not work, asking Android", e);
            }
        }
        askAndroid(app, apks, l);
        return true;
    }

    private static void tell(@Nullable InstallProblem problem) {
        Listener l = listener;
        if (l != null) l.onResult(problem);
    }

    private static void askAndroid(Context app, List<File> apks, Listener l) throws IOException {
        long total = 0;
        for (File apk : apks) total += apk.length();
        PackageInstaller installer = app.getPackageManager().getPackageInstaller();
        dropOld(installer);
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(total);
        int id = installer.createSession(params);
        current = id;
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            byte[] buffer = new byte[256 * 1024];
            long written = 0;
            int last = -1;
            for (int i = 0; i < apks.size(); i++) {
                File apk = apks.get(i);
                try (InputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite(i + "_" + apk.getName(), 0, apk.length())) {
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                        written += n;
                        int percent = total <= 0 ? 0 : (int) (100 * written / total);
                        if (percent != last) {
                            last = percent;
                            l.onProgress(percent);
                        }
                    }
                    session.fsync(out);
                }
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            // Android fills in the result, so the intent has to be mutable. It names our receiver.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
            session.commit(PendingIntent.getBroadcast(app, id,
                    new Intent(app, StatusReceiver.class).setAction(ACTION), flags).getIntentSender());
            committed = true;
        } finally {
            if (!committed) {
                try { installer.abandonSession(id); } catch (RuntimeException ignored) { }
            }
        }
    }

    public static final class StatusReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            int id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ? intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                        : intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm == null) return;
                asking = id;
                try {
                    ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (RuntimeException e) {
                    ModuleLog.line("[install] could not open Android's confirmation", e);
                    tell(new InstallProblem(InstallProblem.Kind.OTHER, null));
                }
                return;
            }
            String detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            ModuleLog.line("[install] status " + status + (detail == null ? "" : " " + detail));
            if (id == asking) asking = -1;
            if (current >= 0 && id != current) return;
            tell(status == PackageInstaller.STATUS_SUCCESS ? null : InstallProblem.of(status, detail));
        }
    }
}
