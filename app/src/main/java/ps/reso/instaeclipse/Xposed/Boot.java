package ps.reso.instaeclipse.Xposed;

import android.content.pm.ApplicationInfo;

import java.util.function.BiFunction;

import io.github.libxposed.api.XposedInterface;
import ps.reso.instaeclipse.ota.RemoteFramework;
import ps.reso.instaeclipse.xposedcompat.ModernBackend;
import ps.reso.instaeclipse.xposedcompat.XC_LoadPackage;
import ps.reso.instaeclipse.xposedcompat.XposedBridge;

/** Starts the module's hooks in Instagram: from the installed app, or from an over-the-air update. */
public final class Boot {
    private Boot() {}

    /** Found by name in an update, so this signature is a contract: see {@code Ota.LOADER}. */
    public static void startUpdate(BiFunction<String, Object[], Object> host, String process, String apk, String libDir,
            String pkg, ClassLoader loader, ApplicationInfo info, boolean first) {
        start(new RemoteFramework(host), process, apk, libDir, pkg, loader, info, first, true);
    }

    static void start(XposedInterface api, String process, String apk, String libDir,
            String pkg, ClassLoader loader, ApplicationInfo info, boolean first) {
        start(api, process, apk, libDir, pkg, loader, info, first, false);
    }

    /** {@code update}: {@code libDir} is the installed app's, which may hold another DexKit version. */
    private static void start(XposedInterface api, String process, String apk, String libDir,
            String pkg, ClassLoader loader, ApplicationInfo info, boolean first, boolean update) {
        XposedBridge.setBackend(new ModernBackend(api));
        // The compat bridge (used directly by many mods) reads its framework from its own
        // attach() registry; without this every compat hook throws "libxposed API is not attached".
        ps.reso.instaeclipse.compat.XposedBridge.attach(api);
        if (update) Module.setUpdatePaths(apk, libDir);
        else Module.setModulePaths(apk, libDir);
        XC_LoadPackage.LoadPackageParam p = new XC_LoadPackage.LoadPackageParam();
        p.packageName = pkg;
        p.processName = process;
        p.classLoader = loader;
        p.appInfo = info;
        p.isFirstApplication = first;
        new Module().handleLoadPackage(p);
    }
}
