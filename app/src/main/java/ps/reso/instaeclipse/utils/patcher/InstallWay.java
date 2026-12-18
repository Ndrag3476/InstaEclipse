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

import ps.reso.instaeclipse.utils.links.ShellResult;
import ps.reso.instaeclipse.utils.links.ShizukuShell;

/** Who installs: Shizuku when the user allowed it, else Android with its own question. */
public enum InstallWay {
    SHIZUKU, ANDROID;

    @NonNull
    public static InstallWay now(@NonNull Context ctx) {
        return choose(ShizukuShell.allowed());
    }

    static InstallWay choose(boolean shizukuAllowed) {
        return shizukuAllowed ? SHIZUKU : ANDROID;
    }

    /** The Android user this app runs as (the same one Instagram is installed for). */
    public static int userId() {
        return android.os.Process.myUid() / 100_000;
    }

    /** See {@link PmInstaller#install}. Not for {@link #ANDROID}. */
    @WorkerThread
    @Nullable
    InstallProblem install(Context ctx, List<File> apks, PmInstaller.Progress progress) throws IOException {
        return PmInstaller.install(new Shizuku(), apks, userId(), progress);
    }

    private static final class Shizuku implements PmInstaller.Shell {
        @Override public ShellResult run(String command) throws IOException {
            return ShizukuShell.exec(command.split(" "), null);
        }

        /** adb rights can't read this app's files, so the bytes go through the command's input. */
        @Override public ShellResult write(int session, File apk, String name) throws IOException {
            try (InputStream in = new FileInputStream(apk)) {
                return ShizukuShell.exec(new String[]{"pm", "install-write", "-S", String.valueOf(apk.length()),
                        String.valueOf(session), name, "-"}, in);
            }
        }
    }
}
