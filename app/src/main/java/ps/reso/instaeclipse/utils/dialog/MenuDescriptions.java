package ps.reso.instaeclipse.utils.dialog;

import ps.reso.instaeclipse.R;

/**
 * One-line description of each settings section, shared by the in-Instagram menu (DialogUtils)
 * and the companion app (FeaturesFragment). Keys are the companion's category keys; catalog
 * sections use their FeatureCatalog section id, which is the same text where the two overlap.
 */
public final class MenuDescriptions {
    private MenuDescriptions() {}

    /** Every key that has a description (the unit test checks each one resolves). */
    static final String[] KEYS = {
            "ghost", "hidechats", "lock", "ads", "location", "like_protect", "security",
            "messages", "alerts", "unsent",
            "feed", "navigation", "reels", "stories", "profiles", "interactions", "filter", "gestures",
            "discover", "story_organizer", "instants",
            "downloader", "postmenu", "quality", "history", "media_center", "analyzer",
            "theme", "distract", "foldable",
            "app", "dev", "restart", "clear_cache", "auto_clear_cache", "safety_pause"};

    /** The description string resource for {@code key}, or 0 when it has none. */
    public static int of(String key) {
        if (key == null) return 0;
        switch (key) {
            case "ghost": return R.string.menu_desc_ghost;
            case "hidechats": return R.string.menu_desc_hidechats;
            case "lock": return R.string.menu_desc_lock;
            case "ads": return R.string.menu_desc_ads;
            case "location": return R.string.menu_desc_location;
            case "like_protect": return R.string.menu_desc_like_protect;
            case "security": return R.string.menu_desc_security;
            case "messages": return R.string.menu_desc_messages;
            case "alerts": return R.string.menu_desc_alerts;
            case "unsent": return R.string.menu_desc_unsent;
            case "feed": return R.string.menu_desc_feed;
            case "navigation": return R.string.menu_desc_navigation;
            case "reels": return R.string.menu_desc_reels;
            case "stories": return R.string.menu_desc_stories;
            case "profiles": return R.string.menu_desc_profiles;
            case "interactions": return R.string.menu_desc_interactions;
            case "filter": return R.string.menu_desc_filter;
            case "gestures": return R.string.menu_desc_gestures;
            case "discover": return R.string.menu_desc_discover;
            case "story_organizer": return R.string.menu_desc_story_organizer;
            case "instants": return R.string.menu_desc_instants;
            case "downloader": return R.string.menu_desc_downloader;
            case "postmenu": return R.string.menu_desc_postmenu;
            case "quality": return R.string.menu_desc_quality;
            case "history": return R.string.menu_desc_history;
            case "media_center": return R.string.menu_desc_media_center;
            case "analyzer": return R.string.menu_desc_analyzer;
            case "theme": return R.string.menu_desc_theme;
            case "distract": return R.string.menu_desc_distract;
            case "foldable": return R.string.menu_desc_foldable;
            case "app": return R.string.menu_desc_app;
            case "dev": return R.string.menu_desc_dev;
            case "restart": return R.string.menu_desc_restart;
            case "clear_cache": return R.string.menu_desc_clear_cache;
            case "auto_clear_cache": return R.string.menu_desc_auto_clear_cache;
            case "safety_pause": return R.string.menu_desc_safety_pause;
            default: return 0;
        }
    }
}
