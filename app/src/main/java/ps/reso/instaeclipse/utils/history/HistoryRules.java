package ps.reso.instaeclipse.utils.history;

import java.net.URI;
import java.util.Locale;

import ps.reso.instaeclipse.mediacenter.MediaName;

/** History without Android: what counts as one visit, how long things stay, how they are opened again. */
public final class HistoryRules {
    public static final String POST = "post", REEL = "reel", STORY = "story", HIGHLIGHT = "highlight", PROFILE = "profile";

    static final long DAY = 86_400_000L;
    /** Coming back to the same thing sooner than this is still the same visit. */
    static final long SAME_VISIT = 10 * 60_000L;
    private static final int[] KEEP_DAYS = {0, 7, 30, 90, 365};
    private static final int[] PREVIEW_MB = {50, 100, 250, 500};

    private HistoryRules() { }

    /** The media number of "123_456" (media_owner), or null when it isn't one. */
    public static String pk(String id) {
        if (id == null) return null;
        int cut = id.indexOf('_');
        String pk = cut >= 0 ? id.substring(0, cut) : id;
        return pk.matches("\\d{1,20}") ? pk : null;
    }

    /** One row per media, so a reel seen in the feed and again in Reels is one entry. */
    static String key(String kind, String pk) {
        return PROFILE.equals(kind) ? "u" + pk : pk;
    }

    /** Entries last seen before this are dropped; 0 = keep everything. */
    static long cutoff(int choice, long now) {
        int days = choice > 0 && choice < KEEP_DAYS.length ? KEEP_DAYS[choice] : 0;
        return days == 0 ? 0 : now - days * DAY;
    }

    static long previewCap(int choice) {
        return PREVIEW_MB[Math.max(0, Math.min(choice, PREVIEW_MB.length - 1))] * 1024L * 1024L;
    }

    static boolean newVisit(long lastSeen, long now) {
        return now - lastSeen >= SAME_VISIT || now < lastSeen;
    }

    /** A story can be opened for a day after it was posted (its number carries that time). */
    public static boolean storyGone(String kind, String pk, long now) {
        if (!STORY.equals(kind)) return false;
        long posted = MediaName.postedAt(pk, now);
        return posted > 0 && now - posted > DAY;
    }

    public static String profileLink(String user) {
        return user != null && user.matches("[A-Za-z0-9._]{1,30}") ? "https://www.instagram.com/" + user + "/" : null;
    }

    /** Instagram's own link to the entry, or null when there is no way back to it. */
    public static String link(String kind, String pk, String user, String highlight) {
        switch (kind) {
            case POST:
            case REEL: {
                String code = MediaName.shortcode(pk);
                return code == null ? null : "https://www.instagram.com/" + (REEL.equals(kind) ? "reel/" : "p/") + code + "/";
            }
            case HIGHLIGHT:
                if (highlight != null && highlight.matches("\\d{1,20}"))
                    return "https://www.instagram.com/stories/highlights/" + highlight + "/";
                return profileLink(user);
            case STORY:
                return profileLink(user) == null || pk(pk) == null ? null
                        : "https://www.instagram.com/stories/" + user + "/" + pk + "/";
            default:
                return profileLink(user);
        }
    }

    /** Previews come only from the picture addresses Instagram uses itself. */
    static boolean isInstagramPicture(String url) {
        try {
            URI u = new URI(url);
            String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            return "https".equalsIgnoreCase(u.getScheme()) && (h.endsWith(".cdninstagram.com") || h.endsWith(".fbcdn.net"));
        } catch (Exception e) {
            return false;
        }
    }
}
