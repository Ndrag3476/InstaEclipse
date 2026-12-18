package ps.reso.instaeclipse.utils.crash;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34, manifest = org.robolectric.annotation.Config.NONE)
public class CrashRawFileTest {
    @Test public void onlySavedWhenAskedFor() {
        byte[] raw = new byte[10];
        assertNull(CrashReportProvider.allowedRaw(raw, false));
        assertSame(raw, CrashReportProvider.allowedRaw(raw, true));
        assertNull(CrashReportProvider.allowedRaw(null, true));
        assertNull(CrashReportProvider.allowedRaw(new byte[CrashReportProvider.MAX_RAW_BYTES + 1], true));
    }
}
