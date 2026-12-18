package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import ps.reso.instaeclipse.utils.patcher.InstalledInstagram.Maker;

public class SetupAdviceTest {
    @Test public void aRunningFrameworkNeedsNothingInstalled() {
        assertEquals(SetupAdvice.READY, SetupAdvice.of(true, Maker.META, false));
        assertEquals(SetupAdvice.GET_INSTAGRAM, SetupAdvice.of(true, Maker.NONE, false));
    }

    @Test public void noFrameworkGoesToThePatcher() {
        assertEquals(SetupAdvice.PATCH, SetupAdvice.of(false, Maker.META, false));
        assertEquals(SetupAdvice.PATCH, SetupAdvice.of(false, Maker.NONE, false));
        assertEquals(SetupAdvice.PATCH, SetupAdvice.of(false, Maker.OTHER, true));
    }

    @Test public void aPatchedInstagramStaysPatched() {
        assertEquals(SetupAdvice.PATCHED, SetupAdvice.of(false, Maker.THIS_PHONE, false));
        assertEquals(SetupAdvice.PATCH_AGAIN, SetupAdvice.of(false, Maker.THIS_PHONE, true));
        assertEquals(SetupAdvice.NEW_KEY, SetupAdvice.of(false, Maker.SHARED_KEY, false));
        assertEquals(SetupAdvice.PATCHED, SetupAdvice.of(true, Maker.THIS_PHONE, false));
    }
}
