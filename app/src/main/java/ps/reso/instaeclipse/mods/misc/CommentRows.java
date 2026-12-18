package ps.reso.instaeclipse.mods.misc;

import java.util.List;
import java.util.Map;

/** Finds the comment behind a row of the comments list (rows: user, text, id, parent id, ...). */
final class CommentRows {
    private CommentRows() {}

    /**
     * The noted Comment behind a list row: the one whose id the row carries. A reply's row carries its
     * parent's id too, so the reply wins over the comment it answers.
     */
    static String[] forIds(Map<String, String[]> byId, List<String> ids, String user) {
        String[] best = null;
        for (String id : ids) {
            String[] r = byId.get(id);
            if (r == null || !r[0].equals(user)) continue;
            if (best == null || r[3].equals(best[2])) best = r;
        }
        return best;
    }
}
