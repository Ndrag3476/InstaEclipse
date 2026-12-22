package ps.reso.instaeclipse.mods.media;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.ref.WeakReference;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.mods.feed.PaidPartnershipFilter;
import ps.reso.instaeclipse.mods.ui.ProfileFollowsYouHook;
import ps.reso.instaeclipse.mods.ui.ProfileSpoofHook;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.history.HistoryRules;
import ps.reso.instaeclipse.utils.history.HistoryStore;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.ui.ResIds;
import ps.reso.instaeclipse.utils.users.UserUtils;

/**
 * Notes what stays on screen long enough: posts, reels, stories, highlights and profiles. Looks at
 * the screen twice a second while recording is on and Instagram is in front, and reads the Media of
 * a new view only; no scrolling or binding code of Instagram is hooked.
 */
public final class HistoryCapture {
    private static final String TAG = "(InstaEclipse | History) ";
    private static final long TICK = 500, RECHECK = 2000;
    private static final String PROFILE_SCREEN = "com.instagram.profile.fragment.UserDetailFragment";
    private static final String[] POST_VIEWS = {"media_group", "carousel_media_group", "carousel_video_media_group",
            "carousel_viewpager", "zoomable_view_container"};
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static WeakReference<Activity> screen = new WeakReference<>(null);
    private static WeakReference<Object> profile = new WeakReference<>(null), story = new WeakReference<>(null);
    private static volatile String storyHighlight;
    private static boolean ticking, failed;

    /** What is on screen now: the view it was found by, the thing itself, since when, and if it is noted. */
    private static WeakReference<Object> at = new WeakReference<>(null);
    private static Seen seen;
    private static long lastTick, onScreen, lastRead;
    private static boolean noted;

    private record Seen(String kind, String pk, Object model, Object reelItem, String highlight) { }

    private HistoryCapture() { }

