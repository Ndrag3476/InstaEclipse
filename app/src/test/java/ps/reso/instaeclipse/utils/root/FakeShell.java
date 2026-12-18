package ps.reso.instaeclipse.utils.root;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;

/** Records scripts; answers from a function so tests never start a process. */
final class FakeShell implements ShellRunner {
    /** Scripts run through the interactive-stdin {@link #run} path (the allow-listed actions). */
    final List<String> scripts = new ArrayList<>();
    /** Scripts run through the {@code su -c} {@link #runCommand} path (the grant check only). */
    final List<String> commandScripts = new ArrayList<>();
    final Deque<Result> queued = new ArrayDeque<>();
    Function<String, Result> answer = s -> ok("");

    static Result ok(String out) { return new Result(0, out, "", false, false, null); }
    static Result fail(int code, String err) { return new Result(code, "", err, false, false, null); }
    static Result noSu() { return new Result(-1, "", "", true, false, "IOException: No such file"); }
    static Result timeout() { return new Result(-1, "", "", false, true, null); }
    static Result granted() { return ok("0\n" + RootCommands.CHECK_MARKER + "\n"); }

    @Override
    public Result run(String script, long timeoutMs) {
        scripts.add(script);
        return next(script);
    }

    @Override
    public Result runCommand(String script, long timeoutMs) {
        commandScripts.add(script);
        return next(script);
    }

    private Result next(String script) {
        if (!queued.isEmpty()) return queued.poll();
        return answer.apply(script);
    }
}
