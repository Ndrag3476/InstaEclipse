package ps.reso.instaeclipse.ui.mediacenter;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;

import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * "Show in gallery": whether downloads appear in the phone's gallery and photo apps. Off puts a
 * .nomedia file in each download folder the companion may write to and asks Android to look at
 * the files there again, so the gallery drops them; on removes it and they come back. The files
 * themselves never move and still show in the Media Center. Background threads only.
 */
final class MediaGallery {

    static final String PREF = "mcShowInGallery";
    private static final String NOMEDIA = ".nomedia";
    private static final int MAX_SCAN = 3000;

    private MediaGallery() {}

    static boolean shown(Context ctx) {
        return CommonUtils.companionCache(ctx).getBoolean(PREF, true);
    }

    /** Applies the choice to every folder; false when there is no folder it may write to. */
    static boolean apply(Context ctx, boolean show) {
        CommonUtils.companionCache(ctx).edit().putBoolean(PREF, show).apply();
        Uri tree = MediaFolders.writableTree(ctx);
        if (tree == null) return false;
        ContentResolver cr = ctx.getContentResolver();
        List<String> paths = new ArrayList<>();
        try {
            String root = DocumentsContract.getTreeDocumentId(tree);
            String marker = null;
            walk(cr, tree, root, 0, paths);
            try (Cursor c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, root),
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null)) {
                while (c != null && c.moveToNext()) if (NOMEDIA.equals(c.getString(1))) marker = c.getString(0);
            }
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, root);
            if (!show && marker == null) DocumentsContract.createDocument(cr, parent, "application/octet-stream", NOMEDIA);
            if (show && marker != null) DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, marker));
        } catch (Throwable t) {
            return false;
        }
        rescan(ctx, paths);
        return true;
    }

    /** After a folder scan: new downloads in a hidden folder leave the gallery too. */
    static void keepHidden(Context ctx) {
        if (shown(ctx)) return;
        apply(ctx, false);
    }

    private static void rescan(Context ctx, List<String> paths) {
        if (paths.isEmpty()) return;
        if (paths.size() > MAX_SCAN) paths = paths.subList(0, MAX_SCAN);
        try { MediaScannerConnection.scanFile(ctx.getApplicationContext(), paths.toArray(new String[0]), null, null); }
        catch (Throwable ignored) { }
    }

    /** File paths of the media in a folder on the phone's own storage ("primary:..."), at most 4 levels down. */
    private static void walk(ContentResolver cr, Uri tree, String docId, int depth, List<String> out) {
        if (depth > 4 || out.size() > MAX_SCAN) return;
        try (Cursor c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId),
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (id == null || name == null || name.startsWith(".")) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) { walk(cr, tree, id, depth + 1, out); continue; }
                String path = path(id);
                if (path != null) out.add(path);
            }
        }
    }

    /** "primary:Download/InstaEclipse/a.jpg" -> its file path; null for other storage (SD cards). */
    static String path(String docId) {
        if (docId == null || !docId.startsWith("primary:")) return null;
        return Environment.getExternalStorageDirectory().getAbsolutePath() + "/" + docId.substring("primary:".length());
    }
}
