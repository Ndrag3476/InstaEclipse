package ps.reso.instaeclipse.utils.dialog;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Pure matching for the in-Instagram menu search (MenuSearchTest). */
public final class MenuSearch {
    private MenuSearch() {}

    /** Lower-case, accents and punctuation removed, spaces collapsed. */
    public static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        n = n.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return n;
    }

    /** Every query word must start a word of the label or section (prefix match, any order). */
    public static boolean matches(String query, String label, String section) {
        String q = normalize(query);
        if (q.isEmpty()) return false;
        String hay = " " + normalize(label) + " " + normalize(section) + " ";
        for (String w : q.split(" ")) {
            if (!hay.contains(" " + w)) return false;
        }
        return true;
    }

    /** Sections whose row only exists while something is paused (StartupGuard). */
    private static final List<String> PAUSED_ONLY_SECTIONS = List.of("showSafetyPauseSection");

    /** True when a section's row is in the menu right now, so search may list it too.
     *  A paused-only screen stays out of the results while nothing is paused. */
    public static boolean sectionVisible(String section, boolean pausedWork) {
        return pausedWork || !PAUSED_ONLY_SECTIONS.contains(section);
    }

    /** Score for ordering: label matches before section-only matches, then shorter labels. */
    public static int score(String query, String label) {
        String q = normalize(query), l = normalize(label);
        int s = 0;
        if (l.startsWith(q)) s += 100;
        boolean allInLabel = true;
        for (String w : q.split(" ")) if (!(" " + l).contains(" " + w)) { allInLabel = false; break; }
        if (allInLabel) s += 50;
        return s - Math.min(l.length(), 49);
    }

    /** Indices of matching items, best first; ties keep input order. */
    public static List<Integer> search(String query, List<String> labels, List<String> sections) {
        return search(query, labels, sections, null);
    }

    /** Same, but a row also matches by its English name ({@code english}, may be null or hold ""). */
    public static List<Integer> search(String query, List<String> labels, List<String> sections,
                                       List<String> english) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++)
            if (matches(query, labels.get(i), sections.get(i)) || matches(query, englishOf(english, i), ""))
                out.add(i);
        out.sort((a, b) -> Integer.compare(best(query, labels.get(b), englishOf(english, b)),
                best(query, labels.get(a), englishOf(english, a))));
        return out;
    }

    private static String englishOf(List<String> english, int i) {
        return english == null || i >= english.size() || english.get(i) == null ? "" : english.get(i);
    }

    private static int best(String query, String label, String english) {
        int s = score(query, label);
        return english.isEmpty() ? s : Math.max(s, score(query, english));
    }

    /**
     * Vertical scroll target to bring a row cleanly into view (upper third of the viewport,
     * with at least {@code minTopPaddingPx} above it), clamped to the scrollable range.
     */
    public static int computeFocusScrollY(int targetTop, int targetHeight, int viewportHeight,
                                          int contentHeight, int minTopPaddingPx) {
        int maxScroll = Math.max(0, contentHeight - Math.max(0, viewportHeight));
        if (maxScroll == 0) return 0;
        int lead = Math.max(Math.max(0, minTopPaddingPx), (viewportHeight - Math.max(0, targetHeight)) / 3);
        int desired = Math.max(0, targetTop - lead);
        return Math.min(desired, maxScroll);
    }

    /**
     * True when a rendered row title matches the search label, allowing trailing annotations
     * appended to rendered rows (e.g. " (Restart Instagram to apply)", " · ...", "\n...", or a
     * trailing "New" badge) without falsely matching unrelated longer titles.
     */
    public static boolean matchesRowLabel(String rendered, String targetLabel, String badgeText) {
        if (rendered == null || targetLabel == null) return false;
        String r = rendered.trim();
        String t = targetLabel.trim();
        if (t.isEmpty()) return false;
        if (badgeText != null && !badgeText.isEmpty()) {
            String suffix = " " + badgeText.trim();
            if (r.endsWith(suffix)) r = r.substring(0, r.length() - suffix.length()).trim();
        }
        if (r.equals(t)) return true;
        if (!r.startsWith(t) || r.length() <= t.length()) return false;
        String tail = r.substring(t.length());
        return tail.startsWith(" (") || tail.startsWith("(") || tail.startsWith(" \uFF08")
                || tail.startsWith("\uFF08") || tail.startsWith(" \u00B7")
                || tail.startsWith("\u00B7") || tail.startsWith("\n");
    }
}
