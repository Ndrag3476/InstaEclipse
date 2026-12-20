package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.feature.FeatureSupport;

/**
 * Which settings the Instagram on this phone has nothing for, as told by InstaEclipse inside it.
 * Instagram sends the list with its settings and answers; the companion keeps it per Instagram
 * package. The list only counts for the exact Instagram version and module build it was made by,
 * so another Instagram version, an app update or an over-the-air update starts without grey rows
 * until Instagram has answered again.
 */
public final class SupportMemory {
    /** "Instagram version code|module version.update number|commit" of the sender. */
    public static final String EXTRA_BUILD = "ie_support_build";
    /** Comma-separated settings; absent while the hooks are still being installed. */
    public static final String EXTRA_UNSUPPORTED = "ie_unsupported";

    private SupportMemory() { }

    /** Inside Instagram: adds what is known so far to a message for the companion. */
    public static void describe(@NonNull Context instagram, @NonNull Bundle out) {
        long version = versionCode(instagram, instagram.getPackageName());
        if (version <= 0) return;
        out.putString(EXTRA_BUILD, build(version, BuildConfig.OTA_NUMBER));
        if (FeatureStatusTracker.isInstallFinished())
            out.putString(EXTRA_UNSUPPORTED, String.join(",", FeatureSupport.unsupported()));
    }

    /** In the companion: keeps what {@code pkg} said. True when that changed the list. */
    public static boolean remember(@NonNull Context companion, @Nullable String pkg, @Nullable Bundle message) {
        if (pkg == null || message == null || !CommonUtils.SUPPORTED_PACKAGES.contains(pkg)) return false;
        ps.reso.instaeclipse.utils.patcher.OutdatedCopies.remember(companion, pkg, message.getString(EXTRA_BUILD));
        SharedPreferences seen = seen(companion);
        String before = seen.getString(pkg, null);
        String after = merge(before, message.getString(EXTRA_BUILD), message.getString(EXTRA_UNSUPPORTED));
        if (java.util.Objects.equals(before, after)) return false;
        seen.edit().putString(pkg, after).commit();
        return true;
    }

    /** In the companion: settings to grey out for {@code pkg}; empty when nothing is known for sure. */
    @NonNull
    public static Set<String> unsupported(@NonNull Context companion, @Nullable String pkg) {
        if (pkg == null) return Collections.emptySet();
        return read(seen(companion).getString(pkg, null), versionCode(companion, pkg));
    }

    static String build(long instagram, int ota) {
        return instagram + "|" + BuildConfig.VERSION_CODE + "." + ota + "|" + BuildConfig.GIT_SHA;
    }

    /** Stored text is "build\nsettings"; null forgets it. */
    @Nullable
    static String merge(@Nullable String stored, @Nullable String build, @Nullable String settings) {
        if (build == null || build.indexOf('\n') >= 0) return stored;
        if (settings != null) return build + "\n" + String.join(",", FeatureSupport.parse(settings));
        // Still installing: the same build's list stays, anything older is outdated.
        return stored != null && stored.startsWith(build + "\n") ? stored : null;
    }

    @NonNull
    static Set<String> read(@Nullable String stored, long instagram) {
        int end = stored == null ? -1 : stored.indexOf('\n');
        if (end < 0 || instagram <= 0) return Collections.emptySet();
        String[] build = stored.substring(0, end).split("\\|", -1);
        if (build.length != 3 || !build[0].equals(String.valueOf(instagram))) return Collections.emptySet();
        boolean plain = build[1].equals(BuildConfig.VERSION_CODE + ".0");
        // An over-the-air update is its own commit; without one Instagram runs this very app.
        if (plain ? !build[2].equals(BuildConfig.GIT_SHA) : !build[1].startsWith(BuildConfig.VERSION_CODE + "."))
            return Collections.emptySet();
        return FeatureSupport.parse(stored.substring(end + 1));
    }

    private static long versionCode(Context ctx, String pkg) {
        try {
            return ctx.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Apart from the settings, so it is never synced, backed up or restored. */
    private static SharedPreferences seen(Context ctx) {
        return ctx.getSharedPreferences("instagram_support", Context.MODE_PRIVATE);
    }
}
