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
 * <p>Explore's search bar and Profile's username row get the same glass ({@link PageBar}), each
 * behind its own switch.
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

    /** Any of the three glass top bars (Home, Explore, Profile). */
    static boolean on() { return homeOn() || exploreOn() || profileOn(); }

    static boolean homeOn() { return FeatureFlags.glassTopBar && Build.VERSION.SDK_INT >= 31; }

    static boolean exploreOn() { return FeatureFlags.glassExploreBar && Build.VERSION.SDK_INT >= 31; }

    static boolean profileOn() { return FeatureFlags.glassProfileBar && Build.VERSION.SDK_INT >= 31; }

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
                PageBar.resolveIds(a.getResources(), pkg);
                idsResolved = true;
            }
            View panel = panelId != 0 ? a.findViewById(panelId) : null;
            // Profiles opened over everything else (ModalActivity) have no main panel.
            View root = panel != null ? panel : a.findViewById(android.R.id.content);
            if (!(root instanceof ViewGroup g)) return;
            if (watched.add(root)) {
                root.getViewTreeObserver().addOnGlobalLayoutListener(() -> find(g));
            }
            find(g);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    private static void find(ViewGroup root) {
        if (homeOn() && titleId != 0 && root.getId() == panelId) findHome(root);
        if (exploreOn() || profileOn()) PageBar.find(root);
    }

    private static void findHome(ViewGroup panel) {
        View known = lastTitle.get();
        if (known != null && known.isAttachedToWindow() && known.isShown()
                && known.getRootView() == panel.getRootView()) {
            Bar b = bars.get(known);
            if (b != null) {
                b.invalidateNow();
                return;
            }
        }
        try {
            View title = panel.findViewById(titleId);
            if (title == null || title.getHeight() == 0 || !title.isShown()) {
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
     * The strip behind the clock (edge to edge): drawn as the same glass as the bar under it so
     * strip and bar read as one piece. Home, Explore and Profile each bring their own.
     */
    static boolean strip(Canvas c, View page, Rect b, int strip, float solid) {
        if (!on() || page == null || !c.isHardwareAccelerated()) return false;
        try {
            if (homeOn()) for (Bar bar : bars.values()) {
                View carrier = bar.carrierRef.get();
                if (carrier == null || bar.restored || !carrier.isAttachedToWindow()
                        || carrier.getBackground() != bar.glass || !inside(carrier, page)) continue;
                return bar.strip(c, page, b, strip, solid);
            }
            return PageBar.strip(c, page, b, strip, solid);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ strip: " + t);
        }
        return false;
    }

    static boolean inside(View v, View parent) {
        for (Object p = v.getParent(); p instanceof View q; p = q.getParent()) if (q == parent) return true;
        return false;
    }

    static int fillColor(Drawable d) {
        if (d instanceof ColorDrawable cd) return cd.getColor();
        if (d instanceof GradientDrawable gd && gd.getColor() != null) return gd.getColor().getDefaultColor();
        return 0;
    }

    static String name(View v) {
        try { return v.getResources().getResourceEntryName(v.getId()); } catch (Throwable t) { return v.getClass().getSimpleName(); }
    }

    @SuppressLint("DiscouragedApi")
    static int pageColor(View v) {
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
            if (!homeOn()) {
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
                if (v != null && homeOn() && !restored && v.getBackground() == glass && v.isShown()) {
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
                if (!homeOn()) { restore(carrier); return true; }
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
                if (lastTitle.get() == titleRef.get()) lastTitle = new WeakReference<>(null);
                ModuleLog.line(TAG + "off, top bar put back");
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ restore: " + t);
            }
        }
    }

    /**
     * Explore's search bar and Profile's username row (own profile and the ones opened from search
     * or the feed) as the same glass as Home's bar, over a page that scrolls under it. Each has its
     * own switch; turning it off puts Instagram's look back.
     *
     * <p>Explore: the grid already runs the full height under the bar (its first row starts below
     * it), so the grid only needs to stop clipping at its top padding. When the pill row lies over
     * the grid as its own plain row (not inside the grid), it becomes glass too and the search bar
     * joins it without a fade in between.
     *
     * <p>Profile: Instagram lays the app bar (header, then the tabs) one bar height down with a top
     * margin, and as the header collapses it moves up under the bar, so the glass blurs it there.
     * Nothing in the layout is changed: no clip, no Z. The bar glass has no fade at its foot and
     * blurs only what is behind the bar itself, so the header resting under it stays out of it.
     */
    private static final class PageBar {
        static final int EXPLORE = 0, PROFILE = 1;
        private static int exploreBarId, exploreRowId, gridId, pillId, profileBarId, profileRowId, coordinatorId, appBarId, profileHeaderId;
        private static final Map<View, PageBar> all = new java.util.WeakHashMap<>();
        private static final java.util.Set<View> skipped =
                java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
        private static long lastScan;
        private static boolean scanPending;
        private static final int[] pos = new int[2];

        final int kind;
        final WeakReference<View> topRef, watchRef, clipRef;
        final java.util.List<WeakReference<View>> hosts = new java.util.ArrayList<>(2);
        final java.util.List<Drawable> originals = new java.util.ArrayList<>(2);
        final java.util.List<TopGlass> glasses = new java.util.ArrayList<>(2);
        final Map<View, Drawable> cleared = new java.util.WeakHashMap<>();
        final Map<View, Float> raisedZ = new java.util.WeakHashMap<>();
        final int color;
        final float density;
        boolean clipped, restored, lostLogged;
        TopGlass stripGlass;
        WeakReference<View> stripHost = new WeakReference<>(null);
        private final Rect stripRect = new Rect();
        int sigWatchY = Integer.MIN_VALUE, sigFirstTop, sigCount, sigTopY;
        int looks, lookKey;
        private final int[] at = new int[2];
        ViewTreeObserver.OnPreDrawListener pre;
        ViewTreeObserver.OnScrollChangedListener scroll;

        @SuppressLint("DiscouragedApi")
        static void resolveIds(android.content.res.Resources r, String pkg) {
            exploreBarId = r.getIdentifier("explore_action_bar", "id", pkg);
            exploreRowId = r.getIdentifier("explore_action_bar_container", "id", pkg);
            gridId = r.getIdentifier("recycler_view", "id", pkg);
            pillId = r.getIdentifier("pill_bar_rv", "id", pkg);
            profileBarId = r.getIdentifier("profile_action_bar", "id", pkg);
            profileRowId = r.getIdentifier("action_bar_layout", "id", pkg);
            profileHeaderId = r.getIdentifier("profile_header_container", "id", pkg);
            coordinatorId = r.getIdentifier("coordinator_root_layout", "id", pkg);
            appBarId = r.getIdentifier("tab_appbar", "id", pkg);
        }

        private PageBar(int kind, View top, View watch, View clip, int color, float density) {
            this.kind = kind;
            topRef = new WeakReference<>(top);
            watchRef = new WeakReference<>(watch);
            clipRef = new WeakReference<>(clip);
            this.color = color;
            this.density = density;
            GlassLive.register(top, this::invalidateNow);
        }

        boolean kindOn() { return kind == EXPLORE ? exploreOn() : profileOn(); }

        /** On every layout of the watched root: look for new bars (at most every 250 ms). */
        static void find(ViewGroup root) {
            if (!all.isEmpty()) {
                for (PageBar p : new java.util.ArrayList<>(all.values())) p.refresh();
            }
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastScan < 250) {
                if (!scanPending) {
                    scanPending = true;
                    root.postDelayed(() -> {
                        scanPending = false;
                        if (exploreOn() || profileOn()) find(root);
                    }, 260);
                }
                return;
            }
            lastScan = now;
            try {
                scan(root, 0);
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ page bar scan: " + t);
            }
        }

        private static void scan(ViewGroup g, int depth) {
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (c.getVisibility() == View.GONE) continue;
                int id = c.getId();
                if (id != View.NO_ID) {
                    if (id == exploreBarId) { if (exploreOn()) attach(c, EXPLORE); continue; }
                    if (id == profileBarId) { if (profileOn()) attach(c, PROFILE); continue; }
                    // Header buttons (Edit profile, Share profile, Follow/Message...) as glass bubbles.
                    if (id == profileHeaderId && profileHeaderId != 0) {
                        if (profileOn()) GlassSheetHook.pageBubbles(c, GlassTopBarHook::profileOn);
                        continue;
                    }
                    // Feed and grid rows: never hold a page bar, and they are most of the tree.
                    if (id == android.R.id.list || id == gridId) continue;
                }
                if (c instanceof ViewGroup cg && depth < 48) scan(cg, depth + 1);
            }
        }

        private static void attach(View top, int kind) {
            if (all.containsKey(top) || skipped.contains(top)) return;
            if (top.getHeight() == 0 || !top.isAttachedToWindow()) return;
            PageBar p = create(top, kind);
            if (p != null) all.put(top, p);
        }

        static PageBar create(View top, int kind) {
            if (!(top.getParent() instanceof ViewGroup frame)) return null;
            String what = kind == EXPLORE ? "Explore" : "Profile";
            int rowId = kind == EXPLORE ? exploreRowId : profileRowId;
            View row = rowId != 0 ? top.findViewById(rowId) : null;
            View[] chain = {top, row};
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
                else if (carrier == null && bg != null && c == 0 && !(bg instanceof ColorDrawable)) {
                    skipped.add(top);
                    ModuleLog.line(TAG + what + " bar background not plain, left alone:" + seen);
                    return null;
                }
            }
            if (carrier == null) {
                carrier = top;
                color = pageColor(top);
            }
            View watch, clip;
            View pillTop = null, pillHost = null;
            java.util.ArrayDeque<View> pills = new java.util.ArrayDeque<>();
            if (kind == EXPLORE) {
                View grid = gridId != 0 ? frame.findViewById(gridId) : null;
                if (grid == null) return null; // Not laid out yet: the next scan tries again.
                watch = grid;
                clip = grid;
                View pill = pillId != 0 ? frame.findViewById(pillId) : null;
                if (pill != null && !inside(pill, grid)) {
                    View v = pill;
                    while (v.getParent() instanceof View q && q != frame) v = q;
                    if (v.getParent() == frame && frame.indexOfChild(v) < frame.indexOfChild(top)) pillTop = v;
                }
                if (pillTop != null) {
                    // Topmost plain row of the pill overlay in the bar's colour carries the glass.
                    for (View v = pill; v != null; v = v != pillTop && v.getParent() instanceof View q ? q : null) pills.push(v);
                    for (View v : pills) {
                        int c = fillColor(v.getBackground());
                        if (Color.alpha(c) == 255 && (c | 0xFF000000) == (color | 0xFF000000)) { pillHost = v; break; }
                    }
                    seen.append("; pills ").append(pillHost == null ? "clear" : name(pillHost));
                }
            } else {
                View coordinator = coordinatorId != 0 ? frame.findViewById(coordinatorId) : null;
                View appBar = appBarId != 0 ? frame.findViewById(appBarId) : null;
                // Instagram already lays the app bar out one bar height down (top margin = bar
                // height) and scrolls it up under the bar: the layout is left exactly as it is.
                watch = appBar != null ? appBar : coordinator;
                clip = null;
            }
            float density = carrier.getResources().getDisplayMetrics().density;
            PageBar p = new PageBar(kind, top, watch, clip, color, density);
            p.apply(chain, carrier, frame, pillTop, pillHost, pills);
            carrier.getLocationInWindow(p.at);
            int barY = p.at[1];
            String under = "";
            if (watch != null) {
                watch.getLocationInWindow(p.at);
                under = ", " + name(watch) + " at " + p.at[1] + " pad " + watch.getPaddingTop();
                // Which child of the bar's parent holds the page, and where it is drawn.
                View w = watch;
                while (w.getParent() instanceof View q && q != frame) w = q;
                if (w.getParent() == frame) {
                    under += " (page child " + frame.indexOfChild(w) + " z " + w.getZ() + ", bar child "
                            + frame.indexOfChild(top) + " z " + top.getZ() + ")";
                }
            }
            ModuleLog.line(TAG + "✅ " + what + " on " + name(carrier) + " #" + Integer.toHexString(color)
                    + " bar " + barY + "+" + carrier.getHeight() + under
                    + (p.clipped ? " (was clipped)" : "") + ";" + seen);
            return p;
        }

        private TopGlass glassOn(View host, View branch) {
            TopGlass g = new TopGlass(host, branch, null, color, host.getBackground(), density, GlassConfig.Surface.TOP_BAR);
            g.gate = kind == EXPLORE ? GlassTopBarHook::exploreOn : GlassTopBarHook::profileOn;
            g.hideWhenNested = true;
            hosts.add(new WeakReference<>(host));
            originals.add(host.getBackground());
            glasses.add(g);
            host.setBackground(g);
            return g;
        }

        private void clear(View v) {
            Drawable bg = v.getBackground();
            if (bg == null) return;
            cleared.put(v, bg);
            v.setBackground(null);
        }

        private void apply(View[] chain, View carrier, ViewGroup frame, View pillTop, View pillHost,
                           Iterable<View> pills) {
            View top = topRef.get();
            if (top == null) return;
            boolean pillCoversBar = false;
            if (pillHost != null) {
                pillHost.getLocationInWindow(at);
                int pillY = at[1];
                carrier.getLocationInWindow(at);
                pillCoversBar = pillY <= at[1] + 1;
                glassOn(pillHost, pillTop);
                boolean past = false;
                for (View v : pills) {
                    if (v == pillHost) { past = true; continue; }
                    int c = fillColor(v.getBackground());
                    if (past && c != 0 && (c | 0xFF000000) == (color | 0xFF000000)) clear(v);
                }
            }
            if (pillCoversBar) {
                clear(carrier);
            } else {
                TopGlass g = glassOn(carrier, top);
                // Joined to the glass pill row right under it: no fade between the two.
                if (pillHost != null) g.fadeFraction = 0f;
                if (kind == PROFILE) {
                    // The header rests right under this bar: a bar that fades out at its foot or
                    // blurs what lies below it looks like the header slid up under it.
                    g.fadeFraction = 0f;
                    g.backdropOwnRect = true;
                }
            }
            boolean past = false;
            for (View v : chain) {
                if (v == null) continue;
                if (v == carrier) { past = true; continue; }
                if (!past) continue;
                int c = fillColor(v.getBackground());
                if (c != 0 && (c | 0xFF000000) == (color | 0xFF000000)) clear(v);
            }
            View clip = clipRef.get();
            if (clip instanceof ViewGroup g && g.getClipToPadding()) {
                g.setClipToPadding(false);
                clipped = true;
            }
            if (kind == EXPLORE) {
                raise(frame, top);
                if (pillTop != null) raise(frame, pillTop);
            }
            pre = this::beforeDraw;
            scroll = () -> {
                if (kindOn() && !restored) redraw(false);
            };
            top.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) { listen(view, true); }
                @Override public void onViewDetachedFromWindow(View view) { listen(view, false); }
            });
            if (top.isAttachedToWindow()) listen(top, true);
        }

        /** Above the page under it, like Home's bar, so the glass is drawn over the content. */
        private void raise(ViewGroup frame, View v) {
            float pageZ = 0f;
            int idx = frame.indexOfChild(v);
            for (int i = 0; i < idx; i++) {
                View s = frame.getChildAt(i);
                if (s.getVisibility() == View.VISIBLE) pageZ = Math.max(pageZ, s.getZ());
            }
            if (v.getZ() < pageZ) {
                raisedZ.put(v, v.getTranslationZ());
                v.setTranslationZ(v.getTranslationZ() + pageZ - v.getZ());
            }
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

        private void redraw(boolean effect) {
            View top = topRef.get();
            if (top == null || !top.isShown()) return;
            for (int i = 0; i < hosts.size(); i++) {
                View h = hosts.get(i).get();
                if (h == null) continue;
                if (effect) glasses.get(i).invalidateEffect();
                h.invalidate();
            }
            if (effect && stripGlass != null) stripGlass.invalidateEffect();
            View page = stripHost.get();
            if (page != null && page.isAttachedToWindow()) page.invalidate();
        }

        void refresh() {
            if (!kindOn()) { restore(); return; }
            View top = topRef.get();
            if (top != null && top.isAttachedToWindow() && top.isShown()) redraw(false);
        }

        void invalidateNow() {
            if (!kindOn()) { restore(); return; }
            redraw(true);
        }

        private boolean beforeDraw() {
            try {
                if (!kindOn()) { restore(); return true; }
                View top = topRef.get();
                if (top == null || !top.isShown()) return true;
                for (int i = 0; i < hosts.size(); i++) {
                    View h = hosts.get(i).get();
                    if (h != null && h.getBackground() != glasses.get(i) && !lostLogged) {
                        lostLogged = true;
                        ModuleLog.line(TAG + "Instagram set the " + (kind == EXPLORE ? "Explore" : "Profile")
                                + " bar background again on " + name(h));
                    }
                }
                View watch = watchRef.get();
                int watchY = 0, firstTop = 0, count = 0;
                if (watch != null) {
                    watch.getLocationInWindow(at);
                    watchY = at[1];
                    if (watch instanceof ViewGroup g && g.getChildCount() > 0) {
                        count = g.getChildCount();
                        firstTop = g.getChildAt(0).getTop();
                    }
                }
                top.getLocationInWindow(at);
                int topY = at[1];
                if (kind == PROFILE && looks < 6) lookAtProfile(top, watch, topY, watchY);
                if (watchY != sigWatchY || firstTop != sigFirstTop || count != sigCount || topY != sigTopY) {
                    sigWatchY = watchY;
                    sigFirstTop = firstTop;
                    sigCount = count;
                    sigTopY = topY;
                    redraw(false);
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ " + t);
            }
            return true;
        }

        /**
         * Log line for the profile when the bar or the app bar under it moves on its own (a few
         * times per bar): where they are, the app bar's top margin, the bar's shift, fade and Z.
         */
        private void lookAtProfile(View top, View appBar, int topY, int appBarY) {
            int margin = appBar != null && appBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams mp ? mp.topMargin : -1;
            int vis = top.getVisibility() == View.VISIBLE && top.getAlpha() > 0.01f ? 1 : 0;
            int key = ((((margin * 31 + top.getHeight()) * 31 + Math.round(top.getTranslationY())) * 31 + vis) * 31
                    + Math.round(top.getZ())) * 31 + (appBar != null && appBar.getTop() == margin ? 1 : 0);
            if (key == lookKey) return;
            lookKey = key;
            looks++;
            ModuleLog.line(TAG + "Profile bar " + topY + "+" + top.getHeight() + " ty " + top.getTranslationY()
                    + " a " + top.getAlpha() + " z " + top.getZ() + "; app bar at " + appBarY
                    + " top " + (appBar == null ? "-" : appBar.getTop()) + " margin " + margin);
        }

        /** The clock strip above Explore's bar (edge to edge), as one piece with the bar. */
        static boolean strip(Canvas c, View page, Rect b, int strip, float solid) {
            if (all.isEmpty()) return false;
            for (PageBar p : all.values()) {
                View top = p.topRef.get();
                if (p.kind != EXPLORE || p.restored || !p.kindOn() || top == null || !top.isAttachedToWindow() || !top.isShown()
                        || p.glasses.isEmpty() || !inside(top, page)) continue;
                View host = p.hosts.get(0).get();
                if (host == null || host.getBackground() != p.glasses.get(0)) continue;
                // Only for a bar that sits under the strip, not one at the very top of its page.
                top.getLocationInWindow(pos);
                int barY = pos[1];
                page.getLocationInWindow(pos);
                if (barY - pos[1] < strip / 2) continue;
                return p.strip(c, page, b, strip, solid, top);
            }
            return false;
        }

        boolean strip(Canvas c, View page, Rect b, int strip, float solid, View top) {
            if (stripGlass == null || stripHost.get() != page) {
                stripGlass = new TopGlass(page, top, null, color, null, density, GlassConfig.Surface.TOP_BAR);
                stripGlass.gate = kind == EXPLORE ? GlassTopBarHook::exploreOn : GlassTopBarHook::profileOn;
                stripHost = new WeakReference<>(page);
            }
            int more = Math.round((b.height() - strip) * Math.max(0f, 1f - solid));
            stripRect.set(b.left, b.top, b.right, b.top + strip + more);
            float alone = Math.max(0f, 1f - solid);
            stripGlass.heavy = alone > 0.5f;
            stripGlass.veil = alone;
            return stripGlass.paint(c, page, stripRect, more > 0 ? b.top + strip : stripRect.bottom, 1f);
        }

        private void restore() {
            if (restored) return;
            restored = true;
            View top = topRef.get();
            try {
                if (top != null) listen(top, false);
            } catch (Throwable ignored) {}
            try {
                for (int i = 0; i < hosts.size(); i++) {
                    View h = hosts.get(i).get();
                    if (h != null && h.getBackground() == glasses.get(i)) h.setBackground(originals.get(i));
                }
                for (Map.Entry<View, Drawable> e : new LinkedHashMap<>(cleared).entrySet())
                    if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
                cleared.clear();
                View clip = clipRef.get();
                if (clipped && clip instanceof ViewGroup g) g.setClipToPadding(true);
                for (Map.Entry<View, Float> e : new LinkedHashMap<>(raisedZ).entrySet())
                    if (e.getKey() != null) e.getKey().setTranslationZ(e.getValue());
                raisedZ.clear();
                all.values().remove(this);
                View page = stripHost.get();
                if (page != null && page.isAttachedToWindow()) page.invalidate();
                ModuleLog.line(TAG + "off, " + (kind == EXPLORE ? "Explore" : "Profile") + " bar put back");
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
        java.util.function.BooleanSupplier gate = GlassTopBarHook::homeOn;
        /** Optional cap on veil opacity (0..1); below 0 uses the resolved config directly. */
        float veilScale = 1f;
        float fadeFraction = 0.42f;
        /**
         * Draw nothing while another top glass records its backdrop: two glass pieces stacked on
         * Explore (search bar over the pill row) then blur the page itself, not each other.
         */
        boolean hideWhenNested;
        /** Blur only what lies behind the bar itself, nothing above or below it bleeds in. */
        boolean backdropOwnRect;
        private static int recording;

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
            if (hideWhenNested && recording > 0 && gate.getAsBoolean()) return;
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

                    // Top bar and status strip join seamlessly at y = statusBarHeight: omit per-rect
                    // top sheen glow so no bright horizontal seam appears between clock and header.

                    // Soft edge line along the lower edge in Solid style (only when not seamlessly joined below).
                    if (p.edgeHighlight > 0 && solidStyle && from < area.bottom) {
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
            float blurDp = heavy ? Math.max(24f, p.blurDp() + 12f)
                    : (p.blur > 0 ? Math.max(p.blurDp(), p.style == GlassConfig.Style.LIQUID ? 8f : p.blurDp()) : 0f);
            int m = Math.max(Math.round(GlassLook.MARGIN_DP * density),
                    Math.min(Math.round(64f * density), Math.round(blurDp * 2f * density)));
            // Edge-to-edge top bars/status strips use continuous blur + vibrancy without the
            // 4-edge pill lens shader, avoiding any refraction seam across y = statusBarHeight.
            int key = (p.effectFingerprint() * 31) ^ (heavy ? 2 : 0);
            if (key != effectKey) {
                RenderEffect fx = GlassLook.effect(blurDp * density, p, null);
                blur.setRenderEffect(fx);
                effectKey = key;
            }
            int bw = w + 2 * m, bh = h + 2 * m;
            v.getLocationInWindow(loc);
            float ox = loc[0] + g.left - m, oy = loc[1] + g.top - m;

            blur.setPosition(0, 0, bw, bh);
            RecordingCanvas rc = blur.beginRecording(bw, bh);
            recording++;
            try {
                rc.drawColor(opaque);
                if (backdropOwnRect) rc.clipRect(0, m, bw, m + h);
                drawBehind(rc, branch.get(), ox, oy, bw, bh);
            } finally {
                recording--;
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
            float bz = branch.getZ();
            // What Android draws before the bar: lower Z first, then the earlier siblings of the
            // same Z. A page added after the bar but kept under it by the bar's elevation (Explore
            // with the Meta AI search bar) is behind it too.
            for (int i = 0, n = parent.getChildCount(); i < n; i++) {
                if (i == idx) continue;
                View s = parent.getChildAt(i);
                float sz = s.getZ();
                if (i < idx ? sz > bz : sz >= bz) continue;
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
