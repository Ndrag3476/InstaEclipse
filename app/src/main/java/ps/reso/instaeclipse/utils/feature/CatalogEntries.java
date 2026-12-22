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
                // Instants: the viewer (InstantViewerHook) and the camera (InstantPreviewHook).
                hook("InstantsSwipe",
                        bool("instants_swipe", S_INSTANTS, R.string.instants_swipe, R.string.instants_swipe_sub, R.drawable.ic_chevron_right)),
                hook("InstantsZoom",
                        bool("instants_zoom", S_INSTANTS, R.string.instants_zoom, R.string.instants_zoom_sub, R.drawable.ic_search)),
                hook("InstantsDownloadButton",
                        bool("instants_download_button", S_INSTANTS, R.string.instants_download_button, R.string.instants_download_button_sub, R.drawable.ic_download)),
                hook("InstantsPreview",
                        bool("instants_preview", S_INSTANTS, R.string.instants_preview, R.string.instants_preview_sub, R.drawable.ic_eye)),
                hook("InstantsScreenshots",
                        bool("instants_screenshots", S_INSTANTS, R.string.instants_screenshots, R.string.instants_screenshots_sub, R.drawable.ic_camera)),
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
                        bool("disable_home_retap_refresh", S_FEED, R.string.feed_keep_home_retap, R.string.feed_keep_home_retap_sub, R.drawable.ic_ui_home)),
                // Messages (mods/direct)
                hook("ComposerButtons",
                        bool("composer_hide_camera", S_MESSAGES, R.string.msg_hide_camera, R.string.msg_hide_camera_sub, R.drawable.ic_ui_camera),
                        bool("composer_hide_gallery", S_MESSAGES, R.string.msg_hide_gallery, R.string.msg_hide_gallery_sub, R.drawable.ic_ui_gallery),
                        bool("composer_hide_sticker", S_MESSAGES, R.string.msg_hide_sticker, R.string.msg_hide_sticker_sub, R.drawable.ic_ui_sticker_face),
                        bool("composer_hide_voice", S_MESSAGES, R.string.msg_hide_voice, R.string.msg_hide_voice_sub, R.drawable.ic_mic)),
                hook("ChatCallButtons",
                        bool("chat_hide_calls", S_MESSAGES, R.string.msg_hide_calls, R.string.msg_hide_calls_sub, R.drawable.ic_eye_off)),
                hook("NoteReshare",
                        boolRestart("hide_note_reshare", S_MESSAGES, R.string.msg_hide_note_reshare, R.string.msg_hide_note_reshare_sub, R.drawable.ic_eye_off)),
                hook("DoubleTapMessages",
                        bool("disable_double_tap_messages", S_MESSAGES, R.string.msg_no_double_tap, R.string.msg_no_double_tap_sub, R.drawable.ic_ui_heart)),
                hook("PinMoreChats",
                        bool("pin_more_chats", S_MESSAGES, R.string.msg_pin_more, R.string.msg_pin_more_sub, R.drawable.ic_ui_pin)),
                hook("ActiveTime",
                        bool("exact_active_time", S_MESSAGES, R.string.msg_exact_time, R.string.msg_exact_time_sub, R.drawable.ic_timer),
                        bool("accurate_active_status", S_MESSAGES, R.string.msg_accurate_status, R.string.msg_accurate_status_sub, R.drawable.ic_ui_check_circle)),
                hook("TypingAlerts",
                        bool("typing_alerts", S_MESSAGES, R.string.msg_typing_alerts, R.string.msg_typing_alerts_sub, R.drawable.ic_ui_edit)),
                hook("OnlineAlerts",
                        bool("online_alerts", S_MESSAGES, R.string.msg_online_alerts, R.string.msg_online_alerts_sub, R.drawable.ic_ui_person),
                        bool("alerts_chosen_only", S_MESSAGES, R.string.msg_alerts_chosen, R.string.msg_alerts_chosen_sub, R.drawable.ic_ui_funnel)),
                hook("ConversationSounds",
                        bool("conversation_sounds", S_MESSAGES, R.string.msg_sounds, R.string.msg_sounds_sub, R.drawable.ic_ui_notification)),
                new Entry[]{choice("chat_options_place", S_MESSAGES, R.string.msg_options_place, R.string.msg_options_place_sub, R.drawable.ic_tune, 0,
                        R.string.msg_options_top, R.string.msg_options_box, R.string.msg_options_hidden)},
                // Unsent messages (KeepUnsentMessagesHook): what is kept, for how long, who can open it
                hook("KeepUnsentMessages",
                        bool("unsent_notify", S_UNSENT, R.string.unsent_notify, R.string.unsent_notify_sub, R.drawable.ic_ui_notification),
                        bool("unsent_own", S_UNSENT, R.string.unsent_own, R.string.unsent_own_sub, R.drawable.ic_ui_person),
                        bool("unsent_media", S_UNSENT, R.string.unsent_media, R.string.unsent_media_sub, R.drawable.ic_save),
                        number("unsent_media_mb", "unsent_media", S_UNSENT, R.string.unsent_media_mb, R.string.unsent_media_mb_sub, R.drawable.ic_folder, 200, 50, 2000, 50),
                        boolOn("unsent_keep_text", S_UNSENT, R.string.unsent_keep_text, 0, R.drawable.ic_chat),
                        boolOn("unsent_keep_photo", S_UNSENT, R.string.unsent_keep_photo, 0, R.drawable.ic_ui_gallery),
                        boolOn("unsent_keep_video", S_UNSENT, R.string.unsent_keep_video, 0, R.drawable.ic_movie),
                        boolOn("unsent_keep_voice", S_UNSENT, R.string.unsent_keep_voice, 0, R.drawable.ic_mic),
                        boolOn("unsent_keep_gif", S_UNSENT, R.string.unsent_keep_gif, 0, R.drawable.ic_sparkle),
                        boolOn("unsent_keep_sticker", S_UNSENT, R.string.unsent_keep_sticker, 0, R.drawable.ic_ui_sticker_face),
                        boolOn("unsent_keep_shared", S_UNSENT, R.string.unsent_keep_shared, 0, R.drawable.ic_link),
                        number("unsent_limit", null, S_UNSENT, R.string.unsent_limit, R.string.unsent_limit_sub, R.drawable.ic_ui_view_list, 1000, 100, 5000, 100),
                        number("unsent_keep_days", null, S_UNSENT, R.string.unsent_keep_days, R.string.unsent_keep_days_sub, R.drawable.ic_timer, 0, 0, 365, 5),
                        bool("unsent_lock", S_UNSENT, R.string.unsent_lock, R.string.unsent_lock_sub, R.drawable.m3_lock)),
                // History (HistoryCapture, HistoryStore, HistoryScreen)
                hook("History",
                        bool("history_enabled", S_HISTORY, R.string.hist_enabled, R.string.hist_enabled_sub, R.drawable.m3_history),
                        subOn("history_posts", "history_enabled", S_HISTORY, R.string.hist_posts, R.string.hist_posts_sub, R.drawable.ic_ui_gallery),
                        subOn("history_reels", "history_enabled", S_HISTORY, R.string.hist_reels, R.string.hist_reels_sub, R.drawable.m3_reel),
                        subOn("history_stories", "history_enabled", S_HISTORY, R.string.hist_stories, R.string.hist_stories_sub, R.drawable.m3_story),
                        subOn("history_highlights", "history_enabled", S_HISTORY, R.string.hist_highlights, R.string.hist_highlights_sub, R.drawable.ic_ui_star),
                        subOn("history_profiles", "history_enabled", S_HISTORY, R.string.hist_profiles, R.string.hist_profiles_sub, R.drawable.m3_user),
                        number("history_min_seconds", "history_enabled", S_HISTORY, R.string.hist_min, R.string.hist_min_sub, R.drawable.ic_ui_timer, 1, 0, 10, 1),
                        choice("history_retention_days", S_HISTORY, R.string.hist_keep, R.string.hist_keep_sub, R.drawable.m3_broom, 0,
                                R.string.hist_keep_forever, R.string.hist_keep_7, R.string.hist_keep_30, R.string.hist_keep_90, R.string.hist_keep_365),
                        subOn("history_previews", "history_enabled", S_HISTORY, R.string.hist_previews, R.string.hist_previews_sub, R.drawable.ic_ui_view_grid),
                        choice("history_max_mb", S_HISTORY, R.string.hist_max, R.string.hist_max_sub, R.drawable.m3_save, 1,
                                R.string.hist_mb_50, R.string.hist_mb_100, R.string.hist_mb_250, R.string.hist_mb_500),
                        sub("history_lock", "history_enabled", S_HISTORY, R.string.hist_lock, R.string.hist_lock_sub, R.drawable.m3_lock)));
    }
}
