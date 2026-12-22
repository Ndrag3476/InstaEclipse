package ps.reso.instaeclipse.mods.ghost;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Comparator;
import java.util.List;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33, application = android.app.Application.class)
public class ReplacedChatsTest {
    private static final long NOW = 1_790_000_000_000L;

    static final class Message {
        final String id; final int place; final String micros; final Long received;
        Message(String id, int place, long sentMs) {
            this.id = id; this.place = place; micros = sentMs + "000"; received = NOW;
        }
    }

    private static Message old(String id, int place) { return new Message(id, place, NOW - 600_000); }

    private static List<Object> missing(List<Object> had, List<Object> page) {
        return ReplacedChats.missing(had, page, m -> ((Message) m).id, Comparator.comparingInt(m -> ((Message) m).place), NOW);
    }

    @Test public void theUnsentNewestMessageIsFound() {
        Message first = old("1", 1), unsent = old("2", 2);
        assertEquals(List.of(unsent), missing(List.of(first, unsent), List.of(old("1", 1))));
    }

    @Test public void messagesOlderThanThePageAreNotUnsent() {
        Message older = old("1", 1), unsent = old("3", 3);
        assertEquals(List.of(unsent), missing(List.of(older, old("2", 2), unsent, old("4", 4)), List.of(old("2", 2), old("4", 4))));
    }

    @Test public void olderMessagesTrimmedFromTheCacheAreNotUnsent() {
        Message trimmed1 = old("1", 1), trimmed2 = old("2", 2), unsent = old("5", 5);
        List<Object> gone = List.of(trimmed1, trimmed2, unsent);
        List<Object> page = List.of(old("3", 3), old("4", 4), old("6", 6));
        assertEquals(List.of(unsent), ReplacedChats.withinPage(gone, page, m -> ((Message) m).id,
                Comparator.comparingInt(m -> ((Message) m).place), NOW));
        assertTrue(ReplacedChats.withinPage(gone, page, m -> ((Message) m).id, null, NOW).isEmpty());
    }

    @Test public void aMessageThatJustArrivedIsLeftAlone() {
        assertTrue(missing(List.of(old("1", 1), new Message("2", 2, NOW - 3_000)), List.of(old("1", 1))).isEmpty());
    }

    @Test public void nothingIsConcludedFromAnEmptyOrUnreadablePage() {
        assertTrue(missing(List.of(old("1", 1)), List.of()).isEmpty());
        assertTrue(missing(List.of(old("2", 2)), List.of(old("1", 1), old(null, 3))).isEmpty());
    }

    @Test public void sentTimeIsTheEarliestTimeField() {
        assertEquals(NOW - 600_000, ReplacedChats.sentAt(old("1", 1), NOW));
        assertEquals(0, ReplacedChats.sentAt("no times here", NOW));
    }

    @Test public void chatsOfTwoAccountsAreKeptApart() {
        ReplacedChats chats = new ReplacedChats();
        Object first = new Object(), second = new Object();
        chats.remember("100:7", first);
        assertSame(first, chats.before("100:7", second));
        assertNull(chats.before("100:7", first));
        assertNull(chats.before("200:7", second));
        assertNull(chats.before(null, second));
    }

    @Test public void instagramsOwnLinesAreNotUnsentMessages() throws Exception {
        assertTrue(KeepUnsentMessagesHook.isNotice(new org.json.JSONObject().put("item_type", "action_log")));
        assertTrue(KeepUnsentMessagesHook.isNotice(new org.json.JSONObject().put("item_type", "expired_placeholder")));
        assertFalse(KeepUnsentMessagesHook.isNotice(new org.json.JSONObject().put("item_type", "text")));
        assertFalse(KeepUnsentMessagesHook.isNotice(null));
    }

    /** One-word and all-caps messages were missing from the history. */
    @Test public void shortTextsAreDescribedExactly() throws Exception {
        for (String text : new String[]{"hello", "OK", "\uD83D\uDE02"})
            assertEquals(text, ChatExportHook.describe(new org.json.JSONObject().put("item_type", "text").put("text", text)));
    }
}
