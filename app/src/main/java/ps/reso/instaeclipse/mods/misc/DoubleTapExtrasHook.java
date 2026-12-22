package ps.reso.instaeclipse.mods.misc;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Extends "Disable double-tap to like" ({@link DisableDoubleTapLikeHook}: feed and reels) to
 * comments and DMs.
 * <ul>
 *   <li>Comments: the comment rows' {@code onDoubleTap} listeners log "fb_comment_double_tap";
 *   they are made to consume the gesture without liking. "Disable double tap to like comments"
 *   (disable_double_tap_comments) turns this on by itself.</li>
 *   <li>DMs: every path that sends the double-tap reaction reads the configured double-tap emoji
 *   through one {@code String (UserSession, int)} getter (it falls back to "❤"). Its void callers
 *   are skipped when they run under an {@code onDoubleTap} frame, so reactions picked from the
 *   long-press menu still go through.</li>
 *   <li>DMs drawn with Compose (IG 452) take double-taps through Compose's tap detector, so no
 *   {@code onDoubleTap} frame exists. There the double-tap like has its own static dispatcher
 *   (X.0B4l.A00 on 452: sends the reaction with source "double_tap" and bumps
 *   "should_show_like_direct_message_count"), which is skipped outright.</li>
 * </ul>
 */
public class DoubleTapExtrasHook {

    private static final String TAG = "(InstaEclipse | DoubleTapLike): ";

    /** Comments: the main switch, or "Disable double tap to like comments" on its own. */
    private static final XC_MethodHook CONSUME_COMMENT = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
            if (FeatureFlags.disableDoubleTapLike
                    || ps.reso.instaeclipse.utils.feature.FeatureCatalog.on("disable_double_tap_comments")) param.setResult(true);
        }
    };

    /** Chats: the main switch, or "Disable double tap reactions" on its own. */
    private static boolean offInChats() {
        return FeatureFlags.disableDoubleTapLike
                || ps.reso.instaeclipse.utils.feature.FeatureCatalog.on("disable_double_tap_messages");
    }

    private static final XC_MethodHook SKIP = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
            if (offInChats()) param.setResult(null);
        }
    };

    private static final XC_MethodHook SKIP_UNDER_DOUBLE_TAP = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
            if (!offInChats()) return;
            for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
                if ("onDoubleTap".equals(e.getMethodName()) || "onDoubleTapEvent".equals(e.getMethodName())) {
                    param.setResult(null);
                    return;
                }
            }
        }
    };

    public void install(DexKitBridge bridge, ClassLoader cl) {
        List<Method> comments = cached("Extras_DoubleTapComments", cl, () -> {
            List<Method> out = new ArrayList<>();
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .name("onDoubleTap").returnType("boolean").usingStrings("fb_comment_double_tap")))) {
                out.add(md.getMethodInstance(cl));
            }
            return out;
        });
        for (Method m : comments) XposedBridge.hookMethod(m, CONSUME_COMMENT);
        if (comments.isEmpty()) {
            ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.setMissing("DoubleTapComments");
            ModuleLog.line(TAG + "❌ comment double tap not found");
        } else {
            ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.setHooked("DoubleTapComments");
            ModuleLog.line(TAG + "✅ comment double tap: " + comments.size());
        }

        List<Method> direct = cached("Extras_DoubleTapDirect", cl, () -> {
            List<Method> out = new ArrayList<>();
            for (MethodData getter : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .returnType("java.lang.String").paramTypes("com.instagram.common.session.UserSession", "int")
                    .usingStrings("❤")))) {
                for (MethodData caller : DexKitQueryCache.callers(bridge, getter)) {
                    if (caller.isMethod() && "void".equals(caller.getReturnTypeName())) {
                        out.add(caller.getMethodInstance(cl));
                    }
                }
            }
            return out;
        });
        for (Method m : direct) XposedBridge.hookMethod(m, SKIP_UNDER_DOUBLE_TAP);

        List<Method> composeDirect = cached("Extras_DoubleTapDirectCompose", cl, () -> {
            List<Method> out = new ArrayList<>();
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .returnType("void").usingStrings("double_tap", "should_show_like_direct_message_count")))) {
                if (md.isMethod()) out.add(md.getMethodInstance(cl));
            }
            return out;
        });
        for (Method m : composeDirect) XposedBridge.hookMethod(m, SKIP);

        if (direct.isEmpty() && composeDirect.isEmpty()) ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.setMissing("DoubleTapMessages");
        else ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.setHooked("DoubleTapMessages");
        ModuleLog.line(TAG + "✅ comments " + comments.size() + ", DM senders " + direct.size()
                + ", DM double-tap " + composeDirect.size());
    }

    private interface ListFinder {
        List<Method> find() throws Throwable;
    }

    private static List<Method> cached(String key, ClassLoader cl, ListFinder finder) {
        if (DexKitCache.isCacheValid()) {
            List<Method> hit = DexKitCache.loadMethods(key, cl);
            if (hit != null && !hit.isEmpty()) return hit;
            if ("missing".equals(DexKitCache.loadString(key))) return new ArrayList<>();
        }
        List<Method> found = new ArrayList<>();
        try {
            found = finder.find();
        } catch (Throwable t) {
            ModuleLog.line(TAG + key + " lookup failed: " + t);
        }
        if (found.isEmpty()) DexKitCache.saveMissing(key);
        else DexKitCache.saveMethods(key, found);
        return found;
    }
}
