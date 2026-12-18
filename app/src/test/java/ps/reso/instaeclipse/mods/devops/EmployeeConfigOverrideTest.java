package ps.reso.instaeclipse.mods.devops;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EmployeeConfigOverrideTest {
    private static final long ID_457 = 36310778801815814L;

    @Test public void forcesOnlyTheLearnedIdWhileDevIsOn() {
        assertTrue(EmployeeConfigOverride.force(true, ID_457, ID_457));
        assertFalse(EmployeeConfigOverride.force(false, ID_457, ID_457));
        assertFalse(EmployeeConfigOverride.force(true, ID_457 + 1, ID_457));
    }

    @Test public void unknownIdForcesNothing() {
        assertFalse(EmployeeConfigOverride.force(true, 0L, 0L));
        assertFalse(EmployeeConfigOverride.force(true, ID_457, 0L));
    }

    @Test public void noCaptureBeforeInstall() {
        assertFalse(EmployeeConfigOverride.beginCapture());
    }
}
