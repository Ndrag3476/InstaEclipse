package ps.reso.instaeclipse.utils.patcher;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.utils.root.ShellRunner;

/**
 * Installs an app and its parts through the {@code pm} command, with root or Shizuku. It only ever
 * installs or updates: there is no uninstall, no downgrade and no signature bypass here, so Android
 * still refuses anything it would refuse from its own installer.
 */
final class PmInstaller {

    /** How a command reaches a shell that may install apps. */
    interface Shell {
        ShellRunner.Result run(String command) throws IOException;

        /** Hands the file's bytes to an open session. */
        ShellRunner.Result write(int session, File apk, String name) throws IOException;
    }

    interface Progress { void onPercent(int percent); }

    private static final Pattern SESSION = Pattern.compile("\\[(\\d+)]");

    private PmInstaller() { }

    static String create(int userId, long bytes) {
        return String.format(Locale.ROOT, "pm install-create -r --user %d -S %d", userId, bytes);
    }

    static String commit(int session) { return "pm install-commit " + session; }

    static String abandon(int session) { return "pm install-abandon " + session; }

    /**
     * @return null when it installed, or why Android refused
     * @throws IOException when the shell itself didn't work, so another way can be tried
     */
    @Nullable
    static InstallProblem install(Shell shell, List<File> apks, int userId, Progress progress) throws IOException {
        long total = 0, done = 0;
        for (File apk : apks) total += apk.length();
        ShellRunner.Result created = shell.run(create(userId, total));
        Matcher m = SESSION.matcher(created.stdout);
        if (!created.ok() || !m.find()) throw new IOException("no session: " + created.summary());
        int session = Integer.parseInt(m.group(1));
        boolean committed = false;
        try {
            for (int i = 0; i < apks.size(); i++) {
                File apk = apks.get(i);
                ShellRunner.Result r = shell.write(session, apk, i + ".apk");
                if (!r.ok()) {
                    InstallProblem p = InstallProblem.ofPm(r.stdout + "\n" + r.stderr);
                    if (p != null) return p;
                    throw new IOException("write failed: " + r.summary());
                }
                done += apk.length();
                progress.onPercent(total <= 0 ? 100 : (int) (100 * done / total));
            }
            ShellRunner.Result r = shell.run(commit(session));
            if (r.ok() && r.stdout.contains("Success")) {
                committed = true;
                return null;
            }
            InstallProblem p = InstallProblem.ofPm(r.stdout + "\n" + r.stderr);
            if (p != null) return p;
            throw new IOException("commit failed: " + r.summary());
        } finally {
            if (!committed) {
                try { shell.run(abandon(session)); } catch (IOException ignored) { }
            }
        }
    }
}
