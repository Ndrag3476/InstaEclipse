package ps.reso.instaeclipse.ui.mediacenter;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

import ps.reso.instaeclipse.mediacenter.MediaIndexDb;
import ps.reso.instaeclipse.mediacenter.MediaItem;

/**
 * Moves files into the locked folder and back. Locked files live in the companion's own storage
 * (no other app, gallery or file manager can open them, and they are left out of backups); the
 * original is deleted once the copy is complete. Moving out writes the file back into the
 * download folder. Background threads only.
 */
final class MediaLocker {

    static final String DIR = "locked";

    private MediaLocker() {}

    static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), DIR);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** Returns how many were moved in; the rest stay where they were. */
    static int lock(Context ctx, List<MediaItem> items) {
        ContentResolver cr = ctx.getContentResolver();
        MediaIndexDb db = MediaIndexDb.get(ctx);
        int done = 0;
        for (MediaItem it : items) {
            if (it.failed() || it.locked) continue;
            Uri from = MediaThumbs.firstReadable(cr, it);
            if (from == null) continue;
            File to = new File(dir(ctx), it.id + "_" + safe(it.name));
            try {
                long n;
                try (InputStream in = cr.openInputStream(from); OutputStream out = new FileOutputStream(to)) {
                    if (in == null) throw new java.io.IOException("no stream");
                    n = copy(in, out);
                }
                if (n <= 0 || (it.size > 0 && n != it.size)) throw new java.io.IOException("short copy");
                if (!MediaFolders.delete(ctx, it)) throw new java.io.IOException("original stays");
                MediaThumbs.forget(it);
                db.setLocked(it.id, to.getAbsolutePath(), null);
                done++;
            } catch (Throwable t) {
                //noinspection ResultOfMethodCallIgnored
                to.delete();
            }
        }
        return done;
    }

    /** Moves locked files back into the download folder; returns how many, or -1 without a folder. */
    static int unlock(Context ctx, List<MediaItem> items) {
        Uri tree = MediaFolders.writableTree(ctx);
        if (tree == null) return -1;
        ContentResolver cr = ctx.getContentResolver();
        MediaIndexDb db = MediaIndexDb.get(ctx);
        int done = 0;
        for (MediaItem it : items) {
            if (!it.locked || it.lockedPath == null) continue;
            File from = new File(it.lockedPath);
            if (!from.isFile()) continue;
            Uri made = null;
            try {
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                made = DocumentsContract.createDocument(cr, parent, it.mime != null ? it.mime : "application/octet-stream", it.name);
                if (made == null) continue;
                long n;
                try (InputStream in = new FileInputStream(from); OutputStream out = cr.openOutputStream(made)) {
                    if (out == null) throw new java.io.IOException("no stream");
                    n = copy(in, out);
                }
                if (n != from.length()) throw new java.io.IOException("short copy");
                MediaThumbs.forget(it);
                db.setLocked(it.id, null, made.toString());
                //noinspection ResultOfMethodCallIgnored
                from.delete();
                done++;
            } catch (Throwable t) {
                if (made != null) try { DocumentsContract.deleteDocument(cr, made); } catch (Throwable ignored) { }
            }
        }
        return done;
    }

    private static long copy(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[64 * 1024];
        long n = 0;
        for (int r; (r = in.read(buf)) > 0; ) { out.write(buf, 0, r); n += r; }
        out.flush();
        return n;
    }

    private static String safe(String name) {
        String s = name == null ? "file" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        return s.length() > 120 ? s.substring(s.length() - 120) : s;
    }
}
