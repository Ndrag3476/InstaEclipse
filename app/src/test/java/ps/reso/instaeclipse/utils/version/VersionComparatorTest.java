package ps.reso.instaeclipse.utils.version;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class VersionComparatorTest {
    @Test public void comparesNumericCore() {
        assertTrue(VersionComparator.compare("0.7.1", "0.7.0") > 0);
        assertTrue(VersionComparator.compare("0.10.0", "0.9.9") > 0);
        assertTrue(VersionComparator.compare("0.6.9", "0.7.0") < 0);
        assertEquals(0, VersionComparator.compare("0.7", "0.7.0"));
        assertEquals(0, VersionComparator.compare("v0.7.0+build.4", "0.7.0"));
    }

    @Test public void stableReleaseIsNewerThanSameCorePrerelease() {
        assertTrue(VersionComparator.compare("0.10.0", "0.10.0-beta.1") > 0);
        assertTrue(VersionComparator.compare("0.10.0-rc.1", "0.10.0-beta.9") > 0);
        assertTrue(VersionComparator.compare("0.10.0-beta.2", "0.10.0-beta.1") > 0);
        assertTrue(VersionComparator.compare("0.10.0-beta.10", "0.10.0-beta.2") > 0);
        assertFalse(VersionComparator.compare("0.10.0-beta.1", "0.10.0") > 0);
    }

    @Test public void handlesNullAndMalformedValuesSafely() {
        assertEquals(0, VersionComparator.compare(null, ""));
        assertTrue(VersionComparator.compare("0.0.1", null) > 0);
    }
}
