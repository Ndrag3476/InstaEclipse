package ps.reso.instaeclipse.mods.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/** Verifies module UI bypass nesting and unwind behavior in {@link IgColorRemapEngine}. */
public class IgColorRemapBypassTest {

    @Test
    public void withBypassRunnableNestsAndUnwinds() {
        assertFalse(IgColorRemapEngine.isBypassing());
        IgColorRemapEngine.withBypass(() -> {
            assertTrue(IgColorRemapEngine.isBypassing());
            IgColorRemapEngine.withBypass(() -> assertTrue(IgColorRemapEngine.isBypassing()));
            assertTrue(IgColorRemapEngine.isBypassing());
        });
        assertFalse(IgColorRemapEngine.isBypassing());
    }

    @Test
    public void withBypassSupplierReturnsValueAndUnwindsOnError() {
        assertFalse(IgColorRemapEngine.isBypassing());
        String result = IgColorRemapEngine.withBypass(() -> {
            assertTrue(IgColorRemapEngine.isBypassing());
            return "ok";
        });
        assertEquals("ok", result);
        assertFalse(IgColorRemapEngine.isBypassing());

        try {
            IgColorRemapEngine.withBypass(() -> {
                assertTrue(IgColorRemapEngine.isBypassing());
                throw new IllegalStateException("boom");
            });
            fail("expected exception");
        } catch (IllegalStateException expected) {
            assertEquals("boom", expected.getMessage());
        }
        assertFalse(IgColorRemapEngine.isBypassing());
    }

    @Test
    public void remapReturnsInputUnchangedWhileBypassing() {
        int sample = 0xFF364751;
        int out = IgColorRemapEngine.withBypass(() -> IgColorRemapEngine.remap(sample));
        assertEquals(sample, out);
    }
}
