package ps.reso.instaeclipse.mods.misc;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OwnAnalyzerCompleteTest {

    @Test
    public void anEmptyListIsWholeOnlyWithNoRows() {
        assertTrue(OwnAnalyzer.isComplete(0, 0));
        // "Suggested for you" under an empty list is not your followers
        assertFalse(OwnAnalyzer.isComplete(0, 10));
    }

    @Test
    public void aSmallGapIsAllowed() {
        assertTrue(OwnAnalyzer.isComplete(500, 500));
        assertTrue(OwnAnalyzer.isComplete(500, 497));
        assertFalse(OwnAnalyzer.isComplete(500, 480));
        assertTrue(OwnAnalyzer.isComplete(10_000, 9_900));
        assertFalse(OwnAnalyzer.isComplete(10_000, 9_899));
    }

    @Test
    public void manyMoreRowsThanTheCountIsNotWhole() {
        assertTrue(OwnAnalyzer.isComplete(3, 6));
        assertFalse(OwnAnalyzer.isComplete(3, 13));
        assertFalse(OwnAnalyzer.isComplete(500, 520));
    }

    @Test
    public void unknownCountIsNeverWhole() {
        assertFalse(OwnAnalyzer.isComplete(-1, 10));
        assertFalse(OwnAnalyzer.isComplete(5, 0));
    }
}
