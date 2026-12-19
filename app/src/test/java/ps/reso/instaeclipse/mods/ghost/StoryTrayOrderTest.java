package ps.reso.instaeclipse.mods.ghost;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

public class StoryTrayOrderTest {

    /** Stands in for Instagram's reel: an id and a seen check taking the session. */
    public static final class Reel {
        final String id;
        boolean seen;

        Reel(String id, boolean seen) {
            this.id = id;
            this.seen = seen;
        }

        public boolean seen(Object session) {
            return seen;
        }

        @Override
        public String toString() {
            return id;
        }
    }

    private static final Object SESSION = new Object();
    private static final String ME = "100";

    private static Method seenCheck() throws Exception {
        return Reel.class.getMethod("seen", Object.class);
    }

    private static List<String> ids(List<Object> list) {
        List<String> out = new ArrayList<>();
        for (Object o : list) out.add(o.toString());
        return out;
    }

    @Test
    public void unseenFirstThenSeenKeepingOrder() throws Exception {
        List<Object> tray = Arrays.asList(
                new Reel("a", true), new Reel("b", false), new Reel("c", true),
                new Reel("d", false), new Reel("e", false), new Reel("f", true));
        List<Object> out = StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME);
        assertEquals(Arrays.asList("b", "d", "e", "a", "c", "f"), ids(out));
    }

    @Test
    public void ownStoryStaysFirstEvenWhenSeen() throws Exception {
        List<Object> tray = Arrays.asList(
                new Reel(ME, true), new Reel("a", true), new Reel("b", false));
        List<Object> out = StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME);
        assertEquals(Arrays.asList(ME, "b", "a"), ids(out));
    }

    @Test
    public void addToStoryPlaceholderStaysFirst() throws Exception {
        List<Object> tray = Arrays.asList(
                new Reel("add_to_story", false), new Reel("a", true), new Reel("b", false));
        List<Object> out = StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME);
        assertEquals(Arrays.asList("add_to_story", "b", "a"), ids(out));
    }

    @Test
    public void alreadyOrderedIsLeftAlone() throws Exception {
        List<Object> tray = Arrays.asList(
                new Reel(ME, true), new Reel("a", false), new Reel("b", true));
        assertNull(StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME));
    }

    @Test
    public void foreignItemsAreKeptWithUnseen() throws Exception {
        List<Object> tray = Arrays.asList(new Reel("a", true), "live", new Reel("b", false));
        List<Object> out = StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME);
        assertEquals(Arrays.asList("live", "b", "a"), ids(out));
    }

    @Test
    public void storyWatchedInThisRunStaysInPlace() throws Exception {
        Reel a = new Reel("a", false), b = new Reel("b", false), c = new Reel("c", true);
        List<Object> tray = Arrays.asList(a, b, c);
        java.util.Map<Object, Boolean> atLoad = new HashMap<>();
        assertNull(StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME, atLoad));
        // "a" is watched and the viewer closes: the tray is read or reloaded, nothing moves.
        a.seen = true;
        assertNull(StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME, atLoad));
        // Next start of Instagram: now it goes with the seen ones.
        atLoad.clear();
        List<Object> out = StoryTrayOrderHook.order(tray, SESSION, seenCheck(), ME, atLoad);
        assertEquals(Arrays.asList("b", "a", "c"), ids(out));
    }
}
