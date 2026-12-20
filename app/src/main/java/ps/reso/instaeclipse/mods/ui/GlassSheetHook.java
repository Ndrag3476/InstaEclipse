package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass sheets: Instagram's bottom sheets (comments, share, the post's ... menu and the other
 * menus that slide up) get the glass look, frosted or liquid as chosen in the Liquid glass section.
 *
 * The sheets live in {@code layout_container_bottom_sheet}, drawn over the main panel. The sheet's
 * plain background is swapped for a drawable that blurs what is drawn behind it (every view drawn
 * before the sheet, found by walking up from the sheet), tints it in the sheet's own colour and,
 * for liquid, bends the top edge with the lens and adds the bright rim. Android 12+ with hardware
 * drawing; elsewhere the sheet keeps its own background. View ids only. Main thread only.
 */
public final class GlassSheetHook {
    private static final String TAG = "(InstaEclipse | GlassSheet) ";
    private static final String[] CHAIN = {"layout_container_bottom_sheet", "bottom_sheet_container",
            "bottom_sheet_content_container", "bottom_sheet_container_view"};
    private static final Set<View> watched = Collections.newSetFromMap(new WeakHashMap<>());
    private static int hostId, sheetId;
    private static final int[] chainIds = new int[CHAIN.length];
    private static boolean idsResolved, logged, clearedLogged;
    private static int dumps;

    private GlassSheetHook() {}

    static boolean on() { return FeatureFlags.glassSheets && Build.VERSION.SDK_INT >= 31; }

    /** Called on every resume of the main activity (UIHookManager.setupHooks). */
    @SuppressLint("DiscouragedApi")
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
        try {
            if (!idsResolved) {
                String pkg = a.getPackageName();
                hostId = a.getResources().getIdentifier("activity_and_camera_shared_views_main_container", "id", pkg);
                sheetId = a.getResources().getIdentifier("layout_container_bottom_sheet", "id", pkg);
                for (int i = 0; i < CHAIN.length; i++) chainIds[i] = a.getResources().getIdentifier(CHAIN[i], "id", pkg);
                idsResolved = true;
            }
            if (hostId == 0 || sheetId == 0) return;
            View host = a.findViewById(hostId);
            if (!(host instanceof ViewGroup g) || !watched.add(host)) return;
            host.getViewTreeObserver().addOnGlobalLayoutListener(() -> apply(g));
            apply(g);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    /** Cheap while no sheet is open: the host is empty or its sheet already has the glass. */
    private static void apply(ViewGroup host) {
        if (!on() || host.getChildCount() == 0) return;
        try {
            View sheet = host.findViewById(sheetId);
            if (sheet == null || sheet.getVisibility() != View.VISIBLE) return;
            // The outermost view of the sheet that paints a background carries the glass; inner
            // views that paint the same plain fill are cleared so the glass shows through.
            List<View> chain = new ArrayList<>();
            collectChain(sheet, chain, 0);
            View carrier = null;
            int color = 0;
            for (View v : chain) {
                Drawable bg = v.getBackground();
                if (bg instanceof SheetGlass sg) { carrier = v; color = sg.color; break; }
                int c = fillColor(bg);
                if (c != 0 && Color.alpha(c) > 0) { carrier = v; color = c; break; }
            }
            if (carrier == null) {
                if (!logged) {
                    logged = true;
                    StringBuilder sb = new StringBuilder();
                    for (View v : chain) sb.append(' ').append(name(v)).append('=')
                            .append(v.getBackground() == null ? "-" : v.getBackground().getClass().getName());
                    ModuleLog.line(TAG + "no plain sheet background:" + sb);
                }
                return;
            }
            if (!(carrier.getBackground() instanceof SheetGlass)) {
                float density = carrier.getResources().getDisplayMetrics().density;
                SheetGlass glass = new SheetGlass(carrier, color, topRadius(carrier.getBackground(), density),
                        carrier.getBackground(), density);
                carrier.setBackground(glass);
                glass.follow(carrier);
                if (!logged) {
                    logged = true;
                    ModuleLog.line(TAG + "✅ sheet glass on " + name(carrier));
                }
            }
            // Inside the sheet, the screen it shows (comments, a menu) often paints the same plain
            // fill again over the whole sheet: clear those wide fills so the glass shows through.
            clearInner(carrier, color, carrier.getWidth(), 0);
            if (dumps < 3 && carrier.getHeight() > 0) {
                dumps++;
                StringBuilder sb = new StringBuilder();
                dump(carrier, carrier.getWidth(), 0, sb);
                ModuleLog.line(TAG + "inside the sheet (#" + Integer.toHexString(color) + "):" + sb);
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ " + t);
        }
    }

    /**
     * Clears plain fills in the sheet's colour on views at least 90% as wide as the sheet (the
     * screen's root, lists, headers), a few levels down. Narrow views (buttons, chips) keep theirs.
     */
    private static void clearInner(View v, int color, int width, int depth) {
        if (!(v instanceof ViewGroup g) || depth > 8 || width <= 0) return;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getWidth() < width * 0.9f) continue;
            int c = fillColor(ch.getBackground());
            if (c != 0 && Color.alpha(c) > 0 && (c | 0xFF000000) == (color | 0xFF000000)) {
                ch.setBackground(null);
                if (!clearedLogged) {
                    clearedLogged = true;
                    ModuleLog.line(TAG + "cleared inner fill on " + name(ch));
                }
            }
            clearInner(ch, color, width, depth + 1);
        }
    }

