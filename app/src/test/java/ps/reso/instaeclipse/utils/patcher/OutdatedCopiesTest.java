package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OutdatedCopiesTest {
    private static final int APP = 102;
    private static final String COMMIT = "abc1234";

    private static boolean older(String build, boolean appLater) {
        return OutdatedCopies.older(build, appLater, APP, COMMIT);
    }

    @Test public void lowerVersionIsOlderWhateverTheDates() {
        assertTrue(older("459|101.0|abc1234", false));
        assertTrue(older("459|101.3|fff0000", true));
    }

    @Test public void higherVersionIsNeverOlder() {
        assertFalse(older("459|103.0|fff0000", true));
    }

    @Test public void theSameBuildIsNeverOlder() {
        assertFalse(older("459|102.0|abc1234", true));
        assertFalse(older("459|102.0|abc1234", false));
    }

    @Test public void anOverTheAirUpdateIsNotOlder() {
        assertFalse(older("459|102.2|fff0000", true));
    }

    @Test public void anotherCommitIsOlderOnlyWhenTheAppCameLater() {
        assertTrue(older("459|102.0|fff0000", true));
        assertFalse(older("459|102.0|fff0000", false));
    }

    @Test public void nothingKnownFallsBackToTheDates() {
        assertTrue(older(null, true));
        assertFalse(older(null, false));
        assertTrue(older("garbage", true));
        assertFalse(older("459|x.0|abc1234", false));
    }

    private static boolean olderForTestBuild(String build, boolean appLater) {
        return OutdatedCopies.older(build, appLater, 101, COMMIT, true);
    }

    @Test public void aTestBuildAsksAgainForACopyRunningAnUpdate() {
        assertTrue(olderForTestBuild("459|102.2|fff0000", false));
        assertTrue(olderForTestBuild("459|102.2|fff0000", true));
    }

    @Test public void aTestBuildAsksAgainForAnotherCommitWhateverTheVersion() {
        assertTrue(olderForTestBuild("459|101.0|fff0000", true));
        assertTrue(olderForTestBuild("459|102.0|fff0000", true));
        assertFalse(olderForTestBuild("459|101.0|fff0000", false));
    }

    @Test public void aTestBuildIsHappyWithItself() {
        assertFalse(olderForTestBuild("459|101.0|abc1234", true));
    }
}
