package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;

import androidx.annotation.NonNull;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Edge to edge: Instagram draws behind the status bar and the navigation bar.
 *
 * Instagram's window already covers the whole screen; it only keeps its own containers out of the
 * two bars. Here those containers get the full height back:
 *  - Home, Search and Reels run behind the status bar. Their top bar stays below the clock.
 *  - Every other page keeps its gap at the top, so no title or button ends up under the clock.
 *  - At the bottom, pages run behind the navigation buttons. The tab bar is Instagram's own
 *    floating one (see {@link GlassTabBarHook}), lifted above the buttons.
 *
 * Works on view ids only, no obfuscated names. A view that isn't there is left out. Instagram sets
 * some of these values again (keyboard, tab change), so they are checked after every layout.
 * Main thread only.
 */
public final class EdgeToEdgeHook {
    private static final String TAG = "(InstaEclipse | EdgeToEdge) ";
    private static final Map<String, Integer> ids = new HashMap<>();
    private static final Map<View, Screen> screens = new WeakHashMap<>();
    /** Height of the navigation bar, for the space Instagram leaves under its floating tab bar. */
    private static volatile int navHeight;

    private EdgeToEdgeHook() {}

    /** Called on every resume of the main activity (UIHookManager.setupHooks). */
    public static void watchActivity(Activity a) {
        if (a == null || !FeatureFlags.edgeToEdge) return;
        try {
            View coordinator = a.findViewById(id(a, "layout_container_center_right_coordinator_layout"));
            View panel = a.findViewById(id(a, "layout_container_main_panel"));
            if (coordinator == null || panel == null) {
                // Highlights and stories opened from a profile come in a modal activity.
                if (ModalStory.watch(a)) return;
                FeatureStatusTracker.setMissing("EdgeToEdge", "Main screen layout not found");
                return;
            }
            if (screens.containsKey(panel)) return;
            Screen s = new Screen(a, coordinator, panel);
            screens.put(panel, s);
            panel.getViewTreeObserver().addOnGlobalLayoutListener(() -> s.dirty = true);
            panel.getViewTreeObserver().addOnPreDrawListener(s::beforeDraw);
            panel.requestLayout();
            FeatureStatusTracker.setHooked("EdgeToEdge");
            ModuleLog.line(TAG + "✅ on");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    /** What the theme may paint the navigation bar of one of our windows. */
    public static int navigationColor(Object window) {
        for (Screen s : screens.values()) if (s.window == window) return s.navColor;
        return Color.TRANSPARENT;
    }

    static int navigationHeight() { return FeatureFlags.edgeToEdge ? navHeight : 0; }

    /** True for a window whose bars must stay see-through (asked by the theme's colour hook). */
    public static boolean owns(Object window) {
        if (!FeatureFlags.edgeToEdge) return false;
        for (Screen s : screens.values()) if (s.window == window) return true;
        return false;
    }

    /**
     * Height of the camera cutout at the top, 0 without one. Instagram keeps the story picture a gap
     * below the top of its page, and works that gap out as if the page started below the cutout.
     * At the very top the picture slid under the clock on phones with a camera hole and sat off
     * centre: there the story page starts below the cutout.
     */
    static int cutoutTop(Window window) {
        if (Build.VERSION.SDK_INT < 28) return 0;
        WindowInsets in = window.getDecorView().getRootWindowInsets();
        android.view.DisplayCutout cut = in == null ? null : in.getDisplayCutout();
        return cut == null ? 0 : cut.getSafeInsetTop();
    }

    /** Story toolbars given room at the bottom here, with the padding set. */
    private static final Map<View, Integer> storyPads = new WeakHashMap<>();

    /**
     * The story picture keeps the whole screen, but its reply box, like and share buttons end above
     * the navigation buttons (they were under them on phones with the three buttons). Returns true
     * when something moved.
     */
    @SuppressLint("DiscouragedApi")
    static boolean storyToolbar(View root, int nav) {
        boolean moved = false;
        try {
            int tid = root.getResources().getIdentifier("reel_item_toolbar_container", "id", root.getContext().getPackageName());
            int pid = root.getResources().getIdentifier("view_pager", "id", root.getContext().getPackageName());
            if (tid == 0) return false;
            View decor = root.getRootView();
            if (!(decor instanceof ViewGroup d)) return false;
            java.util.List<View> bars = new java.util.ArrayList<>();
            View pager = pid == 0 ? null : root.findViewById(pid);
            if (pager instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) {
                    View t = g.getChildAt(i).findViewById(tid);
                    if (t != null) bars.add(t);
                }
            }
            if (bars.isEmpty() && root.findViewById(tid) != null) bars.add(root.findViewById(tid));
            Rect r = new Rect();
            for (View t : bars) {
                if (!t.isLaidOut() || t.getHeight() == 0) continue;
                Integer ours = storyPads.get(t);
                int pad = t.getPaddingBottom();
                // Instagram's own padding, without ours.
                int base = ours != null && pad == ours ? storyBase.getOrDefault(t, 0) : pad;
                r.set(0, 0, t.getWidth(), t.getHeight());
                d.offsetDescendantRectToMyCoords(t, r);
                int want = base + Math.max(0, Math.min(nav, r.bottom - (d.getHeight() - nav)));
                if (want == pad) continue;
                storyBase.put(t, base);
                storyPads.put(t, want);
                t.setPadding(t.getPaddingLeft(), t.getPaddingTop(), t.getPaddingRight(), want);
                moved = true;
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "story toolbar: " + t);
        }
        return moved;
    }

    private static final Map<View, Integer> storyBase = new WeakHashMap<>();

    @SuppressLint("DiscouragedApi")
    private static int id(Activity a, String name) {
        Integer v = ids.get(name);
        if (v == null) {
            v = a.getResources().getIdentifier(name, "id", a.getPackageName());
            ids.put(name, v);
        }
        return v == 0 ? View.NO_ID - 1 : v;
    }

    /**
     * Instagram's modal activity (highlights, stories opened from a profile, chats) keeps its page
     * out of both bars, which letterboxes a story. While a story is open there it gets the whole
     * screen, as in the main activity; other pages keep Instagram's gaps.
     */
    private static final class ModalStory {
        private static final Map<View, ModalStory> watched = new WeakHashMap<>();
        final Window window;
        final View main;
        /** Instagram's margins, its parent's padding and the bar colours, kept while a story uses the whole screen. */
        int[] saved;
        int held;
        /** The window was set to draw behind the bars here, and its parent stopped keeping clear of them. */
        boolean behindBars, parentFits;
        final StoryInsets insets = new StoryInsets();

        ModalStory(Activity a, View main) {
            window = a.getWindow();
            this.main = main;
        }

        static boolean watch(Activity a) {
            View main = a.findViewById(id(a, "layout_container_main"));
            if (main == null || a.findViewById(id(a, "layout_container_parent")) == null) return false;
            if (watched.containsKey(main)) return true;
            ModalStory m = new ModalStory(a, main);
            watched.put(main, m);
            main.getViewTreeObserver().addOnPreDrawListener(m::beforeDraw);
            main.requestLayout();
            ModuleLog.line(TAG + "✅ modal " + a.getClass().getSimpleName());
            return true;
        }

        boolean beforeDraw() {
            try {
                if (!(main.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp)) return true;
                boolean story = FeatureFlags.edgeToEdge && main.findViewById(viewId(main, "reel_viewer_root")) != null;
                boolean moved = false;
                if (story) {
                    View parent = (View) main.getParent();
                    if (saved == null) saved = new int[]{lp.topMargin, lp.bottomMargin,
                            window.getStatusBarColor(), window.getNavigationBarColor(),
                            parent.getPaddingTop(), parent.getPaddingBottom()};
                    // Newer Android: Instagram pads the parent instead.
                    if (parent.getPaddingTop() != 0 || parent.getPaddingBottom() != 0) {
                        parent.setPadding(parent.getPaddingLeft(), 0, parent.getPaddingRight(), 0);
                        moved = true;
                    }
                    // Instagram keeps the reply bar above the navigation bar by itself here.
                    if (insets.apply(main, cutoutTop(window), 0)) moved = true;
                    if (lp.topMargin != 0 || lp.bottomMargin != 0) {
                        lp.topMargin = 0;
                        lp.bottomMargin = 0;
                        main.setLayoutParams(lp);
                        moved = true;
                    }
                    if (!behindBars && (window.getDecorView().getSystemUiVisibility() & View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN) == 0) {
                        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false);
                        behindBars = true;
                        moved = true;
                    }
                    // The page's parent lays it out between the bars by itself.
                    if (main.getParent() instanceof ViewGroup p && p.getFitsSystemWindows()) {
                        p.setFitsSystemWindows(false);
                        p.requestApplyInsets();
                        parentFits = true;
                        moved = true;
                    }
                    if (window.getStatusBarColor() != Color.TRANSPARENT) window.setStatusBarColor(Color.TRANSPARENT);
                    if (window.getNavigationBarColor() != Color.TRANSPARENT) window.setNavigationBarColor(Color.TRANSPARENT);
                    WindowInsets in = window.getDecorView().getRootWindowInsets();
                    if (in != null && storyToolbar(main, in.getStableInsetBottom())) moved = true;
                } else if (saved != null) {
                    lp.topMargin = saved[0];
                    lp.bottomMargin = saved[1];
                    main.setLayoutParams(lp);
                    window.setStatusBarColor(saved[2]);
                    window.setNavigationBarColor(saved[3]);
                    View parent = (View) main.getParent();
                    parent.setPadding(parent.getPaddingLeft(), saved[4], parent.getPaddingRight(), saved[5]);
                    insets.restore(main);
                    if (behindBars) {
                        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, true);
                        behindBars = false;
                    }
                    if (parentFits && main.getParent() instanceof ViewGroup p) {
                        p.setFitsSystemWindows(true);
                        p.requestApplyInsets();
                        parentFits = false;
                    }
                    saved = null;
                    moved = true;
                }
                // Skip the frame with the old size, but never hold drawing for long.
                if (moved && held++ < 3) return false;
                held = 0;
            } catch (Throwable t) {
                ModuleLog.line(TAG + "❌ modal " + t);
            }
            return true;
        }

