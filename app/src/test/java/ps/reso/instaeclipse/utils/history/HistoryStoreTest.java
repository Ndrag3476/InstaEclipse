package ps.reso.instaeclipse.utils.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HistoryStoreTest {
    private static final long T = 1_790_000_000_000L, MIN = 60_000L;

    @Rule public TemporaryFolder dir = new TemporaryFolder();
    private HistoryStore store;

    @Before public void open() { store = new HistoryStore(dir.getRoot()); }

    @After public void close() { store.close(); }

    @Test public void sameMediaIsOneEntryAndCountsPerVisit() {
        store.note("1", HistoryRules.POST, "55", "duck", null, T);
        store.note("1", HistoryRules.REEL, "55", null, null, T + MIN);      // still the same visit
        store.note("1", HistoryRules.REEL, "55", null, null, T + 60 * MIN);
        List<HistoryStore.Item> all = store.all("1");
        assertEquals(1, all.size());
        assertEquals(HistoryRules.REEL, all.get(0).kind);
        assertEquals("duck", all.get(0).user); // a missing name doesn't erase the known one
        assertEquals(2, all.get(0).count);
        assertEquals(T, all.get(0).firstSeen);
        assertEquals(T + 60 * MIN, all.get(0).lastSeen);
    }

    @Test public void profileAndMediaWithTheSameNumberStayApart() {
        store.note("1", HistoryRules.PROFILE, "55", "duck", null, T);
        store.note("1", HistoryRules.POST, "55", "duck", null, T + 1);
        assertEquals(2, store.all("1").size());
        assertEquals(HistoryRules.POST, store.all("1").get(0).kind); // newest first
    }

    @Test public void accountsDontSeeEachOther() {
        store.note("1", HistoryRules.POST, "5", "a", null, T);
        store.note("2", HistoryRules.POST, "6", "b", null, T);
        store.clear("1");
        assertTrue(store.all("1").isEmpty());
        assertEquals(1, store.all("2").size());
    }

    @Test public void oldEntriesGoWithTheirPicture() throws Exception {
        store.note("1", HistoryRules.POST, "5", "a", null, T);
        store.savePreview("1", "5", new byte[100]);
        store.note("1", HistoryRules.POST, "6", "a", null, T + 9 * HistoryRules.DAY);
        store.dropBefore(HistoryRules.cutoff(1, T + 9 * HistoryRules.DAY));
        assertEquals(1, store.all("1").size());
        assertFalse(store.previewFile("1", "5").exists());
        store.dropBefore(HistoryRules.cutoff(0, T + 900 * HistoryRules.DAY)); // forever
        assertEquals(1, store.all("1").size());
    }

    @Test public void deletingRemovesThePictureAndALateOneIsNotKept() throws Exception {
        store.note("1", HistoryRules.STORY, "5", "a", null, T);
        store.savePreview("1", "5", new byte[100]);
        assertEquals(100, store.previewSize("1"));
        store.delete("1", store.all("1").get(0));
        assertEquals(0, store.previewSize("1"));
        store.savePreview("1", "5", new byte[100]);
        assertEquals(0, store.previewSize("1"));
    }

    @Test public void theOldestPicturesMakeRoom() throws Exception {
        for (int i = 1; i <= 4; i++) {
            store.note("1", HistoryRules.POST, "" + i, "a", null, T + i);
            store.savePreview("1", "" + i, new byte[100]);
            assertTrue(store.previewFile("1", "" + i).setLastModified(T + i * 1000L));
        }
        store.capPreviews(250);
        assertFalse(store.previewFile("1", "1").exists());
        assertFalse(store.previewFile("1", "2").exists());
        assertTrue(store.previewFile("1", "4").exists());
        assertEquals(4, store.all("1").size());
    }

    @Test public void links() {
        assertEquals("https://www.instagram.com/p/B/", HistoryRules.link(HistoryRules.POST, "1", null, null));
        assertEquals("https://www.instagram.com/reel/B/", HistoryRules.link(HistoryRules.REEL, "1", null, null));
        assertEquals("https://www.instagram.com/stories/duck.1/9/", HistoryRules.link(HistoryRules.STORY, "9", "duck.1", null));
        assertEquals("https://www.instagram.com/stories/highlights/77/", HistoryRules.link(HistoryRules.HIGHLIGHT, "9", "duck", "77"));
        assertEquals("https://www.instagram.com/duck/", HistoryRules.link(HistoryRules.PROFILE, "9", "duck", null));
        assertNull(HistoryRules.link(HistoryRules.STORY, "9", "not a name", null));
    }

    @Test public void idsAndPictureAddresses() {
        assertEquals("123", HistoryRules.pk("123_456"));
        assertNull(HistoryRules.pk("ad_123"));
        assertTrue(HistoryRules.isInstagramPicture("https://scontent-fra5-1.cdninstagram.com/v/x.jpg?a=1"));
        assertFalse(HistoryRules.isInstagramPicture("https://cdninstagram.com.example.org/x.jpg"));
        assertFalse(HistoryRules.isInstagramPicture("http://scontent.cdninstagram.com/x.jpg"));
    }

    @Test public void storiesAreGoneAfterADay() {
        String pk = String.valueOf((T - 1314220021721L) << 23);
        assertFalse(HistoryRules.storyGone(HistoryRules.STORY, pk, T + 60 * MIN));
        assertTrue(HistoryRules.storyGone(HistoryRules.STORY, pk, T + 25 * 60 * MIN));
        assertFalse(HistoryRules.storyGone(HistoryRules.HIGHLIGHT, pk, T + 25 * 60 * MIN));
    }
}
