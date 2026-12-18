package ps.reso.instaeclipse.utils.dialog;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LimitDialogsTest {
    @Test public void stepsLandOnRoundNumbersAndStayInRange() {
        assertEquals(5, LimitDialogs.stepped(1, 5, 999));
        assertEquals(35, LimitDialogs.stepped(30, 5, 999));
        assertEquals(35, LimitDialogs.stepped(33, 5, 999));
        assertEquals(30, LimitDialogs.stepped(33, -5, 999));
        assertEquals(25, LimitDialogs.stepped(30, -5, 999));
        assertEquals(1, LimitDialogs.stepped(5, -5, 999));
        assertEquals(999, LimitDialogs.stepped(998, 5, 999));
    }

    @Test public void typedTimes() {
        assertEquals(17 * 60 + 5, LimitDialogs.minuteOfDay(17, 5, true, false));
        assertEquals(23 * 60 + 59, LimitDialogs.minuteOfDay(99, 99, true, false));
        assertEquals("12 AM is midnight", 0, LimitDialogs.minuteOfDay(12, 0, false, false));
        assertEquals("12 PM is noon", 12 * 60, LimitDialogs.minuteOfDay(12, 0, false, true));
        assertEquals(21 * 60, LimitDialogs.minuteOfDay(9, 0, false, true));
    }
}
