package ps.reso.instaeclipse.analyzer;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Analyzer's data, in the companion's private storage (never backed up, never sent anywhere):
 * per Instagram account, the people of your Followers and Following lists as this phone saw them,
 * the changes ({@link AnalyzerLogic.Event}) and your follower / following counts over time.
 * Instagram's process reports what it showed you through MediaIndexProvider ("an_" calls).
 */
public final class AnalyzerStore extends SQLiteOpenHelper {

    public static final String NAME = "analyzer.db";
    private static final int VERSION = 3;
    private static final int MAX_EVENTS = 20_000;
    private static final int MAX_CHUNK = 600;
    private static volatile AnalyzerStore instance;

    /** A list arriving in parts: session -> the people so far. */
    private final Map<String, List<AnalyzerLogic.Person>> partial = new HashMap<>();

    public static AnalyzerStore get(Context ctx) {
        if (instance == null) {
            synchronized (AnalyzerStore.class) {
                if (instance == null) instance = new AnalyzerStore(ctx.getApplicationContext(), NAME);
            }
        }
        return instance;
    }

    public static AnalyzerStore open(Context ctx, String name) {
        return new AnalyzerStore(ctx, name);
    }

    private AnalyzerStore(Context ctx, String name) {
        super(ctx, name, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE people (account TEXT NOT NULL, list TEXT NOT NULL, uid TEXT NOT NULL,"
                + " username TEXT, full_name TEXT, pic TEXT, present INTEGER NOT NULL DEFAULT 1, pending INTEGER NOT NULL DEFAULT 0,"
                + " first_seen INTEGER NOT NULL DEFAULT 0, last_seen INTEGER NOT NULL DEFAULT 0,"
                + " PRIMARY KEY (account, list, uid))");
        db.execSQL("CREATE TABLE lists (account TEXT NOT NULL, list TEXT NOT NULL, baselined INTEGER NOT NULL DEFAULT 0,"
                + " last_full INTEGER NOT NULL DEFAULT 0, last_seen INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (account, list))");
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, account TEXT NOT NULL, ts INTEGER NOT NULL,"
                + " type TEXT NOT NULL, uid TEXT, username TEXT, full_name TEXT, detail TEXT, exact INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX events_account ON events(account, ts)");
        db.execSQL("CREATE TABLE counts (account TEXT NOT NULL, ts INTEGER NOT NULL, followers INTEGER NOT NULL,"
                + " following INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE accounts (account TEXT PRIMARY KEY, username TEXT, pic TEXT, updated INTEGER NOT NULL DEFAULT 0)");
        createV3(db);
    }

    /** Keep list (never flagged as not following back) and the update log. */
    private static void createV3(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE keep (account TEXT NOT NULL, uid TEXT NOT NULL, username TEXT, added INTEGER NOT NULL,"
                + " PRIMARY KEY (account, uid))");
        db.execSQL("CREATE TABLE log (id INTEGER PRIMARY KEY AUTOINCREMENT, account TEXT NOT NULL, ts INTEGER NOT NULL,"
                + " kind TEXT NOT NULL, list TEXT, pages INTEGER NOT NULL DEFAULT 0, people INTEGER NOT NULL DEFAULT 0,"
                + " result TEXT NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE people ADD COLUMN pending INTEGER NOT NULL DEFAULT 0");
        if (oldVersion < 3) createV3(db);
    }

    // ---- from Instagram ----

    /** An "an_" call from MediaIndexProvider (values already from a trusted caller; still bounded here). */
    public synchronized void receive(String method, Bundle b) {
        receive(method, b, AnalyzerSettings.Capture.ALL);
    }

