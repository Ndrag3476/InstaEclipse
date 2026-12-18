package ps.reso.instaeclipse.utils.patcher;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Pure-Java inspection of the file the user picked for patching, before the
 * patch library ever sees it: single apk vs split bundle, already-patched
 * markers, and zip corruption. Kept free of Android APIs so the rules are
 * unit-testable with temporary zip fixtures.
 *
 * <p>Marker evidence comes from the bundled patch library itself
 * ({@code org.lsposed.lspatch.share.Constants} in
 * {@code app/libs/lspatch-v1.2-492-patcher.jar}): a patched apk carries the
 * original apk nested at {@code assets/lspatch/origin.apk}
 * ({@code ORIGINAL_APK_ASSET_PATH}), plus {@code assets/lspatch/config.json},
 * {@code assets/lspatch/loader.dex}, {@code assets/lspatch/metaloader.dex},
 * embedded modules under {@code assets/lspatch/modules/} and
 * {@code assets/lspatch/migrate.zip}. The origin entry alone is conclusive - 
 * a clean stock apk never nests its own copy - while the remaining markers
 * only reject together (two or more), so one stray entry cannot block a
 * clean apk. Every marker found is reported for the log either way.
 */
public final class PatchInputInspector {

    public enum InputKind {
        SINGLE_APK,
        BUNDLE,
        /** The file does not open as a zip at all and its name is not apk/bundle-like. */
        NOT_A_ZIP,
        /** The file looks like an apk/bundle but is unreadable, duplicated or shapeless. */
        CORRUPT
    }

    // LSPatch markers written into every patched apk (see class javadoc).
    static final String MARKER_ORIGIN = "assets/lspatch/origin.apk";
    static final String MARKER_CONFIG = "assets/lspatch/config.json";
    static final String MARKER_LOADER = "assets/lspatch/loader.dex";
    static final String MARKER_METALOADER = "assets/lspatch/metaloader.dex";
    static final String MARKER_MODULES_PREFIX = "assets/lspatch/modules/";
    static final String MARKER_MIGRATE = "assets/lspatch/migrate.zip";

    private static final String[] MARKERS = {
            MARKER_ORIGIN, MARKER_CONFIG, MARKER_LOADER,
            MARKER_METALOADER, MARKER_MIGRATE
    };

    private PatchInputInspector() { }

    /** What one inspection of the picked file found. */
    public static final class Inspection {
        public final InputKind kind;
        /** Every already-patched marker entry seen (never null, may be empty). */
        public final List<String> markers;
        /** Bundled {@code .apk} entry names in file order; empty for a single apk. */
        public final List<String> apkEntries;
        /** The base apk entry of a bundle, or null when none could be identified. */
        public final String baseEntry;
        public final int entryCount;

        private Inspection(InputKind kind, List<String> markers, List<String> apkEntries,
                String baseEntry, int entryCount) {
            this.kind = kind;
            this.markers = markers;
            this.apkEntries = apkEntries;
            this.baseEntry = baseEntry;
            this.entryCount = entryCount;
        }

        /** True when the markers prove this (or its base) was already patched. */
        public boolean alreadyPatched() {
            return isAlreadyPatchedMarkers(markers);
        }

        static Inspection of(InputKind kind) {
            return new Inspection(kind, Collections.<String>emptyList(),
                    Collections.<String>emptyList(), null, 0);
        }
    }

    /**
     * Opens {@code file} as a zip and classifies it. Only entry names are read
     * (the zip central directory), so this stays cheap on a several-hundred-MB
     * apk; entry contents are never decompressed here.
     *
     * <p>A bundle is recognised by content first - {@code .apk} entries and no
     * root {@code AndroidManifest.xml} - with the picked file's extension
     * ({@code .apks}/{@code .apkm}/{@code .xapk}/{@code .zip}) as the supporting
     * signal, so a bundle renamed to {@code .apk} still works. A single apk
     * (root manifest present, extension {@code .apk} or anything else) keeps the
     * plain single path. Duplicate entry names mean an overlapping/corrupt zip
     * (the library's own zip reader fails on those); a bundle-shaped file with
     * no identifiable base apk is likewise corrupt for our purposes.
     */
    public static Inspection inspect(File file, String sourceName) {
        List<String> names;
        try {
            names = entryNames(file);
        } catch (IOException e) {
            // Not a zip at all: corrupt when the name promised an apk/bundle,
            // a plain "not an apk" otherwise.
            if (PatchTargetValidator.rejectByName(sourceName) == PatchTargetValidator.Rejection.NONE) {
                return Inspection.of(InputKind.CORRUPT);
            }
            return Inspection.of(InputKind.NOT_A_ZIP);
        }
        if (hasDuplicateEntries(names)) {
            return new Inspection(InputKind.CORRUPT, foundMarkers(names),
                    bundleApkEntries(names), pickBaseEntry(bundleApkEntries(names)), names.size());
        }
        List<String> markers = foundMarkers(names);
        List<String> apkEntries = bundleApkEntries(names);
        boolean bundleByName = PatchTargetValidator.isBundleFileName(sourceName);
        boolean hasRootManifest = names.contains("AndroidManifest.xml");
        boolean bundleByContent = !apkEntries.isEmpty() && !hasRootManifest;
        if (bundleByContent) {
            String base = pickBaseEntry(apkEntries);
            if (base == null) {
                return new Inspection(InputKind.CORRUPT, markers, apkEntries, null, names.size());
            }
            return new Inspection(InputKind.BUNDLE, markers, apkEntries, base, names.size());
        }
        if (bundleByName) {
            // A bundle name but nothing bundle-shaped inside (or a nested apk
            // shape we cannot use): report corrupt rather than "not an apk".
            if (hasRootManifest) {
                return new Inspection(InputKind.SINGLE_APK, markers, apkEntries, null, names.size());
            }
            return new Inspection(InputKind.CORRUPT, markers, apkEntries,
                    pickBaseEntry(apkEntries), names.size());
        }
        if (!hasRootManifest) {
            return new Inspection(InputKind.CORRUPT, markers, apkEntries, null, names.size());
        }
        return new Inspection(InputKind.SINGLE_APK, markers,
                Collections.<String>emptyList(), null, names.size());
    }

