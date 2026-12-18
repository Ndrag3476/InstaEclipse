package ps.reso.instaeclipse.utils.version;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** SemVer-style comparison for Eclipse release tags (vX.Y.Z[-prerelease][+build]). */
public final class VersionComparator {
    private static final Pattern VERSION = Pattern.compile(
            "^[vV]?(\\d+(?:\\.\\d+)*)(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?$");

    private VersionComparator() {}

    /** Negative if a is older, zero if equal, positive if newer. Stable beats prerelease. */
    public static int compare(String a, String b) {
        Parsed x = parse(a), y = parse(b);
        int n = Math.max(x.core.length, y.core.length);
        for (int i = 0; i < n; i++) {
            long xi = i < x.core.length ? x.core[i] : 0;
            long yi = i < y.core.length ? y.core[i] : 0;
            if (xi != yi) return Long.compare(xi, yi);
        }
        if (x.prerelease == null && y.prerelease == null) return 0;
        if (x.prerelease == null) return 1;
        if (y.prerelease == null) return -1;
        String[] xp = x.prerelease.split("\\.");
        String[] yp = y.prerelease.split("\\.");
        for (int i = 0; i < Math.min(xp.length, yp.length); i++) {
            String p = xp[i], q = yp[i];
            boolean pn = numeric(p), qn = numeric(q);
            int c;
            if (pn && qn) c = compareNumericIdentifier(p, q);
            else if (pn != qn) c = pn ? -1 : 1;
            else c = p.compareTo(q);
            if (c != 0) return c;
        }
        return Integer.compare(xp.length, yp.length);
    }

    private static Parsed parse(String value) {
        if (value == null) return new Parsed(new long[0], null);
        Matcher m = VERSION.matcher(value.trim());
        if (!m.matches()) return new Parsed(new long[0], null);
        String[] parts = m.group(1).split("\\.");
        long[] core = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { core[i] = Long.parseLong(parts[i]); }
            catch (NumberFormatException e) { core[i] = Long.MAX_VALUE; }
        }
        return new Parsed(core, m.group(2));
    }

    private static boolean numeric(String value) {
        if (value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) if (!Character.isDigit(value.charAt(i))) return false;
        return true;
    }

    private static int compareNumericIdentifier(String a, String b) {
        String x = a.replaceFirst("^0+(?!$)", ""), y = b.replaceFirst("^0+(?!$)", "");
        int c = Integer.compare(x.length(), y.length());
        return c != 0 ? c : x.compareTo(y);
    }

    private static final class Parsed {
        final long[] core;
        final String prerelease;
        Parsed(long[] core, String prerelease) { this.core = core; this.prerelease = prerelease; }
    }
}
