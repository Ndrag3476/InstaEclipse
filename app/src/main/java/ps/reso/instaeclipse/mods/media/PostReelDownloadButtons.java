package ps.reso.instaeclipse.mods.media;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.ui.ResIds;

/**
 * Download buttons right on feed posts and on Reels, each behind its own switch. The Download
 * rows in the post and Reel menus are not touched by these switches.
 *
 * <p><b>Posts:</b> on IG 459 the post action bar (like, comment, share ... save) is a Compose
 * view inside a "standalone composition host" FrameLayout (X.055c on 459, found by its
 * "only accepts AndroidComposeView children" message), and that host is its own row in the feed
 * list. Our icon goes into that host, just left of Save. The host's addView refuses other views,
 * so it is added with addViewInLayout. The post is the Media found in the row's view holder, or
 * in the row above it (the media row of the same post).
 *
 * <p><b>Reels:</b> the button sits above the right-hand column ({@code clips_ufi_component}) of
 * each reel page, in the page's own FrameLayout, and follows that column when it moves. The reel
 * is the Media of the page's view holder.
 */
public final class PostReelDownloadButtons {

    public static final String KEY_POSTS = "download_button_posts";
    public static final String KEY_REELS = "download_button_reels";
    private static final String TAG = "(InstaEclipse | DownloadButtons) ";
    private static final String POST_TAG = "ie_post_download";
    private static final String REEL_TAG = "ie_reel_download";

    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();
    private static final Map<View, Boolean> WATCHED = Collections.synchronizedMap(new WeakHashMap<>());
    private static Method addViewInLayout;

    private PostReelDownloadButtons() {}

    static void install(DexKitBridge bridge, ClassLoader cl) {
        installPosts(bridge, cl);
        installReels(bridge, cl);
    }

    private static boolean postsOn() {
        return FeatureCatalog.on(KEY_POSTS);
    }

    private static boolean reelsOn() {
        return FeatureCatalog.on(KEY_REELS);
    }

    private static void once(String key, String line) {
        if (LOGGED.add(key)) ModuleLog.line(TAG + line);
    }

    // ---- Posts --------------------------------------------------------------

