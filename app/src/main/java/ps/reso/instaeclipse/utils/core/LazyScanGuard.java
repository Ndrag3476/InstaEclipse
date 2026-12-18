package ps.reso.instaeclipse.utils.core;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Caller-thread guard for lazy (runtime) DexKit lookups.
 *
 * <p>The startup sweep already runs on a background thread, so its scans never touch
 * Instagram's main thread. The few lookups that resolve at runtime - on a cache miss,
 * from a hook callback or tap handler on the main thread - must not scan inline
 * either: a scan walks the whole APK (~90 ms each) and the ANR audit traced exactly
 * that shape to startup/runtime ANRs. Instead:
 *
 * <ul>
 *   <li>feature flag off → {@link Decision#SKIP_DISABLED}: no scan, no kick, the
 *       caller returns its graceful null/empty for this tap;</li>
 *   <li>main thread + cache miss + flag on → {@link Decision#SKIP}: schedule one
 *       background resolve (deduped by the caller's {@code kickScheduled} flag) and
 *       return null this time - the next call finds the filled cache;</li>
 *   <li>background thread → {@link Decision#RUN_INLINE}: resolving inline is safe
 *       here, it is off the main thread already.</li>
 * </ul>
 *
 * <p>The {@code kick} runnable runs synchronously on the calling thread, so it must
 * only hand work to a background executor/thread - never scan itself.
 */
public final class LazyScanGuard {

    public enum Decision {
        /** Resolve now, on this (background) thread. */
        RUN_INLINE,
        /** Cache miss on the main thread: a background resolve was kicked; return null this time. */
        SKIP,
        /** Feature flag off: do not scan and do not kick. */
        SKIP_DISABLED
    }

    private LazyScanGuard() {}

    /** True when the current thread is Android's main thread. Fail-open (false) off Android. */
    public static boolean isMainThread() {
        try {
            android.os.Looper main = android.os.Looper.getMainLooper();
            return main != null && main.getThread() == Thread.currentThread();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Applies the guard for one cache-miss lookup. On the main thread with the feature
     * on, {@code kick} runs at most once until the caller resets {@code kickScheduled}
     * (its background resolve doing so in a finally block is the usual pattern).
     */
    public static Decision gate(boolean enabled, boolean onMainThread,
                                AtomicBoolean kickScheduled, Runnable kick) {
        if (!enabled) return Decision.SKIP_DISABLED;
        if (!onMainThread) return Decision.RUN_INLINE;
        if (kickScheduled != null && kick != null
                && kickScheduled.compareAndSet(false, true)) {
            try {
                kick.run();
            } catch (Throwable t) {
                // Handing off failed (e.g. a shut-down executor): un-dedupe so the
                // next tap can retry, and still degrade to null this time.
                kickScheduled.set(false);
            }
        }
        return Decision.SKIP;
    }
}
