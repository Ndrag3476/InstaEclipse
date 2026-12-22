package ps.reso.instaeclipse.utils.ghost;

import ps.reso.instaeclipse.compat.AndroidAppHelper;
import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Persistent log of messages that were unsent (or deleted) by the other party, captured by
 * KeepUnsentMessagesHook. Stored as JSON in Instagram's own filesDir, so it survives thread
 * refreshes and app restarts (unlike the in-thread copy, which IG re-syncs away). Read back by the
 * in-IG "Unsent Messages" viewer (DialogUtils) - both run in the Instagram process, so no
 * cross-process channel is needed.
 *
 * Each entry: { t: captured-at epoch millis, s: sender (best-effort), m: message text }.
 */
public class UnsentLog {

    public static class Entry {
        public final long time;       // when we captured it (wall clock)
        public final String thread;   // thread id it belongs to (for per-thread filtering)
        public final String sender;   // best-effort sender label (may be "")
        public final String text;
        public final String id;       // message id (a kept bubble is marked again after a restart; may be "")
        public final boolean own;     // unsent by this account itself ("Keep your own unsent messages")
        public final String media;    // file name in UnsentMedia's folder, "" when nothing was saved
        public Entry(long time, String thread, String sender, String text) {
            this(time, thread, "", sender, text);
        }
        public Entry(long time, String thread, String id, String sender, String text) {
            this(time, thread, id, sender, text, false, "");
        }
        public Entry(long time, String thread, String id, String sender, String text, boolean own, String media) {
            this.own = own; this.media = media == null ? "" : media;
            this.time = time; this.thread = thread; this.id = id == null ? "" : id;
            this.sender = sender; this.text = text;
        }
    }

    private static final String FILE_NAME = "ie_unsent_log.json";
    /** Kept when "Messages to keep" was never touched. */
    static final int DEFAULT_MAX = 1000;
    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    private static final List<Entry> cache = new ArrayList<>();
    private static boolean loaded = false;
    private static boolean loadFailed = false;

    public enum RemovalResult { REMOVED, STALE, FAILED }

    private static File file() {
        Context ctx = AndroidAppHelper.currentApplication();
        if (ctx == null) return null;
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    private static synchronized void ensureLoaded() {
        if (loaded) return;
        File f = file();
        if (f == null) return;
        loaded = true;
        try {
            if (!f.exists() && !new File(f.getPath() + ".bak").exists()) return;
            byte[] b = new AtomicFile(f).readFully();
            JSONArray arr = new JSONArray(new String(b, StandardCharsets.UTF_8));
            List<Entry> next = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                next.add(new Entry(o.optLong("t"), o.optString("th", ""), o.optString("id", ""), o.optString("s", ""), o.optString("m", ""),
                        o.optBoolean("o"), o.optString("f", "")));
            }
            cache.addAll(next);
        } catch (Throwable t) {
            loadFailed = true;
            ModuleLog.line("(InstaEclipse | UnsentLog) local history could not be loaded");
        }
    }

