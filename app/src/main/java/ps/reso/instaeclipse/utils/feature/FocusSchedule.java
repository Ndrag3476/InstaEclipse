package ps.reso.instaeclipse.utils.feature;

import java.util.Calendar;

/**
 * Hours in which only messages work, every week: {@code "days,from,to"}, e.g. {@code "62,540,1020"}
 * for Monday to Friday, 9:00 to 17:00. {@code days} has bit 0 for Sunday; the times are minutes of
 * the day. An end before the start is on the next day and belongs to the day it started on.
 *
 * <p>The switches of the user are never changed: the hooks ask {@link #stories()} and the others here.
 * Limit: it follows the phone's clock.
 */
public final class FocusSchedule {
    public static final int WEEKDAYS = 0b0111110;

    public final int days, from, to;

    public FocusSchedule(int days, int from, int to) {
        this.days = days;
        this.from = from;
        this.to = to;
    }

    /** The schedule in {@code saved}, or null when there is none or it makes no sense. */
    public static FocusSchedule parse(String saved) {
        if (saved == null) return null;
        String[] p = saved.split(",");
        if (p.length != 3) return null;
        try {
            FocusSchedule s = new FocusSchedule(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
            return s.isValid() ? s : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public boolean isValid() {
        return days > 0 && days < 128 && from >= 0 && from < 1440 && to >= 0 && to < 1440 && from != to;
    }

    public String save() {
        return days + "," + from + "," + to;
    }

    public boolean hasDay(int calendarDay) {
        return (days & 1 << (calendarDay - 1)) != 0;
    }

    public boolean isActive(Calendar now) {
        int minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int today = now.get(Calendar.DAY_OF_WEEK), yesterday = today == 1 ? 7 : today - 1;
        if (from < to) return hasDay(today) && minute >= from && minute < to;
        return hasDay(today) && minute >= from || hasDay(yesterday) && minute < to;
    }

    // ── What the hooks ask, on every request and layout pass: looked up once a second. ──

    private static volatile long checkedAt = Long.MIN_VALUE;
    private static volatile String checked = "";
    private static volatile boolean active;

    /** True while only messages should work. */
    public static boolean now() {
        String saved = FeatureFlags.focusSchedule;
        if (saved.isEmpty()) return false;
        long t = System.currentTimeMillis() / 1000;
        if (t != checkedAt || !saved.equals(checked)) {
            FocusSchedule s = parse(saved);
            active = s != null && s.isActive(Calendar.getInstance());
            checked = saved;
            checkedAt = t;
        }
        return active;
    }

    public static boolean stories() { return FeatureFlags.disableStories || now(); }

    public static boolean feed() { return FeatureFlags.disableFeed || now(); }

    public static boolean explore() { return FeatureFlags.disableExplore || now(); }

    public static boolean reels() { return FeatureFlags.disableReels || now(); }

    /** A reel somebody sent still opens during the schedule, unless Reels are off completely anyway. */
    public static boolean reelsExceptDm() {
        return FeatureFlags.disableReelsExceptDM || !FeatureFlags.disableReels && now();
    }

    public static String startupTab() {
        if (now()) return "DIRECT";
        String tab = FeatureFlags.startupTab;
        if (FeatureFlags.hideTabHome && (tab.isEmpty() || tab.equals("FEED"))) return firstVisibleTab();
        return tab;
    }

    /** Home tab hidden: open on the first tab still on the bar (in the user's order), not the feed. */
    private static String firstVisibleTab() {
        java.util.List<String> order = new java.util.ArrayList<>();
        for (String n : FeatureFlags.navTabOrder.split(",")) if (!n.trim().isEmpty()) order.add(n.trim());
        for (String n : ps.reso.instaeclipse.mods.ui.DistractionFreeUIHook.ORDERABLE_TABS) if (!order.contains(n)) order.add(n);
        for (String n : order) {
            switch (n) {
                case "clips_tab": if (!FeatureFlags.hideTabReels && !reels()) return "CLIPS"; break;
                case "direct_tab": if (!FeatureFlags.hideTabMessages) return "DIRECT"; break;
                case "search_tab": return "SEARCH";
                case "profile_tab": if (!FeatureFlags.hideTabProfile) return "PROFILE"; break;
                case "news_tab": if (!FeatureFlags.hideTabActivity) return "NEWS"; break;
                default: break; // feed is hidden, create opens the camera
            }
        }
        return "";
    }
}
