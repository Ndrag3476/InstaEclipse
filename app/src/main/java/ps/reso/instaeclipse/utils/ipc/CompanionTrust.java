package ps.reso.instaeclipse.utils.ipc;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.Signature;

import java.security.MessageDigest;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.core.IpcSecurity;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Instagram side: is the installed companion really ours? Its name and the {@link
 * IpcSecurity#PERMISSION} it holds prove nothing on their own. A patched Instagram carries the module
 * and runs without the companion, and then any app can take the name or declare the permission.
 *
 * <p>The module itself says who we are: the companion must be signed like the module's APK, and must be
 * the app that declares the permission as a signature permission. This needs no certificate in the
 * source, so debug builds, releases and over-the-air updates all work the same.
 */
public final class CompanionTrust {
    private static final String COMPANION = BuildConfig.APPLICATION_ID;
    private static volatile byte[] signer;
    private static volatile boolean reported;

    private CompanionTrust() { }

    /** Looks up our own certificate ahead of time: reading it from an APK can take a moment. */
    public static void prepare(Context context) {
        Thread t = new Thread(() -> ourSigner(context.getPackageManager()), "IE-Trust");
        t.setDaemon(true);
        t.start();
    }

    /** False when the companion is missing, or is another app under its name. */
    public static boolean isGenuine(Context context) {
        if (context == null) return false;
        if (COMPANION.equals(context.getPackageName())) return true;
        PackageManager pm = context.getPackageManager();
        String problem;
        try {
            pm.getApplicationInfo(COMPANION, 0);
            byte[] ours = ourSigner(pm);
            PermissionInfo p = pm.getPermissionInfo(IpcSecurity.PERMISSION, 0);
            problem = problem(ours != null, ours != null && pm.hasSigningCertificate(COMPANION, ours, PackageManager.CERT_INPUT_SHA256),
                    p.packageName, p.getProtection());
        } catch (PackageManager.NameNotFoundException e) {
            problem = "it isn't installed, or Instagram can't see it";
        } catch (RuntimeException e) {
            problem = e.toString();
        }
        if (problem != null && !reported) {
            reported = true;
            ModuleLog.line("(InstaEclipse | Companion): not used: " + problem);
        }
        return problem == null;
    }

    /** Null when all is well. */
    static String problem(boolean known, boolean sameSigner, String permissionOwner, int protection) {
        if (!known) return "the module's own certificate can't be read";
        if (!sameSigner) return "it has another certificate than this module";
        if (!COMPANION.equals(permissionOwner)) return permissionOwner + " declares its permission";
        if (protection != PermissionInfo.PROTECTION_SIGNATURE) return "its permission is open to other apps";
        return null;
    }

    private static synchronized byte[] ourSigner(PackageManager pm) {
        if (signer != null) return signer;
        String module = modulePath();
        if (module == null) return null;
        try {
            // Root frameworks load the installed companion itself; a patched Instagram carries a copy.
            PackageInfo pi = module.equals(installedPath(pm))
                    ? pm.getPackageInfo(COMPANION, PackageManager.GET_SIGNING_CERTIFICATES)
                    : archive(pm, module);
            return signer = pi == null || !COMPANION.equals(pi.packageName) ? null : certificate(pi);
        } catch (Exception e) {
            ModuleLog.line("(InstaEclipse | Companion): module certificate: " + e);
            return null;
        }
    }

    private static String installedPath(PackageManager pm) {
        try { return pm.getApplicationInfo(COMPANION, 0).sourceDir; } catch (PackageManager.NameNotFoundException e) { return null; }
    }

    /** Android 9 fills in the old field only. */
    @SuppressWarnings("deprecation")
    private static PackageInfo archive(PackageManager pm, String path) {
        PackageInfo pi = pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES);
        return pi == null || pi.signingInfo != null ? pi : pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES);
    }

    @SuppressWarnings("deprecation")
    static byte[] certificate(PackageInfo pi) throws java.security.NoSuchAlgorithmException {
        Signature[] all = pi.signingInfo == null ? pi.signatures
                : pi.signingInfo.hasMultipleSigners() ? null : pi.signingInfo.getApkContentsSigners();
        if (all == null || all.length != 1) return null;
        return MessageDigest.getInstance("SHA-256").digest(all[0].toByteArray());
    }

    /** The installed module, also when the code running is an update of it (those aren't signed as APKs). */
    private static String modulePath() {
        try {
            return ps.reso.instaeclipse.compat.XposedBridge.framework().getModuleApplicationInfo().sourceDir;
        } catch (Throwable legacyFramework) {
            return ps.reso.instaeclipse.Xposed.Module.moduleSourceDir;
        }
    }
}
