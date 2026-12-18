package ps.reso.instaeclipse.utils.patcher;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.KeyStore;
import java.security.Security;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.bouncycastle.jce.provider.BouncyCastleProvider;

import ps.reso.instaeclipse.utils.ipc.CloneTrust;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import org.lsposed.lspatch.share.Constants;
import org.lsposed.patch.ApkPatcher;
import org.lsposed.patch.KeystoreSpec;
import org.lsposed.patch.PatchSpec;
import org.lsposed.patch.util.Logger;

/**
 * Runs one embedded (non-manager) patch job on a background thread: copies the picked
 * base apk into cache, embeds this app's own apk as the module, patches it, signs it with
 * this phone's key ({@link PatchKey}), verifies the result, and optionally copies it to the
 * folder the user picked. Every failure is written to the companion log with its
 * stack trace, and the listener also receives a short technical reason that the
 * screen shows under the localised status line.
 */
public final class ApkPatchWorker {

    public interface Listener {
        /** Progress fraction 0..1 (or negative for indeterminate) with a status string id. */
        void onProgress(int statusRes, float fraction);

        /** {@code saved} is false when a folder was chosen but the copy there failed. */
        void onSuccess(File patchedApk, String packageName, String versionName, long versionCode, boolean saved);

        /** Failure with a short technical reason (may be null for plain rejections). */
        void onFailure(int statusRes, String detail);

        void onCancelled();

        /** A mod, all signed by {@code signer}. Nothing was patched; see {@link #allow}. */
        void onMod(String packageName, String signer);
    }

    private static final int COPY_BUFFER = 256 * 1024;

    private static final String ASSETS_DIR_NAME = "patcher-assets";
    // One built-in signing key (same key material, alias and password in every
    // form), converted off-device into each format the patch library's loader
    // can ask for at runtime (see prepareKeystoreFile).
    private static final String KEYSTORE_P12_RESOURCE = "assets/lspatch/keystore.p12";
    private static final String KEYSTORE_BKS_RESOURCE = "assets/lspatch/keystore.bks";
    private static final String KEYSTORE_UBER_RESOURCE = "assets/lspatch/keystore.uber";
    private static final String PUBLIC_XML_RESOURCE = "assets/public.xml";
    // The patch library writes the metaloader dex into the output apk under
    // this root entry name, not under its asset path. Accepted in verify only
    // when its size equals the staged metaloader asset size (see
    // verifyResult) - a root dex of any other size is not the metaloader.
    private static final String META_LOADER_OUTPUT_ENTRY = "classes.dex";
    // The library reads these through its own classloader (getResourceAsStream);
    // they are also staged into cache by extractAsset() for the pre-flight probe.
    private static final String[] LOADER_RESOURCE_PATHS = {
            Constants.LOADER_DEX_ASSET_PATH,
            Constants.META_LOADER_DEX_ASSET_PATH,
            "assets/lspatch/so/armeabi-v7a/liblspatch.so",
            "assets/lspatch/so/arm64-v8a/liblspatch.so",
            "assets/lspatch/so/x86/liblspatch.so",
            "assets/lspatch/so/x86_64/liblspatch.so"
    };

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile String allowedSigner;

