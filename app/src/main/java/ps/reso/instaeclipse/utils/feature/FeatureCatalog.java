package ps.reso.instaeclipse.utils.feature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.R;

/**
 * Declarative registry for features added from 0.10.0 on.
 *
 * <p>Each {@link Entry} is declared once. Settings save/load, backup, the companion IPC types,
 * the feature status tracker, the in-app menu, menu search and the "New" badge all read it.
 * Values are not fields on {@link FeatureFlags}. They live in a concurrent map, so a hook reads
 * them with {@link #on}, {@link #num} or {@link #text}.
 *
 * <p>The pref key is the entry key, and it is also the {@link FeatureStatusTracker} key. Keys are
 * permanent: renaming one loses the user's setting. Add a {@link #LEGACY} alias instead.
 */
public final class FeatureCatalog {

    public enum Type { BOOL, CHOICE, NUMBER, TEXT }

    /** Release a feature first shipped in; drives the "New" badge. */
    public static final String CURRENT_RELEASE = "0.10.0";

    public static final class Entry {
        public final String key;
        public final String section;
        public final Type type;
        public final int label;
        public final int summary;
        public final int icon;
        /** BOOL: 0/1. CHOICE: index into {@link #choices}. NUMBER: the value. */
        public final int def;
        /** CHOICE: label resources. NUMBER: {min, max, step} in {@link #range}. */
        public final int[] choices;
        public final int[] range;
        /** Another BOOL key this row depends on (shown greyed out while that is off), or null. */
        public final String parent;
        public final String since;
        /** True if the feature changes something only at startup. */
        public final boolean restart;
        /** Status id the feature's hook reports (FeatureStatusTracker.setHooked), set by {@link #hook}. */
        public String status;

        Entry(String key, String section, Type type, int label, int summary, int icon, int def,
              int[] choices, int[] range, String parent, String since, boolean restart) {
            this.key = key;
            this.section = section;
            this.type = type;
            this.label = label;
            this.summary = summary;
            this.icon = icon;
            this.def = def;
            this.choices = choices;
            this.range = range;
            this.parent = parent;
            this.since = since;
            this.restart = restart;
        }

        public boolean isNew() { return CURRENT_RELEASE.equals(since); }
    }

    // ---- builders (keep ALL readable: one line per feature) ----

    /** Tags {@code entries} with the status id their shared hook reports. */
    static Entry[] hook(String status, Entry... entries) {
        for (Entry e : entries) e.status = status;
        return entries;
    }

    static Entry[] flatten(Entry[]... groups) {
        List<Entry> out = new java.util.ArrayList<>();
        for (Entry[] g : groups) java.util.Collections.addAll(out, g);
        return out.toArray(new Entry[0]);
    }

    static Entry bool(String key, String section, int label, int summary, int icon) {
        return new Entry(key, section, Type.BOOL, label, summary, icon, 0, null, null, null, CURRENT_RELEASE, false);
    }

    /** A switch that only changes something when Instagram starts. */
    static Entry boolRestart(String key, String section, int label, int summary, int icon) {
        return new Entry(key, section, Type.BOOL, label, summary, icon, 0, null, null, null, CURRENT_RELEASE, true);
    }

    /** A switch that starts out on. */
    static Entry boolOn(String key, String section, int label, int summary, int icon) {
        return subOn(key, null, section, label, summary, icon);
    }

    static Entry sub(String key, String parent, String section, int label, int summary, int icon) {
        return new Entry(key, section, Type.BOOL, label, summary, icon, 0, null, null, parent, CURRENT_RELEASE, false);
    }

    static Entry subOn(String key, String parent, String section, int label, int summary, int icon) {
        return new Entry(key, section, Type.BOOL, label, summary, icon, 1, null, null, parent, CURRENT_RELEASE, false);
    }

    static Entry choice(String key, String section, int label, int summary, int icon, int def, int... choices) {
        return new Entry(key, section, Type.CHOICE, label, summary, icon, def, choices, null, null, CURRENT_RELEASE, false);
    }

    static Entry number(String key, String parent, String section, int label, int summary, int icon, int def, int min, int max, int step) {
        return new Entry(key, section, Type.NUMBER, label, summary, icon, def, null, new int[]{min, max, step}, parent, CURRENT_RELEASE, false);
    }

    static Entry text(String key, String parent, String section, int label, int summary, int icon) {
        return new Entry(key, section, Type.TEXT, label, summary, icon, 0, null, null, parent, CURRENT_RELEASE, false);
    }

