package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33, application = android.app.Application.class)
public class CdnScanBoundsTest {
    static final class Holder { final Object items; Holder(Object items) { this.items = items; } }
    static final class Leaf { final String url; Leaf(String url) { this.url = url; } }

    private static final String URL = "https://scontent.cdninstagram.com/v/t51.2885-15/photo.jpg";

    @Test public void aUrlInTheMediaItselfIsFound() {
        List<Object> items = new ArrayList<>();
        items.add(new Leaf(URL));
        assertEquals(List.of(URL), FeedVideoDownloadHook.collectCdnUrls(new Holder(items)));
    }

    @Test public void theWalkStopsInsteadOfCrossingAllOfInstagram() {
        List<Object> items = new ArrayList<>();
        for (int i = 0; i < FeedVideoDownloadHook.MAX_SCAN_OBJECTS * 2; i++) items.add(new Leaf(null));
        items.add(new Leaf(URL));
        assertTrue(FeedVideoDownloadHook.collectCdnUrls(new Holder(items)).isEmpty());
    }

    @Test public void nativeGlueIsNotWalked() {
        assertFalse(FeedVideoDownloadHook.isScannable("com.facebook.jni.HybridData"));
        assertFalse(FeedVideoDownloadHook.isScannable("com.facebook.pando.TreeJNI"));
        assertFalse(FeedVideoDownloadHook.isScannable("java.lang.Thread"));
        assertTrue(FeedVideoDownloadHook.isScannable("X.02sr"));
        assertTrue(FeedVideoDownloadHook.isScannable("com.instagram.model.mediatype.ImageVersion2"));
    }
}
