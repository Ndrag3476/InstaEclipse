package ps.reso.instaeclipse.mods.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class CommentTextTest {
    private static CommentText.Field f(String n, String v) { return new CommentText.Field(n, v); }

    @Test public void theOriginalWinsOverALongerTranslation() {
        CommentText.Pick p = CommentText.pick(List.of(f("A0Q", "سلم الخيط والمخيط"), f("A0R", "18114061646277751"),
                f("A0T", "#df05ad8c"), f("A0V", "hand over the thread and the sewing needle")), null);
        assertEquals("A0Q", p.field().name());
        assertFalse(p.sure());
    }

    @Test public void aSingleTextIsRemembered() {
        CommentText.Pick p = CommentText.pick(List.of(f("A0Q", "Hola"), f("A0R", "123_456")), null);
        assertEquals("Hola", p.field().value());
        assertTrue(p.sure());
    }

    @Test public void theRememberedFieldWinsForOneWord() {
        List<CommentText.Field> l = List.of(f("A0P", "someone"), f("A0Q", "Hola"), f("A0V", "Hello there"));
        assertEquals("Hola", CommentText.pick(l, "A0Q").field().value());
    }

    @Test public void aRememberedFieldThatIsEmptyIsSkipped() {
        assertEquals("a b", CommentText.pick(java.util.Arrays.asList(f("A0Q", null), f("A0V", "a b")), "A0Q").field().value());
    }

    @Test public void nothingWritten() {
        assertNull(CommentText.pick(List.of(f("A0R", "18114061646277751"), f("A0S", "https://x.y"), f("A0T", " ")), null));
    }
}
