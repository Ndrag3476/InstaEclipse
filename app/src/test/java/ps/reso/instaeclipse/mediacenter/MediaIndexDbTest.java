package ps.reso.instaeclipse.mediacenter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaIndexDbTest {

    private Context ctx;
    private MediaIndexDb db;

    @Before public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        ctx.deleteDatabase("mc_test.db");
        db = MediaIndexDb.open(ctx, "mc_test.db");
    }

    @After public void tearDown() { db.close(); }

    private static MediaItem saved(String name) {
        MediaItem it = new MediaItem();
        it.name = name;
        it.uri = "content://x/" + name;
        it.mime = name.endsWith(".mp4") ? "video/mp4" : "image/jpeg";
        it.size = 100;
        return it;
    }

    private static MediaItem failed(String name, String retry, long until) {
        MediaItem it = new MediaItem();
        it.name = name;
        it.status = MediaItem.FAILED;
        it.error = "HTTP 403";
        it.retry = retry;
        it.retryUntil = until;
        return it;
    }

    private MediaItem only() {
        List<MediaItem> all = db.all();
        assertEquals(1, all.size());
        return all.get(0);
    }

    @Test public void savedRowTakesDetailsFromTheName() {
        db.put(saved("alice_reel_3123456789012345678_42_20261218_101010.mp4"));
        MediaItem it = only();
        assertEquals("alice", it.author);
        assertEquals("reel", it.type);
        assertEquals(MediaItem.SAVED, it.status);
        assertEquals(100, it.size);
    }

    @Test public void aLaterFailureNeverReplacesASavedFile() {
        db.put(saved("bob_post_1_2.jpg"));
        db.put(failed("bob_post_1_2.jpg", "{}", Long.MAX_VALUE));
        MediaItem it = only();
        assertEquals(MediaItem.SAVED, it.status);
        assertNull(it.retry);
    }

    @Test public void aSaveReplacesAFailureAndDropsItsLink() {
        db.put(failed("bob_post_1_2.jpg", "{\"u\":1}", System.currentTimeMillis() + 60_000));
        assertEquals(MediaItem.FAILED, only().status);
        assertEquals("{\"u\":1}", only().retry);
        db.put(saved("bob_post_1_2.jpg"));
        MediaItem it = only();
        assertEquals(MediaItem.SAVED, it.status);
        assertNull(it.retry);
        assertNull(it.error);
    }

    @Test public void expiredRetryLinksAreDeleted() {
        db.put(failed("a_post_1_2.jpg", "{\"u\":1}", System.currentTimeMillis() - 1));
        assertNull(only().retry);
        db.put(failed("b_post_3_4.jpg", "{\"u\":2}", 5_000));
        db.purgeRetries(10_000);
        for (MediaItem it : db.all()) assertNull(it.retry);
    }

    @Test public void theNoteFillsMissingPostDetails() {
        db.note("3123456789012345678", "CODE", "a caption", 1_700_000_000_000L, "alice", "77", "me");
        db.put(saved("alice_post_3123456789012345678_42.jpg"));
        MediaItem it = only();
        assertEquals("CODE", it.code);
        assertEquals("a caption", it.caption);
        assertEquals(1_700_000_000_000L, it.takenAt);
        assertEquals("77", it.account);
        assertEquals("me", it.accountName);
    }

    @Test public void folderScanAddsUnknownFilesAndForgetsDeletedOnes() {
        db.put(saved("kept_post_1_2.jpg"));
        db.found("kept_post_1_2.jpg", "content://tree/kept", "image/jpeg", 100, 1000, "T");
        db.found("old_story_5_6.mp4", "content://tree/old", "video/mp4", 200, 1234, "T");
        db.put(failed("never_post_7_8.jpg", null, 0));
        assertEquals(3, db.all().size());
        MediaItem old = null;
        for (MediaItem it : db.all()) if (it.name.startsWith("old")) old = it;
        assertEquals(1234, old.savedAt);
        assertEquals("content://tree/old", old.uri);

        // the old story was deleted in a file manager; the failure has no file and stays
        assertEquals(1, db.forgetMissing("T", Collections.singletonList("kept_post_1_2.jpg")));
        assertEquals(2, db.all().size());
    }

    @Test public void picturesAreKeptByUserNameNewestFirst() {
        db.picture("Bob", "https://a.cdninstagram.com/1.jpg");
        db.picture("bob", "https://a.cdninstagram.com/2.jpg");
        db.picture(null, "https://a.cdninstagram.com/3.jpg");
        assertEquals(1, db.pictures().size());
        assertEquals("https://a.cdninstagram.com/2.jpg", db.pictures().get("bob"));
    }

    @Test public void favouritesAndDelete() {
        long a = db.put(saved("a_post_1_2.jpg"));
        long b = db.put(saved("b_post_3_4.jpg"));
        db.setFavourite(Arrays.asList(a, b), true);
        for (MediaItem it : db.all()) assertTrue(it.favourite);
        db.delete(Collections.singletonList(a));
        assertEquals("b_post_3_4.jpg", only().name);
    }

    @Test public void collectionsHoldFilesAndOutliveNothing() {
        long a = db.put(saved("a_post_1_2.jpg"));
        long b = db.put(saved("b_post_3_4.jpg"));
        long trip = db.newCollection("  Trip  ");
        assertEquals(-1, db.newCollection(" "));
        db.addToCollection(trip, Arrays.asList(a, b));
        db.addToCollection(trip, Collections.singletonList(a)); // twice is once
        assertEquals("Trip", db.collections().get(0).name);
        assertEquals(2, db.collections().get(0).count);
        db.removeFromCollection(trip, Collections.singletonList(b));
        for (MediaItem it : db.all()) assertEquals(it.id == a, it.collections.contains(trip));
        db.delete(Collections.singletonList(a));
        assertEquals(0, db.collections().get(0).count);
        db.renameCollection(trip, "Summer");
        assertEquals("Summer", db.collections().get(0).name);
        db.deleteCollection(trip);
        assertTrue(db.collections().isEmpty());
        assertEquals(1, db.all().size()); // the files stay
    }

    @Test public void lockedFilesStayWhenTheFolderNoLongerHasThem() {
        db.found("a_post_1_2.jpg", "content://x/a", "image/jpeg", 10, 1, "T");
        long id = only().id;
        db.setLocked(id, "/data/locked/a", null);
        MediaItem it = only();
        assertTrue(it.locked);
        assertNull(it.uri);
        assertEquals(0, db.forgetMissing("T", Collections.emptyList()));
        db.found("a_post_1_2.jpg", "content://x/a2", "image/jpeg", 10, 1, "T"); // a leftover copy
        assertNull(only().uri);
        db.setLocked(id, null, "content://x/back");
        assertEquals("content://x/back", only().uri);
        assertTrue(!only().locked);
    }
}
