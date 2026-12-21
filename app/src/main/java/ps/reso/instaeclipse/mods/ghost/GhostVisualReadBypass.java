package ps.reso.instaeclipse.mods.ghost;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Short, thread-scoped bypass window allowing manual visual/view-once seen receipts when the user
 * explicitly confirms clearing view-once media (e.g. from the inbox "Mark as read" confirmation).
 */
public final class GhostVisualReadBypass {

    public static final long WINDOW_MS = 15_000;
    static volatile LongSupplier clock = () -> System.nanoTime() / 1_000_000L;

    private static final Map<String, Long> ALLOWED = new ConcurrentHashMap<>();

    private GhostVisualReadBypass() {}

    public static void allowThread(String threadId) {
        if (threadId == null || threadId.isEmpty()) return;
        prune();
        ALLOWED.put(threadId, clock.getAsLong() + WINDOW_MS);
    }

    public static boolean isAllowedThread(String threadId) {
        if (threadId == null || threadId.isEmpty()) return false;
        Long until = ALLOWED.get(threadId);
        if (until == null) return false;
        if (clock.getAsLong() > until) {
            ALLOWED.remove(threadId, until);
            return false;
        }
        return true;
    }

    public static boolean isAllowedPath(String path) {
        if (path == null || ALLOWED.isEmpty()) return false;
        long now = clock.getAsLong();
        for (Map.Entry<String, Long> e : ALLOWED.entrySet()) {
            if (now <= e.getValue() && path.contains("/" + e.getKey() + "/")) {
                return true;
            }
        }
        return false;
    }

    public static boolean isAnyActive() {
        if (ALLOWED.isEmpty()) return false;
        prune();
        return !ALLOWED.isEmpty();
    }

    private static void prune() {
        long now = clock.getAsLong();
        Iterator<Map.Entry<String, Long>> it = ALLOWED.entrySet().iterator();
        while (it.hasNext()) {
            if (now > it.next().getValue()) it.remove();
        }
    }

    static void resetForTest() {
        ALLOWED.clear();
    }
}
