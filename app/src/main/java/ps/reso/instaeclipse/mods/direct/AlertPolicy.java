package ps.reso.instaeclipse.mods.direct;

import java.util.HashMap;
import java.util.Map;

/** When a typing or online alert is due, so nobody gets the same one again and again. */
final class AlertPolicy {
    static final long TYPING_PAUSE_MS = 60_000, ONLINE_PAUSE_MS = 15 * 60_000, ONLINE_GAP_MS = 3_000;

    private final Map<String, Long> typed = new HashMap<>(), shown = new HashMap<>();
    private final Map<String, Boolean> online = new HashMap<>();
    private long lastOnline = Long.MIN_VALUE / 2;

    /** One alert per chat and minute: Instagram repeats "typing" every few seconds. */
    synchronized boolean typing(String thread, long now) {
        Long last = typed.get(thread);
        if (last != null && now - last < TYPING_PAUSE_MS) return false;
        typed.put(thread, now);
        return true;
    }

    /** True when this person was away before and is online now; the first status is only remembered. */
    synchronized boolean online(String user, boolean now) {
        Boolean before = online.put(user, now);
        return now && Boolean.FALSE.equals(before);
    }

    /** One alert per person in 15 minutes, and never several at once. */
    synchronized boolean mayShowOnline(String user, long now) {
        Long last = shown.get(user);
        if (last != null && now - last < ONLINE_PAUSE_MS || now - lastOnline < ONLINE_GAP_MS) return false;
        shown.put(user, now);
        lastOnline = now;
        return true;
    }
}
