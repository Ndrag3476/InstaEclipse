package ps.reso.instaeclipse.mods.ui;

import android.app.Activity;
import android.os.Build;

import ps.reso.instaeclipse.utils.feature.FeatureFlags;

/** Glass pop-up menus: small menus that open next to a button (switch {@code glassMenus}). */
public final class GlassMenuHook {
    private GlassMenuHook() {}

    static boolean on() { return FeatureFlags.glassMenus && Build.VERSION.SDK_INT >= 31; }

    /** Called on every resume of the main activity (UIHookManager.setupHooks) and on live toggle. */
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
    }
}
