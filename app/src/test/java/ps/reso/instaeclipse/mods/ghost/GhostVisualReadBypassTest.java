package ps.reso.instaeclipse.mods.ghost;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

public class GhostVisualReadBypassTest {

    @After
    public void tearDown() {
        GhostVisualReadBypass.clock = () -> System.nanoTime() / 1_000_000L;
        GhostVisualReadBypass.resetForTest();
    }

    @Test
    public void threadScopedBypassMatchesPathAndExpires() {
        final long[] now = { 10_000L };
        GhostVisualReadBypass.clock = () -> now[0];

        assertFalse(GhostVisualReadBypass.isAnyActive());
        assertFalse(GhostVisualReadBypass.isAllowedThread("340282366841710300949128123456"));

        GhostVisualReadBypass.allowThread("340282366841710300949128123456");
        assertTrue(GhostVisualReadBypass.isAnyActive());
        assertTrue(GhostVisualReadBypass.isAllowedThread("340282366841710300949128123456"));
        assertTrue(GhostVisualReadBypass.isAllowedPath(
                "/api/v1/direct_v2/visual_threads/340282366841710300949128123456/item_seen/"));
        assertFalse(GhostVisualReadBypass.isAllowedPath(
                "/api/v1/direct_v2/visual_threads/999999999999/item_seen/"));

        now[0] += GhostVisualReadBypass.WINDOW_MS + 1;
        assertFalse(GhostVisualReadBypass.isAllowedThread("340282366841710300949128123456"));
        assertFalse(GhostVisualReadBypass.isAllowedPath(
                "/api/v1/direct_v2/visual_threads/340282366841710300949128123456/item_seen/"));
        assertFalse(GhostVisualReadBypass.isAnyActive());
    }
}
