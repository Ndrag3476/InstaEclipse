package ps.reso.instaeclipse.mediacenter;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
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
    private static final int VERSION = 3;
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
                + " folder TEXT, locked INTEGER NOT NULL DEFAULT 0, locked_path TEXT)");
        db.execSQL("CREATE INDEX items_pk ON items(pk)");
        createV2Tables(db);
        createV3Tables(db);
        db.execSQL("CREATE TABLE meta (pk TEXT PRIMARY KEY, code TEXT, caption TEXT,"
                + " taken_at INTEGER NOT NULL DEFAULT 0, author TEXT, account TEXT, account_name TEXT,"
                + " noted_at INTEGER NOT NULL)");
    }

    private static void createV2Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS collections (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " name TEXT NOT NULL, created INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS collection_items (coll INTEGER NOT NULL, item INTEGER NOT NULL,"
                + " added INTEGER NOT NULL, PRIMARY KEY (coll, item))");
    }

    /** The picture of each person files were saved from, as Instagram showed it then. */
    private static void createV3Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS pictures (author TEXT PRIMARY KEY, pic TEXT NOT NULL, updated INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE items ADD COLUMN locked INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE items ADD COLUMN locked_path TEXT");
            createV2Tables(db);
        }
        if (oldVersion < 3) createV3Tables(db);
    }

    /** A collection: a named set of files the user puts together. */
    public static final class Collection {
        public final long id;
        public final String name;
        public final int count;

        Collection(long id, String name, int count) {
            this.id = id;
            this.name = name;
            this.count = count;
        }
    }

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

    /** Remembers {@code author}'s picture link (the newest wins). */
    public synchronized void picture(String author, String pic) {
        if (author == null || pic == null) return;
        ContentValues v = new ContentValues();
        v.put("author", author.toLowerCase(java.util.Locale.ROOT));
        v.put("pic", pic);
        v.put("updated", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("pictures", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** People's picture links: user name (lower case) -> link. */
    public synchronized Map<String, String> pictures() {
        Map<String, String> out = new java.util.HashMap<>();
        Cursor c = getReadableDatabase().query("pictures", new String[]{"author", "pic"}, null, null, null, null, null);
        try { while (c.moveToNext()) out.put(c.getString(0), c.getString(1)); } finally { c.close(); }
        return out;
    }

    public synchronized void setFavourite(java.util.Collection<Long> ids, boolean on) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("favourite", on ? 1 : 0);
        for (long id : ids) db.update("items", v, "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized void delete(java.util.Collection<Long> ids) {
        SQLiteDatabase db = getWritableDatabase();
        for (long id : ids) {
            db.delete("items", "id=?", new String[]{String.valueOf(id)});
            db.delete("collection_items", "item=?", new String[]{String.valueOf(id)});
        }
    }

    // ---- locked folder ----

    /** The file now lives in the companion's own storage at {@code path} (or back outside: null). */
    public synchronized void setLocked(long id, String path, String uri) {
        ContentValues v = new ContentValues();
        v.put("locked", path != null ? 1 : 0);
        v.put("locked_path", path);
        if (path != null) { v.putNull("uri"); v.putNull("saved_uri"); v.putNull("folder"); }
        else if (uri != null) v.put("uri", uri);
        getWritableDatabase().update("items", v, "id=?", new String[]{String.valueOf(id)});
    }

    // ---- collections ----

    /** A new collection; returns its id, or -1 for an empty name. */
    public synchronized long newCollection(String name) {
        if (name == null || name.trim().isEmpty()) return -1;
        ContentValues v = new ContentValues();
        v.put("name", name.trim().length() > 60 ? name.trim().substring(0, 60) : name.trim());
        v.put("created", System.currentTimeMillis());
        return getWritableDatabase().insert("collections", null, v);
    }

    /** The collection with this name (case ignored), made when there is none. */
    public synchronized long collectionNamed(String name) {
        Cursor c = getReadableDatabase().rawQuery("SELECT id FROM collections WHERE name = ? COLLATE NOCASE"
                + " ORDER BY created LIMIT 1", new String[]{name.trim()});
        try { if (c.moveToFirst()) return c.getLong(0); } finally { c.close(); }
        return newCollection(name);
    }

    public synchronized void renameCollection(long id, String name) {
        if (name == null || name.trim().isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put("name", name.trim().length() > 60 ? name.trim().substring(0, 60) : name.trim());
        getWritableDatabase().update("collections", v, "id=?", new String[]{String.valueOf(id)});
    }

    /** Deletes the collection only; its files stay. */
    public synchronized void deleteCollection(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("collection_items", "coll=?", new String[]{String.valueOf(id)});
        db.delete("collections", "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized void addToCollection(long coll, java.util.Collection<Long> items) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        for (long id : items) {
            ContentValues v = new ContentValues();
            v.put("coll", coll);
            v.put("item", id);
            v.put("added", now);
            db.insertWithOnConflict("collection_items", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        }
    }

    public synchronized void removeFromCollection(long coll, java.util.Collection<Long> items) {
        SQLiteDatabase db = getWritableDatabase();
        for (long id : items)
            db.delete("collection_items", "coll=? AND item=?", new String[]{String.valueOf(coll), String.valueOf(id)});
    }

    /** Every collection with how many files it holds, newest first. */
    public synchronized List<Collection> collections() {
        List<Collection> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT c.id, c.name, COUNT(i.item) FROM collections c"
                + " LEFT JOIN collection_items i ON i.coll = c.id GROUP BY c.id ORDER BY c.created DESC", null);
        try { while (c.moveToNext()) out.add(new Collection(c.getLong(0), c.getString(1), c.getInt(2))); }
        finally { c.close(); }
        return out;
    }

    /** A file the folder scan found: adds it, or gives a known one the address the companion can read. */
    public synchronized void found(String name, String uri, String mime, long size, long modified, String folder) {
        MediaItem it = new MediaItem();
        it.name = name;
        it.uri = uri;
        it.mime = mime;
        it.size = size;
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.query("items", new String[]{"id", "locked"}, "name=?", new String[]{name}, null, null, null);
        boolean known;
        try {
            known = c.moveToFirst();
            if (known && c.getInt(1) != 0) return; // a copy of a locked file: the locked one stays as it is
        } finally { c.close(); }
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
    public synchronized int forgetMissing(String folder, java.util.Collection<String> present) {
        SQLiteDatabase db = getWritableDatabase();
        List<Long> gone = new ArrayList<>();
        Cursor c = db.query("items", new String[]{"id", "name"}, "folder=? AND status=0 AND locked=0", new String[]{folder}, null, null, null);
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
        Map<Long, java.util.Set<Long>> inColl = new HashMap<>();
        Cursor ci = db.query("collection_items", new String[]{"item", "coll"}, null, null, null, null, null);
        try {
            while (ci.moveToNext()) {
                java.util.Set<Long> set = inColl.get(ci.getLong(0));
                if (set == null) inColl.put(ci.getLong(0), set = new java.util.HashSet<>());
                set.add(ci.getLong(1));
            }
        } finally { ci.close(); }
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
                it.locked = c.getInt(c.getColumnIndexOrThrow("locked")) != 0;
                it.lockedPath = str(c, "locked_path");
                java.util.Set<Long> colls = inColl.get(it.id);
                if (colls != null) it.collections = colls;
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
                it.author = MediaName.author(it.author);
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
