package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;

import ps.reso.instaeclipse.BuildConfig;

/** The companion's note about unsupported settings never outlives the Instagram version or module build it is about. */
public class SupportMemoryTest {
    private static final long IG = 386512421L;
    private static final String HERE = SupportMemory.build(IG, 0);

    @Test public void listCountsForTheSameInstagramAndModuleOnly() {
        String stored = SupportMemory.merge(null, HERE, "isGhostTyping,unknown");
        assertEquals(Collections.singleton("isGhostTyping"), SupportMemory.read(stored, IG));
        assertTrue("another Instagram version", SupportMemory.read(stored, IG + 1).isEmpty());
        assertTrue("Instagram not installed", SupportMemory.read(stored, 0).isEmpty());
        String otherApp = IG + "|" + (BuildConfig.VERSION_CODE + 1) + ".0|" + BuildConfig.GIT_SHA + "\nisGhostTyping";
        assertTrue("another app version", SupportMemory.read(otherApp, IG).isEmpty());
        String otherCommit = IG + "|" + BuildConfig.VERSION_CODE + ".0|other\nisGhostTyping";
        assertTrue("another build of the app", SupportMemory.read(otherCommit, IG).isEmpty());
    }

    @Test public void anUpdateDropsTheOldListBeforeItsOwnIsKnown() {
        String stored = SupportMemory.merge(null, HERE, "isGhostTyping");
        String updating = SupportMemory.merge(stored, IG + "|" + BuildConfig.VERSION_CODE + ".7|newer", null);
        assertNull(updating);
        String updated = SupportMemory.merge(updating, IG + "|" + BuildConfig.VERSION_CODE + ".7|newer", "isGhostLive");
        assertEquals(Collections.singleton("isGhostLive"), SupportMemory.read(updated, IG));
    }

    @Test public void aRestartOfTheSameBuildKeepsTheList() {
        String stored = SupportMemory.merge(null, HERE, "isGhostTyping");
        assertEquals(stored, SupportMemory.merge(stored, HERE, null));
        assertEquals("a message without support info changes nothing", stored, SupportMemory.merge(stored, null, null));
        assertTrue(SupportMemory.read(SupportMemory.merge(stored, HERE, ""), IG).isEmpty());
    }

    @Test public void brokenTextIsNothing() {
        for (String s : new String[]{null, "", "x", "a|b\nisGhostTyping", "\nisGhostTyping"})
            assertTrue(SupportMemory.read(s, IG).isEmpty());
    }

    @Test public void itIsNotStoredAsASetting() {
        assertTrue(PrefsMerge.EXCLUDED.contains(SupportMemory.EXTRA_BUILD));
        assertTrue(PrefsMerge.EXCLUDED.contains(SupportMemory.EXTRA_UNSUPPORTED));
    }
}
