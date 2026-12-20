package ps.reso.instaeclipse.mods.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CloneResourcesTest {
    private static final String CLONE = "com.instagramclone.android", IG = "com.instagram.android";

    @Test public void asksAgainOnlyForTheClonesOwnMissingNames() {
        assertTrue(CloneResources.askAgain(0, CLONE, CLONE));
        assertFalse("found under the clone's name", CloneResources.askAgain(42, CLONE, CLONE));
        assertFalse("the second lookup must not loop", CloneResources.askAgain(0, IG, CLONE));
        assertFalse("other packages stay as they are", CloneResources.askAgain(0, "android", CLONE));
        assertFalse(CloneResources.askAgain(0, null, CLONE));
        assertFalse("never in the official Instagram", CloneResources.askAgain(0, IG, IG));
    }

    @Test public void cachesOnlyInstagramsOwnNames() {
        assertTrue(CloneResources.cacheable(new Object[]{"tab_bar", "id", CLONE}, CLONE));
        assertTrue(CloneResources.cacheable(new Object[]{"tab_bar", "id", IG}, CLONE));
        assertTrue("full name, no package", CloneResources.cacheable(new Object[]{IG + ":id/tab_bar", null, null}, CLONE));
        assertFalse("ids of other packages can differ per table", CloneResources.cacheable(new Object[]{"title", "id", "android"}, CLONE));
        assertFalse(CloneResources.cacheable(new Object[]{"tab_bar", "id", null}, CLONE));
        assertFalse(CloneResources.cacheable(new Object[]{null, null, null}, CLONE));
    }
}