    /** Section ids, in menu order. Each has a title in {@link #sectionTitle}. */
    public static final String S_FEED = "feed", S_REELS = "reels", S_STORIES = "stories", S_PROFILES = "profiles",
            S_MESSAGES = "messages", S_GHOST = "ghost", S_PRIVACY = "privacy", S_GESTURES = "gestures",
            S_DOWNLOADS = "downloads", S_LIKES = "likes", S_PERSONAL = "personal", S_APP = "app",
            S_UNSENT = "unsent", S_INSTANTS = "instants", S_HISTORY = "history";

    public static final Entry[] ALL = CatalogEntries.build();

    /** Old pref key -> current key. Old keys are still read for at least one release. */
    public static final String[][] LEGACY = {};

    private static final Map<String, Object> values = new ConcurrentHashMap<>();
    private static final Map<String, Entry> byKey = new java.util.HashMap<>();
    static {
        for (Entry e : ALL) {
            if (byKey.put(e.key, e) != null) throw new IllegalStateException("duplicate catalog key " + e.key);
        }
    }

    private FeatureCatalog() { }

    public static Entry entry(String key) {
        return key == null ? null : byKey.get(key);
    }

    public static List<Entry> section(String section) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ALL) if (e.section.equals(section)) out.add(e);
        return Collections.unmodifiableList(out);
    }

    public static String[] keys() {
        String[] out = new String[ALL.length];
        for (int i = 0; i < ALL.length; i++) out[i] = ALL[i].key;
        return out;
    }

    /** BOOL value. Also false if the parent switch is off, so a hook never checks two keys. */
    public static boolean on(String key) {
        Object v = values.get(key);
        boolean b;
        if (v instanceof Boolean) b = (Boolean) v;
        else {
            Entry e = entry(key);
            b = e != null && e.type == Type.BOOL && e.def == 1;
        }
        if (!b) return false;
        Entry e = entry(key);
        return e == null || e.parent == null || on(e.parent);
    }

    /** CHOICE index or NUMBER value. */
    public static int num(String key) {
        Object v = values.get(key);
        if (v instanceof Integer) return (Integer) v;
        Entry e = entry(key);
        return e == null ? 0 : e.def;
    }

    public static String text(String key) {
        Object v = values.get(key);
        return v instanceof String ? (String) v : "";
    }

    /** Entries of a newline-separated TEXT value, trimmed, empty lines dropped. */
    public static List<String> lines(String key) {
        List<String> out = new ArrayList<>();
        for (String s : text(key).split("\n")) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Raw stored value (no parent check), for the menu. */
    public static boolean raw(String key) {
        Object v = values.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        Entry e = entry(key);
        return e != null && e.type == Type.BOOL && e.def == 1;
    }

    public static void set(String key, Object value) {
        if (key == null || value == null) return;
        values.put(key, value);
    }

    /** Typed value for persistence: Boolean, Integer or String. */
    public static Object value(Entry e) {
        switch (e.type) {
            case BOOL: return raw(e.key);
            case TEXT: return text(e.key);
            default: return num(e.key);
        }
    }

    /** Clamp a NUMBER/CHOICE value read from prefs or a backup into its valid range. */
    public static int clamp(Entry e, int v) {
        if (e.type == Type.CHOICE) return v >= 0 && v < e.choices.length ? v : e.def;
        if (e.type == Type.NUMBER) return Math.max(e.range[0], Math.min(e.range[1], v));
        return v;
    }

    /** Section title resource for a catalog section id. */
    public static int sectionTitle(String section) {
        switch (section) {
            case S_FEED: return R.string.menu_feed;
            case S_REELS: return R.string.menu_reels;
            case S_STORIES: return R.string.menu_stories;
            case S_PROFILES: return R.string.menu_profiles;
            case S_MESSAGES: return R.string.menu_messages;
            case S_UNSENT: return R.string.ig_dialog_unsent_title;
            case S_INSTANTS: return R.string.menu_instants;
            case S_HISTORY: return R.string.menu_history;
            case S_GHOST: return R.string.ig_dialog_menu_ghost_settings;
            case S_PRIVACY: return R.string.cat_section_privacy;
            case S_GESTURES: return R.string.cat_section_gestures;
            case S_DOWNLOADS: return R.string.ig_dialog_menu_downloader;
            case S_LIKES: return R.string.menu_likes_comments;
            case S_PERSONAL: return R.string.cat_section_personal;
            default: return R.string.menu_app;
        }
    }
}
