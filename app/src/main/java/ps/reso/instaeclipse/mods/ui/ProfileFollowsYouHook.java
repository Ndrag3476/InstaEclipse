package ps.reso.instaeclipse.mods.ui;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.TextView;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * "Follows you" label on profiles (#239), instead of only the follower toast.
 *
 * After UserDetailFragment's onUserUpdated (static method using "UserDetailFragment.onUserUpdated":
 * A0d on 452, A0h on 451) the viewed User is read from the fragment's UserDetailViewModel and its
 * followed_by getter (User ()Boolean using "followed_by"; null = unknown/own profile → no label).
 * A small coloured "· Follows you" / "· Doesn't follow you" span is appended to the profile name
 * (profile_header_full_name_above_vanity / profile_header_full_name) and re-applied when IG
 * rebinds the text.
 */
public class ProfileFollowsYouHook {

    private static final String TAG = "(InstaEclipse | FollowsYou): ";
    private static final String FRAGMENT = "com.instagram.profile.fragment.UserDetailFragment";
    private static final String VIEW_MODEL = "com.instagram.profile.fragment.UserDetailViewModel";
    private static final String MARK = " · "; // separator our span starts with
    private static Method followedByGetter;
    private static volatile java.lang.ref.WeakReference<Object> lastFragment;

