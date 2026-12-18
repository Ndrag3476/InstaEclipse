package ps.reso.instaeclipse.ui.glass;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.TypedValue;

import java.util.HashMap;
import java.util.Map;

import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.ui.Contrast;

/**
 * Companion-only appearance settings: light or dark, wallpaper colours, pure black, text size and
 * motion. Stored in a private preferences file and never synced into Instagram. Activities call
 * {@link #applyTheme} before and {@link #apply} after {@code super.onCreate}, before inflating.
 */
public final class Appearance {

    private Appearance() { }

    private static final String PREFS = "ie_appearance";

    public enum Palette {
        // Eclipse OLED dark is the base theme itself: no overlay. Light needs one.
        ECLIPSE(0, R.style.ThemeOverlay_IE_Palette_EclipseLight, R.color.ie_primary, R.string.appearance_palette_eclipse),
        MIDNIGHT(R.style.ThemeOverlay_IE_Palette_Midnight, R.style.ThemeOverlay_IE_Palette_MidnightLight, R.color.ie_midnight_primary, R.string.appearance_palette_midnight),
        FOREST(R.style.ThemeOverlay_IE_Palette_Forest, R.style.ThemeOverlay_IE_Palette_ForestLight, R.color.ie_forest_primary, R.string.appearance_palette_forest),
        OCEAN(R.style.ThemeOverlay_IE_Palette_Ocean, R.style.ThemeOverlay_IE_Palette_OceanLight, R.color.ie_ocean_primary, R.string.appearance_palette_ocean),
        PORCELAIN(R.style.ThemeOverlay_IE_Palette_Porcelain, R.style.ThemeOverlay_IE_Palette_PorcelainLight, R.color.ie_porcelain_primary, R.string.appearance_palette_porcelain),
        AMBER(R.style.ThemeOverlay_IE_Palette_Amber, R.style.ThemeOverlay_IE_Palette_AmberLight, R.color.ie_amber_primary, R.string.appearance_palette_amber),
        SLATE(R.style.ThemeOverlay_IE_Palette_Slate, R.style.ThemeOverlay_IE_Palette_SlateLight, R.color.ie_slate_primary, R.string.appearance_palette_slate),
        PASTEL(R.style.ThemeOverlay_IE_Palette_Pastel, R.style.ThemeOverlay_IE_Palette_PastelLight, R.color.ie_pastel_primary, R.string.appearance_palette_pastel),
        // Seed palettes from the Material 3 Expressive picker seeds.
        VERDANT(R.style.ThemeOverlay_IE_Palette_Verdant, R.style.ThemeOverlay_IE_Palette_VerdantLight, R.color.ie_verdant_primary, R.string.appearance_palette_verdant),
        VIOLET(R.style.ThemeOverlay_IE_Palette_Violet, R.style.ThemeOverlay_IE_Palette_VioletLight, R.color.ie_violet_primary, R.string.appearance_palette_violet),
        AZURE(R.style.ThemeOverlay_IE_Palette_Azure, R.style.ThemeOverlay_IE_Palette_AzureLight, R.color.ie_azure_primary, R.string.appearance_palette_azure),
        EMERALD(R.style.ThemeOverlay_IE_Palette_Emerald, R.style.ThemeOverlay_IE_Palette_EmeraldLight, R.color.ie_emerald_primary, R.string.appearance_palette_emerald),
        CRIMSON(R.style.ThemeOverlay_IE_Palette_Crimson, R.style.ThemeOverlay_IE_Palette_CrimsonLight, R.color.ie_crimson_primary, R.string.appearance_palette_crimson),
        ROSE(R.style.ThemeOverlay_IE_Palette_Rose, R.style.ThemeOverlay_IE_Palette_RoseLight, R.color.ie_rose_primary, R.string.appearance_palette_rose),
        MAUVE(R.style.ThemeOverlay_IE_Palette_Mauve, R.style.ThemeOverlay_IE_Palette_MauveLight, R.color.ie_mauve_primary, R.string.appearance_palette_mauve),
        TEAL(R.style.ThemeOverlay_IE_Palette_Teal, R.style.ThemeOverlay_IE_Palette_TealLight, R.color.ie_teal_primary, R.string.appearance_palette_teal);

