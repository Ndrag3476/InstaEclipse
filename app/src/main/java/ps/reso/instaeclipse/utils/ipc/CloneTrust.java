package ps.reso.instaeclipse.utils.ipc;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.patcher.PatchKey;

/**
 * Clone apps (Instafel, InstaAlpha, …) are re-signed by their makers, so the official Instagram
 * signer pin cannot cover them. The user approves each clone once in the companion; we then pin
 * the signing key the clone had at that moment. A different app later installed under the same
 * package name (or a re-signed update) no longer matches and is denied until approved again.
 *
 * <p>The patch library's public key says nothing about who made an app (anyone can sign with it),
 * so it is only pinned after the user's explicit "Allow anyway (less safe)", stored with the pin.
 * See {@link PatchKey#REQUIRE_OWN_KEY} for pins from before 1.0, which have no such consent.
 *
 * <p>Stored in the companion's private prefs, never in the synced / world-readable settings
 * cache and never in backups. Only meaningful inside the companion process.
 */
public final class CloneTrust {
    private static final String PREFS = "instaeclipse_clone_trust";

    private CloneTrust() { }

    /**
     * Installed supported packages whose signer the user has to approve: every clone, plus
     * com.instagram.android when it is not signed by Meta (LSPatch-patched or unclone builds).
     */
    public static List<String> installedClones(Context context) {
        List<String> out = new ArrayList<>();
        PackageManager pm = context.getPackageManager();
        for (String pkg : CommonUtils.SUPPORTED_PACKAGES) {
            try { pm.getPackageInfo(pkg, 0); } catch (Exception ignored) { continue; }
            if (isPinnable(context, pkg)) out.add(pkg);
        }
        return out;
    }

    public static boolean isTrusted(Context context, String pkg) {
        if (!isPinnable(context, pkg) || !inCompanion(context)) return false;
        String installed = signerSha256(context, pkg);
        // Patched here with this phone's own key: trusted without a separate step.
        if (installed != null && !PatchKey.SHARED_SHA256.equals(installed)
                && installed.equals(ownKeySha256(context))) return true;
        SharedPreferences prefs = prefs(context);
        String pinned = prefs.getString(pkg, null);
        boolean consent = pinned != null && pinned.equals(prefs.getString(SHARED_CONSENT + pkg, null));
        if (!acceptable(pinned, installed, PatchKey.REQUIRE_OWN_KEY, consent)) return false;
        try {
            return context.getPackageManager().hasSigningCertificate(pkg, hex(pinned), PackageManager.CERT_INPUT_SHA256);
        } catch (RuntimeException e) { return false; }
    }

    /**
     * A pin counts only for the exact signer it was made for. The public key counts only with the
     * user's explicit "Allow anyway" consent for that signer; a pin from before 1.0 with the
     * public key and no consent stays refused.
     */
    static boolean acceptable(String pinned, String installed, boolean requireOwnKey, boolean sharedConsent) {
        if (pinned == null || pinned.length() != 64 || !pinned.equals(installed)) return false;
        if (!PatchKey.SHARED_SHA256.equals(pinned)) return true;
        return !requireOwnKey || sharedConsent;
    }

    /** True when the app was patched with the public key; patching it again here fixes that. */
    public static boolean hasSharedKey(Context context, String pkg) {
        return PatchKey.SHARED_SHA256.equals(signerSha256(context, pkg));
    }

    /** Pins the clone's current signer. False when it has none, several, or the public one. */
    public static boolean trust(Context context, String pkg) {
        if (!isPinnable(context, pkg) || !inCompanion(context)) return false;
        String sha = signerSha256(context, pkg);
        if (sha == null || PatchKey.SHARED_SHA256.equals(sha)) return false;
        return prefs(context).edit().putString(pkg, sha).remove(SHARED_CONSENT + pkg).commit();
    }