    /** Every LSPatch marker present among {@code entryNames}, in marker-list order. */
    public static List<String> foundMarkers(Collection<String> entryNames) {
        List<String> found = new ArrayList<>();
        if (entryNames == null) return found;
        Set<String> present = new HashSet<>(entryNames);
        for (String marker : MARKERS) {
            if (present.contains(marker)) found.add(marker);
        }
        for (String name : present) {
            if (name.startsWith(MARKER_MODULES_PREFIX) && name.length() > MARKER_MODULES_PREFIX.length()) {
                found.add(MARKER_MODULES_PREFIX + "*");
                break;
            }
        }
        return found;
    }

    /**
     * Rejection rule for already-patched input: the nested origin apk alone is
     * conclusive; any other combination needs at least two distinct markers.
     */
    public static boolean isAlreadyPatchedMarkers(Collection<String> markers) {
        if (markers == null || markers.isEmpty()) return false;
        if (markers.contains(MARKER_ORIGIN)) return true;
        return markers.size() >= 2;
    }

    /**
     * The {@code .apk} entries that make up a bundle: apk entries that are not
     * the nested payload of an already-patched apk (its origin/module copies).
     */
    public static List<String> bundleApkEntries(Collection<String> entryNames) {
        List<String> apkEntries = new ArrayList<>();
        if (entryNames == null) return apkEntries;
        for (String name : entryNames) {
            if (name == null || name.endsWith("/")) continue;
            if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
            if (MARKER_ORIGIN.equals(name) || name.startsWith(MARKER_MODULES_PREFIX)) continue;
            apkEntries.add(name);
        }
        return apkEntries;
    }

    /**
     * The base apk entry of a bundle: {@code base.apk} when present, otherwise
     * the single apk entry that is neither a {@code split_*} nor a {@code config.*}
     * split. Null when no base can be identified unambiguously.
     */
    public static String pickBaseEntry(List<String> apkEntries) {
        if (apkEntries == null || apkEntries.isEmpty()) return null;
        for (String entry : apkEntries) {
            if ("base.apk".equalsIgnoreCase(baseName(entry))) return entry;
        }
        String candidate = null;
        for (String entry : apkEntries) {
            String base = baseName(entry).toLowerCase(Locale.ROOT);
            if (base.startsWith("split_") || base.startsWith("config.")) continue;
            if (candidate != null) return null;
            candidate = entry;
        }
        return candidate;
    }

    static String baseName(String entryName) {
        if (entryName == null) return "";
        int slash = entryName.lastIndexOf('/');
        return slash >= 0 ? entryName.substring(slash + 1) : entryName;
    }

    static boolean hasDuplicateEntries(Collection<String> entryNames) {
        if (entryNames == null) return false;
        Set<String> seen = new HashSet<>();
        for (String name : entryNames) {
            if (!seen.add(name)) return true;
        }
        return false;
    }

