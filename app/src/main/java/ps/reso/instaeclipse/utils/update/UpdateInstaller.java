package ps.reso.instaeclipse.utils.update;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;

/**
 * A11 §5: hands a verified APK to the system installer via a FileProvider ACTION_VIEW intent.
 * Never silent: Android always shows its own confirmation. If "install unknown apps" is off for
 * InstaEclipse, the caller explains why and opens the matching settings page.
 */
public final class UpdateInstaller {
    public enum Result { STARTED, NEEDS_PERMISSION, NO_INSTALLER, MISSING_FILE }

    private UpdateInstaller() {}

    public static String authority(android.content.Context a) { return a.getPackageName() + ".updates"; }

    public static boolean canInstall(Activity a) {
        return a.getPackageManager().canRequestPackageInstalls();
    }

    public static Result install(Activity a, File apk) {
        if (apk == null || !apk.isFile()) return Result.MISSING_FILE;
        if (!canInstall(a)) return Result.NEEDS_PERMISSION;
        Uri uri = FileProvider.getUriForFile(a, authority(a), apk);
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(i);
            return Result.STARTED;
        } catch (ActivityNotFoundException e) {
            return Result.NO_INSTALLER;
        }
    }

    /** Opens "Install unknown apps" for InstaEclipse. Returns false if the page is unavailable. */
    public static boolean openPermissionSettings(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }
}
