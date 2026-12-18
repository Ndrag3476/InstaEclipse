package ps.reso.instaeclipse.utils.crash;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * Lives in the companion app. A hooked Instagram process hands it a finished crash report
 * (see {@link CrashReporter}) and the companion writes it into the folder the user picked
 * ({@code crashReportUri}), else the download folder ({@code downloaderCustomUri}), else
 * {@code Download/InstaEclipse/Crash reports}.
 *
 * <p>Only supported Instagram packages may call it, by package name like {@code LogMirrorProvider}:
 * the worst a caller can do is drop a size-capped text file into the crash folder.
 */
public class CrashReportProvider extends ContentProvider {

    public static final String AUTHORITY = CommonUtils.MY_PACKAGE_NAME + ".crashreport";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);
    public static final String METHOD_REPORT = "report";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_RAW = "raw";
    public static final String RESULT_SAVED = "saved";
    public static final String RESULT_DISABLED = "disabled";
    public static final String RESULT_PATH = "path";
    /** Report text cap in chars. Bundles carry strings as UTF-16 and a binder call is limited
     *  to ~1 MB, so text (≤ 320 KB on the wire) + raw tombstone (≤ 256 KB) stays well under it. */
    public static final int MAX_TEXT_CHARS = 160_000;
    public static final int MAX_RAW_BYTES = 256 * 1024;

    public static final String PREF_ENABLED = "crashReports";
    /** The next native crash may bring its raw file, then this is off again. */
    public static final String PREF_RAW_ONCE = "crashRawOnce";
    public static final String PREF_URI = "crashReportUri";
    public static final String PREF_PATH = "crashReportPath";
    public static final String SUBFOLDER = "Crash reports";

    private static final Pattern NAME = Pattern.compile("crash_[A-Za-z0-9._-]{1,120}");
    private static final int MAX_PER_HOUR = 30;
    /** Per caller, so one misbehaving package can't use up the budget of the others. */
    private static final java.util.Map<String, ArrayDeque<Long>> recent = new java.util.HashMap<>();

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        Bundle out = new Bundle();
        Context ctx = getContext();
        if (ctx == null || !METHOD_REPORT.equals(method) || extras == null) return out;
        String caller = callerPackage(ctx);
        if (caller == null) throw new SecurityException("caller is not a trusted Instagram package");

        SharedPreferences prefs = CommonUtils.companionCache(ctx);
        if (!prefs.getBoolean(PREF_ENABLED, true)) {
            out.putBoolean(RESULT_DISABLED, true);
            return out;
        }

        String name = extras.getString(EXTRA_NAME);
        String text = extras.getString(EXTRA_TEXT);
        byte[] raw = extras.getByteArray(EXTRA_RAW);
        if (name == null || !NAME.matcher(name).matches() || text == null) return out;
        text = capText(text);
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        raw = allowedRaw(raw, prefs.getBoolean(PREF_RAW_ONCE, false));
        if (!allow(caller)) return out;

        long token = Binder.clearCallingIdentity();
        try {
            String path = save(ctx, prefs, name, body, raw);
            if (path != null) {
                out.putBoolean(RESULT_SAVED, true);
                out.putString(RESULT_PATH, path);
                if (raw != null) prefs.edit().putBoolean(PREF_RAW_ONCE, false).apply();
            } else {
                // Instagram keeps the report pending and retries on its next start.
                warn("report " + name + " from " + caller + " could not be saved anywhere", null);
            }
        } catch (Throwable t) {
            warn("report " + name + " from " + caller + " failed", t);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
        return out;
    }

    /**
     * Companion-side entry for reports collected with root ({@code RootActions.collectCrashes}):
     * same name check, size cap and folders as a report handed over by Instagram.
     *
     * @return where it was saved, or {@code null} (logged) when it wasn't.
     */
    @Nullable
    public static String saveCollected(Context ctx, String name, String text) {
        if (ctx == null || name == null || !NAME.matcher(name).matches() || text == null) {
            warn("collected report rejected: bad name " + name, null);
            return null;
        }
        SharedPreferences prefs = CommonUtils.companionCache(ctx);
        String path = save(ctx, prefs, name, capText(text).getBytes(StandardCharsets.UTF_8), null);
        if (path == null) warn("collected report " + name + " could not be saved anywhere", null);
        return path;
    }

    public static boolean isEnabled(Context ctx) {
        return CommonUtils.companionCache(ctx).getBoolean(PREF_ENABLED, true);
    }

    /** The raw file only when the user asked for this one: it can hold pieces of Instagram's memory. */
    @Nullable
    static byte[] allowedRaw(@Nullable byte[] raw, boolean askedFor) {
        return askedFor && raw != null && raw.length <= MAX_RAW_BYTES ? raw : null;
    }

    /** Caps at MAX_TEXT_CHARS without splitting a surrogate pair. */
    static String capText(String text) {
        if (text.length() <= MAX_TEXT_CHARS) return text;
        int end = Character.isHighSurrogate(text.charAt(MAX_TEXT_CHARS - 1)) ? MAX_TEXT_CHARS - 1 : MAX_TEXT_CHARS;
        return text.substring(0, end) + "\n… (truncated)\n";
    }

    private static void warn(String msg, @Nullable Throwable t) {
        android.util.Log.w("InstaEclipse", "[CrashReports] " + msg, t);
        try {
            ps.reso.instaeclipse.utils.log.ModuleLog.line("(CrashReports) " + msg, t);
        } catch (Throwable ignored) {
            // Logging not initialised in this process (provider started without the activity).
        }
    }

    private static synchronized boolean allow(String caller) {
        long now = System.currentTimeMillis();
        ArrayDeque<Long> recent = CrashReportProvider.recent.computeIfAbsent(caller, k -> new ArrayDeque<>());
        while (!recent.isEmpty() && now - recent.peekFirst() > 3_600_000L) recent.pollFirst();
        if (recent.size() >= MAX_PER_HOUR) return false;
        recent.addLast(now);
        return true;
    }

    /**
     * The trusted Instagram/clone package behind the Binder caller: package name plus the pinned
     * or official signing key, the same check as settings sync and downloads.
     */
    @Nullable
    private static String callerPackage(Context ctx) {
        return ps.reso.instaeclipse.utils.core.IpcSecurity.supportedCallerPackage(ctx, Binder.getCallingUid());
    }

    @Nullable
    private static String save(Context ctx, SharedPreferences prefs, String name, byte[] body, @Nullable byte[] raw) {
        for (String key : new String[]{PREF_URI, "downloaderCustomUri"}) {
            String tree = prefs.getString(key, null);
            if (tree == null || tree.isEmpty()) continue;
            String path = saveToTree(ctx, Uri.parse(tree), name, body, raw);
            if (path != null) return path;
        }
        return saveToDownloads(ctx, name, body, raw);
    }

    @Nullable
    private static String saveToTree(Context ctx, Uri tree, String name, byte[] body, @Nullable byte[] raw) {
        try {
            DocumentFile root = DocumentFile.fromTreeUri(ctx, tree);
            if (root == null || !root.canWrite()) return null;
            DocumentFile dir = root.findFile(SUBFOLDER);
            if (dir == null || !dir.isDirectory()) dir = root.createDirectory(SUBFOLDER);
            if (dir == null) return null;
            ContentResolver cr = ctx.getContentResolver();
            DocumentFile txt = dir.createFile("text/plain", name + ".txt");
            if (txt == null) {
                warn("cannot create " + name + ".txt in the chosen folder", null);
                return null;
            }
            if (!write(cr, txt.getUri(), body)) {
                // Don't leave an empty report behind before trying the next folder.
                if (!txt.delete()) warn("could not remove the empty " + name + ".txt", null);
                return null;
            }
            if (raw != null) {
                DocumentFile pb = dir.createFile("application/octet-stream", name + ".tombstone.pb.gz");
                if (pb == null || !write(cr, pb.getUri(), raw)) {
                    warn("tombstone for " + name + " not saved (report text was)", null);
                    if (pb != null) pb.delete();
                }
            }
            return SUBFOLDER + "/" + name + ".txt";
        } catch (Throwable t) {
            warn("saving to the chosen folder failed", t);
            return null;
        }
    }

    @Nullable
    private static String saveToDownloads(Context ctx, String name, byte[] body, @Nullable byte[] raw) {
        String rel = Environment.DIRECTORY_DOWNLOADS + "/InstaEclipse/" + SUBFOLDER;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = ctx.getContentResolver();
            if (!insertDownload(cr, rel, name + ".txt", "text/plain", body)) return null;
            if (raw != null) insertDownload(cr, rel, name + ".tombstone.pb.gz", "application/octet-stream", raw);
            return rel + "/" + name + ".txt";
        }
        // API 28: no scoped Downloads insert without storage permission; keep it in the companion.
        File dir = new File(ctx.getExternalFilesDir(null) != null ? ctx.getExternalFilesDir(null) : ctx.getFilesDir(), SUBFOLDER);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        try (OutputStream os = new FileOutputStream(new File(dir, name + ".txt"))) {
            os.write(body);
        } catch (Throwable t) {
            return null;
        }
        if (raw != null) {
            try (OutputStream os = new FileOutputStream(new File(dir, name + ".tombstone.pb.gz"))) {
                os.write(raw);
            } catch (Throwable ignored) { }
        }
        return new File(dir, name + ".txt").getAbsolutePath();
    }

    private static boolean insertDownload(ContentResolver cr, String rel, String file, String mime, byte[] data) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false;
        Uri uri = null;
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, file);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, rel);
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null || !write(cr, uri, data)) {
                if (uri != null) cr.delete(uri, null, null);
                return false;
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            cr.update(uri, done, null, null);
            return true;
        } catch (Throwable t) {
            warn("Downloads insert of " + file + " failed", t);
            try { if (uri != null) cr.delete(uri, null, null); } catch (Throwable ignored) { }
            return false;
        }
    }

    private static boolean write(ContentResolver cr, Uri uri, byte[] data) {
        try (OutputStream os = cr.openOutputStream(uri, "w")) {
            if (os == null) return false;
            os.write(data);
            return true;
        } catch (Throwable t) {
            warn("write failed", t);
            return false;
        }
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
                        @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return null;
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
                      @Nullable String[] selectionArgs) {
        return 0;
    }
}
