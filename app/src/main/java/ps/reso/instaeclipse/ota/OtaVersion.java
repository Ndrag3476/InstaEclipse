package ps.reso.instaeclipse.ota;

import android.content.Context;
import android.content.pm.PackageInfo;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.compat.XposedBridge;

/**
 * How versions are written: the installed app is the base ("1.0.0"), an over-the-air update adds its
 * own number ("1.0.0 · OTA 1").
 */
public final class OtaVersion {
    private static volatile String base;

    private OtaVersion() {}

    /** "OTA 1", or "" for the installed app's own code. */
    public static String name(int number) { return number > 0 ? "OTA " + number : ""; }

    public static String join(String base, int number) { return number > 0 ? base + " · " + name(number) : base; }

    /** The version running in this process. */
    public static String running(Context context) { return join(build(base(context)), BuildConfig.OTA_NUMBER); }

    /** Test builds share one version name, so those also show which build it is. */
    public static String build(String version) { return BuildConfig.VERBOSE_LOG ? version + " · " + BuildConfig.GIT_SHA : version; }

    /** The installed app's version. An update may have been built from newer code than that. */
    public static String base(Context context) {
        if (BuildConfig.OTA_NUMBER == 0) return BuildConfig.VERSION_NAME;
        String b = base;
        if (b != null) return b;
        b = BuildConfig.VERSION_NAME;
        try {
            PackageInfo pi = context.getPackageManager().getPackageArchiveInfo(
                    XposedBridge.framework().getModuleApplicationInfo().sourceDir, 0);
            if (pi != null && pi.versionName != null) b = pi.versionName;
        } catch (Throwable ignored) { }
        return base = b;
    }
}
