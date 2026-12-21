package ps.reso.instaeclipse.utils.feature;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import ps.reso.instaeclipse.R;

/**
 * Which setting belongs to which {@link FeatureStatusTracker} key: the one table for the load
 * toast, the health list and the greyed-out rows of both settings screens. A setting that is not
 * listed here has no hook status and is never greyed.
 *
 * <p>A setting is unsupported only when none of its status keys exists in the running Instagram
 * version ({@link FeatureStatusTracker#isUnsupported}); anything partly found or in doubt stays
 * usable.
 */
public final class FeatureSupport {

    static final class Entry {
        /** Setting key, the {@link FeatureFlags} field of the same name. */
        final String setting;
        final String status;
        final int label;

        Entry(String setting, String status, int label) {
            this.setting = setting;
            this.status = status;
            this.label = label;
        }
    }

    static final Entry[] ALL = {
            new Entry("isDevEnabled", "DevOptions", R.string.ig_dialog_section_dev_options),
            new Entry("isGhostSeen", "GhostSeen", R.string.ig_dialog_ghost_hide_dm_seen),
            new Entry("isGhostTyping", "GhostTyping", R.string.ig_dialog_ghost_hide_typing),
            new Entry("isGhostScreenshot", "GhostScreenshot", R.string.ig_dialog_ghost_bypass_screenshot),
            new Entry("isGhostViewOnce", "GhostViewOnce", R.string.ig_dialog_ghost_hide_view_once),
            new Entry("unlimitedViewOnceReplays", "UnlimitedViewOnceReplays", R.string.ig_dialog_ghost_unlimited_replays),
            new Entry("isGhostStory", "GhostStories", R.string.ig_dialog_ghost_hide_story_views),
            new Entry("storySeenAfterInteraction", "StorySeenAfterInteraction", R.string.ig_dialog_ghost_story_seen_interaction),
            new Entry("isGhostLive", "GhostLive", R.string.ig_dialog_ghost_hide_live_presence),
            new Entry("allowScreenshots", "AllowScreenshots", R.string.ig_dialog_ghost_allow_screenshots_dms),
            new Entry("keepEphemeralMessages", "KeepEphemeralMessages", R.string.ig_dialog_ghost_keep_disappearing),
            new Entry("permanentViewMode", "PermanentViewMode", R.string.ig_dialog_ghost_permanent_view_once),
            new Entry("markReadAfterReply", "GhostSeenAfterAction", R.string.ig_dialog_ghost_seen_after_reply),
            new Entry("seenAfterReacting", "GhostSeenAfterAction", R.string.ig_dialog_ghost_seen_after_reacting),
            new Entry("secretVoiceNotes", "SecretVoiceNotes", R.string.ig_dialog_ghost_secret_voice),
            new Entry("hideBlendVisits", "HideBlendVisits", R.string.ig_dialog_ghost_hide_blend_visits),
            new Entry("keepUnsentMessages", "KeepUnsentMessages", R.string.ig_dialog_ghost_keep_unsent),
            new Entry("removeMetaAI", "RemoveMetaAI", R.string.ig_dialog_misc_remove_meta_ai),
            new Entry("lockDirectMessages", "LockDirectMessages", R.string.ig_dialog_misc_lock_dms),
            new Entry("lockWholeApp", "LockWholeApp", R.string.ig_dialog_misc_lock_whole_app),
            new Entry("disableStoryFlipping", "DisableStoryFlipping", R.string.ig_dialog_misc_disable_story_autoswipe),
            new Entry("disableVideoAutoPlay", "DisableVideoAutoPlay", R.string.ig_dialog_misc_disable_video_autoplay),
            new Entry("hideSpecificChats", "HideSpecificChats", R.string.ig_hide_chats_title),
            new Entry("hideSuggestionsInFeed", "HideSuggestionsInFeed", R.string.ig_dialog_clean_feed_hide_suggested),
            new Entry("hideThreadsSuggestions", "HideThreadsSuggestions", R.string.ig_dialog_clean_feed_hide_threads),
            new Entry("expandCaptions", "ExpandCaptions", R.string.ig_dialog_clean_feed_expand_captions),
            new Entry("hideCommunityNotes", "HideCommunityNotes", R.string.ig_dialog_clean_feed_hide_community_notes),
            new Entry("followingOnlyFeed", "FollowingOnlyFeed", R.string.ig_dialog_clean_feed_following_only),
            new Entry("hideLikedPosts", "HideLikedPosts", R.string.ig_dialog_clean_feed_hide_liked),
            new Entry("disableTrackingLinks", "DisableTrackingLinks", R.string.ig_dialog_ad_disable_tracking),
            new Entry("profileFollowsYouLabel", "ProfileFollowsYou", R.string.ig_dialog_misc_profile_follows_label),
            new Entry("likeUndo", "LikeUndo", R.string.ig_dialog_misc_like_undo),
            new Entry("exactTimestamps", "ExactTimestamps", R.string.ig_dialog_misc_exact_timestamps),
            new Entry("hideShareCreateGroup", "HideShareCreateGroup", R.string.ig_dialog_misc_hide_share_create_group),
            new Entry("openLinksExternally", "OpenLinksExternally", R.string.ig_dialog_open_links_externally),
            new Entry("showFollowerToast", "FollowerToast", R.string.ig_dialog_misc_show_follower_toast),
            new Entry("enableStoryMentions", "StoryMentions", R.string.ig_dialog_misc_view_story_mentions),
            new Entry("disableDiscoverPeople", "DisableDiscoverPeople", R.string.ig_dialog_misc_disable_discover_people),
            new Entry("forceReelQuality", "ForceReelQuality", R.string.ig_dialog_quality_force_reels),
            new Entry("spoofLocation", "SpoofLocation", R.string.ig_dialog_location_spoof_enable),
            new Entry("spoofLastSeen", "SpoofLastSeen", R.string.ig_dialog_misc_spoof_last_seen),
            new Entry("customThemeEnabled", "CustomTheme", R.string.theme_title),
            new Entry("removeBuildExpiredPopup", "RemoveBuildExpiredPopup", R.string.ig_dialog_dev_remove_build_expired),
            new Entry("enablePostDownload", "PostDownload", R.string.ig_dialog_downloader_posts),
            new Entry("copyMediaLink", "CopyMediaLink", R.string.ig_copy_link_title),
            new Entry("saveInstants", "SaveInstants", R.string.ig_instant_save_title),
            new Entry("uploadInstants", "UploadInstants", R.string.ig_instant_upload_title),
            new Entry("cacheStories", "CacheStories", R.string.ig_story_cache_title),
            new Entry("customFontEnabled", "CustomFont", R.string.ig_custom_font_title),
            new Entry("customEmojiEnabled", "CustomEmoji", R.string.ig_custom_emoji_title),
            new Entry("enableStoryDownload", "StoryDownload", R.string.ig_dialog_downloader_stories),
            new Entry("enableReelDownload", "ReelDownload", R.string.ig_dialog_downloader_reels),
            new Entry("enableProfileDownload", "ProfileDownload", R.string.ig_dialog_downloader_profiles),
            new Entry("disableDoubleTapLike", "DisableDoubleTapLike", R.string.ig_dialog_misc_disable_double_tap_like),
            new Entry("isAdBlockEnabled", "AdBlocker", R.string.ig_dialog_ad_block_ads),
            new Entry("chatExport", "ChatExport", R.string.ig_chat_export),
            new Entry("fancyBioFont", "FancyBioFont", R.string.ig_dialog_fancy_bio_font),
            new Entry("keepEditHistory", "EditHistory", R.string.ig_feat_edit_history),
            new Entry("jumpToFirstMessage", "JumpToFirstMessage", R.string.ig_jump_first_message),
            new Entry("translateMessages", "ChatTranslate", R.string.ig_dialog_translate_messages),
            new Entry("bulkUnsend", "BulkUnsend", R.string.ig_dialog_bulk_unsend),
            new Entry("lockSavedCollections", "LockSavedCollections", R.string.ig_feat_lock_collections),
            new Entry("disableRepost", "DisableRepost", R.string.ig_dialog_misc_disable_repost),
            new Entry("commentSearch", "CommentSearch", R.string.ig_feat_comment_search),
            new Entry("storyViewerSearch", "StoryViewerSearch", R.string.ig_feat_viewer_search),
            new Entry("storyLinks", "StoryLinks", R.string.ig_feat_story_links),
            new Entry("storyInfo", "StoryInfo", R.string.ig_feat_story_info),
            new Entry("followListExport", "FollowListExport", R.string.ig_feat_follow_export),
            new Entry("followersHistory", "FollowersHistory", R.string.ig_feat_followers_history),
            new Entry("ownAnalyzer", "OwnAnalyzer", R.string.an_title),
            new Entry("savedOnProfile", "SavedOnProfile", R.string.ig_feat_saved_on_profile),
            new Entry("hideNotesTray", "HideNotesTray", R.string.ig_feat_hide_notes),
            new Entry("hideDmBlend", "HideDmBlend", R.string.ig_feat_hide_blend),
            new Entry("readReceiptChats", "ReadReceiptChats", R.string.ig_feat_read_receipt_chats),
            new Entry("hideThreadsButton", "HideThreadsButton", R.string.ig_feat_hide_threads),
            new Entry("offerPlaybackSpeed", "PlaybackSpeed", R.string.ig_playback_speed_title),
            new Entry("holdLeftSlowMotion", "HoldSlowMotion", R.string.ig_dialog_reels_hold_left_slow),
            new Entry("enableVoiceDownload", "VoiceDownload", R.string.ig_feat_voice_download),
            new Entry("enableDmMediaDownload", "DmMediaDownload", R.string.ig_dialog_downloader_dm_media),
            new Entry("maxUploadQuality", "MaxUploadQuality", R.string.ig_feat_max_upload_quality),
            new Entry("enableCaptionCopy", "CaptionCopy", R.string.ig_caption_copy_title),
            new Entry("enableCopyComment", "CopyComment", R.string.ig_dialog_misc_copy_comment),
            new Entry("enablePhotoZoom", "PhotoZoom", R.string.ig_feat_photo_zoom),
            new Entry("confirmCalls", "ConfirmCalls", R.string.ig_call_confirm),
            new Entry("confirmLikes", "ConfirmLikes", R.string.ig_confirm_likes),
            new Entry("confirmFollows", "ConfirmFollows", R.string.ig_confirm_follows),
            new Entry("confirmFeedRefresh", "ConfirmFeedRefresh", R.string.ig_confirm_refresh),
            new Entry("backLeavesHome", "BackLeavesHome", R.string.ig_back_leaves_home),
            new Entry("disableSearchHistory", "DisableSearchHistory", R.string.ig_disable_search_history),
            new Entry("hideInstants", "HideInstants", R.string.ig_hide_instants),
            new Entry("hideDmSuggestions", "HideDmSuggestions", R.string.ig_hide_dm_suggestions),
            new Entry("enableStickerDownload", "StickerDownload", R.string.ig_feat_sticker_download),
            new Entry("profileMenuTools", "ProfileMenuTools", R.string.ig_profile_menu_tools),
            new Entry("postCountSpoof", "PostCountSpoof", R.string.ig_post_counts_feature),
            new Entry("profileSpoofer", "ProfileSpoofer", R.string.ig_profile_spoofer),
            new Entry("profileAnalyzer", "ProfileAnalyzer", R.string.ig_profile_analyzer),
            new Entry("spoofDevice", "SpoofDevice", R.string.ig_spoof_device),
            new Entry("storyRingColor", "StoryRingColor", R.string.ig_story_ring_color),
            new Entry("storyTrayScale", "StoryTraySize", R.string.ig_story_tray_size),
            new Entry("feedCornerRadius", "RoundedFeedPosts", R.string.ig_feed_corner_radius),
            new Entry("reelSeekBarStyle", "ReelSeekBar", R.string.sb_title),
            new Entry("hideAiReels", "HideAiReels", R.string.ig_reels_filter_ai),
            new Entry("hideReelsByCaption", "HideReelsByCaption", R.string.ig_reels_filter_caption),
            new Entry("hideReelsByLanguage", "HideReelsByLanguage", R.string.ig_reels_filter_language),
            new Entry("hideLowViewReels", "HideLowViewReels", R.string.ig_reels_filter_low_views),
            new Entry("keepVideoPlayingBackground", "KeepVideoPlayingBackground", R.string.ig_background_play_title),
            new Entry("videoPictureInPicture", "VideoPictureInPicture", R.string.ig_video_pip_title),
            new Entry("hideSuggestionsInReels", "HideSuggestionsInReels", R.string.ig_dialog_clean_feed_hide_suggested_reels),
            new Entry("hideStorySuggestions", "HideStorySuggestions", R.string.ig_dialog_clean_feed_hide_suggested_stories),
            new Entry("hidePaidPartnerships", "HidePaidPartnerships", R.string.ig_dialog_clean_feed_hide_paid),
            new Entry("hideExploreGrid", "HideExploreGrid", R.string.ig_explore_hide_grid),
            new Entry("exploreNoPersonalization", "ExploreNoPersonalization", R.string.ig_explore_no_personalization),
            new Entry("hideSearchSuggestions", "HideSearchSuggestions", R.string.ig_explore_hide_search_suggestions),
            new Entry("feedVideoSeekBar", "feedVideoSeekBar", R.string.ig_dialog_feed_video_seek_bar),
            new Entry("feedVideoHold2x", "feedVideoHold2x", R.string.ig_dialog_feed_video_hold_2x),
            new Entry("feedVideoTapPause", "feedVideoTapPause", R.string.ig_dialog_feed_video_tap_pause),
            new Entry("customLikeAnimation", "LikeAnimation", R.string.feed_like_anim),
            new Entry("feedVideoDoubleTapSkip", "feedVideoDoubleTapSkip", R.string.ig_dialog_feed_video_double_tap_skip),
            new Entry("hideFeedFollowButton", "HideFeedFollowButton", R.string.ig_feat_hide_feed_follow),
            new Entry("hideFeedLikeButton", "HideFeedLikeButton", R.string.ig_feat_hide_feed_like),
            new Entry("hideFeedActivityBubbles", "HideFeedActivityBubbles", R.string.ig_feat_hide_feed_activity_bubbles),
            new Entry("hideFeedAudioIcon", "HideFeedAudioIcon", R.string.ig_feat_hide_feed_audio_icon),
            new Entry("hideFeedMadeWithEdits", "HideFeedMadeWithEdits", R.string.ig_feat_hide_feed_made_with_edits),
            new Entry("hideFeedCaptions", "HideFeedCaptions", R.string.ig_feat_hide_feed_captions),
            new Entry("hideUnsentLabel", "HideUnsentLabel", R.string.ie_hide_unsent_label),
            new Entry("voiceMessagesList", "VoiceMessagesList", R.string.ig_voice_messages),
            new Entry("callBlockMode", "CallBlocker", R.string.ig_call_block_title),
            new Entry("groupNotifications", "groupNotifications", R.string.ig_notif_group_title),
            new Entry("stopBackgroundHeartbeat", "StopBackgroundHeartbeat", R.string.ig_stop_background_heartbeat),
            new Entry("stopUploadAlarm", "StopUploadAlarm", R.string.ig_stop_upload_alarm),
            new Entry("stopBackgroundPrefetch", "StopBackgroundPrefetch", R.string.ig_stop_background_prefetch),
            new Entry("hideProfileHighlights", "HideProfileHighlights", R.string.ig_feat_hide_profile_highlights),
            new Entry("hideProfileSong", "HideProfileSong", R.string.ig_feat_hide_profile_song),
            new Entry("hideProfileBioLinks", "HideProfileBioLinks", R.string.ig_feat_hide_profile_bio_links),
            new Entry("hideProfileInterests", "HideProfileInterests", R.string.ig_feat_hide_profile_interests),
            new Entry("hideProfileBanners", "HideProfileBanners", R.string.ig_feat_hide_profile_banners),
            new Entry("freeAppIcons", "FreeAppIcons", R.string.ig_free_app_icons),
            new Entry("glassTabBar", "GlassTabBar", R.string.ig_glass_tab_bar),
            new Entry("edgeToEdge", "EdgeToEdge", R.string.ig_edge_to_edge),
            new Entry("keepInstantHistory", "KeepInstantHistory", R.string.ig_instant_history_title),
            new Entry("startupTab", "StartupTab", R.string.ig_dialog_extras_startup_tab),
    };

