package ps.reso.instaeclipse.mods.ghost;

import android.annotation.SuppressLint;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * The messages on screen in a chat that Instagram draws with Compose.
 *
 * <p>Instagram has it since 451, next to the RecyclerView ({@code id/message_list}), and a server setting
 * decides which of the two a chat gets. The Compose one sits in
 * {@code id/direct_thread_lazy_column_host}, and the RecyclerView is then 0 pixels in size.
 *
 * <p>The host view carries Instagram's own row lookup as a tag ({@code id/direct_thread_row_anchor_lookup},
 * X.04WB on 459, X.0Fsk on 455). Its {@code (Function1<message, Boolean>) -> List} method gives the
 * place on screen of every visible message the function accepts, so nothing of Compose itself is touched.
 * Found by the row key prefix it uses and that shape. 451 and 452 have a lookup without this method.
 */
final class ComposeChatRows {

    private static final String TAG = "(InstaEclipse | ComposeChat) ";
    private static final String ROW_KEY = "DIRECT_THREAD_MESSAGE_LIST:DIRECT_THREAD_MESSAGE_ROW:";
    private static final String CACHE_KEY = "ComposeChat_visibleRows";
    private static final String FUNCTION1 = "kotlin.jvm.functions.Function1";

    /** A visible message, in pixels of the host view. */
    static final class Row {
        final Object message;
        final float top, bottom;
        private final List<String> ids;

        Row(Object message, float top, float bottom) {
            this(message, top, bottom, Collections.emptyList());
        }

        Row(Object message, float top, float bottom, List<String> ids) {
            this.message = message;
            this.top = top;
            this.bottom = bottom;
            this.ids = ids;
        }

        /** True when {@code other} is this row's message, also as another object with the same id. */
        boolean shows(Object other) {
            try { return message == other || hasId(other, ids); } catch (IllegalAccessException e) { return false; }
        }
    }

    private static Method visibleRows;
    private static Class<?> function1;
    private static boolean searched;

    private ComposeChatRows() {}

    /** False when this Instagram version has no such lookup: then only the RecyclerView is supported. */
    static synchronized boolean install(DexKitBridge bridge, ClassLoader loader) {
        if (searched) return visibleRows != null;
        searched = true;
        try {
            function1 = loader.loadClass(FUNCTION1);
            List<Method> found = DexKitCache.isCacheValid() ? DexKitCache.loadMethods(CACHE_KEY, loader) : null;
            if (found == null || found.size() != 1) {
                found = new ArrayList<>();
                for (MethodData md : StringTables.findMethodUsingStrings(bridge,
                        m -> m.returnType("java.util.List").paramTypes(FUNCTION1), ROW_KEY)) {
                    Method m = md.getMethodInstance(loader);
                    if (!Modifier.isStatic(m.getModifiers())) found.add(m);
                }
                if (found.size() != 1) {
                    ModuleLog.line(TAG + "row lookup: " + found.size() + " matches");
                    return false;
                }
                DexKitCache.saveMethods(CACHE_KEY, found);
            }
            found.get(0).setAccessible(true);
            visibleRows = found.get(0);
            ModuleLog.line(TAG + "✅ row lookup → " + visibleRows.getDeclaringClass().getName() + "." + visibleRows.getName());
            return true;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ row lookup: " + t.getClass().getSimpleName());
            return false;
        }
    }

    /** The Compose chat on screen in {@code screen}, or null when the chat uses the RecyclerView. */
    @SuppressLint("DiscouragedApi")
    static View hostIn(View screen) {
        if (visibleRows == null) return null;
        int id = screen.getResources().getIdentifier("direct_thread_lazy_column_host", "id", screen.getContext().getPackageName());
        if (id == 0) return null;
        // Chats below the open one keep their own host.
        ArrayDeque<View> views = new ArrayDeque<>();
        views.add(screen);
        while (!views.isEmpty()) {
            View v = views.poll();
            if (v.getVisibility() != View.VISIBLE) continue;
            if (v.getId() == id) {
                if (v.isShown() && v.getWidth() > 0 && v.getHeight() > 0 && lookupOf(v) != null) return v;
            } else if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) views.add(g.getChildAt(i));
            }
        }
        return null;
    }

    @SuppressLint("DiscouragedApi")
    private static Object lookupOf(View host) {
        int id = host.getResources().getIdentifier("direct_thread_row_anchor_lookup", "id", host.getContext().getPackageName());
        Object tag = id != 0 ? host.getTag(id) : null;
        return visibleRows.getDeclaringClass().isInstance(tag) ? tag : null;
    }

    /** The visible messages {@code wanted} accepts, top and bottom cut off at the edges of the chat. Main thread. */
    static List<Row> rows(View host, Predicate<Object> wanted) {
        try {
            Object lookup = lookupOf(host);
            if (lookup == null) return Collections.emptyList();
            int[] origin = new int[2];
            host.getLocationOnScreen(origin);
            return rows(lookup, visibleRows, function1, wanted, origin[1]);
        } catch (Throwable ignored) { return Collections.emptyList(); }
    }

    static List<Row> rows(Object lookup, Method visibleRows, Class<?> function1, Predicate<Object> wanted, float originY)
            throws ReflectiveOperationException {
        List<Object> asked = new ArrayList<>();
        Object filter = Proxy.newProxyInstance(function1.getClassLoader(), new Class<?>[]{function1}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "invoke":
                    boolean yes = wanted.test(args[0]);
                    if (yes) asked.add(args[0]);
                    return yes;
                case "equals": return proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                default: return "IEVisibleRows";
            }
        });
        List<Row> rows = new ArrayList<>();
        int next = 0;
        for (Object place : (List<?>) visibleRows.invoke(lookup, filter)) {
            RectF bounds = null;
            List<String> ids = new ArrayList<>();
            for (Field f : SafeReflect.fields(place.getClass())) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(place);
                if (v instanceof RectF r) bounds = r;
                else if (v instanceof String s && !s.isEmpty()) ids.add(s);
            }
            if (bounds == null) continue;
            // Same order as asked; a message whose row is cut off completely has no place.
            for (int i = next; i < asked.size(); i++) {
                if (!hasId(asked.get(i), ids)) continue;
                rows.add(new Row(asked.get(i), bounds.top - originY, bounds.bottom - originY, ids));
                next = i + 1;
                break;
            }
        }
        return rows;
    }

    /** True when both lists hold the same messages at the same places. */
    static boolean samePlaces(List<Row> a, List<Row> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Row x = a.get(i), y = b.get(i);
            if (x.message != y.message || x.top != y.top || x.bottom != y.bottom) return false;
        }
        return true;
    }

    /** True when {@code message} carries one of {@code ids} (its id or the client's id for it). */
    private static boolean hasId(Object message, List<String> ids) throws IllegalAccessException {
        for (Class<?> c = message.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                f.setAccessible(true);
                Object v = f.get(message);
                if (v != null && ids.contains(v)) return true;
            }
        }
        return false;
    }
}
