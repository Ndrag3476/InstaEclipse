package ps.reso.instaeclipse.mods.feed;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PostCountSpoofRowTest {

    @Test
    public void rowMatchesByItsRealNumbersOnAFirstEdit() {
        String[] shown = {"1", "1", null, ""};
        assertTrue(PostCountSpoof.sameCounts(shown, new long[]{1, 1, -1, 0, 5}, null));
        // a count the model does not report must not rule the row out
        assertTrue(PostCountSpoof.sameCounts(shown, new long[]{1, 1, -1, -1, 5}, null));
    }

    @Test
    public void anotherPostsRowDoesNotMatch() {
        assertFalse(PostCountSpoof.sameCounts(new String[]{"2", "1", null, ""}, new long[]{1, 1, -1, 0, 5}, null));
        assertFalse(PostCountSpoof.sameCounts(new String[]{"2", "1", null, ""}, new long[]{-1, -1, -1, -1, 5}, null));
    }

    @Test
    public void rowMatchesByItsEarlierEditedNumbers() {
        assertTrue(PostCountSpoof.sameCounts(new String[]{"77", "1", null, ""}, new long[]{1, 1, -1, 0, 5}, new int[]{77, -1, -1, -1}));
    }
}
