package ps.reso.instaeclipse.utils.patcher;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutionException;

import ps.reso.instaeclipse.utils.links.ShizukuShell;
import ps.reso.instaeclipse.utils.root.RootAccess;
import ps.reso.instaeclipse.utils.root.RootCommands;
import ps.reso.instaeclipse.utils.root.RootStatus;
import ps.reso.instaeclipse.utils.root.ShellRunner;

/** Who installs: root or Shizuku when the user allowed one of them, else Android with its question. */
public enum InstallWay {
    ROOT, SHIZUKU, ANDROID;

    /** A few hundred MB through a pipe, then Android's own checks. */
    private static final long TIMEOUT_MS = 5 * 60_000;

    @NonNull
    public static InstallWay now(@NonNull Context ctx) {
        return choose(RootAccess.isEnabled(ctx), RootAccess.session(ctx).status(), ShizukuShell.allowed());
    }

    static InstallWay choose(boolean rootOn, RootStatus root, boolean shizukuAllowed) {
        if (RootCommands.choose(rootOn, root) == RootCommands.Path.ROOT) return ROOT;
        return shizukuAllowed ? SHIZUKU : ANDROID;
    }

    /** See {@link PmInstaller#install}. Not for {@link #ANDROID}. */
    @WorkerThread
    @Nullable
    InstallProblem install(Context ctx, List<File> apks, PmInstaller.Progress progress) throws IOException {
        PmInstaller.Shell shell = this == ROOT ? new Root(ctx) : new Shizuku();
        return PmInstaller.install(shell, apks, RootAccess.userId(), progress);
    }

    private static final class Root implements PmInstaller.Shell {
        private final Context ctx;

        Root(Context ctx) { this.ctx = ctx; }

        @Override public ShellRunner.Result run(String command) throws IOException { return root(command); }

        @Override public ShellRunner.Result write(int session, File apk, String name) throws IOException {
            return root(RootCommands.installWrite(session, apk.getAbsolutePath(), apk.length(), name,
                    ctx.getCacheDir().getAbsolutePath()));
        }

        /** On the one root thread, so a command never overlaps another one. */
        private ShellRunner.Result root(String script) throws IOException {
            try {
                ShellRunner.Result r = RootAccess.executor().submit(() ->
                        RootAccess.session(ctx).run("install", script, TIMEOUT_MS)).get();
                if (r == null) throw new IOException("root is not available");
                return r;
            } catch (ExecutionException e) {
                throw new IOException(e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }
    }

    private static final class Shizuku implements PmInstaller.Shell {
        @Override public ShellRunner.Result run(String command) throws IOException {
            return ShizukuShell.exec(command.split(" "), null);
        }

        /** adb rights can't read this app's files, so the bytes go through the command's input. */
        @Override public ShellRunner.Result write(int session, File apk, String name) throws IOException {
            try (InputStream in = new FileInputStream(apk)) {
                return ShizukuShell.exec(new String[]{"pm", "install-write", "-S", String.valueOf(apk.length()),
                        String.valueOf(session), name, "-"}, in);
            }
        }
    }
}
