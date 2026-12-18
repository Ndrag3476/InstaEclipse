package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.ContextThemeWrapper;

import androidx.core.content.ContextCompat;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;

/**
 * Appearance studio plumbing: defaults reproduce the original look, palette
 * overlays remap every ie* token through the theme, and Material 3 flips the
 * glass-effects flag the glass components branch on.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AppearanceThemeTest {

    private Context base;

    @Before
    public void setUp() {
        base = RuntimeEnvironment.getApplication();
        base.getSharedPreferences("ie_appearance", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private Context themed(Appearance.Palette palette, Appearance.Style style, boolean amoled) {
        Appearance.setPalette(base, palette);
        Appearance.setStyle(base, style);
        Appearance.setAmoled(base, amoled);
        ContextThemeWrapper ctx = new ContextThemeWrapper(base, R.style.Theme_InstaEclipse);
        if (palette != Appearance.Palette.ECLIPSE) {
            ctx.getTheme().applyStyle(palette.overlay, true);
        }
        if (style == Appearance.Style.MATERIAL3) {
            ctx.getTheme().applyStyle(R.style.ThemeOverlay_IE_Style_Material3, true);
        }
        if (amoled) {
            ctx.getTheme().applyStyle(R.style.ThemeOverlay_IE_Amoled, true);
        }
        return ctx;
    }

    @Test
    public void defaults() {
        assertEquals(Appearance.Palette.ECLIPSE, Appearance.palette(base));
        assertEquals(Appearance.Style.MATERIAL3, Appearance.style(base));
        assertTrue(Appearance.glassOutlines(base));
        assertEquals(Appearance.ThemeMode.SYSTEM, Appearance.themeMode(base));
        assertTrue(Appearance.screenAnimations(base));
        assertEquals(50, Appearance.glassClarity(base));
        assertEquals(1.0f, Appearance.glassBlurFactor(base), 0.001f);
        assertFalse(Appearance.amoled(base));
        assertEquals(100, Appearance.animationSpeed(base));
        assertEquals(100, Appearance.interfaceSize(base));
        Context ctx = themed(Appearance.Palette.ECLIPSE, Appearance.Style.GLASS, false);
        assertEquals(ContextCompat.getColor(base, R.color.ie_primary),
                Appearance.color(ctx, R.attr.iePrimary));
        assertTrue(Appearance.glassEffects(ctx));
        assertFalse(Appearance.isMaterial3(ctx));
    }

    @Test
    public void paletteRemapsTokens() {
        Context ctx = themed(Appearance.Palette.FOREST, Appearance.Style.GLASS, false);
        assertEquals(ContextCompat.getColor(base, R.color.ie_forest_primary),
                Appearance.color(ctx, R.attr.iePrimary));
        assertEquals(ContextCompat.getColor(base, R.color.ie_forest_background),
                Appearance.color(ctx, R.attr.ieBackground));
        assertEquals(ContextCompat.getColor(base, R.color.ie_forest_on_surface),
                Appearance.color(ctx, R.attr.ieOnSurface));
        assertEquals(ContextCompat.getColor(base, R.color.ie_forest_glass_fill),
                Appearance.color(ctx, R.attr.ieGlassFill));
        // Status colors are palette-independent by design.
        assertEquals(ContextCompat.getColor(base, R.color.ie_ok),
                Appearance.color(ctx, R.attr.ieOk));
    }

    @Test
    public void everyPaletteApplies() {
        for (Appearance.Palette palette : Appearance.Palette.values()) {
            Context ctx = themed(palette, Appearance.Style.GLASS, false);
            assertEquals("primary for " + palette,
                    ContextCompat.getColor(base, palette.swatch),
                    Appearance.color(ctx, R.attr.iePrimary));
        }
    }

    @Test
    public void wallpaperPaletteGeneratesDarkScheme() {
        // Dynamic color is a separate switch now, not a palette swatch.
        Appearance.setDynamicColor(base, true);
        Appearance.setThemeMode(base, Appearance.ThemeMode.DARK);
        Context ctx = themed(Appearance.Palette.ECLIPSE, Appearance.Style.MATERIAL3, false);
        assertTrue(Appearance.dynamicColor(base));
        int primary = Appearance.color(ctx, R.attr.iePrimary);
        int background = Appearance.color(ctx, R.attr.ieBackground);
        int eclipse = ContextCompat.getColor(base, R.color.ie_primary);
        assertTrue(primary != eclipse);
        // Dark scheme: background stays near-black, primary readable on it.
        double lum = (0.299 * android.graphics.Color.red(background)
                + 0.587 * android.graphics.Color.green(background)
                + 0.114 * android.graphics.Color.blue(background)) / 255.0;
        assertTrue("background lum " + lum, lum < 0.25);
        assertTrue(Appearance.wallpaperSeed(base) != 0);
    }

    @Test
    public void material3DisablesGlassEffects() {
        Context ctx = themed(Appearance.Palette.OCEAN, Appearance.Style.MATERIAL3, false);
        assertTrue(Appearance.isMaterial3(ctx));
        assertFalse(Appearance.glassEffects(ctx));
        assertFalse(Appearance.glassOutlinesVisible(ctx));
        // Palette still applies under Material 3.
        assertEquals(ContextCompat.getColor(base, R.color.ie_ocean_primary),
                Appearance.color(ctx, R.attr.iePrimary));
    }

    @Test
    public void amoledForcesPureBlackBase() {
        Context ctx = themed(Appearance.Palette.AMBER, Appearance.Style.GLASS, true);
        assertEquals(0xFF000000, Appearance.color(ctx, R.attr.ieBackground));
        assertEquals(0xFF000000, Appearance.color(ctx, R.attr.ieSurface));
        // Accent untouched.
        assertEquals(ContextCompat.getColor(base, R.color.ie_amber_primary),
                Appearance.color(ctx, R.attr.iePrimary));
    }

    @Test
    public void aStoredGlassStyleStaysReadableButIsNotUsed() {
        Appearance.setStyle(base, Appearance.Style.GLASS);
        assertEquals("GLASS", base.getSharedPreferences("ie_appearance", Context.MODE_PRIVATE).getString("style", null));
        assertEquals(Appearance.Style.MATERIAL3, Appearance.style(base));
    }

    @Test
    public void theNavigationBarFollowsTheTab() {
        org.robolectric.android.controller.ActivityController<ps.reso.instaeclipse.MainActivity> controller =
                org.robolectric.Robolectric.buildActivity(ps.reso.instaeclipse.MainActivity.class).setup();
        ps.reso.instaeclipse.MainActivity activity = controller.get();
        com.google.android.material.bottomnavigation.BottomNavigationView nav = activity.findViewById(R.id.bottom_navigation);
        assertEquals(android.view.View.VISIBLE, nav.getVisibility());
        activity.selectTab(R.id.nav_help);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(R.id.nav_help, nav.getSelectedItemId());
        controller.pause().stop().destroy();
    }

    @Test
    public void lightModeUsesLightPaletteOverlay() {
        Appearance.setThemeMode(base, Appearance.ThemeMode.LIGHT);
        assertFalse(Appearance.isNight(base));
        Context ctx = new android.view.ContextThemeWrapper(base, R.style.Theme_InstaEclipse);
        ctx.getTheme().applyStyle(Appearance.Palette.ECLIPSE.lightOverlay, true);
        assertEquals(ContextCompat.getColor(base, R.color.ie_eclipse_light_background),
                Appearance.color(ctx, R.attr.ieBackground));
        assertEquals(ContextCompat.getColor(base, R.color.ie_eclipse_light_on_surface),
                Appearance.color(ctx, R.attr.ieOnSurface));
        // Status colors are the darkened light variants, not the dark-theme ones.
        assertEquals(ContextCompat.getColor(base, R.color.ie_eclipse_light_warn),
                Appearance.color(ctx, R.attr.ieWarn));
    }

    @Test
    public void invalidStoredValuesFallBackToDefaults() {
        base.getSharedPreferences("ie_appearance", Context.MODE_PRIVATE).edit()
                .putString("palette", "NOPE").putString("style", "NOPE2")
                .putInt("anim_speed", 9999).putInt("interface_size", 1).commit();
        assertEquals(Appearance.Palette.ECLIPSE, Appearance.palette(base));
        assertEquals(Appearance.Style.MATERIAL3, Appearance.style(base));
        assertEquals(150, Appearance.animationSpeed(base));
        assertEquals(85, Appearance.interfaceSize(base));
    }
}
