package ps.reso.instaeclipse.utils.patcher;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import ps.reso.instaeclipse.utils.ipc.CloneTrust;
import ps.reso.instaeclipse.utils.ipc.CompanionBridge;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/** The Instagram on this phone: who signed it, whether ours can replace it, and its files. */
public final class InstalledInstagram {

    public enum Maker {
        /** Not installed. */
        NONE,
        /** Instagram's own. */
        META,
        /** Patched here, with this phone's key. */
        THIS_PHONE,
        /** Patched with the public key every phone used before 1.0. */
        SHARED_KEY,
        /** A mod, or patched with a key this phone doesn't have. */
        OTHER
    }

    /** Whether Android will put a patched Instagram over the installed one. */
    public enum Fit { OK, OTHER_KEY, NEWER }

    public final String pkg;
    public final Maker maker;
    @Nullable public final String version;
    public final long versionCode;
    /** InstaEclipse was updated after this Instagram was patched, so an older one is inside it. */
    public final boolean outdated;

    InstalledInstagram(String pkg, Maker maker, @Nullable String version, long versionCode, boolean outdated) {
        this.pkg = pkg;
        this.maker = maker;
        this.version = version;
        this.versionCode = versionCode;
        this.outdated = outdated;
    }

    public boolean patched() {
        return maker == Maker.THIS_PHONE || maker == Maker.SHARED_KEY;
    }

    @WorkerThread
    @NonNull
    public static InstalledInstagram read(@NonNull Context ctx, @NonNull String pkg) {
        PackageManager pm = ctx.getPackageManager();
        try {
            PackageInfo info = pm.getPackageInfo(pkg, 0);
            String mine = null;
            try {
                PatchKey key = PatchKey.load(keyDir(ctx));
                mine = key == null ? null : key.sha256();
            } catch (IOException e) {
                ModuleLog.line("[patcher] the signing key could not be read", e);
            }
            boolean meta = InstagramSignature.PACKAGE.equals(pkg) && CompanionBridge.isOfficialHostSigner(ctx);
            Maker maker = maker(meta, CloneTrust.signerSha256(ctx, pkg), mine);
            long self = pm.getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
            // What InstaEclipse inside it said it runs, else whether this app came after it.
            boolean older = OutdatedCopies.older(OutdatedCopies.reported(ctx, pkg, info.lastUpdateTime),
                    self > info.lastUpdateTime);
            return new InstalledInstagram(pkg, maker, info.versionName, info.getLongVersionCode(), older);
        } catch (PackageManager.NameNotFoundException e) {
            return new InstalledInstagram(pkg, Maker.NONE, null, -1, false);
        }
    }

    static Maker maker(boolean meta, @Nullable String signer, @Nullable String mine) {
        if (meta) return Maker.META;
        if (signer == null) return Maker.OTHER;
        if (signer.equals(PatchKey.SHARED_SHA256)) return Maker.SHARED_KEY;
        return signer.equals(mine) ? Maker.THIS_PHONE : Maker.OTHER;
    }

    /** @param newCode version of the patched file, which is always signed with this phone's key */
    public Fit fit(long newCode) {
        if (maker == Maker.NONE) return Fit.OK;
        if (!patched()) return Fit.OTHER_KEY;
        return versionCode > newCode ? Fit.NEWER : Fit.OK;
    }

    public static File keyDir(@NonNull Context ctx) {
        return new File(ctx.getFilesDir(), "signing");
    }

    /**
     * True when its files can be patched again: Instagram's own, or a patched one that carries the
     * original of every part. Those originals are checked against Meta's signature like a download.
     */
    @WorkerThread
    public static boolean usable(@NonNull Context ctx, @NonNull InstalledInstagram ig) {
        if (ig.maker == Maker.NONE) return false;
        if (ig.maker == Maker.META) return true;
        if (!ig.patched()) return false;
        try {
            ApplicationInfo app = ctx.getPackageManager().getApplicationInfo(ig.pkg, 0);
            if (!originalInside(new File(app.sourceDir))) return false;
            if (app.splitSourceDirs != null) {
                for (String split : app.splitSourceDirs) if (!originalInside(new File(split))) return false;
            }
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Writes the installed app as one .apks file, which the patcher then treats like a download. */
    @WorkerThread
    static void pack(@NonNull Context ctx, @NonNull String pkg, @NonNull File out) throws IOException {
        try {
            ApplicationInfo app = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            List<File> parts = new ArrayList<>();
            if (app.splitSourceDirs != null) for (String split : app.splitSourceDirs) parts.add(new File(split));
            pack(new File(app.sourceDir), parts, out);
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException(pkg + " is not installed", e);
        }
    }

    /** Every patched part carries its untouched original, and that is what gets packed. */
    static void pack(File base, List<File> parts, File out) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(out))) {
            // Apks are compressed already.
            zip.setLevel(Deflater.NO_COMPRESSION);
            add(zip, "base.apk", base);
            for (File part : parts) add(zip, part.getName(), part);
        }
    }

    private static void add(ZipOutputStream zip, String name, File apk) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        if (originalInside(apk)) {
            try (ZipFile patched = new ZipFile(apk);
                 InputStream in = patched.getInputStream(patched.getEntry(PatchInputInspector.MARKER_ORIGIN))) {
                PatchInputInspector.copyStream(in, zip);
            }
        } else {
            PatchInputInspector.copyFile(apk, zip);
        }
        zip.closeEntry();
    }

    private static boolean originalInside(File base) {
        try (ZipFile zip = new ZipFile(base)) {
            return zip.getEntry(PatchInputInspector.MARKER_ORIGIN) != null;
        } catch (IOException e) {
            return false;
        }
    }
}
