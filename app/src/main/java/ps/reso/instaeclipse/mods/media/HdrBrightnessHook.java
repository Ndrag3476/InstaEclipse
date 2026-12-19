package ps.reso.instaeclipse.mods.media;

import android.content.pm.ActivityInfo;
import android.os.Build;
import android.view.Window;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Normal brightness for HDR: Instagram asks its windows for HDR colour mode (and an HDR headroom
 * on Android 15) to show HDR photos and videos brighter than the rest of the screen. This turns
 * that request into the normal colour mode, so the screen stays at the brightness you set.
 * Android's own API, so nothing depends on Instagram's code.
 */
public final class HdrBrightnessHook {
    static final String KEY = "normal_hdr_brightness";
    private static final String TAG = "(InstaEclipse | HdrBrightness): ";

    public void install() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return; // no HDR colour mode before 8.0
        try {
            XposedBridge.hookMethod(Window.class.getMethod("setColorMode", int.class), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!FeatureCatalog.on(KEY)) return;
                    Object mode = param.args[0];
                    if (mode instanceof Integer && (Integer) mode == ActivityInfo.COLOR_MODE_HDR) {
                        param.args[0] = ActivityInfo.COLOR_MODE_DEFAULT;
                        ModuleLog.line(TAG + "kept the window at normal brightness");
                    }
                }
            });
            if (Build.VERSION.SDK_INT >= 35) {
                XposedBridge.hookMethod(Window.class.getMethod("setDesiredHdrHeadroom", float.class), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (FeatureCatalog.on(KEY)) param.args[0] = 1.0f; // no headroom above normal white
                    }
                });
            }
            if (Build.VERSION.SDK_INT >= 34) {
                // Surfaces drawn brighter than white (HDR video and photo layers).
                Class<?> tx = android.view.SurfaceControl.Transaction.class;
                XposedBridge.hookMethod(tx.getMethod("setExtendedRangeBrightness",
                        android.view.SurfaceControl.class, float.class, float.class), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!FeatureCatalog.on(KEY)) return;
                        param.args[1] = 1.0f;
                        param.args[2] = 1.0f;
                    }
                });
                if (Build.VERSION.SDK_INT >= 35) {
                    XposedBridge.hookMethod(tx.getMethod("setDesiredHdrHeadroom",
                            android.view.SurfaceControl.class, float.class), new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (FeatureCatalog.on(KEY)) param.args[1] = 1.0f;
                        }
                    });
                }
            }
            FeatureStatusTracker.setHooked("HdrBrightness");
            ModuleLog.line(TAG + "✅ ready");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ install – " + t);
        }
    }
}
