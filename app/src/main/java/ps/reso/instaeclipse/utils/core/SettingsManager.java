package ps.reso.instaeclipse.utils.core;

import ps.reso.instaeclipse.utils.feature.ExtrasFeatures;
import android.content.Context;
import android.content.SharedPreferences;

import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureManager;

public class SettingsManager {
    /** The same file as 0.8.3 and with the same keys, so people coming from there keep their settings. */
    public static final String PREF_NAME = "instaeclipse_prefs";
    private static SharedPreferences prefs;
    private static Boolean appliedHideState;
    private static boolean hostProcess;
    /** Application context, for pushing in-app changes to the companion (CompanionSync). */
    private static Context appContext;

    public static void init(Context context) {
        hostProcess = context != null && CommonUtils.SUPPORTED_PACKAGES.contains(context.getPackageName());
        if (appContext == null && context != null) {
            appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        }
        if (prefs == null) {
            prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        }
    }

    public static void saveAllFlags() {
        // A dialog can save before init() ran in this process (the Call Blocker did): don't crash.
        if (prefs == null && appContext != null) prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (prefs == null) {
            ps.reso.instaeclipse.utils.log.ModuleLog.line("(InstaEclipse) settings not saved: not loaded yet");
            return;
        }
        // Snapshot to stamp the keys this save changes (see CompanionSync).
        java.util.Map<String, ?> before = new java.util.HashMap<>(prefs.getAll());
        SharedPreferences.Editor editor = prefs.edit();

        editor.putBoolean("isDevEnabled", FeatureFlags.isDevEnabled);

        // Ghost Mode (isGhostModeEnabled mirrors the "Enable/disable all" switch)
        FeatureFlags.isGhostModeEnabled = FeatureFlags.ghostMasterState();
        editor.putBoolean("isGhostModeEnabled", FeatureFlags.isGhostModeEnabled);
        editor.putBoolean("isGhostSeen", FeatureFlags.isGhostSeen);
        editor.putBoolean("isGhostTyping", FeatureFlags.isGhostTyping);
        editor.putBoolean("isGhostScreenshot", FeatureFlags.isGhostScreenshot);
        editor.putBoolean("isGhostViewOnce", FeatureFlags.isGhostViewOnce);
        editor.putBoolean("unlimitedViewOnceReplays", FeatureFlags.unlimitedViewOnceReplays);
        editor.putBoolean("isGhostStory", FeatureFlags.isGhostStory);
        editor.putBoolean("storySeenAfterInteraction", FeatureFlags.storySeenAfterInteraction);
        editor.putBoolean("isGhostLive", FeatureFlags.isGhostLive);
        editor.putBoolean("allowScreenshots", FeatureFlags.allowScreenshots);
        editor.putBoolean("keepEphemeralMessages", FeatureFlags.keepEphemeralMessages);
        editor.putBoolean("permanentViewMode", FeatureFlags.permanentViewMode);
        editor.putBoolean("keepUnsentMessages", FeatureFlags.keepUnsentMessages);
        editor.putBoolean("seenAfterReacting", FeatureFlags.seenAfterReacting);
        editor.putBoolean("markChatRead", FeatureFlags.markChatRead);
        editor.putBoolean("markReadEyeButton", FeatureFlags.markReadEyeButton);
        editor.putBoolean("secretVoiceNotes", FeatureFlags.secretVoiceNotes);
        editor.putBoolean("hideBlendVisits", FeatureFlags.hideBlendVisits);
        editor.putBoolean("autoClearCache", FeatureFlags.autoClearCache);
        editor.putInt("autoClearCacheSizeMb", FeatureFlags.autoClearCacheSizeMb);
        editor.putBoolean("removeMetaAI", FeatureFlags.removeMetaAI);
        editor.putBoolean("lockDirectMessages", FeatureFlags.lockDirectMessages);
        editor.putString("lockDirectPasscode", FeatureFlags.lockDirectPasscode);
        editor.putString("lockDirectSalt", FeatureFlags.lockDirectSalt);
        editor.putBoolean("lockDirectAlways", FeatureFlags.lockDirectAlways);
        editor.putBoolean("lockWholeApp", FeatureFlags.lockWholeApp);
        editor.putBoolean("hideSpecificChats", FeatureFlags.hideSpecificChats);
        editor.putBoolean("showHideChatButton", FeatureFlags.showHideChatButton);
        editor.putBoolean("showDeletedMessagesButton", FeatureFlags.showDeletedMessagesButton);
        editor.putBoolean("keepUnsentInChat", FeatureFlags.keepUnsentInChat);
        editor.putBoolean("downloaderUseOriginal", FeatureFlags.downloaderUseOriginal);
        editor.putInt("downloaderQualityMaxShortSide", FeatureFlags.downloaderQualityMaxShortSide);
        editor.putBoolean("downloaderCompatibility", FeatureFlags.downloaderCompatibility);
        editor.putBoolean("downloaderAllowFallback", FeatureFlags.downloaderAllowFallback);

        // Ported identity/feed/story tools
        editor.putInt("storyTrayScale", FeatureFlags.storyTrayScale);
        editor.putInt("feedCornerRadius", FeatureFlags.feedCornerRadius);
        editor.putInt("reelSeekBarStyle", FeatureFlags.reelSeekBarStyle);
        editor.putInt("characterPicture", FeatureFlags.characterPicture);
        editor.putInt("seekBarReels", FeatureFlags.seekBarReels);
        editor.putInt("seekBarFeed", FeatureFlags.seekBarFeed);
        editor.putInt("seekBarRefresh", FeatureFlags.seekBarRefresh);
        editor.putInt("seekBarLike", FeatureFlags.seekBarLike);
        editor.putBoolean("likeFollowsCharacters", FeatureFlags.likeFollowsCharacters);
        editor.putInt("seekBarStory", FeatureFlags.seekBarStory);
        editor.putInt("seekBarChat", FeatureFlags.seekBarChat);
        editor.putInt("seekBarRing", FeatureFlags.seekBarRing);
        editor.putInt("seekBarVoice", FeatureFlags.seekBarVoice);
        editor.putBoolean("syncCharacters", FeatureFlags.syncCharacters);
        editor.putString("storyRingColor", FeatureFlags.storyRingColor);
        editor.putBoolean("backLeavesHome", FeatureFlags.backLeavesHome);
        editor.putBoolean("hideDmSuggestions", FeatureFlags.hideDmSuggestions);
        editor.putBoolean("hideInstants", FeatureFlags.hideInstants);
        editor.putBoolean("enableStickerDownload", FeatureFlags.enableStickerDownload);
        editor.putBoolean("confirmFeedRefresh", FeatureFlags.confirmFeedRefresh);
        editor.putBoolean("disableSearchHistory", FeatureFlags.disableSearchHistory);
        editor.putBoolean("confirmCalls", FeatureFlags.confirmCalls);
        editor.putBoolean("confirmLikes", FeatureFlags.confirmLikes);
        editor.putBoolean("confirmFollows", FeatureFlags.confirmFollows);
        editor.putBoolean("profileMenuTools", FeatureFlags.profileMenuTools);
        editor.putBoolean("postCountSpoof", FeatureFlags.postCountSpoof);
        editor.putBoolean("profileSpoofer", FeatureFlags.profileSpoofer);
        editor.putInt("spoofFollowers", FeatureFlags.spoofFollowers);
        editor.putInt("spoofFollowing", FeatureFlags.spoofFollowing);
        editor.putInt("spoofPosts", FeatureFlags.spoofPosts);
        editor.putBoolean("spoofVerified", FeatureFlags.spoofVerified);
        editor.putString("spoofName", FeatureFlags.spoofName);
        editor.putString("spoofUsername", FeatureFlags.spoofUsername);
        editor.putString("spoofBio", FeatureFlags.spoofBio);
        editor.putString("spoofAvatar", FeatureFlags.spoofAvatar);
        editor.putBoolean("profileAnalyzer", FeatureFlags.profileAnalyzer);
        editor.putString("spoofDevice", FeatureFlags.spoofDevice);
        editor.putBoolean("lockUseFingerprint", FeatureFlags.lockUseFingerprint);

        // Quick Toggles
        editor.putBoolean("quickToggleSeen", FeatureFlags.quickToggleSeen);
        editor.putBoolean("quickToggleTyping", FeatureFlags.quickToggleTyping);
        editor.putBoolean("quickToggleScreenshot", FeatureFlags.quickToggleScreenshot);
        editor.putBoolean("quickToggleViewOnce", FeatureFlags.quickToggleViewOnce);
        editor.putBoolean("quickToggleUnlimitedReplays", FeatureFlags.quickToggleUnlimitedReplays);
        editor.putBoolean("quickToggleStory", FeatureFlags.quickToggleStory);
        editor.putBoolean("quickToggleLive", FeatureFlags.quickToggleLive);
        editor.putBoolean("quickToggleEphemeral", FeatureFlags.quickToggleEphemeral);
        editor.putBoolean("quickTogglePermanentView", FeatureFlags.quickTogglePermanentView);
        editor.putBoolean("quickToggleAllowScreenshots", FeatureFlags.quickToggleAllowScreenshots);
        editor.putBoolean("quickToggleSpoofLastSeen", FeatureFlags.quickToggleSpoofLastSeen);
        editor.putBoolean("quickToggleSecretVoice", FeatureFlags.quickToggleSecretVoice);
        editor.putBoolean("quickToggleBlendVisits", FeatureFlags.quickToggleBlendVisits);

        // Distraction Free
        editor.putBoolean("isExtremeMode", FeatureFlags.isExtremeMode);
        editor.putBoolean("isDistractionFree", FeatureFlags.isDistractionFree);
        editor.putBoolean("disableStories", FeatureFlags.disableStories);
        editor.putBoolean("disableFeed", FeatureFlags.disableFeed);
        editor.putBoolean("disableReels", FeatureFlags.disableReels);
        editor.putBoolean("disableReelsExceptDM", FeatureFlags.disableReelsExceptDM);
        editor.putBoolean("disableExplore", FeatureFlags.disableExplore);
        editor.putBoolean("disableComments", FeatureFlags.disableComments);

        // Clean Feed
        editor.putBoolean("hideSuggestionsInFeed", FeatureFlags.hideSuggestionsInFeed);
        editor.putBoolean("hideThreadsSuggestions", FeatureFlags.hideThreadsSuggestions);
        editor.putBoolean("hideLikedPosts", FeatureFlags.hideLikedPosts);
        editor.putBoolean("hideCommunityNotes", FeatureFlags.hideCommunityNotes);
        editor.putBoolean("followingOnlyFeed", FeatureFlags.followingOnlyFeed);
        editor.putBoolean("hidePlusUpsells", FeatureFlags.hidePlusUpsells);
        editor.putBoolean("expandCaptions", FeatureFlags.expandCaptions);
        editor.putBoolean("offerAudioDownload", FeatureFlags.offerAudioDownload);
        editor.putBoolean("enableVoiceDownload", FeatureFlags.enableVoiceDownload);
        editor.putBoolean("enableDmMediaDownload", FeatureFlags.enableDmMediaDownload);
        editor.putBoolean("offerCopyImage", FeatureFlags.offerCopyImage);
        editor.putBoolean("offerMediaInfo", FeatureFlags.offerMediaInfo);
        editor.putBoolean("offerPlaybackSpeed", FeatureFlags.offerPlaybackSpeed);
        editor.putBoolean("maxUploadQuality", FeatureFlags.maxUploadQuality);
        editor.putBoolean("forceReelScrubber", FeatureFlags.forceReelScrubber);
        editor.putBoolean("holdLeftSlowMotion", FeatureFlags.holdLeftSlowMotion);
        editor.putBoolean("keepEditHistory", FeatureFlags.keepEditHistory);
        editor.putBoolean("jumpToFirstMessage", FeatureFlags.jumpToFirstMessage);
        editor.putBoolean("translateMessages", FeatureFlags.translateMessages);
        editor.putBoolean("bulkUnsend", FeatureFlags.bulkUnsend);
        editor.putBoolean("chatExport", FeatureFlags.chatExport);
        editor.putBoolean("hideTabHome", FeatureFlags.hideTabHome);
        editor.putBoolean("hideTabReels", FeatureFlags.hideTabReels);
        editor.putBoolean("hideTabCreate", FeatureFlags.hideTabCreate);
        editor.putBoolean("hideTabMessages", FeatureFlags.hideTabMessages);
        editor.putBoolean("hideTabActivity", FeatureFlags.hideTabActivity);
        editor.putBoolean("hideTabProfile", FeatureFlags.hideTabProfile);
        editor.putBoolean("hideNotesTray", FeatureFlags.hideNotesTray);
        editor.putBoolean("hideDmBlend", FeatureFlags.hideDmBlend);
        editor.putBoolean("readReceiptChats", FeatureFlags.readReceiptChats);
        editor.putBoolean("hideThreadsButton", FeatureFlags.hideThreadsButton);

        // Ads
        editor.putBoolean("isAdBlockEnabled", FeatureFlags.isAdBlockEnabled);
        editor.putBoolean("isAnalyticsBlocked", FeatureFlags.isAnalyticsBlocked);
        editor.putBoolean("disableTrackingLinks", FeatureFlags.disableTrackingLinks);
        editor.putBoolean("openLinksExternally", FeatureFlags.openLinksExternally);

        // Misc
        editor.putBoolean("isMiscEnabled", FeatureFlags.isMiscEnabled);
        editor.putBoolean("disableStoryFlipping", FeatureFlags.disableStoryFlipping);
        editor.putBoolean("disableVideoAutoPlay", FeatureFlags.disableVideoAutoPlay);
        editor.putBoolean("spoofLastSeen", FeatureFlags.spoofLastSeen);
        editor.putBoolean("spoofLocation", FeatureFlags.spoofLocation);
        editor.putString("spoofLat", String.valueOf(FeatureFlags.spoofLat));
        editor.putString("spoofLng", String.valueOf(FeatureFlags.spoofLng));
        editor.putString("spoofLabel", FeatureFlags.spoofLabel);
        editor.putString("spoofRecent", FeatureFlags.spoofRecent);
        editor.putInt("forceReelQuality", FeatureFlags.forceReelQuality);
        editor.putBoolean("disableRepost", FeatureFlags.disableRepost);
        editor.putBoolean("hideShareCreateGroup", FeatureFlags.hideShareCreateGroup);
        editor.putBoolean("hideFeedShareButton", FeatureFlags.hideFeedShareButton);
        editor.putBoolean("hideFeedSaveButton", FeatureFlags.hideFeedSaveButton);
        editor.putBoolean("hideFeedRepostButton", FeatureFlags.hideFeedRepostButton);
        editor.putBoolean("hideFeedLikeCount", FeatureFlags.hideFeedLikeCount);
        editor.putBoolean("disableHighlights", FeatureFlags.disableHighlights);
        editor.putBoolean("hideHiddenRequests", FeatureFlags.hideHiddenRequests);
        editor.putBoolean("removeEmptyBottomSpace", FeatureFlags.removeEmptyBottomSpace);
        editor.putBoolean("hideStoryFollowButton", FeatureFlags.hideStoryFollowButton);
        editor.putBoolean("hideReelsFollowButton", FeatureFlags.hideReelsFollowButton);
        editor.putBoolean("disableDisappearingSwipe", FeatureFlags.disableDisappearingSwipe);
        editor.putBoolean("hideChatCallButtons", FeatureFlags.hideChatCallButtons);
        editor.putBoolean("filterStoryTray", FeatureFlags.filterStoryTray);
        editor.putBoolean("customLikeAnimation", FeatureFlags.customLikeAnimation);
        editor.putBoolean("customStoryRingSize", FeatureFlags.customStoryRingSize);
        editor.putBoolean("resumeReels", FeatureFlags.resumeReels);
        editor.putBoolean("externalDownloader", FeatureFlags.externalDownloader);
        editor.putBoolean("markReadAfterReply", FeatureFlags.markReadAfterReply);
        editor.putString("storyFilterTypes", FeatureFlags.storyFilterTypes);
        editor.putString("storyFilterUsers", FeatureFlags.storyFilterUsers);
        editor.putString("likeAnimation", FeatureFlags.likeAnimation);
        editor.putString("externalDownloaderPackage", FeatureFlags.externalDownloaderPackage);
        editor.putString("focusLockUntil", FeatureFlags.focusLockUntil);
        editor.putString("focusSchedule", FeatureFlags.focusSchedule);
        editor.putBoolean("reelsLimitByCount", FeatureFlags.reelsLimitByCount);
        editor.putBoolean("reelsLimitByTime", FeatureFlags.reelsLimitByTime);
        editor.putInt("reelsLimitCount", FeatureFlags.reelsLimitCount);
        editor.putInt("reelsLimitMinutes", FeatureFlags.reelsLimitMinutes);
        editor.putInt("reelsBreakMinutes", FeatureFlags.reelsBreakMinutes);
        editor.putInt("storyRingSizeDp", FeatureFlags.storyRingSizeDp);
        editor.putBoolean("exactTimestamps", FeatureFlags.exactTimestamps);
        editor.putBoolean("likeUndo", FeatureFlags.likeUndo);
        editor.putBoolean("profileFollowsYouLabel", FeatureFlags.profileFollowsYouLabel);
        editor.putBoolean("fancyBioFont", FeatureFlags.fancyBioFont);
        editor.putBoolean("copyProfileUsername", FeatureFlags.copyProfileUsername);
        editor.putBoolean("confirmFollow", FeatureFlags.confirmFollow);
        editor.putBoolean("confirmUnfollow", FeatureFlags.confirmUnfollow);
        editor.putBoolean("savedOnProfile", FeatureFlags.savedOnProfile);
        editor.putBoolean("lockSavedCollections", FeatureFlags.lockSavedCollections);
        editor.putString("lockedCollections", FeatureFlags.lockedCollections);
        editor.putBoolean("storyViewerSearch", FeatureFlags.storyViewerSearch);
        editor.putBoolean("storyLinks", FeatureFlags.storyLinks);
        editor.putBoolean("storyInfo", FeatureFlags.storyInfo);
        editor.putBoolean("commentSearch", FeatureFlags.commentSearch);
        editor.putBoolean("safePacing", FeatureFlags.safePacing);
        editor.putBoolean("autoFixes", FeatureFlags.autoFixes);
        editor.putBoolean("followListExport", FeatureFlags.followListExport);
        editor.putBoolean("followersHistory", FeatureFlags.followersHistory);
        editor.putBoolean("mediaCenter", FeatureFlags.mediaCenter);
        editor.putBoolean("ownAnalyzer", FeatureFlags.ownAnalyzer);
        editor.putBoolean("ownAnalyzerFullUpdate", FeatureFlags.ownAnalyzerFullUpdate);
        editor.putBoolean("ownAnalyzerRerun", FeatureFlags.ownAnalyzerRerun);
        editor.putBoolean("ownAnalyzerProfileButton", FeatureFlags.ownAnalyzerProfileButton);
        editor.putBoolean("showFollowerToast", FeatureFlags.showFollowerToast);
        editor.putBoolean("showFeatureToasts", FeatureFlags.showFeatureToasts);
        editor.putBoolean("enableStoryMentions", FeatureFlags.enableStoryMentions);
        editor.putBoolean("disableDiscoverPeople", FeatureFlags.disableDiscoverPeople);
        editor.putBoolean("removeBuildExpiredPopup", FeatureFlags.removeBuildExpiredPopup);
        editor.putBoolean("enableCopyComment", FeatureFlags.enableCopyComment);
        editor.putBoolean("enableCaptionCopy", FeatureFlags.enableCaptionCopy);
        editor.putBoolean("disableDoubleTapLike", FeatureFlags.disableDoubleTapLike);
        editor.putBoolean("enablePhotoZoom", FeatureFlags.enablePhotoZoom);
        editor.putBoolean("enablePostDownload", FeatureFlags.enablePostDownload);
        editor.putBoolean("enableStoryDownload", FeatureFlags.enableStoryDownload);
        editor.putBoolean("enableReelDownload", FeatureFlags.enableReelDownload);
        editor.putBoolean("enableProfileDownload", FeatureFlags.enableProfileDownload);
        editor.putBoolean("downloaderUsernameFolder", FeatureFlags.downloaderUsernameFolder);
        editor.putBoolean("downloaderAddTimestamp", FeatureFlags.downloaderAddTimestamp);
        editor.putBoolean("copyMediaLink", FeatureFlags.copyMediaLink);
        editor.putBoolean("saveInstants", FeatureFlags.saveInstants);
        editor.putBoolean("uploadInstants", FeatureFlags.uploadInstants);
        editor.putBoolean("cacheStories", FeatureFlags.cacheStories);
        editor.putBoolean("customFontEnabled", FeatureFlags.customFontEnabled);
        editor.putString("customFontPath", FeatureFlags.customFontPath);
        editor.putString("navTabOrder", FeatureFlags.navTabOrder);
        editor.putString("startupTab", FeatureFlags.startupTab);
        editor.putString("customShareDomain", FeatureFlags.customShareDomain);
        editor.putString("exactTimestampFormat", FeatureFlags.exactTimestampFormat);
        editor.putBoolean("customEmojiEnabled", FeatureFlags.customEmojiEnabled);
        editor.putString("customEmojiPath", FeatureFlags.customEmojiPath);
        editor.putString("customFontCatalogId", FeatureFlags.customFontCatalogId);
        editor.putString("customEmojiCatalogId", FeatureFlags.customEmojiCatalogId);
        editor.putString("downloaderCustomPath", FeatureFlags.downloaderCustomPath);
        editor.putString("downloaderCustomUri",  FeatureFlags.downloaderCustomUri);

        // Custom Theme
        editor.putBoolean("customThemeEnabled", FeatureFlags.customThemeEnabled);
        editor.putInt("themePresetId", FeatureFlags.themePresetId);
        editor.putInt("themeLightPresetId", FeatureFlags.themeLightPresetId);
        editor.putString("themePaletteJson", FeatureFlags.themePaletteJson);

        for (String flag : ExtrasFeatures.flags()) editor.putBoolean(flag, ExtrasFeatures.get(flag));
        ps.reso.instaeclipse.utils.feature.CatalogPrefs.save(editor);

        editor.putBoolean("roundReelCorners", FeatureFlags.roundReelCorners);
        editor.putBoolean("keepVideoPlayingBackground", FeatureFlags.keepVideoPlayingBackground);
        editor.putBoolean("videoPictureInPicture", FeatureFlags.videoPictureInPicture);
        editor.putBoolean("reelsBlurBars", FeatureFlags.reelsBlurBars);
        editor.putBoolean("reelsHideFollow", FeatureFlags.reelsHideFollow);
        editor.putBoolean("reelsHideMetaAi", FeatureFlags.reelsHideMetaAi);
        editor.putBoolean("reelsHidePills", FeatureFlags.reelsHidePills);
        editor.putBoolean("reelsHideCommentBar", FeatureFlags.reelsHideCommentBar);
        editor.putBoolean("hideAiReels", FeatureFlags.hideAiReels);
        editor.putBoolean("hideReelsByCaption", FeatureFlags.hideReelsByCaption);
        editor.putString("reelsBlockedWords", FeatureFlags.reelsBlockedWords);
        editor.putBoolean("hideReelsByLanguage", FeatureFlags.hideReelsByLanguage);
        editor.putString("reelsBlockedLanguages", FeatureFlags.reelsBlockedLanguages);
        editor.putBoolean("hideLowViewReels", FeatureFlags.hideLowViewReels);
        editor.putInt("reelMinViews", FeatureFlags.reelMinViews);
        editor.putInt("reelMinLikes", FeatureFlags.reelMinLikes);
        editor.putBoolean("hideSuggestionsInReels", FeatureFlags.hideSuggestionsInReels);
        editor.putBoolean("hideStorySuggestions", FeatureFlags.hideStorySuggestions);
        editor.putBoolean("hidePaidPartnerships", FeatureFlags.hidePaidPartnerships);
        editor.putBoolean("hideFeedFollowButton", FeatureFlags.hideFeedFollowButton);
        editor.putBoolean("hideFeedLikeButton", FeatureFlags.hideFeedLikeButton);
        editor.putBoolean("hideFeedActivityBubbles", FeatureFlags.hideFeedActivityBubbles);
        editor.putBoolean("hideFeedAudioIcon", FeatureFlags.hideFeedAudioIcon);
        editor.putBoolean("hideFeedMadeWithEdits", FeatureFlags.hideFeedMadeWithEdits);
        editor.putBoolean("hideFeedCaptions", FeatureFlags.hideFeedCaptions);
        editor.putBoolean("feedVideoTapPause", FeatureFlags.feedVideoTapPause);
        editor.putBoolean("feedVideoSeekBar", FeatureFlags.feedVideoSeekBar);
        editor.putBoolean("feedVideoHold2x", FeatureFlags.feedVideoHold2x);
        editor.putBoolean("feedVideoDoubleTapSkip", FeatureFlags.feedVideoDoubleTapSkip);
        editor.putInt("feedVideoSkipSeconds", FeatureFlags.feedVideoSkipSeconds);
        editor.putBoolean("hideExploreGrid", FeatureFlags.hideExploreGrid);
        editor.putBoolean("exploreNoPersonalization", FeatureFlags.exploreNoPersonalization);
        editor.putBoolean("hideSearchSuggestions", FeatureFlags.hideSearchSuggestions);
        editor.putBoolean("hideUnsentLabel", FeatureFlags.hideUnsentLabel);
        editor.putBoolean("markSeenReadLocally", FeatureFlags.markSeenReadLocally);
        editor.putBoolean("voiceMessagesList", FeatureFlags.voiceMessagesList);
        editor.putInt("callBlockMode", FeatureFlags.callBlockMode);
        editor.putString("callBlockAccounts", FeatureFlags.callBlockAccounts);
        editor.putString("callBlockChats", FeatureFlags.callBlockChats);
        editor.putBoolean("stopBackgroundHeartbeat", FeatureFlags.stopBackgroundHeartbeat);
        editor.putBoolean("stopUploadAlarm", FeatureFlags.stopUploadAlarm);
        editor.putBoolean("stopBackgroundPrefetch", FeatureFlags.stopBackgroundPrefetch);
        editor.putBoolean("groupNotifications", FeatureFlags.groupNotifications);
        editor.putBoolean("groupNotificationsByType", FeatureFlags.groupNotificationsByType);
        editor.putString("mutedNotificationChannels", FeatureFlags.mutedNotificationChannels);
        editor.putBoolean("hideProfileHighlights", FeatureFlags.hideProfileHighlights);
        editor.putBoolean("hideProfileSong", FeatureFlags.hideProfileSong);
        editor.putBoolean("hideProfileBioLinks", FeatureFlags.hideProfileBioLinks);
        editor.putBoolean("hideProfileInterests", FeatureFlags.hideProfileInterests);
        editor.putBoolean("hideProfileBanners", FeatureFlags.hideProfileBanners);
        editor.putBoolean("freeAppIcons", FeatureFlags.freeAppIcons);
        editor.putBoolean("glassTabBar", FeatureFlags.glassTabBar);
        editor.putBoolean("floatingTabBar", FeatureFlags.floatingTabBar);
        editor.putBoolean("glassReelsBehind", FeatureFlags.glassReelsBehind);
        editor.putBoolean("liquidGlass", FeatureFlags.liquidGlass);
        editor.putBoolean("glassSheets", FeatureFlags.glassSheets);
        editor.putBoolean("glassTopBar", FeatureFlags.glassTopBar);
        editor.putBoolean("glassChats", FeatureFlags.glassChats);
        editor.putBoolean("glassReelsButtons", FeatureFlags.glassReelsButtons);
        editor.putBoolean("glassExploreBar", FeatureFlags.glassExploreBar);
        editor.putBoolean("glassProfileBar", FeatureFlags.glassProfileBar);
        editor.putBoolean("glassStoryBar", FeatureFlags.glassStoryBar);
        editor.putBoolean("glassMenus", FeatureFlags.glassMenus);
        editor.putString("glassConfigJson", FeatureFlags.glassConfigJson != null ? FeatureFlags.glassConfigJson : "");
        editor.putBoolean("edgeToEdge", FeatureFlags.edgeToEdge);
        editor.putBoolean("themeDynamicAccent", FeatureFlags.themeDynamicAccent);
        editor.putBoolean("themeOledSurfaces", FeatureFlags.themeOledSurfaces);
        editor.putBoolean("themeAccentOnly", FeatureFlags.themeAccentOnly);
        editor.putInt("themeAccentColor", FeatureFlags.themeAccentColor);
        editor.putBoolean("keepInstantHistory", FeatureFlags.keepInstantHistory);
        editor.putString("pinnedStoryUsers", FeatureFlags.pinnedStoryUsers);
        editor.putInt("pinnedStoryLimit", FeatureFlags.pinnedStoryLimit);
        editor.putBoolean("spoofPrivate", FeatureFlags.spoofPrivate);
        editor.putString("spoofTargetId", FeatureFlags.spoofTargetId);
        editor.apply();
        stampChangedKeys(before);
        // Instagram -> companion: so the companion app shows what was just changed here.
        CompanionSync.pushAsync(appContext);

        FeatureManager.refreshFeatureStatus();
        if (hostProcess) {
            ps.reso.instaeclipse.ota.Ota.setEnabled(appContext, FeatureFlags.autoFixes);
            ps.reso.instaeclipse.mods.ghost.KeepUnsentMessagesHook.onSettingsChanged();
            ps.reso.instaeclipse.mods.ghost.ConversationMenuHook.refreshAll();
            ps.reso.instaeclipse.mods.ui.ProfileMenuHook.refreshAllBars();
            ps.reso.instaeclipse.mods.ui.GlassLive.notifyChanged();
            if (appliedHideState != null && appliedHideState != FeatureFlags.hideSpecificChats)
                ps.reso.instaeclipse.mods.ghost.HideChatsHook.refreshKnownAccounts();
            appliedHideState = FeatureFlags.hideSpecificChats;
        }
    }

