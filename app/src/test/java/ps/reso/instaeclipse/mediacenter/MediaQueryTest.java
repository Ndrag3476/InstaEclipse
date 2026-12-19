package ps.reso.instaeclipse.mediacenter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

public class MediaQueryTest {

    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    private static final long DAY = 86_400_000L;
    private static final long T0 = 1_797_000_000_000L - (1_797_000_000_000L % DAY); // a UTC midnight

    private static MediaItem item(String name, String mime, long at, long size) {
        MediaItem m = new MediaItem();
        m.name = name;
        m.mime = mime;
        m.savedAt = at;
        m.size = size;
        return m.fillFromName();
    }

    private static List<MediaItem> sample() {
        List<MediaItem> l = new ArrayList<>();
        l.add(item("anna_post_100_1_1of3.jpg", "image/jpeg", T0 + 1000, 10));
        l.add(item("anna_post_100_1_2of3.mp4", "video/mp4", T0 + 1000, 20));
        l.add(item("anna_post_100_1_3of3.jpg", "image/jpeg", T0 + 1000, 30));
        l.add(item("bob_reel_200_2.mp4", "video/mp4", T0 + 5000, 100));
        l.add(item("bob_story_300_2_audio.m4a", "audio/mp4", T0 - DAY + 10, 5));
        MediaItem failed = item("cat_post_400_3.jpg", "image/jpeg", T0 - DAY, 0);
        failed.status = MediaItem.FAILED;
        l.add(failed);
        return l;
    }

    @Test public void groupsByDayNewestFirstAndFoldsAlbums() {
        MediaQuery.Result r = MediaQuery.run(sample(), MediaQuery.Filter.ALL, null, null, null, UTC);
        assertEquals(2, r.days.size());
        assertEquals(T0, r.days.get(0).day);
        assertEquals(2, r.days.get(0).tiles.size());
        assertEquals("bob_reel_200_2.mp4", r.days.get(0).tiles.get(0).item.name);
        MediaQuery.Tile album = r.days.get(0).tiles.get(1);
        assertEquals(3, album.count());
        assertEquals(1, album.item.slide);
        // viewer order: reel, then the album in slide order, then yesterday
        assertEquals(5, r.items.size());
        assertEquals("anna_post_100_1_2of3.mp4", r.items.get(2).name);
        assertEquals(165, r.bytes);
    }

    @Test public void anAlbumSavedSlideBySlideShowsItsFirstSlide() {
        List<MediaItem> l = new ArrayList<>();
        // a "Download all" saves the slides a few ms apart, so the last slide is the newest file
        l.add(item("jo_post_500_7_1of2_original.jpg", "image/jpeg", T0 + 100, 10));
        l.add(item("jo_post_500_7_2of2_original.jpg", "image/jpeg", T0 + 210, 10));
        MediaQuery.Result r = MediaQuery.run(l, MediaQuery.Filter.ALL, null, null, null, UTC);
        MediaQuery.Tile album = r.days.get(0).tiles.get(0);
        assertEquals(1, r.days.get(0).tiles.size());
        assertEquals(1, album.item.slide);
        assertEquals(0, r.items.indexOf(album.item));
    }

    @Test public void filters() {
        List<MediaItem> s = sample();
        assertEquals(2, MediaQuery.run(s, MediaQuery.Filter.PHOTOS, null, null, null, UTC).items.size());
        assertEquals(2, MediaQuery.run(s, MediaQuery.Filter.VIDEOS, null, null, null, UTC).items.size());
        assertEquals(1, MediaQuery.run(s, MediaQuery.Filter.AUDIO, null, null, null, UTC).items.size());
        assertEquals(1, MediaQuery.run(s, MediaQuery.Filter.FAILED, null, null, null, UTC).items.size());
        assertEquals(0, MediaQuery.run(s, MediaQuery.Filter.FAVOURITES, null, null, null, UTC).items.size());
        s.get(3).favourite = true;
        assertEquals(1, MediaQuery.run(s, MediaQuery.Filter.FAVOURITES, null, null, null, UTC).items.size());
    }

