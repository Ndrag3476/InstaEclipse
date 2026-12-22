package ps.reso.instaeclipse.mods.ghost;

import android.app.Activity;
import android.app.Dialog;
import android.os.Build;
import android.os.Bundle;
import android.view.Window;
import android.view.WindowManager;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.mods.media.InstantViewerHook;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Strips FLAG_SECURE from every Window.setFlags / Window.addFlags call so the
 * user can take screenshots and record the screen even when Instagram would normally block them,
 * and suppresses Android 14+ screen-capture callbacks and Android 15+ screen-recording callbacks
 * when either Allow screenshots or Bypass screenshot detection is enabled.
 */
public class ScreenshotPermissionHook {

    /** Consumers whose addScreenRecordingCallback registration was suppressed. */
    private static final Set<Object> SUPPRESSED_RECORDING =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Original Consumer -> guarded wrapper Consumer for callbacks registered while off. */
    private static final Map<Object, Object> WRAPPED_RECORDING =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** Callbacks whose Android 14+ registerScreenCaptureCallback was suppressed. */
    private static final Set<Object> SUPPRESSED_CAPTURE =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Original ScreenCaptureCallback -> guarded wrapper for callbacks registered while off. */
    private static final Map<Object, Object> WRAPPED_CAPTURE =
            Collections.synchronizedMap(new WeakHashMap<>());

    static boolean shouldBlockCaptureCallbacks() {
        return FeatureFlags.allowScreenshots || FeatureFlags.isGhostScreenshot;
    }

    /** Same, while the event fires: also quiet when only screenshots in Instants are allowed. */
    private static boolean dropsCaptureEvents() {
        return shouldBlockCaptureCallbacks() || InstantViewerHook.allowsScreenshots();
    }

