package ps.reso.instaeclipse.ui.mediacenter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Color;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaThumbsTest {

    @Test
    public void lengthsReadLikeAPlayer() {
        assertEquals("0:00", MediaThumbs.length(0));
        assertEquals("0:15", MediaThumbs.length(15_033));
        assertEquals("1:02", MediaThumbs.length(62_000));
        assertEquals("1:02:03", MediaThumbs.length(3_723_000));
    }

    @Test
    public void aBlackFrameIsDarkAndAPictureIsNot() {
        Bitmap black = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        black.eraseColor(Color.BLACK);
        assertTrue(MediaThumbs.brightness(black) < 16);
        Bitmap grey = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        grey.eraseColor(Color.rgb(62, 62, 62));
        assertTrue(MediaThumbs.brightness(grey) >= 16);
    }
}