    @Test public void searchByAuthorCaptionAndType() {
        List<MediaItem> s = sample();
        s.get(3).caption = "Sunset at the beach";
        assertEquals(3, MediaQuery.run(s, MediaQuery.Filter.ALL, "@anna", null, null, UTC).items.size());
        assertEquals(1, MediaQuery.run(s, MediaQuery.Filter.ALL, "BEACH sunset", null, null, UTC).items.size());
        assertEquals(1, MediaQuery.run(s, MediaQuery.Filter.ALL, "reel", null, null, UTC).items.size());
        java.util.Map<MediaName.Source, String> words = new java.util.EnumMap<>(MediaName.Source.class);
        words.put(MediaName.Source.STORY, "Geschichte");
        assertEquals(1, MediaQuery.run(s, MediaQuery.Filter.ALL, "geschichte", null, words, UTC).items.size());
        assertEquals(0, MediaQuery.run(s, MediaQuery.Filter.ALL, "nobody", null, null, UTC).items.size());
    }

    @Test public void byAccountKeepsOlderItemsEverywhere() {
        List<MediaItem> s = sample();
        s.get(3).account = "111";
        s.get(4).account = "222";
        MediaQuery.Result mine = MediaQuery.run(s, MediaQuery.Filter.ALL, null, "111", null, UTC);
        assertEquals(4, mine.items.size()); // the reel + the 3 album files without an account
        assertTrue(MediaQuery.matchesAccount(s.get(0), "222"));
        assertFalse(MediaQuery.matchesAccount(s.get(3), "222"));
        assertEquals(5, MediaQuery.run(s, MediaQuery.Filter.ALL, null, null, null, UTC).items.size());
    }

    @Test public void sizes() {
        assertEquals("512 B", MediaQuery.size(512));
        assertEquals("2 KB", MediaQuery.size(2048));
        assertEquals("1.5 MB", MediaQuery.size(1536 * 1024));
        assertEquals("1.5 GB", MediaQuery.size(1536L * 1024 * 1024));
    }

    @Test public void sideMenuChoicesNarrowTheGrid() {
        List<MediaItem> l = sample();
        l.add(item("dan_instant_500_4.jpg", "image/jpeg", T0 + 2000, 7));
        MediaItem locked = item("eve_post_600_5.jpg", "image/jpeg", T0 + 3000, 9);
        locked.locked = true;
        l.add(locked);
        l.get(3).collections.add(7L); // bob's reel

        MediaQuery.Options o = new MediaQuery.Options();
        o.source = MediaName.Source.INSTANT;
        assertEquals(1, MediaQuery.count(l, o));
        o.source = null;
        o.author = "BOB";
        assertEquals(2, MediaQuery.count(l, o));
        o.author = null;
        o.collection = 7L;
        assertEquals(1, MediaQuery.count(l, o));
        o.collection = null;
        // locked files show only in the locked folder
        assertEquals(6, MediaQuery.count(l, o));
        o.locked = true;
        assertEquals(1, MediaQuery.count(l, o));

        List<MediaQuery.Person> people = MediaQuery.people(l, new MediaQuery.Options());
        assertEquals("anna", people.get(0).author);
        assertEquals(3, people.get(0).count);
        assertEquals(60, people.get(0).bytes);
        assertEquals(3, people.size()); // anna, bob, dan (the failed and the locked are not shown)
    }

    @Test public void sortsByPostDateWhenAsked() {
        long now = T0 + DAY;
        List<MediaItem> l = new ArrayList<>();
        MediaItem older = item("a_post_1_1.jpg", "image/jpeg", T0 + 9000, 1); // saved last, posted long ago
        older.takenAt = T0 - 30 * DAY;
        MediaItem newer = item("b_post_2_1.jpg", "image/jpeg", T0 + 1000, 1);
        newer.takenAt = T0 - DAY;
        l.add(older);
        l.add(newer);
        MediaQuery.Options o = new MediaQuery.Options();
        assertEquals("a_post_1_1.jpg", MediaQuery.run(l, o, null, UTC, now).items.get(0).name);
        o.byPosted = true;
        MediaQuery.Result r = MediaQuery.run(l, o, null, UTC, now);
        assertEquals("b_post_2_1.jpg", r.items.get(0).name);
        assertEquals(2, r.days.size());
        assertEquals(T0 - 30 * DAY, r.days.get(1).day);
    }

    @Test public void postTimeFromTheMediaNumber() {
        long now = 1_797_000_000_000L;
        long pk = 3_500_000_000_000_000_000L;
        assertEquals((pk >> 23) + 1314220021721L, MediaName.postedAt(pk + "_123", now));
        assertEquals(0, MediaName.postedAt("12345", now));
        assertEquals(0, MediaName.postedAt(null, now));
        assertEquals(0, MediaName.postedAt("9223372036854775807", now)); // in the future
        assertEquals(MediaName.Source.INSTANT, MediaName.parse("dan_instant_500_4.jpg").source);
    }
}
