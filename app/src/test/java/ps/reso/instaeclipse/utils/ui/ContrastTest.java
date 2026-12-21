package ps.reso.instaeclipse.utils.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ContrastTest {
    private static final int CARD = 0xFF202027, SHEET = 0xFF17171B;

    @Test public void blackOnWhiteIs21() { assertEquals(21.0, Contrast.ratio(0xFF000000, 0xFFFFFFFF), 0.01); }

    @Test public void passingColourUnchanged() { assertEquals(0xFFFFFFFF, Contrast.ensure(0xFFFFFFFF, CARD, 4.5)); }

    /** Every menu accent used as subtitle text reaches AA on the card and the sheet. */
    @Test public void menuAccentsReachAa() {
        int[] accents = {0xFFFF375F, 0xFF5E5CE6, 0xFFFF9F0A, 0xFFBF5AF2, 0xFF8E8E93, 0xFF0A84FF};
        for (int a : accents) {
            assertTrue(Integer.toHexString(a), Contrast.ratio(Contrast.ensure(a, CARD, 4.5), CARD) >= 4.5);
            assertTrue(Integer.toHexString(a), Contrast.ratio(Contrast.ensure(a, SHEET, 4.5), SHEET) >= 4.5);
        }
    }

    @Test public void menuSecondaryTextPasses() {
        assertTrue(Contrast.ratio(0xFF9A9AA3, CARD) >= 4.5);
        assertTrue(Contrast.ratio(0xFF9A9AA3, SHEET) >= 4.5);
    }

    @Test public void lightBackgroundDarkens() {
        int c = Contrast.ensure(0xFFFFCC00, 0xFFFFFFFF, 4.5);
        assertTrue(Contrast.ratio(c, 0xFFFFFFFF) >= 4.5);
    }

    @Test public void onPicksReadableInkForRoseAccents() {
        assertEquals(0xFF000000, Contrast.on(0xFFFFB1C2));
        assertEquals(0xFFFFFFFF, Contrast.on(0xFF9A3D58));
        assertTrue(Contrast.ratio(Contrast.on(0xFFFFB1C2), 0xFFFFB1C2) >= 4.5);
        assertTrue(Contrast.ratio(Contrast.on(0xFF9A3D58), 0xFF9A3D58) >= 4.5);
    }
}
