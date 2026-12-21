package ps.reso.instaeclipse.utils.i18n;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Loads string resources from the InstaEclipse module APK while running inside
 * the host app (Instagram) process.
 *
 * createPackageContext already inherits the device's current locale/configuration,
 * so Android's resource system automatically picks the correct values-xx folder.
 * No manual locale override needed. Some frameworks (Vector v2.2) hide the module
 * package from the host, so createPackageContext throws; then the module APK is
 * opened directly (XModuleResources on Module.moduleSourceDir) with the host's
 * configuration, which keeps the same locale selection.
 *
 * Safety net for a mismatched resource table (plan v3 §6.1): after opening the
 * module APK we check that the table's name→id mapping agrees with the ids this
 * build was compiled against. If it does not - a loader hands us a different or
 * stale module APK than the one our dex came from - every lookup is re-resolved
 * by resource NAME via getIdentifier, which is stable across builds even when the
 * numeric ids shifted. A wrong-table condition logs one loud line so it is visible
 * from a single logcat read instead of surfacing as mismatched UI text.
 */
public final class I18n {

    private static volatile Resources apkResources;
    private static volatile Configuration apkConfig;
    /** Set once the fallback table is proven to disagree with this build's ids. */
    private static volatile boolean nameMode;
    /** resId → resource name, from our own R.string class (compile-time truth). */
    private static volatile Map<Integer, String> idToName;
    private static volatile boolean resourceFailureLogged;

    private I18n() {}

    /** Set once the installed package was tried and found absent or mismatched. */
    private static volatile boolean installedUnusable;
    /** The mismatched installed table, kept only as a last resort when there is no module APK. */
    private static volatile Resources installedFallback;
    /** Failure from the one installed-package probe, rethrown if no module APK exists. */
    private static volatile Exception installedFailure;

    public static String t(Context hostContext, @StringRes int resId, Object... args) {
        try {
            Resources res = moduleResources(hostContext);
            int id = nameMode ? byName(res, resId) : resId;
            if (id == 0) {
                String fallback = fallbackLabel(resId);
                return fallback != null ? fallback : "";
            }
            return args.length == 0 ? res.getString(id) : res.getString(id, args);
        } catch (Exception e) {
            if (!resourceFailureLogged) {
                resourceFailureLogged = true;
                ModuleLog.line("(InstaEclipse | I18n) ❌ module string lookup failed: " + e);
            }
            // A blank menu row is worse than an English fallback: it is invisible and cannot
            // be tapped reliably. Keep the downloader labels usable even if a framework hides
            // the module package/resources from the Instagram process.
            String fallback = fallbackLabel(resId);
            return fallback != null ? fallback : "";
        }
    }

    private static volatile Resources englishResources;

    /** The English text of a string, or "" when it can't be read (menu search matches English too). */
    public static String english(Context hostContext, @StringRes int resId) {
        try {
            Resources en = englishResources;
            if (en == null) {
                Resources res = moduleResources(hostContext);
                Configuration c = new Configuration(res.getConfiguration());
                c.setLocale(java.util.Locale.ENGLISH);
                // Needs its own AssetManager: a Resources made on the shared one switches its
                // locale, and the whole menu turns English after the first search.
                String apk = ps.reso.instaeclipse.Xposed.Module.moduleSourceDir;
                if (res == apkResources && apk != null) {
                    en = new Resources(ps.reso.instaeclipse.compat.XModuleResources.createInstance(apk, null)
                            .getAssets(), res.getDisplayMetrics(), c);
                } else {
                    en = hostContext.createPackageContext(CommonUtils.MY_PACKAGE_NAME,
                            Context.CONTEXT_IGNORE_SECURITY).createConfigurationContext(c).getResources();
                }
                englishResources = en;
            }
            int id = nameMode ? byName(en, resId) : resId;
            return id == 0 ? "" : en.getString(id);
        } catch (Exception e) {
            return "";
        }
    }