    /**
     * isGhostModeEnabled is the Ghost Mode master switch: derive it from its child features and
     * fix a stale stored copy (older builds always saved false), so the prefs Instagram hands the
     * companion and the sync log agree with the switch. Not stamped: it is never a user choice.
     */
    private static void syncGhostMasterState() {
        boolean master = FeatureFlags.ghostMasterState();
        FeatureFlags.isGhostModeEnabled = master;
        if (!prefs.contains("isGhostModeEnabled") || prefs.getBoolean("isGhostModeEnabled", false) != master) {
            prefs.edit().putBoolean("isGhostModeEnabled", master).apply();
        }
    }

    /**
     * "Save Instants when you open them" (keepViewedInstants) was merged into Instants history
     * (keepInstantHistory). Once per prefs file: the switch is on if either old one was on, and
     * the old key is dropped. Used for Instagram's prefs and the companion's cache.
     */
    public static boolean migrateInstantsHistory(SharedPreferences p) {
        if (p == null || p.getBoolean("instantsHistoryMergedV1", false)) return false;
        boolean on = p.getBoolean("keepInstantHistory", false) || p.getBoolean("keepViewedInstants", false);
        p.edit()
                .putBoolean("keepInstantHistory", on)
                .remove("keepViewedInstants")
                .putBoolean("instantsHistoryMergedV1", true)
                .apply();
        return true;
    }

