package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import ps.reso.instaeclipse.utils.patcher.InstalledInstagram.Maker;

public class SetupAdviceTest {
    @Test public void rootGoesToTheFramework() {
        assertEquals(SetupAdvice.READY, SetupAdvice.of(true, true, Maker.META, false));
        assertEquals(SetupAdvice.GET_INSTAGRAM, SetupAdvice.of(true, true, Maker.NONE, false));
        assertEquals(SetupAdvice.USE_FRAMEWORK, SetupAdvice.of(false, true, Maker.META, false));
    }

    @Test public void noRootGoesToThePatcher() {
        assertEquals(SetupAdvice.PATCH, SetupAdvice.of(false, false, Maker.META, false));
        assertEquals(SetupAdvice.PATCH, SetupAdvice.of(false, false, Maker.NONE, false));
        assertEquals(SetupAdvice.PATCH, SetupAdvice.of(false, false, Maker.OTHER, true));
    }

    @Test public void aPatchedInstagramStaysPatched() {
        assertEquals(SetupAdvice.PATCHED, SetupAdvice.of(false, false, Maker.THIS_PHONE, false));
        assertEquals(SetupAdvice.PATCH_AGAIN, SetupAdvice.of(false, false, Maker.THIS_PHONE, true));
        assertEquals(SetupAdvice.NEW_KEY, SetupAdvice.of(false, false, Maker.SHARED_KEY, false));
        assertEquals(SetupAdvice.PATCHED, SetupAdvice.of(true, true, Maker.THIS_PHONE, false));
    }
}