    public static void install(DexKitBridge bridge, ClassLoader cl) {
        IgModels.ensure(bridge, cl);
        int n = 0;
        XC_MethodHook shown = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                JitGuard.tick(p.method);
                if (!FeatureCatalog.on("history_stories") && !FeatureCatalog.on("history_highlights")) return;
                for (Object a : p.args) {
                    if (a == null || !a.getClass().getName().equals("com.instagram.model.reels.ReelItem")) continue;
                    storyHighlight = StoryDownloadHook.highlightId(p);
                    story = new WeakReference<>(a);
                    return;
                }
            }
        };
        for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .usingStrings("ReelViewerFragment.onCurrentActiveItemBound")))) {
            try { XposedBridge.hookMethod(md.getMethodInstance(cl), shown); n++; } catch (Throwable ignored) { }
        }
        if (!IgModels.mediaClassName().isEmpty() && n > 0) FeatureStatusTracker.setHooked("History");
        else FeatureStatusTracker.setMissing("History", n == 0 ? "the story viewer was not found in this Instagram version" : null);
        MAIN.post(HistoryCapture::start);
    }

    /** On every resume of an Instagram screen. */
    public static void watchActivity(Activity a) {
        if (a == null) return;
        screen = new WeakReference<>(a);
        start();
    }

    /** A screen inside Instagram came to the front. */
    public static void resumed(Object fragment) {
        if (fragment != null && PROFILE_SCREEN.equals(fragment.getClass().getName())) profile = new WeakReference<>(fragment);
    }

    /** The settings can arrive after the first screen. */
    public static void settingsLoaded() { MAIN.post(HistoryCapture::start); }

    /** Also when it is switched on in the menu, without leaving the screen. */
    public static void start() {
        if (ticking || !FeatureCatalog.on("history_enabled") || screen.get() == null) return;
        ticking = true;
        lastTick = SystemClock.elapsedRealtime();
        MAIN.postDelayed(HistoryCapture::tick, TICK);
    }

    private static void tick() {
        Activity a = screen.get();
        if (a == null || a.isFinishing() || a.isDestroyed() || !FeatureCatalog.on("history_enabled")) {
            ticking = false; // the next resume starts it again
            leave();
            return;
        }
        View decor = a.getWindow() == null ? null : a.getWindow().peekDecorView();
        if (decor == null || decor.getWindowVisibility() != View.VISIBLE) {
            // Not shown yet (start) or in the background: keep looking, as switching tabs resumes no screen.
            leave();
            lastTick = SystemClock.elapsedRealtime();
            MAIN.postDelayed(HistoryCapture::tick, TICK * 4);
            return;
        }
        long now = SystemClock.elapsedRealtime(), passed = Math.min(now - lastTick, 2 * TICK);
        lastTick = now;
        try {
            if (decor.hasWindowFocus()) look(a, decor, now, passed); // not under our menu or a dialog
        } catch (Throwable t) {
            if (!failed) ModuleLog.line(TAG + "⚠️ " + t);
            failed = true;
        }
        MAIN.postDelayed(HistoryCapture::tick, TICK);
    }

    private static void leave() {
        at = new WeakReference<>(null);
        seen = null;
        noted = false;
    }

    private static void look(Activity a, View decor, long now, long passed) throws Exception {
        Object where = front(a, decor);
        if (where == null) { leave(); return; }
        boolean moved = where != at.get();
        if (moved || now - lastRead >= RECHECK) {
            Seen s = read(where); // views are recycled, so the same one can hold something else later
            lastRead = now;
            if (s == null) { leave(); at = new WeakReference<>(where); return; }
            if (moved || seen == null || !s.pk.equals(seen.pk) || !s.kind.equals(seen.kind)) {
                at = new WeakReference<>(where);
                seen = s;
                onScreen = 0;
                noted = false;
            }
        }
        if (seen == null || noted) return;
        onScreen += moved ? 0 : passed;
        if (onScreen < FeatureCatalog.num("history_min_seconds") * 1000L) return;
        Seen s = read(where);
        if (s == null || !s.pk.equals(seen.pk)) { lastRead = 0; return; }
        noted = note(a, s);
    }

    // ---- what is in front ----

    /** The story, the reel page, the profile screen or the post's row, in the order they cover each other. */
    private static Object front(Activity a, View decor) throws Exception {
        if (visible(a, decor, "reel_viewer_root") != null) return story.get();
        View pager = visible(a, decor, "clips_viewer_view_pager");
        if (pager != null) return settledPage(pager);
        Object p = profile.get();
        if (p != null && Boolean.TRUE.equals(p.getClass().getMethod("isResumed").invoke(p))
                && p.getClass().getMethod("getView").invoke(p) instanceof View v && mostlyVisible(v)) return p;
        return post(a, decor);
    }

    private static Seen read(Object where) throws Exception {
        if (where == story.get()) {
            Object media = StoryDownloadHook.findMediaObject(where);
            String h = storyHighlight;
            return of(h != null ? HistoryRules.HIGHLIGHT : HistoryRules.STORY, media, where, h);
        }
        if (where == profile.get()) {
            Object user = ProfileFollowsYouHook.viewedUser(where);
            if (user == null || ProfileSpoofHook.isOwn(user)) return null;
            String pk = HistoryRules.pk(ProfileSpoofHook.idOf(user));
            return pk == null ? null : new Seen(HistoryRules.PROFILE, pk, user, null, null);
        }
        if (!(where instanceof View v)) return null;
        boolean reel = v.getParent() instanceof View list && list.getParent() instanceof View pager
                && pager.getId() == ResIds.id(v.getContext(), "clips_viewer_view_pager") && pager.getId() > 0;
        return of(reel ? HistoryRules.REEL : HistoryRules.POST, PostReelDownloadButtons.mediaNear(v, reel ? 5 : 4), null, null);
    }

    private static Seen of(String kind, Object media, Object reelItem, String highlight) throws Exception {
        if (media == null || PaidPartnershipFilter.isAd(media)) return null;
        String id = SelectedMediaAdapter.idOf(media);
        String pk = id == null ? null : HistoryRules.pk(id);
        return pk == null ? null : new Seen(kind, pk, media, reelItem, highlight);
    }

    /** The row of the post in the middle of the screen. Grids of small pictures don't count. */
    private static View post(Context c, View decor) {
        int mid = decor.getHeight() / 2;
        Rect r = new Rect();
        for (String name : POST_VIEWS) {
            int id = ResIds.id(c, name);
            if (id == 0) continue;
            View v = find(decor, id, r, x -> x.width() > decor.getWidth() * 3 / 4 && x.top <= mid && x.bottom >= mid);
            if (v == null) continue;
            View row = v;
            for (ViewParent p = v.getParent(); p instanceof View up; p = p.getParent()) {
                // a carousel is a sideways list in the post's own row
                if (p instanceof ViewGroup g && PostReelDownloadButtons.isRecycler(g)
                        && !up.canScrollHorizontally(1) && !up.canScrollHorizontally(-1)) return row;
                row = up;
            }
        }
        return null;
    }

    private static View visible(Context c, View decor, String name) {
        int id = ResIds.id(c, name);
        return id == 0 ? null : find(decor, id, new Rect(), x -> x.width() > decor.getWidth() / 2 && x.height() > decor.getHeight() / 2);
    }

    private static boolean mostlyVisible(View v) {
        Rect r = new Rect();
        return v.isShown() && v.getGlobalVisibleRect(r) && r.width() > v.getRootView().getWidth() / 2
                && r.height() > v.getRootView().getHeight() / 2;
    }

    /** The last match lies on top. */
    private static View find(View root, int id, Rect r, java.util.function.Predicate<Rect> fits) {
        View found = null;
        java.util.ArrayDeque<View> todo = new java.util.ArrayDeque<>();
        todo.add(root);
        while (!todo.isEmpty()) {
            View v = todo.poll();
            if (v.getVisibility() != View.VISIBLE) continue;
            if (v.getId() == id && v.getGlobalVisibleRect(r) && fits.test(r)) found = v;
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) todo.add(g.getChildAt(i));
        }
        return found;
    }

    /** The page that fills the pager, or null while it is moving. */
    private static View settledPage(View vp) {
        if (!(vp instanceof ViewGroup g) || g.getChildCount() == 0 || !(g.getChildAt(0) instanceof ViewGroup list)) return null;
        for (int i = 0; i < list.getChildCount(); i++) {
            View c = list.getChildAt(i);
            if (c.getHeight() > 0 && Math.abs(c.getTop() + c.getTranslationY()) <= 2) return c;
        }
        return null;
    }

    // ---- noting it ----

    private static String switchOf(String kind) {
        switch (kind) {
            case HistoryRules.REEL: return "history_reels";
            case HistoryRules.STORY: return "history_stories";
            case HistoryRules.HIGHLIGHT: return "history_highlights";
            case HistoryRules.PROFILE: return "history_profiles";
            default: return "history_posts";
        }
    }

    /** False when it has to wait (the account isn't known yet). */
    private static boolean note(Context context, Seen s) {
        if (!FeatureCatalog.on(switchOf(s.kind))) return true;
        String account = ProfileSpoofHook.selfId();
        if (account == null) return false;
        Context c = context.getApplicationContext();
        long now = System.currentTimeMillis();
        HistoryStore.IO.execute(() -> {
            try {
                HistoryStore store = HistoryStore.get(c);
                store.note(account, s.kind, s.pk, nameOf(s), s.highlight, now);
                store.trim(now, false);
                if (FeatureCatalog.on("history_previews") && !store.hasPreview(account, s.kind, s.pk)) {
                    String url = pictureOf(c, s);
                    if (url != null) HistoryStore.NET.execute(() -> store.fetchPreview(account, s.kind, s.pk, url));
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ not saved: " + t);
            }
        });
        return true;
    }

    private static String nameOf(Seen s) {
        String name = null;
        try {
            if (HistoryRules.PROFILE.equals(s.kind)) name = UserUtils.callUsernameGetter(s.model);
            else if (s.reelItem != null) name = StoryDownloadHook.extractUsernameFromReelItemHolder(s.reelItem);
            if (name == null || name.isEmpty()) name = FeedVideoDownloadHook.extractUsernameFromMediaObject(s.model);
        } catch (Throwable ignored) { }
        return HistoryRules.profileLink(name) == null || "unknown".equals(name) ? null : name;
    }

    private static String pictureOf(Context c, Seen s) {
        if (HistoryRules.PROFILE.equals(s.kind)) return IgModels.readString(s.model, "profile_pic_url");
        String url = FeedVideoDownloadHook.imageUrlFromMedia(c, s.model);
        if (url != null) return url;
        // A video's cover, a carousel's first slide, then any picture that isn't someone's profile photo
        List<?> slides = FeedVideoDownloadHook.carouselChildren(s.model);
        Object first = slides == null || slides.isEmpty() ? s.model : slides.get(0);
        // The cover sizes first: image_versions2 also holds the scrubber's sheet of tiny frames.
        Object versions = FeedVideoDownloadHook.mediaField(first, "image_versions2");
        url = versions == null ? null : picture(FeedVideoDownloadHook.collectCdnUrls(IgModels.read(versions, "candidates")));
        if (url == null) url = picture(FeedVideoDownloadHook.collectCdnUrls(versions));
        return url != null ? url : picture(FeedVideoDownloadHook.collectCdnUrls(first));
    }

    private static String picture(List<String> urls) {
        for (String u : urls) if (!FeedVideoDownloadHook.isVideoUrl(u)) return u;
        return null;
    }
}
