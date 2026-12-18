package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.ota.OtaVersion;

/** The companion's copy of the settings, written the way the hooked Instagram expects to read it. */
public final class CompanionPrefs {
    private static final String NAME = "instaeclipse_cache";
    /** The Instagram picked on Home when several are installed. */
    public static final String CHOSEN_INSTAGRAM = "homeChosenInstagramPackage";

    private CompanionPrefs() { }

    public static SharedPreferences get(@NonNull Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    /**
     * Saves a switch and tells a running Instagram. Written to disk at once and left readable, so
     * an Instagram that starts later finds it too.
     */
    public static void setFeature(@NonNull Context ctx, @NonNull String key, boolean on) {
        SharedPreferences prefs = get(ctx);
        SharedPreferences.Editor edit = prefs.edit().putBoolean(key, on);
        // Turning Reels back on also clears "except in DMs", as in the Features tab.
        boolean cascade = !on && "disableReels".equals(key) && prefs.getBoolean("disableReelsExceptDM", false);
        if (cascade) edit.putBoolean("disableReelsExceptDM", false);
        edit.commit();
        makeReadable(ctx);
        send(ctx, key, on);
        if (cascade) send(ctx, "disableReelsExceptDM", false);
    }

    private static void send(Context ctx, String key, boolean on) {
        CommonUtils.broadcastToInstagram(ctx, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF")
                .putExtra("key", key).putExtra("value", on));
    }

    public static void makeReadable(@NonNull Context ctx) {
        try {
            //noinspection ResultOfMethodCallIgnored
            new java.io.File(ctx.getApplicationInfo().dataDir, "shared_prefs/" + NAME + ".xml")
                    .setReadable(true, false);
        } catch (SecurityException ignored) { }
    }

    /** Remembers which over-the-air update Instagram said it runs, and what that was tested with; kept apart from the settings. */
    public static void setOta(@NonNull Context ctx, int number, @Nullable String tested) {
        seen(ctx).edit().putInt("ota", number).putString("tested", tested).putInt("app", BuildConfig.VERSION_CODE).apply();
        loadTested(ctx);
    }

    /** Lets {@link IgCompat} know the Instagram versions an update added, so they don't show as untested. */
    public static void loadTested(@NonNull Context ctx) {
        SharedPreferences p = seen(ctx);
        boolean update = p.getInt("app", 0) == BuildConfig.VERSION_CODE && p.getInt("ota", 0) > 0;
        IgCompat.setFromUpdate(update ? p.getString("tested", null) : null);
    }

    /** Goes up with every app version and every over-the-air update on top of it. */
    static long build(@NonNull Context ctx) {
        SharedPreferences p = seen(ctx);
        return BuildConfig.VERSION_CODE * 100_000L + (p.getInt("app", 0) == BuildConfig.VERSION_CODE ? p.getInt("ota", 0) : 0);
    }

    /** "1.0.0", or "1.0.0 · OTA 1" when Instagram last ran that update on top of this app version. */
    public static String version(@NonNull Context ctx) {
        SharedPreferences p = seen(ctx);
        int number = p.getInt("app", 0) == BuildConfig.VERSION_CODE ? p.getInt("ota", 0) : 0;
        return OtaVersion.join(OtaVersion.build(BuildConfig.VERSION_NAME), number);
    }

    /** The Instagram version that {@link #version} was tested with: the update's own answer while one runs. */
    public static String testedWith(@NonNull Context ctx) {
        SharedPreferences p = seen(ctx);
        String list = p.getInt("app", 0) == BuildConfig.VERSION_CODE && p.getInt("ota", 0) > 0 ? p.getString("tested", null) : null;
        String first = list == null ? "" : list.split(",", 2)[0];
        return first.matches("\\d+(\\.\\d+){1,6}") ? first : ExportBrand.TARGET_INSTAGRAM;
    }

    private static SharedPreferences seen(Context ctx) {
        return ctx.getSharedPreferences("ota_seen", Context.MODE_PRIVATE);
    }

    /** The chosen download folder in short form, or the normal one. */
    public static String downloadFolder(@NonNull Context ctx) {
        String path = get(ctx).getString("downloaderCustomPath", "");
        if (path == null || path.isEmpty()) return "Download/InstaEclipse";
        String internal = "/storage/emulated/0/";
        return path.startsWith(internal) && path.length() > internal.length()
                ? path.substring(internal.length()) : path;
    }
}
