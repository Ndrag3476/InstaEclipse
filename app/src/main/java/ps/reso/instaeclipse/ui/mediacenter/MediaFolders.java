package ps.reso.instaeclipse.ui.mediacenter;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import ps.reso.instaeclipse.mediacenter.MediaIndexDb;
import ps.reso.instaeclipse.mediacenter.MediaItem;
import ps.reso.instaeclipse.mediacenter.MediaName;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * The folders the Media Center may read: the download folder chosen in the app and any folder the
 * user let it open (Download/InstaEclipse, where Instagram saves when no folder is chosen). All
 * through the folder permission Android gave for that folder (no storage permission).
 */
final class MediaFolders {

    static final String PREF = ps.reso.instaeclipse.utils.download.SafGrants.MEDIA_CENTER_FOLDERS;
    /** Download/InstaEclipse on the phone's own storage, to open the folder picker there. */
    static final Uri DEFAULT_FOLDER = Uri.parse(
            "content://com.android.externalstorage.documents/document/primary%3ADownload%2FInstaEclipse");
    private static final Set<String> SKIP = new HashSet<>(java.util.Arrays.asList("exports", "chats", "comments", "backups"));

    private MediaFolders() {}

    /** Folder trees the companion still holds a permission for. */
    static List<Uri> trees(Context ctx) {
        SharedPreferences prefs = CommonUtils.companionCache(ctx);
        Set<String> wanted = new LinkedHashSet<>(prefs.getStringSet(PREF, new HashSet<>()));
        String chosen = prefs.getString("downloaderCustomUri", "");
        if (!chosen.isEmpty()) wanted.add(chosen);
        Set<String> held = new HashSet<>();
        for (UriPermission p : ctx.getContentResolver().getPersistedUriPermissions())
            if (p.isReadPermission()) held.add(p.getUri().toString());
        List<Uri> out = new ArrayList<>();
        for (String w : wanted) if (held.contains(w)) out.add(Uri.parse(w));
        return out;
    }

    static void add(Context ctx, Uri tree) {
        SharedPreferences prefs = CommonUtils.companionCache(ctx);
        Set<String> s = new LinkedHashSet<>(prefs.getStringSet(PREF, new HashSet<>()));
        s.add(tree.toString());
        prefs.edit().putStringSet(PREF, s).apply();
    }

    /** True once the companion may open Download/InstaEclipse (or a folder holding it). */
    static boolean holdsDefault(Context ctx) {
        for (Uri t : trees(ctx)) {
            try {
                String id = DocumentsContract.getTreeDocumentId(t);
                if (id != null && ("primary:Download/InstaEclipse".equalsIgnoreCase(id)
                        || "primary:Download".equalsIgnoreCase(id) || "primary:".equalsIgnoreCase(id))) return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /** True when files saved by Instagram itself may be unreadable here (no folder for them). */
    static boolean needsAccess(Context ctx, List<MediaItem> items) {
        if (trees(ctx).isEmpty()) return true; // older downloads can only be found in a folder
        for (MediaItem it : items) if (!it.failed() && it.uri == null) return true;
        return false;
    }

    /** Walks every folder and brings the index up to date with the files there; returns how many it found. */
    static int scan(Context ctx) {
        MediaIndexDb db = MediaIndexDb.get(ctx);
        int found = 0;
        for (Uri tree : trees(ctx)) {
            Set<String> names = new HashSet<>();
            try {
                walk(ctx.getContentResolver(), tree, DocumentsContract.getTreeDocumentId(tree), 0, db, tree.toString(), names);
                db.forgetMissing(tree.toString(), names);
                found += names.size();
            } catch (Throwable ignored) { }
        }
        db.purgeRetries(System.currentTimeMillis());
        return found;
    }

    private static void walk(ContentResolver cr, Uri tree, String docId, int depth, MediaIndexDb db, String folder,
                             Set<String> names) {
        if (depth > 4) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = cr.query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null || name.startsWith(".")) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (!SKIP.contains(name.toLowerCase(Locale.ROOT))) walk(cr, tree, id, depth + 1, db, folder, names);
                    continue;
                }
                if (MediaName.kindOfMime(mime) == MediaName.Kind.OTHER && MediaName.parse(name).kind == MediaName.Kind.OTHER) continue;
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                db.found(name, doc.toString(), mime, c.isNull(3) ? 0 : c.getLong(3), c.isNull(4) ? 0 : c.getLong(4), folder);
                names.add(name);
            }
        }
    }

    /** Deletes a file the companion can write; false when it can't (yet). */
    static boolean delete(Context ctx, MediaItem it) {
        try {
            if (it.uri != null) {
                Uri u = Uri.parse(it.uri);
                if (DocumentsContract.isDocumentUri(ctx, u)) return DocumentsContract.deleteDocument(ctx.getContentResolver(), u);
                return ctx.getContentResolver().delete(u, null, null) > 0;
            }
            if (it.savedUri != null) return ctx.getContentResolver().delete(Uri.parse(it.savedUri), null, null) > 0;
        } catch (Throwable ignored) { }
        return false;
    }
}
