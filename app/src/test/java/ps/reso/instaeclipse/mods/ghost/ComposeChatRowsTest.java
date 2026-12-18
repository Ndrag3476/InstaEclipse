package ps.reso.instaeclipse.mods.ghost;

import static org.junit.Assert.*;

import android.graphics.RectF;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33, application = android.app.Application.class)
public class ComposeChatRowsTest {

    /** Shaped like Kotlin's. */
    public interface Function1 { Object invoke(Object value); }

    static class BaseMessage { String clientId, id, sender; }

    static final class Message extends BaseMessage {
        Message(String clientId, String id, String sender) { this.clientId = clientId; this.id = id; this.sender = sender; }
    }

    static final class Place {
        final RectF bounds; final String clientId, id;
        Place(float top, float bottom, Message m) { bounds = new RectF(0, top, 1080, bottom); clientId = m.clientId; id = m.id; }
    }

    /** Instagram's row lookup: rows 100 px high, a message without a place is cut off completely. */
    static final class Lookup {
        final List<Message> visible; final Message cutOff;
        Lookup(Message cutOff, Message... visible) { this.cutOff = cutOff; this.visible = List.of(visible); }

        public List<Object> rows(Function1 wanted) {
            List<Object> places = new ArrayList<>();
            float top = 300;
            for (Message m : visible) {
                if ((Boolean) wanted.invoke(m) && m != cutOff) places.add(new Place(top, top + 100, m));
                top += 100;
            }
            return places;
        }
    }

    private static final Message A = new Message("c1", "10", "me"), B = new Message("c2", "20", "me"), C = new Message("c3", null, "other");

    private static List<ComposeChatRows.Row> rows(Lookup lookup, Predicate<Object> wanted) throws Exception {
        Method method = Lookup.class.getDeclaredMethod("rows", Function1.class);
        return ComposeChatRows.rows(lookup, method, Function1.class, wanted, 200);
    }

    @Test public void everyMessageGetsItsOwnPlaceInsideTheChat() throws Exception {
        List<ComposeChatRows.Row> rows = rows(new Lookup(null, A, B, C), m -> true);
        assertEquals(3, rows.size());
        assertSame(B, rows.get(1).message);
        assertEquals(200f, rows.get(1).top, 0);
        assertEquals(300f, rows.get(1).bottom, 0);
        assertSame(C, rows.get(2).message);
    }

    @Test public void onlyWantedMessagesAreGiven() throws Exception {
        List<ComposeChatRows.Row> rows = rows(new Lookup(null, A, B, C), m -> m == C);
        assertEquals(1, rows.size());
        assertSame(C, rows.get(0).message);
        assertEquals(300f, rows.get(0).top, 0);
    }

    @Test public void aRowWithoutAPlaceDoesNotShiftTheOthers() throws Exception {
        List<ComposeChatRows.Row> rows = rows(new Lookup(A, A, B, C), m -> true);
        assertEquals(2, rows.size());
        assertSame(B, rows.get(0).message);
        assertEquals(200f, rows.get(0).top, 0);
    }

    @Test public void aRowShowsItsMessageAlsoAsAnotherObject() throws Exception {
        ComposeChatRows.Row row = rows(new Lookup(null, A), m -> true).get(0);
        assertTrue(row.shows(new Message("c1", "10", "me")));
        assertFalse("the same sender is not the same message", row.shows(B));
    }

    @Test public void placesAreComparedByMessageAndPosition() throws Exception {
        Lookup chat = new Lookup(null, A, B);
        assertTrue(ComposeChatRows.samePlaces(rows(chat, m -> true), rows(chat, m -> true)));
        assertFalse(ComposeChatRows.samePlaces(rows(chat, m -> true), rows(chat, m -> m == A)));
        assertFalse(ComposeChatRows.samePlaces(rows(chat, m -> m == A), rows(chat, m -> m == B)));
    }
}
