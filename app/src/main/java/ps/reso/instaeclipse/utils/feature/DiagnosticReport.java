package ps.reso.instaeclipse.utils.feature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What the companion needs from the report a running Instagram sends: how many are on, which failed. */
public final class DiagnosticReport {
    /** Names of the features that failed, as shown in the menu. */
    public final List<String> failed;
    /** Features that are switched on in Instagram. */
    public final int total;

    private DiagnosticReport(List<String> failed, int total) {
        this.failed = Collections.unmodifiableList(failed);
        this.total = total;
    }

    /** Reads the "FEATURE HEALTH" lines, {@code STATE | name | reason}. Null when there are none. */
    public static DiagnosticReport parse(String report) {
        if (report == null) return null;
        List<String> failed = new ArrayList<>();
        int total = 0;
        boolean inHealth = false;
        for (String line : report.split("\n")) {
            if (line.startsWith("FEATURE HEALTH")) {
                inHealth = true;
                continue;
            }
            if (line.startsWith("summary:")) break;
            if (!inHealth) continue;
            String[] parts = line.split(" \\| ");
            if (parts.length < 2) continue;
            total++;
            if (FeatureStatusTracker.HealthState.FAILED.name().equals(parts[0].trim())) failed.add(parts[1].trim());
        }
        return total == 0 ? null : new DiagnosticReport(failed, total);
    }
}
