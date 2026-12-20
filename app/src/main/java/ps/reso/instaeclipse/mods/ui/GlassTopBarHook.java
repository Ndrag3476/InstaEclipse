package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.LinearGradient;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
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
 * Glass top bar on Home: the feed scrolls under the Instagram logo row, and that row is drawn as
 * glass (frosted or liquid, as chosen in the Liquid glass section) that blurs the posts behind it.
 *
 * Home on Instagram 459: the page holds a plain frame with the feed ({@code sticky_header_list} >
 * {@code refreshable_container} > {@code android:id/list}, full height) and, drawn after it, the
 * top bar {@code action_bar_LinearLayout} > {@code main_feed_action_bar} lying over the top of the
 * feed. So the feed already runs under the bar; here the list stops clipping at its top padding
 * (the first post still starts below the bar) and the bar's plain fill is swapped for a drawable
 * that records the views drawn before the bar into a blurred RenderNode, like {@link GlassSheetHook}.
 * The bar's divider is hidden. The bar slides away while scrolling (Instagram moves it or the row
 * inside it): the glass follows the row. Redrawn only when the feed scrolls or the bar moves.
 *
 * Android 12+ with hardware drawing; elsewhere and when off, the bar keeps its own background.
 * Everything changed is put back when the flag goes off. View ids only. Main thread only.
 */
public final class GlassTopBarHook {
    private static final String TAG = "(InstaEclipse | GlassTopBar) ";
    private static final Map<View, Bar> bars = new java.util.WeakHashMap<>();
    private static final java.util.Set<View> watched =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static int panelId, outerId, titleId, buttonsId, dividerId, containerId, wrapperId, actionBarId;
    private static boolean idsResolved;
    /** The Home bar row found last; looked for again only once it has left the window. */
    private static WeakReference<View> lastTitle = new WeakReference<>(null);
    /** R.attr.igds_color_primary_background; -1 = not looked up yet. */
    private static int backgroundAttr = -1;

    private GlassTopBarHook() {}

    static boolean on() { return FeatureFlags.glassTopBar && Build.VERSION.SDK_INT >= 31; }

