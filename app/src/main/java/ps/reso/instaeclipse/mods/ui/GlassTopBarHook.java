package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;

import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass top bar on Home: the feed scrolls under the Instagram logo row, drawn through the shared
 * {@link GlassConfig} / {@link GlassLook} optical engine (Liquid, Frosted, Clear, or Solid, with
 * live blur, refraction, vibrancy, tint, glow, edge highlight, and shadow).
 *
 * <p>Also coordinates cleanly with top-positioned navigation ({@link GlassTabBarHook#topNavHeightPx})
 * by shifting the Home action bar below the top nav bar when top positioning is active.
 */
public final class GlassTopBarHook {
    private static final String TAG = "(InstaEclipse | GlassTopBar) ";
    private static final Map<View, Bar> bars = new java.util.WeakHashMap<>();
    private static final java.util.Set<View> watched =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static int panelId, outerId, titleId, buttonsId, dividerId, containerId, wrapperId, actionBarId;
    private static boolean idsResolved;
    private static WeakReference<View> lastTitle = new WeakReference<>(null);
    private static int backgroundAttr = -1;

    private GlassTopBarHook() {}

    static boolean on() { return FeatureFlags.glassTopBar && Build.VERSION.SDK_INT >= 31; }

    /** Called on every resume of the main activity (UIHookManager.setupHooks) and on live toggle. */
    @SuppressLint("DiscouragedApi")
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
        try {
            if (!idsResolved) {
                String pkg = a.getPackageName();
                panelId = a.getResources().getIdentifier("layout_container_main_panel", "id", pkg);
                outerId = a.getResources().getIdentifier("action_bar_LinearLayout", "id", pkg);
                titleId = a.getResources().getIdentifier("main_feed_action_bar", "id", pkg);
                buttonsId = a.getResources().getIdentifier("action_bar_action_buttons", "id", pkg);
                dividerId = a.getResources().getIdentifier("action_bar_divider", "id", pkg);
                containerId = a.getResources().getIdentifier("action_bar_container", "id", pkg);
                wrapperId = a.getResources().getIdentifier("action_bar_wrapper", "id", pkg);
                actionBarId = a.getResources().getIdentifier("action_bar", "id", pkg);
                idsResolved = true;
            }
            if (panelId == 0 || titleId == 0) return;
            View panel = a.findViewById(panelId);
            if (!(panel instanceof ViewGroup g)) return;
            if (watched.add(panel)) {
                panel.getViewTreeObserver().addOnGlobalLayoutListener(() -> find(g));
            }
            find(g);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    private static void find(ViewGroup panel) {
        if (!on()) return;
        View known = lastTitle.get();
        if (known != null && known.isAttachedToWindow() && known.getRootView() == panel.getRootView()) {
            Bar b = bars.get(known);
            if (b != null) b.invalidateNow();
            return;
        }
        try {
            View title = panel.findViewById(titleId);
            if (title == null || title.getHeight() == 0) {
                View shared = containerId != 0 ? panel.findViewById(containerId) : null;
                if (shared == null || shared.getHeight() == 0 || !shared.isShown()) return;
                title = shared;
            }
            if (!bars.containsKey(title)) {
                Bar b = Bar.create(title);
                if (b == null) return;
                bars.put(title, b);
            }
            lastTitle = new WeakReference<>(title);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ find: " + t);
        }
    }

    /**
     * The strip behind the clock on Home (edge to edge): drawn as the same glass as the bar under
     * it so strip and bar read as one piece.
     */
    static boolean strip(Canvas c, View page, Rect b, int strip, float solid) {
        if (!on() || page == null || !c.isHardwareAccelerated() || bars.isEmpty()) return false;
        try {
            for (Bar bar : bars.values()) {
                View carrier = bar.carrierRef.get();
                if (carrier == null || bar.restored || !carrier.isAttachedToWindow()
                        || carrier.getBackground() != bar.glass || !inside(carrier, page)) continue;
                return bar.strip(c, page, b, strip, solid);
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ strip: " + t);
        }
        return false;
    }

    private static boolean inside(View v, View parent) {
        for (Object p = v.getParent(); p instanceof View q; p = q.getParent()) if (q == parent) return true;
        return false;
    }

    private static int fillColor(Drawable d) {
        if (d instanceof ColorDrawable cd) return cd.getColor();
        if (d instanceof GradientDrawable gd && gd.getColor() != null) return gd.getColor().getDefaultColor();
        return 0;
    }

    private static String name(View v) {
        try { return v.getResources().getResourceEntryName(v.getId()); } catch (Throwable t) { return v.getClass().getSimpleName(); }
    }

    @SuppressLint("DiscouragedApi")
    private static int pageColor(View v) {
        int c = Color.WHITE;
        try {
            TypedValue tv = new TypedValue();
            if (backgroundAttr == -1)
                backgroundAttr = v.getResources().getIdentifier("igds_color_primary_background", "attr", v.getContext().getPackageName());
            if (backgroundAttr != 0 && v.getContext().getTheme().resolveAttribute(backgroundAttr, tv, true)) {
                if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) c = tv.data;
                else if (tv.resourceId != 0) c = v.getContext().getColor(tv.resourceId);
            }
        } catch (Throwable ignored) {}
        return c | 0xFF000000;
    }

    private static final class Bar {
        final WeakReference<View> carrierRef, titleRef, listRef, dividerRef;
        final Drawable original;
        final Map<View, Drawable> cleared = new java.util.WeakHashMap<>();
        final TopGlass glass;
        TopGlass stripGlass;
        WeakReference<View> stripHost = new WeakReference<>(null);
        private final Rect stripRect = new Rect();
        final WeakReference<View> topRef;
        boolean listClipped, dividerHidden, raised;
        float topZ;
        int dividerVisibility = View.VISIBLE;
        boolean restored, lostLogged;
        int sigListY = Integer.MIN_VALUE, sigFirstTop, sigCount, sigBarY, sigTitleY;
        private final int[] at = new int[2];
        ViewTreeObserver.OnPreDrawListener pre;
        ViewTreeObserver.OnScrollChangedListener scroll;

        private Bar(View top, View carrier, View title, View list, View divider, Drawable original, int color, float density) {
            topRef = new WeakReference<>(top);
            carrierRef = new WeakReference<>(carrier);
            titleRef = new WeakReference<>(title);
            listRef = new WeakReference<>(list);
            dividerRef = new WeakReference<>(divider);
            this.original = original;
            glass = new TopGlass(carrier, top, title, color, original, density, GlassConfig.Surface.TOP_BAR);
            GlassLive.register(carrier, this::invalidateNow);
        }

        void invalidateNow() {
            View carrier = carrierRef.get();
            if (carrier == null) return;
            if (!on()) {
                restore(carrier);
                return;
            }
            glass.invalidateEffect();
            if (stripGlass != null) stripGlass.invalidateEffect();
            carrier.invalidate();
            View page = stripHost.get();
            if (page != null && page.isAttachedToWindow()) page.invalidate();
        }

        static Bar create(View title) {
            View outer = title.getParent() instanceof View p && p.getId() == outerId ? p : null;
            View buttons = buttonsId != 0 ? title.findViewById(buttonsId) : null;
            View divider = dividerId != 0 ? title.findViewById(dividerId) : null;
            View top = outer != null ? outer : title;
            if (!(top.getParent() instanceof ViewGroup frame)) return null;
            View list = frame.findViewById(android.R.id.list);
            if (list == null) {
                ModuleLog.line(TAG + "no feed list next to the top bar");
                return null;
            }
            View wrapper = wrapperId != 0 && title.getId() == containerId ? title.findViewById(wrapperId) : null;
            View actionBar = actionBarId != 0 && title.getId() == containerId ? title.findViewById(actionBarId) : null;
            View[] chain = {outer, title, wrapper, actionBar, buttons};
            View carrier = null;
            int color = 0;
            StringBuilder seen = new StringBuilder();
            for (View v : chain) {
                if (v == null) continue;
                Drawable bg = v.getBackground();
                seen.append(' ').append(name(v)).append('=').append(bg == null ? "-" : bg.getClass().getSimpleName());
                if (bg instanceof TopGlass) return null;
                int c = fillColor(bg);
                if (carrier == null && c != 0 && Color.alpha(c) > 0) { carrier = v; color = c; }
                else if (carrier == null && bg != null && fillColor(bg) == 0 && !(bg instanceof ColorDrawable)) {
                    ModuleLog.line(TAG + "top bar background not plain, left alone:" + seen);
                    return null;
                }
            }
            if (carrier == null) {
                carrier = top;
                color = pageColor(top);
            }
            float density = carrier.getResources().getDisplayMetrics().density;
            Bar b = new Bar(top, carrier, title, list, divider, carrier.getBackground(), color, density);
            b.apply(chain, color, frame);
            carrier.getLocationInWindow(b.at);
            int barY = b.at[1];
            list.getLocationInWindow(b.at);
            ModuleLog.line(TAG + "✅ on " + name(carrier) + " #" + Integer.toHexString(color)
                    + " bar " + barY + "+" + carrier.getHeight() + ", list at " + b.at[1]
                    + " pad " + list.getPaddingTop() + (b.listClipped ? " (was clipped)" : "") + ";" + seen);
            return b;
        }

        private void apply(View[] chain, int color, ViewGroup frame) {
            View carrier = carrierRef.get(), list = listRef.get();
            if (carrier == null || list == null) return;
            carrier.setBackground(glass);
            boolean past = false;
            for (View v : chain) {
                if (v == null) continue;
                if (v == carrier) { past = true; continue; }
                if (!past) continue;
                int c = fillColor(v.getBackground());
                if (c != 0 && (c | 0xFF000000) == (color | 0xFF000000)) {
                    cleared.put(v, v.getBackground());
                    v.setBackground(null);
                }
            }
            if (list instanceof ViewGroup g && g.getClipToPadding()) {
                g.setClipToPadding(false);
                listClipped = true;
            }
            hideDivider();
            View top = topRef.get();
            if (top != null) {
                float feedZ = 0f;
                int idx = frame.indexOfChild(top);
                for (int i = 0; i < idx; i++) {
                    View s = frame.getChildAt(i);
                    if (s.getVisibility() == View.VISIBLE) feedZ = Math.max(feedZ, s.getZ());
                }
                if (top.getZ() < feedZ) {
                    topZ = top.getTranslationZ();
                    top.setTranslationZ(topZ + feedZ - top.getZ());
                    raised = true;
                }
            }
            pre = this::beforeDraw;
            scroll = () -> {
                View v = carrierRef.get();
                if (v != null && on() && !restored && v.getBackground() == glass && v.isShown()) {
                    v.invalidate();
                    View page = stripHost.get();
                    if (page != null && page.isAttachedToWindow()) page.invalidate();
                }
            };
            carrier.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) { listen(view, true); }
                @Override public void onViewDetachedFromWindow(View view) { listen(view, false); }
            });
            if (carrier.isAttachedToWindow()) listen(carrier, true);
        }

        private void listen(View v, boolean add) {
            if (restored) return;
            ViewTreeObserver o = v.getViewTreeObserver();
            if (add) {
                o.addOnPreDrawListener(pre);
                o.addOnScrollChangedListener(scroll);
            } else {
                o.removeOnPreDrawListener(pre);
                o.removeOnScrollChangedListener(scroll);
            }
        }

        boolean strip(Canvas c, View page, Rect b, int strip, float solid) {
            View top = topRef.get();
            if (top == null) return false;
            if (stripGlass == null || stripHost.get() != page) {
                stripGlass = new TopGlass(page, top, null, glass.color, null, glass.density, GlassConfig.Surface.TOP_BAR);
                stripHost = new WeakReference<>(page);
            }
            int more = Math.round((b.height() - strip) * Math.max(0f, 1f - solid));
            stripRect.set(b.left, b.top, b.right, b.top + strip + more);
            float alone = Math.max(0f, 1f - solid);
            stripGlass.heavy = alone > 0.5f;
            stripGlass.veil = alone;
            return stripGlass.paint(c, page, stripRect, more > 0 ? b.top + strip : stripRect.bottom, 1f);
        }

        private void hideDivider() {
            View d = dividerRef.get();
            if (d == null || d.getVisibility() != View.VISIBLE) return;
            if (!dividerHidden) dividerVisibility = d.getVisibility();
            dividerHidden = true;
            d.setVisibility(View.INVISIBLE);
        }

        private boolean beforeDraw() {
            try {
                View carrier = carrierRef.get();
                if (carrier == null) return true;
                if (!on()) { restore(carrier); return true; }
                if (carrier.getBackground() != glass) {
                    if (!lostLogged) {
                        lostLogged = true;
                        ModuleLog.line(TAG + "Instagram set the top bar background again: "
                                + (carrier.getBackground() == null ? "-" : carrier.getBackground().getClass().getSimpleName()));
                    }
                    return true;
                }
                if (!carrier.isShown()) return true;
                hideDivider();
                View list = listRef.get(), title = titleRef.get();
                int listY = 0, firstTop = 0, count = 0, titleY = 0;
                if (list != null) {
                    list.getLocationInWindow(at);
                    listY = at[1];
                    if (list instanceof ViewGroup g && g.getChildCount() > 0) {
                        count = g.getChildCount();
                        firstTop = g.getChildAt(0).getTop();
                    }
                }
                carrier.getLocationInWindow(at);
                int barY = at[1];
                if (title != null && title != carrier) {
                    title.getLocationInWindow(at);
                    titleY = at[1];
                }
                if (listY != sigListY || firstTop != sigFirstTop || count != sigCount || barY != sigBarY || titleY != sigTitleY) {
                    sigListY = listY;
                    sigFirstTop = firstTop;
                    sigCount = count;
                    sigBarY = barY;
                    sigTitleY = titleY;
                    carrier.invalidate();
                    View page = stripHost.get();
                    if (page != null && page.isAttachedToWindow()) page.invalidate();
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ " + t);
            }
            return true;
        }

        private void restore(View carrier) {
            if (restored) return;
            restored = true;
            try {
                listen(carrier, false);
            } catch (Throwable ignored) {}
            try {
                if (carrier.getBackground() == glass) carrier.setBackground(original);
                for (Map.Entry<View, Drawable> e : new LinkedHashMap<>(cleared).entrySet())
                    if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
                cleared.clear();
                View list = listRef.get();
                if (listClipped && list instanceof ViewGroup g) g.setClipToPadding(true);
                View d = dividerRef.get();
                if (dividerHidden && d != null && d.getVisibility() == View.INVISIBLE) d.setVisibility(dividerVisibility);
                View top = topRef.get();
                if (raised && top != null) top.setTranslationZ(topZ);
                bars.values().remove(this);
                ModuleLog.line(TAG + "off, top bar put back");
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ restore: " + t);
            }
        }
    }

    /**
     * Glass backdrop for the top bar, status strip, and DM chat header, driven live by
     * {@link GlassConfig} and {@link GlassLook}.
     */
    static final class TopGlass extends Drawable {
        final int color;
        final float density;
        final GlassConfig.Surface surface;
        private final WeakReference<View> host, branch, row;
        private final Drawable original;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgeLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fade = new Paint();
        private final Rect glassRect = new Rect();
        private final RectF areaF = new RectF();
        private final int[] loc = new int[2];
        private final int[] other = new int[2];
        private Object clipNode, blurNode, lensShader;
        private int effectKey = Integer.MIN_VALUE, fadeFrom = -1, fadeTo = -1;
        private boolean drawing, failedLogged;
        boolean heavy;
        float veil;
        java.util.function.BooleanSupplier gate = GlassTopBarHook::on;
        /** Optional cap on veil opacity (0..1); below 0 uses the resolved config directly. */
        float veilScale = 1f;
        float fadeFraction = 0.42f;

        TopGlass(View host, View branch, View row, int color, Drawable original, float density,
                 GlassConfig.Surface surface) {
            this.host = new WeakReference<>(host);
            this.branch = new WeakReference<>(branch);
            this.row = new WeakReference<>(row);
            this.color = color;
            this.original = original;
            this.density = density;
            this.surface = surface == null ? GlassConfig.Surface.TOP_BAR : surface;
            fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT));
        }

        void invalidateEffect() {
            effectKey = Integer.MIN_VALUE;
        }

        @Override
        protected void onBoundsChange(Rect b) {
            if (original != null) original.setBounds(b);
        }

        @Override
        public void draw(Canvas c) {
            View v = host.get();
            Rect b = getBounds();
            if (!gate.getAsBoolean() || v == null || b.isEmpty() || drawing || !c.isHardwareAccelerated()) {
                if (original != null) original.draw(c);
                return;
            }
            float rowAlpha = 1f;
            glassRect.set(b);
            View r = row.get();
            if (r != null && r != v && r.isAttachedToWindow()) {
                v.getLocationInWindow(loc);
                r.getLocationInWindow(other);
                int dx = other[0] - loc[0], dy = other[1] - loc[1];
                if (!glassRect.intersect(dx, dy, dx + r.getWidth(), dy + r.getHeight())) return;
                for (View q = r; q != null && q != v; q = q.getParent() instanceof View p ? p : null)
                    rowAlpha *= q.getVisibility() == View.VISIBLE ? q.getAlpha() : 0f;
                if (rowAlpha <= 0f) return;
            }
            int from = glassRect.bottom - Math.round(glassRect.height() * fadeFraction);
            if (!paint(c, v, glassRect, from, rowAlpha) && original != null) original.draw(c);
        }

        boolean paint(Canvas c, View v, Rect area, int from, float alpha) {
            if (drawing || area.isEmpty()) return false;
            int base = color;
            if (IgThemeEngine.isActive()) {
                try { base = IgColorRemapEngine.remap(base); } catch (Throwable ignored) {}
            }
            GlassConfig.Params p = GlassConfig.resolve(surface);
            boolean dark = GlassLook.luminance(base) < 0.5f;
            int tintRgb = GlassLook.resolveTintColor(base, dark, p);
            boolean solidStyle = p.style == GlassConfig.Style.SOLID;
            boolean blurred = false;
            drawing = true;
            int save = c.save();
            try {
                c.saveLayerAlpha(area.left, area.top, area.right, area.bottom, Math.round(255 * alpha));
                if (!solidStyle && GlassLook.needsBackdrop(p)) {
                    blurred = blur(c, area, v, base | 0xFF000000, p);
                } else {
                    blurred = true; // Solid or 0-blur Clear draws directly over the live feed.
                }
                if (blurred) {
                    float a = p.tintAlpha(dark, !solidStyle);
                    if (!solidStyle && p.style != GlassConfig.Style.CLEAR) {
                        // Gently keep icons readable when top bar sits directly over bright photos.
                        a = Math.min(0.92f, (a + 0.14f) * veilScale);
                    } else if (!solidStyle) {
                        a = Math.min(0.92f, a * veilScale);
                    }
                    a += (0.84f - a) * veil;
                    fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * Math.max(0f, Math.min(1f, a))) << 24));
                    c.drawRect(area, fill);

                    // Volumetric internal glass glow across top bar.
                    if (p.glassGlow > 0 && !solidStyle) {
                        areaF.set(area);
                        GlassLook.glow(c, areaF, 0f, density, dark, p);
                    }

                    // Soft edge shimmer along the lower transition when edge highlights are tuned high.
                    if (p.edgeHighlight > 0 && solidStyle) {
                        edgeLine.setColor((Math.round(255 * (dark ? 0.18f : 0.12f) * p.edgeFactor()) << 24)
                                | (dark ? 0x00FFFFFF : 0x00000000));
                        edgeLine.setStrokeWidth(Math.max(1f, density * 0.75f));
                        c.drawLine(area.left, area.bottom - 0.5f, area.right, area.bottom - 0.5f, edgeLine);
                    }

                    if (!solidStyle && from < area.bottom) {
                        if (from != fadeFrom || area.bottom != fadeTo) {
                            fade.setShader(new LinearGradient(0, from, 0, area.bottom,
                                    new int[]{0x00000000, 0x30000000, 0xA0000000, 0xFF000000},
                                    new float[]{0f, 0.35f, 0.75f, 1f}, Shader.TileMode.CLAMP));
                            fadeFrom = from;
                            fadeTo = area.bottom;
                        }
                        c.drawRect(area.left, Math.max(from, area.top), area.right, area.bottom, fade);
                    }
                }
            } catch (Throwable t) {
                blurred = false;
                if (!failedLogged) {
                    failedLogged = true;
                    ModuleLog.line(TAG + "⚠️ draw: " + t);
                }
            } finally {
                c.restoreToCount(save);
                drawing = false;
            }
            return blurred;
        }

        @android.annotation.TargetApi(31)
        private boolean blur(Canvas c, Rect g, View v, int opaque, GlassConfig.Params p) {
            if (clipNode == null) {
                clipNode = new RenderNode("ie_topbar_clip");
                blurNode = new RenderNode("ie_topbar_blur");
            }
            RenderNode clip = (RenderNode) clipNode;
            RenderNode blur = (RenderNode) blurNode;
            int w = g.width(), h = g.height();
            int m = Math.round(GlassLook.MARGIN_DP * density);
            boolean useLens = !heavy && GlassLook.usesLens(p);
            int key = (p.effectFingerprint() * 31) ^ (heavy ? 2 : 0) ^ (useLens ? 4 : 0);
            boolean moved = false;
            if (useLens) {
                try {
                    if (lensShader == null) lensShader = GlassLook.newLens();
                    // Bend smoothly along the lower edge where content glides into the top bar.
                    moved = GlassLook.setUniforms(lensShader, m, w, h, 0f, density, p);
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    useLens = false;
                }
            }
            if (key != effectKey || moved) {
                float blurDp = heavy ? Math.max(24f, p.blurDp() + 12f)
                        : (p.blur > 0 ? Math.max(p.blurDp(), p.style == GlassConfig.Style.LIQUID ? 6f : p.blurDp()) : 0f);
                RenderEffect fx = GlassLook.effect(blurDp * density, p, useLens ? lensShader : null);
                blur.setRenderEffect(fx);
                effectKey = key;
            }
            int bw = w + 2 * m, bh = h + 2 * m;
            v.getLocationInWindow(loc);
            float ox = loc[0] + g.left - m, oy = loc[1] + g.top - m;

            blur.setPosition(0, 0, bw, bh);
            RecordingCanvas rc = blur.beginRecording(bw, bh);
            try {
                rc.drawColor(opaque);
                drawBehind(rc, branch.get(), ox, oy, bw, bh);
            } finally {
                blur.endRecording();
            }
            clip.setPosition(g.left, g.top, g.right, g.bottom);
            clip.setClipToBounds(true);
            RecordingCanvas cc = clip.beginRecording(w, h);
            try {
                cc.drawColor(opaque);
                cc.translate(-m, -m);
                cc.drawRenderNode(blur);
            } finally {
                clip.endRecording();
            }
            c.drawRenderNode(clip);
            return true;
        }

        private void drawBehind(Canvas rc, View branch, float ox, float oy, int bw, int bh) {
            if (branch == null || !(branch.getParent() instanceof ViewGroup parent)) return;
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

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
