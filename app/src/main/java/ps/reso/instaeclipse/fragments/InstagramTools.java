package ps.reso.instaeclipse.fragments;

import android.content.Context;
import android.content.pm.PackageManager;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.crash.CrashReportProvider;
import ps.reso.instaeclipse.utils.ipc.CompanionBridge;
import ps.reso.instaeclipse.utils.ipc.HostCommands;
import ps.reso.instaeclipse.utils.toast.IeToast;

/** The app's Instagram tools (restart, clear DexKit cache, save crash reports), with their messages. */
final class InstagramTools {

    private InstagramTools() {}

    /** Installed supported packages; with {@code trustedOnly}, only signer-trusted hosts. */
    static List<String> installedTargets(Context ctx, boolean trustedOnly) {
        PackageManager pm = ctx.getPackageManager();
        List<String> out = new ArrayList<>();
        for (String pkg : CommonUtils.SUPPORTED_PACKAGES) {
            try {
                pm.getPackageInfo(pkg, 0);
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            if (!trustedOnly || CompanionBridge.isTrustedHost(ctx, pkg)) out.add(pkg);
        }
        return out;
    }

    static void restart(Context ctx, String pkg, @Nullable Runnable onDone) {
        Context app = ctx.getApplicationContext();
        HostCommands.restart(app, pkg, false, outcome -> {
            if (onDone != null) onDone.run();
            toast(app, app.getString(outcome == HostCommands.Outcome.RESTARTED
                    ? R.string.igtool_restart_done : R.string.igtool_restart_opened));
        });
    }

    static void clearDexKitCache(Context ctx) {
        Context app = ctx.getApplicationContext();
        String pkg = active(app);
        if (pkg == null) return;
        HostCommands.restart(app, pkg, true, outcome -> toast(app, app.getString(
                outcome == HostCommands.Outcome.RESTARTED ? R.string.igtool_dexkit_done : R.string.igtool_dexkit_not_running)));
    }

    static void saveCrashReports(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (!CrashReportProvider.isEnabled(app)) {
            toast(app, app.getString(R.string.igtool_crashes_off));
            return;
        }
        String pkg = active(app);
        if (pkg == null) return;
        HostCommands.flushCrashes(app, pkg, saved -> toast(app, saved < 0 ? app.getString(R.string.igtool_crashes_not_running)
                : saved == 0 ? app.getString(R.string.igtool_crashes_none)
                : app.getResources().getQuantityString(R.plurals.igtool_crashes_saved, saved, saved)));
    }

    /** The Instagram picked on Home, when it is installed; else says there is none. */
    @Nullable
    private static String active(Context app) {
        String pkg = CommonUtils.activeInstagramPackage(app);
        if (pkg != null && installedTargets(app, false).contains(pkg)) return pkg;
        List<String> any = installedTargets(app, false);
        if (!any.isEmpty()) return any.get(0);
        toast(app, app.getString(R.string.igtool_no_instagram));
        return null;
    }

    private static void toast(Context ctx, String msg) {
        IeToast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
    }
}
