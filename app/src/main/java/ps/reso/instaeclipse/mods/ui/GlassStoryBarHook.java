package ps.reso.instaeclipse.mods.ui;

import android.app.Activity;
import android.os.Build;

import ps.reso.instaeclipse.utils.feature.FeatureFlags;

/** Glass story reply bar: the reply pill and buttons under a story (switch {@code glassStoryBar}). */
public final class GlassStoryBarHook {
    private GlassStoryBarHook() {}

    static boolean on() { return FeatureFlags.glassStoryBar && Build.VERSION.SDK_INT >= 31; }

    /** Called on every resume of the main activity (UIHookManager.setupHooks) and on live toggle. */
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
    }
}
