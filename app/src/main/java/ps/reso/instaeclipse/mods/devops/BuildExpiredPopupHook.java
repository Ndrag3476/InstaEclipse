package ps.reso.instaeclipse.mods.devops;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class BuildExpiredPopupHook {

    private static final String TAG = "(InstaEclipse | BuildExpired) ";
    // Bumped from BuildExpiredShow/BuildExpiredCheck so existing caches don't keep the wrong
    // substring-matched boolean method (disabled_snooze_expiration_lockout_manager).
    private static final String CACHE_SHOW  = "BuildExpiredShow_v2";
    private static final String CACHE_CHECK = "BuildExpiredCheck_v2";

    static final String MODAL_ACTIVITY = "com.instagram.modal.ModalActivity";
    static final String LOCKOUT_FRAGMENT = "dogfooding_lockout";
    static final String EXTRA_EXPIRED_BUILD = "com.instagram.release.lockout.expired_build";
    static final String EXTRA_DISABLE_BACK_PRESS = "com.instagram.release.lockout.disable_back_press";
    private static final String PREF_SNOOZE_EXPIRATION = "snooze_expiration_lockout_manager";
    private static final String PREF_LOCKOUT_ACTIVE = "lockout_active";

    private static volatile boolean earlyInstalled;
    private static volatile boolean showHooked;
    private static volatile boolean checkHooked;
    private static volatile boolean waitingCache;

    // No-op the method that shows the popup - blocks all three internal paths:
    //   1. lockout_active pref = true  -> shows immediately
    //   2. snooze expired              -> shows via snooze dialog
    //   3. age threshold exceeded      -> shows force-update dialog
    private static final XC_MethodHook NO_OP_HOOK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            JitGuard.tick(param.method);
            if (FeatureFlags.removeBuildExpiredPopup) {
                param.setResult(null); // void return -> method becomes no-op
            }
        }
    };

    // Secondary defence: hook the snooze-expired boolean check.
    // Returns false so the snooze check keeps reporting "not expired".
    private static final XC_MethodHook FALSE_HOOK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            JitGuard.tick(param.method);
            if (FeatureFlags.removeBuildExpiredPopup) {
                param.setResult(false);
            }
        }
    };

    /**
     * Installed during {@code Application.attach}, before {@code InstagramMainActivity.onCreate}
     * runs Instagram's lockout check:
     * <ul>
     *   <li>Blocks the lockout {@code ModalActivity} launch directly at
     *       {@code Instrumentation.execStartActivity} (and finishes a restored one), which needs
     *       no DexKit and therefore covers cold launches before the background sweep runs.</li>
     *   <li>Hooks any cached {@code show-popup} / {@code snooze-check} methods right away (retrying
     *       on {@code callActivityOnCreate} if secondary dexes aren't loaded yet).</li>
     * </ul>
     */
    public static void installEarly(ClassLoader classLoader) {
        synchronized (BuildExpiredPopupHook.class) {
            if (!earlyInstalled) {
                earlyInstalled = true;
                try {
                    XposedBridge.hookAllMethods(Instrumentation.class, "execStartActivity", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            JitGuard.tick(param.method);
                            if (!FeatureFlags.removeBuildExpiredPopup) return;
                            if (param.method instanceof Method m) {
                                Class<?> ret = m.getReturnType();
                                if (ret.isPrimitive() && ret != void.class) return;
                            }
                            for (Object arg : param.args) {
                                if (arg instanceof Intent intent && isLockoutIntent(intent)) {
                                    ModuleLog.line(TAG + "blocked lockout modal launch");
                                    param.setResult(null);
                                    return;
                                }
                            }
                        }
                    });
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ early execStartActivity hook: " + t);
                }
                try {
                    XposedBridge.hookAllMethods(Instrumentation.class, "callActivityOnCreate", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            JitGuard.tick(param.method);
                            if (waitingCache && (!showHooked || !checkHooked)) {
                                hookFromCache(classLoader);
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            JitGuard.tick(param.method);
                            if (!FeatureFlags.removeBuildExpiredPopup) return;
                            if (param.args.length > 0 && param.args[0] instanceof Activity activity
                                    && isLockoutActivity(activity)) {
                                ModuleLog.line(TAG + "finishing restored lockout modal");
                                activity.finish();
                            }
                        }
                    });
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ early callActivityOnCreate hook: " + t);
                }
            }
        }
        if (DexKitCache.isCacheValid()) {
            hookFromCache(classLoader);
            if (!showHooked || !checkHooked) waitingCache = true;
        }
    }

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        if (showHooked && checkHooked) return;

        // ── Cache path ────────────────────────────────────────────────────────
        if (DexKitCache.isCacheValid()) {
            hookFromCache(classLoader);
            if (showHooked && checkHooked) {
                waitingCache = false;
                return;
            }
        }

        // ── DexKit path ───────────────────────────────────────────────────────
        try {
            if (!showHooked) {
                Method show = findShowPopupMethod(bridge, classLoader);
                if (show != null) {
                    DexKitCache.saveMethod(CACHE_SHOW, show);
                    hookShow(show, false);
                } else {
                    ModuleLog.line(TAG + "⚠️ show-popup method not found, falling back to boolean hook only");
                }
            }

            if (!checkHooked) {
                Method check = findSnoozeCheckMethod(bridge, classLoader);
                if (check != null) {
                    DexKitCache.saveMethod(CACHE_CHECK, check);
                    hookCheck(check, false);
                } else {
                    ModuleLog.line(TAG + "⚠️ snooze-check method not found");
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ install: " + t);
        } finally {
            waitingCache = false;
        }
    }

    private static synchronized void hookFromCache(ClassLoader classLoader) {
        if (!showHooked) {
            Method show = DexKitCache.loadMethod(CACHE_SHOW, classLoader);
            if (show != null) hookShow(show, true);
        }
        if (!checkHooked) {
            Method check = DexKitCache.loadMethod(CACHE_CHECK, classLoader);
            if (check != null) hookCheck(check, true);
        }
        if (showHooked && checkHooked) waitingCache = false;
    }

    private static synchronized void hookShow(Method method, boolean cached) {
        if (showHooked) return;
        XposedBridge.hookMethod(method, NO_OP_HOOK);
        showHooked = true;
        FeatureStatusTracker.setHooked("RemoveBuildExpiredPopup");
        ModuleLog.line(TAG + "✅ hooked show-popup" + (cached ? " (cached)" : "") + " → "
                + method.getDeclaringClass().getName() + "." + method.getName());
    }

    private static synchronized void hookCheck(Method method, boolean cached) {
        if (checkHooked) return;
        XposedBridge.hookMethod(method, FALSE_HOOK);
        checkHooked = true;
        FeatureStatusTracker.setHooked("RemoveBuildExpiredPopup");
        ModuleLog.line(TAG + "✅ hooked snooze-check" + (cached ? " (cached)" : "") + " → "
                + method.getDeclaringClass().getName() + "." + method.getName());
    }

    private static Method findShowPopupMethod(DexKitBridge bridge, ClassLoader classLoader) {
        // 459+: LockoutManager launches ModalActivity directly in void (Activity, boolean, boolean)
        // using the com.instagram.release.lockout.expired_build bundle extra.
        List<MethodData> modern = StringTables.findMethodUsingStrings(
                bridge,
                m -> m.returnType("void"),
                EXTRA_EXPIRED_BUILD);
        for (MethodData md : modern) {
            Method method = resolveInstanceMethod(md, classLoader);
            if (method == null) continue;
            Class<?>[] params = method.getParameterTypes();
            if (params.length >= 1 && isActivityParam(params[0])) return method;
        }

        // Legacy (<=455): LockoutManager checks "lockout_active" inline inside
        // void (FragmentActivity, CoroutineScope) and pushes the lockout fragment.
        List<MethodData> legacy = StringTables.findMethodUsingStrings(
                bridge,
                m -> m.returnType("void"),
                PREF_LOCKOUT_ACTIVE);
        for (MethodData md : legacy) {
            Method method = resolveInstanceMethod(md, classLoader);
            if (method == null) continue;
            Class<?>[] params = method.getParameterTypes();
            if (params.length >= 1 && isActivityParam(params[0])) return method;
        }
        return null;
    }

    private static Method findSnoozeCheckMethod(DexKitBridge bridge, ClassLoader classLoader) {
        // Exact match via StringTables: plain usingStrings() uses Contains and matched
        // "disabled_snooze_expiration_lockout_manager" instead of the real snooze-expired check.
        List<MethodData> checkMethods = StringTables.findMethodUsingStrings(
                bridge,
                m -> m.returnType("boolean").paramCount(0),
                PREF_SNOOZE_EXPIRATION);
        for (MethodData md : checkMethods) {
            Method method = resolveInstanceMethod(md, classLoader);
            if (method != null) return method;
        }
        return null;
    }

    private static Method resolveInstanceMethod(MethodData md, ClassLoader classLoader) {
        if (!md.isMethod()) return null;
        try {
            Method method = md.getMethodInstance(classLoader);
            return Modifier.isStatic(method.getModifiers()) ? null : method;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean isActivityParam(Class<?> param) {
        if (param == null) return false;
        if (Activity.class.isAssignableFrom(param)) return true;
        return param.getName().endsWith("Activity");
    }

    static boolean isLockoutActivity(Activity activity) {
        return activity != null
                && MODAL_ACTIVITY.equals(activity.getClass().getName())
                && isLockoutIntent(activity.getIntent());
    }

    static boolean isLockoutIntent(Intent intent) {
        if (intent == null) return false;
        try {
            ComponentName cn = intent.getComponent();
            if (cn == null || !MODAL_ACTIVITY.equals(cn.getClassName())) return false;
            String fragmentName = intent.getStringExtra("fragment_name");
            if (LOCKOUT_FRAGMENT.equals(fragmentName)) return true;
            Bundle args = intent.getBundleExtra("fragment_arguments");
            return args != null && (args.containsKey(EXTRA_EXPIRED_BUILD)
                    || args.containsKey(EXTRA_DISABLE_BACK_PRESS));
        } catch (Throwable ignored) {
            return false;
        }
    }
}
