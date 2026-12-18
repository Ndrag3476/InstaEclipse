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
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++)
            if (matches(query, labels.get(i), sections.get(i))) out.add(i);
        out.sort((a, b) -> Integer.compare(score(query, labels.get(b)), score(query, labels.get(a))));
        return out;
    }
}
