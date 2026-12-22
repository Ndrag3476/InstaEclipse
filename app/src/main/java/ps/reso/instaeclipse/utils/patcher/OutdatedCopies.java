package ps.reso.instaeclipse.utils.patcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.ipc.CloneTrust;

/**
 * Patched Instagrams that carry an older InstaEclipse than this app. Companion process only.
 *
 * <p>Every Instagram says which InstaEclipse runs in it ({@code SupportMemory.EXTRA_BUILD}:
 * "Instagram version|module version.update number|commit"). That is kept here with the copy's
 * install time, so a copy patched again since is not judged by what its old install said. A copy
 * that never said anything is older when this app was installed after it.
 *
 * <p>Only copies patched with this phone's key or the shared key count: InstaEclipse is built into
 * those. With a root framework the module comes from this app, so it is never older for long.
 */
public final class OutdatedCopies {
    /** Reply of the settings push: true when the copy that pushed should be patched again. */
    public static final String RESULT_REPATCH = "repatch";
    private static final String PREFS = "instagram_builds";

    private OutdatedCopies() { }

    /** {@code pkg} said it runs {@code build}. */
    public static void remember(@NonNull Context ctx, @NonNull String pkg, @Nullable String build) {
        if (build == null || build.indexOf('\n') >= 0) return;
        long installed = installTime(ctx.getPackageManager(), pkg);
        if (installed <= 0) return;
        String value = build + "\n" + installed;
        SharedPreferences p = prefs(ctx);
        if (!value.equals(p.getString(pkg, null))) p.edit().putString(pkg, value).apply();
    }

    /** True when {@code pkg} is a patched copy with an older InstaEclipse inside. */
    @WorkerThread
    public static boolean outdated(@NonNull Context ctx, @NonNull String pkg) {
        if (!CommonUtils.SUPPORTED_PACKAGES.contains(pkg)) return false;
        if (!CloneTrust.hasOwnKey(ctx, pkg) && !CloneTrust.hasSharedKey(ctx, pkg)) return false;
        PackageManager pm = ctx.getPackageManager();
        long copy = installTime(pm, pkg);
        long self = installTime(pm, ctx.getPackageName());
        if (copy <= 0 || self <= 0) return false;
        return older(reported(ctx, pkg, copy), self > copy);
    }

    /** Every installed copy that {@link #outdated} says should be patched again. */
    @WorkerThread
    @NonNull
    public static List<String> find(@NonNull Context ctx) {
        List<String> out = new ArrayList<>();
        for (String pkg : CommonUtils.SUPPORTED_PACKAGES) if (outdated(ctx, pkg)) out.add(pkg);
        return out;
    }

    /** Installed copies InstaEclipse is built into, outdated or not. */
    @WorkerThread
    @NonNull
    public static List<String> patched(@NonNull Context ctx) {
        List<String> out = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        for (String pkg : CommonUtils.SUPPORTED_PACKAGES) {
            if (installTime(pm, pkg) <= 0) continue;
            if (CloneTrust.hasOwnKey(ctx, pkg) || CloneTrust.hasSharedKey(ctx, pkg)) out.add(pkg);
        }
        return out;
    }

    /** What the installed {@code pkg} said, or null when it hasn't since it was last installed. */
    @Nullable
    static String reported(Context ctx, String pkg, long installed) {
        String stored = prefs(ctx).getString(pkg, null);
        int end = stored == null ? -1 : stored.lastIndexOf('\n');
        if (end < 0 || !stored.substring(end + 1).equals(String.valueOf(installed))) return null;
        return stored.substring(0, end);
    }

    static boolean older(@Nullable String build, boolean appInstalledLater) {
        return older(build, appInstalledLater, BuildConfig.VERSION_CODE, BuildConfig.GIT_SHA,
                ps.reso.instaeclipse.ota.Ota.testBuild());
    }

    static boolean older(@Nullable String build, boolean appInstalledLater, int versionCode, String commit) {
        return older(build, appInstalledLater, versionCode, commit, false);
    }

    /**
     * @param build             what the copy said, null when nothing is known
     * @param appInstalledLater this app was installed after the copy
     * @param testBuild         this app is a test build ({@code Ota.testBuild})
     */
    static boolean older(@Nullable String build, boolean appInstalledLater, int versionCode, String commit,
            boolean testBuild) {
        String[] part = build == null ? null : build.split("\\|", -1);
        if (part == null || part.length != 3) return appInstalledLater;
        if (testBuild) {
            // A copy patched with a test build runs that build, never an update. One running an update
            // or another commit was patched before this test build: its fixes only get in by patching
            // again, whatever the version numbers say (every test build is 1.0.0).
            if (part[2].equals(commit) && part[1].matches("\\d+(\\.0)?")) return false;
            return appInstalledLater || isUpdate(part[1]);
        }
        int dot = part[1].indexOf('.');
        long version;
        int ota;
        try {
            version = Long.parseLong(dot < 0 ? part[1] : part[1].substring(0, dot));
            ota = dot < 0 ? 0 : Integer.parseInt(part[1].substring(dot + 1));
        } catch (NumberFormatException e) {
            return appInstalledLater;
        }
        if (version != versionCode) return version < versionCode;
        // An over-the-air update is newer code than the app it came with.
        if (ota > 0) return false;
        // The very build this app is: never older.
        if (part[2].equals(commit)) return false;
        // Test builds share a version number: another commit is older only when this app came later.
        return appInstalledLater;
    }

    private static boolean isUpdate(String version) {
        int dot = version.indexOf('.');
        return dot >= 0 && !version.substring(dot + 1).matches("0*");
    }

    private static long installTime(PackageManager pm, String pkg) {
        try {
            return pm.getPackageInfo(pkg, 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return 0;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
