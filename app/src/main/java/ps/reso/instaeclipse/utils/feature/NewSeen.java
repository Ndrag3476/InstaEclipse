package ps.reso.instaeclipse.utils.feature;

import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The "New" pills the user has already seen: a set of setting keys, stored as one comma-separated
 * string setting ({@link #KEY}) in the app and in Instagram. A row's pill shows until its row has
 * been shown once; then its key is added here and the pill is gone the next time the list is drawn.
 * The two sides exchange it through the normal settings sync, and every exchange is a union, so
 * seeing a row in either place clears it in both and nothing seen is ever lost.
 */
public final class NewSeen {
    public static final String KEY = "newFeaturesSeen";

    /**
     * Switches added in this release, the same in the app and in Instagram's menu (catalog
     * entries carry their own "since"). Next release: replace the list; seen keys stay seen.
     */
    public static final Set<String> NEW_FLAGS = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(
            java.util.Arrays.asList("confirmCalls", "confirmLikes", "confirmFollows", "confirmFeedRefresh",
                    "backLeavesHome", "disableSearchHistory", "hideInstants", "hideDmSuggestions", "hideStorySuggestions",
                    "enableStickerDownload", "profileSpoofer", "profileMenuTools", "postCountSpoof",
                    "profileAnalyzer", "profileFollowsYouLabel", "confirmFollow", "confirmUnfollow",
                    "glassExploreBar", "glassProfileBar", "glassStoryBar", "glassMenus")));

    private static final Pattern ITEM = Pattern.compile("[A-Za-z0-9_.:-]{1,80}");
    /** Keeps the setting small; far more than all the "New" rows there have ever been. */
    static final int MAX_KEYS = 400;

    private NewSeen() {}

    public static Set<String> parse(String stored) {
        Set<String> out = new TreeSet<>();
        if (stored == null || stored.isEmpty()) return out;
        for (String part : stored.split(",")) {
            String k = part.trim();
            if (ITEM.matcher(k).matches() && out.size() < MAX_KEYS) out.add(k);
        }
        return out;
    }

    static String join(Set<String> keys) {
        return String.join(",", keys);
    }

    public static boolean isSeen(String stored, String key) {
        return key != null && parse(stored).contains(key);
    }

    /** A pill shows for {@code key} when it is new in this release and not seen yet. */
    public static boolean showPill(boolean isNew, String stored, String key) {
        return isNew && !isSeen(stored, key);
    }

    /** True while any of {@code newKeys} is still unseen (a section's or a menu row's pill). */
    public static boolean anyUnseen(Collection<String> newKeys, String stored) {
        if (newKeys == null || newKeys.isEmpty()) return false;
        Set<String> seen = parse(stored);
        for (String k : newKeys) if (k != null && !seen.contains(k)) return true;
        return false;
    }

    /** Both sets together, in a stable order (so equal sets are equal strings). */
    public static String merge(String a, String b) {
        Set<String> all = parse(a);
        for (String k : parse(b)) if (all.size() < MAX_KEYS) all.add(k);
        return join(all);
    }

    /** {@code stored} plus {@code keys}; null when nothing new was added. */
    public static String add(String stored, Collection<String> keys) {
        Set<String> all = parse(stored);
        boolean changed = false;
        for (String k : keys) {
            if (k == null || !ITEM.matcher(k).matches() || all.size() >= MAX_KEYS) continue;
            changed |= all.add(k);
        }
        return changed ? join(all) : null;
    }
}
