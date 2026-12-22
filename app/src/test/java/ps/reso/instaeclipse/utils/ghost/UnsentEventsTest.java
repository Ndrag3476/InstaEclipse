package ps.reso.instaeclipse.utils.ghost;

import static org.junit.Assert.*;

import org.junit.Test;

public class UnsentEventsTest {
    @Test public void removeOfAChatItemIsAnUnsend() {
        assertArrayEquals(new String[]{"340282", "3201"}, UnsentEvents.removedItem("remove", "/direct_v2/threads/340282/items/3201"));
        assertArrayEquals(new String[]{"t", "i"}, UnsentEvents.removedItem("remove", "direct_v2/threads/t/items/i/"));
    }

    @Test public void otherOpsAndPathsAreNot() {
        assertNull(UnsentEvents.removedItem("add", "/direct_v2/threads/1/items/2"));
        assertNull(UnsentEvents.removedItem("replace", "/direct_v2/threads/1/items/2"));
        assertNull(UnsentEvents.removedItem("remove", "/direct_v2/threads/1"));
        assertNull(UnsentEvents.removedItem("remove", "/direct_v2/threads/1/items/2/reactions/likes/3"));
        assertNull(UnsentEvents.removedItem("remove", null));
    }

    @Test public void deletePushCarriesThreadAndItem() {
        assertArrayEquals(new String[]{"340282", "3201"},
                UnsentEvents.pushedRemoval("direct_v2_delete_item", "ig://direct_v2?did=340282&x=3201&s=1"));
        assertArrayEquals(new String[]{"t", "i"}, UnsentEvents.pushedRemoval("direct_v2_delete_item", "ig://direct_v2?dx=i&did=t#a"));
    }

    @Test public void otherPushesAreNot() {
        assertNull(UnsentEvents.pushedRemoval("direct_v2_message", "ig://direct_v2?did=1&x=2"));
        assertNull(UnsentEvents.pushedRemoval("direct_v2_delete_item", "ig://direct_v2?did=1"));
        assertNull(UnsentEvents.pushedRemoval("direct_v2_delete_item", "ig://direct_v2"));
    }
}
