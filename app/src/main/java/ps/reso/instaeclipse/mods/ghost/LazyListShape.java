package ps.reso.instaeclipse.mods.ghost;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The members of Compose's LazyListState, found by shape. Instagram keeps the names of the
 * classes but renames their members with every version: 457 reads the first visible item with
 * A00, 459 with A02.
 */
final class LazyListShape {
    /** Where the list stands: the first visible item, then how far it is scrolled off. */
    private final List<Method> ints = new ArrayList<>();
    private Method layout;
    /** requestScrollToItem(index, offset), the only public void method with two ints. */
    final Method request;

    private static LazyListShape last;
    private static Class<?> lastType;

    static synchronized LazyListShape of(Class<?> state) {
        if (state != lastType) {
            last = new LazyListShape(state);
            lastType = state;
        }
        return last;
    }

    private LazyListShape(Class<?> state) {
        Class<?> measured = null;
        for (Field f : state.getDeclaredFields()) {
            if (f.getType().getName().endsWith("LazyListMeasureResult")) measured = f.getType();
        }
        List<Method> requests = new ArrayList<>();
        for (Method m : state.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.isSynthetic()) continue;
            Class<?>[] args = m.getParameterTypes();
            Class<?> result = m.getReturnType();
            if (args.length == 0 && result == int.class) ints.add(m);
            else if (args.length == 0 && "getLayoutInfo".equals(m.getName())) layout = m;
            else if (args.length == 0 && layout == null && measured != null && result != Object.class
                    && result.isAssignableFrom(measured)) layout = m;
            else if (args.length == 2 && args[0] == int.class && args[1] == int.class
                    && result == void.class && Modifier.isPublic(m.getModifiers())) requests.add(m);
        }
        // Index comes before offset, in the stock names as in the renamed ones.
        ints.sort(Comparator.comparing((Method m) -> m.getName().length()).thenComparing(Method::getName));
        request = requests.size() == 1 ? requests.get(0) : null;
        for (Method m : ints) m.setAccessible(true);
        if (layout != null) layout.setAccessible(true);
        if (request != null) request.setAccessible(true);
    }

    int firstVisible(Object state) { return readInt(state, 0); }

    int firstOffset(Object state) { return readInt(state, 1); }

    private int readInt(Object state, int at) {
        // Two, or it isn't the class we know.
        if (ints.size() != 2) return -1;
        try {
            return (Integer) ints.get(at).invoke(state);
        } catch (ReflectiveOperationException e) {
            return -1;
        }
    }

    Object layout(Object state) {
        try {
            return layout == null ? null : layout.invoke(state);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /**
     * The index of every visible item. It is the int field that goes up by one from item to item;
     * with one item, or two such fields, they are counted from the first visible one.
     * Null when neither is known.
     */
    static int[] indexes(List<?> items, int firstVisible) {
        int[] found = null;
        if (items.size() > 1) {
            for (Field f : items.get(0).getClass().getDeclaredFields()) {
                if (f.getType() != int.class || Modifier.isStatic(f.getModifiers())) continue;
                int[] values = read(f, items);
                if (values == null) continue;
                if (found != null) {
                    found = null;
                    break;
                }
                found = values;
            }
        }
        if (found != null || firstVisible < 0) return found;
        int[] counted = new int[items.size()];
        for (int i = 0; i < counted.length; i++) counted[i] = firstVisible + i;
        return counted;
    }

    private static int[] read(Field f, List<?> items) {
        int[] values = new int[items.size()];
        try {
            f.setAccessible(true);
            for (int i = 0; i < values.length; i++) {
                values[i] = f.getInt(items.get(i));
                if (values[i] < 0 || i > 0 && values[i] != values[i - 1] + 1) return null;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        return values;
    }
}
