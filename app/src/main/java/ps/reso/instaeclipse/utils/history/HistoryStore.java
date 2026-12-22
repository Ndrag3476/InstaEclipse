package ps.reso.instaeclipse.utils.history;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * What you watched and opened, in a small database in Instagram's own private files, one row per
 * media and account. Never leaves the phone. Call it on {@link #IO}, not on the main thread.
 */
public final class HistoryStore {
    private static final String TAG = "(InstaEclipse | History) ";
    private static final int PREVIEW_SIDE = 320, MAX_PICTURE = 12 * 1024 * 1024;

    public static final ExecutorService IO = thread("InstaEclipse-History");
    /** Picture downloads, so a slow connection doesn't hold up the history itself. */
    public static final ExecutorService NET = thread("InstaEclipse-HistoryPics");

    private static ExecutorService thread(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
    }

    public static final class Item {
        public String kind, pk, user, highlight;
        public long firstSeen, lastSeen;
        public int count;
        public File preview;
    }

    private static HistoryStore shared;

    private final SQLiteDatabase db;
    private final File previews;
    private long previewBytes = -1, lastTrim;

    HistoryStore(File dir) {
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        previews = new File(dir, "previews");
        db = SQLiteDatabase.openOrCreateDatabase(new File(dir, "history.db"), null);
        db.execSQL("CREATE TABLE IF NOT EXISTS seen (account TEXT NOT NULL, key TEXT NOT NULL, kind TEXT NOT NULL,"
                + " pk TEXT NOT NULL, user TEXT, highlight TEXT, first INTEGER NOT NULL, last INTEGER NOT NULL,"
                + " count INTEGER NOT NULL, PRIMARY KEY (account, key))");
        db.execSQL("CREATE INDEX IF NOT EXISTS seen_last ON seen (account, last)");
    }

    public static synchronized HistoryStore get(Context c) {
        if (shared == null) shared = new HistoryStore(new File(c.getFilesDir(), "ie_history"));
        return shared;
    }

    void close() { db.close(); }

    // ---- writing ----

    /** Notes a visit. A repeat moves the entry up; it counts again once the last visit is a while ago. */
    public synchronized void note(String account, String kind, String pk, String user, String highlight, long now) {
        String key = HistoryRules.key(kind, pk);
        ContentValues v = new ContentValues();
        v.put("kind", kind);
        v.put("last", now);
        if (user != null) v.put("user", user);
        if (highlight != null) v.put("highlight", highlight);
        try (Cursor c = db.rawQuery("SELECT last, count FROM seen WHERE account=? AND key=?", new String[]{account, key})) {
            if (c.moveToFirst()) {
                if (HistoryRules.newVisit(c.getLong(0), now)) v.put("count", c.getInt(1) + 1);
                db.update("seen", v, "account=? AND key=?", new String[]{account, key});
                return;
            }
        }
        v.put("account", account);
        v.put("key", key);
        v.put("pk", pk);
        v.put("first", now);
        v.put("count", 1);
        db.insert("seen", null, v);
    }

    public synchronized void delete(String account, Item it) {
        db.delete("seen", "account=? AND key=?", new String[]{account, HistoryRules.key(it.kind, it.pk)});
        drop(previewFile(account, HistoryRules.key(it.kind, it.pk)));
    }

    public synchronized void clear(String account) {
        db.delete("seen", "account=?", new String[]{account});
        File[] all = accountDir(account).listFiles();
        if (all != null) for (File f : all) drop(f);
    }

    /** Applies "Keep for", at most once an hour unless asked. */
    public synchronized void trim(long now, boolean force) {
        if (!force && now - lastTrim < 3_600_000L && now >= lastTrim) return;
        lastTrim = now;
        dropBefore(HistoryRules.cutoff(FeatureCatalog.num("history_retention_days"), now));
        capPreviews(HistoryRules.previewCap(FeatureCatalog.num("history_max_mb")));
    }

    void dropBefore(long cutoff) {
        if (cutoff <= 0) return;
        String[] arg = {String.valueOf(cutoff)};
        try (Cursor c = db.rawQuery("SELECT account, key FROM seen WHERE last < ?", arg)) {
            while (c.moveToNext()) drop(previewFile(c.getString(0), c.getString(1)));
        }
        db.delete("seen", "last < ?", arg);
    }

    // ---- reading ----

    /** Newest first. */
    public synchronized List<Item> all(String account) {
        List<Item> out = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT kind, pk, user, highlight, first, last, count, key FROM seen"
                + " WHERE account=? ORDER BY last DESC", new String[]{account})) {
            while (c.moveToNext()) {
                Item it = new Item();
                it.kind = c.getString(0);
                it.pk = c.getString(1);
                it.user = c.getString(2);
                it.highlight = c.getString(3);
                it.firstSeen = c.getLong(4);
                it.lastSeen = c.getLong(5);
                it.count = c.getInt(6);
                it.preview = previewFile(account, c.getString(7));
                out.add(it);
            }
        }
        return out;
    }

    /** Space the pictures of this account take. */
    public long previewSize(String account) {
        long n = 0;
        File[] all = accountDir(account).listFiles();
        if (all != null) for (File f : all) n += f.length();
        return n;
    }

    // ---- previews ----

    private File accountDir(String account) { return new File(previews, account.replaceAll("[^0-9A-Za-z]", "_")); }

    File previewFile(String account, String key) { return new File(accountDir(account), key + ".jpg"); }

    public boolean hasPreview(String account, String kind, String pk) {
        return previewFile(account, HistoryRules.key(kind, pk)).exists();
    }

    private void drop(File f) {
        long n = f.length();
        if (f.delete() && previewBytes >= 0) previewBytes -= n;
    }

    /** Fetches the picture Instagram shows for it and keeps a small copy. */
    public void fetchPreview(String account, String kind, String pk, String url) {
        if (!HistoryRules.isInstagramPicture(url)) return;
        try {
            byte[] raw = download(url);
            Bitmap b = raw == null ? null : shrink(raw);
            if (b == null) return;
            ByteArrayOutputStream jpg = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 80, jpg);
            b.recycle();
            savePreview(account, HistoryRules.key(kind, pk), jpg.toByteArray());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "preview failed: " + t.getClass().getSimpleName());
        }
    }

    synchronized void savePreview(String account, String key, byte[] jpg) throws java.io.IOException {
        // Removed from the history while its picture was on the way.
        try (Cursor c = db.rawQuery("SELECT 1 FROM seen WHERE account=? AND key=?", new String[]{account, key})) {
            if (!c.moveToFirst()) return;
        }
        File out = previewFile(account, key), tmp = new File(out.getPath() + ".tmp");
        //noinspection ResultOfMethodCallIgnored
        accountDir(account).mkdirs();
        try (FileOutputStream fo = new FileOutputStream(tmp)) { fo.write(jpg); }
        drop(out);
        if (!tmp.renameTo(out)) { drop(tmp); return; }
        if (previewBytes >= 0) previewBytes += out.length();
        capPreviews(HistoryRules.previewCap(FeatureCatalog.num("history_max_mb")));
    }

    /** The oldest pictures go first; their entries stay. */
    void capPreviews(long cap) {
        if (previewBytes >= 0 && previewBytes <= cap) return;
        List<File> files = new ArrayList<>();
        File[] dirs = previews.listFiles();
        long total = 0;
        if (dirs != null) for (File d : dirs) {
            File[] in = d.listFiles();
            if (in != null) files.addAll(Arrays.asList(in));
        }
        for (File f : files) total += f.length();
        previewBytes = total;
        if (total <= cap) return;
        files.sort(Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (previewBytes <= cap * 9 / 10) break; // some room, so this doesn't run for every picture
            drop(f);
        }
    }

    private static Bitmap shrink(byte[] raw) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        o.inJustDecodeBounds = false;
        o.inSampleSize = 1;
        while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= PREVIEW_SIDE) o.inSampleSize *= 2;
        Bitmap b = BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
        if (b == null) return null;
        float s = (float) PREVIEW_SIDE / Math.min(b.getWidth(), b.getHeight());
        if (s >= 1f) return b;
        return Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * s), Math.round(b.getHeight() * s), true);
    }

    private static byte[] download(String url) throws java.io.IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Instagram");
            if (c.getResponseCode() / 100 != 2) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_PICTURE) return null;
                }
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