    public ApkPatchWorker(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void start(Uri sourceUri, String sourceName, Uri outputFolder) {
        executor.execute(() -> run(dest -> copyUriToFile(sourceUri, dest), sourceName, outputFolder));
    }

    /** Patches the Instagram on this phone, or the original inside one that was patched before. */
    public void startInstalled(String pkg, String version, Uri outputFolder) {
        executor.execute(() -> run(dest -> InstalledInstagram.pack(context, pkg, dest),
                "instagram-" + version + ".apks", outputFolder));
    }

    private interface Source { void copyTo(File dest) throws IOException; }

    /** The user read the warning and accepts a mod signed by exactly this key. */
    public ApkPatchWorker allow(String signer) {
        allowedSigner = signer;
        return this;
    }

    public void cancel() {
        cancelled.set(true);
    }

    public void shutdown() {
        cancelled.set(true);
        executor.shutdownNow();
    }

    private void run(Source source, String sourceName, Uri outputFolder) {
        try {
            if (cancelled.get()) { postCancelled(); return; }
            File workDir = new File(context.getCacheDir(), "patcher");
            //noinspection ResultOfMethodCallIgnored
            workDir.mkdirs();
            clean(workDir, null);
            File input = new File(workDir, "patch-input.apk");

            postProgress(ps.reso.instaeclipse.R.string.patcher_status_copying, -1f);
            source.copyTo(input);
            if (cancelled.get()) { postCancelled(); return; }

            // Inspect the picked file before any patching: single apk vs split
            // bundle, already-patched markers, zip corruption. This replaces the
            // old name-only split rejection and catches already-patched apks
            // (nested assets/lspatch/origin.apk) with a clean message instead of
            // the library's cryptic overlapping-zip stack trace.
            PatchInputInspector.Inspection inputInspection =
                    PatchInputInspector.inspect(input, sourceName);
            ModuleLog.line("[patcher] input kind=" + inputInspection.kind
                    + " entries=" + inputInspection.entryCount
                    + " apkEntries=" + inputInspection.apkEntries
                    + " base=" + inputInspection.baseEntry
                    + " markers=" + inputInspection.markers);
            if (inputInspection.kind == PatchInputInspector.InputKind.NOT_A_ZIP) {
                ModuleLog.line("[patcher] target rejected: NOT_AN_APK");
                postFailure(ps.reso.instaeclipse.R.string.patcher_err_not_apk);
                return;
            }
            if (inputInspection.kind == PatchInputInspector.InputKind.CORRUPT) {
                ModuleLog.line("[patcher] target rejected: CORRUPT_INPUT markers="
                        + inputInspection.markers);
                postFailure(ps.reso.instaeclipse.R.string.patcher_err_corrupt);
                return;
            }
            if (inputInspection.alreadyPatched()) {
                ModuleLog.line("[patcher] target rejected: ALREADY_PATCHED markers="
                        + inputInspection.markers);
                postFailure(ps.reso.instaeclipse.R.string.patcher_err_already_patched);
                return;
            }
            boolean isBundle = inputInspection.kind == PatchInputInspector.InputKind.BUNDLE;
            long missing = spaceNeeded(input.length(), isBundle) - workDir.getUsableSpace();
            if (missing > 0) {
                postFailure(ps.reso.instaeclipse.R.string.patcher_err_space,
                        android.text.format.Formatter.formatShortFileSize(context, missing));
                return;
            }
            List<File> stagedFiles = null;
            List<String> stagedEntries = null;
            PackageInfo parsed;
            if (isBundle) {
                File bundleDir = new File(workDir, "patch-bundle-input");
                //noinspection ResultOfMethodCallIgnored
                bundleDir.mkdirs();
                stagedFiles = new ArrayList<>();
                stagedEntries = new ArrayList<>();
                Set<String> usedNames = new HashSet<>();
                // Base first: the patch library iterates the spec list in order,
                // and the base must land at outputs.get(0) for verification below.
                List<String> orderedEntries = new ArrayList<>();
                orderedEntries.add(inputInspection.baseEntry);
                for (String entry : inputInspection.apkEntries) {
                    if (!entry.equals(inputInspection.baseEntry)) orderedEntries.add(entry);
                }
                for (String entry : orderedEntries) {
                    if (cancelled.get()) { postCancelled(); return; }
                    boolean entryIsBase = entry.equals(inputInspection.baseEntry);
                    String stagedName = PatchInputInspector.stagedPatcherFileName(
                            entry, entryIsBase, usedNames);
                    File staged = new File(bundleDir, stagedName);
                    PatchInputInspector.extractEntry(input, entry, staged);
                    stagedFiles.add(staged);
                    stagedEntries.add(entry);
                    ModuleLog.line("[patcher] bundle entry staged entry=" + entry
                            + " as=" + stagedName + " bytes=" + staged.length()
                            + " base=" + entryIsBase);
                }
                PatchInputInspector.Inspection bad =
                        PatchInputInspector.firstAlreadyPatched(stagedFiles);
                if (bad != null) {
                    if (bad.kind == PatchInputInspector.InputKind.CORRUPT) {
                        ModuleLog.line("[patcher] target rejected: CORRUPT_INPUT markers="
                                + bad.markers);
                        postFailure(ps.reso.instaeclipse.R.string.patcher_err_corrupt);
                    } else {
                        ModuleLog.line("[patcher] target rejected: ALREADY_PATCHED markers="
                                + bad.markers);
                        postFailure(ps.reso.instaeclipse.R.string.patcher_err_already_patched);
                    }
                    return;
                }
                parsed = parseApk(stagedFiles.get(0));
            } else {
                parsed = parseApk(input);
            }
            String pkg = parsed == null ? null : parsed.packageName;
            PatchTargetValidator.Verdict verdict = PatchTargetValidator.validate(sourceName, pkg);
            if (!verdict.ok()) {
                ModuleLog.line("[patcher] target rejected: " + verdict.rejection + " pkg=" + pkg);
                postFailure(rejectionRes(verdict.rejection));
                return;
            }

            postProgress(ps.reso.instaeclipse.R.string.patcher_status_checking, 0.1f);
            if (!trustedSource(pkg, isBundle ? stagedFiles : Collections.singletonList(input))) return;

            File module = ownApkFile();
            if (module == null || !module.isFile()) {
                ModuleLog.line("[patcher] own apk to embed was not found");
                postFailure(ps.reso.instaeclipse.R.string.patcher_status_module_missing);
                return;
            }

            postProgress(ps.reso.instaeclipse.R.string.patcher_status_patching, 0.15f);
            ModuleLog.line("[patcher] patch start inputBytes=" + input.length() + " pkg=" + pkg
                    + " bundle=" + isBundle);
            File assetsDir = new File(workDir, ASSETS_DIR_NAME);
            //noinspection ResultOfMethodCallIgnored
            assetsDir.mkdirs();
            ensureBouncyCastleProvider();
            File keystore = prepareKeystoreFile(assetsDir);
            long metaLoaderBytes = -1;
            for (String resource : LOADER_RESOURCE_PATHS) {
                File staged = extractAsset(assetsDir, resource);
                if (Constants.META_LOADER_DEX_ASSET_PATH.equals(resource)) {
                    metaLoaderBytes = staged.length();
                }
            }
            try {
                extractAsset(assetsDir, PUBLIC_XML_RESOURCE);
            } catch (IOException e) {
                ModuleLog.line("[patcher] public.xml staging failed (probe-only resource)", e);
            }
            probeClasspathResources();

            PatchSpec.Builder specBuilder = PatchSpec.builder()
                    .outputDir(workDir)
                    .useManager(false)
                    .modules(Collections.singletonList(module))
                    // Built-in defaults of the patch library (see prepareKeystoreFile).
                    .keystore(KeystoreSpec.of(keystore, "123456", "key0", "123456"))
                    .sigBypassLevel(Constants.SIGBYPASS_LV_DISABLE)
                    .forceOverwrite(true)
                    .verbose(false);
            if (isBundle) {
                // The library's own multi-apk path (PatchSpec.apks): the base gets
                // the full injection, split_* files are only re-packed/re-signed.
                specBuilder.apks(stagedFiles);
            } else {
                specBuilder.apk(input);
            }
            PatchSpec spec = specBuilder.build();
            Logger logger = new Logger() {
                @Override public void d(String message) { ModuleLog.probe("[patcher] " + message); }
                @Override public void i(String message) { ModuleLog.line("[patcher] " + message); }
                @Override public void e(String message) { ModuleLog.line("[patcher] error: " + message); }
                @Override public void stage(Stage stage, int index, int total) {
                    if (cancelled.get()) return;
                    int res = stageRes(stage);
                    float fraction = 0.15f + 0.7f * (total <= 0 ? 0f
                            : (float) index / (float) total);
                    postProgress(res, fraction);
                }
            };
            java.util.List<File> outputs = new ApkPatcher(logger, spec).patch();
            if (cancelled.get()) { postCancelled(); return; }
            if (outputs == null || outputs.isEmpty() || !outputs.get(0).isFile()) {
                ModuleLog.line("[patcher] patcher returned no output file");
                postFailure(ps.reso.instaeclipse.R.string.patcher_status_failed,
                        "patcher returned no output");
                return;
            }
            if (isBundle && outputs.size() != stagedFiles.size()) {
                ModuleLog.line("[patcher] patcher bundle output count mismatch outputs="
                        + outputs.size() + " staged=" + stagedFiles.size());
                postFailure(ps.reso.instaeclipse.R.string.patcher_status_failed,
                        "patcher bundle output count mismatch");
                return;
            }
            // Base was staged first, and the library returns outputs in spec
            // order, so outputs.get(0) is the patched base in both paths.
            File patched = outputs.get(0);

            postProgress(ps.reso.instaeclipse.R.string.patcher_status_verifying, 0.9f);
            String verifyDetail = verifyResult(patched, pkg, metaLoaderBytes);
            if (verifyDetail != null) {
                ModuleLog.line("[patcher] verify failed: " + verifyDetail
                        + " file=" + patched.getAbsolutePath());
                postFailure(ps.reso.instaeclipse.R.string.patcher_status_verify_failed,
                        verifyDetail);
                return;
            }
            postProgress(ps.reso.instaeclipse.R.string.patcher_stage_signing, 0.92f);
            String signDetail = sign(outputs, pkg);
            if (signDetail != null) {
                ModuleLog.line("[patcher] signing check failed: " + signDetail);
                postFailure(ps.reso.instaeclipse.R.string.patcher_status_verify_failed, signDetail);
                return;
            }
            ModuleLog.line("[patcher] patch ok output=" + patched.getAbsolutePath()
                    + " bytes=" + patched.length() + " bundle=" + isBundle);

            File successFile = patched;
            if (isBundle) {
                postProgress(ps.reso.instaeclipse.R.string.patcher_stage_packing, 0.95f);
                Map<String, File> replacements = new LinkedHashMap<>();
                for (int i = 0; i < stagedEntries.size(); i++) {
                    replacements.put(stagedEntries.get(i), outputs.get(i));
                }
                File bundleOutput = new File(workDir, PatchTargetValidator.patchedBundleFileName(
                        sourceName, org.lsposed.lspatch.share.LSPConfig.instance.VERSION_CODE));
                PatchInputInspector.writeBundle(input, replacements, bundleOutput);
                String bundleDetail = verifyBundle(bundleOutput, inputInspection);
                if (bundleDetail != null) {
                    ModuleLog.line("[patcher] bundle verify failed: " + bundleDetail
                            + " file=" + bundleOutput.getAbsolutePath());
                    postFailure(ps.reso.instaeclipse.R.string.patcher_status_verify_failed,
                            bundleDetail);
                    return;
                }
                ModuleLog.line("[patcher] bundle ok output=" + bundleOutput.getAbsolutePath()
                        + " bytes=" + bundleOutput.length()
                        + " entries=" + inputInspection.entryCount);
                successFile = bundleOutput;
            }

            boolean saved = outputFolder == null || cancelled.get() || copyToFolder(successFile, outputFolder);
            if (cancelled.get()) { postCancelled(); return; }
            clean(workDir, successFile);
            String version = parsed.versionName == null ? "" : parsed.versionName;
            File success = successFile;
            long code = parsed.getLongVersionCode();
            main.post(() -> listener.onSuccess(success, pkg, version, code, saved));
        } catch (PatchCancelled e) {
            postCancelled();
        } catch (Throwable e) {
            ModuleLog.line("[patcher] patch failed", e);
            if (cancelled.get()) postCancelled();
            else if (PatchInputInspector.isZipCorruption(e)) {
                // Overlapping/corrupt zip input: clean message for the user,
                // the full stack stays in the log above.
                postFailure(ps.reso.instaeclipse.R.string.patcher_err_corrupt);
            } else postFailure(ps.reso.instaeclipse.R.string.patcher_status_failed,
                    shortReason(e));
        }
    }

    /** False when patching has to stop; the listener was told why. */
    private boolean trustedSource(String pkg, List<File> parts) {
        List<PatchSource.Signer> signers = new ArrayList<>();
        try {
            for (File part : parts) {
                if (cancelled.get()) throw new PatchCancelled();
                signers.add(PatchSource.read(part));
            }
        } catch (IOException e) {
            ModuleLog.line("[patcher] target rejected: signature", e);
            postFailure(ps.reso.instaeclipse.R.string.patch_err_signature);
            return false;
        }
        PatchSource.Result r = PatchSource.judge(pkg, signers);
        ModuleLog.line("[patcher] source " + r.answer + " parts=" + parts.size());
        switch (r.answer) {
            case META: return true;
            case ASK:
                if (r.signer.equals(allowedSigner)) return true;
                main.post(() -> listener.onMod(pkg, r.signer));
                return false;
            case MIXED: postFailure(ps.reso.instaeclipse.R.string.patch_err_mixed); return false;
            default: postFailure(ps.reso.instaeclipse.R.string.patch_err_signature); return false;
        }
    }

    /** The picked file, its parts, the patched parts and the new bundle, with room for what is added. */
    static long spaceNeeded(long input, boolean bundle) {
        return (bundle ? 4 : 2) * input + 150L * 1024 * 1024;
    }

    /** Deletes what earlier runs left behind, except {@code keep} and the small loader files. */
    private static void clean(File workDir, File keep) {
        File[] files = workDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.equals(keep) || ASSETS_DIR_NAME.equals(f.getName())) continue;
            if (f.isDirectory()) InstagramFile.clear(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /**
     * Puts this phone's signature on every part. When the installed app still has the public key
     * used before 1.0, the old key hands over, so Android updates it and the login stays. The patch
     * after that no longer mentions the old key, which takes away its last rights.
     * Returns null when Android reads the new signature back, else what went wrong.
     */
    private String sign(List<File> parts, String pkg) throws IOException {
        PatchKey key = PatchKey.loadOrCreate(InstalledInstagram.keyDir(context));
        PatchKey old = null;
        if (!key.sha256().equals(PatchKey.SHARED_SHA256) && CloneTrust.hasSharedKey(context, pkg)) {
            try (InputStream in = context.getAssets().open(KEYSTORE_P12_RESOURCE.substring("assets/".length()))) {
                old = PatchKey.read(in, "123456".toCharArray());
            }
        }
        for (File part : parts) {
            if (cancelled.get()) throw new PatchCancelled();
            ApkResigner.resign(part, key, old);
        }
        ModuleLog.line("[patcher] signed parts=" + parts.size() + " handover=" + (old != null));
        PackageInfo read = context.getPackageManager().getPackageArchiveInfo(
                parts.get(0).getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (read == null || read.signingInfo == null) return "signature unreadable";
        for (android.content.pm.Signature s : read.signingInfo.getApkContentsSigners()) {
            try {
                if (java.util.Arrays.equals(s.toByteArray(), key.certificate.getEncoded())) return null;
            } catch (java.security.cert.CertificateEncodingException e) {
                throw new IOException(e);
            }
        }
        return "signed by another key";
    }

    private static String shortReason(Throwable e) {
        StringBuilder sb = new StringBuilder(e.getClass().getSimpleName());
        String msg = firstLine(e.getMessage());
        if (!msg.isEmpty()) sb.append(": ").append(msg);
        Throwable cause = e.getCause();
        if (cause != null && cause != e) {
            String causeMsg = firstLine(cause.getMessage());
            sb.append(" (").append(cause.getClass().getSimpleName());
            if (!causeMsg.isEmpty()) sb.append(": ").append(causeMsg);
            sb.append(')');
        }
        String detail = sb.toString();
        return detail.length() > 160 ? detail.substring(0, 160) : detail;
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        int nl = s.indexOf('\n');
        return (nl >= 0 ? s.substring(0, nl) : s).trim();
    }

    private File ownApkFile() {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), 0);
            return pi.applicationInfo == null ? null : new File(pi.applicationInfo.sourceDir);
        } catch (Exception e) {
            ModuleLog.line("[patcher] could not locate own apk", e);
            return null;
        }
    }

