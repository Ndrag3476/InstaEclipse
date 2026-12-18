package ps.reso.instaeclipse.mods.ghost;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** The chat list is read the same way whatever its members are called. */
public class LazyListShapeTest {

    interface Layout {}

    static class LazyListMeasureResult implements Layout {}

    /** Named as in Instagram 459: the getters start at A02, A00 is a static helper. */
    public static class State459 {
        public LazyListMeasureResult A07 = new LazyListMeasureResult();
        int index = 12, offset = 340;

        public static int A00(State459 s) { return -7; }
        public int A02() { return index; }
        public int A03() { return offset; }
        public Layout A04() { return A07; }
        public void A07(int i, int o) { index = i; offset = o; }
        public void A08(int i, int o, boolean now) { throw new AssertionError("wrong one"); }
        public Object A09() { return "not the layout"; }
    }

    /** Named as in Instagram 457. */
    public static class State457 {
        public LazyListMeasureResult A06 = new LazyListMeasureResult();

        public int A00() { return 3; }
        public int A01() { return 25; }
        public Layout A02() { return A06; }
    }

    static class Item {
        final int size = 48, index, top;

        Item(int index, int top) { this.index = index; this.top = top; }
    }

    private static List<Item> items(int first, int count) {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < count; i++) items.add(new Item(first + i, 900 - 60 * i));
        return items;
    }

    @Test public void readsAndScrollsBothVersions() throws Exception {
        State459 state = new State459();
        LazyListShape shape = LazyListShape.of(State459.class);
        assertEquals(12, shape.firstVisible(state));
        assertEquals(340, shape.firstOffset(state));
        assertSame(state.A07, shape.layout(state));
        assertNotNull(shape.request);
        shape.request.invoke(state, 99, 0);
        assertEquals(99, shape.firstVisible(state));

        State457 old = new State457();
        shape = LazyListShape.of(State457.class);
        assertEquals(3, shape.firstVisible(old));
        assertEquals(25, shape.firstOffset(old));
        assertSame(old.A06, shape.layout(old));
        assertNull(shape.request);
    }

    @Test public void findsTheIndexOfEveryItem() {
        assertArrayEquals(new int[] {20, 21, 22}, LazyListShape.indexes(items(20, 3), 5));
        assertArrayEquals(new int[] {5}, LazyListShape.indexes(items(20, 1), 5));
        assertNull(LazyListShape.indexes(items(20, 1), -1));
    }
}
