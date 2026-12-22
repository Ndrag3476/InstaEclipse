package ps.reso.instaeclipse.mods.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.BlendModeColorFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.PopupWindow;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass pop-up menus: small menus that open next to a button (switch {@code glassMenus}).
 *
 * <p>Instagram's pop-up menus (the IGDS context menu {@code IgdsContextMenu}, plain
 * {@link PopupWindow}s, {@code ListPopupWindow}/{@code PopupMenu} drop-downs) live in their own
 * window, so the RenderEffect backdrop used by the other glass surfaces can't see the app behind
 * them. Instead the menu's plain fill is swapped for a rounded glass background ({@link
 * GlassConfig.Surface#SHEETS} look), and when the system allows cross-window blur the window's own
 * background blur (Android 12+) is drawn under the tint. Without it the tint stays a little
 * thicker (frosted). Our own module pop-ups are marked with
 * {@link IgColorRemapEngine#markModuleDialogView} and are left alone; tooltips, full-width
 * overlays and anything holding a video are skipped too.
 */
public final class GlassMenuHook {
    private static final String TAG = "(InstaEclipse | GlassMenu) ";
    private static volatile boolean installed;
    /** Popups we styled, with their glass, so the after-show step can add the window blur. */
    private static final Map<PopupWindow, MenuGlass> styled = new WeakHashMap<>();
    private static boolean styledLogged, blurLogged, noBlurLogged;
    private static int skipLogs;
    private static Method createBlur;
    private static boolean createBlurFailed;

    private GlassMenuHook() {}

    static boolean on() { return FeatureFlags.glassMenus && Build.VERSION.SDK_INT >= 31; }

    /** Called on every resume of the main activity (UIHookManager.setupHooks) and on live toggle. */
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
        install();
    }

    private static void install() {
        if (installed) return;
        synchronized (GlassMenuHook.class) {
            if (installed) return;
            installed = true;
        }
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                JitGuard.tick(param.method);
                if (!on() || !(param.thisObject instanceof PopupWindow pw)) return;
                try {
                    if (!pw.isShowing()) prepare(pw);
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ prepare: " + t);
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!on() || !(param.thisObject instanceof PopupWindow pw)) return;
                try {
                    MenuGlass g;
                    synchronized (styled) { g = styled.get(pw); }
                    if (g != null && pw.isShowing()) attachBlur(pw, g);
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ blur: " + t);
                }
            }
        };
        int n = 0;
        try {
            XposedHelpers.findAndHookMethod(PopupWindow.class, "showAsDropDown",
                    View.class, int.class, int.class, int.class, hook);
            n++;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ showAsDropDown hook: " + t);
        }
        try {
            XposedHelpers.findAndHookMethod(PopupWindow.class, "showAtLocation",
                    View.class, int.class, int.class, int.class, hook);
            n++;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ showAtLocation hook: " + t);
        }
        ModuleLog.line(TAG + "pop-up hooks " + n + "/2");
    }

    /** Swaps a plain menu fill for the glass background. Never throws into the popup's show. */
    private static void prepare(PopupWindow pw) {
        View content = pw.getContentView();
        if (content == null) return;
        if (IgColorRemapEngine.isModuleUiView(content) || content.getClass().getName().startsWith("ps.reso.")) return;
        if (content.getBackground() instanceof MenuGlass || pw.getBackground() instanceof MenuGlass) return;
        // Full-width pop-ups are overlays/cards (story stickers, previews), not menus.
        if (pw.getWidth() == ViewGroup.LayoutParams.MATCH_PARENT) return;
        if (notAMenu(content, 0)) return;

        float density = content.getResources().getDisplayMetrics().density;
        Drawable pbg = pw.getBackground();
        int pc = fillColor(pbg);
        if (pc != 0 && Color.alpha(pc) > 0) {
            MenuGlass g = new MenuGlass(pc, radiusOf(pbg, null, density), pbg, density);
            pw.setBackgroundDrawable(g);
            remember(pw, g);
            return;
        }
        View carrier = null;
        int color = 0;
        View v = content;
        for (int depth = 0; depth < 3 && v != null; depth++) {
            int c = fillColor(v.getBackground());
            if (c != 0 && Color.alpha(c) > 0) { carrier = v; color = c; break; }
            if (v instanceof ViewGroup g && g.getChildCount() == 1) v = g.getChildAt(0);
            else v = null;
        }
        if (carrier == null && !pw.getClass().getName().startsWith("android.")
                && content.getBackground() != null) {
            // Instagram's own context menu (IgdsContextMenu) paints its fill with a custom
            // drawable: read the colour from its middle instead.
            // Not laid out yet when the pop-up opens: the middle of a fill is the same at any size.
            int sw = content.getWidth() > 0 ? content.getWidth() : 400;
            int sh = content.getHeight() > 0 ? content.getHeight() : 400;
            int c = sampleColor(content.getBackground(), sw, sh);
            if (Color.alpha(c) > 0) { carrier = content; color = c; }
        }
        if (carrier == null) {
            if (skipLogs < 3) {
                skipLogs++;
                Drawable b = content.getBackground();
                ModuleLog.line(TAG + "pop-up left as is (" + content.getClass().getSimpleName() + " bg="
                        + (b == null ? "-" : b.getClass().getSimpleName())
                        + " popup bg=" + (pbg == null ? "-" : pbg.getClass().getSimpleName()) + ")");
            }
            return;
        }
        Drawable orig = carrier.getBackground();
        MenuGlass g = new MenuGlass(color, radiusOf(orig, carrier, density), orig, density);
        carrier.setBackground(g);
        if (carrier.getOutlineProvider() == ViewOutlineProvider.BACKGROUND) carrier.setClipToOutline(true);
        final View box = carrier;
        final int base = color;
        carrier.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (on() && view.getBackground() == g) clearInner(box, base, box.getWidth(), 0);
        });
        remember(pw, g);
    }

    private static void remember(PopupWindow pw, MenuGlass g) {
        synchronized (styled) { styled.put(pw, g); }
        if (!styledLogged) {
            styledLogged = true;
            ModuleLog.line(TAG + "✅ glass on pop-up " + pw.getClass().getName());
        }
    }

    /** Tooltips, nux bubbles and pop-ups holding a video are left alone. */
    private static boolean notAMenu(View v, int depth) {
        if (v instanceof SurfaceView || v instanceof TextureView) return true;
        String cls = v.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
        if (cls.contains("tooltip") || cls.contains("nux") || cls.contains("bubble")) return true;
        if (v.getId() != View.NO_ID) {
            try {
                String id = v.getResources().getResourceEntryName(v.getId());
                if (id.contains("tooltip") || id.contains("nux")) return true;
                // A tooltip's pointer sits right next to its bubble, not inside a menu row.
                if (depth <= 1 && id.contains("arrow")) return true;
            } catch (Throwable ignored) {}
        }
        if (depth >= 4 || !(v instanceof ViewGroup g)) return false;
        int n = Math.min(g.getChildCount(), 24);
        for (int i = 0; i < n; i++) if (notAMenu(g.getChildAt(i), depth + 1)) return true;
        return false;
    }

    /** Rows that repeat the menu's own fill would hide the glass: drop those fills. */
    private static void clearInner(View v, int color, int width, int depth) {
        if (!(v instanceof ViewGroup g) || depth > 4 || width <= 0) return;
        int c0 = color | 0xFF000000;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getWidth() < width * 0.9f) continue;
            int c = fillColor(ch.getBackground());
            if (c != 0 && (c | 0xFF000000) == c0) ch.setBackground(null);
            clearInner(ch, color, width, depth + 1);
        }
    }

    /** Adds the window's own background blur (cross-window blur, Android 12+) under the glass. */
    private static void attachBlur(PopupWindow pw, MenuGlass g) {
        View content = pw.getContentView();
        if (content == null || g.blur != null) return;
        Context ctx = content.getContext();
        WindowManager wm = ctx.getSystemService(WindowManager.class);
        if (wm == null) return;
        View root = content.getRootView();
        Object vri = root != null ? root.getParent() : null;
        if (vri == null) return;
        Drawable bbd = null;
        if (!createBlurFailed) {
            try {
                if (createBlur == null) {
                    createBlur = vri.getClass().getMethod("createBackgroundBlurDrawable");
                    createBlur.setAccessible(true);
                }
                bbd = (Drawable) createBlur.invoke(vri);
            } catch (Throwable t) {
                createBlurFailed = true;
                if (!noBlurLogged) {
                    noBlurLogged = true;
                    ModuleLog.line(TAG + "window blur not reachable, frosted tint only: " + t);
                }
            }
        }
        if (bbd == null) return;
        g.setBlur(bbd, wm.isCrossWindowBlurEnabled());
        Consumer<Boolean> listener = enabled -> g.setBlurEnabled(Boolean.TRUE.equals(enabled), content);
        try {
            wm.addCrossWindowBlurEnabledListener(ctx.getMainExecutor(), listener);
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {}
                @Override public void onViewDetachedFromWindow(View view) {
                    view.removeOnAttachStateChangeListener(this);
                    try { wm.removeCrossWindowBlurEnabledListener(listener); } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
        content.invalidate();
        if (!blurLogged) {
            blurLogged = true;
            ModuleLog.line(TAG + "window blur under pop-ups (cross-window blur "
                    + (wm.isCrossWindowBlurEnabled() ? "on" : "off") + ")");
        }
    }

    static int fillColor(Drawable d) {
        if (d instanceof InsetDrawable id && id.getDrawable() != null) d = id.getDrawable();
        int c = 0;
        if (d instanceof ColorDrawable cd) c = cd.getColor();
        else if (d instanceof GradientDrawable gd && gd.getColor() != null) c = gd.getColor().getDefaultColor();
        if (c == 0 || d == null) return c;
        // Dark menus tint a light shape with a colour filter (SRC_IN): the filter is the fill.
        ColorFilter f = d.getColorFilter();
        if (f instanceof BlendModeColorFilter bf) return (bf.getColor() & 0x00FFFFFF) | (c & 0xFF000000);
        if (f instanceof PorterDuffColorFilter pf) {
            try {
                Method m = PorterDuffColorFilter.class.getDeclaredMethod("getColor");
                m.setAccessible(true);
                return (((Integer) m.invoke(pf)) & 0x00FFFFFF) | (c & 0xFF000000);
            } catch (Throwable t) {
                return 0;
            }
        }
        if (f != null) return 0;
        return c;
    }

    /** The colour in the middle of {@code d} drawn at {@code w x h} (one pixel, once per pop-up). */
    private static int sampleColor(Drawable d, int w, int h) {
        android.graphics.Rect old = new android.graphics.Rect(d.getBounds());
        try {
            android.graphics.Bitmap px = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(px);
            c.translate(-w / 2f, -h / 2f);
            d.setBounds(0, 0, w, h);
            d.draw(c);
            int color = px.getPixel(0, 0);
            px.recycle();
            return color;
        } catch (Throwable t) {
            return 0;
        } finally {
            d.setBounds(old);
        }
    }

    private static float radiusOf(Drawable d, View v, float density) {
        if (d instanceof InsetDrawable id && id.getDrawable() != null) d = id.getDrawable();
        if (d instanceof GradientDrawable gd) {
            try {
                float[] radii = gd.getCornerRadii();
                if (radii != null && radii.length > 0 && radii[0] > 0) return radii[0];
            } catch (Throwable ignored) {}
            try { if (gd.getCornerRadius() > 0) return gd.getCornerRadius(); } catch (Throwable ignored) {}
        }
        return 14f * density;
    }

    /** Glass background of one pop-up menu, wired live to {@link GlassConfig.Surface#SHEETS}. */
    static final class MenuGlass extends Drawable {
        final int color;
        private final float radius, density;
        private final Drawable original;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        Drawable blur;
        private boolean blurEnabled;
        private Method setRadius, setCorner;
        private int lastBlurPx = -1;

        MenuGlass(int color, float radius, Drawable original, float density) {
            this.color = color;
            this.radius = radius;
            this.original = original;
            this.density = density;
        }

        void setBlur(Drawable d, boolean enabled) {
            blur = d;
            blurEnabled = enabled;
            try {
                setRadius = d.getClass().getMethod("setBlurRadius", int.class);
                setCorner = d.getClass().getMethod("setCornerRadius", float.class);
                setCorner.invoke(d, radius);
                d.setBounds(getBounds());
            } catch (Throwable t) {
                blur = null;
                ModuleLog.line(TAG + "window blur drawable unusable: " + t);
            }
        }

        void setBlurEnabled(boolean enabled, View v) {
            if (enabled == blurEnabled) return;
            blurEnabled = enabled;
            if (v != null && v.isAttachedToWindow()) v.invalidate();
        }

        private boolean on() { return GlassMenuHook.on(); }

        @Override
        protected void onBoundsChange(Rect b) {
            if (original != null) original.setBounds(b);
            if (blur != null) blur.setBounds(b);
        }

        @Override
        public void getOutline(Outline outline) {
            if (!on()) {
                if (original != null) original.getOutline(outline);
                return;
            }
            Rect b = getBounds();
            outline.setRoundRect(b.left, b.top, b.right, b.bottom, radius);
            // The elevation shadow would show through the see-through glass as a dark blob.
            outline.setAlpha(0f);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (!on() || b.isEmpty()) {
                if (original != null) original.draw(c);
                return;
            }
            try {
                int base = color;
                if (IgThemeEngine.isActive()) {
                    try { base = IgColorRemapEngine.remap(base); } catch (Throwable ignored) {}
                }
                GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.SHEETS);
                boolean dark = GlassLook.luminance(base) < 0.5f;
                int tintRgb = GlassLook.resolveTintColor(base, dark, p);
                boolean solid = p.style == GlassConfig.Style.SOLID;
                boolean blurred = false;
                if (!solid && blur != null && blurEnabled && p.blur > 0) {
                    int px = Math.max(1, Math.round(Math.min(36f, p.blurDp() + 8f) * density));
                    if (px != lastBlurPx) {
                        setRadius.invoke(blur, px);
                        lastBlurPx = px;
                    }
                    blur.draw(c);
                    blurred = true;
                }
                rect.set(b);
                float a = p.tintAlpha(dark, blurred || solid);
                if (!solid && p.style != GlassConfig.Style.CLEAR && p.tint > 5) a = Math.min(0.95f, a + 0.14f);
                fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
                c.drawRoundRect(rect, radius, radius, fill);
                if (p.glassGlow > 0 && !solid) GlassLook.glow(c, rect, Math.max(radius, 1f), density, dark, p);
                if (p.edgeHighlight > 0) GlassLook.rim(c, rect, Math.max(radius, 1f), density, dark, p);
            } catch (Throwable t) {
                blur = null;
                if (original != null) original.draw(c);
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
