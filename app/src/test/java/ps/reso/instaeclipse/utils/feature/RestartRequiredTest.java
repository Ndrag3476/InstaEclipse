package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RestartRequiredTest {

    private static final String NOTE = "Restart Instagram to apply";

    @Test
    public void installTimeFeaturesAreListed() {
        // The custom theme is not restart-required any more: ThemeRefresh recreates the current
        // activity when a theme key arrives from the companion.
        for (String k : new String[] {"customFontEnabled", "customEmojiEnabled",
                "disableVideoAutoPlay", "customStoryRingSize"}) {
            assertTrue(k, RestartRequired.isRestartRequired(k));
        }
        assertFalse(RestartRequired.isRestartRequired("enableGhostMode"));
        assertFalse(RestartRequired.isRestartRequired(null));
    }

    @Test
    public void customThemeAppliesWithoutARestart() {
        String label = "Custom theme";
        assertEquals(label, RestartRequired.withNote(label, "customThemeEnabled", NOTE));
    }

    @Test
    public void noteIsAppendedOnlyForRestartKeys() {
        assertEquals("Custom font (" + NOTE + ")", RestartRequired.withNote("Custom font", "customFontEnabled", NOTE));
        assertEquals("Ghost mode", RestartRequired.withNote("Ghost mode", "enableGhostMode", NOTE));
    }

    @Test
    public void noteIsNeverDoubled() {
        String once = RestartRequired.withNote("Story ring size", "customStoryRingSize", NOTE);
        assertEquals(once, RestartRequired.withNote(once, "customStoryRingSize", NOTE));
        assertEquals("Always Show Full Captions (restart IG)",
                RestartRequired.withNote("Always Show Full Captions (restart IG)", "expandCaptions", NOTE));
        // A translated label with its own hint gets no second one.
        assertEquals("Mostrar legendas completas (reinicie o Instagram)",
                RestartRequired.withNote("Mostrar legendas completas (reinicie o Instagram)", "expandCaptions",
                        "Reinicie o Instagram para aplicar"));
    }
}
