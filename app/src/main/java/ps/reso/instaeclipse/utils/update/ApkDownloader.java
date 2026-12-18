package ps.reso.instaeclipse.utils.update;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Downloads a release APK into app-private storage and verifies it (A11 §3, §4). The file is
 * written to {@code cache/updates/<name>.part}, renamed only after every check passes, and
 * deleted on any failure. The installed app is never touched. Blocking: background thread only.
 */
public final class ApkDownloader {
    public enum Failure { NONE, CANCELLED, NETWORK, LOW_STORAGE, TOO_LARGE, NO_CHECKSUM,
        CHECKSUM_MISMATCH, INVALID_APK, WRONG_PACKAGE, DOWNGRADE, SIGNATURE_MISMATCH, BLOCKED_HOST }

    public interface Progress { void onProgress(long done, long total); }

    public static final class Outcome {
        public final File apk; public final Failure failure;
        Outcome(File f, Failure x) { apk = f; failure = x; }
    }

    /** Hard cap on an APK download (current releases are ~17 MB). */
    static final long MAX_APK_BYTES = 200L * 1024 * 1024;
    /** Signing certificates accepted besides the installed app's own (SHA-256, lower-case hex). */
    static final Set<String> PINNED_SIGNERS = Collections.emptySet();
    private static final String TAG = "(InstaEclipse | Update) ";

    private ApkDownloader() {}

    public static File dir(Context c) { return new File(c.getCacheDir(), "updates"); }

    /** Removes every downloaded/partial APK (also called on start-up of the manager). */
    public static void clean(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    public static Outcome download(Context ctx, ReleaseInfo r, AtomicBoolean cancel, Progress progress) {
        if (r == null || !r.installable()) return new Outcome(null, Failure.NO_CHECKSUM);
        File dir = dir(ctx);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        clean(ctx);
        String safeName = r.apkName.replaceAll("[^A-Za-z0-9._-]", "_");
        File part = new File(dir, safeName + ".part");
        File done = new File(dir, safeName);
        try {
            String expected;
            try {
                UpdateHttp.Response sha = UpdateHttp.get(r.sha256Url, "application/octet-stream", null, 4096);
                expected = sha.code == 200 ? ReleaseParser.parseSha256(sha.body, r.apkName) : null;
            } catch (UpdateHttp.BlockedRedirect e) {
                return fail(part, Failure.BLOCKED_HOST);
            }
            if (expected == null) return fail(part, Failure.NO_CHECKSUM);
            long need = r.apkSize > 0 ? r.apkSize : 50L * 1024 * 1024;
            if (r.apkSize > MAX_APK_BYTES) return fail(part, Failure.TOO_LARGE);
            if (dir.getUsableSpace() < need * 2) return fail(part, Failure.LOW_STORAGE);

            HttpURLConnection c;
            try {
                c = UpdateHttp.open(r.apkUrl, "application/octet-stream", null);
            } catch (UpdateHttp.BlockedRedirect e) {
                return fail(part, Failure.BLOCKED_HOST);
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try {
                if (c.getResponseCode() != 200) return fail(part, Failure.NETWORK);
                long total = c.getContentLengthLong() > 0 ? c.getContentLengthLong() : r.apkSize;
                if (total > MAX_APK_BYTES) return fail(part, Failure.TOO_LARGE);
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[64 * 1024];
                    long got = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancel.get() || Thread.currentThread().isInterrupted()) return fail(part, Failure.CANCELLED);
                        out.write(buf, 0, n);
                        md.update(buf, 0, n);
                        got += n;
                        if (got > MAX_APK_BYTES) return fail(part, Failure.TOO_LARGE);
                        if (progress != null) progress.onProgress(got, total);
                    }
                    out.getFD().sync();
                }
            } finally {
                c.disconnect();
            }
            String actual = hex(md.digest());
            ApkCheck.Result check = verify(ctx, part, expected, actual);
            if (check != ApkCheck.Result.OK) {
                ModuleLog.line(TAG + "downloaded APK rejected: " + check);
                return fail(part, map(check));
            }
            if (!part.renameTo(done)) return fail(part, Failure.LOW_STORAGE);
            return new Outcome(done, Failure.NONE);
        } catch (InterruptedIOException e) {
            return fail(part, Failure.CANCELLED);
        } catch (IOException e) {
            return fail(part, e.getMessage() != null && e.getMessage().contains("ENOSPC") ? Failure.LOW_STORAGE : Failure.NETWORK);
        } catch (Exception e) {
            return fail(part, Failure.INVALID_APK);
        }
    }

    static ApkCheck.Result verify(Context ctx, File apk, String expectedSha, String actualSha) throws PackageManager.NameNotFoundException {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo own = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        PackageInfo arc = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
        return ApkCheck.check(expectedSha, actualSha,
                arc != null ? arc.packageName : null, arc != null ? arc.getLongVersionCode() : 0, arc != null ? signers(arc) : null,
                own.packageName, own.getLongVersionCode(), signers(own), PINNED_SIGNERS);
    }

    static Set<String> signers(PackageInfo pi) {
        Set<String> out = new HashSet<>();
        SigningInfo si = pi.signingInfo;
        if (si == null) return out;
        Signature[] sigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
        if (sigs == null) return out;
        // With rotation, the history lists past certs too; the current one is the last entry.
        if (!si.hasMultipleSigners() && sigs.length > 0) sigs = new Signature[]{sigs[sigs.length - 1]};
        for (Signature s : sigs) {
            try { out.add(hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))); } catch (Exception ignored) { }
        }
        return out;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return sb.toString();
    }

    private static Failure map(ApkCheck.Result r) {
        switch (r) {
            case CHECKSUM_MISSING: return Failure.NO_CHECKSUM;
            case CHECKSUM_MISMATCH: return Failure.CHECKSUM_MISMATCH;
            case WRONG_PACKAGE: return Failure.WRONG_PACKAGE;
            case DOWNGRADE: return Failure.DOWNGRADE;
            case SIGNATURE_MISMATCH: return Failure.SIGNATURE_MISMATCH;
            default: return Failure.INVALID_APK;
        }
    }

    private static Outcome fail(File part, Failure f) {
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        return new Outcome(null, f);
    }

}
