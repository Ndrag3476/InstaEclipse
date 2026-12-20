package ps.reso.instaeclipse.mods.media;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DownloadPublisherPathTest {
    @Test public void explicitCompanionSettingsKeepExistingGalleryFolderSemantics() {
        assertEquals("Download/InstaEclipse", path("", false));
        assertEquals("Pictures/Custom", path("/storage/emulated/0/Pictures/Custom", false));
        assertEquals("Downloads/Custom", path("/storage/emulated/0/Downloads/Custom", false));
        assertEquals("Download/Custom/owner", path("/storage/emulated/0/Custom", true));
        assertEquals("Download/InstaEclipse/owner", path("/outside/Custom", true));
        assertEquals("Download/InstaEclipse", path("content://synthetic/folder", false));
    }
    @Test public void aSaveByInstagramReachesOnlyAFolderInsideDownload() {
        String root = "/storage/emulated/0";
        assertTrue(DownloadPublisher.reachesChosenFolder(root + "/Download", root));
        assertTrue(DownloadPublisher.reachesChosenFolder(root + "/Download/Custom", root));
        assertFalse(DownloadPublisher.reachesChosenFolder(root + "/Downloads", root));
        assertFalse(DownloadPublisher.reachesChosenFolder(root + "/Pictures/Download", root));
        assertFalse(DownloadPublisher.reachesChosenFolder("content://synthetic/folder", root));
        assertFalse(DownloadPublisher.reachesChosenFolder("", root));
        assertFalse(DownloadPublisher.reachesChosenFolder(null, root));
    }

    /** A refused request also falls back: an app older than an over-the-air update may not know what it sends. */
    @Test public void aConnectionProblemOrARefusalFallsBackToSavingInInstagram() {
        for (String error : new String[]{"Companion connection timed out", "Companion connection unavailable",
                "Companion connection closed", "Companion unavailable", "Companion disconnected", "Companion is busy; try again",
                "Companion request failed"})
            assertTrue(error, SelectedMediaDownloads.companionUnreachable(error));
        for (String error : new String[]{"Companion request denied", "Invalid download request", "", null})
            assertFalse(String.valueOf(error), SelectedMediaDownloads.companionUnreachable(error));
    }

    @Test public void toastNamesKeepTheirStartAndEnd() {
        assertEquals("short.mp4", DownloadSaveService.shortName("short.mp4"));
        assertNull(DownloadSaveService.shortName(null));
        String shortened = DownloadSaveService.shortName("some_user_name_post_3712345678901234567_20261215.mp4");
        assertEquals(31, shortened.length());
        assertTrue(shortened.startsWith("some_user_name_p") && shortened.endsWith(".mp4"));
    }

    private static String path(String custom, boolean ownerFolder) {
        return DownloadPublisher.mediaStorePath(custom, "/storage/emulated/0", "owner", ownerFolder);
    }
}
