package ps.reso.instaeclipse.mods.media;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.ui.ResIds;

/**
 * Download buttons right on the screen, next to Instagram's own buttons (setting
 * {@link #KEY}).
 *
 * <p><b>Stories:</b> the story footer is plain Views. After {@code ReelViewerItemBinder.bindView}
 * (a static method taking the {@code ReelItem} and the item's view holder; X.0Ic1.A02 on 459) a
 * download icon goes into the footer row right before the like button
 * ({@code toolbar_like_container}). The holder is reused for the next story, so the button
 * always downloads the item it was bound to last.
 *
 * <p>Not on your own story: its footer (Activity, Share to, Mention, More) has no room for it,
 * and the button got squeezed between Mention and More. Your own story still has Download under
 * More, which the story menu hook adds there.
 *
 * <p>The approach (where the buttons go, which icons) follows what MyInsta does; the code is ours.
 */
public final class InlineDownloadButtons {

    public static final String KEY = "download_buttons";
    private static final String TAG = "(InstaEclipse | DownloadButtons) ";
    private static final String STORY_TAG = "ie_story_download";

    /** Per holder class: the View field whose tree holds the story footer (null = none). */
    private static final Map<Class<?>, List<Field>> VIEW_FIELDS = new ConcurrentHashMap<>();

    private InlineDownloadButtons() {}

    public static void install(DexKitBridge bridge, ClassLoader cl) {
        installStories(bridge, cl);
        ProfileSelect.install(cl);
        PostReelDownloadButtons.install(bridge, cl);
        ViewOnceDownloadButton.install(bridge, cl);
    }

    static boolean on() {
        return FeatureCatalog.on(KEY);
    }

    // ---- Stories ------------------------------------------------------------

