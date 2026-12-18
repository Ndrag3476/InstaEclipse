package ps.reso.instaeclipse.utils.update;

/**
 * A11 §7: after "Later", no automatic prompt for {@link #SNOOZE_MS} (3 days: proposed default, owner to confirm).
 * A newer release than the snoozed one prompts again immediately. Manual checks ignore this.
 */
public final class ReminderPolicy {
    public static final long SNOOZE_MS = 3L * 24 * 60 * 60 * 1000;

    private ReminderPolicy() {}

    public static boolean shouldPrompt(long now, long snoozedAt, String snoozedVersion, String latestVersion) {
        if (snoozedAt <= 0 || snoozedVersion == null) return true;
        if (latestVersion != null && ps.reso.instaeclipse.utils.version.VersionComparator
                .compare(latestVersion, snoozedVersion) > 0) return true;
        if (now < snoozedAt) return true; // clock moved backwards: do not snooze forever
        return now - snoozedAt >= SNOOZE_MS;
    }
}
