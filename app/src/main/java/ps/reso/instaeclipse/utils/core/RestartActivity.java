package ps.reso.instaeclipse.utils.core;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import ps.reso.instaeclipse.utils.ipc.CompanionBridge;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Opens Instagram again after "Restart app" in Instagram's menu. Android doesn't let a closing app
 * come back to the front by itself, so Instagram starts this screen of the InstaEclipse app and
 * quits. The screen shows nothing: it waits until that Instagram is gone, then opens it.
 */
public class RestartActivity extends Activity {
    private static final String EXTRA_PACKAGE = "pkg", EXTRA_ALIVE = "alive";
    /** Instagram quits after this, when this screen has been shown. */
    private static final long QUIT_AFTER = 700;
    private static final long GIVE_UP = 5000;

    /** Kept for as long as Instagram lives: its end is how this screen knows Instagram is gone. */
    private static IBinder alive;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String pkg;
    private boolean opened;

    /** Runs inside Instagram. */
    public static void restartHost(Context context) {
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        String pkg = app.getPackageName();
        alive = new Binder();
        Bundle extras = new Bundle();
        extras.putString(EXTRA_PACKAGE, pkg);
        extras.putBinder(EXTRA_ALIVE, alive);
        long wait = QUIT_AFTER;
        try {
            context.startActivity(new Intent()
                    .setComponent(new ComponentName(CommonUtils.MY_PACKAGE_NAME, RestartActivity.class.getName()))
                    .putExtras(extras)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (RuntimeException e) {
            // The InstaEclipse app isn't there or is older: all that is left is opening itself.
            ModuleLog.line("(InstaEclipse) restart without the app: " + e);
            Intent launch = app.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) app.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            wait = 0;
        }
        ps.reso.instaeclipse.ota.Ota.restarting(app);
        new Handler(Looper.getMainLooper()).postDelayed(() -> Runtime.getRuntime().exit(0), wait);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Bundle extras = getIntent().getExtras();
        pkg = extras != null ? extras.getString(EXTRA_PACKAGE) : null;
        if (pkg == null || !(CommonUtils.SUPPORTED_PACKAGES.contains(pkg) || CompanionBridge.isTrustedHost(this, pkg))) {
            finish();
            return;
        }
        main.postDelayed(this::open, GIVE_UP);
        IBinder host = extras.getBinder(EXTRA_ALIVE);
        try {
            if (host == null) throw new android.os.DeadObjectException();
            host.linkToDeath(() -> main.postDelayed(this::open, 200), 0);
        } catch (android.os.RemoteException gone) {
            main.postDelayed(this::open, 200);
        }
    }

    private void open() {
        if (opened) return;
        opened = true;
        main.removeCallbacksAndMessages(null);
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) {
            try {
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            } catch (RuntimeException ignored) { /* removed in the meantime */ }
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
