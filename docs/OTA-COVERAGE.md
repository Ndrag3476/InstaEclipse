# What an over-the-air update can fix

Checked 2026-12-20 against the code of the testing branch (1.0.0). For every feature: how it finds Instagram's
code, and whether an over-the-air update (docs/OTA.md) can fix it when Instagram changes.

## The short answer
An update is not a list of strings: it is **the module's whole APK** (`updates[]` in the signed `updates.json`:
`build`, `size`, `sha256` of the file, `minLoader`, `igMin`/`igMax`). `ModernEntry` loads it with a class loader
that has nothing but Android behind it, so **every class of the module, every DexKit query, every hardcoded
Instagram class, method, field, view id, URL path and JSON key, the texts, pictures and assets** come from the
update. Anchors therefore don't need their own payload field: changing one is a normal code change, shipped as
an update.

So the question per feature is only whether any part of it runs *outside* the update:
- in the installed **loader** (`ModernEntry`, `ota/*`, the `HostBridge` contract, `LOADER = 1`),
- in the **companion app's own process** (its screens, services and providers), with Instagram knowledge in it,
- in **native code** loaded from the installed app,
- or in another Instagram process (the module only runs in Instagram's main process).

Verdicts below:
- **OTA**: all Instagram anchors are module code running in Instagram. The payload is `updates[].apk`, the whole module.
- **Framework**: hooks only Android classes, so it needs no Instagram anchor. It is still updated with the rest.
- **Fixed now**: was partly outside the update; changed in this sweep (section "Fixed in this sweep").
- **Not OTA**: some Instagram-dependent part stays in the installed app (section "Still not updatable").

No module code uses a libxposed call the update bridge lacks (`hookClassInitializer`, remote files,
`replaceHook`, `newInstanceSpecial`, non-ORIGIN invokers): every hook and call goes through `hook`, `getInvoker` with
ORIGIN, `deoptimize`, `log`, `getRemotePreferences`, `getModuleApplicationInfo` and the framework info.
Resources and assets are read from the running APK (`Module.moduleSourceDir`): `XModuleResources` only uses the
framework's ApplicationInfo when its path matches, `I18n` only uses the installed table when its build stamp
matches, and the DexKit seed and the in-Instagram "restore default config" read the update. No-root (LSPatch)
installs get updates too: the embedded loader runs `ModernEntry` (see the limits).

## Counts
| | Rows |
|---|---|
| OTA-updatable (module code) | 131 |
| Framework only (no Instagram anchor, still shipped with the update) | 7 |
| Fixed now (were partly outside the update) | 9 |
| Still not updatable in some part | 1 (Media Center links and avatars), plus the platform limits at the end |
| **Total** | **148** |

The 9 "fixed now" rows are the 5 download features whose save goes through the app (post, reel, story, profile
picture, profile select), chat export, comment export, share-link download and the app's "restore default config".
On top of those, DexKit's native library now comes from the update, which matters for every DexKit-based row.

## Ghost mode and DMs
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| Hide DM seen (GhostSeen) | isGhostSeen, markSeenReadLocally | DexKit, class name, URL path | `"mark_thread_seen-"`, `DirectThreadKey`, `/threads/…/opened` | OTA |
| Mark as read button (GhostSeen) | isGhostSeen | Framework hook, module drawable | `View.onAttachedToWindow`, `ic_eye` | OTA |
| Channel mark as read (GhostSeen) | isGhostSeen | View id | `message_list` | OTA |
| Hide typing (GhostTyping) | isGhostTyping | DexKit + shape | `"is_typing_indicator_enabled"` | OTA |
| Bypass screenshot notice (GhostScreenshot) | isGhostScreenshot | DexKit, URL path | `"ScreenshotNotificationManager"`, `/screenshot/` | OTA |
| Allow screenshots (AllowScreenshots) | allowScreenshots | Framework only | `Window.setFlags` FLAG_SECURE | Framework |
| Hide view-once seen (GhostViewOnce) | isGhostViewOnce | DexKit, URL path | `"direct_v2/visual_threads/%s/item_seen/"`, `/item_replayed/` | OTA |
| Hide story views (GhostStories) | isGhostStory | DexKit, URL path | `"media/seen/"` | OTA |
| Hide live presence (GhostLive) | isGhostLive | URL path | `/heartbeat_and_get_viewer_count/` | OTA |
| Spoof last seen (SpoofLastSeen) | spoofLastSeen | Class names, URL paths | `PresenceWriteRequest`, `RealtimeClientManager`, `/presence/` | OTA |
| Network interceptor base | – | Class name, DexKit | `TigonServiceLayer.startRequest`, `"AsyncHttpService.startRequest"` | OTA |
| Keep disappearing messages (KeepEphemeralMessages) | keepEphemeralMessages | DexKit, class, URL path | `"Unexpected null timestamp for disappearing message…"`, `"message_expiration_timestamp_ms"` | OTA |
| Permanent view-once (PermanentViewMode) | permanentViewMode | DexKit | `"archived_media_timestamp"`, `"view_mode"` | OTA |
| Keep unsent messages (KeepUnsentMessages) | keepUnsentMessages, keepUnsentInChat | DexKit, classes, view ids | `"deleteMessages - attempting to delete…"`, `"RV onBindViewHolder type=0x%X"`, `direct_thread_header` | OTA |
| Hide unsent label (HideUnsentLabel) | hideUnsentLabel | DexKit, view id | `message_list` | OTA |
| Hide specific chats (HideSpecificChats) | hideSpecificChats, showHideChatButton | DexKit, class | `"DirectThreadStoreImpl.getSortedCopyOfThreadSummaries"` | OTA |
| Read receipts per chat (ReadReceiptChats) | readReceiptChats | Activity names, view ids, URL | `ModalActivity`, `header_title` | OTA |
| Lock DMs / whole app (LockDirectMessages, LockWholeApp) | lockDirectMessages, lockWholeApp, lockDirect* | Class, view ids, BiometricManager | `direct_inbox_action_bar` | OTA |
| Edit history (EditHistory) | keepEditHistory | DexKit, class | `": null_direct_message"`, `DirectMessageEditHistory` | OTA |
| Jump to first message (JumpToFirstMessage) | jumpToFirstMessage | Class, view ids, obfuscated fallback | `LoadMoreButton`, `X.01sw.A00` | OTA |
| Chat export (ChatExport) | chatExport | DexKit, class; save through the app | `"getUnseenMessageCount directMessage is null"` | **Fixed now** |
| Translate message (ChatTranslate) | translateMessages | Classes, DexKit, Android intents | `MessageActionsViewModel`, `LongPressActionData` | OTA |
| Bulk unsend (BulkUnsend) | bulkUnsend | DexKit, class | `"DirectUnsendMessageInteractor"` | OTA |
| Voice / DM media / sticker download (VoiceDownload, DmMediaDownload, StickerDownload) | enableVoiceDownload, enableDmMediaDownload, enableStickerDownload | Classes, DexKit | `AudioInfoIntf`, `DirectAnimatedMedia`, `"audio_src_expiration_timestamp_us"` | OTA |
| Voice messages list (VoiceMessagesList) | voiceMessagesList | DexKit, view ids | `"ThreadDetailHomePageFragment"` | OTA |
| Confirm calls (ConfirmCalls) | confirmCalls | Framework click hook, view id, enum names | `header_right_buttons`, `AUDIO_CALL` | OTA |
| Call blocker (CallBlocker) | callBlockMode, callBlockAccounts, callBlockChats | DexKit, class, toString shape | `"rtc_call_activity_intent_action_incoming_call"`, `RtcConnectionEntity` | OTA |
| Disable search history (DisableSearchHistory) | disableSearchHistory | DexKit, URL path | `"Error saving recent searches. Clearing results."` | OTA |
| Hide DM suggestions (HideDmSuggestions) | hideDmSuggestions | URL path | `/dynamic_onboarding/get_direct_empty_state/` | OTA |
| Story tray order (always on) | – | DexKit, class | `"ReelStore.populateReelsFromReelTrayResponse"` | OTA |
| Ghost quick toggle | quickToggle* | View ids | `action_bar_inbox_button`, `direct_tab` | OTA |

## Feed
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| Expand captions (ExpandCaptions) | expandCaptions | DexKit | `" [...]"` | OTA |
| Following-only feed (FollowingOnlyFeed) | followingOnlyFeed | DexKit, request rewrite | `homecoming_all`, `pagination_source` | OTA |
| Open Home on Following (FollowingHome) | open_home_following | DexKit, classes | `MainFeedFragment.onCreate`, `FOLLOWING` | OTA |
| Full-screen Home (FullScreenHome) | full_screen_home | Framework, view ids | `main_feed_action_bar` | OTA |
| Hide suggested posts (HideSuggestionsInFeed) | hideSuggestionsInFeed | DexKit, JSON keys | `clips_netego`, `is_ayf_media` | OTA |
| Hide Threads suggestions (HideThreadsSuggestions) | hideThreadsSuggestions | DexKit, JSON keys | `inventory_source` | OTA |
| Hide liked posts (HideLikedPosts) | hideLikedPosts | DexKit, JSON key | `has_liked` | OTA |
| Hide paid partnerships (HidePaidPartnerships) | hidePaidPartnerships | DexKit, JSON keys, class | `LiveTreeMediaDict` | OTA |
| Hide community notes (HideCommunityNotes) | hideCommunityNotes | Classes | `PandoMediaOverlayPayloadSchema` | OTA |
| Hide Repost / Save buttons (FeedUfiRepost, FeedUfiSave) | hide_repost_*, hide_save_* | DexKit, view id | `getShareComponent`, `reposts_ufi_icon` | OTA |
| Feed declutter (HideFeedFollowButton, …LikeButton, …ActivityBubbles, …AudioIcon, …MadeWithEdits, …Captions) | hideFeed* | View ids | `row_feed_button_like`, `inline_follow_button` | OTA |
| Like animation (LikeAnimation) | customLikeAnimation, likeAnimation | Class, reflected shape | `LikeActionView` | OTA |
| Photo zoom (PhotoZoom) | enablePhotoZoom | Classes | `IgProgressImageView` | OTA |
| Confirm feed refresh (ConfirmFeedRefresh) | confirmFeedRefresh | Class, view ids | `RefreshableNestedScrollingParent` | OTA |
| Rounded feed posts (RoundedFeedPosts) | feedCornerRadius | Class, view id | `MediaFrameLayout`, `video_container` | OTA |
| Post count spoof (PostCountSpoof) | postCountSpoof | DexKit, JSON keys, view ids | `like_count`, `row_feed_button_*` | OTA |
| Feed video controls (seek bar, hold 2x, tap pause, double-tap skip) | feedVideo* | DexKit, class | `"IgFeedVideoPlayer: Persistent Visible Cover Image"` | OTA |
| Feed gestures (PullToRefresh, SwipeNavigate, PinchZoom, HoldPreview, HomeRetap) | disable_* | DexKit, class | `video_placeholder_click`, `MainFeedFragment.scrollToTopWithReason.` | OTA |
| Double tap comments (DoubleTapComments) | disable_double_tap_comments | DexKit | `"fb_comment_double_tap"` | OTA |
| High-resolution images | highResolutionImages | DexKit shape, classes | returns `ExtendedImageUrl` | OTA |
| Comments without keyboard (CommentNoKeyboard) | comments_without_keyboard | Framework, view ids | `layout_comment_thread_edittext` | OTA |
| Copy comment, GIF names (CopyComment) | enableCopyComment, comment_gif_name | DexKit, classes | `"fb_comment_long_press"`, `CommentListViewModel` | OTA |
| Comment search (CommentSearch) | commentSearch | DexKit | `"select_comment_screen_pin_comment_tap"` | OTA |
| Comment export | commentSearch | as above; save through the app | – | **Fixed now** |
| Caption copy, select text (CaptionCopy) | enableCaptionCopy, select_text | DexKit, classes | `"MediaOptionsOverflowMenuCreator"`, `MediaOption$Option` | OTA |
| Exact timestamps (ExactTimestamps) | exactTimestamps | DexKit | `"%d:%02d:%02d"`, `"MMM d"` | OTA |
| Like undo / confirm likes (LikeUndo, ConfirmLikes) | likeUndo, confirmLikes | DexKit, view ids | `"source_of_like"`, `row_feed_button_like` | OTA |
| Disable double-tap like (DisableDoubleTapLike) | disableDoubleTapLike | DexKit, classes | `"double_tap_on_liked"`, `ClipsViewerConfig` | OTA |
| Disable video autoplay (DisableVideoAutoPlay) | disableVideoAutoPlay | DexKit, view ids | `"ig_disable_video_autoplay"` | OTA |
| Disable repost (DisableRepost) | disableRepost | Class, DexKit | `RepostsRepository$postRepost$2` | OTA |
| Ad blocker (AdBlocker) | isAdBlockEnabled | DexKit, URL paths | `"SponsoredContentController.insertItem"`, `/async_ads/` | OTA |

## Reels
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| Hide suggested Reels (HideSuggestionsInReels) | hideSuggestionsInReels | DexKit, JSON keys | `XDTNetEgoMediaItem`, `netego_media` | OTA |
| Hide AI Reels (HideAiReels) | hideAiReels | DexKit, JSON keys | `clips/items/` | OTA |
| Hide Reels by caption (HideReelsByCaption) | hideReelsByCaption, reelsBlockedWords | DexKit, JSON keys | – | OTA |
| Hide Reels by language (HideReelsByLanguage) | hideReelsByLanguage, reelsBlockedLanguages | DexKit, JSON keys | – | OTA |
| Hide low-view Reels (HideLowViewReels) | hideLowViewReels, reelMinViews/Likes | DexKit, JSON keys | – | OTA |
| Reels auto-scroll / lock scroll | reelsAutoScroll, reelsLockScroll | DexKit, class | `…isOptInAutoscrollEnabled`, `ClipsSwipeRefreshLayout` | OTA |
| Reels blur bars | reelsBlurBars | DexKit, classes | `LithoClipsViewerVideoLayout_init` | OTA |
| Rounded Reels | roundReelCorners | DexKit | as above | OTA |
| Reels cleanup (follow, Meta AI pill, pills, comment bar) | reelsHide* | DexKit (Litho markers) | `Clips*Component_render` | OTA |
| Reels limiter | reelsLimit*, reelsBreakMinutes | View id | `clips_viewer_view_pager` | OTA |
| Reels seek bar / playback speed / hold for slow motion | offerPlaybackSpeed, holdLeftSlowMotion | DexKit, class | `"setPlaybackSpeed"`, `"TRANS_KEY_CLIPS_ATTACHED_SCRUBBER"` | OTA |
| Remove Meta AI (RemoveMetaAI) | removeMetaAI | Inflate hook, layout ids, DexKit, URL paths | `direct_composer_meta_ai_*`, `"ClipsOrganicMediaItemViewMoreOptionsController"` | OTA |
| Disable swipe to camera | disableSwipeToCamera | Classes, methods | `SwipeNavigationContainer.setInternalPosition` | OTA |
| Force Reels quality, data saver, hold quality (ForceReelQuality) | forceReelQuality, data_saver_mobile, hold_reels_quality | Classes, DexKit, view id | `ImmutablePandoVideoVersion`, `clips_tab` | OTA |
| Background play | keepVideoPlayingBackground | DexKit | `"fragment_paused"` | OTA |
| Picture in picture | videoPictureInPicture | DexKit | `"…ClipsViewerPipUtil_isClipsPipEnabled"` | OTA |
| Normal HDR brightness (HdrBrightness) | normal_hdr_brightness | Framework only | `Window.setDesiredHdrHeadroom` | Framework |

## Stories
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| Disable story auto-advance (DisableStoryFlipping) | disableStoryFlipping | DexKit, class | `"end_scene"`, `ReelItem` | OTA |
| Story info (StoryInfo) | storyInfo | DexKit, JSON keys | `"[INTERNAL] Pause Playback"` | OTA |
| Story links (StoryLinks) | storyLinks | DexKit, JSON keys | `story_link_stickers`, `l.instagram.com` | OTA |
| Story mentions (StoryMentions) | enableStoryMentions | DexKit, JSON key, class | `reel_mentions` | OTA |
| Story viewer search (StoryViewerSearch) | storyViewerSearch | DexKit | `"search_result_rendered"` | OTA |
| Story ring colour / tray size (StoryRingColor, StoryTraySize) | storyRingColor, storyTrayScale | Classes, view id | `GradientSpinner`, `reels_tray_container` | OTA |
| Hide stories tray | hideStoriesTray | View id | `reels_tray_container` | OTA |
| Cache stories (CacheStories) | cacheStories, pinnedStoryUsers | DexKit, class | `"ReelViewerFragment.onCurrentActiveItemBound"` | OTA |

## Downloads and media
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| Post download (PostDownload) | enablePostDownload, split_media_by_type, keep_post_date, quick_carousel_download | DexKit, classes, JSON keys | `"MediaOptionsOverflowMenuCreator"`, `video_versions`, `video_dash_manifest` | **Fixed now** (save) |
| Copy media link (CopyMediaLink) | copyMediaLink | Menu hook | `MediaOption$Option` | OTA |
| Copy image / audio only / external downloader | offerCopyImage, offerAudioDownload, externalDownloader | Menu hook | `com.instagram.fileprovider` | OTA |
| Media info | offerMediaInfo | DexKit | `"original_width"`, `"video_codec"` | OTA |
| Reel download (ReelDownload) | enableReelDownload | DexKit, classes | `"ClipsDownloadUtil.saveVideoToLocalStorage"` | **Fixed now** (save) |
| Story download (StoryDownload) | enableStoryDownload | DexKit, classes | `"Reel with pending media should have an owner."` | **Fixed now** (save) |
| Download buttons (InlineDownloadButtons) | download_buttons | DexKit, class | `"ReelViewerItemBinder.bindView"` | OTA |
| Profile picture download (ProfileDownload) | enableProfileDownload | Classes, DexKit, view id | `UserDetailViewModel`, `"hd_profile_pic_url_info"` | **Fixed now** (save) |
| Profile select / download all (ProfileSelect) | profile_select, profileMenuTools | View ids, adapter | `preview_clip_thumbnail` | **Fixed now** (save) |
| Comment media download | (comment menu) | DexKit, classes | `"Failed to ingest comments close signal"` | OTA |
| Share-link download (#236) | – (ShareProof) | In Instagram: classes + shortcode; in the app: link pattern | `/(?:p\|reel\|reels\|tv)/` | **Fixed now** |
| Save Instants (SaveInstants) | saveInstants, keepInstantHistory | Compose lambda class names | `QuickSnapMediaViewerScreenKt$…` | OTA |
| Upload Instants (UploadInstants) | uploadInstants | Class, view ids | `QuickSnapCameraViewModel`, `camera_view` | OTA |
| Max upload quality | maxUploadQuality | DexKit | `"high_quality_media_upload"` | OTA |
| Media Center (MediaIndex) | mediaCenter | In the app: link building, CDN hosts | `instagram.com/p/…`, shortcode alphabet, `.cdninstagram.com` | **Not OTA** (links and avatars only) |

## Profile, follows, analyzer
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| Follows-you label (ProfileFollowsYou) | profileFollowsYouLabel | DexKit, classes | `"UserDetailFragment.onUserUpdated"`, `"followed_by"` | OTA |
| Profile menu tools (ProfileMenuTools) | profileMenuTools | Classes, DexKit, view ids | `ProfileActionBar`, `profile_action_bar` | OTA |
| Profile spoofer (ProfileSpoofer) | profileSpoofer, spoof* | DexKit, view ids, JSON | `profile_pic_url` | OTA |
| Profile declutter (HideProfileHighlights, …Song, …BioLinks, …Interests, …Banners) | hideProfile* | View ids | `highlights_tray`, `banner_row` | OTA |
| Saved on profile (SavedOnProfile) | savedOnProfile | Classes, DexKit, view id | `SavedUrlHandlerActivity` | OTA |
| Lock saved collections (LockSavedCollections) | lockSavedCollections | Fragment args, view ids | `"SaveFragment.ARGUMENT_SAVED_"` | OTA |
| Fancy bio font (FancyBioFont) | fancyBioFont | View ids | `bio` | OTA |
| Confirm follows (ConfirmFollows) | confirmFollows | DexKit, class, view id | `"follow_unknown","last_follow_status"` | OTA |
| Follow list export / followers history (FollowListExport, FollowersHistory) | followListExport, followersHistory | DexKit | FollowListFragment anchors | OTA |
| Follower toast (FollowerToast) | showFollowerToast | URL, JSON | `/api/v1/friendships/show/` | OTA |
| Own analyzer (OwnAnalyzer) | ownAnalyzer* | View ids; JSON parsed in Instagram | `right_action_bar_buttons` | OTA |
| Profile analyzer (ProfileAnalyzer) | profileAnalyzer | View ids, URL | `row_profile_header_followers_container` | OTA |
| Disable discover people (DisableDiscoverPeople) | disableDiscoverPeople | URL path | `/discover/ayml/` | OTA |

## UI, themes, glass, edge to edge, menus
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| In-Instagram settings menu and entry points | showFeatureToasts | Classes, view ids, DexKit | `InstagramMainActivity`, `search_tab` long press, `"BottomSheetConstants"` | OTA |
| Custom theme (CustomTheme) | customThemeEnabled, theme* | Framework hooks + Instagram colour names | `TypedArray.getColor`, `igds_color_*` | OTA |
| Glass tab bar (GlassTabBar) | glassTabBar, liquidGlass | DexKit, classes, view ids | `"MainTabUtil.applyTabBarStyle"`, `tab_bar` | OTA |
| Edge to edge (EdgeToEdge) | edgeToEdge | View ids | `layout_container_main*`, `reel_viewer_root` | OTA |
| Custom font / emoji (CustomFont, CustomEmoji) | customFont*, customEmoji* | Framework, DexKit | `Typeface.createFromAsset`, `"EmojiCompat.MetadataRepo.create"` | OTA |
| Free app icons (FreeAppIcons) | freeAppIcons | Class, drawable/alias names | `aura_*_icon` | OTA |
| Distraction-free tabs, tab order, focus schedule | hideTab*, hideInstants, hidePlusUpsells, navTabOrder, focusSchedule | View ids | `feed_tab`, `clips_tab` | OTA |
| Startup tab (StartupTab) | startupTab | Classes, intent extras | `"MainActivityAccountHelper.STARTUP_TAB"` | OTA |
| Back leaves Home (BackLeavesHome) | backLeavesHome | Class, view id | `bottom_sheet_container_view` | OTA |
| Header buttons (HideDmBlend, HideThreadsButton) | hideDmBlend, hideThreadsButton | View ids | `right_action_bar_buttons` | OTA |
| Hide notes tray (HideNotesTray) | hideNotesTray | DexKit | `"NotesTrayAdapter"` | OTA |
| Share sheet cleanup (HideShareCreateGroup) | hideShareCreateGroup | View ids | `direct_private_share_create_group_*` | OTA |
| Hide explore grid / search suggestions (HideExploreGrid, HideSearchSuggestions) | hideExploreGrid, hideSearchSuggestions | URL paths | `/fbsearch/*` | OTA |
| Menu icons (helper) | – | Instagram drawable names | `instagram_*_pano_outline_24` | OTA |

## Dev options, privacy, network, system
| Feature (status key) | Pref key(s) | Finds Instagram code by | Anchors (short) | Verdict |
|---|---|---|---|---|
| Dev options (DevOptions) | isDevEnabled | DexKit, class, MobileConfig ids | `"is_employee"`, `MobileConfigUnsafeContext` | OTA |
| MobileConfig overrides: import, export, restore default | – | Instagram file path, bundled asset | `files/mobileconfig/mc_overrides.json`, `default_mc_overrides.json` | **Fixed now** (restore from the app) |
| Remove build-expired popup (RemoveBuildExpiredPopup) | removeBuildExpiredPopup | Framework + DexKit | `ModalActivity` (`dogfooding_lockout`), `"com.instagram.release.lockout.expired_build"`, `"lockout_active"`, `"snooze_expiration_lockout_manager"` | OTA |
| Analytics blocking | isAnalyticsBlocked | Hosts, URL paths | `graph.instagram.com`, `/logging_client_events` | OTA |
| Disable tracking links / share domain (DisableTrackingLinks) | disableTrackingLinks, customShareDomain | Framework hooks, URL pattern | `ClipboardManager.setPrimaryClip` | OTA |
| Explore without personalization (ExploreNoPersonalization) | exploreNoPersonalization | DexKit | `"is_nonpersonalized_explore"` | OTA |
| Disable comments | disableComments | URL paths | – | OTA |
| Stop wakeups (heartbeat, upload alarm, prefetch) | stopBackgroundHeartbeat, stopUploadAlarm, stopBackgroundPrefetch | Framework + Instagram action names | `com.instagram.warm_heartbeat` | OTA |
| Group / mute notifications | groupNotifications, mutedNotificationChannels | Framework only | `NotificationManager.notify` | Framework |
| Fix notification registration | fixNotificationRegistration | Framework only | `PendingIntent.getBroadcast` | Framework |
| Unlimited accounts | unlimitedAccounts | DexKit | `"account_switcher_max_limit_reached"` | OTA |
| Airplane mode | airplaneMode | Classes, methods | `RealtimeClientManager.startMqttClient` | OTA |
| Hide onboarding prompts | hideOnboardingPrompts | DexKit, Bloks ids | `"BKDataFetcher.fetch"` | OTA |
| Location spoof (SpoofLocation) | spoofLocation, spoofLat, spoofLng | Framework only | `Location` getters, `LocationManager` | Framework |
| Device spoof (SpoofDevice) | spoofDevice | Framework + MobileConfig overrides | `Build` fields, HDR MC ids | OTA |
| Open links externally (OpenLinksExternally) | openLinksExternally | Framework, class prefixes | `com.instagram.inappbrowser.` | OTA |
| No-root browser fix | – | Class | `AppHostedWebViewProviderInstaller.installLazy` | OTA |
| Clone resources | – | Framework only | `Resources.getIdentifier` | Framework |
| Terminated executor guard | – | Framework only | `ThreadPoolExecutor.AbortPolicy` | Framework |

## Fixed in this sweep
- **Downloads, chat export and comment export no longer depend on the installed app's checks.** The app checks every
  request with its own copy of the rules: request fields, Meta media hosts, file types, sizes. An app older than an
  update could refuse what the update sends, and the download failed. Now a refused request ("Companion request
  failed") is saved by Instagram itself, with the update's code, like an app that can't be reached already was.
  "Denied" (the caller check) still never falls back. Chat and comment export gained the same fallback.
- **The share target passes on any Instagram link.** The app only took `/p/`, `/reel/`, `/reels/` and `/tv/` links.
  Now it passes any link on instagram.com or instagr.am, and `ShareLinkDownloadHook` in Instagram decides whether it holds
  media (as before, "not found" when it doesn't). New link shapes such as `/share/…` can then be handled by an update.
- **The app's "restore default config" restores Instagram's copy.** It used to send the MobileConfig ids bundled
  with the installed app. Now it also asks Instagram (`restore_default`) to restore the defaults of the code running
  there, which may be an update. Older module code ignores the flag and uses the ids sent along, as before.
- **DexKit's native library comes from the update.** An update loaded `libdexkit.so` from the installed app, so an
  update that moves to a newer DexKit would have paired new Java code with an old library and lost every
  DexKit-based feature at once. `Boot.startUpdate` now extracts the library from the update APK, the way no-root
  installs already do; the installed app's copy is only a last resort. Update files carry `lib/*/libdexkit.so`
  (checked in `ota-1.apk`), and the update tool must keep it there.
- Not about OTA, found by the gate: since the feed parity commit, Caption copy, Copy comment and Post download lost
  their hook status whenever their new extra switches (select text, GIF names, the download options) were all off,
  so the load toast and the gate didn't see them. `FeatureManager` keeps a status on while any of its switches is.

## Still not updatable, and why
These stay in the installed app or in the patched Instagram. Changing them needs an app release or a re-patch.
- **Media Center links and avatars** (`mediacenter/MediaName`, `MediaIndex.pictureLink`). The app turns saved file
  names into Instagram links and filters avatar hosts. If Instagram changes its link shapes or picture hosts, "open in
  Instagram" and avatars break, but saved files don't. A fix means the Instagram side sends the finished link with each
  download (`MediaIndex.note`), which the provider must learn to store. That takes an app release anyway, so it waits
  for the next version.
- **Downloads the app has already accepted.** After the app takes a request, its own engine follows redirects (Meta
  hosts only) and reads DASH manifests (static, one period). A new CDN host on a redirect or a new manifest shape fails
  there, with the app's notification, and is not retried in Instagram. An update can work around it by saving in
  Instagram (`SelectedMediaDownloads` already can).
- **Companion pickers built from compiled lists:** the tab order and startup tab choices, the device-spoof list, and
  the restart notes and greyed-out rows. The same pickers in the in-Instagram menu come from the update. docs/OTA.md
  already lists the companion's own screens as a limit.
- **Supported Instagram packages.** The package list (`CommonUtils.SUPPORTED_PACKAGES`), the framework scope
  (`META-INF/xposed/scope.list`) and the manifest queries are read from the installed app.
- **The loader contract.** It runs only in Instagram's main process, starts at `onPackageReady`, and has
  `HostBridge` with `LOADER = 1`. A new framework capability (static initializer hooks, remote files, other processes,
  an earlier start) needs a release that raises `LOADER`.
- **No-root installs: the loader is the module copy embedded at patch time.** Updates load fine, but that copy's
  `OTA_KEY`, `LOADER`, `Ota` code and LSPatch's own `liblspatch.so`/`loader.dex` only change by patching again. A patch
  made before updates existed never gets them.
- **The patcher** (Meta's signing certificates, split layout, LSPatch version) runs only in the app.
- **Legacy Xposed API frameworks** get no hooks at all since 1.0.0, so no updates either.

## Notes for update authors
- Don't bump DexKit in an update meant for apps from before this sweep. Their updates are fine, but older updates
  still load the installed library.
- `DeviceSpoofHook.syncOverrides` writes its MobileConfig overrides once, behind a marker. An update that changes
  `HDR_OVERRIDES` must also change the marker, or users who already have it on keep the old set.
- `JumpToFirstMessageHook` keeps one obfuscated fallback (`X.01sw.A00`) that only fits one build. Give it a newer
  lookup beside it, never instead of it.

## How this was checked
Every install call in `Xposed/Module.java`, the tables in `utils/feature` and the companion's manifest were read by
area. The hook-verify gate ran before and after against Instagram 447, 451, 452, 455 and 459. 457 and 458 have no
baseline because their APKs are gone.

| Gate | 447 | 451 | 452 | 455 | 459 | Result |
|---|---|---|---|---|---|---|
| Before (51bf96fc) | 119 | 122 | 121 | 121 | 122 | failed: CaptionCopy, CopyComment, PostDownload lost on every version (status bug, hooks fine) |
| After (289cb1b2) | 122 | 125 | 124 | 124 | 125 | passed: no baseline feature lost |

Numbers are the features reported HOOKED. The install steps themselves (OK, PARTIAL, FAIL, NO-HOOK, ERROR) are
identical before and after on every version.
