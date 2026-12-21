package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.List;

public class ViewOnceDownloadButtonTest {

    @Test
    public void buttonWindowPositionInLtrAndRtl() {
        // LTR: header [0..1080], no right-side control -> boundary at 1056, gap 12, button 144 -> 900.
        assertEquals(900, ViewOnceDownloadButton.computeButtonWindowX(false, 0, 1080, 1056, 12, 144));
        // LTR: close icon starts at x=940 -> button sits 12px left of close icon -> 784.
        assertEquals(784, ViewOnceDownloadButton.computeButtonWindowX(false, 0, 1080, 940, 12, 144));
        // RTL: close icon ends at x=140 -> button sits 12px right of close icon -> 152.
        assertEquals(152, ViewOnceDownloadButton.computeButtonWindowX(true, 0, 1080, 140, 12, 144));
        // Clamping inside narrow header bounds.
        assertEquals(100, ViewOnceDownloadButton.computeButtonWindowX(false, 100, 200, 120, 12, 144));
        assertEquals(156, ViewOnceDownloadButton.computeButtonWindowX(true, 100, 200, 290, 12, 144));
    }

    @Test
    public void mediaTypeClassification() {
        assertTrue(ViewOnceDownloadButton.isVideoTypeName("VIDEO"));
        assertTrue(ViewOnceDownloadButton.isVideoTypeName("GEN_AI_VIDEO"));
        assertFalse(ViewOnceDownloadButton.isVideoTypeName("PHOTO"));
        assertFalse(ViewOnceDownloadButton.isVideoTypeName(null));
    }

    @Test
    public void mediaIdCandidateFiltering() {
        assertTrue(ViewOnceDownloadButton.isMediaIdCandidate("3623456789012345678_123456"));
        assertTrue(ViewOnceDownloadButton.isMediaIdCandidate("3623456789012345678"));
        assertFalse(ViewOnceDownloadButton.isMediaIdCandidate("mid.$cAA1234567890"));
        assertFalse(ViewOnceDownloadButton.isMediaIdCandidate("1234"));
        assertFalse(ViewOnceDownloadButton.isMediaIdCandidate(""));
        assertFalse(ViewOnceDownloadButton.isMediaIdCandidate(null));
    }

    @Test
    public void encryptedMediaUrlDetection() {
        assertTrue(ViewOnceDownloadButton.isEncryptedMediaUrl("https://cdn.fbsbx.com/v/media.enc?oh=abc"));
        assertTrue(ViewOnceDownloadButton.isEncryptedMediaUrl("https://cdn.example.com/armadillo/blob"));
        assertFalse(ViewOnceDownloadButton.isEncryptedMediaUrl("https://scontent.cdninstagram.com/v/photo.jpg"));
        assertFalse(ViewOnceDownloadButton.isEncryptedMediaUrl(null));
    }

    @Test
    public void videoHttpUrlDetection() {
        assertTrue(ViewOnceDownloadButton.isVideoHttpUrl("https://cdn.example.com/v/clip.mp4?efg=1"));
        assertTrue(ViewOnceDownloadButton.isVideoHttpUrl("https://cdn.example.com/xpv_progressive/abc"));
        assertFalse(ViewOnceDownloadButton.isVideoHttpUrl("https://cdn.example.com/img/photo.jpg"));
        assertFalse(ViewOnceDownloadButton.isVideoHttpUrl("/data/local/video.mp4"));
        assertFalse(ViewOnceDownloadButton.isVideoHttpUrl(null));
    }

    @Test
    public void localFileRefResolution() throws Exception {
        File tmp = File.createTempFile("vo_test_", ".mp4");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(new byte[]{1, 2, 3, 4});
            }
            assertNotNull(ViewOnceDownloadButton.localFileFromRef(tmp.getAbsolutePath()));
            assertNotNull(ViewOnceDownloadButton.localFileFromRef("file://" + tmp.getAbsolutePath()));
            assertNull(ViewOnceDownloadButton.localFileFromRef("https://example.com/video.mp4"));
            assertNull(ViewOnceDownloadButton.localFileFromRef("/nonexistent/path/video.mp4"));
        } finally {
            tmp.delete();
        }
    }

    @SuppressWarnings("unused")
    static final class FakeVersion {
        public String getUrl() { return "https://scontent.cdninstagram.com/v/t50.2886-16/test.mp4"; }
        public int getWidth() { return 720; }
        public int getHeight() { return 1280; }
    }

    @SuppressWarnings("unused")
    static final class FakeVideoSource {
        final String dash = "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\"></MPD>";
        final List<FakeVersion> versions = Collections.singletonList(new FakeVersion());
    }

    @SuppressWarnings("unused")
    static final class FakeItem {
        final FakeVideoSource source = new FakeVideoSource();
    }

    @Test
    public void extractsFallbackFromSyntheticVisualItem() {
        ViewOnceDownloadButton.VideoFallback vf = ViewOnceDownloadButton.extractVideoFallback(new FakeItem());
        // FakeItem isn't in X.* or com.instagram.*, so only direct fields on root are scanned unless nested is IG package.
        // Direct check on FakeVideoSource itself:
        ViewOnceDownloadButton.VideoFallback direct = ViewOnceDownloadButton.extractVideoFallback(new FakeVideoSource());
        assertNotNull(direct);
        assertTrue(direct.manifest != null && direct.manifest.contains("<MPD"));
        assertEquals(1, direct.renditions.size());
        assertEquals(720, direct.renditions.get(0).width);
        assertEquals(1280, direct.renditions.get(0).height);
        assertNull(vf);
    }
}
