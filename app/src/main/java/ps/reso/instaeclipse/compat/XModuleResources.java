package ps.reso.instaeclipse.compat;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;

/**
 * Loads the module's own resources inside the hooked app without the removed legacy resource-hook
 * API.
 *
 * <p>Uses only public API: {@link android.content.pm.PackageManager#getResourcesForApplication(ApplicationInfo)}
 * on the module's {@link ApplicationInfo}. That comes from the framework
 * ({@code XposedInterface.getModuleApplicationInfo()}, which carries split paths too), or else is
 * built from {@code apkPath}. This works even when the module package is not visible to the host
 * (Android 11+ package visibility).
 *
 * <p>The previous version called the hidden {@code AssetManager.addAssetPath} on
 * {@code Resources.getSystem()}'s shared AssetManager. That mutated global state for the whole host
 * process, leaked a new Resources object per call, and is blocked by hidden-API enforcement for
 * hosts targeting recent SDKs. The result is cached per APK path. Callers already catch failures
 * and fall back to a platform icon or label.
 */
public final class XModuleResources {
    private static final Object LOCK = new Object();
    private static String cachedPath;
    private static Resources cached;

    private final Resources resources;

    private XModuleResources(Resources resources) { this.resources = resources; }

    public static XModuleResources createInstance(String apkPath, Resources ignored) {
        synchronized (LOCK) {
            if (cached != null && cachedPath != null && cachedPath.equals(apkPath)) {
                return new XModuleResources(cached);
            }
        }
        Context ctx = AndroidAppHelper.currentApplication();
        if (ctx == null) throw new IllegalStateException("Host application not ready; cannot load module resources");
        try {
            Resources res = ctx.getPackageManager().getResourcesForApplication(moduleInfo(apkPath));
            synchronized (LOCK) { cachedPath = apkPath; cached = res; }
            return new XModuleResources(res);
        } catch (Throwable t) {
            throw new IllegalStateException("Unable to load module resources from " + apkPath, t);
        }
    }

    /**
     * Opens the module's resources once at startup. The open table keeps working when the module
     * is updated while Instagram runs (Android removes the old APK file, so a first load after the
     * update fails and the menu would come up blank).
     */
    public static void preload(String apkPath) {
        if (apkPath == null) return;
        new Thread(() -> {
            try {
                createInstance(apkPath, null);
            } catch (Throwable t) {
                ps.reso.instaeclipse.utils.log.ModuleLog.line("(InstaEclipse | Resources) preload failed: " + t);
            }
        }, "IE-ResPreload").start();
    }

    /** Whether the module's resources can be read (false after an update until Instagram restarts). */
    public static boolean available(String apkPath) {
        try {
            createInstance(apkPath, null);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Framework-provided module ApplicationInfo when it matches {@code apkPath}, else a minimal one. */
    static ApplicationInfo moduleInfo(String apkPath) {
        ApplicationInfo fromFramework = null;
        try { fromFramework = XposedBridge.framework().getModuleApplicationInfo(); } catch (Throwable ignored) {}
        if (fromFramework != null && (apkPath == null || apkPath.equals(fromFramework.sourceDir))) {
            return fromFramework;
        }
        if (apkPath == null) throw new IllegalStateException("Module APK path unknown");
        ApplicationInfo ai = new ApplicationInfo();
        ai.packageName = ps.reso.instaeclipse.utils.core.CommonUtils.MY_PACKAGE_NAME;
        ai.sourceDir = apkPath;
        ai.publicSourceDir = apkPath;
        return ai;
    }

    public Resources getResources() { return resources; }
    public AssetManager getAssets() { return resources.getAssets(); }
    public Drawable getDrawable(int id) { return resources.getDrawable(id); }
    public Drawable getDrawable(int id, android.content.res.Resources.Theme theme) { return resources.getDrawable(id, theme); }
    public String getString(int id) { return resources.getString(id); }
    public String getString(int id, Object... args) { return resources.getString(id, args); }
}
