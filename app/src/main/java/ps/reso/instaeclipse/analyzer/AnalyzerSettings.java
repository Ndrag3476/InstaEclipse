package ps.reso.instaeclipse.analyzer;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The Analyzer's own settings, kept in the companion only (Instagram never reads them): what is
 * remembered, how often to remind you of an update, how long changes are kept, and the lock.
 */
public final class AnalyzerSettings {

    private static final String NAME = "analyzer_settings";
    public static final String LISTS = "lists", FOLLOWS = "follows", PROFILE_CHANGES = "profileChanges",
            QUICK = "quickCheck", NOTIFY_FULL = "notifyFull", REMINDER_DAYS = "reminderDays", KEEP_DAYS = "keepDays",
            PROTECT = "protect";

    /** Choices for the update reminder, in days (0 = off). */
    public static final int[] REMINDER_CHOICES = {0, 1, 3, 7, 14, 30};
    /** Choices for how long changes are kept, in days (0 = forever). */
    public static final int[] KEEP_CHOICES = {30, 90, 180, 365, 0};

    /** Quick checks a day, per account. */
    public static final int QUICK_PER_DAY = 3;
    /** A full update at most this often per account. */
    public static final long FULL_EVERY_MS = 24 * 3_600_000L;

    private AnalyzerSettings() {}

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean on(Context ctx, String key) {
        return prefs(ctx).getBoolean(key, !NOTIFY_FULL.equals(key) && !PROTECT.equals(key));
    }

    public static void set(Context ctx, String key, boolean on) {
        prefs(ctx).edit().putBoolean(key, on).apply();
    }

    public static int reminderDays(Context ctx) {
        return prefs(ctx).getInt(REMINDER_DAYS, 7);
    }

    public static int keepDays(Context ctx) {
        return prefs(ctx).getInt(KEEP_DAYS, 365);
    }

    public static void setInt(Context ctx, String key, int value) {
        prefs(ctx).edit().putInt(key, value).apply();
    }

    /** What the store keeps of what Instagram reports. */
    public static final class Capture {
        public static final Capture ALL = new Capture(true, true, true, 0);
        public final boolean lists, follows, profileChanges;
        /** Changes older than this go (0 = kept forever). */
        public final long keepMs;

        public Capture(boolean lists, boolean follows, boolean profileChanges, long keepMs) {
            this.lists = lists;
            this.follows = follows;
            this.profileChanges = profileChanges;
            this.keepMs = keepMs;
        }
    }

    public static Capture capture(Context ctx) {
        int keep = keepDays(ctx);
        return new Capture(on(ctx, LISTS), on(ctx, FOLLOWS), on(ctx, PROFILE_CHANGES), keep > 0 ? keep * AnalyzerLogic.DAY : 0);
    }

    /**
     * Whether a reminder is due: the reminder is on and no full update ended complete in that many
     * days (or ever, once the Analyzer has seen the account).
     */
    public static boolean reminderDue(int reminderDays, long lastFull, long now) {
        if (reminderDays <= 0) return false;
        return lastFull <= 0 || now - lastFull >= reminderDays * AnalyzerLogic.DAY;
    }

    /** With "Run again today" on: full updates a day at most, and the least time between two. */
    public static final int RERUN_PER_DAY = 3;
    public static final long RERUN_GAP_MS = 3_600_000L;

    /** Whether the next full update may run now. */
    public static boolean fullAvailable(long lastFull, long now) {
        return fullAvailable(lastFull, now, false);
    }

    /** The same, with "Run again today" ({@code rerun}): an hour after the last one instead of a day. */
    public static boolean fullAvailable(long lastFull, long now, boolean rerun) {
        return lastFull <= 0 || now - lastFull >= (rerun ? RERUN_GAP_MS : FULL_EVERY_MS);
    }
}
