package ps.reso.instaeclipse.mediacenter;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MediaGrantsTest {
    @Test public void acceptsGalleryItems() {
        assertTrue(MediaGrants.isMediaUri("content://media/external/downloads/1000055676"));
        assertTrue(MediaGrants.isMediaUri("content://media/external_primary/images/media/42"));
        assertTrue(MediaGrants.isMediaUri("content://media/external/video/media/7"));
    }

    @Test public void refusesEverythingElse() {
        assertFalse(MediaGrants.isMediaUri(null));
        assertFalse(MediaGrants.isMediaUri("content://media/external/downloads"));
        assertFalse(MediaGrants.isMediaUri("content://media/external/downloads/12/../13"));
        assertFalse(MediaGrants.isMediaUri("content://media/external/downloads/12?x=1"));
        assertFalse(MediaGrants.isMediaUri("content://com.android.externalstorage.documents/tree/primary%3ADownload"));
        assertFalse(MediaGrants.isMediaUri("content://ps.reso.instaeclipse.mediaindex/x/1"));
        assertFalse(MediaGrants.isMediaUri("file:///sdcard/Download/a.jpg"));
    }
}
