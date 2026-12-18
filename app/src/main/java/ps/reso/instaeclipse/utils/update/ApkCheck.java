package ps.reso.instaeclipse.utils.update;

import java.util.Locale;
import java.util.Set;

/** Pure A11 §3 decision: is a downloaded APK safe to hand to the system installer? */
public final class ApkCheck {
    public enum Result { OK, CHECKSUM_MISSING, CHECKSUM_MISMATCH, INVALID_APK, WRONG_PACKAGE, DOWNGRADE, SIGNATURE_MISMATCH }

    private ApkCheck() {}

    /**
     * @param expectedSha   published SHA-256 (hex), from the release's .sha256 asset
     * @param actualSha     SHA-256 of the downloaded file
     * @param apkPackage    package name read from the archive (null if unreadable)
     * @param apkVersion    versionCode read from the archive
     * @param apkSigners    SHA-256 fingerprints of the archive's signing certificates
     * @param ownPackage    installed package name
     * @param ownVersion    installed versionCode
     * @param ownSigners    installed app's signer fingerprints
     * @param pinnedSigners extra accepted fingerprints pinned in code (may be empty)
     */
    public static Result check(String expectedSha, String actualSha, String apkPackage, long apkVersion,
                               Set<String> apkSigners, String ownPackage, long ownVersion,
                               Set<String> ownSigners, Set<String> pinnedSigners) {
        if (expectedSha == null || expectedSha.isEmpty()) return Result.CHECKSUM_MISSING;
        if (actualSha == null || !expectedSha.trim().toLowerCase(Locale.ROOT).equals(actualSha.trim().toLowerCase(Locale.ROOT)))
            return Result.CHECKSUM_MISMATCH;
        if (apkPackage == null || apkSigners == null || apkSigners.isEmpty()) return Result.INVALID_APK;
        if (!apkPackage.equals(ownPackage)) return Result.WRONG_PACKAGE;
        if (apkVersion <= ownVersion) return Result.DOWNGRADE;
        boolean trusted = (ownSigners != null && !ownSigners.isEmpty() && ownSigners.equals(apkSigners))
                || (pinnedSigners != null && !pinnedSigners.isEmpty() && pinnedSigners.containsAll(apkSigners));
        return trusted ? Result.OK : Result.SIGNATURE_MISMATCH;
    }
}
