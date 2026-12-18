package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/** Companion -> Instagram pull rules (Settings fallback). JVM unit level. */
public class PrefsMergePullTest {

    @Test public void secretsAreNeverExported() {
        Map<String, Object> cache = new HashMap<>();
        cache.put("lockDirectPasscode", "hash");
        cache.put("lockDirectSalt", "salt");
        cache.put("__ts_lockDirectPasscode", 5L);
        cache.put("__ts_lockDirectSalt", 5L);
        cache.put("isGhostSeen", true);
        Map<String, Object> out = PrefsMerge.exportForInstagram(cache);
        assertFalse(out.containsKey("lockDirectPasscode"));
        assertFalse(out.containsKey("lockDirectSalt"));
        assertFalse(out.containsKey("__ts_lockDirectPasscode"));
        assertFalse(out.containsKey("__ts_lockDirectSalt"));
        assertEquals(true, out.get("isGhostSeen"));
    }

    @Test public void stampTravelsWithItsValueOnly() {
        Map<String, Object> cache = new HashMap<>();
        cache.put("isGhostSeen", true);
        cache.put("__ts_isGhostSeen", 42L);
        cache.put("__ts_orphan", 7L);
        Map<String, Object> out = PrefsMerge.exportForInstagram(cache);
        assertEquals(42L, out.get("__ts_isGhostSeen"));
        assertFalse(out.containsKey("__ts_orphan"));
    }

    @Test public void bookkeepingAndWrongTypesDropped() {
        Map<String, Object> cache = new HashMap<>();
        cache.put("__igts_isGhostSeen", 1L);
        cache.put("__applied_isGhostSeen", 1L);
        cache.put("__ts_isGhostSeen", "not-a-long");
        cache.put("someFloat", 1.5f);
        cache.put(IpcSecurity.EXTRA_NONCE, "n");
        cache.put("isGhostSeen", false);
        Map<String, Object> out = PrefsMerge.exportForInstagram(cache);
        assertEquals(1, out.size());
        assertEquals(false, out.get("isGhostSeen"));
    }

    @Test public void oversizedStringDropped() {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i <= PrefsMerge.MAX_PULL_STRING_CHARS; i++) big.append('x');
        Map<String, Object> cache = new HashMap<>();
        cache.put("customFont", big.toString());
        cache.put("theme", "dark");
        Map<String, Object> out = PrefsMerge.exportForInstagram(cache);
        assertFalse(out.containsKey("customFont"));
        assertEquals("dark", out.get("theme"));
    }

    @Test public void entryCapIsHonouredWithoutSplittingPairs() {
        Map<String, Object> cache = new HashMap<>();
        for (int i = 0; i < PrefsMerge.MAX_PULL_ENTRIES; i++) {
            cache.put(String.format("k%05d", i), i);
            cache.put(String.format("__ts_k%05d", i), (long) i + 1);
        }
        Map<String, Object> out = PrefsMerge.exportForInstagram(cache);
        assertTrue(out.size() <= PrefsMerge.MAX_PULL_ENTRIES);
        assertEquals(0, out.size() % 2);
        for (String k : out.keySet()) if (!k.startsWith("__ts_")) assertTrue(out.containsKey("__ts_" + k));
    }

    @Test public void nullAndEmptyFailClosed() {
        assertTrue(PrefsMerge.exportForInstagram(null).isEmpty());
        assertTrue(PrefsMerge.exportForInstagram(new HashMap<>()).isEmpty());
    }

    @Test public void receiverRefilterRejectsInjectedSecret() {
        Map<String, Object> fromWire = new HashMap<>();
        fromWire.put("lockDirectPasscode", "attacker");
        fromWire.put("__ts_lockDirectPasscode", Long.MAX_VALUE);
        fromWire.put("isGhostTyping", true);
        Map<String, Object> out = CompanionSync.filterCompanion(fromWire);
        assertFalse(out.containsKey("lockDirectPasscode"));
        assertEquals(true, out.get("isGhostTyping"));
    }

    /** Read straight from the file, without the companion answering. */
    @Test public void anotherInstagramGetsWhatWasSentNotWhatThePickedOneChanged() {
        Map<String, Object> cache = new HashMap<>();
        cache.put("__shown", "com.instagram.android");
        cache.put("isGhostSeen", false);           // changed since in the picked Instagram
        cache.put("__sent_isGhostSeen", true);
        cache.put("__ts_isGhostSeen", 42L);
        assertEquals(false, PrefsMerge.readableBy("com.instagram.android", cache).get("isGhostSeen"));
        Map<String, Object> clone = PrefsMerge.exportForInstagram(PrefsMerge.readableBy("com.instagramclone.android", cache));
        assertEquals(true, clone.get("isGhostSeen"));
        assertEquals(42L, clone.get("__ts_isGhostSeen"));
        assertEquals(2, clone.size());
    }
}
