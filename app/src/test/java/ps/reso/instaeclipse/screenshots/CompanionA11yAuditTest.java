package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Color;
import android.os.Looper;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.MainActivity;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.ui.Contrast;

/**
 * A10 UI audit of the companion tabs in light, dark and large font (1.3x):
 * every visible, enabled, clickable view is at least 48dp in both dimensions (a TouchDelegate on
 * the parent counts), every visible TextView with text has >= 4.5:1 contrast against the nearest
 * resolvable solid background, and no single-line-height text is vertically clipped.
 * This is a static tree audit; it does not replace device testing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class CompanionA11yAuditTest {
    static final int[] TABS = {R.id.nav_home, R.id.nav_features, R.id.nav_logs, R.id.nav_help};
    static final boolean STRICT = true;

    @Before public void setUp() {
        MainActivity.prewarmTabs = false;
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16));
    }

    @Test public void light() { audit("light"); }
    @Test @Config(qualifiers = "+night") public void dark() { audit("dark"); }
    @Test public void largeFontLight() { RuntimeEnvironment.setFontScale(1.3f); audit("large-light"); }
    @Test @Config(qualifiers = "+night") public void largeFontDark() { RuntimeEnvironment.setFontScale(1.3f); audit("large-dark"); }

    private void audit(String mode) {
        ScreenshotSupport.installFakeInstagram();
        List<String> problems = new ArrayList<>();
        for (int tab : TABS) {
            ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
            MainActivity a = c.get();
            if (tab != R.id.nav_home) ScreenshotSupport.selectTab(a, tab, null);
            idle();
            ScreenshotSupport.applyPhoneInsets(a);
            idle();
            String screen = a.getResources().getResourceEntryName(tab);
            View decor = a.getWindow().getDecorView();
            shot = capture(a, decor);
            walk(decor, screen, a.getResources().getDisplayMetrics().density, problems);
            c.pause().stop().destroy();
        }
        StringBuilder sb = new StringBuilder("A11Y[" + mode + "] " + problems.size() + " problem(s)");
        for (String p : problems) sb.append("\n  ").append(p);
        System.out.println(sb);
        if (STRICT) assertTrue(sb.toString(), problems.isEmpty());
    }

    private static android.graphics.Bitmap shot;

    /** Most common rendered colour inside the view's on-screen bounds (text pixels are a minority). */
    static Integer sampledBackground(View v, android.graphics.Bitmap bmp) {
        if (bmp == null) return null;
        int[] loc = new int[2];
        v.getLocationInWindow(loc);
        int x0 = Math.max(0, loc[0]), y0 = Math.max(0, loc[1]);
        int x1 = Math.min(bmp.getWidth(), loc[0] + v.getWidth()), y1 = Math.min(bmp.getHeight(), loc[1] + v.getHeight());
        if (x1 - x0 < 4 || y1 - y0 < 4) return null;
        java.util.HashMap<Integer, Integer> hist = new java.util.HashMap<>();
        int best = 0, bestN = 0;
        for (int y = y0; y < y1; y += 2) for (int x = x0; x < x1; x += 2) {
            int c = bmp.getPixel(x, y) | 0xFF000000;
            int n = hist.merge(c, 1, Integer::sum);
            if (n > bestN) { bestN = n; best = c; }
        }
        return best;
    }

    private static android.graphics.Bitmap capture(MainActivity activity, View decor) {
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        final int[] result = {-1};
        try {
            android.view.PixelCopy.request(activity.getWindow(), bmp, r -> result[0] = r, new android.os.Handler(Looper.getMainLooper()));
            shadowOf(Looper.getMainLooper()).idle();
        } catch (Throwable ignored) { }
        if (result[0] != android.view.PixelCopy.SUCCESS || !ScreenshotSupport.hasDetail(bmp)) decor.draw(new android.graphics.Canvas(bmp));
        return bmp;
    }

    private static void walk(View v, String screen, float d, List<String> out) {
        if (v.getVisibility() != View.VISIBLE || v.getWidth() == 0 || v.getHeight() == 0) return;
        if (!onScreen(v)) return;
        if (v.isClickable() && v.isEnabled() && !(v instanceof ViewGroup && isRoot(v))) {
            int min = Math.round(48 * d) - 1;
            if ((v.getWidth() < min || v.getHeight() < min) && !hasDelegate(v))
                out.add(screen + " target " + describe(v) + " " + Math.round(v.getWidth() / d) + "x" + Math.round(v.getHeight() / d) + "dp");
        }
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            CharSequence s = t.getText();
            if (s != null && s.toString().trim().length() > 0 && Color.alpha(t.getCurrentTextColor()) > 0) {
                Integer bg = sampledBackground(v, shot);
                if (bg != null) {
                    int fg = blend(t.getCurrentTextColor(), bg);
                    double r = Contrast.ratio(fg, bg);
                    if (r < 4.5) out.add(String.format(java.util.Locale.ROOT, "%s contrast %.2f %s fg=#%06X bg=#%06X",
                            screen, r, describe(v), fg & 0xFFFFFF, bg & 0xFFFFFF));
                }
                Layout l = t.getLayout();
                int avail = t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom();
                if (l != null && t.getEllipsize() == null && l.getHeight() > avail + Math.round(2 * d))
                    out.add(screen + " clipped " + describe(v) + " needs " + Math.round(l.getHeight() / d) + "dp has " + Math.round(avail / d) + "dp");
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), screen, d, out);
        }
    }

    private static boolean isRoot(View v) { return v.getParent() == null || v.getId() == android.R.id.content; }

    private static boolean onScreen(View v) {
        android.graphics.Rect r = new android.graphics.Rect();
        return v.getGlobalVisibleRect(r) && r.width() > 0 && r.height() > 0;
    }

    private static boolean hasDelegate(View v) {
        return v.getParent() instanceof View && ((View) v.getParent()).getTouchDelegate() != null;
    }

    static int blend(int fg, int bg) {
        float a = Color.alpha(fg) / 255f;
        return Color.rgb(Math.round(Color.red(fg) * a + Color.red(bg) * (1 - a)),
                Math.round(Color.green(fg) * a + Color.green(bg) * (1 - a)),
                Math.round(Color.blue(fg) * a + Color.blue(bg) * (1 - a)));
    }

    private static String describe(View v) {
        String id = "";
        try { if (v.getId() != View.NO_ID) id = "#" + v.getResources().getResourceEntryName(v.getId()); } catch (Exception ignored) { }
        String txt = v instanceof TextView ? " \"" + abbreviate(((TextView) v).getText()) + "\"" : "";
        CharSequence cd = v.getContentDescription();
        if (txt.isEmpty() && cd != null) txt = " cd=\"" + abbreviate(cd) + "\"";
        return v.getClass().getSimpleName() + id + txt;
    }

    private static String abbreviate(CharSequence s) {
        String t = String.valueOf(s).replace('\n', ' ');
        return t.length() > 28 ? t.substring(0, 28) + "…" : t;
    }

    private static void idle() {
        for (int i = 0; i < 6; i++) shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
    }
}
