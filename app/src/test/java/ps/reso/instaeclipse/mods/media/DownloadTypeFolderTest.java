package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DownloadTypeFolderTest {
    @Test public void foldersByWhatWasSaved() {
        assertEquals("Posts", DownloadPublisher.typeFolder("anna_post_3500000000000000000.jpg", true));
        assertEquals("Posts", DownloadPublisher.typeFolder("anna_post_music_3500000000000000000.m4a", true));
        assertEquals("Reels", DownloadPublisher.typeFolder("anna_reel_3500000000000000000.mp4", true));
        assertEquals("Stories", DownloadPublisher.typeFolder("anna_story_3500000000000000000.mp4", true));
        assertEquals("Highlights", DownloadPublisher.typeFolder("anna_highlight_3500000000000000000.jpg", true));
        assertEquals("Messages", DownloadPublisher.typeFolder("anna_voice_31234567890123456789.m4a", true));
        assertEquals("Instants", DownloadPublisher.typeFolder("anna_instant_3500000000000000000.jpg", true));
        assertEquals("Profile pictures", DownloadPublisher.typeFolder("anna_profile_1734567890123.jpg", true));
    }

    @Test public void offOrUnknownKeepsTheFolder() {
        assertNull(DownloadPublisher.typeFolder("anna_reel_3500000000000000000.mp4", false));
        assertNull(DownloadPublisher.typeFolder("random.mp4", true));
        assertNull(DownloadPublisher.typeFolder(null, true));
    }

    @Test public void postDateComesFromTheMediaNumber() {
        long now = 1_800_000_000_000L;
        long t = DownloadPublisher.postDate("anna_reel_3500000000000000000_123.mp4", now);
        // (3500000000000000000 >> 23) + Instagram's id epoch
        assertEquals((3500000000000000000L >> 23) + 1314220021721L, t);
        assertTrue(t > 1_700_000_000_000L);
        assertEquals(0, DownloadPublisher.postDate("anna_voice_3500000000000000000.m4a", now));
        assertEquals(0, DownloadPublisher.postDate("random.mp4", now));
    }
}