    private static void installStories(DexKitBridge bridge, ClassLoader cl) {
        Class<?> reelItem;
        try {
            reelItem = cl.loadClass("com.instagram.model.reels.ReelItem");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ ReelItem class missing");
            return;
        }
        int hooked = 0;
        try {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings("ReelViewerItemBinder.bindView")))) {
                if (!md.isMethod()) continue;
                Method m = md.getMethodInstance(cl);
                if (!Modifier.isStatic(m.getModifiers())) continue;
                int itemArg = -1;
                Class<?>[] types = m.getParameterTypes();
                for (int i = 0; i < types.length; i++) if (types[i] == reelItem) itemArg = i;
                if (itemArg < 0) continue;
                final int ia = itemArg;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        if (!on()) return;
                        try {
                            bindStory(param.args, ia);
                        } catch (Throwable t) {
                            ModuleLog.line(TAG + "story bind: " + t);
                        }
                    }
                });
                hooked++;
                ModuleLog.line(TAG + "story binder " + m.getDeclaringClass().getName() + "." + m.getName());
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ story binder query: " + t);
        }
        if (hooked > 0) FeatureStatusTracker.setHooked("InlineDownloadButtons");
        else FeatureStatusTracker.setMissing("InlineDownloadButtons", "the story viewer was not found in this Instagram version");
    }

    private static void bindStory(Object[] args, int itemArg) {
        Object item = args[itemArg];
        if (item == null) return;
        for (int i = 0; i < args.length; i++) {
            if (i == itemArg || args[i] == null) continue;
            for (Field f : viewFields(args[i].getClass())) {
                View root;
                try {
                    root = (View) f.get(args[i]);
                } catch (Throwable t) {
                    continue;
                }
                if (root == null) continue;
                int likeId = ResIds.id(root.getContext(), "toolbar_like_container");
                if (likeId == 0) return;
                View like = root.findViewById(likeId);
                if (like == null) continue;
                placeStoryButton(like, item, isOwnStory(item, args));
                return;
            }
        }
    }

    /** View fields of a holder class (own and inherited), cached. */
    private static List<Field> viewFields(Class<?> c) {
        List<Field> cached = VIEW_FIELDS.get(c);
        if (cached != null) return cached;
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            if (k.getName().startsWith("android.") || k.getName().startsWith("java.")) break;
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !View.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    out.add(f);
                } catch (Throwable ignored) {}
            }
        }
        VIEW_FIELDS.put(c, out);
        return out;
    }

    private static void placeStoryButton(View like, Object item, boolean own) {
        if (!(like.getParent() instanceof LinearLayout row)
                || row.getOrientation() != LinearLayout.HORIZONTAL) return;
        Context ctx = like.getContext();
        ImageView button = row.findViewWithTag(STORY_TAG);
        // The holder is reused between your story and others': hide it again, never just skip.
        if (own) {
            if (button != null) button.setVisibility(View.GONE);
            return;
        }
        if (button != null) button.setVisibility(View.VISIBLE);
        if (button == null) {
            int icon = ResIds.drawable(ctx, "instagram_download_pano_outline_24");
            if (icon == 0) icon = ResIds.drawable(ctx, "instagram_download_outline_24");
            if (icon == 0) return;
            button = new ImageView(ctx);
            button.setTag(STORY_TAG);
            button.setImageResource(icon);
            button.setScaleType(ImageView.ScaleType.CENTER);
            button.setImageTintList(ColorStateList.valueOf(likeTint(like)));
            button.setContentDescription(I18n.t(ctx, R.string.ig_dl_title));
            ViewGroup.LayoutParams lp = like.getLayoutParams();
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    lp != null && lp.width > 0 ? lp.width : like.getWidth() > 0 ? like.getWidth() : ViewGroup.LayoutParams.WRAP_CONTENT,
                    lp != null && lp.height > 0 ? lp.height : ViewGroup.LayoutParams.MATCH_PARENT);
            p.gravity = android.view.Gravity.CENTER_VERTICAL;
            if (lp instanceof ViewGroup.MarginLayoutParams m) {
                p.setMarginStart(m.getMarginStart());
                p.setMarginEnd(m.getMarginEnd());
            }
            row.addView(button, row.indexOfChild(like), p);
            ModuleLog.line(TAG + "story button added");
        }
        final java.lang.ref.WeakReference<Object> current = new java.lang.ref.WeakReference<>(item);
        button.setOnClickListener(v -> downloadStory(activityOf(v), current.get()));
    }

    /** The story is one of the signed-in account's own: its Media's owner is the account in use. */
    private static boolean isOwnStory(Object item, Object[] args) {
        try {
            String self = sessionUserId(args);
            if (self == null) self = ps.reso.instaeclipse.mods.ui.ProfileSpoofHook.selfId();
            if (self == null) return false; // can't tell: keep the button as before
            Object media = SelectedMediaAdapter.mediaOfReelItem(item);
            if (media == null) return false;
            // Media id is "<media pk>_<owner pk>".
            String id = SelectedMediaAdapter.idOf(media);
            if (id != null) {
                int cut = id.lastIndexOf('_');
                if (cut > 0 && cut < id.length() - 1) return self.equals(id.substring(cut + 1));
            }
            Object user = ps.reso.instaeclipse.utils.core.IgModels.read(media, "user");
            return user != null && self.equals(ps.reso.instaeclipse.mods.misc.FollowListExportHook.idOf(user));
        } catch (Throwable t) {
            return false;
        }
    }

    /** The account in use, from a UserSession among the binder's arguments. */
    private static String sessionUserId(Object[] args) {
        for (Object a : args) {
            if (a == null || !a.getClass().getName().equals("com.instagram.common.session.UserSession")) continue;
            try {
                Object id = a.getClass().getMethod("getUserId").invoke(a);
                if (id instanceof String s && !s.isEmpty()) return s;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /** The Activity behind a view; story views can carry a plain themed context. */
    static Context activityOf(View v) {
        Context c = v.getContext();
        for (int i = 0; i < 8 && c instanceof android.content.ContextWrapper w; i++) {
            if (c instanceof android.app.Activity) return c;
            if (w.getBaseContext() == c) break;
            c = w.getBaseContext();
        }
        android.app.Activity a = ps.reso.instaeclipse.mods.ui.UIHookManager.getCurrentActivity();
        return a != null ? a : v.getContext();
    }

    private static int likeTint(View like) {
        ImageView icon = firstImage(like);
        if (icon != null && icon.getImageTintList() != null) return icon.getImageTintList().getDefaultColor();
        return Color.WHITE;
    }

    private static ImageView firstImage(View v) {
        if (v instanceof ImageView iv) return iv;
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                ImageView found = firstImage(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void downloadStory(Context ctx, Object item) {
        if (item == null) return;
        try {
            Object media = SelectedMediaAdapter.mediaOfReelItem(item);
            SelectedMediaDownloads.Captured captured = SelectedMediaDownloads.capture(ctx, media, "story");
            SelectedMediaDownloads.showPost(ctx, captured);
        } catch (Throwable unavailable) {
            SelectedMediaDownloads.unavailable(ctx, unavailable);
        }
    }
}