    /** The "New" pills already seen (see NewSeen). */
    public static String newSeen() {
        if (prefs == null && appContext != null) prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs == null ? "" : prefs.getString(ps.reso.instaeclipse.utils.feature.NewSeen.KEY, "");
    }

    /** Remembers that {@code key}'s "New" pill was seen, here and (merged) in the companion. */
    public static void markNewSeen(String key) {
        String next = ps.reso.instaeclipse.utils.feature.NewSeen.add(newSeen(), java.util.Collections.singleton(key));
        if (next == null || prefs == null) return;
        prefs.edit().putString(ps.reso.instaeclipse.utils.feature.NewSeen.KEY, next)
                .putLong("__igts_" + ps.reso.instaeclipse.utils.feature.NewSeen.KEY, System.currentTimeMillis()).apply();
        if (appContext != null) CompanionSync.pushAsync(appContext);
    }

    /** Marks keys whose value this save changed, so an older companion value never overrides them. */
    private static void stampChangedKeys(java.util.Map<String, ?> before) {
        long now = System.currentTimeMillis();
        SharedPreferences.Editor e = null;
        for (java.util.Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String k = entry.getKey();
            if (k.startsWith("__")) continue;
            if (java.util.Objects.equals(before.get(k), entry.getValue())) continue;
            if (e == null) e = prefs.edit();
            e.putLong("__igts_" + k, now);
        }
        if (e != null) e.apply();
    }