    /** Wide views inside the sheet that still paint something, for the log (first sheets only). */
    private static void dump(View v, int width, int depth, StringBuilder sb) {
        if (!(v instanceof ViewGroup g) || depth > 8 || sb.length() > 1500) return;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getWidth() < width * 0.9f) continue;
            Drawable bg = ch.getBackground();
            if (bg != null) {
                int c = fillColor(bg);
                sb.append(' ').append(depth).append(':').append(name(ch)).append('=')
                        .append(c != 0 ? "#" + Integer.toHexString(c) : bg.getClass().getSimpleName());
            }
            dump(ch, width, depth + 1, sb);
        }
    }

    /** The sheet views by id, outermost first (a few levels only). */
    private static void collectChain(View v, List<View> out, int depth) {
        if (depth > 6) return;
        int id = v.getId();
        for (int cid : chainIds) if (cid != 0 && cid == id) { out.add(v); break; }
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) collectChain(g.getChildAt(i), out, depth + 1);
    }

    private static String name(View v) {
        try { return v.getResources().getResourceEntryName(v.getId()); } catch (Throwable t) { return v.getClass().getSimpleName(); }
    }

    /** The plain colour a background paints, or 0 when it isn't a plain fill. */
    private static int fillColor(Drawable d) {
        if (d instanceof ColorDrawable cd) return cd.getColor();
        if (d instanceof GradientDrawable gd && gd.getColor() != null) return gd.getColor().getDefaultColor();
        return 0;
    }

    private static float topRadius(Drawable d, float density) {
        if (d instanceof GradientDrawable gd) {
            try {
                float[] radii = gd.getCornerRadii();
                if (radii != null && radii.length > 0) return radii[0];
            } catch (Throwable ignored) {}
            try { if (gd.getCornerRadius() > 0) return gd.getCornerRadius(); } catch (Throwable ignored) {}
        }
        return 0f; // plain fill: square corners, as Instagram drew it
    }

    /** The glass background of one sheet. */
    static final class SheetGlass extends Drawable {
        final int color;
        private final java.lang.ref.WeakReference<View> host;
        private final float radius, density;
        private final Drawable original;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int[] loc = new int[2];
        private final int[] other = new int[2];
        private Object clipNode, blurNode, lensShader;
        private int effectKey = -1;
        private boolean drawing;
        private int drawnX = Integer.MIN_VALUE, drawnY = Integer.MIN_VALUE;

        SheetGlass(View host, int color, float radius, Drawable original, float density) {
            this.host = new java.lang.ref.WeakReference<>(host);
            this.color = color;
            this.radius = radius;
            this.original = original;
            this.density = density;
        }

        /**
         * Sliding in, dragging and closing move the sheet without drawing it again; the blur was
         * recorded for where it was, so draw again when it has moved.
         */
        void follow(View v) {
            android.view.ViewTreeObserver.OnPreDrawListener pre = () -> {
                if (on() && v.getBackground() == this) {
                    v.getLocationInWindow(other);
                    if (other[0] != drawnX || other[1] != drawnY) v.invalidate();
                }
                return true;
            };
            v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) { view.getViewTreeObserver().addOnPreDrawListener(pre); }
                @Override public void onViewDetachedFromWindow(View view) { view.getViewTreeObserver().removeOnPreDrawListener(pre); }
            });
            if (v.isAttachedToWindow()) v.getViewTreeObserver().addOnPreDrawListener(pre);
        }

        @Override
        protected void onBoundsChange(Rect b) {
            if (original != null) original.setBounds(b);
        }

        @Override
        public void draw(Canvas c) {
            View v = host.get();
            Rect b = getBounds();
            if (!on() || v == null || b.isEmpty() || drawing || !c.isHardwareAccelerated()) {
                if (original != null) original.draw(c);
                return;
            }
            int base = color;
            if (IgThemeEngine.isActive()) {
                try { base = IgColorRemapEngine.remap(base); } catch (Throwable ignored) {}
            }
            boolean dark = luminance(base) < 0.5f;
            boolean liquid = FeatureFlags.liquidGlass;
            boolean blurred;
            drawing = true;
            try {
                blurred = blur(c, b, v, base | 0xFF000000, liquid);
            } catch (Throwable t) {
                blurred = false;
            } finally {
                drawing = false;
            }
            if (!blurred) {
                if (original != null) original.draw(c);
                return;
            }
            // Text sits on sheets, so they keep more tint than the tab bar.
            float a = liquid ? (dark ? 0.55f : 0.62f) : (dark ? 0.70f : 0.76f);
            fill.setColor((base & 0x00FFFFFF) | (Math.round(255 * a) << 24));
            // Rounded at the top only: the bottom runs on past the screen edge.
            rect.set(b);
            rect.bottom += radius;
            int save = c.save();
            c.clipRect(b);
            c.drawRoundRect(rect, radius, radius, fill);
            if (liquid) GlassLook.rim(c, rect, Math.max(radius, 1f), density, dark);
            c.restoreToCount(save);
        }

        @android.annotation.TargetApi(31)
        private boolean blur(Canvas c, Rect b, View v, int opaque, boolean liquid) {
            if (clipNode == null) {
                clipNode = new RenderNode("ie_sheet_clip");
                blurNode = new RenderNode("ie_sheet_blur");
            }
            RenderNode clip = (RenderNode) clipNode;
            RenderNode blur = (RenderNode) blurNode;
            boolean lens = liquid && GlassLook.lensAvailable();
            int w = b.width(), h = b.height();
            int m = lens ? Math.round(GlassLook.MARGIN_DP * density) : 0;
            int key = !liquid ? 0 : lens ? 1 : 2;
            int under = Math.round(radius); // the rounded bottom is kept off screen
            boolean moved = false;
            if (lens) {
                try {
                    if (lensShader == null) lensShader = GlassLook.newLens();
                    moved = GlassLook.setUniforms(lensShader, m, w, h + under, Math.max(radius, 1f), density);
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
            }
            if (key != effectKey || moved) {
                try {
                    blur.setRenderEffect(GlassLook.effect((liquid ? 16f : 28f) * density, lens ? lensShader : null));
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
                effectKey = key;
            }
            int bw = w + 2 * m, bh = h + 2 * m;
            v.getLocationInWindow(loc);
            drawnX = loc[0];
            drawnY = loc[1];
            float ox = loc[0] + b.left - m, oy = loc[1] + b.top - m;

            blur.setPosition(0, 0, bw, bh);
            RecordingCanvas rc = blur.beginRecording(bw, bh);
            try {
                rc.drawColor(opaque);
                drawBehind(rc, v, ox, oy, bw, bh);
            } finally {
                blur.endRecording();
            }
            clip.setPosition(b.left, b.top, b.right, b.bottom);
            Outline o = new Outline();
            o.setRoundRect(0, 0, w, h + under, radius);
            clip.setOutline(o);
            clip.setClipToOutline(true);
            RecordingCanvas cc = clip.beginRecording(w, h);
            try {
                if (m != 0) cc.translate(-m, -m);
                cc.drawRenderNode(blur);
            } finally {
                clip.endRecording();
            }
            c.drawRenderNode(clip);
            return true;
        }

        /**
         * Draws everything that is drawn before {@code target}: at each level up to the content
         * view, the siblings that come before the branch holding the target, farthest back first.
         */
        private void drawBehind(Canvas rc, View target, float ox, float oy, int bw, int bh) {
            List<View> path = new ArrayList<>();
            View cur = target;
            while (cur != null) {
                path.add(0, cur);
                if (cur.getId() == android.R.id.content) break;
                ViewParent p = cur.getParent();
                cur = p instanceof View pv ? pv : null;
            }
            for (int level = 0; level + 1 < path.size(); level++) {
                if (!(path.get(level) instanceof ViewGroup parent)) return;
                View branch = path.get(level + 1);
                int idx = parent.indexOfChild(branch);
                for (int i = 0; i < idx; i++) {
                    View s = parent.getChildAt(i);
                    if (s.getVisibility() != View.VISIBLE || s.getAlpha() <= 0f || s.getWidth() == 0) continue;
                    s.getLocationInWindow(other);
                    float dx = other[0] - ox, dy = other[1] - oy;
                    if (dx >= bw || dy >= bh || dx + s.getWidth() <= 0 || dy + s.getHeight() <= 0) continue;
                    int save = rc.save();
                    rc.translate(dx - s.getScrollX(), dy - s.getScrollY());
                    GlassLook.drawSkippingVideo(rc, s);
                    rc.restoreToCount(save);
                }
            }
        }

        private static float luminance(int c) {
            return (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f;
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
