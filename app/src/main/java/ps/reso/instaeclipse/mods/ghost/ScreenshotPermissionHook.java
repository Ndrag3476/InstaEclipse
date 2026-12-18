package ps.reso.instaeclipse.mods.ghost;

import android.app.Activity;
import android.app.Dialog;
import android.os.Bundle;
import android.view.Window;
import android.view.WindowManager;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Strips FLAG_SECURE from every Window.setFlags / Window.addFlags call so the
 * user can take screenshots even when Instagram would normally block them.
 *
 * Instagram sets FLAG_SECURE on several windows (DM threads, stories, reels)
 * which causes the system to show "App doesn't allow screenshots" and renders
 * secure surfaces black on virtual-display mirrors. We intercept both entry
 * points before the flag reaches the WindowManager, and also strip it from
 * live window attributes after Activity/Dialog creation (windows whose secure
 * flag comes from their initial LayoutParams never pass through setFlags).
 */
public class ScreenshotPermissionHook {

    public void install(ClassLoader classLoader) {
        try {
            // Hook Window.setFlags(int flags, int mask)
            XposedHelpers.findAndHookMethod(Window.class, "setFlags",
                    int.class, int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.allowScreenshots) return;
                            param.args[0] = (int) param.args[0] & ~WindowManager.LayoutParams.FLAG_SECURE;
                            param.args[1] = (int) param.args[1] & ~WindowManager.LayoutParams.FLAG_SECURE;
                        }
                    });

            // Hook Window.addFlags(int flags)
            XposedHelpers.findAndHookMethod(Window.class, "addFlags",
                    int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.allowScreenshots) return;
                            param.args[0] = (int) param.args[0] & ~WindowManager.LayoutParams.FLAG_SECURE;
                        }
                    });

            // Windows created with FLAG_SECURE in their initial LayoutParams
            // (DM threads, message-action popups) never pass through
            // setFlags/addFlags - strip it from the live attributes instead so
            // screencap / virtual-display mirrors stop rendering them black.
            XposedHelpers.findAndHookMethod(Activity.class, "onPostCreate",
                    Bundle.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.allowScreenshots) return;
                            if (param.thisObject instanceof Activity act) stripSecure(act.getWindow());
                        }
                    });
            XposedHelpers.findAndHookMethod(Dialog.class, "onCreate",
                    Bundle.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.allowScreenshots) return;
                            if (param.thisObject instanceof Dialog d) stripSecure(d.getWindow());
                        }
                    });

            // DM thread surfaces can additionally be marked secure at the SurfaceHolder
            // level (separate from the window flag): on non-secure virtual displays those
            // layers composite black even with FLAG_SECURE stripped. Force it off.
            try {
                Class<?> holderImpl = XposedHelpers.findClassIfExists(
                        "android.view.SurfaceHolderImpl", ClassLoader.getSystemClassLoader());
                if (holderImpl != null) {
                    XposedHelpers.findAndHookMethod(holderImpl, "setSecure", boolean.class,
                            new XC_MethodHook() {
                                @Override
                                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                                    if (!FeatureFlags.allowScreenshots) return;
                                    param.args[0] = false;
                                }
                            });
                    ModuleLog.line("(InstaEclipse | ScreenshotPermission): SurfaceHolder.setSecure forced off");
                }
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | ScreenshotPermission): setSecure hook: " + t.getMessage());
            }

            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ✅ Hooked Window.setFlags + addFlags");
            FeatureStatusTracker.setHooked("AllowScreenshots");

        } catch (Throwable e) {
            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ❌ " + e.getMessage());
        }
    }

    private static void stripSecure(Window window) {
        if (window == null) return;
        WindowManager.LayoutParams attrs = window.getAttributes();
        if (attrs == null || (attrs.flags & WindowManager.LayoutParams.FLAG_SECURE) == 0) return;
        attrs.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
        window.setAttributes(attrs);
    }
}
