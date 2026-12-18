package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Collections;

public class DiagnosticReportTest {
    @Test public void countsWhatIsOnAndNamesWhatFailed() {
        DiagnosticReport r = DiagnosticReport.parse("InstaEclipse\n\nFEATURE HEALTH\n"
                + "INSTALLED | Hide ads | -\nFAILED | Stop videos autoplaying | not found\nNOT_EXERCISED | Lock | -\n"
                + "summary: runtime=0, installed=1, not_exercised=1, failed=1\n\nHOOK INSTALL ATTEMPTS\nFAILED | other | x\n");
        assertEquals(3, r.total);
        assertEquals(Collections.singletonList("Stop videos autoplaying"), r.failed);
    }

    @Test public void nothingToShowWithoutFeatures() {
        assertNull(DiagnosticReport.parse(null));
        assertNull(DiagnosticReport.parse(""));
        assertNull(DiagnosticReport.parse("FEATURE HEALTH\nsummary: failed=0"));
    }
}
