package ps.reso.instaeclipse.analyzer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The Analyzer's rules, without storage or Android: how a look at one of your own lists changes
 * what is known, which changes that look proves, and what the lists say together.
 *
 * <p>Instagram lists your followers newest first. So when you open the list and someone unknown
 * shows above the first person already known, they are new since you last looked. Someone
 * unknown further down is simply someone this phone had not seen yet (you hadn't scrolled that
 * far): added quietly, no event. Who left can only be told from a list loaded to the end (a full
 * update); a part of a list never says anyone is gone. Your own follows and unfollows come from
 * the action itself, with its exact time.
 */
public final class AnalyzerLogic {

    public static final String FOLLOWERS = "followers";
    public static final String FOLLOWING = "following";

    // event types
    public static final String NEW_FOLLOWER = "new_follower";
    public static final String LOST_FOLLOWER = "lost_follower";
    public static final String YOU_FOLLOWED = "you_followed";
    public static final String YOU_UNFOLLOWED = "you_unfollowed";
    public static final String PROFILE_CHANGE = "profile_change";

    /** Someone in one of your lists. */
    public static final class Person {
        public final String id;
        public String username, fullName, pic;
        public boolean present = true;
        /** Gone from one complete list, not yet confirmed by the next one. */
        public boolean pending;
        public long firstSeen, lastSeen;

        public Person(String id, String username, String fullName, String pic) {
            this.id = id;
            this.username = username;
            this.fullName = fullName;
            this.pic = pic;
        }
    }

    /** One of your lists as known on this phone. */
    public static final class ListState {
        public final Map<String, Person> people = new LinkedHashMap<>();
        /** True once the list was seen at least once (from then on new people at the top are events). */
        public boolean baselined;
        /** When the list last loaded to the end (0 = never): only then can anyone be "lost". */
        public long lastFull;
        public long lastSeen;
        /** Filled by the last {@link #observe}: losses it confirmed, and losses it took back. */
        public final List<String> confirmed = new ArrayList<>(), retracted = new ArrayList<>();

        public Set<String> presentIds() {
            Set<String> out = new LinkedHashSet<>();
            for (Person p : people.values()) if (p.present) out.add(p.id);
            return out;
        }
    }

    /** A change. {@code exact}: the time is when it happened (your action), not when it was noticed. */
    public static final class Event {
        public final long ts;
        public final String type, id, username, fullName, detail;
        public final boolean exact;

        public Event(long ts, String type, String id, String username, String fullName, String detail, boolean exact) {
            this.ts = ts;
            this.type = type;
            this.id = id;
            this.username = username;
            this.fullName = fullName;
            this.detail = detail;
            this.exact = exact;
        }
    }

    /** Detail of a loss seen in one complete list only. */
    public static final String UNCONFIRMED = "unconfirmed";

    public static boolean unconfirmed(Event e) {
        return UNCONFIRMED.equals(e.detail) && (LOST_FOLLOWER.equals(e.type) || YOU_UNFOLLOWED.equals(e.type));
    }

    private AnalyzerLogic() {}

