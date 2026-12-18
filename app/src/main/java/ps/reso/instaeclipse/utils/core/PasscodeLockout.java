package ps.reso.instaeclipse.utils.core;

/**
 * Five wrong passcodes lock entry for 30 s. What it remembers is written down before the answer is
 * given, so restarting Instagram doesn't give five new tries.
 */
public final class PasscodeLockout {
    static final int MAX_FAILURES = 5;
    static final long LOCKOUT_MS = 30_000;

    /** Where the two numbers live. {@code save} must have written them when it returns. */
    public interface Store {
        int failures();
        long until();
        void save(int failures, long until);
    }

    private final Store store;

    public PasscodeLockout(Store store) { this.store = store; }

    /** @param now milliseconds since the phone started: the user can't set that clock */
    public synchronized long left(long now) {
        long until = store.until();
        if (until == 0) return 0;
        // The phone restarted, so the clock did too: the wait begins again.
        if (until - now > LOCKOUT_MS) store.save(store.failures(), until = now + LOCKOUT_MS);
        if (until > now) return until - now;
        store.save(store.failures(), 0);
        return 0;
    }

    public synchronized void wrong(long now) {
        int failures = store.failures() + 1;
        if (failures >= MAX_FAILURES) store.save(0, now + LOCKOUT_MS);
        else store.save(failures, 0);
    }

    public synchronized void right() { if (store.failures() != 0 || store.until() != 0) store.save(0, 0); }
}