    public void install(DexKitBridge bridge, ClassLoader cl) {
        try {
            IgModels.ensure(bridge, cl);
            Method updated = DexKitCache.isCacheValid() ? DexKitCache.loadMethod("FollowsYou_onUserUpdated", cl) : null;
            followedByGetter = DexKitCache.isCacheValid() ? DexKitCache.loadMethod("FollowsYou_followedBy", cl) : null;
            if (updated == null || followedByGetter == null) {
                List<MethodData> u = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(FRAGMENT).usingStrings("UserDetailFragment.onUserUpdated")));
                List<MethodData> f = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(IgModels.userClassName()).paramCount(0).returnType("java.lang.Boolean")
                        .usingEqStrings(java.util.List.of("followed_by"))));
                // IG 458+: typed getter is gone; read "followed_by" through the User accessor.
                Class<?> userCls = IgModels.userClass(cl);
                boolean hashed = f.isEmpty() && userCls != null && IgModels.accessor(userCls) != null;
                if (u.isEmpty() || (f.size() != 1 && !hashed)) {
                    ModuleLog.line(TAG + "❌ onUserUpdated=" + u.size() + " followed_by=" + f.size());
                    return;
                }
                updated = u.get(0).getMethodInstance(cl);
                followedByGetter = hashed ? null : f.get(0).getMethodInstance(cl);
                DexKitCache.saveMethod("FollowsYou_onUserUpdated", updated);
                if (followedByGetter != null) DexKitCache.saveMethod("FollowsYou_followedBy", followedByGetter);
            }
            if (followedByGetter != null) followedByGetter.setAccessible(true);
            XposedBridge.hookMethod(updated, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!FeatureFlags.profileFollowsYouLabel) return;
                    Object frag = param.thisObject;
                    if (frag == null) for (Object a : param.args) if (a != null && a.getClass().getName().equals(FRAGMENT)) frag = a;
                    if (frag == null) return;
                    lastFragment = new java.lang.ref.WeakReference<>(frag);
                    apply(frag, null);
                }
            });
            // Also on every resume of a profile screen (onUserUpdated doesn't fire on all profiles).
            Class<?> base = cl.loadClass("androidx.fragment.app.Fragment");
            ps.reso.instaeclipse.compat.XposedHelpers.findAndHookMethod(base, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!FeatureFlags.profileFollowsYouLabel) return;
                    Object frag = param.thisObject;
                    for (Class<?> c = frag.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                        if (c.getName().equals(FRAGMENT)) {
                            lastFragment = new java.lang.ref.WeakReference<>(frag);
                            View root;
                            try { root = (View) frag.getClass().getMethod("getView").invoke(frag); } catch (Throwable t) { return; }
                            if (root != null) root.postDelayed(() -> apply(frag, null), 700);
                            return;
                        }
                    }
                }
            });
            ModuleLog.line(TAG + "✅ Hooked " + updated.getName() + " / followed_by "
                    + (followedByGetter != null ? followedByGetter.getName() : "via hashed accessor"));
            FeatureStatusTracker.setHooked("ProfileFollowsYou");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    /** userId -> followed_by from IG's /friendships/show/ call (parsed by FollowStatusHook), used
     *  when the User model doesn't carry followed_by yet (accounts you don't follow), kept so a
     *  result arriving before the profile screen registers is still applied. */
    private static final java.util.Map<String, Boolean> RESULTS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Fragments with a pending 1.5 s retry (weak: never keeps a fragment alive). */
    private static final java.util.Set<Object> RETRYING =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static void onFollowResult(String userId, boolean followedBy) {
        if (!FeatureFlags.profileFollowsYouLabel || userId == null) return;
        RESULTS.put(userId, followedBy);
        java.lang.ref.WeakReference<Object> ref = lastFragment;
        Object frag = ref != null ? ref.get() : null;
        if (frag == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                Object user = viewedUser(frag);
                if (user != null && sameUser(user, userId)) apply(frag, followedBy);
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ follow result: " + t);
            }
        });
    }

    private static void apply(Object frag, Boolean known) {
        try {
            View root = (View) frag.getClass().getMethod("getView").invoke(frag);
            if (root == null) return;
            Object shown = viewedUser(frag);
            if (ProfileSpoofHook.isOwnOrCopied(shown)) return;
            if (ProfileSpoofHook.spoofedProfileInFront(root)) return;
            Boolean followsMe = known != null ? known : followedBy(frag);
            if (followsMe == null) followsMe = cachedResult(frag);
            if (followsMe == null) {
                // Result may still be on its way. One pending retry per fragment: every
                // profile resume used to add another 1.5 s chain holding the fragment.
                if (!root.isAttachedToWindow() || !RETRYING.add(frag)) return;
                final Object f = frag;
                final View r = root;
                r.postDelayed(() -> {
                    RETRYING.remove(f);
                    if (!r.isAttachedToWindow()) return;
                    Boolean c = cachedResult(f);
                    if (c != null) apply(f, c);
                }, 1500);
                return;
            }
            final boolean fm = followsMe;
            Context ctx = root.getContext();
            for (String idName : new String[]{"profile_header_full_name_above_vanity", "profile_header_full_name"}) {
                @SuppressWarnings("DiscouragedApi")
                int id = ctx.getResources().getIdentifier(idName, "id", ctx.getPackageName());
                View v = id != 0 ? root.findViewById(id) : null;
                if (v instanceof TextView tv && tv.getVisibility() == View.VISIBLE) {
                    if (tv.getText() == null || tv.getText().length() == 0) continue; // no display name
                    label(tv, fm);
                    if (tv.getTag(R.id.ie_follows_you_tag) == null) {
                        tv.setTag(R.id.ie_follows_you_tag, Boolean.TRUE);
                        tv.addOnLayoutChangeListener((w, l, t, r, b, ol, ot, or, ob) ->
                                w.post(() -> { if (FeatureFlags.profileFollowsYouLabel) label((TextView) w, fm); }));
                    }
                    return;
                }
            }
            // No visible display name: show the label on its own in the (hidden/empty) name view.
            for (String idName : new String[]{"profile_header_full_name_above_vanity", "profile_header_full_name"}) {
                @SuppressWarnings("DiscouragedApi")
                int id = ctx.getResources().getIdentifier(idName, "id", ctx.getPackageName());
                View v = id != 0 ? root.findViewById(id) : null;
                if (v instanceof TextView tv) {
                    standalone(tv, fm);
                    return;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ apply: " + t);
        }
    }

    private static void standalone(TextView tv, boolean followsMe) {
        if (ProfileSpoofHook.spoofedProfileInFront(tv)) return;
        String text = I18n.t(tv.getContext(), followsMe ? R.string.ig_profile_follows_you : R.string.ig_profile_not_following_you);
        SpannableStringBuilder sb = new SpannableStringBuilder(text);
        sb.setSpan(new ForegroundColorSpan(followsMe ? 0xFF34C759 : 0xFFFF453A), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new RelativeSizeSpan(0.8f), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tv.setText(sb);
        tv.setVisibility(View.VISIBLE);
    }

    private static Boolean cachedResult(Object frag) {
        try {
            Object user = viewedUser(frag);
            if (user == null) return null;
            for (java.util.Map.Entry<String, Boolean> e : RESULTS.entrySet())
                if (sameUserStrict(user, e.getKey())) return e.getValue();
        } catch (Throwable ignored) {}
        return null;
    }

    /** True only when one of the User's String fields equals userId. */
    private static boolean sameUserStrict(Object user, String userId) {
        for (Class<?> c = user.getClass(); c != null && c != Object.class; c = c.getSuperclass())
            for (Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(c)) {
                if (f.getType() != String.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                try { f.setAccessible(true); if (userId.equals(f.get(user))) return true; } catch (Throwable ignored) {}
            }
        return false;
    }

    private static void label(TextView tv, boolean followsMe) {
        if (ProfileSpoofHook.spoofedProfileInFront(tv)) return;
        CharSequence cur = tv.getText();
        if (cur == null || cur.length() == 0) return;
        String yes = I18n.t(tv.getContext(), R.string.ig_profile_follows_you);
        String no = I18n.t(tv.getContext(), R.string.ig_profile_not_following_you);
        String s = cur.toString();
        if (s.endsWith(MARK + yes) || s.endsWith(MARK + no)) return;
        String text = MARK + (followsMe ? yes : no);
        SpannableStringBuilder sb = new SpannableStringBuilder(cur);
        int start = sb.length();
        sb.append(text);
        sb.setSpan(new ForegroundColorSpan(followsMe ? 0xFF34C759 : 0xFFFF453A), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new RelativeSizeSpan(0.8f), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tv.setText(sb);
    }

    /**
     * True when the viewed User's id is userId. The pk is a String field on the model on most
     * builds; when it isn't readable (Pando-backed), accept: the friendship request was made
     * by the profile currently open.
     */
    private static boolean sameUser(Object user, String userId) {
        boolean sawString = false;
        for (Class<?> c = user.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(c)) {
                if (f.getType() != String.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(user);
                    if (v == null) continue;
                    sawString = true;
                    if (userId.equals(v)) return true;
                } catch (Throwable ignored) {}
            }
        }
        return !sawString;
    }

    private static Boolean followedBy(Object frag) throws Exception {
        Object user = viewedUser(frag);
        if (user == null) return null;
        Method getter = followedByGetter;
        Object r = getter != null ? getter.invoke(user) : IgModels.read(user, "followed_by");
        if (r == null && getter == null) {
            // Some builds keep it inside friendship_status.
            r = IgModels.read(IgModels.read(user, "friendship_status"), "followed_by");
        }
        return r instanceof Boolean b ? b : null;
    }

    /**
     * The User shown on this profile screen. Older builds keep it in a UserDetailViewModel field;
     * 458+ keep it inside a state flow of the view model, so search a few levels deep and, when
     * several users turn up, take the one whose username is in the profile's title bar.
     */
    private static Object viewedUser(Object frag) throws Exception {
        Object vm = fieldOfType(frag, VIEW_MODEL);
        if (vm == null) return null;
        Object direct = fieldOfType(vm, IgModels.userClassName());
        if (direct != null) return direct;
        List<Object> users = new java.util.ArrayList<>();
        ps.reso.instaeclipse.mods.media.ProfilePicDownloadHook.collectUsers(vm, 3,
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()), users);
        if (users.size() == 1) return users.get(0);
        if (users.isEmpty()) return null;
        View root = (View) frag.getClass().getMethod("getView").invoke(frag);
        Context ctx = root != null ? root.getContext() : null;
        while (ctx instanceof android.content.ContextWrapper && !(ctx instanceof android.app.Activity))
            ctx = ((android.content.ContextWrapper) ctx).getBaseContext();
        String name = ctx instanceof android.app.Activity a ? ProfileMenuHook.profileUsername(a) : null;
        if (name == null) return null;
        for (Object u : users)
            if (name.equals(ps.reso.instaeclipse.utils.users.UserUtils.callUsernameGetter(u))) return u;
        return null;
    }

    private static Object fieldOfType(Object o, String type) throws IllegalAccessException {
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(c)) {
                if (!f.getType().getName().equals(type)) continue;
                f.setAccessible(true);
                Object v = f.get(o);
                if (v != null) return v;
            }
        }
        return null;
    }
}
