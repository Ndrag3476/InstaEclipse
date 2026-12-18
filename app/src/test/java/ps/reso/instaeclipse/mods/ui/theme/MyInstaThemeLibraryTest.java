package ps.reso.instaeclipse.mods.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import ps.reso.instaeclipse.ui.theme.CuratedPresets;

public class MyInstaThemeLibraryTest {

    @Test
    public void eachLibraryThemeHasExplicitDarkAndLightPalettes() {
        for (int id = 31; id <= 38; id++) {
            ThemePreset dark = ThemePresets.getById(id);
            ThemePreset light = ThemePresets.getById(ThemePresets.VARIANT_OFFSET + id);
            assertEquals(id, dark.id);
            assertEquals(ThemePresets.VARIANT_OFFSET + id, light.id);
            assertFalse("dark " + id, ThemePresets.isLightPreset(id));
            assertTrue("light " + id, ThemePresets.isLightPreset(ThemePresets.VARIANT_OFFSET + id));
            assertTrue(CuratedPresets.isCurated(id));
        }
    }

    @Test
    public void porcelainMatchesMyInstaBytecodeValues() {
        IgThemePalette d = ThemePresets.getById(31).palette;
        assertEquals(0xFF191816, d.background);
        assertEquals(0xFF211F1D, d.surface);
        assertEquals(0xFFF7F2E9, d.primaryText);
        assertEquals(0xFFE6BA96, d.accent);
        IgThemePalette l = ThemePresets.getById(131).palette;
        assertEquals(0xFFF4EFE8, l.background);
        assertEquals(0xFF704D38, l.accent);
    }

    @Test
    public void libraryThemeNamesAreTheMyInstaNames() {
        String[] names = {"Porcelain", "Ocean", "Midnight", "Pastel", "Forest", "Earth", "Amber", "Slate"};
        for (int i = 0; i < names.length; i++) {
            assertEquals(names[i], ThemePresets.getDisplayName(null, 31 + i));
            assertEquals(names[i] + " Light", ThemePresets.getDisplayName(null, 131 + i));
        }
    }
}
