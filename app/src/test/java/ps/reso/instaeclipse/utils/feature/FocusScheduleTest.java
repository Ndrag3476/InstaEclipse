package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Calendar;

import org.junit.After;
import org.junit.Test;

public class FocusScheduleTest {
    @After public void reset() {
        FeatureFlags.focusSchedule = "";
        FeatureFlags.disableReels = false;
    }

    /** 14 December 2026 is a Monday. */
    private static Calendar at(int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2026, Calendar.DECEMBER, day, hour, minute);
        return c;
    }

    @Test public void workingHours() {
        FocusSchedule s = FocusSchedule.parse("62,540,1020");
        assertFalse(s.isActive(at(14, 8, 59)));
        assertTrue(s.isActive(at(14, 9, 0)));
        assertTrue(s.isActive(at(18, 16, 59)));
        assertFalse(s.isActive(at(18, 17, 0)));
        assertFalse("Saturday", s.isActive(at(19, 12, 0)));
        assertFalse("Sunday", s.isActive(at(20, 12, 0)));
    }

    @Test public void overnightBelongsToTheDayItStarted() {
        FocusSchedule saturday = new FocusSchedule(1 << 6, 22 * 60, 7 * 60);
        assertFalse(saturday.isActive(at(19, 6, 0)));
        assertTrue(saturday.isActive(at(19, 23, 0)));
        assertTrue(saturday.isActive(at(20, 6, 59)));
        assertFalse(saturday.isActive(at(20, 7, 0)));
        assertFalse(saturday.isActive(at(20, 23, 0)));
    }

    @Test public void nonsenseIsNoSchedule() {
        for (String bad : new String[]{null, "", "62,540", "0,540,1020", "62,540,540", "128,1,2", "62,-1,5", "62,1,1440", "a,b,c"})
            assertNull(bad, FocusSchedule.parse(bad));
        assertEquals("62,540,1020", FocusSchedule.parse(" 62, 540 ,1020").save());
    }

    @Test public void whileItRunsOnlyMessagesWork() {
        assertFalse(FocusSchedule.feed() || FocusSchedule.reels() || FocusSchedule.stories() || FocusSchedule.explore());
        int now = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) * 60;
        FeatureFlags.focusSchedule = "127," + (now + 1380) % 1440 + "," + (now + 120) % 1440;
        assertTrue(FocusSchedule.feed() && FocusSchedule.reels() && FocusSchedule.stories() && FocusSchedule.explore());
        assertTrue("a sent reel opens", FocusSchedule.reelsExceptDm());
        FeatureFlags.disableReels = true;
        assertFalse("unless Reels are off anyway", FocusSchedule.reelsExceptDm());
        assertEquals("DIRECT", FocusSchedule.startupTab());
    }
}