    /** Settings that only steer another one, or that run on the same hook. */
    private static final String[][] FOLLOWERS = {
            {"quickToggleSeen", "isGhostSeen"},
            {"quickToggleTyping", "isGhostTyping"},
            {"quickToggleScreenshot", "isGhostScreenshot"},
            {"quickToggleViewOnce", "isGhostViewOnce"},
            {"quickToggleUnlimitedReplays", "unlimitedViewOnceReplays"},
            {"quickToggleStory", "isGhostStory"},
            {"quickToggleLive", "isGhostLive"},
            {"quickToggleEphemeral", "keepEphemeralMessages"},
            {"quickTogglePermanentView", "permanentViewMode"},
            {"quickToggleAllowScreenshots", "allowScreenshots"},
            {"quickToggleSpoofLastSeen", "spoofLastSeen"},
            {"quickToggleSecretVoice", "secretVoiceNotes"},
            {"quickToggleBlendVisits", "hideBlendVisits"},
            {"markSeenReadLocally", "isGhostSeen"},
            {"markChatRead", "isGhostSeen"},
            {"markReadEyeButton", "isGhostSeen"},
    };

    private static final Map<String, Set<String>> STATUS = statusKeys();

    private FeatureSupport() {}

    private static Map<String, Set<String>> statusKeys() {
        Map<String, Set<String>> map = new LinkedHashMap<>();
        for (Entry e : ALL) add(map, e.setting, e.status);
        for (ExtrasFeatures.Entry e : ExtrasFeatures.ALL) add(map, e.flag, e.flag);
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) if (e.status != null) add(map, e.key, e.status);
        for (String[] f : FOLLOWERS) map.put(f[0], map.get(f[1]));
        return map;
    }

    private static void add(Map<String, Set<String>> map, String setting, String status) {
        map.computeIfAbsent(setting, k -> new TreeSet<>()).add(status);
    }

    /** All settings with a hook status. */
    static Map<String, Set<String>> mapping() {
        return Collections.unmodifiableMap(STATUS);
    }

    /** False only when nothing of this setting's feature exists in the running Instagram version. */
    public static boolean isSupported(String setting) {
        Set<String> keys = STATUS.get(setting);
        if (keys == null || keys.isEmpty()) return true;
        for (String key : keys) if (!FeatureStatusTracker.isUnsupported(key)) return true;
        return false;
    }

    /** Settings the running Instagram version has nothing for; empty while hooks are being installed. */
    public static Set<String> unsupported() {
        Set<String> out = new TreeSet<>();
        for (String setting : STATUS.keySet()) if (!isSupported(setting)) out.add(setting);
        return out;
    }

    /** Settings of the comma-separated {@code joined} this build knows; anything else in the text is dropped. */
    public static Set<String> parse(String joined) {
        Set<String> out = new TreeSet<>(Arrays.asList(joined == null ? new String[0] : joined.split(",")));
        out.retainAll(STATUS.keySet());
        return out;
    }

    /** Whether the setting is on: a switch that is on, or a choice that isn't the default. */
    static boolean isOn(String setting) {
        try {
            Object value = FeatureFlags.class.getField(setting).get(null);
            if (value instanceof Boolean) return (Boolean) value;
            if (value instanceof String) return !((String) value).isEmpty();
            if (value instanceof Integer) return (Integer) value != ("storyTrayScale".equals(setting) ? 100 : 0);
            return false;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }
}
