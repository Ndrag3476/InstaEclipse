package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PasscodeLockoutTest {
    private static final class Memory implements PasscodeLockout.Store {
        int failures;
        long until;
        @Override public int failures() { return failures; }
        @Override public long until() { return until; }
        @Override public void save(int f, long u) { failures = f; until = u; }
    }

    private final Memory saved = new Memory();

    /** A new Instagram process each time. */
    private PasscodeLockout restarted() { return new PasscodeLockout(saved); }

    @Test public void restartingDoesntGiveNewTries() {
        for (int i = 0; i < 4; i++) restarted().wrong(1000);
        assertEquals(0, restarted().left(1000));
        restarted().wrong(1000);
        assertEquals(30_000, restarted().left(1000));
        assertEquals(1, restarted().left(30_999));
        assertEquals(0, restarted().left(31_000));
    }

    @Test public void theRightPasscodeClearsTheCount() {
        for (int i = 0; i < 4; i++) restarted().wrong(1000);
        restarted().right();
        restarted().wrong(1000);
        assertEquals(0, restarted().left(1000));
    }

    @Test public void restartingThePhoneStartsTheWaitAgainButNeverLonger() {
        for (int i = 0; i < 5; i++) restarted().wrong(900_000_000);
        assertEquals(30_000, restarted().left(5_000));
        assertEquals(10_000, restarted().left(25_000));
        assertEquals(0, restarted().left(35_000));
    }
}
