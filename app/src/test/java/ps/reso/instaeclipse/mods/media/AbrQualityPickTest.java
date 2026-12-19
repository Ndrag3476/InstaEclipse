package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class AbrQualityPickTest {

    private static Object fmt(String id, int w, int h) {
        String s = "Format(" + id + ", null, video/mp4, video/avc, avc1.64001F, 900000, null, ["
                + w + ", " + h + ", 30.0, null], [-1, -1])";
        return new Object() { @Override public String toString() { return s; } };
    }

    private final Object[] reel = {
            fmt("v360", 360, 640), fmt("v480", 480, 854), fmt("v720", 720, 1280), fmt("v1080", 1080, 1920)
    };

    @Test public void parsesIdAndSize() {
        int[] wh = new int[2];
        assertEquals("abc1v", AbrQualityHook.parse(String.valueOf(fmt("abc1v", 720, 1280)), wh));
        assertArrayEquals(new int[]{720, 1280}, wh);
        assertNull(AbrQualityHook.parse("Something else", wh));
    }

    @Test public void picksByShortSide() {
        assertEquals("v720", AbrQualityHook.pick(reel, 720));
        assertEquals("v480", AbrQualityHook.pick(reel, 600));
        assertEquals("v1080", AbrQualityHook.pick(reel, Integer.MAX_VALUE));
        assertEquals("v360", AbrQualityHook.pick(reel, 240));
        assertEquals("v360", AbrQualityHook.pick(reel, ForceReelQualityHook.LOWEST));
    }

    @Test public void skipsAudioFormats() {
        Object[] mixed = {fmt("a", -1, -1), fmt("v480", 480, 854)};
        assertEquals("v480", AbrQualityHook.pick(mixed, 1080));
    }
}