    public static void untrust(Context context, String pkg) {
        if (inCompanion(context)) prefs(context).edit().remove(pkg).remove(SHARED_CONSENT + pkg)
                .remove(OLD_SHARED_OK + pkg).commit();
    }

    /**
     * "Allow anyway (less safe)": the user accepts a copy that still has the public key, knowing
     * that any app signed with that key could replace it and keep the access. Pins that signer for
     * this package only, with the consent stored next to it. Off by default.
     */
    public static boolean allowShared(Context context, String pkg) {
        if (!isPinnable(context, pkg) || !inCompanion(context)) return false;
        String sha = signerSha256(context, pkg);
        if (!PatchKey.SHARED_SHA256.equals(sha)) return false;
        return prefs(context).edit().putString(pkg, sha).putString(SHARED_CONSENT + pkg, sha)
                .remove(OLD_SHARED_OK + pkg).commit();
    }

    /** True while the user allowed this copy anyway and it still has the public key. */
    public static boolean sharedAllowed(Context context, String pkg) {
        return hasSharedKey(context, pkg) && isTrusted(context, pkg);
    }

    /** Signed with this phone's own patch key, so it is trusted automatically. */
    public static boolean hasOwnKey(Context context, String pkg) {
        String installed = signerSha256(context, pkg);
        return installed != null && !PatchKey.SHARED_SHA256.equals(installed) && installed.equals(ownKeySha256(context));
    }

    /** The signer the user allowed anyway, stored next to its pin. */
    private static final String SHARED_CONSENT = "shared_consent:";
    /** The 1.0.0 test builds' plain flag; no longer counts, only cleared. */
    private static final String OLD_SHARED_OK = "shared_ok:";
    private static long ownKeyStamp = Long.MIN_VALUE;
    private static String ownKeySha;

    /** SHA-256 of this phone's own patch key (never the public one), or null before the first patch. */
    static synchronized String ownKeySha256(Context context) {
        if (!inCompanion(context)) return null;
        java.io.File dir = ps.reso.instaeclipse.utils.patcher.InstalledInstagram.keyDir(context);
        java.io.File file = new java.io.File(dir, "patch-key.p12");
        long stamp = file.isFile() ? file.lastModified() ^ (file.length() << 32) : -1;
        if (stamp == ownKeyStamp) return ownKeySha;
        String sha = null;
        try {
            PatchKey key = PatchKey.load(dir);
            if (key != null && !PatchKey.SHARED_SHA256.equals(key.sha256())) sha = key.sha256();
        } catch (Exception ignored) { }
        ownKeyStamp = stamp;
        ownKeySha = sha;
        return sha;
    }

    /** Lower-case hex SHA-256 of the single current signing certificate, or null. */
    public static String signerSha256(Context context, String pkg) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
            if (pi.signingInfo == null || pi.signingInfo.hasMultipleSigners()) return null;
            Signature[] signers = pi.signingInfo.getApkContentsSigners();
            if (signers == null || signers.length != 1) return null;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) { return null; }
    }

    /** "AB:CD:…" for display. */
    public static String pretty(String sha) {
        if (sha == null) return "?";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < sha.length(); i += 2) {
            if (i > 0) sb.append(':');
            sb.append(sha.substring(i, i + 2).toUpperCase(Locale.ROOT));
        }
        return sb.toString();
    }

    /**
     * A supported package whose key can be pinned: any clone, and official Instagram only while it
     * isn't Meta-signed (a Meta-signed install is trusted by its certificate and needs no pin).
     */
    static boolean isPinnable(Context context, String pkg) {
        if (pkg == null || !CommonUtils.SUPPORTED_PACKAGES.contains(pkg)) return false;
        return !BrokerPayload.HOST.equals(pkg) || !CompanionBridge.isOfficialHostSigner(context);
    }

    private static boolean inCompanion(Context context) {
        return context != null && BuildConfig.APPLICATION_ID.equals(context.getPackageName());
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return out;
    }
}
