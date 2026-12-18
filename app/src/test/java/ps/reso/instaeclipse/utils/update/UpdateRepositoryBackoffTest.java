package ps.reso.instaeclipse.utils.update;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Rate-limit attempt-stamp backoff: no retry storm on every app open. */
public class UpdateRepositoryBackoffTest {
    private static final long T0 = 1_700_000_000_000L;
    private static final long HOUR = 60L * 60 * 1000;

    @Test public void noAttemptNoBackoff() {
        assertFalse(UpdateRepository.rateLimitBackoffActive(T0, 0, 0));
        assertFalse(UpdateRepository.rateLimitBackoffActive(T0, 0, T0 / 1000 + 3600));
    }

    @Test public void waitsUntilResetWhenResetIsNear() {
        long resetSec = T0 / 1000 + 30 * 60; // 30 min ahead
        assertTrue(UpdateRepository.rateLimitBackoffActive(T0, T0, resetSec));
        assertTrue(UpdateRepository.rateLimitBackoffActive(T0 + 29 * 60_000L, T0, resetSec));
        assertFalse(UpdateRepository.rateLimitBackoffActive((resetSec + 1) * 1000L, T0, resetSec));
    }

    @Test public void unknownResetBacksOffForSixHoursThenProbes() {
        assertTrue(UpdateRepository.rateLimitBackoffActive(T0 + 5 * HOUR, T0, 0));
        assertFalse(UpdateRepository.rateLimitBackoffActive(T0 + 6 * HOUR, T0, 0));
        assertFalse(UpdateRepository.rateLimitBackoffActive(T0 + 7 * HOUR, T0, 0));
    }

    @Test public void farResetStillProbesAfterSixHours() {
        long resetSec = T0 / 1000 + 48 * 3600; // 2 days ahead
        assertTrue(UpdateRepository.rateLimitBackoffActive(T0 + 5 * HOUR, T0, resetSec));
        assertFalse(UpdateRepository.rateLimitBackoffActive(T0 + 6 * HOUR, T0, resetSec));
    }

    @Test public void alreadyPassedResetDoesNotBlock() {
        assertFalse(UpdateRepository.rateLimitBackoffActive(T0 + HOUR, T0, T0 / 1000 - 60));
    }

    @Test public void backwardsClockStaysQuiet() {
        assertTrue(UpdateRepository.rateLimitBackoffActive(T0 - 1000, T0, 0));
    }
}
