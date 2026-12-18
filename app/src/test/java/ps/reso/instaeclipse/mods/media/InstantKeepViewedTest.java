package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class InstantKeepViewedTest {

    public static class FakeMedia {
        private final String id;
        public FakeMedia(String id) { this.id = id; }
        public String getId() { return id; }
    }

    @Test
    public void flagOffNeverCachesAndDoesNotMarkSeen() {
        Set<String> seen = new HashSet<>();
        assertFalse(InstantSaveHook.shouldAutoCache(false, "123", seen));
        assertTrue(seen.isEmpty());
        // Turning the flag on later still caches that same Instant (nothing was marked).
        assertTrue(InstantSaveHook.shouldAutoCache(true, "123", seen));
    }

    @Test
    public void firstViewCachesRebindOfSameInstantDoesNot() {
        Set<String> seen = new HashSet<>();
        assertTrue(InstantSaveHook.shouldAutoCache(true, "42", seen));
        assertFalse(InstantSaveHook.shouldAutoCache(true, "42", seen)); // preload/rebind
        assertTrue(InstantSaveHook.shouldAutoCache(true, "43", seen));  // next Instant
    }

    @Test
    public void missingIdNeverCaches() {
        Set<String> seen = new HashSet<>();
        assertFalse(InstantSaveHook.shouldAutoCache(true, null, seen));
        assertFalse(InstantSaveHook.shouldAutoCache(true, "", seen));
        assertFalse(InstantSaveHook.shouldAutoCache(true, "1", null));
        assertTrue(seen.isEmpty());
    }

    @Test
    public void seenSetIsCappedInsteadOfGrowingForever() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < InstantSaveHook.AUTO_CACHE_SEEN_CAP; i++) {
            assertTrue(InstantSaveHook.shouldAutoCache(true, "id" + i, seen));
        }
        assertEquals(InstantSaveHook.AUTO_CACHE_SEEN_CAP, seen.size());
        // At the cap the set is cleared wholesale, then the new id is recorded (size 1).
        assertTrue(InstantSaveHook.shouldAutoCache(true, "new", seen));
        assertEquals(1, seen.size());
    }

    @Test
    public void instantMediaIdReadsGetId() {
        assertEquals("987", InstantSaveHook.instantMediaId(new FakeMedia("987")));
        assertEquals("987", InstantSaveHook.instantMediaId(new FakeMedia(" 987 ")));
        assertEquals("", InstantSaveHook.instantMediaId(new FakeMedia(null)));
        assertEquals("", InstantSaveHook.instantMediaId(new FakeMedia("")));
        assertEquals("", InstantSaveHook.instantMediaId(new Object()));
        assertEquals("", InstantSaveHook.instantMediaId(null));
    }
}
