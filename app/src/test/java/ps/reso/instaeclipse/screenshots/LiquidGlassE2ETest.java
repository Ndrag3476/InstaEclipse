package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.test.core.app.ApplicationProvider;

import com.google.android.material.slider.Slider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.MainActivity;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.fragments.FeaturesFragment;
import ps.reso.instaeclipse.mods.ui.GlassConfig;
import ps.reso.instaeclipse.mods.ui.GlassLook;
import ps.reso.instaeclipse.ui.glass.LiquidGlassStudioActivity;
import ps.reso.instaeclipse.ui.kit.GlassPreview;
import ps.reso.instaeclipse.ui.kit.GlassStylePicker;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;

/**
 * End-to-end visual + functional verification of the global Liquid Glass system:
 *  - LiquidGlassStudioActivity in light, dark, scrolled, surface override, Arabic RTL, large font,
 *    and small screen layouts (writes PNGs with -Pie.screenshots=true for visual inspection)
 *  - Real-time state updates, persistence, style presets, nav modes, top/bottom positioning,
 *    per-surface overrides, and Reset
 *  - FeaturesFragment relocation: Liquid glass between Custom theme and Feed, Edge to edge kept in Custom theme
 *  - GlassPreview across all 4 surfaces, 4 styles, touch interaction, and GlassLook genuine visual output
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class LiquidGlassE2ETest {

    @Before
    public void setUp() {
        MainActivity.prewarmTabs = false;
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16));
        CompanionPrefs.get(ApplicationProvider.getApplicationContext()).edit().clear().commit();
    }

    // ---- Visual screenshot matrix (DESIGN.md: light, dark, scrolled, override, RTL, large font, small screen) ----

    @Test
    public void studioLight() {
        renderStudio("glass_studio_light", 0, null, false);
    }

    @Test
    @Config(qualifiers = "+night")
    public void studioDark() {
        renderStudio("glass_studio_dark", 0, null, false);
    }

    @Test
    @Config(qualifiers = "+night")
    public void studioDarkScrolledToOptics() {
        renderStudio("glass_studio_optics_dark", 560, null, false, true);
    }

    @Test
    @Config(qualifiers = "+night")
    public void studioDarkSurfaceOverride() {
        renderStudio("glass_studio_override_dark", 0, R.string.ig_glass_scope_sheets, true, false);
    }

    @Test
    @Config(qualifiers = "ar-w393dp-h852dp-night-xxhdpi")
    public void studioArabicRtlDark() {
        renderStudio("glass_studio_rtl_dark", 0, null, false, false);
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-night-xxhdpi", fontScale = 1.35f)
    public void studioLargeFontDark() {
        renderStudio("glass_studio_large_font_dark", 0, null, false, false);
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-night-hdpi")
    public void studioSmallScreenDark() {
        renderStudio("glass_studio_small_dark", 0, null, false, false);
    }

    // ---- Functional E2E tests ----

    @Test
    public void studioInteractiveControlsPersistAndBroadcast() {
        ScreenshotSupport.installFakeInstagram();
        // Enable glassTabBar so the "turn on" banner isn't shown and verify zero duplicated switches
        CompanionPrefs.get(ApplicationProvider.getApplicationContext())
                .edit().putBoolean("glassTabBar", true).commit();
        ActivityController<LiquidGlassStudioActivity> c =
                Robolectric.buildActivity(LiquidGlassStudioActivity.class).setup();
        LiquidGlassStudioActivity a = c.get();
        idle();
        applyInsets(a);
        idle();

        // 0) Verify zero duplication: surface on/off switches belong ONLY in Features > Liquid glass
        List<String> studioTexts = collectTexts(a.getWindow().getDecorView());
        assertFalse("Studio must not duplicate Glass navigation bar toggle",
                hasPrefix(studioTexts, a.getString(R.string.ig_glass_tab_bar)));
        assertFalse("Studio must not duplicate Glass top bar toggle",
                hasPrefix(studioTexts, a.getString(R.string.ig_glass_top_bar)));
        assertFalse("Studio must not duplicate Glass in chats toggle",
                hasPrefix(studioTexts, a.getString(R.string.ig_glass_chats)));

        // 1) Switch global glass style to Clear
        clickText(a, R.string.ig_glass_style_clear);
        idle();
        SharedPreferences prefs = CompanionPrefs.get(a);
        GlassConfig.Snapshot snap = GlassConfig.parse(prefs.getString("glassConfigJson", ""), true);
        assertEquals(GlassConfig.Style.CLEAR, snap.global.style);
        assertTrue(prefs.getBoolean("liquidGlass", false));

        // 2) Switch to Solid
        clickText(a, R.string.ig_glass_style_solid);
        idle();
        snap = GlassConfig.parse(prefs.getString("glassConfigJson", ""), false);
        assertEquals(GlassConfig.Style.SOLID, snap.global.style);
        assertFalse(prefs.getBoolean("liquidGlass", true));

        // 3) Switch back to Liquid
        clickText(a, R.string.ig_glass_style_liquid);
        idle();
        snap = GlassConfig.parse(prefs.getString("glassConfigJson", ""), false);
        assertEquals(GlassConfig.Style.LIQUID, snap.global.style);
        assertTrue(prefs.getBoolean("liquidGlass", false));

        // 4) Switch Navigation style to Compact and Position to Top
        clickText(a, R.string.ig_glass_nav_compact);
        idle();
        clickText(a, R.string.ig_glass_nav_top);
        idle();
        snap = GlassConfig.parse(prefs.getString("glassConfigJson", ""), true);
        assertEquals(GlassConfig.NavMode.COMPACT, snap.navMode);
        assertEquals(GlassConfig.NavPosition.TOP, snap.navPosition);

        // 5) Previewing Chats keeps global controls visible; toggling override customizes Chats only
        clickText(a, R.string.ig_glass_scope_chats);
        idle();
        assertTrue("Switching preview tab must keep style controls visible",
                hasPrefix(collectTexts(a.getWindow().getDecorView()), a.getString(R.string.ig_glass_style_frosted)));
        String chatsToggle = a.getString(R.string.ig_glass_override_toggle, a.getString(R.string.ig_glass_scope_chats));
        clickString(a, chatsToggle);
        idle();
        clickText(a, R.string.ig_glass_style_frosted);
        idle();
        snap = GlassConfig.parse(prefs.getString("glassConfigJson", ""), true);
        assertEquals(GlassConfig.Style.LIQUID, snap.global.style);
        assertTrue(snap.hasOverride(GlassConfig.Surface.CHATS));
        assertEquals(GlassConfig.Style.FROSTED, snap.forSurface(GlassConfig.Surface.CHATS).style);
        assertEquals(GlassConfig.Style.LIQUID, snap.forSurface(GlassConfig.Surface.NAV_BAR).style);

        // 6) Reset surface override restores global inheritance
        clickText(a, R.string.ig_glass_override_reset);
        idle();
        snap = GlassConfig.parse(prefs.getString("glassConfigJson", ""), true);
        assertFalse(snap.hasOverride(GlassConfig.Surface.CHATS));
        assertEquals(GlassConfig.Style.LIQUID, snap.forSurface(GlassConfig.Surface.CHATS).style);

        // 7) Expand Fine-tune glass & motion on Nav bar and verify all optical & lighting sliders appear
        clickText(a, R.string.ig_glass_scope_nav);
        idle();
        clickText(a, R.string.ig_glass_section_advanced);
        idle();
        List<Slider> sliders = collectViews(a.getWindow().getDecorView(), Slider.class);
        assertTrue("Expected full optical & lighting sliders when fine-tune is expanded", sliders.size() >= 8);

        // 8) Reset all opens confirmation dialog, confirming restores Liquid + Adaptive + Bottom
        clickText(a, R.string.ig_glass_reset);
        idle();
        androidx.appcompat.app.AlertDialog dialog =
                (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestDialog();
        assertNotNull("Expected reset confirmation dialog", dialog);
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        idle();
        snap = GlassConfig.parse(prefs.getString("glassConfigJson", ""), true);
        assertEquals(GlassConfig.Style.LIQUID, snap.global.style);
        assertEquals(GlassConfig.NavMode.ADAPTIVE, snap.navMode);
        assertEquals(GlassConfig.NavPosition.BOTTOM, snap.navPosition);

        c.pause().stop().destroy();
    }

    @Test
    @Config(qualifiers = "+night")
    public void featuresTabPlacesLiquidGlassBetweenCustomThemeAndFeed() {
        ScreenshotSupport.installFakeInstagram();
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        ScreenshotSupport.selectTab(a, R.id.nav_features, new FeaturesFragment());
        idle();
        ScreenshotSupport.applyPhoneInsets(a);
        idle();

        String themeLabel = a.getString(R.string.ig_dialog_menu_theme);
        String glassLabel = a.getString(R.string.ig_glass_liquid);
        String feedLabel = a.getString(R.string.menu_feed);

        List<String> titles = collectTexts(a.getWindow().getDecorView());
        int idxTheme = titles.indexOf(themeLabel);
        int idxGlass = titles.indexOf(glassLabel);
        int idxFeed = titles.indexOf(feedLabel);
        assertTrue("Custom theme not found: " + titles, idxTheme >= 0);
        assertTrue("Liquid glass not found: " + titles, idxGlass >= 0);
        assertTrue("Feed not found: " + titles, idxFeed >= 0);
        assertTrue("Liquid glass must be after Custom theme", idxGlass > idxTheme);
        assertTrue("Liquid glass must be before Feed", idxGlass < idxFeed);

        save("features_tab_with_glass_dark", a);

        // Open Liquid glass section and verify Customize look + switches WITHOUT duplicated Studio options
        clickText(a, R.string.ig_glass_liquid);
        idle();
        List<String> glassMenuTexts = collectTexts(a.getWindow().getDecorView());
        assertTrue("Missing Customize look", hasPrefix(glassMenuTexts, a.getString(R.string.ig_glass_customize)));
        assertTrue("Missing Glass navigation bar", hasPrefix(glassMenuTexts, a.getString(R.string.ig_glass_tab_bar)));
        assertFalse("Glass style must not be duplicated in menu",
                hasPrefix(glassMenuTexts, a.getString(R.string.ig_glass_style)));
        assertFalse("Bar behavior must not be duplicated in menu",
                hasPrefix(glassMenuTexts, a.getString(R.string.ig_glass_nav_mode)));
        assertFalse("Edge to edge must stay in Custom theme, not Liquid glass",
                hasPrefix(glassMenuTexts, a.getString(R.string.ig_edge_to_edge)));
        save("features_glass_section_dark", a);

        // Navigate back and open Custom theme: Edge to edge stays inside, glass switches are gone
        View back = a.findViewById(R.id.btn_back);
        assertNotNull(back);
        back.performClick();
        idle();
        clickText(a, R.string.ig_dialog_menu_theme);
        idle();
        List<String> themeMenuTexts = collectTexts(a.getWindow().getDecorView());
        assertTrue("Edge to edge must stay inside Custom theme",
                hasPrefix(themeMenuTexts, a.getString(R.string.ig_edge_to_edge)));
        assertFalse("Glass navigation bar must have moved out of Custom theme",
                hasPrefix(themeMenuTexts, a.getString(R.string.ig_glass_tab_bar)));

        c.pause().stop().destroy();
    }

    @Test
    public void glassPreviewRendersAllSurfacesStylesAndTouchInteraction() {
        ActivityController<LiquidGlassStudioActivity> c =
                Robolectric.buildActivity(LiquidGlassStudioActivity.class).setup();
        Activity a = c.get();
        int w = 900, h = 420;
        for (GlassConfig.Surface surface : GlassConfig.Surface.values()) {
            for (GlassConfig.Style style : GlassConfig.Style.values()) {
                GlassConfig.Snapshot snap = GlassConfig.defaults(true)
                        .withNavMode(GlassConfig.NavMode.ADAPTIVE)
                        .withNavPosition(style == GlassConfig.Style.CLEAR
                                ? GlassConfig.NavPosition.TOP : GlassConfig.NavPosition.BOTTOM)
                        .withGlobal(GlassConfig.Params.preset(style));
                GlassPreview pv = new GlassPreview(a, snap, surface, true, 160);
                pv.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                pv.layout(0, 0, w, h);

                if (surface == GlassConfig.Surface.NAV_BAR) {
                    long now = SystemClock.uptimeMillis();
                    MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, w * 0.65f, h - 60f, 0);
                    MotionEvent up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, w * 0.65f, h - 60f, 0);
                    pv.onTouchEvent(down);
                    pv.onTouchEvent(up);
                    down.recycle();
                    up.recycle();
                }

                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                pv.draw(new Canvas(bmp));
                if (!"LEGACY".equals(System.getProperty("robolectric.graphicsMode"))) {
                    assertTrue("Blank preview for " + surface + "/" + style, ScreenshotSupport.hasDetail(bmp));
                }
            }
        }
        // Also verify 4-style GlassStylePicker builds cleanly
        View picker = GlassStylePicker.build(a, GlassConfig.Style.LIQUID, st -> {});
        picker.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.AT_MOST));
        picker.layout(0, 0, w, picker.getMeasuredHeight());
        assertTrue(picker.getMeasuredHeight() > 200);
        c.pause().stop().destroy();
    }

    @Test
    public void glassLookProducesGenuineDistinctOpticalOutputs() {
        if ("LEGACY".equals(System.getProperty("robolectric.graphicsMode"))) return;
        // Verify glow, rim, shadow, tint color, and selectionLens produce real visual differences
        Bitmap bNoGlow = Bitmap.createBitmap(300, 120, Bitmap.Config.ARGB_8888);
        Bitmap bWithGlow = Bitmap.createBitmap(300, 120, Bitmap.Config.ARGB_8888);
        RectF pill = new RectF(30, 20, 270, 100);

        GlassConfig.Params.Builder off = GlassConfig.Params.preset(GlassConfig.Style.LIQUID).toBuilder();
        off.glassGlow = 0;
        off.edgeHighlight = 0;
        off.shadow = 0;
        GlassConfig.Params pOff = off.build();

        GlassConfig.Params.Builder high = GlassConfig.Params.preset(GlassConfig.Style.LIQUID).toBuilder();
        high.glassGlow = 100;
        high.edgeHighlight = 100;
        high.shadow = 100;
        GlassConfig.Params pHigh = high.build();

        Canvas c1 = new Canvas(bNoGlow);
        c1.drawColor(0xFF181820);
        GlassLook.shadow(c1, pill, 40f, 2f, true, pOff);
        GlassLook.glow(c1, pill, 40f, 2f, true, pOff, 150f, 60f, 1f);
        GlassLook.rim(c1, pill, 40f, 2f, true, pOff);

        Canvas c2 = new Canvas(bWithGlow);
        c2.drawColor(0xFF181820);
        GlassLook.shadow(c2, pill, 40f, 2f, true, pHigh);
        GlassLook.glow(c2, pill, 40f, 2f, true, pHigh, 150f, 60f, 1f);
        GlassLook.rim(c2, pill, 40f, 2f, true, pHigh);

        assertFalse("Shadow/glow/rim had no visual effect!", bNoGlow.sameAs(bWithGlow));

        // Custom tint genuinely changes resolved tint color
        GlassConfig.Params.Builder tinted = GlassConfig.Params.preset(GlassConfig.Style.LIQUID).toBuilder();
        tinted.tintMode = GlassConfig.TintMode.CUSTOM;
        tinted.tintColor = 0xFF00AAFF;
        assertNotEquals(
                GlassLook.resolveTintColor(Color.BLACK, true, pOff),
                GlassLook.resolveTintColor(Color.BLACK, true, tinted.build()));
    }

    // ---- Helpers ----

    private void renderStudio(String name, int scrollDp, Integer tapScopeRes, boolean enableOverride) {
        renderStudio(name, scrollDp, tapScopeRes, enableOverride, false);
    }

    private void renderStudio(String name, int scrollDp, Integer tapScopeRes, boolean enableOverride,
                              boolean openAdvanced) {
        ScreenshotSupport.installFakeInstagram();
        CompanionPrefs.get(ApplicationProvider.getApplicationContext())
                .edit().putBoolean("glassTabBar", true).commit();
        ActivityController<LiquidGlassStudioActivity> c =
                Robolectric.buildActivity(LiquidGlassStudioActivity.class).setup();
        LiquidGlassStudioActivity a = c.get();
        idle();
        applyInsets(a);
        idle();
        if (tapScopeRes != null) {
            clickText(a, tapScopeRes);
            idle();
            if (enableOverride) {
                clickString(a, a.getString(R.string.ig_glass_override_toggle, a.getString(tapScopeRes)));
                idle();
            }
        }
        if (openAdvanced) {
            clickText(a, R.string.ig_glass_section_advanced);
            idle();
        }
        if (scrollDp > 0) {
            View scroller = findScroller(a.getWindow().getDecorView());
            if (scroller != null) scroller.scrollBy(0, dp(a, scrollDp));
            idle();
        }
        save(name, a);
        c.pause().stop().destroy();
    }

    private static boolean hasPrefix(List<String> items, String prefix) {
        for (String s : items) if (s.startsWith(prefix)) return true;
        return false;
    }

    private static void clickText(Activity a, int resId) {
        clickString(a, a.getString(resId));
    }

    private static void clickString(Activity a, String text) {
        ArrayList<View> found = new ArrayList<>();
        a.getWindow().getDecorView().findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT);
        // Prefer exact text match first so "Top" doesn't hit "Top bar" or "Sheets" doesn't hit "Sheets ▾".
        for (View v : found) {
            if (v instanceof TextView tv && text.equals(tv.getText().toString())) {
                View cur = v;
                while (cur != null) {
                    if (cur.isClickable() && cur.isShown()) {
                        cur.performClick();
                        return;
                    }
                    cur = cur.getParent() instanceof View pv ? pv : null;
                }
            }
        }
        for (View v : found) {
            View cur = v;
            while (cur != null) {
                if (cur.isClickable() && cur.isShown()) {
                    cur.performClick();
                    return;
                }
                cur = cur.getParent() instanceof View pv ? pv : null;
            }
        }
        fail("Could not find clickable view with text: " + text);
    }

    private static List<String> collectTexts(View v) {
        List<String> out = new ArrayList<>();
        collectTextsRec(v, out);
        return out;
    }

    private static void collectTextsRec(View v, List<String> out) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView tv && tv.getText() != null) {
            String s = tv.getText().toString().trim();
            if (!s.isEmpty()) out.add(s);
        }
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) collectTextsRec(g.getChildAt(i), out);
        }
    }

    private static <T extends View> List<T> collectViews(View v, Class<T> type) {
        List<T> out = new ArrayList<>();
        collectViewsRec(v, type, out);
        return out;
    }

    private static <T extends View> void collectViewsRec(View v, Class<T> type, List<T> out) {
        if (v == null) return;
        if (type.isInstance(v)) out.add(type.cast(v));
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) collectViewsRec(g.getChildAt(i), type, out);
        }
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    private static void applyInsets(Activity a) {
        WindowInsetsCompat insets = new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, dp(a, 36), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, dp(a, 20)))
                .build();
        ViewGroup content = a.findViewById(android.R.id.content);
        View root = content.getChildCount() > 0 ? content.getChildAt(0) : content;
        ViewCompat.dispatchApplyWindowInsets(root, insets);
    }

    private static View findScroller(View v) {
        if (v instanceof androidx.core.widget.NestedScrollView || v instanceof android.widget.ScrollView) return v;
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findScroller(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private static void idle() {
        for (int i = 0; i < 6; i++) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        }
    }

    private static void save(String name, FragmentActivity a) {
        View decor = a.getWindow().getDecorView();
        Bitmap bmp = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        decor.draw(canvas);
        if ("LEGACY".equals(System.getProperty("robolectric.graphicsMode"))) {
            assertTrue("decor not laid out: " + name, decor.getWidth() > 0 && decor.getHeight() > 0);
        } else {
            assertTrue("render is blank: " + name, ScreenshotSupport.hasDetail(bmp));
        }
        String dir = System.getProperty("instaeclipse.screenshotDir");
        if (dir != null) {
            File out = new File(dir, name + ".png");
            out.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }
    }
}
