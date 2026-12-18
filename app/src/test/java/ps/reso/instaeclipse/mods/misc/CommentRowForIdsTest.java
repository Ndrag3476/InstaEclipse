package ps.reso.instaeclipse.mods.misc;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Which noted comment a list row stands for (Instagram 459 rows carry ids instead of the comment). */
public class CommentRowForIdsTest {
    private final Map<String, String[]> noted = new HashMap<>();

    private String[] note(String user, String text, String id, String parent) {
        String[] r = {user, text, id, parent};
        noted.put(id, r);
        return r;
    }

    @Test public void findsTheCommentByTheRowsId() {
        String[] c = note("ann", "Best vibe!!", "17900000000000001", "");
        assertSame(c, CommentRows.forIds(noted, List.of("3992880494424690308", "17900000000000001"), "ann"));
    }

    @Test public void aReplyWinsOverTheOwnCommentItAnswers() {
        note("ann", "first", "1", "");
        String[] reply = note("ann", "second", "2", "1");
        assertSame(reply, CommentRows.forIds(noted, List.of("1", "2"), "ann"));
        assertSame(reply, CommentRows.forIds(noted, List.of("2", "1"), "ann"));
    }

    @Test public void neverShowsAnotherUsersComment() {
        note("bob", "parent", "1", "");
        assertNull(CommentRows.forIds(noted, List.of("1", "9"), "ann"));
    }
}