    private PackageInfo parseApk(File apk) {
        try {
            return context.getPackageManager().getPackageArchiveInfo(
                    apk.getAbsolutePath(), 0);
        } catch (RuntimeException e) {
            ModuleLog.line("[patcher] could not parse apk " + apk.getName(), e);
            return null;
        }
    }

    /**
     * Reopens the patched apk. Returns null when it carries the full embedded
     * payload (manifest, origin, loader dexes and config, at least 3 entries),
     * otherwise a short technical reason naming what is missing. The metaloader
     * counts as present either under its asset path, or as the root entry the
     * library actually writes it under - but only at exactly the staged
     * metaloader asset size; a root dex of any other size still fails.
     */
    private String verifyResult(File patched, String expectedPackage, long metaLoaderBytes) {
        PackageInfo pi = parseApk(patched);
        if (pi == null) return "output apk unreadable";
        if (!expectedPackage.equals(pi.packageName)) {
            return "package mismatch: " + pi.packageName;
        }
        List<String> missing = new ArrayList<>();
        int count = 0;
        try (ZipFile zip = new ZipFile(patched)) {
            ZipEntry origin = zip.getEntry(Constants.ORIGINAL_APK_ASSET_PATH);
            if (origin == null || origin.getSize() <= 0) {
                missing.add(Constants.ORIGINAL_APK_ASSET_PATH);
            }
            ZipEntry loader = zip.getEntry(Constants.LOADER_DEX_ASSET_PATH);
            if (loader == null || loader.getSize() <= 0) {
                missing.add(Constants.LOADER_DEX_ASSET_PATH);
            }
            ZipEntry metaLoader = zip.getEntry(Constants.META_LOADER_DEX_ASSET_PATH);
            boolean namedMetaLoaderOk = metaLoader != null && metaLoader.getSize() > 0;
            ZipEntry rootDex = zip.getEntry(META_LOADER_OUTPUT_ENTRY);
            boolean rootMetaLoaderOk = rootDex != null && metaLoaderBytes > 0
                    && rootDex.getSize() == metaLoaderBytes;
            ModuleLog.line("[patcher] verify metaloader namedBytes="
                    + (metaLoader == null ? -1 : metaLoader.getSize())
                    + " rootClassesDexBytes=" + (rootDex == null ? -1 : rootDex.getSize())
                    + " expectedBytes=" + metaLoaderBytes
                    + " accepted=" + (namedMetaLoaderOk || rootMetaLoaderOk));
            if (!namedMetaLoaderOk && !rootMetaLoaderOk) {
                if (rootDex != null && metaLoaderBytes > 0) {
                    missing.add(META_LOADER_OUTPUT_ENTRY + "(size=" + rootDex.getSize()
                            + "!=" + metaLoaderBytes + ")");
                } else {
                    missing.add(Constants.META_LOADER_DEX_ASSET_PATH);
                }
            }
            if (zip.getEntry(Constants.CONFIG_ASSET_PATH) == null) {
                missing.add(Constants.CONFIG_ASSET_PATH);
            }
            if (zip.getEntry("AndroidManifest.xml") == null) {
                missing.add("AndroidManifest.xml");
            }
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                entries.nextElement();
                count++;
            }
        } catch (IOException e) {
            ModuleLog.line("[patcher] verify could not open output zip", e);
            return "output zip unreadable: " + firstLine(e.getMessage());
        }
        ModuleLog.line("[patcher] verify entries=" + count + " missing=" + missing);
        if (count < 3) missing.add("entries=" + count);
        if (missing.isEmpty()) return null;
        return "missing " + missing + " entries=" + count;
    }

    /**
     * Reopens the written bundle. Returns null when it carries the same number
     * of entries as the picked bundle and every apk entry survived (patched
     * base and re-packed splits included), otherwise a short technical reason.
     * Entry contents are not re-read here; the patched base already passed
     * {@link #verifyResult} before repacking.
     */
    private String verifyBundle(File bundle, PatchInputInspector.Inspection source) {
        List<String> names;
        try {
            names = PatchInputInspector.entryNames(bundle);
        } catch (IOException e) {
            ModuleLog.line("[patcher] bundle verify could not open output zip", e);
            return "output bundle unreadable: " + firstLine(e.getMessage());
        }
        if (names.size() != source.entryCount) {
            return "bundle entries=" + names.size() + " expected=" + source.entryCount;
        }
        for (String apkEntry : source.apkEntries) {
            if (!names.contains(apkEntry)) return "bundle missing " + apkEntry;
        }
        ModuleLog.line("[patcher] bundle verify entries=" + names.size()
                + " apkEntries=" + source.apkEntries);
        return null;
    }

    /**
     * Stages one bundled resource from this app's assets into the cache folder
     * (via a .tmp file + rename, so a half-written file is never used). Skips the
     * copy when a same-size file is already staged.
     */
    private File extractAsset(File assetsDir, String resourcePath) throws IOException {
        String assetPath = resourcePath.substring("assets/".length());
        File dest = new File(assetsDir, assetPath);
        long expected = -1;
        try (AssetFileDescriptor afd = context.getAssets().openFd(assetPath)) {
            expected = afd.getLength();
        } catch (IOException ignored) {
            // Compressed assets have no fd; the copy below still verifies by size.
        }
        if (dest.isFile() && expected >= 0 && dest.length() == expected) return dest;
        File parent = dest.getParentFile();
        if (parent != null) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File tmp = new File(parent, dest.getName() + ".tmp");
        try (InputStream in = context.getAssets().open(assetPath);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[COPY_BUFFER];
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (cancelled.get()) throw new PatchCancelled();
                out.write(buffer, 0, read);
            }
        }
        if (!tmp.renameTo(dest)) {
            throw new IOException("could not stage asset " + resourcePath);
        }
        ModuleLog.line("[patcher] staged " + resourcePath + " bytes=" + dest.length());
        return dest;
    }

    /**
     * Ensures a BouncyCastle provider is registered before the library loads
     * the signing key. The library never registers one itself, and some
     * platforms have no BKS/UBER engine until this provider is present.
     * Where the platform already ships a provider of the same name this is
     * a no-op (insert returns -1); the pre-flight load in
     * {@link #prepareKeystoreFile} is the real gate either way.
     */
    private void ensureBouncyCastleProvider() {
        try {
            int at = Security.insertProviderAt(new BouncyCastleProvider(), 1);
            ModuleLog.line("[patcher] BouncyCastle provider insertAt1 result=" + at);
        } catch (Throwable e) {
            ModuleLog.line("[patcher] BouncyCastle provider registration skipped", e);
        }
    }

    /**
     * Picks the bundled form of the built-in signing key whose format matches
     * the keystore type the library will ask for: its loader opens the file
     * with {@code KeyStore.getInstance(KeyStore.getDefaultType())} and has no
     * type or provider parameter (verified in the patcher jar bytecode).
     * That default differs by platform (PKCS12 on a desktop JDK, a
     * BouncyCastle family type on Android), and a BouncyCastle BKS engine
     * rejects a PKCS12 file with "Wrong version of key store" - so the
     * staged file must be in the runtime default type's format. All forms
     * carry the same key material, converted off-device. The key is the
     * patch library's public built-in key, shipped by design so anyone can
     * patch; it is not a private release key. Defaults (password/alias) are
     * the library's own built-in ones.
     */
    private static String keystoreResourceFor(String defaultType) {
        if ("PKCS12".equalsIgnoreCase(defaultType)) return KEYSTORE_P12_RESOURCE;
        if ("BouncyCastle".equalsIgnoreCase(defaultType)
                || "UBER".equalsIgnoreCase(defaultType)) return KEYSTORE_UBER_RESOURCE;
        return KEYSTORE_BKS_RESOURCE;
    }

    /**
     * Stages the signing key in the format the library's own load will use
     * on this platform, then verifies it with that exact call
     * ({@code KeyStore.getInstance(KeyStore.getDefaultType())}), so a file
     * the signer registration would reject fails here first, with the same
     * stack surfaced through the normal failure path.
     */
    private File prepareKeystoreFile(File assetsDir) throws IOException {
        String defaultType = KeyStore.getDefaultType();
        String resource = keystoreResourceFor(defaultType);
        File staged = extractAsset(assetsDir, resource);
        char[] password = "123456".toCharArray();
        try {
            KeyStore check = KeyStore.getInstance(defaultType);
            try (InputStream in = new java.io.FileInputStream(staged)) {
                check.load(in, password);
            }
            if (!check.containsAlias("key0")) {
                throw new IOException("built-in keystore (type=" + defaultType
                        + ") has no key0 entry");
            }
            ModuleLog.line("[patcher] keystore staged type=" + defaultType
                    + " provider=" + check.getProvider().getName()
                    + " providerClass=" + check.getProvider().getClass().getName()
                    + " resource=" + resource + " bytes=" + staged.length()
                    + " aliasPresent=true");
        } catch (IOException e) {
            ModuleLog.line("[patcher] staged keystore failed to load type="
                    + defaultType + " resource=" + resource, e);
            throw e;
        } catch (Exception e) {
            ModuleLog.line("[patcher] staged keystore failed to load type="
                    + defaultType + " resource=" + resource, e);
            throw new IOException("staged keystore failed to load (type="
                    + defaultType + ")", e);
        }
        return staged;
    }

    /**
     * The library loads the loader dexes and native libs from its own
     * classloader, with no file-based alternative. Probe each resource here so a
     * missing one fails fast (before any corrupt output exists) and is named in
     * the log and the UI detail. public.xml is probe-only: the library treats a
     * missing one as "no attribute ids", so it must not block the patch.
     */
    private void probeClasspathResources() throws IOException {
        ClassLoader classLoader = ApkPatcher.class.getClassLoader();
        for (String resource : LOADER_RESOURCE_PATHS) {
            boolean found = false;
            if (classLoader != null) {
                try (InputStream in = classLoader.getResourceAsStream(resource)) {
                    found = in != null;
                } catch (IOException ignored) {
                    found = false;
                }
            }
            ModuleLog.line("[patcher] classpath " + resource + ": " + (found ? "found" : "MISSING"));
            if (!found) throw new IOException("missing classpath resource " + resource);
        }
        boolean publicXml = false;
        if (classLoader != null) {
            try (InputStream in = classLoader.getResourceAsStream(PUBLIC_XML_RESOURCE)) {
                publicXml = in != null;
            } catch (IOException ignored) {
                publicXml = false;
            }
        }
        ModuleLog.line("[patcher] classpath " + PUBLIC_XML_RESOURCE + ": "
                + (publicXml ? "found" : "MISSING"));
    }

    private void copyUriToFile(Uri uri, File dest) throws IOException {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("openInputStream returned null");
        try (InputStream src = in; OutputStream out = new java.io.FileOutputStream(dest)) {
            byte[] buffer = new byte[COPY_BUFFER];
            int read;
            while ((read = src.read(buffer)) != -1) {
                if (cancelled.get()) throw new PatchCancelled();
                out.write(buffer, 0, read);
            }
        }
    }

    private boolean copyToFolder(File patched, Uri folderUri) {
        try {
            DocumentFile folder = DocumentFile.fromTreeUri(context, folderUri);
            if (folder == null || !folder.canWrite()) return false;
            boolean bundle = PatchTargetValidator.isBundleFileName(patched.getName());
            String name = bundle ? patched.getName()
                    : PatchTargetValidator.patchedFileName(
                            patched.getName(), org.lsposed.lspatch.share.LSPConfig.instance.VERSION_CODE);
            String mime = bundle ? "application/octet-stream"
                    : "application/vnd.android.package-archive";
            DocumentFile target = folder.createFile(mime, name);
            if (target == null) return false;
            try (InputStream in = new java.io.FileInputStream(patched);
                 OutputStream out = context.getContentResolver().openOutputStream(target.getUri())) {
                if (out == null) return false;
                byte[] buffer = new byte[COPY_BUFFER];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (cancelled.get()) throw new PatchCancelled();
                    out.write(buffer, 0, read);
                }
            }
            return true;
        } catch (PatchCancelled e) {
            throw e;
        } catch (Exception e) {
            // The cache copy is still installable; a failed folder copy must not fail the patch.
            ModuleLog.line("[patcher] folder copy failed (cache copy kept)", e);
            return false;
        }
    }

    private int rejectionRes(PatchTargetValidator.Rejection rejection) {
        switch (rejection) {
            case ALREADY_PATCHED:
                return ps.reso.instaeclipse.R.string.patcher_err_already_patched;
            case CORRUPT_INPUT:
                return ps.reso.instaeclipse.R.string.patcher_err_corrupt;
            case UNSUPPORTED_PACKAGE:
                return ps.reso.instaeclipse.R.string.patcher_err_package;
            case MISSING_PACKAGE:
                return ps.reso.instaeclipse.R.string.patcher_err_unreadable;
            case NOT_AN_APK:
            default:
                return ps.reso.instaeclipse.R.string.patcher_err_not_apk;
        }
    }

    private int stageRes(Logger.Stage stage) {
        switch (stage) {
            case READING:
                return ps.reso.instaeclipse.R.string.patcher_stage_reading;
            case SIGNING:
                return ps.reso.instaeclipse.R.string.patcher_stage_signing;
            case REWRITING:
                return ps.reso.instaeclipse.R.string.patcher_stage_rewriting;
            case INJECTING:
                return ps.reso.instaeclipse.R.string.patcher_stage_injecting;
            case EMBEDDING:
                return ps.reso.instaeclipse.R.string.patcher_stage_embedding;
            case WRITING:
                return ps.reso.instaeclipse.R.string.patcher_stage_writing;
            case PACKING_SPLIT:
                return ps.reso.instaeclipse.R.string.patcher_stage_packing;
            case DONE:
            default:
                return ps.reso.instaeclipse.R.string.patcher_stage_done;
        }
    }

    private void postProgress(int statusRes, float fraction) {
        main.post(() -> listener.onProgress(statusRes, fraction));
    }

    private void postFailure(int statusRes) {
        postFailure(statusRes, null);
    }

    private void postFailure(int statusRes, String detail) {
        main.post(() -> listener.onFailure(statusRes, detail));
    }

    private void postCancelled() {
        main.post(listener::onCancelled);
    }

    private static final class PatchCancelled extends RuntimeException { }
}
