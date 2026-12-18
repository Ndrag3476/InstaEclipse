package ps.reso.instaeclipse.mediacenter;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Media Center's index, in the companion's private storage (never backed up, never sent
 * anywhere). One row per downloaded file, keyed by its file name, plus what Instagram knew about
 * the post when it was downloaded (its date, caption, short code and the downloading account),
 * keyed by the media number, so a file saved by the companion and the note sent by Instagram
 * meet whichever arrives first.
 */
public final class MediaIndexDb extends SQLiteOpenHelper {

    public static final String NAME = "media_center.db";
    private static final int VERSION = 1;
    private static volatile MediaIndexDb instance;

    public static MediaIndexDb get(Context ctx) {
        if (instance == null) {
            synchronized (MediaIndexDb.class) {
                if (instance == null) instance = new MediaIndexDb(ctx.getApplicationContext(), NAME);
            }
        }
        return instance;
    }

    /** A database of its own (tests). */
    public static MediaIndexDb open(Context ctx, String name) {
        return new MediaIndexDb(ctx, name);
    }

    private MediaIndexDb(Context ctx, String name) {
        super(ctx, name, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE items (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE,"
                + " uri TEXT, saved_uri TEXT, mime TEXT, size INTEGER NOT NULL DEFAULT 0,"
                + " saved_at INTEGER NOT NULL, status INTEGER NOT NULL DEFAULT 0, error TEXT,"
                + " author TEXT, type TEXT, media_id TEXT, pk TEXT, code TEXT, caption TEXT,"
                + " taken_at INTEGER NOT NULL DEFAULT 0, account TEXT, account_name TEXT,"
                + " slide INTEGER NOT NULL DEFAULT 0, slides INTEGER NOT NULL DEFAULT 0,"
                + " favourite INTEGER NOT NULL DEFAULT 0, retry TEXT, retry_until INTEGER NOT NULL DEFAULT 0,"
                + " folder TEXT)");
        db.execSQL("CREATE INDEX items_pk ON items(pk)");
        db.execSQL("CREATE TABLE meta (pk TEXT PRIMARY KEY, code TEXT, caption TEXT,"
                + " taken_at INTEGER NOT NULL DEFAULT 0, author TEXT, account TEXT, account_name TEXT,"
                + " noted_at INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { }

    // ---- writes ----

    /**
     * Adds or updates the file {@code it.name}: a saved file replaces an earlier failure of the
     * same name; a failure never replaces a saved file. Null fields keep what the row had.
     */
    public synchronized long put(MediaItem it) {
        if (it.name == null || it.name.isEmpty()) return -1;
        it.fillFromName();
        purgeRetries(System.currentTimeMillis()); // expired links go at every write, not only on a scan
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long id;
            Cursor c = db.query("items", new String[]{"id", "status"}, "name=?", new String[]{it.name}, null, null, null);
            long existing = -1;
            int status = -1;
            try { if (c.moveToFirst()) { existing = c.getLong(0); status = c.getInt(1); } } finally { c.close(); }
            if (existing >= 0 && status == MediaItem.SAVED && it.failed()) {
                db.setTransactionSuccessful();
                return existing;
            }
            ContentValues v = new ContentValues();
            v.put("name", it.name);
            putIf(v, "uri", it.uri);
            putIf(v, "saved_uri", it.savedUri);
            putIf(v, "mime", it.mime);
            if (it.size > 0 || existing < 0) v.put("size", Math.max(0, it.size));
            if (existing < 0 || it.savedAt > 0) v.put("saved_at", it.savedAt > 0 ? it.savedAt : System.currentTimeMillis());
            v.put("status", it.status);
            v.put("error", it.failed() ? it.error : null);
            putIf(v, "author", it.author);
            putIf(v, "type", it.type);
            putIf(v, "media_id", it.mediaId);
            putIf(v, "pk", MediaName.pk(it.mediaId));
            putIf(v, "code", it.code);
            putIf(v, "caption", it.caption);
            if (it.takenAt > 0) v.put("taken_at", it.takenAt);
            putIf(v, "account", it.account);
            putIf(v, "account_name", it.accountName);
            if (it.slides > 1) { v.put("slide", it.slide); v.put("slides", it.slides); }
            if (it.failed()) { v.put("retry", it.retry); v.put("retry_until", it.retryUntil); }
            else { v.putNull("retry"); v.put("retry_until", 0); }
            if (existing >= 0) {
                db.update("items", v, "id=?", new String[]{String.valueOf(existing)});
                id = existing;
            } else id = db.insert("items", null, v);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    /** What Instagram knew about a post when it was downloaded; joins its files by media number. */
    public synchronized void note(String pk, String code, String caption, long takenAt, String author,
                                  String account, String accountName) {
        if (pk == null) return;
        ContentValues v = new ContentValues();
        v.put("pk", pk);
        v.put("code", code);
        v.put("caption", caption);
        v.put("taken_at", Math.max(0, takenAt));
        v.put("author", author);
        v.put("account", account);
        v.put("account_name", accountName);
        v.put("noted_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("meta", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void setFavourite(Collection<Long> ids, boolean on) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("favourite", on ? 1 : 0);
        for (long id : ids) db.update("items", v, "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized void delete(Collection<Long> ids) {
        SQLiteDatabase db = getWritableDatabase();
        for (long id : ids) db.delete("items", "id=?", new String[]{String.valueOf(id)});
    }

    /** A file the folder scan found: adds it, or gives a known one the address the companion can read. */
    public synchronized void found(String name, String uri, String mime, long size, long modified, String folder) {
        MediaItem it = new MediaItem();
        it.name = name;
        it.uri = uri;
        it.mime = mime;
        it.size = size;
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.query("items", new String[]{"id"}, "name=?", new String[]{name}, null, null, null);
        boolean known;
        try { known = c.moveToFirst(); } finally { c.close(); }
        if (!known) it.savedAt = modified > 0 ? modified : System.currentTimeMillis();
        put(it);
        ContentValues v = new ContentValues();
        v.put("folder", folder);
        db.update("items", v, "name=?", new String[]{name});
    }

    /**
     * After a full scan of {@code folder}: saved files that were found there before and are gone now
     * (deleted in a file manager) leave the index.
     */
    public synchronized int forgetMissing(String folder, Collection<String> present) {
        SQLiteDatabase db = getWritableDatabase();
        List<Long> gone = new ArrayList<>();
        Cursor c = db.query("items", new String[]{"id", "name"}, "folder=? AND status=0", new String[]{folder}, null, null, null);
        try {
            java.util.Set<String> names = new java.util.HashSet<>(present);
            while (c.moveToNext()) if (!names.contains(c.getString(1))) gone.add(c.getLong(0));
        } finally { c.close(); }
        delete(gone);
        return gone.size();
    }

    /** Retry data whose link has run out is dropped (signed media links are not kept past their life). */
    public synchronized void purgeRetries(long now) {
        ContentValues v = new ContentValues();
        v.putNull("retry");
        v.put("retry_until", 0);
        getWritableDatabase().update("items", v, "retry IS NOT NULL AND retry_until < ?", new String[]{String.valueOf(now)});
    }

    // ---- reads ----

    /** Every file, with the post's note filled in where the row itself has nothing. */
    public synchronized List<MediaItem> all() {
        purgeRetries(System.currentTimeMillis());
        SQLiteDatabase db = getReadableDatabase();
        Map<String, String[]> notes = new HashMap<>();
        Map<String, Long> taken = new HashMap<>();
        Cursor m = db.query("meta", new String[]{"pk", "code", "caption", "taken_at", "author", "account", "account_name"},
                null, null, null, null, null);
        try {
            while (m.moveToNext()) {
                notes.put(m.getString(0), new String[]{m.getString(1), m.getString(2), m.getString(4), m.getString(5), m.getString(6)});
                taken.put(m.getString(0), m.getLong(3));
            }
        } finally { m.close(); }
        List<MediaItem> out = new ArrayList<>();
        Cursor c = db.query("items", null, null, null, null, null, "saved_at DESC");
        try {
            while (c.moveToNext()) {
                MediaItem it = new MediaItem();
                it.id = c.getLong(c.getColumnIndexOrThrow("id"));
                it.name = str(c, "name");
                it.uri = str(c, "uri");
                it.savedUri = str(c, "saved_uri");
                it.mime = str(c, "mime");
                it.size = c.getLong(c.getColumnIndexOrThrow("size"));
                it.savedAt = c.getLong(c.getColumnIndexOrThrow("saved_at"));
                it.status = c.getInt(c.getColumnIndexOrThrow("status"));
                it.error = str(c, "error");
                it.author = str(c, "author");
                it.type = str(c, "type");
                it.mediaId = str(c, "media_id");
                it.code = str(c, "code");
                it.caption = str(c, "caption");
                it.takenAt = c.getLong(c.getColumnIndexOrThrow("taken_at"));
                it.account = str(c, "account");
                it.accountName = str(c, "account_name");
                it.slide = c.getInt(c.getColumnIndexOrThrow("slide"));
                it.slides = c.getInt(c.getColumnIndexOrThrow("slides"));
                it.favourite = c.getInt(c.getColumnIndexOrThrow("favourite")) != 0;
                it.retry = str(c, "retry");
                it.retryUntil = c.getLong(c.getColumnIndexOrThrow("retry_until"));
                String pk = str(c, "pk");
                String[] n = pk != null ? notes.get(pk) : null;
                if (n != null) {
                    if (it.code == null) it.code = n[0];
                    if (it.caption == null) it.caption = n[1];
                    if (it.author == null) it.author = n[2];
                    if (it.account == null) it.account = n[3];
                    if (it.accountName == null) it.accountName = n[4];
                    if (it.takenAt == 0) it.takenAt = taken.get(pk);
                }
                out.add(it);
            }
        } finally { c.close(); }
        return out;
    }

    /** Accounts that downloaded something: user id -> username (may be null). */
    public synchronized Map<String, String> accounts() {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (MediaItem it : all()) if (it.account != null && (out.get(it.account) == null)) out.put(it.account, it.accountName);
        return out;
    }

    private static String str(Cursor c, String col) {
        int i = c.getColumnIndexOrThrow(col);
        return c.isNull(i) ? null : c.getString(i);
    }

    private static void putIf(ContentValues v, String key, String value) {
        if (value != null) v.put(key, value);
    }
}
