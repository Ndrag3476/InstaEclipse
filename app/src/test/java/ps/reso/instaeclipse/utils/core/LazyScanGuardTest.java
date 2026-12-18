package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The caller-thread guard behind the lazy runtime DexKit lookups (MediaInfo getters,
 * ViewPager2's user-input field): a cache miss on the main thread must degrade to
 * null for that tap and kick exactly one background resolve, a background miss
 * resolves inline, and a feature that is off does nothing at all.
 */
public class LazyScanGuardTest {

    @Test public void mainThreadMissSkipsAndKicksOnce() {
        AtomicBoolean scheduled = new AtomicBoolean();
        AtomicInteger kicks = new AtomicInteger();
        Runnable kick = kicks::incrementAndGet;

        LazyScanGuard.Decision first = LazyScanGuard.gate(true, true, scheduled, kick);
        assertEquals(LazyScanGuard.Decision.SKIP, first);
        assertEquals("main-thread miss must schedule the background resolve", 1, kicks.get());
        assertTrue(scheduled.get());

        LazyScanGuard.Decision second = LazyScanGuard.gate(true, true, scheduled, kick);
        assertEquals(LazyScanGuard.Decision.SKIP, second);
        assertEquals("a second tap while the resolve runs must not kick again", 1, kicks.get());
    }

    @Test public void backgroundMissRunsInline() {
        AtomicBoolean scheduled = new AtomicBoolean();
        AtomicInteger kicks = new AtomicInteger();

        LazyScanGuard.Decision decision = LazyScanGuard.gate(
                true, false, scheduled, kicks::incrementAndGet);

        assertEquals(LazyScanGuard.Decision.RUN_INLINE, decision);
        assertEquals("background misses resolve here, no kick needed", 0, kicks.get());
        assertFalse(scheduled.get());
    }

    @Test public void flagOffDoesNothingOnEitherThread() {
        AtomicBoolean scheduled = new AtomicBoolean();
        AtomicInteger kicks = new AtomicInteger();
        Runnable kick = kicks::incrementAndGet;

        assertEquals(LazyScanGuard.Decision.SKIP_DISABLED,
                LazyScanGuard.gate(false, true, scheduled, kick));
        assertEquals(LazyScanGuard.Decision.SKIP_DISABLED,
                LazyScanGuard.gate(false, false, scheduled, kick));
        assertEquals(0, kicks.get());
        assertFalse("flag off must not schedule background work", scheduled.get());
    }

    @Test public void failedKickResetsSoNextTapCanRetry() {
        AtomicBoolean scheduled = new AtomicBoolean();
        Runnable brokenKick = () -> { throw new IllegalStateException("executor gone"); };

        assertEquals(LazyScanGuard.Decision.SKIP,
                LazyScanGuard.gate(true, true, scheduled, brokenKick));
        assertFalse("a kick that threw must un-dedupe itself", scheduled.get());

        AtomicInteger kicks = new AtomicInteger();
        assertEquals(LazyScanGuard.Decision.SKIP,
                LazyScanGuard.gate(true, true, scheduled, kicks::incrementAndGet));
        assertEquals("the retry tap kicks again", 1, kicks.get());
        assertTrue(scheduled.get());
    }

    @Test public void testThreadIsNotTheMainThread() {
        // Plain JUnit runs on a JVM worker thread; the guard's Looper probe must
        // fail open to "not main" there instead of throwing or scanning inline
        // decisions being taken on the wrong thread in tests.
        assertFalse(LazyScanGuard.isMainThread());
    }
}
