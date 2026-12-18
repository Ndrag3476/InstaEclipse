package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class DownloadTypeFolderTest {
    @Test public void foldersByMime() {
        assertEquals("Photos", DownloadPublisher.typeFolder("image/jpeg", true));
        assertEquals("Photos", DownloadPublisher.typeFolder("image/png", true));
        assertEquals("Videos", DownloadPublisher.typeFolder("video/mp4", true));
        assertEquals("Audio", DownloadPublisher.typeFolder("audio/mp4", true));
    }

    @Test public void offOrUnknownKeepsTheFolder() {
        assertNull(DownloadPublisher.typeFolder("video/mp4", false));
        assertNull(DownloadPublisher.typeFolder("application/octet-stream", true));
        assertNull(DownloadPublisher.typeFolder(null, true));
    }
}
