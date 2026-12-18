package ps.reso.instaeclipse.utils.patcher;

import java.util.List;
import java.util.Locale;

import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * Pure checks for the non-root patcher flow: which file may be patched and which
 * package it must declare. Kept free of Android APIs so the rules are unit-testable
 * without a device.
 */
public final class PatchTargetValidator {

    public enum Rejection {
        NONE,
        NOT_AN_APK,
        ALREADY_PATCHED,
        CORRUPT_INPUT,
        UNSUPPORTED_PACKAGE,
        MISSING_PACKAGE
    }

    private PatchTargetValidator() { }

    /** Result of validating a candidate target before any patching starts. */
    public static final class Verdict {
        public final Rejection rejection;
        public final String packageName;

        private Verdict(Rejection rejection, String packageName) {
            this.rejection = rejection;
            this.packageName = packageName;
        }

        public boolean ok() {
            return rejection == Rejection.NONE;
        }

        static Verdict reject(Rejection rejection) {
            return new Verdict(rejection, null);
        }

        static Verdict accept(String packageName) {
            return new Verdict(Rejection.NONE, packageName);
        }
    }

    /**
     * Validates the picked file by name and the package parsed from its manifest.
     * A single base {@code .apk} and a split bundle ({@code .apks}, {@code .apkm},
     * {@code .xapk}, {@code .zip}) both pass the name check: the bundle contents are
     * verified by {@link PatchInputInspector} and only the bundle's base apk package
     * is validated here. Callers pass the base apk's package for bundles.
     */
    public static Verdict validate(String fileName, String packageName) {
        Rejection byName = rejectByName(fileName);
        if (byName != Rejection.NONE) return Verdict.reject(byName);
        if (packageName == null || packageName.isEmpty()) return Verdict.reject(Rejection.MISSING_PACKAGE);
        if (!isSupported(packageName, CommonUtils.SUPPORTED_PACKAGES)) {
            return Verdict.reject(Rejection.UNSUPPORTED_PACKAGE);
        }
        return Verdict.accept(packageName);
    }

    /**
     * Extension check only; {@link Rejection#NONE} means the name looks like a base
     * apk or a split bundle. Content inspection ({@link PatchInputInspector}) makes
     * the final single-vs-bundle call, so a bundle saved under a plain {@code .apk}
     * name (or a single apk under a bundle name) is still handled by its contents.
     */
    public static Rejection rejectByName(String fileName) {
        if (fileName == null) return Rejection.NOT_AN_APK;
        String name = fileName.trim().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".apk") && !isBundleFileName(name)) {
            return Rejection.NOT_AN_APK;
        }
        return Rejection.NONE;
    }

    /** True for names that conventionally hold a split bundle (a zip of apks). */
    public static boolean isBundleFileName(String fileName) {
        if (fileName == null) return false;
        String name = fileName.trim().toLowerCase(Locale.ROOT);
        return name.endsWith(".apks") || name.endsWith(".apkm")
                || name.endsWith(".xapk") || name.endsWith(".zip");
    }

    public static boolean isSupported(String packageName, List<String> supported) {
        return packageName != null && supported != null && supported.contains(packageName);
    }

    /**
     * File name for the patched output in the user-chosen folder. Mirrors the patch
     * library's own {@code <base>-<lspatchVersionCode>-lspatched.apk} shape closely
     * enough that the two never collide in the same folder.
     */
    public static String patchedFileName(String sourceName, int patchVersionCode) {
        return patchedBaseName(sourceName, patchVersionCode) + "-InstaEclipse.apk";
    }

    /**
     * File name for the patched bundle output. Same sanitised, versioned shape as
     * {@link #patchedFileName} but strips any bundle extension and always ends in
     * {@code .apks}, whatever extension ({@code .apkm}/{@code .xapk}/{@code .zip})
     * the picked bundle arrived with.
     */
    public static String patchedBundleFileName(String sourceName, int patchVersionCode) {
        return patchedBaseName(sourceName, patchVersionCode) + "-InstaEclipse.apks";
    }

    private static String patchedBaseName(String sourceName, int patchVersionCode) {
        String base = sourceName == null ? "instagram" : sourceName.trim();
        String lower = base.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".apk")) {
            base = base.substring(0, base.length() - 4);
        } else if (lower.endsWith(".apks") || lower.endsWith(".apkm")
                || lower.endsWith(".xapk")) {
            base = base.substring(0, base.length() - 5);
        } else if (lower.endsWith(".zip")) {
            base = base.substring(0, base.length() - 4);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            boolean keep = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            sb.append(keep ? c : '_');
        }
        String clean = sb.toString();
        while (clean.startsWith(".")) clean = clean.substring(1);
        if (clean.isEmpty()) clean = "instagram";
        return clean + "-" + patchVersionCode;
    }
}