    /** Entry names of a zip file, in central-directory order. */
    public static List<String> entryNames(File zipFile) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipFile zip = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                names.add(entries.nextElement().getName());
            }
        }
        return names;
    }

    /**
     * The first staged bundle apk (base or split) that is already patched or
     * unreadable, or null when every staged apk is a clean single apk. A
     * {@link InputKind#CORRUPT} result is returned as-is so the caller can show
     * the corrupt-input message instead of a generic failure.
     */
    public static Inspection firstAlreadyPatched(Collection<File> stagedApks) {
        if (stagedApks == null) return null;
        for (File staged : stagedApks) {
            Inspection inspection = inspect(staged, staged.getName());
            if (inspection.alreadyPatched() || inspection.kind == InputKind.CORRUPT) {
                return inspection;
            }
        }
        return null;
    }

    /**
     * On-disk file name for one extracted bundle apk, shaped so the patch
     * library treats it as what it is. Evidence from the bundled jar
     * ({@code ApkPatcher.patchOne} bytecode): with more than one apk in the
     * spec, a file whose name starts with {@code split_} (and whose manifest
     * declares no appComponentFactory) is only re-packed/re-signed, while every
     * other file gets the full loader injection. So splits are staged under a
     * {@code split_} name and the base under a name that never starts with
     * {@code split_}. Directory parts are dropped; {@code usedNames} (lowercase)
     * is updated so flattened entries cannot collide.
     */
    public static String stagedPatcherFileName(String entryName, boolean isBase, Set<String> usedNames) {
        String base = baseName(entryName);
        if (base.isEmpty()) base = "split.apk";
        String lower = base.toLowerCase(Locale.ROOT);
        String staged;
        if (isBase) {
            staged = lower.startsWith("split_") ? "base-" + base : base;
        } else {
            staged = lower.startsWith("split_") ? base : "split_" + base;
        }
        String unique = staged;
        int n = 1;
        while (!usedNames.add(unique.toLowerCase(Locale.ROOT))) {
            String stem = staged;
            String suffix = "";
            int dot = staged.lastIndexOf('.');
            if (dot > 0) {
                stem = staged.substring(0, dot);
                suffix = staged.substring(dot);
            }
            unique = stem + "-" + (++n) + suffix;
        }
        return unique;
    }

    /** A whole Instagram bundle unpacks to a few hundred MB. */
    static final long MAX_UNPACKED_BYTES = 2L << 30;

    /** Refuses a file made to fill the storage: too big unpacked by its own table. */
    static void checkUnpackedSize(ZipFile zip, long max) throws IOException {
        long total = 0;
        for (java.util.Enumeration<? extends ZipEntry> all = zip.entries(); all.hasMoreElements(); ) {
            long size = all.nextElement().getSize();
            if (size < 0 || size > max - total) throw new IOException("bundle unpacks to more than " + max + " bytes");
            total += size;
        }
    }

    /** Copies one zip entry of {@code zipFile} to {@code dest} (streamed), never more than its declared size. */
    public static void extractEntry(File zipFile, String entryName, File dest) throws IOException {
        try (ZipFile zip = new ZipFile(zipFile)) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) throw new IOException("bundle entry missing: " + entryName);
            checkUnpackedSize(zip, MAX_UNPACKED_BYTES);
            long left = entry.getSize();
            File parent = dest.getParentFile();
            if (parent != null) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try (InputStream in = zip.getInputStream(entry);
                 OutputStream out = new FileOutputStream(dest)) {
                byte[] buffer = new byte[256 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if ((left -= read) < 0) throw new IOException("bundle entry is larger than declared: " + entryName);
                    out.write(buffer, 0, read);
                }
            }
        }
    }

    /**
     * Writes the output bundle: every entry of {@code sourceBundle} in its
     * original order and under its original name, with the entries present in
     * {@code replacementsByEntry} swapped for the replacement files (the
     * patcher outputs) and every other entry copied verbatim. Non-apk bundle
     * metadata (manifests, icons, bundle config) therefore survives untouched.
     */
    public static void writeBundle(File sourceBundle, Map<String, File> replacementsByEntry,
            File dest) throws IOException {
        Map<String, File> replacements = replacementsByEntry == null
                ? Collections.<String, File>emptyMap() : replacementsByEntry;
        File parent = dest.getParentFile();
        if (parent != null) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (ZipFile zip = new ZipFile(sourceBundle);
             ZipOutputStream out = new ZipOutputStream(new FileOutputStream(dest))) {
            // Apks are compressed already; doing it again only costs time.
            out.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                out.putNextEntry(new ZipEntry(name));
                File replacement = replacements.get(name);
                if (replacement != null) {
                    copyFile(replacement, out);
                } else if (!entry.isDirectory()) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        copyStream(in, out);
                    }
                }
                out.closeEntry();
            }
        }
    }

    static void copyFile(File file, OutputStream out) throws IOException {
        try (InputStream in = new java.io.FileInputStream(file)) {
            copyStream(in, out);
        }
    }

    static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[256 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
    }

    /**
     * True when a failure thrown while reading/patching the input is the zip
     * overlap/corruption family (for example the library's "Failed to read zip
     * … Cannot read entry 'assets/lspatch/origin.apk' … overlaps with …"), as
     * opposed to an unrelated I/O failure such as a full disk. Walks the cause
     * chain so wrapped forms match too.
     */
    public static boolean isZipCorruption(Throwable error) {
        Throwable current = error;
        while (current != null && current != current.getCause()) {
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("overlaps with")
                        || lower.contains("cannot read entry")
                        || lower.contains("failed to read zip")
                        || lower.contains("invalid zip")
                        || lower.contains("zip file")
                        || lower.contains("not a valid apk")
                        || lower.contains("duplicate entry")
                        || lower.contains("malformed zip")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
}
