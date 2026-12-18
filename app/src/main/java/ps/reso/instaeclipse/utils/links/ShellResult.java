package ps.reso.instaeclipse.utils.links;

/** What one Shizuku command answered. {@code exitCode} is -1 when it could not run to the end. */
public final class ShellResult {
    public final int exitCode;
    public final String stdout;
    public final String stderr;
    /** Start / IO failure, for the log. */
    public final String error;

    public ShellResult(int exitCode, String stdout, String stderr, String error) {
        this.exitCode = exitCode;
        this.stdout = stdout == null ? "" : stdout;
        this.stderr = stderr == null ? "" : stderr;
        this.error = error;
    }

    public boolean ok() {
        return exitCode == 0;
    }

    /** One line for the log: never the command's output beyond a short stderr head. */
    public String summary() {
        String err = stderr.trim();
        if (err.length() > 200) err = err.substring(0, 200) + "…";
        return "exit " + exitCode + (err.isEmpty() ? "" : ", stderr: " + err) + (error != null ? ", " + error : "");
    }
}
