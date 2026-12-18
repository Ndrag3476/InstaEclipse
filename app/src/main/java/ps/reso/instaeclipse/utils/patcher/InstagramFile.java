package ps.reso.instaeclipse.utils.patcher;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.StringRes;
import androidx.annotation.WorkerThread;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import ps.reso.instaeclipse.R;

/**
 * An Instagram file the user downloaded, checked and unpacked so it can be installed. Anything
 * that is not Instagram signed by Meta is refused before the installer sees it.
 */
public final class InstagramFile {

    /** The file can't be used; {@link #message} says why in one sentence. */
    public static final class Refused extends Exception {
        @StringRes public final int message;

        Refused(@StringRes int message) {
            this.message = message;
        }
    }

    private static final Set<String> ABI_SPLITS = Collections.unmodifiableSet(new HashSet<>(
            Arrays.asList("arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64")));

    public final List<File> apks;
    public final String version;
    public final long versionCode;

    private InstagramFile(List<File> apks, String version, long versionCode) {
        this.apks = apks;
        this.version = version;
        this.versionCode = versionCode;
    }

    /** Copies the picked document into {@code work} (emptied first), checks it and unpacks it. */
    @WorkerThread
    public static InstagramFile open(Context ctx, Uri picked, String name, File work) throws Refused, IOException {
        clear(work);
        if (!work.isDirectory() && !work.mkdirs()) throw new IOException("no work folder");
        File copy = new File(work, "picked.bin");
        try (InputStream in = ctx.getContentResolver().openInputStream(picked);
             OutputStream out = new FileOutputStream(copy)) {
            if (in == null) throw new Refused(R.string.get_err_unreadable);
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        PatchInputInspector.Inspection what = PatchInputInspector.inspect(copy, name);
        if (what.kind == PatchInputInspector.InputKind.NOT_A_ZIP) throw new Refused(R.string.get_err_not_apk);
        if (what.kind == PatchInputInspector.InputKind.CORRUPT) throw new Refused(R.string.get_err_unreadable);

        List<File> apks = new ArrayList<>();
        File base;
        if (what.kind == PatchInputInspector.InputKind.BUNDLE) {
            List<String> entries = entriesFor(what.apkEntries, what.baseEntry, Build.SUPPORTED_ABIS);
            Set<String> used = new HashSet<>();
            base = null;
            for (String entry : entries) {
                boolean isBase = entry.equals(what.baseEntry);
                File out = new File(work, PatchInputInspector.stagedPatcherFileName(entry, isBase, used));
                PatchInputInspector.extractEntry(copy, entry, out);
                if (isBase) base = out;
                apks.add(out);
            }
            if (base == null) throw new Refused(R.string.get_err_unreadable);
            //noinspection ResultOfMethodCallIgnored
            copy.delete();
        } else {
            base = new File(work, "base.apk");
            if (!copy.renameTo(base)) throw new IOException("rename failed");
            apks.add(base);
        }

        // Android checks the signature while reading it. The other parts of a bundle must carry
        // the same one, which the installer enforces.
        PackageInfo info = ctx.getPackageManager().getPackageArchiveInfo(base.getAbsolutePath(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        if (info == null) throw new Refused(R.string.get_err_unreadable);
        if (!InstagramSignature.PACKAGE.equals(info.packageName)) throw new Refused(R.string.get_err_other_app);
        SigningInfo signing = info.signingInfo;
        if (signing == null || !InstagramSignature.isInstagram(hashes(signing.getApkContentsSigners()),
                signing.hasMultipleSigners() ? Collections.emptyList()
                        : hashes(signing.getSigningCertificateHistory()))) {
            throw new Refused(R.string.get_err_signature);
        }
        return new InstagramFile(apks, info.versionName == null ? "" : info.versionName,
                info.getLongVersionCode());
    }

    /** Leaves out native-code parts for processors this phone doesn't have. */
    static List<String> entriesFor(List<String> entries, String base, String[] phoneAbis) {
        Set<String> abis = new HashSet<>();
        for (String abi : phoneAbis) abis.add(abi.replace('-', '_'));
        List<String> out = new ArrayList<>();
        for (String entry : entries) {
            String file = entry.substring(entry.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (file.endsWith(".apk")) file = file.substring(0, file.length() - 4);
            String config = file.substring(file.lastIndexOf('.') + 1);
            if (!entry.equals(base) && ABI_SPLITS.contains(config) && !abis.contains(config)) continue;
            out.add(entry);
        }
        return out;
    }

    private static List<String> hashes(Signature[] signatures) throws IOException {
        List<String> out = new ArrayList<>();
        if (signatures == null) return out;
        try {
            for (Signature s : signatures) {
                StringBuilder sb = new StringBuilder(64);
                for (byte b : MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) {
                    sb.append(String.format(Locale.ROOT, "%02x", b));
                }
                out.add(sb.toString());
            }
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        return out;
    }

    /** Empties the work folder; a bundle and its parts are several hundred MB. */
    public static void clear(File work) {
        File[] files = work.listFiles();
        if (files == null) return;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }
}