    /** English labels for the rows that must never render blank. */
    private static String fallbackLabel(@StringRes int resId) {
        if (resId == ps.reso.instaeclipse.R.string.ig_dl_title) return "Download";
        if (resId == ps.reso.instaeclipse.R.string.ig_highlight_download_all) return "Download all";
        if (resId == ps.reso.instaeclipse.R.string.ig_playback_speed_title) return "Playback speed";
        if (resId == ps.reso.instaeclipse.R.string.ig_copy_link_title) return "Copy media link";
        if (resId == ps.reso.instaeclipse.R.string.ig_media_info_title) return "Media info";
        if (resId == ps.reso.instaeclipse.R.string.ig_external_downloader_title) return "Open in external downloader";
        if (resId == ps.reso.instaeclipse.R.string.ig_download_choice_copy_image) return "Copy image";
        if (resId == ps.reso.instaeclipse.R.string.ig_story_mark_seen) return "Mark as seen";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_passcode_hint) return "Passcode";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_biometric_title) return "Unlock Instagram";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_biometric_description) return "Unlock with your fingerprint";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_biometric_negative) return "Use passcode";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_title_app) return "Enter passcode to open Instagram";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_title_dm) return "Enter passcode to open DMs";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_unlock) return "Unlock";
        if (resId == ps.reso.instaeclipse.R.string.ig_lock_wrong_passcode) return "Wrong passcode";
        if (resId == ps.reso.instaeclipse.R.string.ig_like_undo_message) return "Liked";
        if (resId == ps.reso.instaeclipse.R.string.ig_like_undo_action) return "Undo";
        if (resId == ps.reso.instaeclipse.R.string.ig_follow_list_tools) return "List tools";
        if (resId == ps.reso.instaeclipse.R.string.ig_story_open_failed) return "Couldn't open story";
        if (resId == ps.reso.instaeclipse.R.string.ig_font_picker_failed) return "Can't open file picker here";
        return null;
    }

    /** Loads a module drawable safely from both the companion app and inside Instagram. */
    public static Drawable drawable(Context hostContext, @DrawableRes int resId) {
        if (hostContext == null || resId == 0) return null;
        try {
            if (CommonUtils.MY_PACKAGE_NAME.equals(hostContext.getPackageName())) {
                return hostContext.getDrawable(resId);
            }
            Resources res = moduleResources(hostContext);
            int id = nameMode ? drawableByName(res, resId) : resId;
            if (id == 0) return null;
            Drawable d = res.getDrawable(id, null);
            return d != null ? d.mutate() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static volatile Map<Integer, String> drawableIdToName;
    private static volatile Map<Integer, Integer> drawableNameIds;

    private static int drawableByName(Resources res, int resId) {
        try {
            Map<Integer, String> map = drawableIdToName;
            if (map == null) {
                synchronized (I18n.class) {
                    map = drawableIdToName;
                    if (map == null) {
                        map = new HashMap<>();
                        for (Field f : R.drawable.class.getFields()) {
                            try { map.put(f.getInt(null), f.getName()); }
                            catch (Throwable ignored) {}
                        }
                        drawableIdToName = map;
                    }
                }
            }
            String name = map.get(resId);
            if (name == null) return 0;
            Map<Integer, Integer> cache = drawableNameIds;
            if (cache == null) { cache = new HashMap<>(); drawableNameIds = cache; }
            Integer cached = cache.get(resId);
            if (cached != null) return cached;
            int id = res.getIdentifier(name, "drawable", CommonUtils.MY_PACKAGE_NAME);
            if (id != 0) cache.put(resId, id);
            return id;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** True when the fallback table disagreed with our ids and lookups go by name. */
    public static boolean isNameMode() { return nameMode; }

    /** The module's Resources, localized like the host context. */
    public static Resources moduleResources(Context hostContext) throws Exception {
        Resources installed = null;
        Exception notVisible = null;
        // Probe the installed package once: when a stale companion answers, the sentinel check
        // fails on every string lookup otherwise (thousands of createPackageContext calls and
        // warning lines per session). A trusted table still goes through the live path below so
        // configuration changes keep selecting the right locale.
        if (!installedUnusable) {
            try {
                installed = hostContext.createPackageContext(
                        CommonUtils.MY_PACKAGE_NAME, Context.CONTEXT_IGNORE_SECURITY).getResources();
                if (tableMatches(installed)) return installed;
                installedFallback = installed;
                android.util.Log.w("InstaEclipse", "(I18n) installed package "
                        + CommonUtils.MY_PACKAGE_NAME + " has a mismatched resource table - "
                        + "using the embedded module APK instead");
            } catch (Exception e) {
                notVisible = e;
                installedFailure = e;
                installed = null;
            }
            installedUnusable = true;
        } else {
            installed = installedFallback;
            notVisible = installedFailure;
        }
        Configuration cfg = hostContext.getResources().getConfiguration();
        Resources res = apkResources;
        if (res == null || apkConfig == null || !apkConfig.equals(cfg)) {
            String apk = ps.reso.instaeclipse.Xposed.Module.moduleSourceDir;
            if (apk == null) {
                // No embedded APK path: a mismatched installed table still beats no table.
                if (installed != null) return installed;
                throw notVisible;
            }
            ps.reso.instaeclipse.compat.XModuleResources x =
                    ps.reso.instaeclipse.compat.XModuleResources.createInstance(apk, null);
            res = new Resources(x.getAssets(), hostContext.getResources().getDisplayMetrics(), cfg);
            if (!tableMatches(res)) {
                // The table at Module.moduleSourceDir is not the one this dex was compiled
                // against. Keep it (it is the only module table we have) but stop trusting
                // raw ids and make the failure visible in logcat.
                nameMode = true;
                android.util.Log.e("InstaEclipse", "(I18n) ⚠️ module resource table mismatch for "
                        + apk + ": resolving strings by name from now on");
            }
            apkConfig = new Configuration(cfg);
            apkResources = res;
        }
        return res;
    }

    /**
     * True when the table behind {@code res} was built together with this code. The installed app
     * answers too when this code came over the air, or sits in a patched Instagram older than the
     * app. A few ids can agree by chance there while every text added later is blank or wrong, so
     * the stamp of the whole build has to match.
     */
    private static boolean tableMatches(Resources res) {
        try {
            return res.getIdentifier("ie_build_stamp", "string", CommonUtils.MY_PACKAGE_NAME)
                            == R.string.ie_build_stamp
                    && ps.reso.instaeclipse.BuildConfig.STAMP.equals(res.getString(R.string.ie_build_stamp));
        } catch (Throwable t) {
            return false;
        }
    }

    /** Re-resolves a compiled id against the runtime table by resource name. */
    private static int byName(Resources res, int resId) {
        try {
            String name = idToName(resId);
            if (name == null) return 0;
            Integer cached = nameIdCache().get(resId);
            if (cached != null) return cached;
            int id = res.getIdentifier(name, "string", CommonUtils.MY_PACKAGE_NAME);
            Map<Integer, Integer> cache = nameIdCache();
            if (id != 0) cache.put(resId, id);
            return id;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String idToName(int resId) {
        Map<Integer, String> map = idNames();
        return map.get(resId);
    }

    private static Map<Integer, String> idNames() {
        Map<Integer, String> map = idToName;
        if (map == null) {
            synchronized (I18n.class) {
                map = idToName;
                if (map == null) {
                    map = new HashMap<>();
                    for (Field f : R.string.class.getFields()) {
                        try {
                            map.put(f.getInt(null), f.getName());
                        } catch (Throwable ignored) {
                            // Not a constant int field; skip.
                        }
                    }
                    idToName = map;
                }
            }
        }
        return map;
    }

    private static Map<Integer, Integer> nameIdCache() {
        // Deliberately not synchronized: a lost race only costs one extra getIdentifier.
        Map<Integer, Integer> cache = nameIds;
        if (cache == null) {
            cache = new HashMap<>();
            nameIds = cache;
        }
        return cache;
    }

    private static volatile Map<Integer, Integer> nameIds;
}
