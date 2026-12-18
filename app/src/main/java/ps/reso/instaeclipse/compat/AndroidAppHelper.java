package ps.reso.instaeclipse.compat;

import android.app.Application;

/**
 * Delegates to {@link ps.reso.instaeclipse.xposedcompat.AndroidAppHelper}, which is
 * set by Legacy Module in Application.attach.before.
 */
public final class AndroidAppHelper {
    private AndroidAppHelper() {}

    public static Application currentApplication() {
        return ps.reso.instaeclipse.xposedcompat.AndroidAppHelper.currentApplication();
    }
}
