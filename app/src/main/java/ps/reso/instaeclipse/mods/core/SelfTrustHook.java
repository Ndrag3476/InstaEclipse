package ps.reso.instaeclipse.mods.core;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Lets a re-signed Instagram open its own links.
 *
 * <p>A link from another app lands on {@code com.instagram.url.UrlHandlerLauncherActivity}, which
 * hands it to {@code InstagramMainActivity} or {@code UrlHandlerActivity} through Meta's secure
 * intent launcher. Both targets are exported, and for exported targets that launcher only allows
 * apps whose signing certificate is one of Meta's ("No matching family, public components."). The
 * check is a {@code (Context, int uid) -> boolean} "is this uid a trusted app" method; for a
 * patched Instagram (no-root patcher, which keeps no signature bypass, or a clone) its own uid
 * fails it, the hand-off is dropped, the launcher activity finishes, and the user is left on
 * whatever screen Instagram was showing. Answering "trusted" for Instagram's own uid restores the
 * official behavior; every other app is still checked.
 *
 * <p>Found by the "' is not trusted: " string of that class (IG 459: X.02oP.A03).
 */
public final class SelfTrustHook {

    private static final String TAG = "(InstaEclipse | SelfTrust): ";
    private static final String CACHE = "SelfTrust_uidCheck";

    private static volatile boolean hooked;
    private static volatile boolean waiting;

    private SelfTrustHook() {}

    /**
     * Before the background sweep: hooks from the cache when the class is already loadable, else
     * retries from the cache as each activity is created, so a cold start through a link is covered.
     */
    public static void installEarly(ClassLoader cl) {
        if (hooked || !DexKitCache.isCacheValid()) return;
        if (fromCache(cl) || waiting) return;
        waiting = true;
        try {
            for (Method m : android.app.Instrumentation.class.getDeclaredMethods()) {
                if (!m.getName().equals("callActivityOnCreate")) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                        if (!hooked && waiting) fromCache(cl);
                    }
                });
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "early: " + t);
        }
    }

    /** From the background sweep: looks the check up with DexKit when the cache has nothing. */
    public static void install(DexKitBridge bridge, ClassLoader cl) {
        if (hooked) return;
        if (DexKitCache.isCacheValid()) {
            if ("missing".equals(DexKitCache.loadString(CACHE))) {
                ModuleLog.line(TAG + "not available on this version (cached)");
                return;
            }
            if (fromCache(cl)) return;
        }
        Method check = find(bridge, cl);
        if (check == null) {
            DexKitCache.saveMissing(CACHE);
            ModuleLog.line(TAG + "⚠️ trusted-app check not found");
            return;
        }
        DexKitCache.saveMethod(CACHE, check);
        hook(check);
    }

    private static boolean fromCache(ClassLoader cl) {
        Method m = DexKitCache.loadMethod(CACHE, cl);
        if (m == null) return false;
        hook(m);
        return true;
    }

    private static Method find(DexKitBridge bridge, ClassLoader cl) {
        try {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(ClassMatcher.create().usingStrings("' is not trusted: "))
                    .paramTypes("android.content.Context", "int")
                    .returnType("boolean")))) {
                if (!md.isMethod()) continue;
                Method m = md.getMethodInstance(cl);
                if (!Modifier.isStatic(m.getModifiers())) return m;
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "lookup: " + t);
        }
        return null;
    }

    private static synchronized void hook(Method check) {
        if (hooked) return;
        try {
            XposedBridge.hookMethod(check, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                    if (param.args.length > 1 && param.args[1] instanceof Integer uid
                            && uid == android.os.Process.myUid()) {
                        param.setResult(true);
                    }
                }
            });
            hooked = true;
            waiting = false;
            ModuleLog.line(TAG + "✅ own uid trusted for link hand-off: "
                    + check.getDeclaringClass().getName() + "." + check.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ hook: " + t);
        }
    }
}
