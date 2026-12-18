package ps.reso.instaeclipse.compat;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Once the legacy entry marks the dual bridge
 * unsupported, {@link XposedBridge#framework()} must fail immediately with the unsupported
 * message - never the "not attached" message that would enter the 8-second attach retry in
 * {@link XposedBridge#hookMethod}. This is checked on the JVM only.
 */
public class LegacyUnsupportedTest {

    @Before public void markUnsupported() {
        XposedBridge.attach(null);
        ps.reso.instaeclipse.xposedcompat.XposedBridge.markLegacyUnsupported();
    }

    @After public void reset() throws Exception {
        Field f = ps.reso.instaeclipse.xposedcompat.XposedBridge.class
                .getDeclaredField("legacyUnsupported");
        f.setAccessible(true);
        f.setBoolean(null, false);
        XposedBridge.attach(null);
    }

    @Test public void frameworkFastFailsWithUnsupportedMessage() {
        try {
            XposedBridge.framework();
            fail("framework() must throw when legacy is marked unsupported and nothing is attached");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("unsupported in 1.0.0"));
            assertTrue(e.getMessage(), e.getMessage().contains("libxposed API 102 is required"));
            assertFalse(e.getMessage(), e.getMessage().contains("not attached"));
        }
    }

    @Test public void hookMethodFastFailsWithoutRetryBurn() throws Exception {
        Method m = String.class.getMethod("isEmpty");
        long start = System.nanoTime();
        try {
            XposedBridge.hookMethod(m, new XC_MethodHook() {});
            fail("hookMethod must throw when legacy is marked unsupported");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("unsupported in 1.0.0"));
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue("hookMethod burned the attach retry: " + elapsedMs + "ms", elapsedMs < 4_000);
    }
}
