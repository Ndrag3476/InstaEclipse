package ps.reso.instaeclipse.utils.crash;

import android.os.Looper;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.log.ModuleLog;


public final class LinkageShield {
    /** Contained errors allowed per window before the shield disarms for this process. */
    private static final int MAX_SWALLOWS = 40;
    private static final long WINDOW_MS = 120_000;
    /** Nested re-entered loops per thread; beyond this the unwind is allowed to proceed. */
    private static final int MAX_DEPTH = 25;
    /** Cap the stack excerpt written to the log: reports carry the full trace. */
    private static final int STACK_EXCERPT = 1600;

    private static final AtomicBoolean INSTALLED = new AtomicBoolean();
    private static final AtomicBoolean MESSAGE_HOOK = new AtomicBoolean();
    private static final AtomicInteger SWALLOWS = new AtomicInteger();
    private static volatile long windowStart;
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private LinkageShield() {}

    /** Call once per process, as early as possible (next to {@link CrashReporter#install}). */
    public static void install() {
        if (!INSTALLED.compareAndSet(false, true)) return;
        try {
            // Fallback for a loop that dies anyway (an error thrown by Looper's own machinery
            // rather than by a message). A loop already running under pumpAgain() leaves its
            // error to that pump, which re-enters flat; an independent loop re-enters once.
            XposedBridge.hookAllMethods(Looper.class, "loop", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Throwable t = param.getThrowable();
                    if (!(t instanceof LinkageError) || !armed()) return;
                    if (DEPTH.get()[0] > 0) return; // pumpAgain()'s catch re-enters flat
                    swallow(Thread.currentThread(), t, "looper");
                    // Pump again before clearing the result: when the swallow budget is spent,
                    // pumpAgain() says so and the throwable stays, so the thread ends normally
                    // instead of being left with a stopped event loop.
                    if (!pumpAgain()) return;
                    param.setResult(null); // the loop() call itself returns normally
                }
            });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Shield) looper install failed: " + t);
        }
        try {

            XposedBridge.hookAllMethods(Thread.class, "dispatchUncaughtException", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length == 0 || !(p.args[0] instanceof LinkageError) || !armed()) return;
                    swallow(Thread.currentThread(), (Throwable) p.args[0], "uncaught");
                    // Order matters: the result is only cleared once the queue is pumped again.
                    // A spent budget leaves it unset, so the default handler still kills the
                    // process (a clean FATAL EXCEPTION) rather than freezing the app.
                    if (!pumpAgain()) return;
                    p.setResult(null); // the default handler that kills the process never runs
                }
            });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Shield) uncaught install failed: " + t);
        }
        ModuleLog.line("(InstaEclipse | Shield) installed: linkage problems on loopers and worker threads are contained");
    }

    /**
     * Message-level containment: a message that throws a linkage error is handled in
     * dispatchMessage, so the loop never unwinds. Hooking dispatchMessage makes every message on
     * every thread go through the hook chain, which at 120 Hz alone pushed frames past their
     * time (the owner's S24, Android 17: every frame "slow UI thread"). So it goes in only after
     * the first linkage error was actually seen; until then the loop and uncaught fallbacks,
     * which cost nothing while nothing throws, do the containing.
     */
    private static void installMessageHook() {
        if (!MESSAGE_HOOK.compareAndSet(false, true)) return;
        try {
            XposedBridge.hookAllMethods(android.os.Handler.class, "dispatchMessage",
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            Throwable t = param.getThrowable();
                            if (!(t instanceof LinkageError) || !armed()) return;
                            swallow(Thread.currentThread(), t, "message");
                            param.setResult(null); // this message is lost; the loop continues
                        }
                    });
            ModuleLog.line("(InstaEclipse | Shield) message containment on after the first linkage error");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Shield) message install failed: " + t);
        }
    }

    /**
     * Pumps this thread's message queue again after a contained error unwound its loop.
     *
     * <p>The re-entry is <b>flat</b>: every iteration calls {@link Looper#loop()} once and catches
     * the next linkage error itself, so repeated errors never nest. A nested design grows the
     * stack per error, and once the nesting limit is hit the loop is left stopped - for the main
     * thread that is a frozen app that still holds the screen.
     *
     * @return {@code true} when the queue keeps being pumped (the error is contained, or the
     *         thread has no queue); {@code false} when the swallow budget or the nesting guard
     *         says to stop containing, so the caller leaves the error to the runtime's own
     *         handler and the process dies with a normal FATAL EXCEPTION instead of freezing.
     */
    private static boolean pumpAgain() {
        try {
            if (Looper.myLooper() == null) return true; // no queue: swallowing is the whole fix
        } catch (Throwable ignored) {
            return true;
        }
        int[] depth = DEPTH.get();
        if (depth[0] >= MAX_DEPTH) {
            ModuleLog.line("(InstaEclipse | Shield) re-entry depth " + depth[0] + " reached; letting the error through");
            return false;
        }
        depth[0]++;
        try {
            for (;;) {
                try {
                    Looper.loop(); // runs under the loop hook above, so nested errors come here
                    return true;   // quit(): this thread is ending normally
                } catch (LinkageError e) {
                    if (!armed()) return false;
                    // Contained in place: the loop() frame is gone, so the next iteration starts
                    // from this same stack depth instead of nesting deeper.
                    swallow(Thread.currentThread(), e, "looper");
                }
            }
        } finally {
            depth[0]--;
        }
    }

    /** True while the swallow budget for the current window is not used up. */
    private static boolean armed() {
        long now = SystemClock.elapsedRealtime();
        long start = windowStart;
        if (start == 0 || now - start >= WINDOW_MS) {
            windowStart = now;
            SWALLOWS.set(0);
        }
        return SWALLOWS.get() < MAX_SWALLOWS;
    }

    private static void swallow(Thread thread, Throwable t, String via) {
        int n = SWALLOWS.incrementAndGet();
        installMessageHook();
        String stack = android.util.Log.getStackTraceString(t);
        if (stack.length() > STACK_EXCERPT) stack = stack.substring(0, STACK_EXCERPT) + "\n…";
        ModuleLog.line("(InstaEclipse | Shield) contained linkage error #" + n + " (" + via + ") on "
                + (thread == null ? "?" : thread.getName()) + ": " + t + "\n" + stack);
        Thread reporter = new Thread(() -> {
            try {
                CrashReporter.onUncaught(thread, t);
            } catch (Throwable ignored) {
            }
        }, "InstaEclipse-LinkageReport");
        reporter.setDaemon(true);
        reporter.start();
    }
}
