package ps.reso.instaeclipse.share;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** The share target passes on any Instagram link; Instagram decides what it holds. */
public class ShareLinkTest {

    @Test public void postAndReelLinksStillPass() {
        assertEquals("https://www.instagram.com/p/C0deAbc123x/?igsh=abc",
                ShareDownloadActivity.matchLink("Look https://www.instagram.com/p/C0deAbc123x/?igsh=abc nice"));
        assertEquals("https://instagram.com/reel/AbC_-12/",
                ShareDownloadActivity.matchLink("https://instagram.com/reel/AbC_-12/"));
        assertEquals("http://m.instagram.com/user/tv/xyz",
                ShareDownloadActivity.matchLink("http://m.instagram.com/user/tv/xyz"));
    }

    @Test public void otherInstagramLinkShapesReachInstagram() {
        assertEquals("https://www.instagram.com/share/BAx9Zk2",
                ShareDownloadActivity.matchLink("https://www.instagram.com/share/BAx9Zk2"));
        assertEquals("https://instagr.am/p/C0de/", ShareDownloadActivity.matchLink("https://instagr.am/p/C0de/"));
        assertEquals("https://www.instagram.com/stories/someone/3712345678901234567/",
                ShareDownloadActivity.matchLink("https://www.instagram.com/stories/someone/3712345678901234567/"));
    }

    @Test public void otherHostsAndBareHostsDont() {
        assertNull(ShareDownloadActivity.matchLink("https://example.com/p/C0de/"));
        assertNull(ShareDownloadActivity.matchLink("https://instagram.com.evil.example/p/C0de/"));
        assertNull(ShareDownloadActivity.matchLink("https://www.instagram.com/"));
        assertNull(ShareDownloadActivity.matchLink("no link here"));
        assertNull(ShareDownloadActivity.matchLink(null));
    }
}
