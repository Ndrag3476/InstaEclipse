package ps.reso.instaeclipse.mods.media;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.Arrays;
import java.util.HashSet;

import ps.reso.instaeclipse.utils.download.DownloadEngine;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;

/** Publishes only engine-verified files. Failed/cancelled copies remove their own partial output. */
public final class DownloadPublisher {
    private static final Set<String> MEDIA_ROOTS = new HashSet<>(Arrays.asList("Download", "Downloads",
            "Pictures", "DCIM", "Movies", "Music", "Ringtones", "Alarms", "Notifications", "Podcasts", "Audiobooks"));

    static void save(Context ctx, File source, String filename, String mime, String owner,
            DownloadEngine.Cancellation cancellation) throws Exception {
        save(ctx, source, filename, mime, owner, FeatureFlags.downloaderCustomPath,
                FeatureFlags.downloaderUsernameFolder, cancellation);
    }

    /** Companion settings come from its cache; loading a host hook class is never required. */
    static void saveFrame(Context ctx, File source, String filename, String owner,
            DownloadEngine.Cancellation cancellation) throws Exception {
        SharedPreferences settings = ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(ctx);
        String uri = settings.getString("downloaderCustomUri", "");
        boolean usernameFolder = settings.getBoolean("downloaderUsernameFolder", false);
        if (!uri.isEmpty()) {
            saveToSaf(ctx, source, filename, "image/png", uri, owner, usernameFolder, cancellation);
            return;
        }
        save(ctx, source, filename, "image/png", owner,
                settings.getString("downloaderCustomPath", ""), usernameFolder, cancellation);
    }

