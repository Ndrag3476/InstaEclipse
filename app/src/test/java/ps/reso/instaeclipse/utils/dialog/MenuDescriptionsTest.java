package ps.reso.instaeclipse.utils.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

import ps.reso.instaeclipse.utils.feature.FeatureCatalog;

public class MenuDescriptionsTest {
    @Test public void everyKeyHasItsOwnDescription() {
        Set<Integer> seen = new HashSet<>();
        for (String k : MenuDescriptions.KEYS) {
            int res = MenuDescriptions.of(k);
            assertNotEquals("no description for " + k, 0, res);
            assertTrue("description reused by " + k, seen.add(res));
        }
    }

    @Test public void catalogSectionsShownInTheMenuHaveDescriptions() {
        for (String s : new String[]{FeatureCatalog.S_FEED, FeatureCatalog.S_REELS, FeatureCatalog.S_STORIES,
                FeatureCatalog.S_PROFILES, FeatureCatalog.S_MESSAGES, FeatureCatalog.S_GESTURES}) {
            assertNotEquals("no description for catalog section " + s, 0, MenuDescriptions.of(s));
        }
    }

    @Test public void unknownKeysHaveNone() {
        assertEquals(0, MenuDescriptions.of(null));
        assertEquals(0, MenuDescriptions.of("nope"));
    }
}