    /** Called on every resume of the main activity (UIHookManager.setupHooks). */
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
                // Newer 459 builds: Home uses the app's shared action bar, laid over the pages.
                containerId = a.getResources().getIdentifier("action_bar_container", "id", pkg);
                wrapperId = a.getResources().getIdentifier("action_bar_wrapper", "id", pkg);
                actionBarId = a.getResources().getIdentifier("action_bar", "id", pkg);
                idsResolved = true;
            }
            if (panelId == 0 || titleId == 0) return;
            View panel = a.findViewById(panelId);
            if (!(panel instanceof ViewGroup g) || !watched.add(panel)) return;
            panel.getViewTreeObserver().addOnGlobalLayoutListener(() -> find(g));
            find(g);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    /**
     * Looks for Home's top bar after a layout. Cheap while the same bar is still there: the last
     * one found is kept and only looked for again once it has left the window.
     */
    private static void find(ViewGroup panel) {
        if (!on()) return;
        View known = lastTitle.get();
        if (known != null && known.isAttachedToWindow() && known.getRootView() == panel.getRootView()) return;
        try {
            View title = panel.findViewById(titleId);
            if (title == null || title.getHeight() == 0) {
                // The feed's own logo row isn't there: the shared action bar over the pages is.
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
     * it, so strip and bar read as one piece. While the bar slides away the glass reaches a little
     * further down and fades into the feed. Returns false when Home has no glass bar here; the
     * strip then stays solid.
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

    /** The plain colour a background paints, or 0 when it isn't a plain fill. */
    private static int fillColor(Drawable d) {
        if (d instanceof ColorDrawable cd) return cd.getColor();
        if (d instanceof GradientDrawable gd && gd.getColor() != null) return gd.getColor().getDefaultColor();
        return 0;
    }

    private static String name(View v) {
        try { return v.getResources().getResourceEntryName(v.getId()); } catch (Throwable t) { return v.getClass().getSimpleName(); }
    }

    /** Instagram's page colour in the current mode, for a bar that paints no fill of its own. */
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

    /** One Home top bar and what was changed on it, to be put back when the flag goes off. */
    private static final class Bar {
        final WeakReference<View> carrierRef, titleRef, listRef, dividerRef;
        final Drawable original;
        /** Inner views whose fill (the same colour) was cleared so the glass shows through. */
        final Map<View, Drawable> cleared = new java.util.WeakHashMap<>();
        final TopGlass glass;
        /** The glass of the strip behind the clock, made when edge to edge first asks for it. */
        TopGlass stripGlass;
        WeakReference<View> stripHost = new WeakReference<>(null);
        private final Rect stripRect = new Rect();
        final WeakReference<View> topRef;
        boolean listClipped, dividerHidden, raised;
        float topZ;
        int dividerVisibility = View.VISIBLE;
        boolean restored, lostLogged;
        /** What the glass was last drawn for; a change means the feed or the bar moved. */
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
            glass = new TopGlass(carrier, top, title, color, original, density);
        }

        static Bar create(View title) {
            // action_bar_LinearLayout > main_feed_action_bar > action_bar_action_buttons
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
            // The outermost bar view that paints a plain fill carries the glass; inner views
            // painting the same fill are cleared. A bar without any fill gets the page colour.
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
                if (bg instanceof TopGlass) return null; // already ours
                int c = fillColor(bg);
                if (carrier == null && c != 0 && Color.alpha(c) > 0) { carrier = v; color = c; }
                else if (carrier == null && bg != null && fillColor(bg) == 0 && !(bg instanceof ColorDrawable)) {
                    // A picture or a shade we don't understand: leave the bar as Instagram drew it.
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
            // The posts show under the bar: the list draws into its top padding too.
            if (list instanceof ViewGroup g && g.getClipToPadding()) {
                g.setClipToPadding(false);
                listClipped = true;
            }
            hideDivider();
            // The bar is drawn after the feed in the same frame; lift it if the feed sits higher.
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
                stripGlass = new TopGlass(page, top, null, glass.color, null, glass.density);
                stripHost = new WeakReference<>(page);
            }
            int more = Math.round((b.height() - strip) * Math.max(0f, 1f - solid));
            stripRect.set(b.left, b.top, b.right, b.top + strip + more);
            // Alone (the bar slid away), the strip is a calm band like iOS: a stronger blur and a
            // thicker veil, so a video or a bright post under the clock doesn't read as a smudge.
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

        /**
         * Before each frame: put things back when the flag went off; else keep the divider hidden
         * and draw the glass again only if the feed or the bar moved since it was last drawn.
         */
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

        /** The flag went off: Instagram's own background, divider and list clipping come back. */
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
     * The glass background of the top bar, and of the strip behind the clock above it. Like the top
     * edge of iOS glass bars: a vivid, lightly blurred copy of the feed under a veil, without an
     * edge line; the lower part fades into the feed so the bar has no hard bottom edge.
     */
    static final class TopGlass extends Drawable {
        final int color;
        final float density;
        private final WeakReference<View> host, branch, row;
        private final Drawable original;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fade = new Paint();
        private final Rect glassRect = new Rect();
        private final int[] loc = new int[2];
        private final int[] other = new int[2];
        private Object clipNode, blurNode;
        private int effectKey = -1, fadeFrom = -1, fadeTo = -1;
        private boolean drawing, failedLogged;
        /** The strip on its own: blur harder ({@code heavy}) and add {@code veil} (0..1) of extra veil. */
        boolean heavy;
        float veil;
        /** Whether the glass is on; Home's top bar by default, chats set their own. */
        java.util.function.BooleanSupplier gate = GlassTopBarHook::on;
        /** The veil's opacity (0..1) when set; below 0 the bar's own. */
        float veilAlpha = -1f;
        /** Fraction of the glass height at the bottom that fades into the content behind it. */
        float fadeFraction = 0.42f;

        TopGlass(View host, View branch, View row, int color, Drawable original, float density) {
            this.host = new WeakReference<>(host);
            this.branch = new WeakReference<>(branch);
            this.row = new WeakReference<>(row);
            this.color = color;
            this.original = original;
            this.density = density;
            fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT));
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
            // Where the logo row is now, inside the bar: Instagram may slide the row (and not the
            // bar) away while scrolling; the glass goes with it.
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
            // The lower part of the bar fades into the feed. Icons and the logo are drawn over the
            // background, so they stay sharp.
            int from = glassRect.bottom - Math.round(glassRect.height() * fadeFraction);
            if (!paint(c, v, glassRect, from, rowAlpha) && original != null) original.draw(c);
        }

        /**
         * Draws the glass over {@code area} (in {@code v}'s coordinates), fading out from
         * {@code from} down to the bottom of the area. False when it couldn't be drawn.
         */
        boolean paint(Canvas c, View v, Rect area, int from, float alpha) {
            if (drawing || area.isEmpty()) return false;
            int base = color;
            if (IgThemeEngine.isActive()) {
                try { base = IgColorRemapEngine.remap(base); } catch (Throwable ignored) {}
            }
            boolean dark = luminance(base) < 0.5f;
            boolean liquid = FeatureFlags.liquidGlass;
            boolean blurred = false;
            drawing = true;
            int save = c.save();
            try {
                c.saveLayerAlpha(area.left, area.top, area.right, area.bottom, Math.round(255 * alpha));
                blurred = blur(c, area, v, base | 0xFF000000, liquid);
                if (blurred) {
                    // Icons and the logo sit on the bar: keep enough veil to read them.
                    float a = liquid ? (dark ? 0.56f : 0.62f) : (dark ? 0.66f : 0.72f);
                    a += (0.84f - a) * veil;
                    if (veilAlpha >= 0f) a = veilAlpha;
                    fill.setColor((base & 0x00FFFFFF) | (Math.round(255 * a) << 24));
                    c.drawRect(area, fill);
                    if (from < area.bottom) {
                        if (from != fadeFrom || area.bottom != fadeTo) {
                            // Eased: most of the glass is kept near the top of the fade.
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
        private boolean blur(Canvas c, Rect g, View v, int opaque, boolean liquid) {
            if (clipNode == null) {
                clipNode = new RenderNode("ie_topbar_clip");
                blurNode = new RenderNode("ie_topbar_blur");
            }
            RenderNode clip = (RenderNode) clipNode;
            RenderNode blur = (RenderNode) blurNode;
            int w = g.width(), h = g.height();
            // A margin of feed around the area, so the blur doesn't fade at the edges.
            int m = Math.round(24 * density);
            int key = (liquid ? 1 : 0) | (heavy ? 2 : 0);
            if (key != effectKey) {
                // Liquid: little blur and vivid colours, like iOS bars; frosted: strong blur.
                float r = (heavy ? 30f : liquid ? 10f : 26f) * density;
                RenderEffect e = RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP);
                if (liquid) {
                    android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
                    cm.setSaturation(1.5f);
                    e = RenderEffect.createChainEffect(
                            RenderEffect.createColorFilterEffect(new android.graphics.ColorMatrixColorFilter(cm)), e);
                }
                blur.setRenderEffect(e);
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
                // A video (SurfaceView) punches a clear hole into the copy: the page colour
                // under it keeps the glass from turning see-through there.
                cc.drawColor(opaque);
                cc.translate(-m, -m);
                cc.drawRenderNode(blur);
            } finally {
                clip.endRecording();
            }
            c.drawRenderNode(clip);
            return true;
        }

        /**
         * Draws the views drawn before the bar in its own frame (the feed), farthest back first.
         * The feed fills the bar's area, so nothing further up needs drawing.
         */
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

        private static float luminance(int c) {
            return (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f;
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