    /**
     * Applies a look at {@code list} ("followers" or "following"): {@code seen} in Instagram's order
     * (top first), {@code complete} when it was loaded to the end. Changes {@code state} and returns
     * the events it proves.
     */
    public static List<Event> observe(ListState state, String list, List<Person> seen, boolean complete, long now) {
        List<Event> out = new ArrayList<>();
        state.confirmed.clear();
        state.retracted.clear();
        if (seen.isEmpty() && !complete) return out;
        boolean followers = FOLLOWERS.equals(list);
        long prevFull = state.lastFull;
        int firstKnown = -1;
        for (int i = 0; i < seen.size(); i++) {
            Person k = state.people.get(seen.get(i).id);
            if (k != null && k.present) { firstKnown = i; break; }
        }
        Set<String> inLook = new LinkedHashSet<>();
        for (int i = 0; i < seen.size(); i++) {
            Person s = seen.get(i);
            if (s.id == null || !inLook.add(s.id)) continue;
            Person k = state.people.get(s.id);
            if (k != null && k.present) {
                String change = change(k, s);
                if (change != null) out.add(new Event(now, PROFILE_CHANGE, s.id, s.username, s.fullName, change, false));
                k.username = s.username != null ? s.username : k.username;
                k.fullName = s.fullName != null ? s.fullName : k.fullName;
                k.pic = s.pic != null ? s.pic : k.pic;
                k.lastSeen = now;
                continue;
            }
            if (k != null && k.pending) {
                // counted as lost after one complete list, but here again: it was a wrong loss
                k.present = true;
                k.pending = false;
                k.lastSeen = now;
                state.retracted.add(k.id);
                continue;
            }
            // new to this list (or back after leaving it). Proven new: above the first known person of
            // the followers list (newest first), or anywhere in a full list when the last full list
            // is known too. The following list's order is not by date, so only full lists count there.
            boolean provenNew = state.baselined && ((followers && firstKnown >= 0 && i < firstKnown)
                    || (complete && prevFull > 0));
            if (provenNew) {
                out.add(new Event(now, followers ? NEW_FOLLOWER : YOU_FOLLOWED, s.id, s.username, s.fullName, null, false));
            }
            Person p = k != null ? k : new Person(s.id, s.username, s.fullName, s.pic);
            if (k != null) { k.username = s.username; k.fullName = s.fullName; k.pic = s.pic; }
            p.present = true;
            if (p.firstSeen == 0) p.firstSeen = now;
            p.lastSeen = now;
            state.people.put(p.id, p);
        }
        if (complete) {
            for (Person k : state.people.values()) {
                if (inLook.contains(k.id)) continue;
                if (!k.present) {
                    // missing again from the next complete list: the loss holds
                    if (k.pending) { k.pending = false; state.confirmed.add(k.id); }
                    continue;
                }
                k.present = false;
                if (state.baselined) {
                    k.pending = true;
                    out.add(new Event(now, followers ? LOST_FOLLOWER : YOU_UNFOLLOWED, k.id, k.username, k.fullName, UNCONFIRMED, false));
                }
            }
            state.lastFull = now;
        }
        if (!inLook.isEmpty() || complete) state.baselined = true;
        state.lastSeen = now;
        return out;
    }

    /**
     * Your own follow or unfollow, with its exact time: an event, and the Following list updated so
     * a later look doesn't report it again.
     */
    public static Event action(ListState following, boolean follow, Person who, long now) {
        Person k = following.people.get(who.id);
        if (follow) {
            Person p = k != null ? k : new Person(who.id, who.username, who.fullName, who.pic);
            p.present = true;
            if (p.firstSeen == 0) p.firstSeen = now;
            p.lastSeen = now;
            if (who.username != null) p.username = who.username;
            following.people.put(p.id, p);
        } else if (k != null) {
            k.present = false;
        }
        return new Event(now, follow ? YOU_FOLLOWED : YOU_UNFOLLOWED, who.id, who.username, who.fullName, null, true);
    }