    /** {@link #receive(String, Bundle)} with the capture switches of the Analyzer's settings. */
    public synchronized void receive(String method, Bundle b, AnalyzerSettings.Capture capture) {
        String account = text(b, "account", 32, "\\d+");
        if (account == null) return;
        long now = System.currentTimeMillis();
        switch (method) {
            case "an_counts": {
                int followers = b.getInt("followers", -1), following = b.getInt("following", -1);
                account(account, text(b, "accountName", 64, "[A-Za-z0-9._]+"), text(b, "pic", 2048, "https://.*"), now);
                if (followers >= 0 && following >= 0) counts(account, followers, following, now);
                return;
            }
            case "an_list": {
                if (!capture.lists) return;
                String list = text(b, "list", 16, "followers|following");
                String session = text(b, "session", 64, "[A-Za-z0-9_-]+");
                if (list == null || session == null) return;
                String[] ids = b.getStringArray("ids"), names = b.getStringArray("usernames"),
                        full = b.getStringArray("names"), pics = b.getStringArray("pics");
                if (ids == null || ids.length > MAX_CHUNK) return;
                List<AnalyzerLogic.Person> got = partial.computeIfAbsent(session, k -> new ArrayList<>());
                if (partial.size() > 8) { partial.clear(); return; }
                for (int i = 0; i < ids.length; i++) {
                    if (ids[i] == null || !ids[i].matches("\\d{1,32}")) continue;
                    got.add(new AnalyzerLogic.Person(ids[i], cut(at(names, i), 64), cut(at(full, i), 128), cut(at(pics, i), 1024)));
                    if (got.size() > 100_000) { partial.remove(session); return; }
                }
                if (!b.getBoolean("last", false)) return;
                partial.remove(session);
                observe(account, list, got, b.getBoolean("complete", false), now, capture.profileChanges);
                if (capture.keepMs > 0) prune(account, now - capture.keepMs);
                return;
            }
            case "an_action": {
                if (!capture.follows) return;
                String uid = text(b, "uid", 32, "\\d+");
                if (uid == null) return;
                long ts = b.getLong("ts", now);
                if (Math.abs(ts - now) > 86_400_000L) ts = now;
                action(account, b.getBoolean("follow", false),
                        new AnalyzerLogic.Person(uid, text(b, "username", 64, "[A-Za-z0-9._]+"), text(b, "fullName", 128, null), null), ts);
                return;
            }
            case "an_log": {
                String kind = text(b, "kind", 16, "full|quick|look");
                String result = text(b, "result", 16, "complete|partial|stopped|limit|failed");
                if (kind == null || result == null) return;
                log(account, now, kind, text(b, "list", 16, "followers|following|both"),
                        Math.max(0, Math.min(b.getInt("pages", 0), 10_000)), Math.max(0, Math.min(b.getInt("people", 0), 1_000_000)), result);
                return;
            }
            default:
        }
    }

    public synchronized List<AnalyzerLogic.Event> observe(String account, String list, List<AnalyzerLogic.Person> seen,
                                                          boolean complete, long now) {
        return observe(account, list, seen, complete, now, true);
    }

    /** {@code profileChanges}: false leaves new usernames, names and photos unreported (still updated). */
    public synchronized List<AnalyzerLogic.Event> observe(String account, String list, List<AnalyzerLogic.Person> seen,
                                                          boolean complete, long now, boolean profileChanges) {
        AnalyzerLogic.ListState state = state(account, list);
        List<AnalyzerLogic.Event> events = AnalyzerLogic.observe(state, list, seen, complete, now);
        if (!profileChanges) events.removeIf(e -> AnalyzerLogic.PROFILE_CHANGE.equals(e.type));
        save(account, list, state);
        addEvents(account, events);
        settle(account, state);
        return events;
    }

    public synchronized AnalyzerLogic.Event action(String account, boolean follow, AnalyzerLogic.Person who, long ts) {
        // the same tap can pass two of Instagram's follow paths: one event per minute and person
        String type = follow ? AnalyzerLogic.YOU_FOLLOWED : AnalyzerLogic.YOU_UNFOLLOWED;
        Cursor dup = getReadableDatabase().query("events", new String[]{"id"}, "account=? AND uid=? AND type=? AND exact=1 AND ts>?",
                new String[]{account, who.id, type, String.valueOf(ts - 60_000L)}, null, null, null, "1");
        try { if (dup.moveToFirst()) return null; } finally { dup.close(); }
        AnalyzerLogic.ListState following = state(account, AnalyzerLogic.FOLLOWING);
        AnalyzerLogic.Event e = AnalyzerLogic.action(following, follow, who, ts);
        save(account, AnalyzerLogic.FOLLOWING, following);
        List<AnalyzerLogic.Event> one = new ArrayList<>();
        one.add(e);
        addEvents(account, one);
        return e;
    }

