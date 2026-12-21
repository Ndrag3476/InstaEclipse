package ps.reso.instaeclipse.ui.analyzer;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.misc.OwnUpdate;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * The Analyzer screen's Update and Quick check: opens Instagram and asks the module there to go to
 * your profile and run the update on screen (OwnUpdate). The ask is sent a few times, since a
 * closed Instagram only listens once it has started; Instagram runs each ask once.
 */
final class AnalyzerUpdate {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AnalyzerUpdate() {}

    /** {@code account}: the id the update is for (Instagram refuses when it is on another one), or null. */
    static boolean ask(Activity a, String account, String kind) {
        String pkg = CommonUtils.activeInstagramPackage(a);
        if (pkg == null) return false;
        // Instagram goes to your profile itself (profile tab, then Followers): links into a
        // patched or cloned Instagram don't always open the profile
        Intent view = a.getPackageManager().getLaunchIntentForPackage(pkg);
        if (view == null) return false;
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            a.startActivity(view);
        } catch (Throwable t) {
            return false;
        }
        Ui.toast(a, R.string.an_update_opening);
        String id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 46656), 36);
        Intent askIntent = new Intent(OwnUpdate.ACTION).setPackage(pkg).putExtra("kind", kind).putExtra("id", id);
        if (account != null) askIntent.putExtra("account", account);
        android.content.Context app = a.getApplicationContext();
        for (long delay : new long[]{0, 2000, 5000, 9000})
            MAIN.postDelayed(() -> CommonUtils.broadcastToInstagram(app, askIntent), delay);
        return true;
    }
}