    /** "username a → b", "name", "photo" (comma separated), or null when nothing changed. */
    static String change(Person before, Person now) {
        List<String> parts = new ArrayList<>();
        if (now.username != null && before.username != null && !now.username.equals(before.username))
            parts.add("username " + before.username + " → " + now.username);
        if (now.fullName != null && before.fullName != null && !now.fullName.equals(before.fullName))
            parts.add("name " + before.fullName + " → " + now.fullName);
        String a = picKey(before.pic), b = picKey(now.pic);
        if (a != null && b != null && !a.equals(b)) parts.add("photo");
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    /**
     * The part of a profile picture address that names the picture: its file name without the
     * signed query (the query changes on every load; the file only when the picture does).
     */
    static String picKey(String url) {
        if (url == null || url.isEmpty()) return null;
        String u = url;
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        int s = u.lastIndexOf('/');
        u = s >= 0 ? u.substring(s + 1) : u;
        return u.isEmpty() ? null : u;
    }

    // ---- what the lists say together ----

    /** People you follow who don't follow you (among the people seen in both lists so far). */
    public static List<Person> notFollowingBack(ListState followers, ListState following) {
        return minus(following, followers.presentIds());
    }

    /** {@link #notFollowingBack}, without the people on your keep list ({@code keep}: user ids). */
    public static List<Person> notFollowingBack(ListState followers, ListState following, Collection<String> keep) {
        List<Person> out = notFollowingBack(followers, following);
        if (keep != null && !keep.isEmpty()) out.removeIf(p -> keep.contains(p.id));
        return out;
    }

    /** People who follow you whom you don't follow. */
    public static List<Person> youDontFollowBack(ListState followers, ListState following) {
        return minus(followers, following.presentIds());
    }

    public static List<Person> mutual(ListState followers, ListState following) {
        Set<String> f = following.presentIds();
        List<Person> out = new ArrayList<>();
        for (Person p : followers.people.values()) if (p.present && f.contains(p.id)) out.add(p);
        return out;
    }

    private static List<Person> minus(ListState a, Set<String> b) {
        List<Person> out = new ArrayList<>();
        for (Person p : a.people.values()) if (p.present && !b.contains(p.id)) out.add(p);
        return out;
    }

    // ---- ranges, counts, chart ----

    public static final long DAY = 86_400_000L;

    /** Start of a range: 7 or 30 days back from {@code now}, or 0 for "since start" (days <= 0). */
    public static long rangeStart(long now, int days) {
        return days <= 0 ? 0 : now - days * DAY;
    }

    public static List<Event> inRange(Collection<Event> events, long from, long to) {
        List<Event> out = new ArrayList<>();
        for (Event e : events) if (e.ts >= from && e.ts <= to) out.add(e);
        return out;
    }

    public static int count(Collection<Event> events, String type) {
        int n = 0;
        for (Event e : events) if (type.equals(e.type)) n++;
        return n;
    }

    /**
     * Per-day counts of {@code type} for the {@code days} days ending with the day of {@code now}
     * ({@code dayStart}: the local midnight of today), oldest first.
     */
    public static int[] perDay(Collection<Event> events, String type, long dayStart, int days) {
        int[] out = new int[days];
        long first = dayStart - (days - 1) * DAY;
        for (Event e : events) {
            if (!type.equals(e.type) || e.ts < first) continue;
            int i = (int) ((e.ts - first) / DAY);
            if (i >= 0 && i < days) out[i]++;
        }
        return out;
    }

    /** Whether a new count sample is worth keeping: it changed, or the last one is 6 hours old. */
    public static boolean keepSample(long lastTs, int lastFollowers, int lastFollowing, long now, int followers, int following) {
        if (lastTs == 0) return true;
        if (followers != lastFollowers || following != lastFollowing) return true;
        return now - lastTs >= 6 * 3_600_000L;
    }

    /** The exact number a tab title starts with ("1,234 followers"), or -1 ("1.2K followers", no number). */
    public static int exactCount(CharSequence text) {
        if (text == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(\\d{1,3}(?:[.,\\u00a0\\u202f ]\\d{3})*|\\d+)(?=\\s+\\p{L})")
                .matcher(text);
        if (!m.find()) return -1;
        try {
            long v = Long.parseLong(m.group(1).replaceAll("[^0-9]", ""));
            return v > Integer.MAX_VALUE ? -1 : (int) v;
        } catch (NumberFormatException e) {
            return -1;
        }
    }


    // ---- CSV ----

    public static String csvField(String s) {
        if (s == null) return "";
        // a leading = + - @ would run as a formula in a spreadsheet
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        boolean quote = s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r");
        return quote ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /** The changes as CSV: time (ISO-8601 UTC), change, exact, username, name, id, details. */
    public static String eventsCsv(List<Event> events) {
        StringBuilder sb = new StringBuilder("time,change,exact_time,username,full_name,user_id,details\n");
        java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT);
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        for (Event e : events) {
            sb.append(iso.format(new java.util.Date(e.ts))).append(',')
                    .append(csvField(e.type)).append(',')
                    .append(e.exact ? "yes" : "no").append(',')
                    .append(csvField(e.username)).append(',')
                    .append(csvField(e.fullName)).append(',')
                    .append(csvField(e.id)).append(',')
                    .append(csvField(e.detail)).append('\n');
        }
        return sb.toString();
    }

    /** A list of people as CSV: username, name, id. */
    public static String peopleCsv(Collection<Person> people) {
        StringBuilder sb = new StringBuilder("username,full_name,user_id\n");
        for (Person p : people)
            sb.append(csvField(p.username)).append(',').append(csvField(p.fullName)).append(',').append(csvField(p.id)).append('\n');
        return sb.toString();
    }

    static boolean same(String a, String b) { return Objects.equals(a, b); }
}