    static void save(Context ctx, File source, String filename, String mime, String owner,
            String customPath, boolean usernameFolder, DownloadEngine.Cancellation cancellation) throws Exception {
        DownloadFiles.check(cancellation);
        if (!customPath.isEmpty() && !customPath.startsWith("content://")) {
            try {
                saveRaw(ctx, source, new File(customPath), filename, mime, owner, usernameFolder, cancellation);
                return;
            } catch (IOException failure) { DownloadFiles.check(cancellation); /* existing MediaStore path fallback */ }
        }
        if (Build.VERSION.SDK_INT < 29) {
            saveRaw(ctx, source, new File(Environment.getExternalStorageDirectory(), "InstaEclipse"),
                    filename, mime, owner, usernameFolder, cancellation);
            return;
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                mediaStorePath(customPath, Environment.getExternalStorageDirectory().getAbsolutePath(),
                        DownloadFiles.segment(owner, 64), usernameFolder) + typeSuffix(ctx, filename));
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Cannot create gallery item");
        boolean published = false;
        try {
            try (OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("Cannot write gallery item");
                DownloadFiles.copy(source, out, cancellation);
            }
            DownloadFiles.check(cancellation);
            long posted = postDate(ctx, filename);
            stampPostDate(ctx, uri, posted); // the file's date, read by the scan on publish
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (ctx.getContentResolver().update(uri, values, null, null) != 1)
                throw new IOException("Cannot publish gallery item");
            published = true;
            if (posted > 0) {
                try { // galleries sort by "date taken" first; the publish scan leaves it empty
                    values.clear();
                    values.put(MediaStore.MediaColumns.DATE_TAKEN, posted);
                    ctx.getContentResolver().update(uri, values, null, null);
                } catch (RuntimeException ignored) { }
            }
            String shown = filename; // Android may have added " (1)" to a name that exists
            try (android.database.Cursor c = ctx.getContentResolver().query(uri,
                    new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
            } catch (RuntimeException ignored) { }
            ps.reso.instaeclipse.mediacenter.MediaIndex.saved(ctx, shown, uri, mime, source.length(), owner, false);
        } finally {
            if (!published) ctx.getContentResolver().delete(uri, null, null);
        }
    }

    private static void saveRaw(Context ctx, File source, File dir, String filename, String mime,
            String owner, boolean usernameFolder, DownloadEngine.Cancellation cancellation) throws IOException {
        if (usernameFolder && owner != null && !owner.isEmpty())
            dir = new File(dir, DownloadFiles.segment(owner, 64));
        String type = typeFolder(filename, splitByType(ctx));
        if (type != null) dir = new File(dir, type);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create download folder");
        File temp = File.createTempFile(".ie_pending_", ".tmp", dir);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                DownloadFiles.copy(source, out, cancellation);
                out.getFD().sync();
            }
            DownloadFiles.check(cancellation);
            // Reserve a new destination so a failed save never overwrites an existing download.
            File target = new File(dir, filename);
            int suffix = 0;
            while (!target.createNewFile()) {
                if (++suffix > 1000) throw new IOException("Too many duplicate filenames");
                int dot = filename.lastIndexOf('.');
                target = new File(dir, (dot < 0 ? filename : filename.substring(0, dot)) + "_" + suffix
                        + (dot < 0 ? "" : filename.substring(dot)));
            }
            // Replaces the empty reservation in one step. File.renameTo refuses an existing target on
            // some systems (Windows), which sent every custom-folder save to the gallery fallback.
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | RuntimeException failure) {
                target.delete();
                throw new IOException("Cannot publish downloaded file", failure);
            }
            long posted = postDate(ctx, filename);
            if (posted > 0 && !target.setLastModified(posted))
                ps.reso.instaeclipse.utils.log.ModuleLog.line("(InstaEclipse | DL) post date not set on the file");
            MediaScannerConnection.scanFile(ctx, new String[]{target.getAbsolutePath()}, new String[]{mime}, null);
            ps.reso.instaeclipse.mediacenter.MediaIndex.saved(ctx, target.getName(), null, mime, target.length(), owner, false);
        } finally { temp.delete(); }
    }

    /**
     * Whether a save made by Instagram itself (the app unreachable) lands in the folder chosen in
     * the app: one inside Download is reachable through MediaStore without any permission.
     */
    static boolean reachesChosenFolder(String customPath) {
        return reachesChosenFolder(customPath, Environment.getExternalStorageDirectory().getAbsolutePath());
    }

    static boolean reachesChosenFolder(String customPath, String externalRoot) {
        if (customPath == null || !customPath.startsWith(externalRoot + "/")) return false;
        return customPath.substring(externalRoot.length() + 1).split("/")[0].equals("Download");
    }

    static String mediaStorePath(String customPath, String externalRoot, String owner, boolean usernameFolder) {
        String base = "Download/InstaEclipse";
        if (!customPath.isEmpty() && !customPath.startsWith("content://")
                && customPath.startsWith(externalRoot + "/")) {
            String relative = customPath.substring(externalRoot.length() + 1);
            String top = relative.split("/")[0];
            base = MEDIA_ROOTS.contains(top) ? relative : "Download/" + relative;
        }
        if (usernameFolder && owner != null && !owner.isEmpty()) base += "/" + owner;
        return base;
    }

    static Uri saveToSaf(Context ctx, File source, String filename, String mime, String saveUri,
            String owner, boolean usernameFolder, DownloadEngine.Cancellation cancellation) throws Exception {
        DownloadFiles.check(cancellation);
        DocumentFile dir = DocumentFile.fromTreeUri(ctx, Uri.parse(saveUri));
        if (dir == null || !dir.canWrite())
            throw new IOException("SAF folder not writable: was the permission revoked?");
        if (usernameFolder && owner != null && !owner.isEmpty()) {
            String folder = DownloadFiles.segment(owner, 64);
            DocumentFile sub = dir.findFile(folder);
            if (sub == null || !sub.isDirectory()) sub = dir.createDirectory(folder);
            if (sub == null) throw new IOException("Cannot create username sub-folder");
            dir = sub;
        }
        String type = typeFolder(filename, splitByType(ctx));
        if (type != null) {
            DocumentFile sub = dir.findFile(type);
            if (sub == null || !sub.isDirectory()) sub = dir.createDirectory(type);
            if (sub == null) throw new IOException("Cannot create media type sub-folder");
            dir = sub;
        }
        DocumentFile file = dir.createFile(mime, filename);
        if (file == null) throw new IOException("SAF createFile returned null");
        boolean complete = false;
        try {
            try (OutputStream out = ctx.getContentResolver().openOutputStream(file.getUri())) {
                if (out == null) throw new IOException("SAF openOutputStream returned null");
                DownloadFiles.copy(source, out, cancellation);
            }
            DownloadFiles.check(cancellation);
            long size = file.length();
            if (size > 0 && size != source.length()) throw new IOException("Incomplete SAF copy");
            complete = true;
            stampPostDate(ctx, file.getUri(), postDate(ctx, filename));
            String name = file.getName();
            ps.reso.instaeclipse.mediacenter.MediaIndex.saved(ctx, name != null ? name : filename, file.getUri(), mime,
                    source.length(), owner, ps.reso.instaeclipse.mediacenter.MediaIndex.inCompanion(ctx));
            return file.getUri();
        } finally {
            if (!complete) file.delete();
        }
    }

    static final String SPLIT_KEY = "split_media_by_type";
    static final String POST_DATE_KEY = "keep_post_date";

    /** A catalog switch: Instagram's process has the catalog loaded, the companion reads its cache. */
    private static boolean setting(Context ctx, String key) {
        if (ctx != null && ps.reso.instaeclipse.mediacenter.MediaIndex.inCompanion(ctx))
            return ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(ctx).getBoolean(key, false);
        return ps.reso.instaeclipse.utils.feature.FeatureCatalog.on(key);
    }

    private static boolean splitByType(Context ctx) {
        return setting(ctx, SPLIT_KEY);
    }

    private static String typeSuffix(Context ctx, String filename) {
        String type = typeFolder(filename, splitByType(ctx));
        return type == null ? "" : "/" + type;
    }

    /** When the post was shared (ms), read from the media number in the file name; 0 when off or unknown. */
    static long postDate(Context ctx, String filename) {
        if (!setting(ctx, POST_DATE_KEY)) return 0;
        return postDate(filename, System.currentTimeMillis());
    }

    static long postDate(String filename, long now) {
        ps.reso.instaeclipse.mediacenter.MediaName name = ps.reso.instaeclipse.mediacenter.MediaName.parse(filename);
        switch (name.source) {
            case POST: case REEL: case STORY: case HIGHLIGHT:
                return ps.reso.instaeclipse.mediacenter.MediaName.postedAt(name.mediaId, now);
            default:
                return 0; // messages, comments and profile pictures carry no post number
        }
    }

    /**
     * Sets a saved SAF file's date. Android has no SAF call for it; the open file's own path
     * works where the storage allows it, and the file simply keeps today's date where it doesn't.
     */
    private static void stampPostDate(Context ctx, Uri uri, long posted) {
        if (posted <= 0) return;
        try (android.os.ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "rw")) {
            if (pfd == null) return;
            boolean ok = new File("/proc/self/fd/" + pfd.getFd()).setLastModified(posted);
            ps.reso.instaeclipse.utils.log.ModuleLog.line("(InstaEclipse | DL) post date " + (ok ? "set" : "not set") + " on the saved file");
        } catch (Throwable t) {
            ps.reso.instaeclipse.utils.log.ModuleLog.line("(InstaEclipse | DL) post date not set: " + t.getClass().getSimpleName());
        }
    }

    /**
     * Sub-folder for what the file is (posts, Reels, stories, messages, Instants...), read from
     * its name; null when the option is off or the name doesn't say.
     */
    static String typeFolder(String filename, boolean on) {
        if (!on || filename == null) return null;
        switch (ps.reso.instaeclipse.mediacenter.MediaName.parse(filename).source) {
            case POST: return "Posts";
            case REEL: return "Reels";
            case STORY: return "Stories";
            case HIGHLIGHT: return "Highlights";
            case DM: return "Messages";
            case INSTANT: return "Instants";
            case COMMENT: return "Comments";
            case PROFILE: return "Profile pictures";
            default: return null;
        }
    }
}