    public void install(ClassLoader classLoader) {
        try {
            // Hook Window.setFlags(int flags, int mask)
            XposedHelpers.findAndHookMethod(Window.class, "setFlags",
                    int.class, int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.allowScreenshots && !InstantViewerHook.allowsScreenshots(param.thisObject)) return;
                            param.args[0] = (int) param.args[0] & ~WindowManager.LayoutParams.FLAG_SECURE;
                            param.args[1] = (int) param.args[1] & ~WindowManager.LayoutParams.FLAG_SECURE;
                        }
                    });

            // Hook Window.addFlags(int flags)
            XposedHelpers.findAndHookMethod(Window.class, "addFlags",
                    int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.allowScreenshots && !InstantViewerHook.allowsScreenshots(param.thisObject)) return;
                            param.args[0] = (int) param.args[0] & ~WindowManager.LayoutParams.FLAG_SECURE;
                        }
                    });

            // Every window reaches the window manager through addView / updateViewLayout,
            // whatever set FLAG_SECURE on its LayoutParams (setAttributes, a popup's own
            // params, a window made before this hook): strip it there too.
            try {
                Class<?> wmImpl = XposedHelpers.findClassIfExists(
                        "android.view.WindowManagerImpl", ClassLoader.getSystemClassLoader());
                if (wmImpl != null) {
                    XC_MethodHook stripParams = new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.allowScreenshots) return;
                            if (param.args[1] instanceof WindowManager.LayoutParams lp)
                                lp.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                        }
                    };
                    XposedHelpers.findAndHookMethod(wmImpl, "addView",
                            android.view.View.class, android.view.ViewGroup.LayoutParams.class, stripParams);
                    XposedHelpers.findAndHookMethod(wmImpl, "updateViewLayout",
                            android.view.View.class, android.view.ViewGroup.LayoutParams.class, stripParams);
                }
                XposedHelpers.findAndHookMethod(Window.class, "setAttributes",
                        WindowManager.LayoutParams.class, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                                if (!FeatureFlags.allowScreenshots && !InstantViewerHook.allowsScreenshots(param.thisObject)) return;
                                if (param.args[0] instanceof WindowManager.LayoutParams lp)
                                    lp.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                            }
                        });
                ModuleLog.line("(InstaEclipse | ScreenshotPermission): ✅ Hooked addView / updateViewLayout / setAttributes");
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | ScreenshotPermission): window params hook: " + t.getMessage());
            }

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
                XposedHelpers.findAndHookMethod(android.view.SurfaceView.class, "setSecure", boolean.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                                if (!FeatureFlags.allowScreenshots) return;
                                param.args[0] = false;
                            }
                        });
                ModuleLog.line("(InstaEclipse | ScreenshotPermission): SurfaceView.setSecure forced off");
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | ScreenshotPermission): SurfaceView.setSecure hook: " + t.getMessage());
            }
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

            installScreenCaptureCallbackBlock();
            installScreenRecordingCallbackBlock();

            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ✅ Hooked Window.setFlags + addFlags");
            FeatureStatusTracker.setHooked("AllowScreenshots");

        } catch (Throwable e) {
            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ❌ " + e.getMessage());
        }
    }

    /** Android 14+ (API 34+): block Activity.registerScreenCaptureCallback notifications. */
    private static void installScreenCaptureCallbackBlock() {
        if (Build.VERSION.SDK_INT < 34) return;
        try {
            Class<?> cbClass = XposedHelpers.findClassIfExists(
                    "android.app.Activity$ScreenCaptureCallback", ClassLoader.getSystemClassLoader());
            if (cbClass == null) return;

            XposedHelpers.findAndHookMethod(Activity.class, "registerScreenCaptureCallback",
                    Executor.class, cbClass, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            Object cb = param.args[1];
                            if (cb == null) return;
                            if (shouldBlockCaptureCallbacks()) {
                                SUPPRESSED_CAPTURE.add(cb);
                                param.setResult(null);
                                return;
                            }
                            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                                    cbClass.getClassLoader(),
                                    new Class<?>[]{cbClass},
                                    (p, m, args) -> {
                                        if ("onScreenCaptured".equals(m.getName()) && dropsCaptureEvents()) {
                                            return null;
                                        }
                                        return m.invoke(cb, args);
                                    });
                            WRAPPED_CAPTURE.put(cb, proxy);
                            param.args[1] = proxy;
                        }
                    });

            XposedHelpers.findAndHookMethod(Activity.class, "unregisterScreenCaptureCallback",
                    cbClass, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            Object cb = param.args[0];
                            if (cb == null) return;
                            if (SUPPRESSED_CAPTURE.remove(cb)) {
                                param.setResult(null);
                                return;
                            }
                            Object wrapped = WRAPPED_CAPTURE.remove(cb);
                            if (wrapped != null) param.args[0] = wrapped;
                        }
                    });
            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ✅ Hooked Activity.registerScreenCaptureCallback (API 34+)");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ⚠️ ScreenCaptureCallback hook: " + t.getMessage());
        }
    }

    /** Android 15+ (API 35+): block WindowManager.addScreenRecordingCallback notifications. */
    @SuppressWarnings("unchecked")
    private static void installScreenRecordingCallbackBlock() {
        if (Build.VERSION.SDK_INT < 35) return;
        try {
            Class<?> wmImpl = XposedHelpers.findClassIfExists(
                    "android.view.WindowManagerImpl", ClassLoader.getSystemClassLoader());
            if (wmImpl == null) return;

            XposedHelpers.findAndHookMethod(wmImpl, "addScreenRecordingCallback",
                    Executor.class, Consumer.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            Object consumer = param.args[1];
                            if (consumer == null) return;
                            if (shouldBlockCaptureCallbacks()) {
                                SUPPRESSED_RECORDING.add(consumer);
                                // WindowManager.SCREEN_RECORDING_STATE_NOT_VISIBLE == 0
                                param.setResult(0);
                                return;
                            }
                            Consumer<Integer> original = (Consumer<Integer>) consumer;
                            Consumer<Integer> guarded = state -> {
                                if (dropsCaptureEvents()) return;
                                original.accept(state);
                            };
                            WRAPPED_RECORDING.put(original, guarded);
                            param.args[1] = guarded;
                        }
                    });

            XposedHelpers.findAndHookMethod(wmImpl, "removeScreenRecordingCallback",
                    Consumer.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            Object consumer = param.args[0];
                            if (consumer == null) return;
                            if (SUPPRESSED_RECORDING.remove(consumer)) {
                                param.setResult(null);
                                return;
                            }
                            Object wrapped = WRAPPED_RECORDING.remove(consumer);
                            if (wrapped != null) param.args[0] = wrapped;
                        }
                    });
            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ✅ Hooked WindowManagerImpl.addScreenRecordingCallback (API 35+)");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ScreenshotPermission): ⚠️ ScreenRecordingCallback hook: " + t.getMessage());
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
