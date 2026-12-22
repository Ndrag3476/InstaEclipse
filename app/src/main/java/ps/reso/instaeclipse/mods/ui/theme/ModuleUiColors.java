package ps.reso.instaeclipse.mods.ui.theme;

import android.content.Context;
import android.content.res.Configuration;

import ps.reso.instaeclipse.utils.ui.Contrast;

/**
 * Colours for our own views drawn inside Instagram (pop-up menus, small dialogs, search fields,
 * badges). With a full custom theme on they come from its palette, so our UI matches the theme;
 * otherwise they are the neutral greys plus the InstaEclipse rose (DESIGN.md).
 */
public final class ModuleUiColors {

    public final boolean dark;
    /** Card / sheet background. */
    public final int bg;
    /** Raised parts on {@link #bg}: fields, icon tiles, pressed rows. */
    public final int field;
    public final int text;
    public final int sub;
    /** Hairline borders and separators (translucent). */
    public final int line;
    public final int accent;
    public final int onAccent;
    /** A soft accent fill (chips, badges) and the text on it. */
    public final int accentContainer;
    public final int onAccentContainer;
    /** True when the colours come from the custom theme's palette. */
    public final boolean themed;

    private ModuleUiColors(boolean dark, int bg, int field, int text, int sub, int line,
                           int accent, int accentContainer, boolean themed) {
        this.dark = dark;
        this.bg = bg;
        this.field = field;
        this.text = text;
        this.sub = sub;
        this.line = line;
        this.accent = accent;
        this.onAccent = Contrast.on(accent);
        this.accentContainer = accentContainer;
        this.onAccentContainer = Contrast.ensure(dark ? 0xFFFFFFFF : 0xFF000000, accentContainer, 4.5);
        this.themed = themed;
    }

    /** The full theme's palette for the current day/night mode, or null (no theme / accent only). */
    public static IgThemePalette fullPalette() {
        try {
            if (!IgThemeEngine.themeEnabled() || IgThemeEngine.isAccentOnlyMode()) return null;
            return IgThemeEngine.getActivePalette();
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean isNight(Context c) {
        return c != null && (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Colours for a surface shown in {@code c}'s current day/night mode. */
    public static ModuleUiColors of(Context c) {
        return of(isNight(c));
    }

    public static ModuleUiColors of(boolean night) {
        IgThemePalette p = fullPalette();
        if (p != null) {
            int bg = 0xFF000000 | p.surface;
            if (Contrast.ratio(bg, 0xFF000000 | p.background) < 1.08) {
                // Surface equal to the page: lift it a little so the card still reads as a card.
                bg = blend(0xFF000000 | p.background, 0xFF000000 | p.primaryText, 0.06f);
            }
            boolean dark = Contrast.luminance(bg) < 0.18;
            int text = Contrast.ensure(p.primaryText, bg, 7.0);
            int sub = Contrast.ensure(p.secondaryText, bg, 4.5);
            int field = blend(bg, text, dark ? 0.09f : 0.06f);
            int line = (text & 0x00FFFFFF) | (dark ? 0x26000000 : 0x1F000000);
            int accent = Contrast.ensure(IgThemeEngine.accentOr(dark ? 0xFFFFB1C2 : 0xFF9A3D58), bg, 3.0);
            return new ModuleUiColors(dark, bg, field, text, sub, line, accent,
                    blend(bg, accent, dark ? 0.28f : 0.18f), true);
        }
        boolean dark = night;
        int bg = dark ? 0xFF1C2126 : 0xFFFFFFFF;
        int fallbackAccent = dark ? 0xFFFFB1C2 : 0xFF9A3D58;
        int accent = Contrast.ensure(IgThemeEngine.accentOr(fallbackAccent), bg, 3.0);
        boolean accentThemed = accent != fallbackAccent;
        int container = accentThemed ? blend(bg, accent, dark ? 0.28f : 0.18f)
                : (dark ? 0xFF7B2946 : 0xFFFFD9E0);
        return new ModuleUiColors(dark, bg,
                dark ? 0xFF2A3036 : 0xFFF1F2F4,
                dark ? 0xFFF5F5F5 : 0xFF111111,
                dark ? 0xFFB4BAC0 : 0xFF5F6368,
                dark ? 0x33FFFFFF : 0x1F000000,
                accent, container, accentThemed);
    }

    /** Opaque mix of {@code a} toward {@code b} by {@code t} (0..1). */
    public static int blend(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
