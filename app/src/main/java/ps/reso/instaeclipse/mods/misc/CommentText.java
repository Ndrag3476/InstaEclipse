package ps.reso.instaeclipse.mods.misc;

import java.util.List;

/**
 * Picks what the person wrote out of all the texts a comment object holds. After "See translation"
 * Instagram keeps the translation in the same object, and it is often the longer of the two, so
 * length alone says nothing. No Android here, so it can be tested.
 */
final class CommentText {
    private CommentText() {}

    record Field(String name, String value) {}

    /** {@code sure}: there was only one candidate, so this field is the one to remember. */
    record Pick(Field field, boolean sure) {}

    /**
     * @param fields all text fields in the order of the class; the text comes before its translation
     * @param known  the field that held the text before, or null
     */
    static Pick pick(List<Field> fields, String known) {
        Field longest = null, first = null;
        int n = 0;
        for (Field f : fields) {
            if (!plausible(f.value())) continue;
            if (f.name().equals(known)) return new Pick(f, false);
            n++;
            if (first == null && written(f.value())) first = f;
            if (longest == null || f.value().length() > longest.value().length()) longest = f;
        }
        if (longest == null) return null;
        return new Pick(first != null ? first : longest, n == 1);
    }

    /** Not an id, a link or a colour. */
    static boolean plausible(String v) {
        return v != null && !v.trim().isEmpty() && !v.matches("\\d+(_\\d+)?") && !v.startsWith("http")
                && !v.matches("#[0-9a-fA-F]{6,8}");
    }

    /** Looks like something a person typed, not a name or a status word: a space or a letter outside plain Latin. */
    private static boolean written(String v) {
        for (int i = 0; i < v.length(); i++) if (Character.isWhitespace(v.charAt(i)) || v.charAt(i) > 127) return true;
        return false;
    }
}
