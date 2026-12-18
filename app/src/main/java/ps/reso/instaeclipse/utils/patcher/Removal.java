package ps.reso.instaeclipse.utils.patcher;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

/**
 * Waits for a removal the user just confirmed. Android closes its question before the app is gone,
 * and a big Instagram takes a few seconds. If they said no, the wait simply runs out.
 */
public final class Removal {
    private static final int STEP_MS = 500, TRIES = 40;

    private Removal() { }

    public static void await(Activity screen, String pkg, Runnable gone) {
        look(screen, pkg, gone, new Handler(Looper.getMainLooper()), TRIES);
    }

    private static void look(Activity screen, String pkg, Runnable gone, Handler main, int left) {
        if (screen.isFinishing() || screen.isDestroyed()) return;
        try {
            screen.getPackageManager().getPackageInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            gone.run();
            return;
        }
        if (left > 0) main.postDelayed(() -> look(screen, pkg, gone, main, left - 1), STEP_MS);
    }
}
