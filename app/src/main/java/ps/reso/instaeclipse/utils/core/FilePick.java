package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.util.Locale;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.i18n.I18n;

/**
 * What each file picker accepts. The MIME lists go to the picker so it only offers those files;
 * some file managers ignore them, so {@link #accepts} checks the picked file's name afterwards.
 */
public final class FilePick {

    private FilePick() {}

    /** Fonts: .ttf/.otf have several names, and many file managers call them plain data. */
    public static final String[] FONT_MIMES = {
            "font/ttf", "font/otf", "font/sfnt", "font/collection",
            "application/x-font-ttf", "application/x-font-otf", "application/x-font-truetype",
            "application/x-font-opentype", "application/font-sfnt", "application/vnd.ms-opentype",
            "application/octet-stream",
    };
    public static final String[] FONT_EXTS = {"ttf", "otf", "ttc"};

    public static final String[] IMAGE_EXTS = {"jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "avif"};

    /** Settings backups; older Androids call .json plain data or text. */
    public static final String[] JSON_MIMES = {"application/json", "text/plain", "application/octet-stream"};
    public static final String[] JSON_EXTS = {"json", "txt"};

    public static final String[] ZIP_MIMES = {"application/zip", "application/x-zip-compressed", "application/octet-stream"};
    public static final String[] ZIP_EXTS = {"zip"};

    /** Instagram files: .apk has its own type; .apkm/.apks/.xapk count as data or zip. */
    public static final String[] APP_MIMES = {
            "application/vnd.android.package-archive", "application/octet-stream",
            "application/zip", "application/x-zip-compressed", "application/x-zip",
    };
    public static final String[] APP_EXTS = {"apk", "apkm", "apks", "xapk", "zip"};

    public static final String[] KEY_MIMES = {"application/x-pkcs12", "application/pkcs12", "application/octet-stream"};
    public static final String[] KEY_EXTS = {"p12", "pfx", "keystore", "jks", "bks"};

    /**
     * True if the picked file looks like one of {@code exts}. A name without an extension can't be
     * judged, so it passes and the reader that follows decides.
     */
    public static boolean accepts(Context ctx, Uri uri, String... exts) {
        String ext = extension(displayName(ctx, uri));
        if (ext == null) return true;
        for (String e : exts) if (e.equals(ext)) return true;
        return false;
    }

    /** Images: by type when the provider knows it, else by name. */
    public static boolean acceptsImage(Context ctx, Uri uri) {
        try {
            String type = ctx.getContentResolver().getType(uri);
            if (type != null && type.startsWith("image/")) return true;
        } catch (Throwable ignored) {}
        return accepts(ctx, uri, IMAGE_EXTS);
    }

    /** Short "wrong file" message naming what was expected, e.g. ".ttf or .otf". */
    public static void wrongFile(Context ctx, String expected) {
        try {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx,
                    I18n.t(ctx, R.string.file_pick_wrong_type, expected),
                    android.widget.Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {}
    }

    static String displayName(Context ctx, Uri uri) {
        if (uri == null) return null;
        try (Cursor c = ctx.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null) return n;
            }
        } catch (Throwable ignored) {}
        return uri.getLastPathSegment();
    }

    /** Lower-case extension without the dot, or null when the name has none. */
    static String extension(String name) {
        if (name == null) return null;
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return null;
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        // "document:1234" style ids are not names
        return ext.matches("[a-z0-9]{1,8}") ? ext : null;
    }
}