    /**
     * Releases Extreme Mode once a timed Focus Lock is over. Idempotent, so it is safe on every
     * load in both processes; returns true when it changed something.
     */
    public static boolean expireFocusLock() {
        if (!ps.reso.instaeclipse.utils.feature.FocusLock.isExpired(
                FeatureFlags.focusLockUntil, System.currentTimeMillis())) return false;
        FeatureFlags.isExtremeMode = false;
        FeatureFlags.focusLockUntil = "";
        if (prefs != null) prefs.edit().putBoolean("isExtremeMode", false).putString("focusLockUntil", "").apply();
        return true;
    }

    public static void loadAllFlags(Context context) {
        if (prefs == null) {
            prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        }

        FeatureFlags.isDevEnabled = prefs.getBoolean("isDevEnabled", false);

        // Ghost Mode
        FeatureFlags.isGhostSeen = prefs.getBoolean("isGhostSeen", false);
        FeatureFlags.isGhostTyping = prefs.getBoolean("isGhostTyping", false);
        FeatureFlags.isGhostScreenshot = prefs.getBoolean("isGhostScreenshot", false);
        FeatureFlags.isGhostViewOnce = prefs.getBoolean("isGhostViewOnce", false);
        FeatureFlags.unlimitedViewOnceReplays = prefs.getBoolean("unlimitedViewOnceReplays", false);
        FeatureFlags.isGhostStory = prefs.getBoolean("isGhostStory", false);
        FeatureFlags.storySeenAfterInteraction = prefs.getBoolean("storySeenAfterInteraction", false);
        FeatureFlags.isGhostLive = prefs.getBoolean("isGhostLive", false);
        FeatureFlags.allowScreenshots = prefs.getBoolean("allowScreenshots", false);
        FeatureFlags.keepEphemeralMessages = prefs.getBoolean("keepEphemeralMessages", false);
        FeatureFlags.permanentViewMode = prefs.getBoolean("permanentViewMode", false);
        FeatureFlags.seenAfterReacting = prefs.getBoolean("seenAfterReacting", false);
        FeatureFlags.markChatRead = prefs.getBoolean("markChatRead", false);
        FeatureFlags.markReadEyeButton = prefs.getBoolean("markReadEyeButton", true);
        FeatureFlags.secretVoiceNotes = prefs.getBoolean("secretVoiceNotes", false);
        FeatureFlags.hideBlendVisits = prefs.getBoolean("hideBlendVisits", false);
        syncGhostMasterState();
        FeatureFlags.keepUnsentMessages = prefs.getBoolean("keepUnsentMessages", false);
        FeatureFlags.autoClearCache = prefs.getBoolean("autoClearCache", false);
        FeatureFlags.autoClearCacheSizeMb = prefs.getInt("autoClearCacheSizeMb", 100);
        FeatureFlags.removeMetaAI = prefs.getBoolean("removeMetaAI", false);
        FeatureFlags.lockDirectMessages = prefs.getBoolean("lockDirectMessages", false);
        FeatureFlags.lockDirectPasscode = prefs.getString("lockDirectPasscode", "");
        FeatureFlags.lockDirectSalt = prefs.getString("lockDirectSalt", "");
        FeatureFlags.lockDirectAlways = prefs.getBoolean("lockDirectAlways", false);
        FeatureFlags.lockWholeApp = prefs.getBoolean("lockWholeApp", false);
        FeatureFlags.hideSpecificChats = prefs.getBoolean("hideSpecificChats", false);
        FeatureFlags.showHideChatButton = prefs.getBoolean("showHideChatButton", false);
        FeatureFlags.showDeletedMessagesButton = prefs.getBoolean("showDeletedMessagesButton", false);
        FeatureFlags.keepUnsentInChat = prefs.getBoolean("keepUnsentInChat", false);
        FeatureFlags.downloaderUseOriginal = prefs.getBoolean("downloaderUseOriginal", true);
        FeatureFlags.downloaderQualityMaxShortSide = prefs.getInt("downloaderQualityMaxShortSide", 0);
        FeatureFlags.downloaderCompatibility = prefs.getBoolean("downloaderCompatibility", false);
        FeatureFlags.downloaderAllowFallback = prefs.getBoolean("downloaderAllowFallback", false);

        // Ported identity/feed/story tools
        FeatureFlags.storyTrayScale = prefs.getInt("storyTrayScale", 100);
        FeatureFlags.feedCornerRadius = prefs.getInt("feedCornerRadius", 0);
        FeatureFlags.reelSeekBarStyle = prefs.getInt("reelSeekBarStyle", 0);
        FeatureFlags.characterPicture = prefs.getInt("characterPicture", 0);
        ps.reso.instaeclipse.ui.seekbar.CustomCharacter.stamp(FeatureFlags.characterPicture);
        FeatureFlags.seekBarReels = prefs.getInt("seekBarReels", -1);
        FeatureFlags.seekBarFeed = prefs.getInt("seekBarFeed", -1);
        FeatureFlags.seekBarRefresh = prefs.getInt("seekBarRefresh", -1);
        FeatureFlags.seekBarLike = prefs.getInt("seekBarLike", -1);
        FeatureFlags.likeFollowsCharacters = prefs.getBoolean("likeFollowsCharacters", true);
        FeatureFlags.seekBarStory = prefs.getInt("seekBarStory", -1);
        FeatureFlags.seekBarChat = prefs.getInt("seekBarChat", -1);
        FeatureFlags.seekBarRing = prefs.getInt("seekBarRing", -1);
        FeatureFlags.seekBarVoice = prefs.getInt("seekBarVoice", -1);
        FeatureFlags.syncCharacters = FeatureFlags.syncCharacters(prefs);
        FeatureFlags.storyRingColor = prefs.getString("storyRingColor", "");
        FeatureFlags.backLeavesHome = prefs.getBoolean("backLeavesHome", false);
        FeatureFlags.hideDmSuggestions = prefs.getBoolean("hideDmSuggestions", false);
        FeatureFlags.hideInstants = prefs.getBoolean("hideInstants", false);
        FeatureFlags.enableStickerDownload = prefs.getBoolean("enableStickerDownload", false);
        FeatureFlags.confirmFeedRefresh = prefs.getBoolean("confirmFeedRefresh", false);
        FeatureFlags.disableSearchHistory = prefs.getBoolean("disableSearchHistory", false);
        FeatureFlags.confirmCalls = prefs.getBoolean("confirmCalls", false);
        FeatureFlags.confirmLikes = prefs.getBoolean("confirmLikes", false);
        FeatureFlags.confirmFollows = prefs.getBoolean("confirmFollows", false);
        FeatureFlags.profileMenuTools = prefs.getBoolean("profileMenuTools", false);
        FeatureFlags.postCountSpoof = prefs.getBoolean("postCountSpoof", false);
        FeatureFlags.profileSpoofer = prefs.getBoolean("profileSpoofer", false);
        FeatureFlags.spoofFollowers = prefs.getInt("spoofFollowers", -1);
        FeatureFlags.spoofFollowing = prefs.getInt("spoofFollowing", -1);
        FeatureFlags.spoofPosts = prefs.getInt("spoofPosts", -1);
        FeatureFlags.spoofVerified = prefs.getBoolean("spoofVerified", false);
        FeatureFlags.spoofName = prefs.getString("spoofName", "");
        FeatureFlags.spoofUsername = prefs.getString("spoofUsername", "");
        FeatureFlags.spoofBio = prefs.getString("spoofBio", "");
        FeatureFlags.spoofAvatar = prefs.getString("spoofAvatar", "");
        FeatureFlags.profileAnalyzer = prefs.getBoolean("profileAnalyzer", false);
        FeatureFlags.spoofDevice = prefs.getString("spoofDevice", "");
        FeatureFlags.lockUseFingerprint = prefs.getBoolean("lockUseFingerprint", true);

        // Quick Toggles
        FeatureFlags.quickToggleSeen = prefs.getBoolean("quickToggleSeen", false);
        FeatureFlags.quickToggleTyping = prefs.getBoolean("quickToggleTyping", false);
        FeatureFlags.quickToggleScreenshot = prefs.getBoolean("quickToggleScreenshot", false);
        FeatureFlags.quickToggleViewOnce = prefs.getBoolean("quickToggleViewOnce", false);
        FeatureFlags.quickToggleUnlimitedReplays = prefs.getBoolean("quickToggleUnlimitedReplays", false);
        FeatureFlags.quickToggleStory = prefs.getBoolean("quickToggleStory", false);
        FeatureFlags.quickToggleLive = prefs.getBoolean("quickToggleLive", false);
        FeatureFlags.quickToggleEphemeral = prefs.getBoolean("quickToggleEphemeral", false);
        FeatureFlags.quickTogglePermanentView = prefs.getBoolean("quickTogglePermanentView", false);
        FeatureFlags.quickToggleAllowScreenshots = prefs.getBoolean("quickToggleAllowScreenshots", false);
        FeatureFlags.quickToggleSpoofLastSeen = prefs.getBoolean("quickToggleSpoofLastSeen", false);
        FeatureFlags.quickToggleSecretVoice = prefs.getBoolean("quickToggleSecretVoice", false);
        FeatureFlags.quickToggleBlendVisits = prefs.getBoolean("quickToggleBlendVisits", false);

        // Distraction Free
        FeatureFlags.isExtremeMode = prefs.getBoolean("isExtremeMode", false);
        FeatureFlags.isDistractionFree = prefs.getBoolean("isDistractionFree", false);
        FeatureFlags.disableStories = prefs.getBoolean("disableStories", false);
        FeatureFlags.disableFeed = prefs.getBoolean("disableFeed", false);
        FeatureFlags.disableReels = prefs.getBoolean("disableReels", false);
        FeatureFlags.disableReelsExceptDM = prefs.getBoolean("disableReelsExceptDM", false);
        FeatureFlags.disableExplore = prefs.getBoolean("disableExplore", false);
        FeatureFlags.disableComments = prefs.getBoolean("disableComments", false);

        // Clean Feed
        FeatureFlags.hideSuggestionsInFeed = prefs.getBoolean("hideSuggestionsInFeed", false);
        FeatureFlags.hideThreadsSuggestions = prefs.getBoolean("hideThreadsSuggestions", false);
        FeatureFlags.hideLikedPosts = prefs.getBoolean("hideLikedPosts", false);
        FeatureFlags.hideCommunityNotes = prefs.getBoolean("hideCommunityNotes", false);
        FeatureFlags.followingOnlyFeed = prefs.getBoolean("followingOnlyFeed", false);
        FeatureFlags.hidePlusUpsells = prefs.getBoolean("hidePlusUpsells", false);
        FeatureFlags.expandCaptions = prefs.getBoolean("expandCaptions", false);
        FeatureFlags.offerAudioDownload = prefs.getBoolean("offerAudioDownload", false);
        FeatureFlags.enableVoiceDownload = prefs.getBoolean("enableVoiceDownload", false);
        FeatureFlags.enableDmMediaDownload = prefs.getBoolean("enableDmMediaDownload", false);
        FeatureFlags.offerCopyImage = prefs.getBoolean("offerCopyImage", false);
        FeatureFlags.offerMediaInfo = prefs.getBoolean("offerMediaInfo", false);
        FeatureFlags.offerPlaybackSpeed = prefs.getBoolean("offerPlaybackSpeed", false);
        FeatureFlags.maxUploadQuality = prefs.getBoolean("maxUploadQuality", false);
        FeatureFlags.forceReelScrubber = prefs.getBoolean("forceReelScrubber", false);
        FeatureFlags.holdLeftSlowMotion = prefs.getBoolean("holdLeftSlowMotion", false);
        FeatureFlags.keepEditHistory = prefs.getBoolean("keepEditHistory", false);
        FeatureFlags.jumpToFirstMessage = prefs.getBoolean("jumpToFirstMessage", false);
        FeatureFlags.translateMessages = prefs.getBoolean("translateMessages", false);
        FeatureFlags.bulkUnsend = prefs.getBoolean("bulkUnsend", false);
        FeatureFlags.chatExport = prefs.getBoolean("chatExport", false);
        FeatureFlags.hideTabHome = prefs.getBoolean("hideTabHome", false);
        FeatureFlags.hideTabReels = prefs.getBoolean("hideTabReels", false);
        FeatureFlags.hideTabCreate = prefs.getBoolean("hideTabCreate", false);
        FeatureFlags.hideTabMessages = prefs.getBoolean("hideTabMessages", false);
        FeatureFlags.hideTabActivity = prefs.getBoolean("hideTabActivity", false);
        FeatureFlags.hideTabProfile = prefs.getBoolean("hideTabProfile", false);
        FeatureFlags.hideNotesTray = prefs.getBoolean("hideNotesTray", false);
        FeatureFlags.hideDmBlend = prefs.getBoolean("hideDmBlend", false);
        FeatureFlags.readReceiptChats = prefs.getBoolean("readReceiptChats", false);
        FeatureFlags.hideThreadsButton = prefs.getBoolean("hideThreadsButton", false);

        // Ads
        FeatureFlags.isAdBlockEnabled = prefs.getBoolean("isAdBlockEnabled", false);
        FeatureFlags.isAnalyticsBlocked = prefs.getBoolean("isAnalyticsBlocked", false);
        FeatureFlags.disableTrackingLinks = prefs.getBoolean("disableTrackingLinks", false);
        FeatureFlags.openLinksExternally = prefs.getBoolean("openLinksExternally", false);

        // Misc
        FeatureFlags.isMiscEnabled = prefs.getBoolean("isMiscEnabled", false);
        FeatureFlags.disableStoryFlipping = prefs.getBoolean("disableStoryFlipping", false);
        FeatureFlags.disableVideoAutoPlay = prefs.getBoolean("disableVideoAutoPlay", false);
        FeatureFlags.spoofLastSeen = prefs.getBoolean("spoofLastSeen", false);
        FeatureFlags.spoofLocation = prefs.getBoolean("spoofLocation", false);
        FeatureFlags.spoofLat = readDoublePref(prefs, "spoofLat", 0.0);
        FeatureFlags.spoofLng = readDoublePref(prefs, "spoofLng", 0.0);
        FeatureFlags.spoofLabel = prefs.getString("spoofLabel", "");
        FeatureFlags.spoofRecent = prefs.getString("spoofRecent", "");
        FeatureFlags.forceReelQuality = prefs.getInt("forceReelQuality", 0);
        FeatureFlags.disableRepost = prefs.getBoolean("disableRepost", false);
        FeatureFlags.hideShareCreateGroup = prefs.getBoolean("hideShareCreateGroup", false);
        FeatureFlags.hideFeedShareButton = prefs.getBoolean("hideFeedShareButton", false);
        FeatureFlags.hideFeedSaveButton = prefs.getBoolean("hideFeedSaveButton", false);
        FeatureFlags.hideFeedRepostButton = prefs.getBoolean("hideFeedRepostButton", false);
        FeatureFlags.hideFeedLikeCount = prefs.getBoolean("hideFeedLikeCount", false);
        FeatureFlags.disableHighlights = prefs.getBoolean("disableHighlights", false);
        FeatureFlags.hideHiddenRequests = prefs.getBoolean("hideHiddenRequests", false);
        FeatureFlags.removeEmptyBottomSpace = prefs.getBoolean("removeEmptyBottomSpace", false);
        FeatureFlags.hideStoryFollowButton = prefs.getBoolean("hideStoryFollowButton", false);
        FeatureFlags.hideReelsFollowButton = prefs.getBoolean("hideReelsFollowButton", false);
        FeatureFlags.roundReelCorners = prefs.getBoolean("roundReelCorners", false);
        FeatureFlags.keepVideoPlayingBackground = prefs.getBoolean("keepVideoPlayingBackground", false);
        FeatureFlags.videoPictureInPicture = prefs.getBoolean("videoPictureInPicture", false);
        FeatureFlags.reelsBlurBars = prefs.getBoolean("reelsBlurBars", false);
        FeatureFlags.reelsHideFollow = prefs.getBoolean("reelsHideFollow", false);
        FeatureFlags.reelsHideMetaAi = prefs.getBoolean("reelsHideMetaAi", false);
        FeatureFlags.reelsHidePills = prefs.getBoolean("reelsHidePills", false);
        FeatureFlags.reelsHideCommentBar = prefs.getBoolean("reelsHideCommentBar", false);
        FeatureFlags.hideAiReels = prefs.getBoolean("hideAiReels", false);
        FeatureFlags.hideReelsByCaption = prefs.getBoolean("hideReelsByCaption", false);
        FeatureFlags.reelsBlockedWords = prefs.getString("reelsBlockedWords", "");
        FeatureFlags.hideReelsByLanguage = prefs.getBoolean("hideReelsByLanguage", false);
        FeatureFlags.reelsBlockedLanguages = prefs.getString("reelsBlockedLanguages", "");
        FeatureFlags.hideLowViewReels = prefs.getBoolean("hideLowViewReels", false);
        FeatureFlags.reelMinViews = prefs.getInt("reelMinViews", 0);
        FeatureFlags.reelMinLikes = prefs.getInt("reelMinLikes", 0);
        FeatureFlags.hideSuggestionsInReels = prefs.getBoolean("hideSuggestionsInReels", false);
        FeatureFlags.hideStorySuggestions = prefs.getBoolean("hideStorySuggestions", false);
        FeatureFlags.hidePaidPartnerships = prefs.getBoolean("hidePaidPartnerships", false);
        FeatureFlags.hideFeedFollowButton = prefs.getBoolean("hideFeedFollowButton", false);
        FeatureFlags.hideFeedLikeButton = prefs.getBoolean("hideFeedLikeButton", false);
        FeatureFlags.hideFeedActivityBubbles = prefs.getBoolean("hideFeedActivityBubbles", false);
        FeatureFlags.hideFeedAudioIcon = prefs.getBoolean("hideFeedAudioIcon", false);
        FeatureFlags.hideFeedMadeWithEdits = prefs.getBoolean("hideFeedMadeWithEdits", false);
        FeatureFlags.hideFeedCaptions = prefs.getBoolean("hideFeedCaptions", false);
        FeatureFlags.feedVideoTapPause = prefs.getBoolean("feedVideoTapPause", false);
        FeatureFlags.feedVideoSeekBar = prefs.getBoolean("feedVideoSeekBar", false);
        FeatureFlags.feedVideoHold2x = prefs.getBoolean("feedVideoHold2x", false);
        FeatureFlags.feedVideoDoubleTapSkip = prefs.getBoolean("feedVideoDoubleTapSkip", false);
        FeatureFlags.feedVideoSkipSeconds = prefs.getInt("feedVideoSkipSeconds", 10);
        FeatureFlags.hideExploreGrid = prefs.getBoolean("hideExploreGrid", false);
        FeatureFlags.exploreNoPersonalization = prefs.getBoolean("exploreNoPersonalization", false);
        FeatureFlags.hideSearchSuggestions = prefs.getBoolean("hideSearchSuggestions", false);
        FeatureFlags.hideUnsentLabel = prefs.getBoolean("hideUnsentLabel", false);
        FeatureFlags.markSeenReadLocally = prefs.getBoolean("markSeenReadLocally", true);
        FeatureFlags.voiceMessagesList = prefs.getBoolean("voiceMessagesList", false);
        FeatureFlags.callBlockMode = prefs.getInt("callBlockMode", 0);
        FeatureFlags.callBlockAccounts = prefs.getString("callBlockAccounts", "");
        FeatureFlags.callBlockChats = prefs.getString("callBlockChats", "");
        FeatureFlags.stopBackgroundHeartbeat = prefs.getBoolean("stopBackgroundHeartbeat", false);
        FeatureFlags.stopUploadAlarm = prefs.getBoolean("stopUploadAlarm", false);
        FeatureFlags.stopBackgroundPrefetch = prefs.getBoolean("stopBackgroundPrefetch", false);
        FeatureFlags.groupNotifications = prefs.getBoolean("groupNotifications", false);
        FeatureFlags.groupNotificationsByType = prefs.getBoolean("groupNotificationsByType", false);
        FeatureFlags.mutedNotificationChannels = prefs.getString("mutedNotificationChannels", "");
        FeatureFlags.hideProfileHighlights = prefs.getBoolean("hideProfileHighlights", false);
        FeatureFlags.hideProfileSong = prefs.getBoolean("hideProfileSong", false);
        FeatureFlags.hideProfileBioLinks = prefs.getBoolean("hideProfileBioLinks", false);
        FeatureFlags.hideProfileInterests = prefs.getBoolean("hideProfileInterests", false);
        FeatureFlags.hideProfileBanners = prefs.getBoolean("hideProfileBanners", false);
        FeatureFlags.freeAppIcons = prefs.getBoolean("freeAppIcons", false);
        FeatureFlags.glassTabBar = prefs.getBoolean("glassTabBar", false);
        FeatureFlags.floatingTabBar = prefs.getBoolean("floatingTabBar", false);
        FeatureFlags.glassReelsBehind = prefs.getBoolean("glassReelsBehind", false);
        FeatureFlags.liquidGlass = prefs.getBoolean("liquidGlass", false);
        FeatureFlags.glassSheets = prefs.getBoolean("glassSheets", false);
        FeatureFlags.glassTopBar = prefs.getBoolean("glassTopBar", false);
        FeatureFlags.glassChats = prefs.getBoolean("glassChats", false);
        FeatureFlags.glassReelsButtons = prefs.getBoolean("glassReelsButtons", false);
        FeatureFlags.glassExploreBar = prefs.getBoolean("glassExploreBar", false);
        FeatureFlags.glassProfileBar = prefs.getBoolean("glassProfileBar", false);
        FeatureFlags.glassStoryBar = prefs.getBoolean("glassStoryBar", false);
        FeatureFlags.glassMenus = prefs.getBoolean("glassMenus", false);
        FeatureFlags.glassConfigJson = prefs.getString("glassConfigJson", "");
        FeatureFlags.edgeToEdge = prefs.getBoolean("edgeToEdge", false);
        FeatureFlags.themeDynamicAccent = prefs.getBoolean("themeDynamicAccent", false);
        FeatureFlags.themeOledSurfaces = prefs.getBoolean("themeOledSurfaces", false);
        FeatureFlags.themeAccentOnly = prefs.getBoolean("themeAccentOnly", false);
        FeatureFlags.themeAccentColor = prefs.getInt("themeAccentColor", 0xFF3897F0);
        migrateInstantsHistory(prefs);
        FeatureFlags.keepInstantHistory = prefs.getBoolean("keepInstantHistory", false);
        FeatureFlags.pinnedStoryUsers = prefs.getString("pinnedStoryUsers", "");
        FeatureFlags.pinnedStoryLimit = prefs.getInt("pinnedStoryLimit", 30);
        FeatureFlags.spoofPrivate = prefs.getBoolean("spoofPrivate", false);
        FeatureFlags.spoofTargetId = prefs.getString("spoofTargetId", "");
        FeatureFlags.disableDisappearingSwipe = prefs.getBoolean("disableDisappearingSwipe", false);
        FeatureFlags.hideChatCallButtons = prefs.getBoolean("hideChatCallButtons", false);
        FeatureFlags.filterStoryTray = prefs.getBoolean("filterStoryTray", false);
        FeatureFlags.customLikeAnimation = prefs.getBoolean("customLikeAnimation", false);
        FeatureFlags.customStoryRingSize = prefs.getBoolean("customStoryRingSize", false);
        FeatureFlags.resumeReels = prefs.getBoolean("resumeReels", false);
        FeatureFlags.externalDownloader = prefs.getBoolean("externalDownloader", false);
        FeatureFlags.markReadAfterReply = prefs.getBoolean("markReadAfterReply", false);
        FeatureFlags.storyFilterTypes = prefs.getString("storyFilterTypes", "");
        FeatureFlags.storyFilterUsers = prefs.getString("storyFilterUsers", "");
        FeatureFlags.likeAnimation = prefs.getString("likeAnimation", "RANDOM");
        FeatureFlags.externalDownloaderPackage = prefs.getString("externalDownloaderPackage", "");
        FeatureFlags.focusLockUntil = prefs.getString("focusLockUntil", "");
        FeatureFlags.focusSchedule = prefs.getString("focusSchedule", "");
        FeatureFlags.reelsLimitByCount = prefs.getBoolean("reelsLimitByCount", false);
        FeatureFlags.reelsLimitByTime = prefs.getBoolean("reelsLimitByTime", false);
        FeatureFlags.reelsLimitCount = prefs.getInt("reelsLimitCount", 30);
        FeatureFlags.reelsLimitMinutes = prefs.getInt("reelsLimitMinutes", 15);
        FeatureFlags.reelsBreakMinutes = prefs.getInt("reelsBreakMinutes", 5);
        FeatureFlags.storyRingSizeDp = prefs.getInt("storyRingSizeDp", 100);
        FeatureFlags.exactTimestamps = prefs.getBoolean("exactTimestamps", false);
        FeatureFlags.likeUndo = prefs.getBoolean("likeUndo", false);
        FeatureFlags.profileFollowsYouLabel = prefs.getBoolean("profileFollowsYouLabel", false);
        FeatureFlags.fancyBioFont = prefs.getBoolean("fancyBioFont", false);
        FeatureFlags.copyProfileUsername = prefs.getBoolean("copyProfileUsername", false);
        FeatureFlags.confirmFollow = prefs.getBoolean("confirmFollow", false);
        FeatureFlags.confirmUnfollow = prefs.getBoolean("confirmUnfollow", false);
        FeatureFlags.savedOnProfile = prefs.getBoolean("savedOnProfile", false);
        FeatureFlags.lockSavedCollections = prefs.getBoolean("lockSavedCollections", false);
        FeatureFlags.lockedCollections = prefs.getString("lockedCollections", "");
        FeatureFlags.storyViewerSearch = prefs.getBoolean("storyViewerSearch", false);
        FeatureFlags.storyLinks = prefs.getBoolean("storyLinks", false);
        FeatureFlags.storyInfo = prefs.getBoolean("storyInfo", false);
        FeatureFlags.commentSearch = prefs.getBoolean("commentSearch", false);
        FeatureFlags.safePacing = prefs.getBoolean("safePacing", true);
        FeatureFlags.autoFixes = prefs.getBoolean("autoFixes", true);
        FeatureFlags.followListExport = prefs.getBoolean("followListExport", false);
        FeatureFlags.followersHistory = prefs.getBoolean("followersHistory", false);
        FeatureFlags.mediaCenter = prefs.getBoolean("mediaCenter", true);
        FeatureFlags.ownAnalyzer = prefs.getBoolean("ownAnalyzer", false);
        FeatureFlags.ownAnalyzerFullUpdate = prefs.getBoolean("ownAnalyzerFullUpdate", false);
        FeatureFlags.ownAnalyzerRerun = prefs.getBoolean("ownAnalyzerRerun", false);
        FeatureFlags.ownAnalyzerProfileButton = prefs.getBoolean("ownAnalyzerProfileButton", true);
        FeatureFlags.showFollowerToast = prefs.getBoolean("showFollowerToast", false);
        FeatureFlags.showFeatureToasts = prefs.getBoolean("showFeatureToasts", false);
        FeatureFlags.enableStoryMentions = prefs.getBoolean("enableStoryMentions", false);
        FeatureFlags.disableDiscoverPeople = prefs.getBoolean("disableDiscoverPeople", false);
        FeatureFlags.removeBuildExpiredPopup = prefs.getBoolean("removeBuildExpiredPopup", false);
        FeatureFlags.enableCopyComment = prefs.getBoolean("enableCopyComment", false);
        FeatureFlags.enableCaptionCopy = prefs.getBoolean("enableCaptionCopy", false);
        FeatureFlags.disableDoubleTapLike = prefs.getBoolean("disableDoubleTapLike", false);
        FeatureFlags.enablePhotoZoom = prefs.getBoolean("enablePhotoZoom", false);
        FeatureFlags.enablePostDownload = prefs.getBoolean("enablePostDownload", false);
        FeatureFlags.enableStoryDownload = prefs.getBoolean("enableStoryDownload", false);
        FeatureFlags.enableReelDownload = prefs.getBoolean("enableReelDownload", false);
        FeatureFlags.enableProfileDownload = prefs.getBoolean("enableProfileDownload", false);
        FeatureFlags.downloaderUsernameFolder = prefs.getBoolean("downloaderUsernameFolder", false);
        FeatureFlags.downloaderAddTimestamp   = prefs.getBoolean("downloaderAddTimestamp", false);
        FeatureFlags.copyMediaLink            = prefs.getBoolean("copyMediaLink", false);
        FeatureFlags.saveInstants             = prefs.getBoolean("saveInstants", false);
        FeatureFlags.uploadInstants           = prefs.getBoolean("uploadInstants", false);
        FeatureFlags.cacheStories             = prefs.getBoolean("cacheStories", false);
        FeatureFlags.customFontEnabled        = prefs.getBoolean("customFontEnabled", false);
        FeatureFlags.customFontPath           = prefs.getString("customFontPath", "");
        FeatureFlags.navTabOrder              = prefs.getString("navTabOrder", "");
        FeatureFlags.startupTab               = prefs.getString("startupTab", "");
        FeatureFlags.customShareDomain        = prefs.getString("customShareDomain", "");
        FeatureFlags.exactTimestampFormat     = prefs.getString("exactTimestampFormat", "");
        FeatureFlags.customEmojiEnabled       = prefs.getBoolean("customEmojiEnabled", false);
        FeatureFlags.customEmojiPath          = prefs.getString("customEmojiPath", "");
        FeatureFlags.customFontCatalogId      = prefs.getString("customFontCatalogId", "");
        FeatureFlags.customEmojiCatalogId     = prefs.getString("customEmojiCatalogId", "");
        FeatureFlags.downloaderCustomPath     = prefs.getString("downloaderCustomPath", "");
        FeatureFlags.downloaderCustomUri      = prefs.getString("downloaderCustomUri",  "");

        // Custom Theme
        FeatureFlags.customThemeEnabled = prefs.getBoolean("customThemeEnabled", false);
        FeatureFlags.themePresetId = prefs.getInt("themePresetId", 1);
        // #251: "theme in dark mode only" is the default so a custom theme never breaks light mode
        // (a dark palette's surfaces/text are illegible on IG's light chrome). The old default was 0
        // ("same theme as dark mode"), which rendered light mode unreadable; migrate it to -1 once
        // so existing users are fixed, without overriding anyone who later re-selects it on purpose.
        FeatureFlags.themeLightPresetId = prefs.getInt("themeLightPresetId", -1);
        if (!prefs.getBoolean("themeLightMigratedV1", false)) {
            if (FeatureFlags.themeLightPresetId == 0) FeatureFlags.themeLightPresetId = -1;
            prefs.edit()
                    .putInt("themeLightPresetId", FeatureFlags.themeLightPresetId)
                    .putBoolean("themeLightMigratedV1", true)
                    .apply();
        }
        FeatureFlags.themePaletteJson = prefs.getString("themePaletteJson", "");

        for (String flag : ExtrasFeatures.flags()) ExtrasFeatures.set(flag, prefs.getBoolean(flag, false));

        // Legacy hooks read confirmFollows/confirmFeedRefresh; InstaEclipse's catalog/companion
        // toggles write confirmFollow/confirmUnfollow/confirm_refresh. Either switch enables it.
        FeatureFlags.confirmFollows = FeatureFlags.confirmFollows || FeatureFlags.confirmFollow || FeatureFlags.confirmUnfollow;
        FeatureFlags.confirmFeedRefresh = FeatureFlags.confirmFeedRefresh || prefs.getBoolean("confirm_refresh", false);
        ps.reso.instaeclipse.utils.feature.CatalogPrefs.load(prefs);
        expireFocusLock();

        FeatureManager.refreshFeatureStatus();
        if (hostProcess) {
            ps.reso.instaeclipse.ota.Ota.setEnabled(appContext, FeatureFlags.autoFixes);
            ps.reso.instaeclipse.mods.ghost.KeepUnsentMessagesHook.onSettingsChanged();
            ps.reso.instaeclipse.mods.ghost.ConversationMenuHook.refreshAll();
            ps.reso.instaeclipse.mods.ui.ProfileMenuHook.refreshAllBars();
            ps.reso.instaeclipse.mods.ui.GlassLive.notifyChanged();
            if (appliedHideState != null && appliedHideState != FeatureFlags.hideSpecificChats)
                ps.reso.instaeclipse.mods.ghost.HideChatsHook.refreshKnownAccounts();
            appliedHideState = FeatureFlags.hideSpecificChats;
        }
        ps.reso.instaeclipse.mods.extras.ReelsLimiter.settingsLoaded();
        if (hostProcess) ps.reso.instaeclipse.mods.media.HistoryCapture.settingsLoaded();
    }

    private static double readDoublePref(SharedPreferences p, String key, double fallback) {
        try {
            return Double.parseDouble(p.getString(key, String.valueOf(fallback)));
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
