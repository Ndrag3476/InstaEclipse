package ps.reso.instaeclipse.utils.feature;

import static ps.reso.instaeclipse.utils.feature.FeatureCatalog.*;

import ps.reso.instaeclipse.R;

/**
 * Every catalog feature, one line each, grouped by menu section. Entries added in
 * {@link FeatureCatalog#CURRENT_RELEASE} show a "New" badge in the menu.
 *
 * <p>Keys are stable pref keys: never rename one without adding a {@link FeatureCatalog#LEGACY} alias.
 *
 * <p>The former glass-dialog entries were removed for 1.0.0: they had no production callers
 * (the in-Instagram sheets always stayed opaque), so the switches only pretended to work.
 */
final class CatalogEntries {
    private CatalogEntries() {}

    static Entry[] build() {
        return flatten(
                // Downloads: saved through the downloader, so they share its status.
                hook("PostDownload",
                        bool("split_media_by_type", S_DOWNLOADS, R.string.dl_split_type, R.string.dl_split_type_sub, R.drawable.ic_folder),
                        bool("keep_post_date", S_DOWNLOADS, R.string.dl_post_date, R.string.dl_post_date_sub, R.drawable.ic_timer),
                        bool("quick_carousel_download", S_DOWNLOADS, R.string.dl_quick_carousel, R.string.dl_quick_carousel_sub, R.drawable.ic_download),
                        bool("download_collections", S_DOWNLOADS, R.string.dl_collections, R.string.dl_collections_sub, R.drawable.ic_folder)),
                // Playback: the Reels quality hook picks the version Instagram plays.
                hook("ForceReelQuality",
                        bool("data_saver_mobile", S_DOWNLOADS, R.string.dl_data_saver, R.string.dl_data_saver_sub, R.drawable.ic_tune),
                        bool("hold_reels_quality", S_DOWNLOADS, R.string.dl_hold_reels, R.string.dl_hold_reels_sub, R.drawable.ic_movie)),
                hook("InlineDownloadButtons",
                        bool("download_buttons", S_DOWNLOADS, R.string.dl_buttons, R.string.dl_buttons_sub, R.drawable.ic_download)),
                hook("PostDownloadButton",
                        bool("download_button_posts", S_DOWNLOADS, R.string.dl_button_posts, R.string.dl_button_posts_sub, R.drawable.ic_download)),
                hook("ReelDownloadButton",
                        bool("download_button_reels", S_DOWNLOADS, R.string.dl_button_reels, R.string.dl_button_reels_sub, R.drawable.ic_download)),
                hook("ViewOnceDownloadButton",
                        bool("download_button_view_once", S_DOWNLOADS, R.string.dl_button_view_once, R.string.dl_button_view_once_sub, R.drawable.ic_download)),
                hook("ProfileSelect",
                        bool("profile_select", S_DOWNLOADS, R.string.dl_profile_select, R.string.dl_profile_select_sub, R.drawable.ic_download)),
                hook("HdrBrightness",
                        bool("normal_hdr_brightness", S_DOWNLOADS, R.string.dl_hdr, R.string.dl_hdr_sub, R.drawable.ic_eye)),
                // Home: start on the Following feed, hide the system bars on Home.
                hook("FollowingHome",
                        bool("open_home_following", S_FEED, R.string.feed_open_following, R.string.feed_open_following_sub, R.drawable.ic_ui_person)),
                hook("FullScreenHome",
                        bool("full_screen_home", S_FEED, R.string.feed_full_screen_home, R.string.feed_full_screen_home_sub, R.drawable.ic_home)),
                // Comments: keyboard on opening, GIF names, select text (comment, caption, bio)
                hook("CommentNoKeyboard",
                        bool("comments_without_keyboard", S_FEED, R.string.feed_comments_no_keyboard, R.string.feed_comments_no_keyboard_sub, R.drawable.ic_chat)),
                hook("CopyComment",
                        bool("comment_gif_name", S_FEED, R.string.feed_comment_gif_name, R.string.feed_comment_gif_name_sub, R.drawable.ic_ui_sticker_face)),
                hook("CaptionCopy",
                        bool("select_text", S_FEED, R.string.feed_select_text, R.string.feed_select_text_sub, R.drawable.ic_content_copy)),
                // Post action bar buttons (FeedUfiButtonsHook): Repost and Save are found separately.
                hook("FeedUfiRepost",
                        bool("hide_repost_home", S_FEED, R.string.feed_hide_repost_home, R.string.feed_hide_repost_home_sub, R.drawable.ic_eye_off),
                        bool("hide_repost_other", S_FEED, R.string.feed_hide_repost_other, R.string.feed_hide_repost_other_sub, R.drawable.ic_eye_off)),
                hook("FeedUfiSave",
                        bool("hide_save_home", S_FEED, R.string.feed_hide_save_home, R.string.feed_hide_save_home_sub, R.drawable.ic_save),
                        bool("hide_save_other", S_FEED, R.string.feed_hide_save_other, R.string.feed_hide_save_other_sub, R.drawable.ic_save)),
                // Gestures (FeedGesturesHook; comments in DoubleTapExtrasHook, Direct swipe in SwipeToCameraHook)
                hook("PullToRefresh",
                        bool("disable_pull_to_refresh", S_FEED, R.string.feed_no_pull_refresh, R.string.feed_no_pull_refresh_sub, R.drawable.ic_ui_refresh)),
                hook("SwipeNavigate",
                        bool("disable_swipe_to_navigate", S_FEED, R.string.feed_no_tab_swipe, R.string.feed_no_tab_swipe_sub, R.drawable.ic_ui_view_list)),
                hook("DoubleTapComments",
                        bool("disable_double_tap_comments", S_FEED, R.string.feed_no_double_tap_comments, R.string.feed_no_double_tap_comments_sub, R.drawable.ic_ui_heart)),
                hook("PinchZoom",
                        bool("disable_pinch_zoom", S_FEED, R.string.feed_no_pinch_zoom, R.string.feed_no_pinch_zoom_sub, R.drawable.ic_ui_search_off)),
                hook("HoldPreview",
                        bool("disable_long_press_preview", S_FEED, R.string.feed_no_hold_preview, R.string.feed_no_hold_preview_sub, R.drawable.ic_ui_view_grid)),
                hook("HomeRetap",
                        bool("disable_home_retap_refresh", S_FEED, R.string.feed_keep_home_retap, R.string.feed_keep_home_retap_sub, R.drawable.ic_ui_home)));
    }
}
