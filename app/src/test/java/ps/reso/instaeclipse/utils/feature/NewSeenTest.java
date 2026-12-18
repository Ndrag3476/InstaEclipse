package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class NewSeenTest {
    @Test public void aPillShowsUntilItsRowWasSeen() {
        assertTrue(NewSeen.showPill(true, "", "hideInstants"));
        String seen = NewSeen.add("", Collections.singleton("hideInstants"));
        assertFalse(NewSeen.showPill(true, seen, "hideInstants"));
        assertTrue(NewSeen.showPill(true, seen, "confirmCalls"));
        assertFalse(NewSeen.showPill(false, "", "oldFeature"));
    }

    @Test public void aSectionKeepsItsPillWhileOneOfItsNewRowsIsUnseen() {
        String seen = NewSeen.add("", Collections.singleton("a"));
        assertTrue(NewSeen.anyUnseen(Arrays.asList("a", "b"), seen));
        seen = NewSeen.add(seen, Collections.singleton("b"));
        assertFalse(NewSeen.anyUnseen(Arrays.asList("a", "b"), seen));
        assertFalse(NewSeen.anyUnseen(Collections.emptyList(), ""));
    }

    @Test public void addingWhatIsAlreadyThereChangesNothing() {
        assertNull(NewSeen.add("a,b", Collections.singleton("a")));
        assertEquals("a,b,c", NewSeen.add("b,a", Collections.singleton("c")));
    }

    @Test public void mergingIsAUnionInEitherOrder() {
        assertEquals("a,b,c", NewSeen.merge("a,c", "b"));
        assertEquals(NewSeen.merge("x,y", "y,z"), NewSeen.merge("y,z", "x,y"));
        assertEquals("a", NewSeen.merge("a", null));
        assertEquals("", NewSeen.merge(null, ""));
    }

    @Test public void aLaterReleaseShowsOnlyItsOwnNewRows() {
        String seenLastRelease = "hideInstants,confirmCalls";
        assertFalse(NewSeen.showPill(true, seenLastRelease, "hideInstants"));
        assertTrue(NewSeen.showPill(true, seenLastRelease, "nextReleaseFeature"));
    }

    @Test public void junkAndOversizeInputIsDropped() {
        assertEquals("ok", NewSeen.merge("ok, ,bad key,<x>", ""));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < NewSeen.MAX_KEYS + 50; i++) many.append("k").append(i).append(',');
        assertEquals(NewSeen.MAX_KEYS, NewSeen.parse(many.toString()).size());
        assertNull(NewSeen.add(many.toString(), Collections.singleton("oneMore")));
    }
}
