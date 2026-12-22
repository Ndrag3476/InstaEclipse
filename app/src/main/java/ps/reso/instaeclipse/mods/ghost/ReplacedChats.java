package ps.reso.instaeclipse.mods.ghost;

import java.lang.ref.SoftReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Remembers the last native object of each chat. A refresh of the inbox throws it away and builds a new one
 * from the server's page alone, so a message that was unsent meanwhile is gone without ever being removed.
 */
final class ReplacedChats {
    private static final int MAX = 200;
    /** A message this young may have arrived while the page was on its way. */
    static final long TOO_NEW_MS = 20_000;

    private final Map<String, SoftReference<Object>> last = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, SoftReference<Object>> eldest) { return size() > MAX; }
    };

    synchronized void remember(String chat, Object entry) {
        if (chat != null && entry != null) last.put(chat, new SoftReference<>(entry));
    }

    /** The object this chat had before {@code entry}, or null. */
    synchronized Object before(String chat, Object entry) {
        SoftReference<Object> known = chat == null ? null : last.get(chat);
        Object old = known == null ? null : known.get();
        return old == entry ? null : old;
    }

    /**
     * Messages the page should contain but does not. A page holds the newest part of a chat, so only
     * messages newer than its oldest one can be missing; older ones just were not asked for.
     */
    static List<Object> missing(List<Object> old, List<?> page, Function<Object, String> id, Comparator<Object> order, long now) {
        return withinPage(old, page, id, order, now);
    }

    /**
     * The part of {@code gone} a page could have told about: newer than the page's oldest message, not on the
     * page and not just arrived. A cached chat that Instagram trims to the fresh page loses its older
     * messages without anybody unsending them.
     */
    static List<Object> withinPage(List<Object> gone, List<?> page, Function<Object, String> id, Comparator<Object> order, long now) {
        List<Object> missing = new ArrayList<>();
        if (order == null) return missing;
        Set<String> present = new HashSet<>();
        Object oldest = null;
        for (Object message : page) {
            String known = id.apply(message);
            if (known == null) return missing; // unreadable page: nothing can be concluded
            present.add(known);
            if (oldest == null || order.compare(message, oldest) < 0) oldest = message;
        }
        if (oldest == null) return missing;
        for (Object message : gone) {
            String known = id.apply(message);
            if (known == null || present.contains(known) || order.compare(message, oldest) <= 0) continue;
            if (Math.abs(now - sentAt(message, now)) >= TOO_NEW_MS) missing.add(message);
        }
        return missing;
    }

    /** When a message was sent: its earliest field that is a time (ms or microseconds), 0 when there is none. */
    static long sentAt(Object message, long now) {
        long earliest = 0;
        for (Class<?> c = message.getClass(); c != null && c != Object.class; c = c.getSuperclass())
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())
                        || f.getType() != long.class && f.getType() != Long.class && f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(message);
                    if (value == null) continue;
                    String digits = value.toString();
                    if (digits.length() != 13 && digits.length() != 16) continue;
                    long time = Long.parseLong(digits);
                    if (digits.length() == 16) time /= 1000;
                    // Instagram started in 2010; a message cannot be from the future
                    if (time > 1_280_000_000_000L && time <= now + 60_000 && (earliest == 0 || time < earliest)) earliest = time;
                } catch (Throwable notATime) { /* another field */ }
            }
        return earliest;
    }
}
