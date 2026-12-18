package ps.reso.instaeclipse.mediacenter;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * What the Media Center shows for a filter, a search and an account: newest first, grouped by the
 * day it was saved, the slides of one album folded into one tile. Pure Java: tested on the JVM.
 */
public final class MediaQuery {

    public enum Filter { ALL, PHOTOS, VIDEOS, AUDIO, FAVOURITES, FAILED }

    /** One tile: the first slide of an album (with all of its slides) or a single file. */
    public static final class Tile {
        /** The album's first slide once the slides are in order (the newest file is often the last slide). */
        public MediaItem item;
        public final List<MediaItem> items;

        Tile(MediaItem item, List<MediaItem> items) {
            this.item = item;
            this.items = items;
        }

        public int count() { return items.size(); }
    }

    /** A day and its tiles, newest first. {@code day} is that day's local midnight (ms). */
    public static final class Day {
        public final long day;
        public final List<Tile> tiles = new ArrayList<>();

        Day(long day) { this.day = day; }
    }

    /** Everything a filter shows: the days, the files in viewer order, and their count and size. */
    public static final class Result {
        public final List<Day> days = new ArrayList<>();
        /** Every file shown, in the order the viewer swipes through them. */
        public final List<MediaItem> items = new ArrayList<>();
        public long bytes;
    }

    private MediaQuery() {}

    public static boolean matches(MediaItem it, Filter filter) {
        if (filter == Filter.FAILED) return it.failed();
        if (it.failed()) return false;
        switch (filter) {
            case PHOTOS: return it.kind() == MediaName.Kind.PHOTO;
            case VIDEOS: return it.kind() == MediaName.Kind.VIDEO;
            case AUDIO: return it.kind() == MediaName.Kind.AUDIO;
            case FAVOURITES: return it.favourite;
            default: return true;
        }
    }

    /**
     * Search words, all of which must appear (any case) in the author, the caption, the
     * downloading account, the file name or the type's words ({@code typeWords} gives the words a
     * user sees for a source, e.g. "story"; may be null).
     */
    public static boolean matchesSearch(MediaItem it, String search, Map<MediaName.Source, String> typeWords) {
        if (search == null || search.trim().isEmpty()) return true;
        StringBuilder hay = new StringBuilder();
        for (String s : new String[]{it.author, it.caption, it.accountName, it.name, it.type, it.source().name()})
            if (s != null) hay.append(s).append(' ');
        if (typeWords != null && typeWords.get(it.source()) != null) hay.append(typeWords.get(it.source())).append(' ');
        String h = hay.toString().toLowerCase(Locale.ROOT);
        for (String w : search.toLowerCase(Locale.ROOT).trim().split("\\s+")) {
            if (w.startsWith("@")) w = w.substring(1);
            if (!w.isEmpty() && !h.contains(w)) return false;
        }
        return true;
    }

    /** By account: an account's own downloads plus the older ones that have no account. */
    public static boolean matchesAccount(MediaItem it, String account) {
        return account == null || it.account == null || it.account.equals(account);
    }

    public static Result run(List<MediaItem> all, Filter filter, String search, String account,
                             Map<MediaName.Source, String> typeWords, TimeZone zone) {
        List<MediaItem> list = new ArrayList<>();
        for (MediaItem it : all)
            if (matches(it, filter) && matchesAccount(it, account) && matchesSearch(it, search, typeWords)) list.add(it);
        // newest first; the slides of an album in their own order
        list.sort(Comparator.comparingLong((MediaItem m) -> m.savedAt).reversed()
                .thenComparing(m -> m.albumKey() == null ? "" : m.albumKey())
                .thenComparingInt(m -> m.slide)
                .thenComparing(m -> m.name == null ? "" : m.name));
        Result r = new Result();
        Map<String, Tile> albums = new LinkedHashMap<>();
        Day day = null;
        for (MediaItem it : list) {
            long d = dayOf(it.savedAt, zone);
            if (day == null || day.day != d) {
                day = new Day(d);
                r.days.add(day);
                albums.clear();
            }
            String key = it.albumKey();
            Tile album = key != null ? albums.get(key) : null;
            if (album != null) {
                album.items.add(it);
                // keep the first slide on the tile
                if (it.slide < album.items.get(0).slide) {
                    album.items.remove(it);
                    album.items.add(0, it);
                }
            } else {
                List<MediaItem> items = new ArrayList<>();
                items.add(it);
                Tile t = new Tile(it, items);
                day.tiles.add(t);
                if (key != null) albums.put(key, t);
            }
        }
        for (Day d : r.days)
            for (Tile t : d.tiles) {
                t.items.sort(Comparator.comparingInt(m -> m.slide));
                t.item = t.items.get(0);
                for (MediaItem m : t.items) {
                    r.items.add(m);
                    r.bytes += Math.max(0, m.size);
                }
            }
        return r;
    }

    /** Local midnight of the day {@code ms} falls on. */
    public static long dayOf(long ms, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(ms);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** "1.5 GB", "320 MB", "12 KB". */
    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb);
        double mb = kb / 1024;
        if (mb < 1024) return String.format(Locale.ROOT, mb < 10 ? "%.1f MB" : "%.0f MB", mb);
        return String.format(Locale.ROOT, "%.1f GB", mb / 1024);
    }
}