    private static synchronized void persist() {
        if (loadFailed) return; // Never overwrite unreadable history with a partial cache.
        try {
            writeSnapshot(file(), cache);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | UnsentLog) local history save failed");
        }
    }

    /** Remove only the exact row held by a viewer snapshot, after its replacement is durable. */
    public static synchronized RemovalResult removeEntry(Entry selected) {
        ensureLoaded();
        if (loadFailed) return RemovalResult.FAILED;
        RemovalResult result = removeEntryFrom(cache, selected, file());
        if (result == RemovalResult.REMOVED) UnsentMedia.delete(selected.media);
        return result;
    }

    /** Synthetic-list/file seam; never looks up real user history. */
    static RemovalResult removeEntryFrom(List<Entry> entries, Entry selected, File destination) {
        int index = -1;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i) == selected) { index = i; break; }
        if (index < 0) return RemovalResult.STALE;
        List<Entry> next = new ArrayList<>(entries);
        next.remove(index);
        try { writeSnapshot(destination, next); }
        catch (IOException failure) { return RemovalResult.FAILED; }
        entries.remove(index);
        return RemovalResult.REMOVED;
    }

    static void writeSnapshot(File destination, List<Entry> entries) throws IOException {
        if (destination == null) throw new IOException("Local history destination unavailable");
        AtomicFile atomic = new AtomicFile(destination);
        FileOutputStream output = null;
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : entries) {
                JSONObject object = new JSONObject();
                object.put("t", entry.time); object.put("th", entry.thread);
                if (!entry.id.isEmpty()) object.put("id", entry.id);
                object.put("s", entry.sender); object.put("m", entry.text);
                if (entry.own) object.put("o", true);
                if (!entry.media.isEmpty()) object.put("f", entry.media);
                array.put(object);
            }
            byte[] bytes = array.toString().getBytes(StandardCharsets.UTF_8);
            output = atomic.startWrite();
            output.write(bytes);
            output.getFD().sync();
            atomic.finishWrite(output);
            output = null;
            // Some AtomicFile rename failures are only logged by Android. Verify the commit
            // before exposing a removal to callers or dropping the selected cached object.
            if (!java.util.Arrays.equals(bytes, atomic.readFully()))
                throw new IOException("Local history commit could not be verified");
        } catch (Exception failure) {
            atomic.failWrite(output);
            throw new IOException("Local history could not be saved", failure);
        }
    }

    /** Add a captured unsent message (deduped against a recent identical text in the same thread). */
    public static void add(String thread, String id, String sender, String text) {
        add(thread, id, sender, text, false);
    }

    /** @return true when it is a new entry, false when it was already there or empty */
    public static synchronized boolean add(String thread, String id, String sender, String text, boolean own) {
        if (text == null || text.isEmpty()) return false;
        ensureLoaded();
        String th = thread == null ? "" : thread;
        // The same message again, e.g. after a restart: a message is unsent only once.
        if (id != null && !id.isEmpty()) for (Entry e : cache) if (id.equals(e.id)) return false;
        // Skip if the same text was just logged for this thread (avoid reconcile-driven dupes).
        for (int i = cache.size() - 1, seen = 0; i >= 0 && seen < 10; i--, seen++) {
            Entry e = cache.get(i);
            if (th.equals(e.thread) && text.equals(e.text) && (id == null || id.isEmpty() || e.id.isEmpty())) return false;
        }
        cache.add(new Entry(System.currentTimeMillis(), th, id, sender == null ? "" : sender, text, own, ""));
        drop(expired(cache, System.currentTimeMillis(), limit(), keepDays()));
        persist();
        return true;
    }

    /** The saved photo, video, voice message or GIF of entry {@code id} is on the phone now. */
    public static synchronized boolean attach(String id, String media) {
        ensureLoaded();
        if (id == null || id.isEmpty()) return false;
        for (int i = 0; i < cache.size(); i++) {
            Entry e = cache.get(i);
            if (!id.equals(e.id)) continue;
            cache.set(i, new Entry(e.time, e.thread, e.id, e.sender, e.text, e.own, media));
            persist();
            return true;
        }
        return false;
    }

    private static int limit() { return FeatureCatalog.num("unsent_limit"); }
    private static int keepDays() { return FeatureCatalog.num("unsent_keep_days"); }

    /** Entries over the limit (oldest first) or older than {@code days}; 0 days keeps them forever. */
    static List<Entry> expired(List<Entry> entries, long now, int limit, int days) {
        List<Entry> out = new ArrayList<>();
        int over = entries.size() - (limit <= 0 ? DEFAULT_MAX : limit);
        for (int i = 0; i < entries.size(); i++)
            if (i < over || days > 0 && now - entries.get(i).time > days * DAY_MS) out.add(entries.get(i));
        return out;
    }

    private static void drop(List<Entry> old) {
        for (Entry e : old) {
            cache.removeIf(kept -> kept == e);
            UnsentMedia.delete(e.media);
        }
    }

    /** Applies the limit and the age now (the settings changed, or the viewer opens). */
    public static synchronized void cleanUp() {
        ensureLoaded();
        List<Entry> old = expired(cache, System.currentTimeMillis(), limit(), keepDays());
        if (old.isEmpty()) return;
        drop(old);
        persist();
    }

    /** All entries, newest first. */
    public static synchronized List<Entry> getAll() {
        ensureLoaded();
        List<Entry> out = new ArrayList<>(cache);
        java.util.Collections.reverse(out);
        return out;
    }

    /** Entries for one thread id, newest first. */
    public static synchronized List<Entry> getForThread(String thread) {
        ensureLoaded();
        List<Entry> out = new ArrayList<>();
        for (Entry e : cache) if (e.thread.equals(thread)) out.add(e);
        java.util.Collections.reverse(out);
        return out;
    }

    public static synchronized int size() { ensureLoaded(); return cache.size(); }

    public static synchronized void clear() {
        cache.clear();
        UnsentMedia.clear();
        persist();
    }

    /** Remove only one thread's entries. */
    public static synchronized void clearThread(String thread) {
        ensureLoaded();
        if (thread == null) return;
        for (Entry e : cache) if (thread.equals(e.thread)) UnsentMedia.delete(e.media);
        boolean changed = cache.removeIf(e -> thread.equals(e.thread));
        if (changed) persist();
    }
}