        @SuppressLint("DiscouragedApi")
        private static int viewId(View v, String name) {
            Integer r = ids.get(name);
            if (r == null) {
                r = v.getResources().getIdentifier(name, "id", v.getContext().getPackageName());
                ids.put(name, r);
            }
            return r == 0 ? View.NO_ID - 1 : r;
        }
    }

    private static final class Screen {
        final java.lang.ref.WeakReference<Activity> activity;
        final Window window;
        final View coordinator, panel;
        final Map<View, Page> pages = new WeakHashMap<>();
        /** Views raised by {@link #lift}, with the margin set there. */
        final Map<View, Integer> lifted = new WeakHashMap<>();
        /** Those of them raised while the tab bar was hidden. */
        final java.util.Set<View> alone = java.util.Collections.newSetFromMap(new WeakHashMap<>());
        final int[] at = new int[2];
        final Scrim bottomScrim = new Scrim();
        /** Fills the gap under a lifted sheet, behind the navigation buttons, in the sheet's colour. */
        final ColorDrawable sheetStrip = new ColorDrawable();
        boolean sheetStripOn;
        java.lang.ref.WeakReference<View> sheetInner;
        boolean bottomScrimOn, whiteIcons, lightPage;
        int top, bottom, cutout;
        /** Behind the navigation buttons: see-through, or the colour of a bar that isn't floating. */
        int navColor = Color.TRANSPARENT;
        boolean failed, dirty = true, moved;
        int held;
        /** Instagram's page colour, read once per {@link #layout}. */
        int pageColor = Color.BLACK;

        Screen(Activity a, View coordinator, View panel) {
            activity = new java.lang.ref.WeakReference<>(a);
            window = a.getWindow();
            this.coordinator = coordinator;
            this.panel = panel;
        }

        /** Corrects the layout before it is drawn, so a wrong frame is never seen. */
        boolean beforeDraw() {
            if (failed) return true;
            if (dirty) {
                dirty = false;
                moved = false;
                layout();
                if (moved && held++ < 3) return false;
            }
            held = 0;
            follow();
            return true;
        }

        void move(View v) {
            moved = true;
            v.requestLayout();
        }

        void layout() {
            Activity a = activity.get();
            if (failed || a == null) return;
            try {
                WindowInsets in = window.getDecorView().getRootWindowInsets();
                if (in == null) return;
                top = in.getStableInsetTop();
                bottom = in.getStableInsetBottom();
                navHeight = bottom;
                cutout = cutoutTop(window);
                clearBars();
                // Instagram cuts its pages off at this padding.
                if (coordinator instanceof ViewGroup g && g.getClipToPadding()) g.setClipToPadding(false);
                // The keyboard sets its own, larger margin here: leave that one alone.
                if (margin(coordinator).bottomMargin == bottom && bottom > 0) {
                    margin(coordinator).bottomMargin = 0;
                    move(coordinator);
                }
                panel.getLocationInWindow(at);
                int off = at[1] - Math.round(panel.getTranslationY());
                if (panel.isLaidOut() && (off == top || off == -top) && off != 0) {
                    // Within these limits, as the position can still be the one before the last change.
                    int to = Math.max(-top, Math.min(top, margin(panel).topMargin - off));
                    if (to != margin(panel).topMargin) {
                        margin(panel).topMargin = to;
                        move(panel);
                    }
                }
                pageColor = color(a);
                lightPage = Color.luminance(pageColor) > 0.5f;
                sheet(a);
                bar(a);
                View pager = a.findViewById(id(a, "swipeable_nav_view_pager_inner_recycler_view"));
                if (pager instanceof ViewGroup list) {
                    for (int i = 0; i < list.getChildCount(); i++)
                        page(a, list.getChildAt(i).findViewById(id(a, "layout_container_swipeable")));
                }
                page(a, a.findViewById(id(a, "layout_container_main")));
                titleBar(a);
            } catch (Throwable t) {
                failed = true;
                ModuleLog.line(TAG + "❌ " + t);
            }
        }

        /**
         * The title bar that Notifications and other pages share. It lies next to the pages, not
         * inside them, so it needs the gap for the clock itself.
         */
        void titleBar(Activity a) {
            if (!(a.findViewById(id(a, "layout_container_main_wrapper")) instanceof ViewGroup g)) return;
            int bar = id(a, "action_bar_container");
            for (int i = 0; i < g.getChildCount(); i++)
                if (g.getChildAt(i).getId() == bar && setTop(g.getChildAt(i), top)) moved = true;
        }

        /** Comments, share and other sheets end above the navigation buttons, or on the keyboard. */
        void sheet(Activity a) {
            View inner = a.findViewById(id(a, "layout_container_bottom_sheet"));
            View sheet = inner;
            sheetInner = inner == null ? null : new java.lang.ref.WeakReference<>(inner);
            while (sheet != null && sheet.getParent() != coordinator) sheet = sheet.getParent() instanceof View v ? v : null;
            if (sheet == null || bottom == 0) return;
            int now = margin(sheet).bottomMargin, want = margin(coordinator).bottomMargin == 0 ? bottom : 0;
            if (now == want || (now != 0 && now != bottom)) return;
            margin(sheet).bottomMargin = want;
            move(sheet);
        }

        /** Keeps the tab bar above the navigation buttons, and pages above a bar that isn't floating. */
        void bar(Activity a) {
            View bar = a.findViewById(id(a, "tab_bar"));
            View[] holders = {a.findViewById(id(a, "swipeable_tab_view_pager")), a.findViewById(id(a, "layout_container_main"))};
            if (bar == null || bar.getVisibility() != View.VISIBLE) {
                navColor = Color.TRANSPARENT;
                // A reel or post opened without the tab bar has its comment box at the very bottom.
                for (View v : holders) {
                    if (v == null || !v.isShown() || !v.isLaidOut() || bottom == 0) continue;
                    // Stories size themselves to the whole screen: a shorter container letterboxes them.
                    if (story(a, v)) {
                        drop(v);
                        if (storyToolbar(v, bottom)) moved = true;
                        continue;
                    }
                    v.getLocationInWindow(at);
                    if (at[1] + v.getHeight() == window.getDecorView().getHeight() && lift(v, bottom)) alone.add(v);
                }
                return;
            }
            // Hidden, its position is an old one: nothing to go by.
            if (!bar.isShown() || !bar.isLaidOut() || bar.getHeight() == 0) return;
            int screen = window.getDecorView().getHeight();
            bar.getLocationInWindow(at);
            int start = at[1] - Math.round(bar.getTranslationY()), end = start + bar.getHeight();
            if (end > screen - bottom && end <= screen) {
                if (lift(bar, end - (screen - bottom))) return;
            }
            boolean floating = bar.getBackground() instanceof android.graphics.drawable.InsetDrawable;
            if (floating != bottomScrimOn) {
                if (floating) panel.getOverlay().add(bottomScrim); else panel.getOverlay().remove(bottomScrim);
                bottomScrimOn = floating;
            }
            boolean reelsNow = isReelsVisible();
            bottomScrim.bottom(panel.getWidth(), panel.getHeight(), bottom,
                    reelsNow ? Color.BLACK : pageColor, reelsNow);
            navColor = floating ? Color.TRANSPARENT : fill(bar.getBackground());
            if (floating) {
                for (View v : holders) if (v != null) drop(v);
                return;
            }
            // The video's touch strip reaches a little over the bar. Without this it covers the tabs.
            View strip = a.findViewById(id(a, "clips_expanded_touch_view"));
            if (strip != null && strip.isShown() && strip.isLaidOut()) {
                strip.getLocationInWindow(at);
                if (bottom > 0 && at[1] + strip.getHeight() - start >= bottom) lift(strip, bottom);
            }
            // Reels: the bar is fixed and Instagram leaves room for the bar alone.
            for (View v : holders) {
                // Raised for a page without the bar: that margin can look the same as Instagram's own for the bar.
                if (alone.remove(v)) lifted.remove(v);
                if (v == null || !v.isShown() || !v.isLaidOut()) continue;
                v.getLocationInWindow(at);
                int over = at[1] + v.getHeight() - start;
                if (over != bottom || over == 0) continue;
                lift(v, over);
            }
        }

        /** Adds to the bottom margin, once: never again on top of a margin that is already ours. */
        boolean lift(View v, int by) {
            Integer ours = lifted.get(v);
            if (ours != null && ours == margin(v).bottomMargin) return false;
            margin(v).bottomMargin += by;
            lifted.put(v, margin(v).bottomMargin);
            move(v);
            return true;
        }

        /** Takes back what {@link #lift} added for a page without the tab bar. */
        void drop(View v) {
            if (!alone.remove(v)) return;
            Integer ours = lifted.remove(v);
            if (ours == null || ours != margin(v).bottomMargin || ours != bottom) return;
            margin(v).bottomMargin = 0;
            move(v);
        }

        /** True while the story viewer is open in this container. */
        boolean story(Activity a, View v) {
            return v.findViewById(id(a, "reel_viewer_root")) != null
                    || v.findViewById(id(a, "reel_viewer_media_container")) != null;
        }

        private boolean isReelsVisible() {
            // If layout_container_main has a visible non-Reels page stacked on top of the tab pager,
            // that page owns the screen (e.g. a creator's Profile opened from Reels).
            Activity a = activity.get();
            if (a != null) {
                View mainContainer = a.findViewById(id(a, "layout_container_main"));
                Page mainPage = mainContainer == null ? null : pages.get(mainContainer);
                if (mainPage != null && !mainPage.reels && mainPage.content.get() != null
                        && mainPage.content.get().isShown() && mainPage.view.isShown()) {
                    return false;
                }
            }
            for (Page p : pages.values()) {
                if (!p.reels || !p.view.isShown()) continue;
                p.view.getLocationInWindow(at);
                if (Math.abs(at[0]) <= 8) return true;
            }
            return false;
        }

        /**
         * Reels is dark in light mode too: white clock and buttons there. Instagram sets them for its
         * other pages; only what was changed for Reels is put back.
         */
        void icons() {
            boolean reels = isReelsVisible();
            if (bottomScrimOn && bottom > 0) {
                bottomScrim.bottom(panel.getWidth(), panel.getHeight(), bottom,
                        reels ? Color.BLACK : pageColor, reels);
            }
            if (!reels && !whiteIcons) return;
            androidx.core.view.WindowInsetsControllerCompat bars =
                    new androidx.core.view.WindowInsetsControllerCompat(window, window.getDecorView());
            boolean dark = !reels && lightPage;
            if (bars.isAppearanceLightStatusBars() != dark) bars.setAppearanceLightStatusBars(dark);
            if (bars.isAppearanceLightNavigationBars() != dark) bars.setAppearanceLightNavigationBars(dark);
            whiteIcons = reels;
        }

        void page(Activity a, View v) {
            if (!(v instanceof ViewGroup g)) return;
            Page p = pages.get(v);
            View first = g.getChildCount() > 0 ? g.getChildAt(g.getChildCount() - 1) : null;
            // A page without a top bar of ours is looked at again for a few layouts only (it may
            // still be filling in), not on every layout: each look walks the whole page.
            if (p == null || p.content.get() != first || (p.bar == null && p.finds < 20)) {
                if (p == null) pages.put(v, p = new Page(g));
                p.find(a, first);
            }
            if (p.layout(top, cutout, bottom, pageColor)) moved = true;
        }

        void follow() {
            clearBars();
            for (Page p : pages.values()) p.follow(top);
            icons();
            sheetStrip();
        }

        /**
         * A sheet ends above the navigation buttons; with the window see-through there, the page
         * behind showed in that gap. The strip follows the sheet while it slides or is dragged.
         */
        void sheetStrip() {
            View inner = sheetInner == null ? null : sheetInner.get();
            boolean show = false;
            if (inner != null && bottom > 0 && inner.isShown() && inner.isLaidOut() && inner.getHeight() > 0) {
                int screen = window.getDecorView().getHeight();
                inner.getLocationInWindow(at);
                int left = at[0], end = at[1] + inner.getHeight();
                if (end < screen && end >= screen - bottom - 2) {
                    coordinator.getLocationInWindow(at);
                    sheetStrip.setBounds(left - at[0], end - at[1], left - at[0] + inner.getWidth(), screen - at[1]);
                    sheetStrip.setColor(sheetColor(inner));
                    show = true;
                }
            }
            if (show != sheetStripOn) {
                if (show) coordinator.getOverlay().add(sheetStrip); else coordinator.getOverlay().remove(sheetStrip);
                sheetStripOn = show;
            }
        }

        /** The sheet's own background colour, from it or its first children; else the page colour. */
        int sheetColor(View inner) {
            View v = inner;
            for (int depth = 0; v != null && depth < 3; depth++) {
                int c = solid(v.getBackground());
                if (c != Color.TRANSPARENT) return c;
                v = v instanceof ViewGroup g && g.getChildCount() > 0 ? g.getChildAt(0) : null;
            }
            return pageColor;
        }

        void clearBars() {
            if (window.getStatusBarColor() != Color.TRANSPARENT) window.setStatusBarColor(Color.TRANSPARENT);
            if (window.getNavigationBarColor() != navColor) window.setNavigationBarColor(navColor);
            if (Build.VERSION.SDK_INT >= 29) {
                if (window.isNavigationBarContrastEnforced()) window.setNavigationBarContrastEnforced(false);
                if (window.isStatusBarContrastEnforced()) window.setStatusBarContrastEnforced(false);
            }
        }
    }

    /** One page of the tab pager, or the container Instagram opens posts and profiles in. */
    private static final class Page {
        final ViewGroup view;
        java.lang.ref.WeakReference<View> content = new java.lang.ref.WeakReference<>(null);
        View bar, title, list, profile;
        boolean reels, story, ownGap, profileLogged;
        static boolean storyLogged;
        final StoryInsets storyInsets = new StoryInsets();
        /** Layouts left in which {@link #ownGap} may turn out wrong; -1: it did, don't try again. */
        int ownGapChecks;
        /** Looks at the same content so far, see {@link Screen#page}. */
        int finds;
        /** The space set above each list. The same list comes back when a page over it is closed. */
        final Map<View, Integer> listTop = new WeakHashMap<>();
        /** Frames left to bring a list that was at its start back there after it got more room. */
        int toTop;
        final java.util.Set<View> shifted = java.util.Collections.newSetFromMap(new WeakHashMap<>());
        final Scrim scrim = new Scrim();
        boolean scrimOn;

        Page(ViewGroup v) {
            view = v;
            scrim.host = new java.lang.ref.WeakReference<>(v);
        }

        void find(Activity a, View first) {
            if (content.get() != first) {
                ownGap = false;
                ownGapChecks = 0;
                finds = 0;
            }
            finds++;
            content = new java.lang.ref.WeakReference<>(first);
            bar = title = list = null;
            profile = view.findViewById(id(a, "profile_action_bar"));
            reels = story = false;
            if (first == null) return;
            if (first.findViewById(id(a, "reel_viewer_root")) != null
                    || first.findViewById(id(a, "reel_viewer_media_container")) != null) {
                // Stories run full screen by themselves, below a camera cutout (see cutoutTop).
                story = true;
                return;
            }
            if (first.findViewById(id(a, "root_clips_layout")) != null) {
                bar = first.findViewById(id(a, "clips_viewer_action_bar"));
                reels = bar != null;
            } else if (view.findViewById(id(a, "main_feed_action_bar")) != null) {
                bar = view.findViewById(id(a, "action_bar_LinearLayout"));
                title = view.findViewById(id(a, "main_feed_action_bar"));
                list = view.findViewById(android.R.id.list);
            } else if (view.findViewById(id(a, "explore_action_bar")) != null) {
                bar = view.findViewById(id(a, "explore_action_bar"));
                title = view.findViewById(id(a, "explore_action_bar_container"));
                list = view.findViewById(id(a, "recycler_view"));
            }
            if (!reels && list == null) bar = null;
        }

        /**
         * On some phones Instagram keeps its profile below the clock by itself. Together with our
         * gap that is one too many. Measured once the page is laid out; kept while it scrolls.
         */
        boolean ownGap(int top) {
            if (ownGap && ownGapChecks > 0) {
                // It went away together with ours: then ours has to stay.
                ownGapChecks--;
                if (profile != null && profile.isShown() && view.getTop() == 0
                        && contentTop(profile) < top / 2) {
                    ownGap = false;
                    ownGapChecks = -1;
                }
            } else if (!ownGap && ownGapChecks == 0 && profile != null && top > 0 && profile.isShown()
                    && profile.getHeight() > 0 && view.getTop() == top) {
                int bar = windowTop(profile), content = contentTop(profile);
                // Instagram's own gap is either above the bar or inside it, above its buttons:
                // either way the buttons sit about one more gap below ours.
                if (content - top >= top * 3 / 4) {
                    ownGap = true;
                    ownGapChecks = 5;
                    ModuleLog.line(TAG + "profile has its own gap (bar at " + bar + ", buttons at " + content + ", gap " + top + ")");
                } else if (!profileLogged) {
                    profileLogged = true;
                    ModuleLog.line(TAG + "profile bar at " + bar + ", buttons at " + content + ", gap " + top);
                }
            }
            return ownGap;
        }

        /** Window top of the highest visible button or text inside {@code bar}, or of the bar itself. */
        private static int contentTop(View bar) {
            int best = Integer.MAX_VALUE;
            java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
            q.add(bar);
            int seen = 0;
            while (!q.isEmpty() && seen++ < 200) {
                View v = q.poll();
                if (v.getVisibility() != View.VISIBLE || v.getHeight() == 0) continue;
                if (v instanceof ViewGroup g && g.getChildCount() > 0) {
                    for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i));
                } else if (v != bar) {
                    best = Math.min(best, windowTop(v));
                }
            }
            return best == Integer.MAX_VALUE ? windowTop(bar) : best;
        }

        private static int windowTop(View v) {
            int[] at = new int[2];
            v.getLocationInWindow(at);
            return at[1] - Math.round(v.getTranslationY());
        }

        boolean layout(int top, int cutout, int nav, int color) {
            boolean full = bar != null;
            boolean moved = setTop(view, story || full || ownGap(top) || GlassChatHook.ownsContainer(view) ? 0 : top);
            moved |= story ? storyInsets.apply(view, cutout, nav) : storyInsets.restore(view);
            if (story && !storyLogged && view.isLaidOut()) {
                storyLogged = true;
                Integer mid = ids.get("reel_viewer_media_container");
                View media = mid == null || mid == 0 ? null : view.findViewById(mid);
                ModuleLog.line(TAG + "story page top " + windowTop(view) + ", cutout " + cutout + ", bar " + top + ", nav " + nav
                        + ", media " + (media == null ? "-" : windowTop(media) + ".." + (windowTop(media) + media.getHeight()))
                        + ", screen " + view.getRootView().getHeight());
            }
            if (full != scrimOn) {
                if (full) view.getOverlay().add(scrim); else view.getOverlay().remove(scrim);
                scrimOn = full;
            }
            if (!full) return moved;
            moved |= setTop(bar, top);
            moved |= layers(top);
            scrim.set(view.getWidth(), top, reels ? Color.BLACK : color, reels);
            if (reels) scrim.above(bar.getBackground());
            if (list instanceof ViewGroup l && !Integer.valueOf(l.getPaddingTop()).equals(listTop.get(l))) {
                boolean atTop = !l.canScrollVertically(-1);
                int to = l.getPaddingTop() + top;
                listTop.put(l, to);
                l.setClipToPadding(false);
                l.setPadding(l.getPaddingLeft(), to, l.getPaddingRight(), l.getPaddingBottom());
                if (atTop) toTop = 10;
                moved = true;
            }
            return moved;
        }

        /** Small views lying over the list, such as "Add interests" on Search, move down with it. */
        boolean layers(int top) {
            if (list == null || !(bar.getParent() instanceof ViewGroup parent)) return false;
            boolean moved = false;
            for (int i = 0; i < parent.getChildCount(); i++) {
                View v = parent.getChildAt(i);
                if (v == bar || v instanceof android.view.ViewStub || shifted.contains(v)
                        || !(v.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams lp)
                        || lp.height == ViewGroup.LayoutParams.MATCH_PARENT
                        || (lp.gravity != -1 && (lp.gravity & android.view.Gravity.VERTICAL_GRAVITY_MASK) != android.view.Gravity.TOP
                            && (lp.gravity & android.view.Gravity.VERTICAL_GRAVITY_MASK) != 0)) continue;
                shifted.add(v);
                lp.topMargin += top;
                v.setLayoutParams(lp);
                moved = true;
            }
            return moved;
        }

        /** The top bar slides or fades away while scrolling: hide it under the clock, fade the strip. */
        void follow(int top) {
            if (bar == null || bar.getHeight() == 0) return;
            if (reels) {
                float seen = 1;
                for (View v = bar; v != null && v != view; v = v.getParent() instanceof View q ? q : null)
                    seen *= v.getVisibility() == View.VISIBLE ? v.getAlpha() : 0;
                scrim.joined(bar.getTranslationY() == 0 ? seen : 0);
                return;
            }
            if (toTop > 0 && list instanceof ViewGroup l && l.getChildCount() > 0 && !l.isLayoutRequested()) {
                if (l.canScrollVertically(-1)) l.scrollBy(0, -top);
                toTop--;
            }
            int h = bar.getHeight();
            int up = Math.min(h, Math.max(0, Math.round(-bar.getTranslationY())));
            Rect clip = bar.getClipBounds();
            if (up == 0) {
                if (clip != null) bar.setClipBounds(null);
            } else if (clip == null || clip.top != up) {
                bar.setClipBounds(new Rect(0, up, bar.getWidth(), h));
            }
            // Instagram moves or fades the bar itself or a view inside it, depending on the page.
            float shift = 0, alpha = 1;
            for (View v = title != null ? title : bar; v != null && v != view; v = v.getParent() instanceof View q ? q : null) {
                shift -= v.getTranslationY();
                alpha *= v.getVisibility() == View.VISIBLE ? v.getAlpha() : 0;
            }
            scrim.solid(Math.min(alpha, 1f - Math.min(1f, Math.max(0, shift) / h)));
        }
    }

    private static int fill(Drawable d) {
        int c = d instanceof android.graphics.drawable.ColorDrawable cd ? cd.getColor()
                : d instanceof GlassTabBarHook.GlassDrawable g ? g.color : Color.TRANSPARENT;
        return Color.alpha(c) == 0 ? Color.TRANSPARENT : c | 0xFF000000;
    }

    /** A drawable's single, opaque colour, or transparent when it has none. */
    private static int solid(Drawable d) {
        int c = Color.TRANSPARENT;
        if (d instanceof ColorDrawable cd) c = cd.getColor();
        else if (d instanceof android.graphics.drawable.GradientDrawable gd && gd.getColor() != null)
            c = gd.getColor().getDefaultColor();
        return Color.alpha(c) < 0xF0 ? Color.TRANSPARENT : c;
    }

    private static ViewGroup.MarginLayoutParams margin(View v) {
        return (ViewGroup.MarginLayoutParams) v.getLayoutParams();
    }

    /**
     * Instagram places the story picture as if its page started below the camera cutout and ended
     * above the navigation bar. Edge to edge keeps the page full screen but pads it by those two,
     * in the story's own dark colour, so the picture and reply bar sit where Instagram meant them
     * and no light page shows above or below.
     */
    static final class StoryInsets {
        /** The page's padding and background before a story used it; null while none does. */
        int[] saved;
        Drawable background;

        boolean apply(View page, int top, int bottom) {
            if (saved == null) {
                saved = new int[]{page.getPaddingTop(), page.getPaddingBottom()};
                background = page.getBackground();
            }
            boolean moved = false;
            if (page.getPaddingTop() != top || page.getPaddingBottom() != bottom) {
                page.setPadding(page.getPaddingLeft(), top, page.getPaddingRight(), bottom);
                moved = true;
            }
            int c = storyColor(page);
            if (!(page.getBackground() instanceof ColorDrawable d) || d.getColor() != c) page.setBackground(new ColorDrawable(c));
            return moved;
        }

        boolean restore(View page) {
            if (saved == null) return false;
            page.setPadding(page.getPaddingLeft(), saved[0], page.getPaddingRight(), saved[1]);
            page.setBackground(background);
            saved = null;
            background = null;
            return true;
        }

        private static int storyColor(View page) {
            View root = page.findViewById(ModalStory.viewId(page, "reel_viewer_root"));
            if (root != null && root.getBackground() instanceof ColorDrawable d && Color.alpha(d.getColor()) == 255) return d.getColor();
            return Color.BLACK;
        }
    }

    private static boolean setTop(View v, int top) {
        if (!(v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) || lp.topMargin == top) return false;
        lp.topMargin = top;
        v.setLayoutParams(lp);
        return true;
    }

    /** R.attr.igds_color_primary_background, looked up once (a name lookup is slow); -1 = not yet. */
    private static int backgroundAttr = -1;

    /** Instagram's page colour in the current mode, after the custom theme. */
    @SuppressLint("DiscouragedApi")
    private static int color(Activity a) {
        int c = Color.BLACK;
        TypedValue tv = new TypedValue();
        if (backgroundAttr == -1)
            backgroundAttr = a.getResources().getIdentifier("igds_color_primary_background", "attr", a.getPackageName());
        int attr = backgroundAttr;
        if (attr != 0 && a.getTheme().resolveAttribute(attr, tv, true)) {
            if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) c = tv.data;
            else if (tv.resourceId != 0) c = a.getColor(tv.resourceId);
        }
        if (IgThemeEngine.isActive()) {
            try { c = IgColorRemapEngine.remap(c); } catch (Throwable ignored) {}
        }
        return c | 0xFF000000;
    }

    /**
     * The strip behind the clock. Home and Search: always solid in the page colour, with a short
     * fade under it while the top bar is away, so posts never run under the clock and icons.
     * Reels: a soft shade only.
     */
    static final class Scrim extends Drawable {
        private final Paint fill = new Paint(), fade = new Paint();
        private int color, strip;
        private boolean light;
        private float solid = 1f;
        /** Reels: the colour Instagram's own shade starts with, at the top of its bar. */
        private int joint;
        private float joined;
        /** The page the strip lies over, for the glass top bar's strip. */
        java.lang.ref.WeakReference<View> host;

        void set(int width, int strip, int color, boolean shadeOnly) {
            if (width == getBounds().width() && strip == this.strip && color == this.color && light == shadeOnly) return;
            this.color = color;
            this.strip = strip;
            light = shadeOnly;
            if (shadeOnly) solid = 0f;
            int rgb = color & 0x00FFFFFF;
            if (shadeOnly) {
                int h = Math.round(strip * 1.4f);
                setBounds(0, 0, width, h);
                fade.setShader(new LinearGradient(0, 0, 0, h, 0x66000000 | rgb, rgb, Shader.TileMode.CLAMP));
            } else {
                int h = strip + Math.round(strip * 0.5f);
                setBounds(0, 0, width, h);
                fade.setShader(new LinearGradient(0, strip, 0, h, 0x99000000 | rgb, rgb, Shader.TileMode.CLAMP));
            }
            invalidateSelf();
        }

        /** The shade behind the navigation buttons, for bright pictures. */
        private int bottomMaxAlpha = -1;

        void bottom(int width, int height, int strip, int color, boolean subtleDark) {
            int h = Math.round(strip * 1.3f);
            int maxAlpha = subtleDark ? 0x44 : 0x99;
            if (width == getBounds().width() && height == getBounds().bottom
                    && strip == this.strip && color == this.color && maxAlpha == bottomMaxAlpha) return;
            this.color = color;
            this.strip = strip;
            this.bottomMaxAlpha = maxAlpha;
            light = true;
            solid = 0f;
            setBounds(0, height - h, width, height);
            int rgb = color & 0x00FFFFFF;
            fade.setShader(new LinearGradient(0, height - h, 0, height, rgb, (maxAlpha << 24) | rgb, Shader.TileMode.CLAMP));
            invalidateSelf();
        }

        /** Instagram's shade starts at its bar, below the clock: go on with the same colour above it. */
        void above(Drawable shade) {
            int c = 0;
            if (shade instanceof android.graphics.drawable.GradientDrawable g && g.getColors() != null && g.getColors().length > 0) {
                int[] colors = g.getColors();
                // Listed from the bottom or from the top, depending on its direction.
                c = colors[g.getOrientation() == android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP ? colors.length - 1 : 0];
                c = (c & 0x00FFFFFF) | (Color.alpha(c) * g.getAlpha() / 255 << 24);
            }
            if (c == joint) return;
            joint = c;
            invalidateSelf();
        }

        /** How much of that bar is there: without it, the soft shade is back. */
        void joined(float s) {
            if (Color.alpha(joint) == 0) s = 0;
            if (s == joined) return;
            joined = s;
            invalidateSelf();
        }

        void solid(float s) {
            if (light || Math.abs(s - solid) < 0.004f) return;
            solid = s;
            invalidateSelf();
        }

        @Override public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (!light) {
                // Home with the glass top bar: the strip is glass too, joined to the bar.
                View page = host == null ? null : host.get();
                if (page != null && GlassTopBarHook.strip(c, page, b, strip, solid)) return;
                fill.setColor(color | 0xFF000000);
                c.drawRect(b.left, b.top, b.right, b.top + strip, fill);
                if (solid < 1f) {
                    fade.setAlpha(Math.round(255 * (1f - solid)));
                    c.drawRect(b.left, b.top + strip, b.right, b.bottom, fade);
                }
                return;
            }
            if (solid < 1f) {
                fade.setAlpha(Math.round(255 * (1f - solid) * (1f - joined)));
                c.drawRect(b, fade);
            }
            if (joined > 0f) {
                fill.setColor((joint & 0x00FFFFFF) | (Math.round(Color.alpha(joint) * joined) << 24));
                c.drawRect(b.left, b.top, b.right, b.top + strip, fill);
            }
            if (solid > 0f) {
                fill.setColor((color & 0x00FFFFFF) | (Math.round(255 * solid) << 24));
                c.drawRect(b.left, b.top, b.right, b.top + strip, fill);
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
