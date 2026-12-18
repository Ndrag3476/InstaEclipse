package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import ps.reso.instaeclipse.utils.feature.NewSeen;

/** Pills seen in Instagram reach the app without dropping the ones seen in the app. */
public class PrefsMergeNewSeenTest {
    private static Map<String, Object> follow(Map<String, Object> ig, Map<String, Object> app) {
        return PrefsMerge.follow(ig, app, Collections.emptyMap(), Collections.singleton(NewSeen.KEY));
    }

    @Test public void bothSidesSetsAreJoinedWhicheverIsNewer() {
        Map<String, Object> ig = new HashMap<>();
        ig.put(NewSeen.KEY, "inInstagram");
        ig.put("__igts_" + NewSeen.KEY, 100L);
        Map<String, Object> app = new HashMap<>();
        app.put(NewSeen.KEY, "inApp");
        app.put("__ts_" + NewSeen.KEY, 500L); // the app's is newer: a plain setting would be kept as is
        assertEquals("inApp,inInstagram", follow(ig, app).get(NewSeen.KEY));
    }

    @Test public void nothingChangesWhenInstagramSawNothingNew() {
        Map<String, Object> ig = new HashMap<>();
        ig.put(NewSeen.KEY, "a");
        Map<String, Object> app = new HashMap<>();
        app.put(NewSeen.KEY, "a,b");
        assertFalse(follow(ig, app).containsKey(NewSeen.KEY));
    }

    @Test public void anInstagramWithoutTheSettingNeverClearsIt() {
        Map<String, Object> app = new HashMap<>();
        app.put(NewSeen.KEY, "a");
        assertFalse(follow(new HashMap<>(), app).containsKey(NewSeen.KEY));
    }

    @Test public void theFirstSetArrivesWhole() {
        Map<String, Object> ig = new HashMap<>();
        ig.put(NewSeen.KEY, "b,a");
        assertEquals("a,b", follow(ig, new HashMap<>()).get(NewSeen.KEY));
    }
}
