package ps.reso.instaeclipse.utils.links;

import android.content.Context;
import android.content.pm.PackageManager;

import androidx.annotation.WorkerThread;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

import ps.reso.instaeclipse.utils.root.ShellRunner;

import rikka.shizuku.Shizuku;

/** Runs a command through Shizuku, which has the same rights as adb. Optional on every phone. */
public final class ShizukuShell {
    static final String PACKAGE = "moe.shizuku.privileged.api";
    private static final int REQUEST = 0x5712;

    private ShizukuShell() { }

    public static boolean installed(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static boolean running() {
        try {
            return Shizuku.pingBinder() && !Shizuku.isPreV11();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean allowed() {
        try {
            return running() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shows Shizuku's own question. The answer comes back on the main thread. */
    public static void ask(Consumer<Boolean> answer) {
        try {
            Shizuku.addRequestPermissionResultListener(new Shizuku.OnRequestPermissionResultListener() {
                @Override public void onRequestPermissionResult(int code, int result) {
                    if (code != REQUEST) return;
                    Shizuku.removeRequestPermissionResultListener(this);
                    answer.accept(result == PackageManager.PERMISSION_GRANTED);
                }
            });
            Shizuku.requestPermission(REQUEST);
        } catch (Throwable t) {
            answer.accept(false);
        }
    }

    /** Runs a command, optionally feeding it {@code input}, and returns whatever it answered. */
    @WorkerThread
    public static ShellRunner.Result exec(String[] command, InputStream input) throws IOException {
        Process p = null;
        try {
            Method newProcess = Shizuku.class.getDeclaredMethod("newProcess",
                    String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
            p = (Process) newProcess.invoke(null, command, null, null);
            String broken = null;
            try (OutputStream out = p.getOutputStream()) {
                if (input != null) {
                    byte[] buffer = new byte[256 * 1024];
                    int n;
                    while ((n = input.read(buffer)) > 0) out.write(buffer, 0, n);
                }
            } catch (IOException e) {
                // The command stopped reading; what it printed says why.
                broken = e.getMessage();
            }
            String out = text(p.getInputStream()), err = text(p.getErrorStream());
            return new ShellRunner.Result(p.waitFor(), out, err, false, false, broken);
        } catch (Throwable t) {
            throw new IOException("Shizuku could not run " + command[1], t);
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (RuntimeException ignored) { }
            }
        }
    }

    private static String text(InputStream in) throws IOException {
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
        }
        return out.toString();
    }

    /** Standard output of the command; throws when it fails. */
    @WorkerThread
    static String run(String[] command) throws IOException {
        try {
            // Not public API, but the only way to run a plain command without a bound service.
            Method newProcess = Shizuku.class.getDeclaredMethod("newProcess",
                    String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
            Process p = (Process) newProcess.invoke(null, command, null, null);
            StringBuilder out = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) out.append(line).append('\n');
            }
            int code = p.waitFor();
            if (code != 0) throw new IOException(command[1] + " exited with " + code);
            return out.toString();
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException("Shizuku could not run " + command[1], t);
        }
    }
}
