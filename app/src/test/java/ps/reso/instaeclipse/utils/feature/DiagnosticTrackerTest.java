package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DiagnosticTrackerTest {
    @Test
    public void reportContainsInstallEvidenceAndFailureDetail() {
        DiagnosticTracker.pending("PendingHook");
        DiagnosticTracker.pass("WorkingHook");
        DiagnosticTracker.fail("BrokenHook", new IllegalStateException("target missing"));
        DiagnosticTracker.skipped("SkippedHook", "debug skip");

        String report = DiagnosticTracker.format();
        assertTrue(report.contains("PASS | WorkingHook"));
        assertTrue(report.contains("FAIL | BrokenHook | IllegalStateException: target missing"));
        assertTrue(report.contains("SKIPPED | SkippedHook | debug skip"));
        assertTrue(report.contains("PENDING | PendingHook"));
    }
}
