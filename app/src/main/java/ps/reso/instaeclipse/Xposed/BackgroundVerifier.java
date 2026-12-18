package ps.reso.instaeclipse.Xposed;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;

/**
 * Keeps Android from checking all of Instagram's classes on a background thread while Instagram starts.
 *
 * Android does that only for code it has no compiled copy of, which is the case in a patched
 * Instagram: its classes come from the original APK unpacked in the cache folder. That thread can
 * reject a good class for good ("Verifier rejected class"), and then Instagram never opens. Without
 * it, each class is checked when it is first used. A normal install never gets here.
 *
 * Must run before Instagram's class loader is created.
 */
final class BackgroundVerifier {
    private static final String TAG = "InstaEclipse";

    private BackgroundVerifier() {}

    @android.annotation.SuppressLint("BlockedPrivateApi") // Open to us once the framework has loaded the module.
    static void turnOff(XposedInterface api) {
        if ("1".equals(Module.debugProp("debug.instaeclipse.keepverifier"))) return;
        try {
            Method start = Class.forName("dalvik.system.DexPathList")
                    .getDeclaredMethod("maybeRunBackgroundVerification", ClassLoader.class);
            api.hook(start).intercept(chain -> null);
            android.util.Log.i(TAG, "(InstaEclipse | Start): background class check off");
        } catch (NoSuchMethodException e) {
            // Android 9 and older have no such thread.
        } catch (Throwable t) {
            android.util.Log.w(TAG, "(InstaEclipse | Start): background class check stays on: " + t);
        }
    }
}