    private static void installPosts(DexKitBridge bridge, ClassLoader cl) {
        try {
            Class<?> host = null;
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings("only accepts AndroidComposeView children")))) {
                Class<?> c = md.getMethodInstance(cl).getDeclaringClass();
                if (FrameLayout.class.isAssignableFrom(c)) { host = c; break; }
            }
            if (host == null) {
                ModuleLog.line(TAG + "❌ post bar host not found");
                FeatureStatusTracker.setMissing("PostDownloadButton", "the post action bar was not found in this Instagram version");
                return;
            }
            // onLayout, not the constructor: the first feed rows can be made before our hooks are in
            XposedBridge.hookMethod(host.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class),
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!(param.thisObject instanceof FrameLayout f)) return;
                    if (postsOn() || f.findViewWithTag(POST_TAG) != null) f.post(() -> bindPost(f));
                }
            });
            FeatureStatusTracker.setHooked("PostDownloadButton");
            ModuleLog.line(TAG + "post bar host " + host.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ posts: " + t);
        }
    }

    private static void bindPost(FrameLayout host) {
        try {
            View existing = host.findViewWithTag(POST_TAG);
            if (!postsOn()) {
                if (existing != null) existing.setVisibility(View.GONE);
                return;
            }
            if (!(host.getParent() instanceof ViewGroup list) || !isRecycler(list)) {
                once("post-parent", "post bar parent " + (host.getParent() == null ? "null" : host.getParent().getClass().getName()));
                return;
            }
            Resources res = host.getResources();
            float d = res.getDisplayMetrics().density;
            int h = host.getHeight();
            // The action bar row only (about 44-80dp); other Compose rows in the feed are taller
            if (h < 36 * d || h > 96 * d) {
                once("post-h" + h, "post bar height " + h);
                if (existing != null) existing.setVisibility(View.GONE);
                return;
            }
            Object media = postMedia(host, list);
            if (media == null) {
                if (existing != null) existing.setVisibility(View.GONE);
                once("nomedia-post", "no post found for the action bar");
                return;
            }
            ImageView button = (ImageView) existing;
            if (button == null) {
                button = newButton(host.getContext(), POST_TAG);
                if (button == null) return;
                button.setImageTintList(ColorStateList.valueOf(themeColor(host.getContext(), "igds_color_primary_icon")));
                int size = Math.round(44 * d);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.END | Gravity.TOP);
                lp.topMargin = (h - size) / 2;
                // Save sits at the right edge (its icon about 27dp from it): leave its slot free
                lp.setMarginEnd(Math.round(50 * d));
                if (!addInLayout(host, button, lp)) return;
                host.requestLayout();
                once("post-added", "post button added");
            }
            // Next to Save, in the free space the counts leave; no room at all: step aside
            button.setVisibility(placeBySave(host, button) ? View.VISIBLE : View.GONE);
            final java.lang.ref.WeakReference<Object> current = new java.lang.ref.WeakReference<>(media);
            button.setOnClickListener(v -> {
                Object m = current.get();
                if (m == null) return;
                Context ctx = InlineDownloadButtons.activityOf(v);
                SelectedMediaDownloads.captureAndShowPost(ctx, m, "post", n -> {
                    int idx = ReelDownloadHook.findCarouselIndexFromView(ctx, n);
                    return Math.max(idx, 0);
                });
            });
        } catch (Throwable t) {
            once("post-bind", "post bind: " + t);
        }
    }

    /** Bitmap of a part of the bar (x, y, w, h in host coordinates), or null. */
    private static int[] drawBar(FrameLayout host, View button, int x, int y, int w, int h) {
        View bar = null;
        for (int i = 0; i < host.getChildCount(); i++) {
            if (host.getChildAt(i) != button) { bar = host.getChildAt(i); break; }
        }
        if (bar == null || bar.getWidth() == 0 || w <= 0 || h <= 0) return null;
        try {
            android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bm);
            c.translate(-(x - bar.getLeft()), -(y - bar.getTop()));
            bar.draw(c);
            int[] px = new int[w * h];
            bm.getPixels(px, 0, w, 0, 0, w, h);
            bm.recycle();
            return px;
        } catch (Throwable t) {
            once("probe", "bar draw failed: " + t);
            return null;
        }
    }

    private static int dominant(int[] px) {
        Map<Integer, Integer> counts = new java.util.HashMap<>();
        int best = 0, color = 0;
        for (int i = 0; i < px.length; i += 7) {     // a sample is enough for the background
            int n = counts.merge(px[i], 1, Integer::sum);
            if (n > best) { best = n; color = px[i]; }
        }
        return color;
    }

    /**
     * Puts the button at the Save icon's height, left of Save, in the free space the like,
     * comment and share counts leave. The bar is drawn into a bitmap to see where it draws:
     * Save is the last thing on the right, the counts end at the next thing to its left.
     * Returns false when there is no room.
     */
    private static boolean placeBySave(FrameLayout host, View button) {
        float d = host.getResources().getDisplayMetrics().density;
        int W = host.getWidth(), H = host.getHeight();
        int[] px = drawBar(host, button, 0, 0, W, H);
        if (px == null) return true;
        int bg = dominant(px);
        // Save's rows: content in the right-most 48dp
        int edge = W - Math.round(48 * d), top = -1, bottom = -1;
        for (int y = 0; y < H; y++) {
            for (int x = edge; x < W; x++) {
                if (px[y * W + x] != bg) {
                    if (top < 0) top = y;
                    bottom = y;
                    break;
                }
            }
        }
        if (top < 0) return false;
        // Columns with content in Save's rows, scanned from the right
        int saveLeft = -1, saveRight = -1, leftEnd = 0, gap = 0, minGap = Math.round(4 * d);
        for (int x = W - 1; x >= 0; x--) {
            boolean ink = false;
            for (int y = top; y <= bottom && !ink; y++) ink = px[y * W + x] != bg;
            if (saveRight < 0) {
                if (ink) saveRight = saveLeft = x;
                continue;
            }
            if (ink) {
                if (gap >= minGap && saveLeft >= 0 && x < saveLeft - minGap) { leftEnd = x + 1; break; }
                saveLeft = x;
                gap = 0;
            } else {
                gap++;
            }
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) button.getLayoutParams();
        int size = lp.width;
        int half = Math.round(20 * d);                 // the 24dp icon plus a little air
        int saveCenter = (saveLeft + saveRight) / 2;
        int center = saveCenter - Math.round(46 * d);  // where it goes when nothing is in the way
        if (center - half < leftEnd) {
            if (saveLeft - leftEnd < 2 * half) return false;
            center = (leftEnd + saveLeft) / 2;
        }
        int marginEnd = W - center - size / 2, topMargin = (top + bottom) / 2 - size / 2;
        if (Math.abs(lp.getMarginEnd() - marginEnd) > 1 || Math.abs(lp.topMargin - topMargin) > 1) {
            lp.setMarginEnd(marginEnd);
            lp.topMargin = topMargin;
            button.setLayoutParams(lp);
        }
        return true;
    }

    /** The post of an action-bar row: from its own holder, else from the row above it. */
    private static Object postMedia(View row, ViewGroup list) {
        Object m = mediaNear(row, 4);
        if (m != null) return m;
        int i = list.indexOfChild(row);
        if (i > 0) return mediaNear(list.getChildAt(i - 1), 4);
        return null;
    }

    // ---- Reels --------------------------------------------------------------

    private static void installReels(DexKitBridge bridge, ClassLoader cl) {
        try {
            Class<?> layout = ps.reso.instaeclipse.mods.extras.ReelsBlurBarsHook.findLayoutClass(bridge, cl);
            if (layout == null) {
                ModuleLog.line(TAG + "❌ reel container not found");
                FeatureStatusTracker.setMissing("ReelDownloadButton", "the reel container was not found in this Instagram version");
                return;
            }
            View.OnLayoutChangeListener onLayout = (v, l, t, r, b, ol, ot, or, ob) -> {
                if (reelsOn()) v.post(() -> bindReel(v));
                else hideReel(v);
            };
            XposedBridge.hookAllConstructors(layout, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (param.thisObject instanceof View v) v.addOnLayoutChangeListener(onLayout);
                }
            });
            FeatureStatusTracker.setHooked("ReelDownloadButton");
            ModuleLog.line(TAG + "reel container " + layout.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ reels: " + t);
        }
    }

    private static FrameLayout reelPage(View inner) {
        ViewParent vp = inner.getParent();
        for (int i = 0; i < 10 && vp instanceof View v; i++, vp = v.getParent()) {
            if (v.getClass().getName().endsWith(".RoundedCornerFrameLayout") && v instanceof FrameLayout f) return f;
        }
        return null;
    }

    private static void hideReel(View inner) {
        FrameLayout page = reelPage(inner);
        View b = page == null ? null : page.findViewWithTag(REEL_TAG);
        if (b != null) b.setVisibility(View.GONE);
    }

    private static void bindReel(View inner) {
        try {
            FrameLayout page = reelPage(inner);
            if (page == null) return;
            Context ctx = page.getContext();
            int ufiId = ResIds.id(ctx, "clips_ufi_component");
            View ufi = ufiId == 0 ? null : page.findViewById(ufiId);
            ImageView button = page.findViewWithTag(REEL_TAG);
            if (ufi == null || ufi.getWidth() == 0) {
                if (button != null) button.setVisibility(View.GONE);
                return;
            }
            float d = page.getResources().getDisplayMetrics().density;
            if (button == null) {
                button = newButton(ctx, REEL_TAG);
                if (button == null) return;
                button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
                int size = Math.round(48 * d);
                page.addView(button, new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.START));
                once("reel-added", "reel button added");
            }
            final ImageView btn = button;
            if (WATCHED.put(ufi, Boolean.TRUE) == null) {
                // Follow the column when it moves (caption opens, the bar above appears)
                ufi.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                    if (reelsOn()) place(page, v, btn);
                });
            }
            place(page, ufi, btn);
            btn.setVisibility(View.VISIBLE);
            btn.setOnClickListener(v -> {
                Object media = reelMedia(page);
                if (media == null) {
                    once("nomedia-reel", "no reel found for the button");
                    return;
                }
                SelectedMediaDownloads.captureAndShowPost(InlineDownloadButtons.activityOf(v), media, "reel");
            });
        } catch (Throwable t) {
            once("reel-bind", "reel bind: " + t);
        }
    }

    /** Centre the button over the column, a little above its first button. */
    private static void place(FrameLayout page, View ufi, View btn) {
        int[] p = new int[2], u = new int[2];
        page.getLocationInWindow(p);
        ufi.getLocationInWindow(u);
        int w = btn.getLayoutParams().width;
        float d = page.getResources().getDisplayMetrics().density;
        // Centre on the like button when it is there (the column is a bit wider than its icons)
        int likeId = ResIds.id(page.getContext(), "like_button");
        View like = likeId == 0 ? null : ufi.findViewById(likeId);
        float cx = u[0] - p[0] + ufi.getWidth() / 2f;
        if (like != null && like.getWidth() > 0) {
            int[] l = new int[2];
            like.getLocationInWindow(l);
            cx = l[0] - p[0] + like.getWidth() / 2f;
        }
        btn.setTranslationX(cx - w / 2f);
        btn.setTranslationY(u[1] - p[1] - w - 4 * d);
    }

    /** The reel of a page: the Media in the page's view holder. */
    private static Object reelMedia(FrameLayout page) {
        ViewParent vp = page;
        for (int i = 0; i < 4 && vp instanceof View v; i++, vp = v.getParent()) {
            if (v.getParent() instanceof ViewGroup g && isRecycler(g)) {
                return mediaNear(v, 5);
            }
        }
        return mediaNear(page, 5);
    }

    // ---- Shared -------------------------------------------------------------

    private static boolean isRecycler(ViewGroup g) {
        for (Class<?> c = g.getClass(); c != null && c != ViewGroup.class; c = c.getSuperclass())
            if (c.getName().equals("androidx.recyclerview.widget.RecyclerView")) return true;
        return false;
    }

    private static ImageView newButton(Context ctx, String tag) {
        int icon = ResIds.drawable(ctx, "instagram_download_pano_outline_24");
        if (icon == 0) icon = ResIds.drawable(ctx, "instagram_download_outline_24");
        if (icon == 0) return null;
        ImageView b = new ImageView(ctx);
        b.setTag(tag);
        b.setImageResource(icon);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setContentDescription(I18n.t(ctx, R.string.ig_dl_title));
        return b;
    }

    private static int themeColor(Context ctx, String attr) {
        try {
            int id = ctx.getResources().getIdentifier(attr, "attr", ctx.getPackageName());
            TypedValue tv = new TypedValue();
            if (id != 0 && ctx.getTheme().resolveAttribute(id, tv, true))
                return tv.resourceId != 0 ? ctx.getColor(tv.resourceId) : tv.data;
        } catch (Throwable ignored) {}
        return (ctx.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES ? Color.WHITE : Color.BLACK;
    }

    private static boolean addInLayout(ViewGroup parent, View child, ViewGroup.LayoutParams lp) {
        try {
            if (addViewInLayout == null) {
                Method m = ViewGroup.class.getDeclaredMethod("addViewInLayout",
                        View.class, int.class, ViewGroup.LayoutParams.class, boolean.class);
                m.setAccessible(true);
                addViewInLayout = m;
            }
            return (boolean) addViewInLayout.invoke(parent, child, -1, lp, true);
        } catch (Throwable t) {
            once("addInLayout", "add failed: " + t);
            return false;
        }
    }

    /**
     * The Media nearest to a list row: a breadth-first walk over the row's own fields and its
     * view holder (through the RecyclerView layout params), skipping views and framework classes,
     * so the closest Media wins and not one of a neighbouring row.
     */
    static Object mediaNear(View row, int maxDepth) {
        if (row == null) return null;
        List<Object> start = new ArrayList<>();
        start.add(row);
        if (row.getLayoutParams() != null) start.add(row.getLayoutParams());
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        ArrayDeque<Object> level = new ArrayDeque<>(start);
        for (Object o : start) seen.put(o, Boolean.TRUE);
        int visited = 0;
        for (int depth = 0; depth <= maxDepth && !level.isEmpty(); depth++) {
            ArrayDeque<Object> next = new ArrayDeque<>();
            for (Object o : level) {
                if (IgModels.isMedia(o)) return o;
                if (++visited > 1500) return null;
                for (Object child : fieldsOf(o, o == row)) {
                    if (child != null && seen.put(child, Boolean.TRUE) == null) next.add(child);
                }
            }
            level = next;
        }
        return null;
    }

    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    private static List<Object> fieldsOf(Object o, boolean isRoot) {
        List<Object> out = new ArrayList<>();
        if (o instanceof View && !isRoot) return out;
        Class<?> c = o.getClass();
        if (c.isArray() || skipped(c.getName())) return out;
        List<Field> fs = FIELDS.get(c);
        if (fs == null) {
            fs = new ArrayList<>();
            for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
                if (skipped(k.getName()) && !k.getName().startsWith("androidx.recyclerview")) continue;
                for (Field f : k.getDeclaredFields()) {
                    Class<?> t = f.getType();
                    if (Modifier.isStatic(f.getModifiers()) || t.isPrimitive() || t == String.class
                            || View.class.isAssignableFrom(t) || Context.class.isAssignableFrom(t)) continue;
                    try {
                        f.setAccessible(true);
                        fs.add(f);
                    } catch (Throwable ignored) {}
                }
            }
            FIELDS.put(c, fs);
        }
        for (Field f : fs) {
            try {
                Object v = f.get(o);
                if (v != null && !(v instanceof View && v != o)) out.add(v);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static boolean skipped(String name) {
        return name.startsWith("java.") || name.startsWith("android.") || name.startsWith("kotlin")
                || name.startsWith("androidx.compose") || name.startsWith("dalvik.")
                || name.startsWith("com.facebook.litho") || name.startsWith("ps.reso.");
    }
}
