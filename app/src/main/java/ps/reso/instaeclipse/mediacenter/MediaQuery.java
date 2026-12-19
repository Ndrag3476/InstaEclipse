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

    /**
     * What to show: a filter plus the side menu's choices (a type, a person, a collection, the
     * locked folder) and the order (by save day, or by the day it was posted).
     */
    public static final class Options {
        public Filter filter = Filter.ALL;
        public String search;
        /** The downloading account (user id); null = every account. */
        public String account;
        /** One person's downloads (their username); null = everyone. */
        public String author;
        /** One type (posts, stories, instants...); null = every type. */
        public MediaName.Source source;
        /** One collection's files; null = not limited to a collection. */
        public Long collection;
        /** The locked folder: only locked files. Locked files show nowhere else. */
        public boolean locked;
        /** Order and group by the day it was posted (when known) instead of the day it was saved. */
        public boolean byPosted;

        public Options copy() {
            Options o = new Options();
            o.filter = filter; o.search = search; o.account = account; o.author = author; o.source = source;
            o.collection = collection; o.locked = locked; o.byPosted = byPosted;
            return o;
        }
    }

    /** One person in the side menu: how many of their files there are and their size. */
    public static final class Person {
        public final String author;
        public int count;
        public long bytes;
        /** Their newest saved profile picture file, or null. */
        public MediaItem face;

        Person(String author) { this.author = author; }
    }

    private MediaQuery() {}

    public static boolean matches(MediaItem it, Options o) {
        if (it.locked != o.locked) return false;
        if (!matches(it, o.filter)) return false;
        if (o.source != null && it.source() != o.source) return false;
        if (o.author != null && !o.author.equalsIgnoreCase(it.author == null ? "" : it.author)) return false;
        if (o.collection != null && !it.collections.contains(o.collection)) return false;
        return matchesAccount(it, o.account);
    }

    /** How many files {@code o} shows (search ignored). */
    public static int count(List<MediaItem> all, Options o) {
        int n = 0;
        for (MediaItem it : all) if (matches(it, o)) n++;
        return n;
    }

    /**
     * Everyone whose files {@code o} would show without its person choice, most files first
     * (then by name). Files with no known author are left out.
     */
    public static List<Person> people(List<MediaItem> all, Options o) {
        Options any = o.copy();
        any.author = null;
        Map<String, Person> by = new LinkedHashMap<>();
        for (MediaItem it : all) {
            if (it.author == null || !matches(it, any)) continue;
            String key = it.author.toLowerCase(Locale.ROOT);
            Person p = by.get(key);
            if (p == null) by.put(key, p = new Person(it.author));
            p.count++;
            p.bytes += Math.max(0, it.size);
            if (it.source() == MediaName.Source.PROFILE && it.kind() == MediaName.Kind.PHOTO && !it.failed()
                    && (p.face == null || it.savedAt > p.face.savedAt)) p.face = it;
        }
        List<Person> out = new ArrayList<>(by.values());
        out.sort(Comparator.comparingInt((Person p) -> -p.count).thenComparing(p -> p.author.toLowerCase(Locale.ROOT)));
        return out;
    }

    /** The time a file is ordered and grouped by. */
    static long when(MediaItem it, boolean byPosted, long now) {
        if (!byPosted) return it.savedAt;
        long p = it.postedAt(now);
        return p > 0 ? p : it.savedAt;
    }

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
        Options o = new Options();
        o.filter = filter;
        o.search = search;
        o.account = account;
        return run(all, o, typeWords, zone, System.currentTimeMillis());
    }

    public static Result run(List<MediaItem> all, Options o, Map<MediaName.Source, String> typeWords,
                             TimeZone zone, long now) {
        List<MediaItem> list = new ArrayList<>();
        Map<MediaItem, Long> at = new java.util.IdentityHashMap<>();
        for (MediaItem it : all)
            if (matches(it, o) && matchesSearch(it, o.search, typeWords)) {
                list.add(it);
                at.put(it, when(it, o.byPosted, now));
            }
        // newest first; the slides of an album in their own order
        list.sort(Comparator.comparingLong((MediaItem m) -> at.get(m)).reversed()
                .thenComparing(m -> m.albumKey() == null ? "" : m.albumKey())
                .thenComparingInt(m -> m.slide)
                .thenComparing(m -> m.name == null ? "" : m.name));
        Result r = new Result();
        Map<String, Tile> albums = new LinkedHashMap<>();
        Day day = null;
        for (MediaItem it : list) {
            long d = dayOf(at.get(it), zone);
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
