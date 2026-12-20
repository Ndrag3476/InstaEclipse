package ps.reso.instaeclipse.mediacenter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which collection a download goes to, by the post's media number. Chosen in Instagram's download
 * dialog ("Save to collection"); Instagram keeps its own copy for saves it makes itself and tells
 * the companion, which saves the file into {@code Collections/<name>} and adds it to the Media
 * Center collection of that name. Entries expire after a while, so a later plain download of the
 * same post isn't caught by an old choice.
 */
public final class DownloadCollections {

    private static final long KEEP_MS = 30 * 60_000L;
    public static final int MAX_NAME = 60;

    private static final class Entry {
        final String name;
        final long at;
        Entry(String name, long at) { this.name = name; this.at = at; }
    }

    private static final Map<String, Entry> BY_PK = new ConcurrentHashMap<>();

    private DownloadCollections() {}

    /** A collection name as typed, trimmed and checked; null when it can't be one. */
    public static String cleanName(String name) {
        if (name == null) return null;
        String n = name.trim().replaceAll("\\s+", " ");
        if (n.length() > MAX_NAME) n = n.substring(0, MAX_NAME).trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) return null;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c == '/' || c == '\\' || Character.isISOControl(c)) return null;
        }
        return n;
    }

    /** The posts (media numbers) whose next saves go to {@code name}. */
    public static void assign(Iterable<String> pks, String name) {
        String n = cleanName(name);
        if (n == null || pks == null) return;
        long now = System.currentTimeMillis();
        purge(now);
        for (String pk : pks) if (pk != null && pk.matches("\\d{1,40}")) BY_PK.put(pk, new Entry(n, now));
    }

    /** The collection a saved file belongs to (read from its name), or null. */
    public static String forFile(String filename) {
        if (filename == null || BY_PK.isEmpty()) return null;
        String pk = MediaName.pk(MediaName.parse(filename).mediaId);
        if (pk == null) return null;
        Entry e = BY_PK.get(pk);
        if (e == null) return null;
        if (System.currentTimeMillis() - e.at > KEEP_MS) { BY_PK.remove(pk); return null; }
        return e.name;
    }

    /** The collection chosen for this post (media number), or null. */
    public static String forPk(String pk) {
        Entry e = pk == null ? null : BY_PK.get(pk);
        return e == null || System.currentTimeMillis() - e.at > KEEP_MS ? null : e.name;
    }

    private static void purge(long now) {
        BY_PK.values().removeIf(e -> now - e.at > KEEP_MS);
    }
}
