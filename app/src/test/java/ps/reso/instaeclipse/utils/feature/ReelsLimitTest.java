package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReelsLimitTest {
    private static final long MIN = 60_000;

    @Test public void breakComesAfterTheLastAllowedReel() {
        ReelsLimit l = new ReelsLimit();
        for (int i = 0; i < 10; i++) assertFalse(l.watched(10, 0, 5, 1000 + i, 500, true));
        assertFalse("still the tenth", l.watched(10, 0, 5, 2000, 500, false));
        assertTrue(l.watched(10, 0, 5, 3000, 500, true));
        assertTrue(l.onBreak(3000 + 5 * MIN - 1, 5));
        assertFalse(l.onBreak(3000 + 5 * MIN, 5));
        assertFalse("counts again from the start", l.watched(10, 0, 5, 3000 + 5 * MIN, 500, true));
        assertEquals(1, l.count);
    }

    @Test public void minutes() {
        ReelsLimit l = new ReelsLimit();
        assertFalse(l.watched(0, 5, 1, 1, 5 * MIN - 1, false));
        assertTrue(l.watched(0, 5, 1, 2, 1, false));
    }

    @Test public void beingAwayForABreakStartsOver() {
        ReelsLimit l = new ReelsLimit();
        for (int i = 0; i < 9; i++) l.watched(10, 0, 5, 1000, 0, true);
        l.watched(10, 0, 5, 1000 + 5 * MIN, 0, true);
        assertEquals(1, l.count);
    }

    @Test public void clockSetBackDoesNotLockReels() {
        ReelsLimit l = new ReelsLimit();
        l.breakUntil = 100 * MIN;
        assertFalse(l.onBreak(10 * MIN, 5));
    }

    @Test public void whicheverComesFirst() {
        ReelsLimit l = new ReelsLimit();
        assertFalse(l.watched(1, 5, 1, 1, MIN, true));
        assertTrue("the second Reel, after one minute", l.watched(1, 5, 1, 2, 0, true));
        ReelsLimit m = new ReelsLimit();
        assertTrue("five minutes in one Reel", m.watched(1, 5, 1, 1, 5 * MIN, true));
    }

    @Test public void noLimit() {
        ReelsLimit l = new ReelsLimit();
        for (int i = 0; i < 1000; i++) assertFalse(l.watched(0, 0, 5, i, MIN, true));
    }
}
