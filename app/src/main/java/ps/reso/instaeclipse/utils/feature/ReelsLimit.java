package ps.reso.instaeclipse.utils.feature;

/**
 * Counts Reels and minutes up to the chosen limits, then starts a break. Whichever comes first counts;
 * 0 means no limit. Being away for as long as a break starts over.
 * Plain Java with the time passed in, so it can be tested.
 */
public final class ReelsLimit {
    public int count;
    public long watchedMs, lastSeen, breakUntil;

    public static boolean isOn() {
        return FeatureFlags.reelsLimitByCount || FeatureFlags.reelsLimitByTime;
    }

    public boolean onBreak(long now, int breakMinutes) {
        // A clock that was set back must not make the break longer than it is.
        return now < breakUntil && breakUntil - now <= breakMinutes * 60_000L;
    }

    /** {@code ms} more were watched, and {@code newReel} says if another Reel came up. True: the break starts now. */
    public boolean watched(int reels, int minutes, int breakMinutes, long now, long ms, boolean newReel) {
        if (lastSeen > now || now - lastSeen >= breakMinutes * 60_000L) reset();
        lastSeen = now;
        watchedMs += ms;
        if (newReel) count++;
        // The last Reel may be watched to the end: the break comes with the next one.
        if (!(reels > 0 && count > reels) && !(minutes > 0 && watchedMs >= minutes * 60_000L)) return false;
        reset();
        breakUntil = now + breakMinutes * 60_000L;
        return true;
    }

    private void reset() {
        count = 0;
        watchedMs = 0;
    }
}