    public synchronized void counts(String account, int followers, int following, long now) {
        SQLiteDatabase db = getWritableDatabase();
        long lastTs = 0;
        int lf = -1, lg = -1;
        Cursor c = db.query("counts", new String[]{"ts", "followers", "following"}, "account=?", new String[]{account},
                null, null, "ts DESC", "1");
        try { if (c.moveToFirst()) { lastTs = c.getLong(0); lf = c.getInt(1); lg = c.getInt(2); } } finally { c.close(); }
        if (!AnalyzerLogic.keepSample(lastTs, lf, lg, now, followers, following)) return;
        ContentValues v = new ContentValues();
        v.put("account", account);
        v.put("ts", now);
        v.put("followers", followers);
        v.put("following", following);
        db.insert("counts", null, v);
    }

    public synchronized void account(String account, String username, String pic, long now) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("account", account);
        v.put("updated", now);
        if (username != null) v.put("username", username);
        if (pic != null) v.put("pic", pic);
        if (db.update("accounts", v, "account=?", new String[]{account}) == 0) db.insert("accounts", null, v);
    }

    // ---- reads ----

    /** Accounts with Analyzer data: user id -> {username, picture}. */
    public synchronized Map<String, String[]> accounts() {
        Map<String, String[]> out = new LinkedHashMap<>();
        Cursor c = getReadableDatabase().query("accounts", new String[]{"account", "username", "pic"}, null, null, null, null, "updated DESC");
        try { while (c.moveToNext()) out.put(c.getString(0), new String[]{c.getString(1), c.getString(2)}); } finally { c.close(); }
        return out;
    }

    /** Pictures Analyzer knows by user name (lower case) -> picture link, for other screens. */
    public synchronized Map<String, String> picturesByName() {
        Map<String, String> out = new java.util.HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        for (String table : new String[]{"accounts", "people"}) {
            Cursor c = db.query(table, new String[]{"username", "pic"}, "username IS NOT NULL AND pic IS NOT NULL",
                    null, null, null, null);
            try { while (c.moveToNext()) out.put(c.getString(0).toLowerCase(java.util.Locale.ROOT), c.getString(1)); }
            finally { c.close(); }
        }
        return out;
    }

    public synchronized AnalyzerLogic.ListState state(String account, String list) {
        SQLiteDatabase db = getReadableDatabase();
        AnalyzerLogic.ListState s = new AnalyzerLogic.ListState();
        Cursor l = db.query("lists", new String[]{"baselined", "last_full", "last_seen"}, "account=? AND list=?",
                new String[]{account, list}, null, null, null);
        try {
            if (l.moveToFirst()) { s.baselined = l.getInt(0) != 0; s.lastFull = l.getLong(1); s.lastSeen = l.getLong(2); }
        } finally { l.close(); }
        Cursor c = db.query("people", new String[]{"uid", "username", "full_name", "pic", "present", "first_seen", "last_seen", "pending"},
                "account=? AND list=?", new String[]{account, list}, null, null, "first_seen DESC");
        try {
            while (c.moveToNext()) {
                AnalyzerLogic.Person p = new AnalyzerLogic.Person(c.getString(0), c.getString(1), c.getString(2), c.getString(3));
                p.present = c.getInt(4) != 0;
                p.firstSeen = c.getLong(5);
                p.lastSeen = c.getLong(6);
                p.pending = c.getInt(7) != 0;
                s.people.put(p.id, p);
            }
        } finally { c.close(); }
        return s;
    }

    /** Changes of an account, newest first. */
    public synchronized List<AnalyzerLogic.Event> events(String account) {
        List<AnalyzerLogic.Event> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("events", new String[]{"ts", "type", "uid", "username", "full_name", "detail", "exact"},
                "account=?", new String[]{account}, null, null, "ts DESC, id DESC");
        try {
            while (c.moveToNext())
                out.add(new AnalyzerLogic.Event(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                        c.getString(5), c.getInt(6) != 0));
        } finally { c.close(); }
        return out;
    }

    /** Count samples of an account, oldest first: {ts, followers, following}. */
    public synchronized List<long[]> counts(String account) {
        List<long[]> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("counts", new String[]{"ts", "followers", "following"}, "account=?",
                new String[]{account}, null, null, "ts ASC");
        try { while (c.moveToNext()) out.add(new long[]{c.getLong(0), c.getLong(1), c.getLong(2)}); } finally { c.close(); }
        return out;
    }

    /** Forgets everything about an account. */
    public synchronized void clear(String account) {
        SQLiteDatabase db = getWritableDatabase();
        for (String t : new String[]{"people", "lists", "events", "counts", "accounts", "keep", "log"})
            db.delete(t, "account=?", new String[]{account});
    }

    // ---- keep list ----

    /** People you follow on purpose: never shown as not following you back. user id -> username. */
    public synchronized Map<String, String> keep(String account) {
        Map<String, String> out = new LinkedHashMap<>();
        Cursor c = getReadableDatabase().query("keep", new String[]{"uid", "username"}, "account=?", new String[]{account},
                null, null, "added DESC");
        try { while (c.moveToNext()) out.put(c.getString(0), c.getString(1)); } finally { c.close(); }
        return out;
    }

    public synchronized void setKeep(String account, String uid, String username, boolean on) {
        if (uid == null || !uid.matches("\\d{1,32}")) return;
        SQLiteDatabase db = getWritableDatabase();
        if (!on) { db.delete("keep", "account=? AND uid=?", new String[]{account, uid}); return; }
        ContentValues v = new ContentValues();
        v.put("account", account);
        v.put("uid", uid);
        v.put("username", username);
        v.put("added", System.currentTimeMillis());
        db.insertWithOnConflict("keep", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---- update log ----

    /** One update: a full update, a quick check, or a list you scrolled yourself. */
    public static final class LogEntry {
        public final long ts;
        public final String kind, list, result;
        public final int pages, people;

        public LogEntry(long ts, String kind, String list, int pages, int people, String result) {
            this.ts = ts;
            this.kind = kind;
            this.list = list;
            this.pages = pages;
            this.people = people;
            this.result = result;
        }
    }

    public synchronized void log(String account, long ts, String kind, String list, int pages, int people, String result) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("account", account);
        v.put("ts", ts);
        v.put("kind", kind);
        v.put("list", list);
        v.put("pages", pages);
        v.put("people", people);
        v.put("result", result);
        db.insert("log", null, v);
        db.execSQL("DELETE FROM log WHERE account=? AND id NOT IN (SELECT id FROM log WHERE account=? ORDER BY ts DESC LIMIT 500)",
                new Object[]{account, account});
    }

    /** The update log, newest first. */
    public synchronized List<LogEntry> log(String account) {
        List<LogEntry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("log", new String[]{"ts", "kind", "list", "pages", "people", "result"},
                "account=?", new String[]{account}, null, null, "ts DESC, id DESC");
        try {
            while (c.moveToNext())
                out.add(new LogEntry(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getInt(4), c.getString(5)));
        } finally { c.close(); }
        return out;
    }

    /** When the last full update of both lists ended complete (0 = never). */
    public synchronized long lastFullUpdate(String account) {
        Cursor c = getReadableDatabase().query("log", new String[]{"ts"}, "account=? AND kind='full' AND result='complete'",
                new String[]{account}, null, null, "ts DESC", "1");
        try { return c.moveToFirst() ? c.getLong(0) : 0; } finally { c.close(); }
    }

    /** Quick checks of an account since {@code from}. */
    public synchronized int quickChecks(String account, long from) {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM log WHERE account=? AND kind='quick' AND ts>=?",
                new String[]{account, String.valueOf(from)});
        try { return c.moveToFirst() ? c.getInt(0) : 0; } finally { c.close(); }
    }

    // ---- how long changes are kept ----

    /** Drops changes and count samples older than {@code before} (0 or less: keeps all). */
    public synchronized int prune(String account, long before) {
        if (before <= 0) return 0;
        SQLiteDatabase db = getWritableDatabase();
        String[] a = {account, String.valueOf(before)};
        int n = db.delete("events", "account=? AND ts<?", a);
        db.delete("counts", "account=? AND ts<?", a);
        db.delete("log", "account=? AND ts<?", a);
        return n;
    }

    // ---- writes ----

    private void save(String account, String list, AnalyzerLogic.ListState s) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues l = new ContentValues();
            l.put("account", account);
            l.put("list", list);
            l.put("baselined", s.baselined ? 1 : 0);
            l.put("last_full", s.lastFull);
            l.put("last_seen", s.lastSeen);
            db.insertWithOnConflict("lists", null, l, SQLiteDatabase.CONFLICT_REPLACE);
            db.delete("people", "account=? AND list=?", new String[]{account, list});
            ContentValues v = new ContentValues();
            for (AnalyzerLogic.Person p : s.people.values()) {
                v.clear();
                v.put("account", account);
                v.put("list", list);
                v.put("uid", p.id);
                v.put("username", p.username);
                v.put("full_name", p.fullName);
                v.put("pic", p.pic);
                v.put("present", p.present ? 1 : 0);
                v.put("pending", p.pending ? 1 : 0);
                v.put("first_seen", p.firstSeen);
                v.put("last_seen", p.lastSeen);
                db.insert("people", null, v);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Drops the "unconfirmed" mark of losses the list confirmed, and removes the ones it took back. */
    private void settle(String account, AnalyzerLogic.ListState s) {
        if (s.confirmed.isEmpty() && s.retracted.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        String where = "account=? AND uid=? AND detail=? AND type IN (?,?)";
        ContentValues v = new ContentValues();
        v.putNull("detail");
        for (String id : s.confirmed)
            db.update("events", v, where, new String[]{account, id, AnalyzerLogic.UNCONFIRMED,
                    AnalyzerLogic.LOST_FOLLOWER, AnalyzerLogic.YOU_UNFOLLOWED});
        for (String id : s.retracted)
            db.delete("events", where, new String[]{account, id, AnalyzerLogic.UNCONFIRMED,
                    AnalyzerLogic.LOST_FOLLOWER, AnalyzerLogic.YOU_UNFOLLOWED});
    }

    private void addEvents(String account, List<AnalyzerLogic.Event> events) {
        if (events.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            for (AnalyzerLogic.Event e : events) {
                v.clear();
                v.put("account", account);
                v.put("ts", e.ts);
                v.put("type", e.type);
                v.put("uid", e.id);
                v.put("username", e.username);
                v.put("full_name", e.fullName);
                v.put("detail", e.detail);
                v.put("exact", e.exact ? 1 : 0);
                db.insert("events", null, v);
            }
            db.execSQL("DELETE FROM events WHERE account=? AND id NOT IN (SELECT id FROM events WHERE account=? ORDER BY ts DESC LIMIT "
                    + MAX_EVENTS + ")", new Object[]{account, account});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static String at(String[] a, int i) { return a != null && i < a.length ? a[i] : null; }

    private static String cut(String s, int max) {
        if (s == null || s.isEmpty()) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String text(Bundle b, String key, int max, String pattern) {
        Object o = b.get(key);
        if (!(o instanceof String s) || s.isEmpty()) return null;
        if (s.length() > max) return null;
        if (pattern != null && !s.matches(pattern)) return null;
        return s;
    }
}