        /** Dark overlay (0 = base theme). */
        public final int overlay;
        /** Light overlay. */
        public final int lightOverlay;
        public final @ColorRes int swatch;
        public final @StringRes int label;

        Palette(int overlay, int lightOverlay, int swatch, int label) {
            this.overlay = overlay;
            this.lightOverlay = lightOverlay;
            this.swatch = swatch;
            this.label = label;
        }
    }

    public enum Style { GLASS, MATERIAL3 }

    /** Light/dark mode (Mornye-style segmented control). Follows the phone until one is chosen. */
    public enum ThemeMode { SYSTEM, LIGHT, DARK }

    private static volatile float motionSpeed = 1f;

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- stored choices ----------------------------------------------------

    @NonNull
    public static Palette palette(Context ctx) {
        String name = prefs(ctx).getString("palette", Palette.ECLIPSE.name());
        try {
            return Palette.valueOf(name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return Palette.ECLIPSE;
        }
    }

    public static void setPalette(Context ctx, Palette palette) {
        prefs(ctx).edit().putString("palette", palette.name()).apply();
    }

    /**
     * The companion has one look since 1.0: Material. The stored "style" value from older
     * versions is left untouched and is simply not used any more.
     */
    @NonNull
    public static Style style(Context ctx) {
        return Style.MATERIAL3;
    }

    public static void setStyle(Context ctx, Style style) {
        prefs(ctx).edit().putString("style", style.name()).apply();
    }

    @NonNull
    public static ThemeMode themeMode(Context ctx) {
        String name = prefs(ctx).getString("theme_mode", ThemeMode.SYSTEM.name());
        try {
            return ThemeMode.valueOf(name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return ThemeMode.SYSTEM;
        }
    }

    public static void setThemeMode(Context ctx, ThemeMode mode) {
        prefs(ctx).edit().putString("theme_mode", mode.name()).apply();
    }

    /** Effective night for this context under the theme-mode choice. */
    public static boolean isNight(@NonNull Context ctx) {
        ThemeMode mode = themeMode(ctx);
        if (mode == ThemeMode.LIGHT) return false;
        if (mode == ThemeMode.DARK) return true;
        return (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Light or dark system-bar icons to match the effective theme. Every activity calls this. */
    public static void applySystemBars(@NonNull Activity activity) {
        boolean night = isNight(activity);
        androidx.core.view.WindowCompat.getInsetsController(activity.getWindow(),
                        activity.getWindow().getDecorView())
                .setAppearanceLightStatusBars(!night);
        androidx.core.view.WindowCompat.getInsetsController(activity.getWindow(),
                        activity.getWindow().getDecorView())
                .setAppearanceLightNavigationBars(!night);
    }

    /**
     * Intentionally a no-op (kept as the call-site hook for activities).
     * Light/Dark is driven purely by theme overlays selected via
     * {@link #isNight(Context)}; switching the AppCompat night configuration
     * here caused a relaunch on every cold start whenever the system theme
     * differed from the stored preference (visible black frame + log
     * "Schedule relaunch"), and calling it during attach crashed outright.
     * values/ and values-night/ palettes are identical in this app, so the
     * resource configuration does not need to chase the preference.
     */
    public static void applyNightMode(@NonNull androidx.appcompat.app.AppCompatActivity activity) {
        // Overlay-driven theming only; see above.
    }

    /** Entrance/tab/splash animations master switch (Mornye "Hero animations"). */
    public static boolean screenAnimations(Context ctx) {
        return prefs(ctx).getBoolean("screen_animations", true);
    }

    public static void setScreenAnimations(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("screen_animations", on).apply();
    }

    public static boolean glassOutlines(Context ctx) {
        return prefs(ctx).getBoolean("glass_outlines", true);
    }

    public static void setGlassOutlines(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("glass_outlines", on).apply();
    }

    public static boolean amoled(Context ctx) {
        return prefs(ctx).getBoolean("amoled", false);
    }

    public static void setAmoled(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("amoled", on).apply();
    }

    /** 50..150, percent. */
    public static int animationSpeed(Context ctx) {
        return clamp(prefs(ctx).getInt("anim_speed", 100), 50, 150);
    }

    public static void setAnimationSpeed(Context ctx, int percent) {
        int v = clamp(percent, 50, 150);
        prefs(ctx).edit().putInt("anim_speed", v).apply();
        motionSpeed = v / 100f;
    }

    /** Live multiplier for {@link Motion#scaledDuration(long)}; set by {@link #apply}. */
    public static float motionSpeed() {
        return motionSpeed;
    }

    /** 85..115, percent of the system font scale. */
    public static int interfaceSize(Context ctx) {
        return clamp(prefs(ctx).getInt("interface_size", 100), 85, 115);
    }

    public static void setInterfaceSize(Context ctx, int percent) {
        prefs(ctx).edit().putInt("interface_size", clamp(percent, 85, 115)).apply();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * Separate wallpaper/dynamic-color switch (independent of the palette):
     * when on, the app takes its colors from the system wallpaper scheme
     * (Android 12+ override, generated seed palette below that) and the
     * static palette swatches are bypassed.
     */
    public static boolean dynamicColor(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (p.getBoolean("dynamic_color", false)) return true;
        // Legacy migration: the removed WALLPAPER palette enum meant "use wallpaper
        // colors". Stored values from that era must keep meaning dynamic color instead
        // of silently falling back to the Eclipse palette.
        if ("WALLPAPER".equals(p.getString("palette", null))) {
            p.edit().putBoolean("dynamic_color", true)
                    .putString("palette", Palette.ECLIPSE.name()).apply();
            return true;
        }
        return false;
    }

    public static void setDynamicColor(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("dynamic_color", on).apply();
    }

    /** Material 3 only: always show navigation bar labels (default) vs selected only. */
    public static boolean navLabels(Context ctx) {
        return prefs(ctx).getBoolean("nav_labels", true);
    }

    public static void setNavLabels(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("nav_labels", on).apply();
    }

    /**
     * Glass only: clarity 0 (Tinted) .. 100 (Clear), Mornye-style. Default 50
     * keeps the previous blur factor of exactly 1.0.
     */
    public static int glassClarity(Context ctx) {
        return clamp(prefs(ctx).getInt("glass_clarity", 50), 0, 100);
    }

    public static void setGlassClarity(Context ctx, int percent) {
        prefs(ctx).edit().putInt("glass_clarity", clamp(percent, 0, 100)).apply();
    }

    /** Interpolates an alpha tint by clarity: tinted (0) -> clear (100). */
    public static int clarityAlpha(Context ctx, int atTinted, int atClear) {
        float t = glassClarity(ctx) / 100f;
        return Math.round(atTinted + (atClear - atTinted) * t);
    }

    /** Backdrop blur radius multiplier derived from clarity (50 -> 1.0). */
    public static float glassBlurFactor(Context ctx) {
        return glassEffects(ctx) ? 1.5f - glassClarity(ctx) / 100f : 1f;
    }

    /** Layout: hide the Android status bar inside the companion. */
    public static boolean hideStatusBar(Context ctx) {
        return prefs(ctx).getBoolean("hide_status_bar", false);
    }

    public static void setHideStatusBar(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("hide_status_bar", on).apply();
    }

    /** Applies the hide-status-bar choice to an activity window (posted till attached). */
    public static void applyStatusBarVisibility(@NonNull Activity activity) {
        activity.getWindow().getDecorView().post(() -> {
            androidx.core.view.WindowInsetsControllerCompat controller =
                    new androidx.core.view.WindowInsetsControllerCompat(
                            activity.getWindow(), activity.getWindow().getDecorView());
            if (hideStatusBar(activity)) {
                controller.setSystemBarsBehavior(
                        androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars());
            } else {
                controller.show(androidx.core.view.WindowInsetsCompat.Type.statusBars());
            }
        });
    }

    // ---- theme application -------------------------------------------------

    /**
     * Theme overlays only: light colours, components, pure black. Safe to call before
     * super.onCreate (after setTheme) so the first frame already has the right colours. The base
     * theme is the dark one. Palettes chosen in older versions stay stored but are not applied.
     */
    public static void applyTheme(@NonNull Activity activity) {
        boolean night = isNight(activity);
        if (!night) activity.getTheme().applyStyle(R.style.ThemeOverlay_IE_Light, true);
        activity.getTheme().applyStyle(R.style.ThemeOverlay_IE_Style_Material3, true);
        if (amoled(activity) && night) {
            activity.getTheme().applyStyle(R.style.ThemeOverlay_IE_Amoled, true);
        }
    }

    /** Wallpaper colours (when chosen), then {@link #applyTheme}. Call before inflating content. */
    public static void apply(@NonNull Activity activity) {
        motionSpeed = animationSpeed(activity) / 100f;
        if (dynamicColor(activity) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // The overlay is named explicitly: Light and Dark chosen in the app may differ from
            // the phone's own setting, which is what the default overlay would follow.
            try {
                com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(activity,
                        new com.google.android.material.color.DynamicColorsOptions.Builder()
                                .setThemeOverlay(isNight(activity)
                                        ? com.google.android.material.R.style.ThemeOverlay_Material3_DynamicColors_Dark
                                        : com.google.android.material.R.style.ThemeOverlay_Material3_DynamicColors_Light)
                                .build());
            } catch (Throwable ignored) { }
        }
        applyTheme(activity);
    }

    /** Wraps the base context with the interface-size font scale (100 = unchanged). */
    @NonNull
    public static Context withInterfaceSize(@NonNull Context base) {
        int pct = interfaceSize(base);
        if (pct == 100) return base;
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.fontScale = config.fontScale * (pct / 100f);
        return base.createConfigurationContext(config);
    }

    /**
     * Base-context wrapping for {@code attachBaseContext}: interface-size font
     * scale. (Wallpaper dynamic color is applied in {@link #apply} via the
     * official DynamicColors API + the generated seed palette in color();
     * a resource-table override was tried here and corrupted rendering.)
     */
    @NonNull
    public static Context wrapBase(@NonNull Context base) {
        return withInterfaceSize(base);
    }

    private static volatile Integer wallpaperSeedCache;
    private static volatile Map<Integer, Integer> wallpaperGeneratedCache;

    /**
     * Dominant wallpaper seed color: sampled from the system wallpaper bitmap,
     * else the Android 12+ system accent, else a violet fallback. Cached for
     * the process (relaunch picks up a new wallpaper).
     */
    // MissingPermission rationale: getDrawable() may require a wallpaper permission a
    // normal app cannot hold; sampling below is optional and already wrapped in
    // try/catch(Throwable), so a denial falls back to the system accent / violet seed.
    @SuppressLint("MissingPermission")
    public static int wallpaperSeed(@NonNull Context ctx) {
        Integer cached = wallpaperSeedCache;
        if (cached != null) return cached;
        int seed = 0xFF8B7CFF;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    seed = ctx.getResources().getColor(
                            android.R.color.system_accent1_300, ctx.getTheme());
                } catch (Throwable ignored) { }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Drawable drawable = WallpaperManager.getInstance(ctx).getDrawable();
                int sampled = sampleDominant(drawable);
                if (sampled != 0) seed = sampled;
            }
        } catch (Throwable ignored) { }
        wallpaperSeedCache = seed;
        return seed;
    }

    private static int sampleDominant(Drawable drawable) {
        if (drawable == null) return 0;
        try {
            Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, 48, 48);
            drawable.draw(canvas);
            Map<Integer, int[]> buckets = new HashMap<>();
            for (int y = 0; y < 48; y++) {
                for (int x = 0; x < 48; x++) {
                    int c = bitmap.getPixel(x, y);
                    int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
                    int key = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
                    int[] acc = buckets.computeIfAbsent(key, k -> new int[5]);
                    acc[0] += r; acc[1] += g; acc[2] += b; acc[3]++;
                    float[] hsv = new float[3];
                    Color.RGBToHSV(r, g, b, hsv);
                    acc[4] += Math.round(hsv[1] * 100);
                }
            }
            int bestKey = 0;
            long bestScore = -1;
            for (Map.Entry<Integer, int[]> e : buckets.entrySet()) {
                int[] acc = e.getValue();
                long score = (long) acc[3] * (50 + acc[4] / Math.max(1, acc[3]));
                if (score > bestScore) { bestScore = score; bestKey = e.getKey(); }
            }
            int[] acc = buckets.get(bestKey);
            if (acc == null || acc[3] == 0) return 0;
            return Color.rgb(acc[0] / acc[3], acc[1] / acc[3], acc[2] / acc[3]);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    /**
     * Generated wallpaper palette (attr -> ARGB) using the same interpolation
     * rules as tools/gen_appearance_palettes.py. Used when the system-scheme
     * resource override is unavailable (pre-31 or reflection failure) so Java
     * color paths still follow the wallpaper.
     */
    private static Map<Integer, Integer> wallpaperGenerated(@NonNull Context ctx) {
        Map<Integer, Integer> cached = wallpaperGeneratedCache;
        if (cached != null) return cached;
        int seed = wallpaperSeed(ctx);
        int bg = mix(seed, 0xFF000000, 0.82f);
        int primary = mix(seed, 0xFFFFFFFF, 0.35f);
        int onSurface = mix(bg, 0xFFFFFFFF, 0.93f);
        int variant = mix(bg, 0xFFFFFFFF, 0.62f);
        Map<Integer, Integer> map = new HashMap<>();
        map.put(R.attr.iePrimary, primary);
        map.put(R.attr.ieOnPrimary, 0xFF000000);
        map.put(R.attr.iePrimaryContainer, mix(bg, primary, 0.16f));
        map.put(R.attr.ieOnPrimaryContainer, onSurface);
        map.put(R.attr.ieSecondary, variant);
        map.put(R.attr.ieOnSecondary, 0xFF000000);
        map.put(R.attr.ieSecondaryContainer, mix(bg, onSurface, 0.09f));
        map.put(R.attr.ieOnSecondaryContainer, onSurface);
        map.put(R.attr.ieBackground, bg);
        map.put(R.attr.ieSurface, mix(bg, onSurface, 0.03f));
        map.put(R.attr.ieSurfaceLowest, bg);
        map.put(R.attr.ieSurfaceLow, mix(bg, onSurface, 0.045f));
        map.put(R.attr.ieSurfaceContainer, mix(bg, onSurface, 0.055f));
        map.put(R.attr.ieSurfaceVariant, mix(bg, onSurface, 0.09f));
        map.put(R.attr.ieSurfaceHigh, mix(bg, onSurface, 0.10f));
        map.put(R.attr.ieSurfaceHighest, mix(bg, onSurface, 0.14f));
        map.put(R.attr.ieOnSurface, onSurface);
        map.put(R.attr.ieOnSurfaceVariant, variant);
        map.put(R.attr.ieOutline, variant);
        map.put(R.attr.ieOutlineVariant, 0x17FFFFFF);
        map.put(R.attr.ieGlassFill, mix(bg, onSurface, 0.05f));
        map.put(R.attr.ieGlassFillRaised, mix(bg, onSurface, 0.09f));
        map.put(R.attr.ieGlassOutline, 0x17FFFFFF);
        map.put(R.attr.ieGlassChrome, mix(bg, onSurface, 0.05f));
        map.put(R.attr.ieGlassChromeFallback, mix(bg, onSurface, 0.05f));
        map.put(R.attr.ieGlassIndicator, 0x1FFFFFFF);
        map.put(R.attr.ieSeparator, 0x17FFFFFF);
        map.put(R.attr.ieMeshBase, bg);
        map.put(R.attr.ieDialogBg, mix(bg, onSurface, 0.06f));
        map.put(R.attr.ieDialogGlass, 0xD9000000 | (mix(bg, onSurface, 0.07f) & 0x00FFFFFF));
        map.put(R.attr.ieIconTile, mix(bg, onSurface, 0.09f));
        map.put(R.attr.ieFillTertiary, mix(bg, onSurface, 0.09f));
        map.put(R.attr.ieFillCapsule, mix(bg, onSurface, 0.09f));
        map.put(R.attr.ieSwitchTrackOff, mix(bg, onSurface, 0.17f));
        map.put(R.attr.ieSwitchOn, primary);
        map.put(R.attr.ieOnAccentTile, primary);
        map.put(R.attr.ieGlassRim, 0x17FFFFFF);
        map.put(R.attr.ieNavItem, variant);
        wallpaperGeneratedCache = map;
        return map;
    }

    private static volatile Map<Integer, Integer> wallpaperGeneratedLightCache;

    /** Black or white label, whichever contrasts more with the fill. */
    private static int bestOn(int fill) {
        return Contrast.ratio(0xFFFFFFFF, fill) >= Contrast.ratio(0xFF000000, fill)
                ? 0xFFFFFFFF : 0xFF000000;
    }

    /** Light twin of the generated palette; mirrors light_slots() in the generator. */
    private static Map<Integer, Integer> wallpaperGeneratedLight(@NonNull Context ctx) {
        Map<Integer, Integer> cached = wallpaperGeneratedLightCache;
        if (cached != null) return cached;
        final int W = 0xFFFFFFFF, B = 0xFF000000;
        int anchor = wallpaperGenerated(ctx).get(R.attr.iePrimary);
        int bg = mix(W, anchor, 0.05f);
        int on = mix(0xFF101014, anchor, 0.12f);
        int variant = Contrast.ensure(mix(on, bg, 0.42f), bg, 4.5);
        int primaryL = Contrast.ensure(mix(anchor, B, 0.38f), bg, 4.5);
        int variantSurf = mix(bg, on, 0.06f);
        int secondary = Contrast.ensure(mix(primaryL, on, 0.25f), bg, 4.5);
        int line = mix(bg, on, 0.13f);
        Map<Integer, Integer> map = new HashMap<>();
        map.put(R.attr.iePrimary, primaryL);
        map.put(R.attr.ieOnPrimary, bestOn(primaryL));
        map.put(R.attr.iePrimaryContainer, mix(anchor, W, 0.75f));
        map.put(R.attr.ieOnPrimaryContainer, mix(anchor, B, 0.50f));
        map.put(R.attr.ieSecondary, secondary);
        map.put(R.attr.ieOnSecondary, bestOn(secondary));
        map.put(R.attr.ieSecondaryContainer, mix(secondary, W, 0.78f));
        map.put(R.attr.ieOnSecondaryContainer, mix(secondary, B, 0.40f));
        map.put(R.attr.ieBackground, bg);
        map.put(R.attr.ieSurface, mix(bg, on, 0.012f));
        map.put(R.attr.ieSurfaceLowest, bg);
        map.put(R.attr.ieSurfaceLow, mix(bg, on, 0.025f));
        map.put(R.attr.ieSurfaceContainer, mix(bg, on, 0.04f));
        map.put(R.attr.ieSurfaceVariant, variantSurf);
        map.put(R.attr.ieSurfaceHigh, mix(bg, on, 0.08f));
        map.put(R.attr.ieSurfaceHighest, mix(bg, on, 0.105f));
        map.put(R.attr.ieOnSurface, on);
        map.put(R.attr.ieOnSurfaceVariant, variant);
        map.put(R.attr.ieOutline, mix(on, bg, 0.35f));
        map.put(R.attr.ieOutlineVariant, line);
        map.put(R.attr.ieGlassFill, mix(bg, on, 0.04f));
        map.put(R.attr.ieGlassFillRaised, variantSurf);
        map.put(R.attr.ieGlassOutline, line);
        map.put(R.attr.ieGlassChrome, mix(bg, on, 0.04f));
        map.put(R.attr.ieGlassChromeFallback, mix(bg, on, 0.04f));
        map.put(R.attr.ieGlassIndicator, mix(bg, on, 0.08f));
        map.put(R.attr.ieSeparator, mix(bg, on, 0.11f));
        map.put(R.attr.ieMeshBase, bg);
        map.put(R.attr.ieDialogBg, mix(bg, on, 0.04f));
        map.put(R.attr.ieDialogGlass, 0xD9000000 | (mix(bg, on, 0.05f) & 0x00FFFFFF));
        map.put(R.attr.ieIconTile, variantSurf);
        map.put(R.attr.ieFillTertiary, variantSurf);
        map.put(R.attr.ieFillCapsule, variantSurf);
        map.put(R.attr.ieSwitchTrackOff, mix(bg, on, 0.17f));
        map.put(R.attr.ieSwitchOn, primaryL);
        map.put(R.attr.ieOnAccentTile, primaryL);
        map.put(R.attr.ieGlassRim, line);
        map.put(R.attr.ieNavItem, variant);
        map.put(R.attr.ieOk, mix(0xFF4CC38A, B, 0.45f));
        map.put(R.attr.ieWarn, mix(0xFFE5A84B, B, 0.45f));
        map.put(R.attr.ieError, mix(0xFFFF6B60, B, 0.40f));
        map.put(R.attr.ieLogOk, mix(0xFF4CC38A, B, 0.45f));
        map.put(R.attr.ieLogWarn, mix(0xFFE5A84B, B, 0.45f));
        wallpaperGeneratedLightCache = map;
        return map;
    }

    /**
     * Resolves a (palette) theme color attribute for a context. Mirrors
     * {@code MaterialColors.getColor(View, attr)} for Context call sites and
     * follows attr-to-attr chains via the styled-attributes path.
     */
    /** Standard Material color attr -> its ie* twin (theme maps color* to ie* the same way). */
    private static int ieAttrForMaterialColor(int attr) {
        if (attr == androidx.appcompat.R.attr.colorPrimary) return R.attr.iePrimary;
        if (attr == com.google.android.material.R.attr.colorOnPrimary) return R.attr.ieOnPrimary;
        if (attr == com.google.android.material.R.attr.colorPrimaryContainer) return R.attr.iePrimaryContainer;
        if (attr == com.google.android.material.R.attr.colorOnPrimaryContainer) return R.attr.ieOnPrimaryContainer;
        if (attr == com.google.android.material.R.attr.colorSecondary) return R.attr.ieSecondary;
        if (attr == com.google.android.material.R.attr.colorOnSecondary) return R.attr.ieOnSecondary;
        if (attr == com.google.android.material.R.attr.colorSecondaryContainer) return R.attr.ieSecondaryContainer;
        if (attr == com.google.android.material.R.attr.colorOnSecondaryContainer) return R.attr.ieOnSecondaryContainer;
        if (attr == com.google.android.material.R.attr.colorTertiary) return R.attr.ieTertiary;
        if (attr == com.google.android.material.R.attr.colorOnTertiary) return R.attr.ieOnTertiary;
        if (attr == com.google.android.material.R.attr.colorTertiaryContainer) return R.attr.ieTertiaryContainer;
        if (attr == com.google.android.material.R.attr.colorOnTertiaryContainer) return R.attr.ieOnTertiaryContainer;
        if (attr == androidx.appcompat.R.attr.colorError) return R.attr.ieError;
        if (attr == com.google.android.material.R.attr.colorOnError) return R.attr.ieOnError;
        // (no colorBackground role in M3: resolves via the theme normally)
        if (attr == com.google.android.material.R.attr.colorOnBackground) return R.attr.ieOnSurface;
        if (attr == com.google.android.material.R.attr.colorSurface) return R.attr.ieSurface;
        if (attr == com.google.android.material.R.attr.colorOnSurface) return R.attr.ieOnSurface;
        if (attr == com.google.android.material.R.attr.colorSurfaceVariant) return R.attr.ieSurfaceVariant;
        if (attr == com.google.android.material.R.attr.colorOnSurfaceVariant) return R.attr.ieOnSurfaceVariant;
        if (attr == com.google.android.material.R.attr.colorSurfaceContainerLowest) return R.attr.ieSurfaceLowest;
        if (attr == com.google.android.material.R.attr.colorSurfaceContainerLow) return R.attr.ieSurfaceLow;
        if (attr == com.google.android.material.R.attr.colorSurfaceContainer) return R.attr.ieSurfaceContainer;
        if (attr == com.google.android.material.R.attr.colorSurfaceContainerHigh) return R.attr.ieSurfaceHigh;
        if (attr == com.google.android.material.R.attr.colorSurfaceContainerHighest) return R.attr.ieSurfaceHighest;
        if (attr == com.google.android.material.R.attr.colorOutline) return R.attr.ieOutline;
        if (attr == com.google.android.material.R.attr.colorOutlineVariant) return R.attr.ieOutlineVariant;
        return 0;
    }

    public static int color(@NonNull Context ctx, @androidx.annotation.AttrRes int attr) {
        // Dynamic color without the system-scheme resource override:
        // generated seed palette (same math as the static palettes).
        if (dynamicColor(ctx) && style(ctx) == Style.MATERIAL3) {
            boolean night = isNight(ctx);
            // Pre-31 there is no DynamicColors theme overlay, so a standard color*
            // attr would resolve to the static base palette while ie* attrs get the
            // generated wallpaper palette. Map color* -> ie* there so code-drawn
            // surfaces follow the wallpaper too. On 31+ the theme overlay owns
            // standard attrs and this method must not second-guess it.
            int effective = attr;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                int mapped = ieAttrForMaterialColor(attr);
                if (mapped != 0) effective = mapped;
            }
            if (night && amoled(ctx) && (effective == R.attr.ieBackground || effective == R.attr.ieSurface
                    || effective == R.attr.ieSurfaceLowest || effective == R.attr.ieMeshBase
                    || effective == R.attr.ieGlassChrome || effective == R.attr.ieGlassChromeFallback
                    || effective == R.attr.ieDialogBg)) {
                return 0xFF000000;
            }
            Integer generated = (night ? wallpaperGenerated(ctx) : wallpaperGeneratedLight(ctx)).get(effective);
            if (generated != null) return generated;
        }
        android.content.res.TypedArray a = ctx.obtainStyledAttributes(new int[]{attr});
        try {
            return a.getColor(0, 0);
        } finally {
            a.recycle();
        }
    }

    /** True when the Glass interface style is active for this context's theme. */
    public static boolean glassEffects(@NonNull Context ctx) {
        TypedValue tv = new TypedValue();
        if (!ctx.getTheme().resolveAttribute(R.attr.ieGlassEffects, tv, true)) return true;
        return tv.data != 0;
    }

    /** Glass rim/outline visible: glass style active and outlines not turned off. */
    public static boolean glassOutlinesVisible(@NonNull Context ctx) {
        return glassEffects(ctx) && glassOutlines(ctx);
    }

    /** Material 3 style for this context's theme (glass effects off). */
    public static boolean isMaterial3(@NonNull Context ctx) {
        return !glassEffects(ctx);
    }
}
