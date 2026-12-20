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
 * Glass sheets: Instagram's bottom sheets (comments, share, post ... menus and other slide-up
 * sheets) rendered through the shared {@link GlassConfig} / {@link GlassLook} system (global
 * settings with optional per-surface overrides for {@link GlassConfig.Surface#SHEETS}).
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

    /** Called on every resume of the main activity (UIHookManager.setupHooks) and on live toggle. */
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
            if (!(host instanceof ViewGroup g)) return;
            if (watched.add(host)) {
                host.getViewTreeObserver().addOnGlobalLayoutListener(() -> apply(g));
            }
            apply(g);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    private static void apply(ViewGroup host) {
        if (!on() || host.getChildCount() == 0) return;
        try {
            View sheet = host.findViewById(sheetId);
            if (sheet == null || sheet.getVisibility() != View.VISIBLE) return;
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

    private static void collectChain(View v, List<View> out, int depth) {
        if (depth > 6) return;
        int id = v.getId();
        for (int cid : chainIds) if (cid != 0 && cid == id) { out.add(v); break; }
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) collectChain(g.getChildAt(i), out, depth + 1);
    }

    private static String name(View v) {
        try { return v.getResources().getResourceEntryName(v.getId()); } catch (Throwable t) { return v.getClass().getSimpleName(); }
    }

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
        return 0f;
    }

    /** Glass background of one bottom sheet, wired live to {@link GlassConfig.Surface#SHEETS}. */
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
        private int effectKey = Integer.MIN_VALUE;
        private boolean drawing;
        private int drawnX = Integer.MIN_VALUE, drawnY = Integer.MIN_VALUE;

        SheetGlass(View host, int color, float radius, Drawable original, float density) {
            this.host = new java.lang.ref.WeakReference<>(host);
            this.color = color;
            this.radius = radius;
            this.original = original;
            this.density = density;
            GlassLive.register(host, () -> {
                effectKey = Integer.MIN_VALUE;
                View v = this.host.get();
                if (v != null && v.isAttachedToWindow()) v.invalidate();
            });
        }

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
            GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.SHEETS);
            boolean dark = GlassLook.luminance(base) < 0.5f;
            int tintRgb = GlassLook.resolveTintColor(base, dark, p);
            boolean solidStyle = p.style == GlassConfig.Style.SOLID;

            rect.set(b);
            rect.bottom += radius;

            boolean blurred = false;
            if (!solidStyle && GlassLook.needsBackdrop(p)) {
                drawing = true;
                try {
                    blurred = blur(c, b, v, base | 0xFF000000, p);
                } catch (Throwable t) {
                    blurred = false;
                } finally {
                    drawing = false;
                }
                if (!blurred) {
                    if (original != null) original.draw(c);
                    return;
                }
            } else {
                blurred = true;
            }

            // Text sits on sheets: keep gentle readability lift for Liquid/Frosted while honoring 0..100%.
            float a = p.tintAlpha(dark, !solidStyle);
            if (!solidStyle && p.style != GlassConfig.Style.CLEAR && p.tint > 5) {
                a = Math.min(0.95f, a + 0.14f);
            }
            fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
            int save = c.save();
            c.clipRect(b);
            c.drawRoundRect(rect, radius, radius, fill);
            if (p.glassGlow > 0 && !solidStyle) {
                GlassLook.glow(c, rect, Math.max(radius, 1f), density, dark, p);
            }
            if (p.edgeHighlight > 0) {
                GlassLook.rim(c, rect, Math.max(radius, 1f), density, dark, p);
            }
            c.restoreToCount(save);
        }

        @android.annotation.TargetApi(31)
        private boolean blur(Canvas c, Rect b, View v, int opaque, GlassConfig.Params p) {
            if (clipNode == null) {
                clipNode = new RenderNode("ie_sheet_clip");
                blurNode = new RenderNode("ie_sheet_blur");
            }
            RenderNode clip = (RenderNode) clipNode;
            RenderNode blur = (RenderNode) blurNode;
            boolean lens = GlassLook.usesLens(p);
            int w = b.width(), h = b.height();
            int m = lens ? Math.round(GlassLook.MARGIN_DP * density) : 0;
            int key = (p.effectFingerprint() * 31) ^ (lens ? 1 : 0);
            int under = Math.round(radius);
            boolean moved = false;
            if (lens) {
                try {
                    if (lensShader == null) lensShader = GlassLook.newLens();
                    moved = GlassLook.setUniforms(lensShader, m, w, h + under, Math.max(radius, 1f), density, p);
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
            }
            if (key != effectKey || moved) {
                try {
                    // Add a subtle readability boost over nav bar blur for dense comment text unless blur=0.
                    float blurDp = p.blur > 0 ? Math.min(36f, p.blurDp() + (p.style == GlassConfig.Style.CLEAR ? 2f : 8f)) : 0f;
                    blur.setRenderEffect(GlassLook.effect(blurDp * density, p, lens ? lensShader : null));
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
                GlassLook.drawBehindPath(rc, v, ox, oy, bw, bh, other);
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

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
