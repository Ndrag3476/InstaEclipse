package ps.reso.instaeclipse.mods.misc;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.mods.feed.HideSuggestedFeedItemsHook;
import ps.reso.instaeclipse.mods.ui.UIHookManager;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Like undo window (#235): a like is held for {@link #DELAY_MS} behind a small "Liked · UNDO" bar
 * and only then sent; tapping UNDO drops it.
 *
 * Every post/reel like and unlike request goes through one builder (X.0E0b.A05 on 452,
 * X.0A0e.A05 on 451) - the feed double-tap/heart, reels and the other surfaces call it. Instagram
 * flips the media's local has_liked state BEFORE calling it, so "media reads as liked" means this
 * call is a like (unlikes are sent immediately). Anchor: "source_of_like" + "fetchLikeCount".
 *
 * Undo only cancels the request; the heart may stay filled until the post is refreshed.
 */
public class LikeUndoHook {

    private static final String TAG = "(InstaEclipse | LikeUndo): ";
    private static final String CACHE_KEY = "LikeUndoSender";
    private static final long DELAY_MS = 4000;
    private static final float BAR_TEXT_SP = 15f; // undo bar text size
    private static final int BAR_BG = 0xEE262626; // undo bar background
    private static final ThreadLocal<Boolean> REPLAYING = new ThreadLocal<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static final String[] LIKE_PATH_STRINGS = {"media/%s/%s/", "like", "unlike"};

    private static Method firstTakingMedia(List<MethodData> found) {
        for (MethodData md : found) {
            try {
                Method m = md.getMethodInstance(Module.hostClassLoader);
                for (Class<?> p : m.getParameterTypes())
                    if (IgModels.isMediaClass(p.getName())) return m;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    public void install(DexKitBridge bridge) {
        IgModels.ensure(bridge, Module.hostClassLoader);
        Method target = DexKitCache.isCacheValid() ? DexKitCache.loadMethod(CACHE_KEY, Module.hostClassLoader) : null;
        if (target == null) {
            try {
                // 452 and older: the builder itself logs "source_of_like" + "fetchLikeCount".
                List<MethodData> found = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .usingStrings("source_of_like", "fetchLikeCount")
                        .returnType("void")));
                target = firstTakingMedia(found);
                if (target == null) {
                    // 457+: "source_of_like" moved into a params helper and "fetchLikeCount" into a
                    // GraphQL builder; the sender still formats "media/%s/%s/" with "like"/"unlike".
                    List<MethodData> alt = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                            .usingStrings(LIKE_PATH_STRINGS)
                            .returnType("void")));
                    found = alt;
                    target = firstTakingMedia(found);
                }
                if (target == null) {
                    // Builds that moved the path/verb literals into a shared string table
                    // (String A00(int) packed-switch): match the sender by table index + invoke.
                    List<MethodData> viaTable = StringTables.findMethodUsingStrings(bridge,
                            m -> m.returnType("void"), LIKE_PATH_STRINGS);
                    if (!viaTable.isEmpty()) found = viaTable;
                    target = firstTakingMedia(viaTable);
                }
                if (target == null) {
                    // Last resort: every user of the path format (inline or via a table) that
                    // returns void and takes a Media.
                    List<MethodData> users = new java.util.ArrayList<>();
                    for (MethodData md : StringTables.findUsers(bridge, LIKE_PATH_STRINGS[0]))
                        if ("void".equals(md.getReturnTypeName())) users.add(md);
                    if (!users.isEmpty()) found = users;
                    target = firstTakingMedia(users);
                }
                if (target == null) {
                    ModuleLog.line(TAG + "❌ like sender not found (" + found.size() + " candidates)");
                    FeatureStatusTracker.setMissing("LikeUndo");
                    FeatureStatusTracker.setMissing("ConfirmLikes");
                    return;
                }
                DexKitCache.saveMethod(CACHE_KEY, target);
            } catch (Throwable t) {
                ModuleLog.line(TAG + "❌ " + t);
                return;
            }
        }
        final Method sender = target;
        XposedBridge.hookMethod(sender, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (!(FeatureFlags.likeUndo || FeatureFlags.confirmLikes) || REPLAYING.get() == Boolean.TRUE) return;
                Object media = null;
                for (Object a : param.args) {
                    if (IgModels.isMedia(a)) { media = a; break; }
                }
                if (media == null || !HideSuggestedFeedItemsHook.isLiked(media)) return; // unlike → send now
                boolean confirmed = !FeatureFlags.confirmLikes || System.currentTimeMillis() <= confirmedUntil;
                if (confirmed && !FeatureFlags.likeUndo) return;
                Activity act = UIHookManager.getCurrentActivity();
                if (act == null) return;
                param.setResult(null);
                Member method = param.method;
                Object self = param.thisObject;
                Object[] args = param.args.clone();
                if (!confirmed) MAIN.post(() -> confirm(act, () -> {
                    confirmedUntil = System.currentTimeMillis() + 3000;
                    if (FeatureFlags.likeUndo) hold(act, method, self, args);
                    else send(method, self, args);
                }));
                else hold(act, method, self, args);
            }
        });
        ModuleLog.line(TAG + "✅ Hooked " + sender.getDeclaringClass().getName() + "." + sender.getName());
        FeatureStatusTracker.setHooked("LikeUndo");
        hookHeartButtons();
        hookLikeEntry(sender);
        FeatureStatusTracker.setHooked("ConfirmLikes");
    }

    private static volatile long confirmedUntil;
    private static boolean replayingTap;

    /** Post like buttons (feed, carousel slide, reels): their heart shows "selected" once liked. */
    private static final String[] HEARTS = {"row_feed_button_like", "row_feed_media_per_media_like_button", "clips_ufi_like_button"};
    private static final java.util.Set<Integer> heartIds = new java.util.HashSet<>();

    private static void hookHeartButtons() {
        XposedBridge.hookAllMethods(View.class, "performClick", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!FeatureFlags.confirmLikes || replayingTap) return;
                View v = (View) param.thisObject;
                if (heartIds.isEmpty()) {
                    for (String name : HEARTS) {
                        int id = v.getResources().getIdentifier(name, "id", v.getContext().getPackageName());
                        if (id != 0) heartIds.add(id);
                    }
                    if (heartIds.isEmpty()) heartIds.add(-1);
                }
                // The heart itself, or the unnamed touch area that wraps it (feed).
                View heart = heartIds.contains(v.getId()) ? v : null;
                if (heart == null && v instanceof ViewGroup g)
                    for (int i = 0; i < g.getChildCount() && heart == null; i++)
                        if (heartIds.contains(g.getChildAt(i).getId())) heart = g.getChildAt(i);
                if (heart == null || heart.isSelected()) return; // a filled heart: this is an unlike
                ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                Activity act = activityOf(v.getContext());
                if (act == null) return;
                param.setResult(true);
                MAIN.post(() -> confirm(act, () -> {
                    confirmedUntil = System.currentTimeMillis() + 3000;
                    replayingTap = true;
                    try { v.performClick(); } finally { replayingTap = false; }
                }));
            }
        });
    }

    private static void hookLikeEntry(Method sender) {
        int hooked = 0;
        for (Method m : sender.getDeclaringClass().getDeclaredMethods()) {
            if (m.equals(sender) || m.getReturnType() != void.class
                    || java.lang.reflect.Modifier.isStatic(m.getModifiers())) continue;
            boolean activity = false, media = false;
            for (Class<?> p : m.getParameterTypes()) {
                if (p == Activity.class) activity = true;
                if (IgModels.isMediaClass(p.getName())) media = true;
            }
            if (!activity || !media) continue;
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!FeatureFlags.confirmLikes || REPLAYING.get() == Boolean.TRUE
                            || System.currentTimeMillis() <= confirmedUntil) return;
                    Object media = null;
                    for (Object a : param.args) {
                        if (IgModels.isMedia(a)) { media = a; break; }
                    }
                    if (media == null || HideSuggestedFeedItemsHook.isLiked(media)) return; // already liked: not a new like
                    Activity act = UIHookManager.getCurrentActivity();
                    if (act == null) return;
                    param.setResult(null);
                    Member method = param.method;
                    Object self = param.thisObject;
                    Object[] args = param.args.clone();
                    MAIN.post(() -> confirm(act, () -> {
                        confirmedUntil = System.currentTimeMillis() + 3000;
                        send(method, self, args);
                    }));
                }
            });
            hooked++;
        }
        ModuleLog.line(TAG + "like entry hooks=" + hooked);
    }

    private static Activity activityOf(android.content.Context c) {
        while (c instanceof android.content.ContextWrapper w) {
            if (c instanceof Activity a) return a;
            c = w.getBaseContext();
        }
        return UIHookManager.getCurrentActivity();
    }

    private static void confirm(Activity act, Runnable onLike) {
        try {
            ps.reso.instaeclipse.utils.dialog.IeDialog dlg = new ps.reso.instaeclipse.utils.dialog.IeDialog(act)
                    .title(I18n.t(act, R.string.ig_confirm_like_title))
                    .message(I18n.t(act, R.string.ig_confirm_like_message));
            final boolean[] answered = {false};
            dlg.secondary(act.getString(android.R.string.cancel), () -> answered[0] = true);
            dlg.primary(I18n.t(act, R.string.ig_confirm_like_yes), () -> { answered[0] = true; onLike.run(); });
            dlg.onDismiss(() -> { if (!answered[0]) ModuleLog.line(TAG + "like not confirmed"); });
            dlg.show();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ confirm: " + t);
        }
    }

    private static void send(Member method, Object self, Object[] args) {
        try {
            // Called through the hook (which lets it pass while replaying): invoking the original
            // directly isn't supported the same way on every framework (LSPatch).
            REPLAYING.set(Boolean.TRUE);
            Method m = (Method) method;
            m.setAccessible(true);
            m.invoke(self, args);
            ModuleLog.line(TAG + "like sent");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ send failed: " + t);
        } finally {
            REPLAYING.remove();
        }
    }

    private static void hold(Activity act, Member method, Object self, Object[] args) {
        ModuleLog.line(TAG + "like held for " + DELAY_MS + " ms");
        MAIN.post(() -> {
            final boolean[] undone = {false};
            final View bar = showBar(act, () -> undone[0] = true);
            MAIN.postDelayed(() -> {
                removeBar(bar);
                if (undone[0]) {
                    ModuleLog.line(TAG + "like cancelled by UNDO");
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(act, I18n.t(act, R.string.ig_like_undo_cancelled), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (act == null || act.isFinishing() || act.isDestroyed()) {
                    ModuleLog.line(TAG + "like not sent: activity gone");
                    return;
                }
                try {
                    REPLAYING.set(Boolean.TRUE);
                    XposedBridge.invokeOriginalMethod(method, self, args);
                    ModuleLog.line(TAG + "like sent after the undo window");
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ send failed: " + t);
                } finally {
                    REPLAYING.remove();
                }
            }, DELAY_MS);
        });
    }

    private static View showBar(Activity act, Runnable onUndo) {
        try {
            ViewGroup decor = (ViewGroup) act.getWindow().getDecorView();
            float d = act.getResources().getDisplayMetrics().density;
            TextView tv = new TextView(act);
            tv.setText(I18n.t(act, R.string.ig_like_undo_bar));
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(BAR_TEXT_SP);
            tv.setGravity(Gravity.CENTER);
            int ph = (int) (16 * d), pv = (int) (12 * d);
            tv.setPadding(ph, pv, ph, pv);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(BAR_BG);
            bg.setCornerRadius(12 * d);
            tv.setBackground(bg);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = (int) (110 * d);
            tv.setOnClickListener(v -> {
                onUndo.run();
                removeBar(v);
            });
            decor.addView(tv, lp);
            return tv;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ bar: " + t);
            return null;
        }
    }

    private static void removeBar(View bar) {
        if (bar != null && bar.getParent() instanceof ViewGroup g) g.removeView(bar);
    }
}
