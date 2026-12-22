package ps.reso.instaeclipse.mods.ui;

import static ps.reso.instaeclipse.mods.ghost.ui.GhostEmojiManager.addGhostEmojiNextToInbox;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;


import java.util.List;
import java.util.Map;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.mods.devops.config.ConfigManager;
import ps.reso.instaeclipse.mods.ui.utils.BottomSheetHookUtil;
import ps.reso.instaeclipse.mods.ui.utils.LifecycleHookUtil;
import ps.reso.instaeclipse.mods.ui.utils.VibrationUtil;
import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.dialog.DialogUtils;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.ghost.GhostModeUtils;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.toast.CustomToast;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class UIHookManager {

    private static final String INSTAGRAM_MAIN_ACTIVITY = "com.instagram.mainactivity.InstagramMainActivity";

    @SuppressLint("StaticFieldLeak")
    private static Activity currentActivity;
    private static java.lang.ref.WeakReference<Activity> lastResumedActivity = new java.lang.ref.WeakReference<>(null);
    /** Set once installLifecycleHooks has run (attach-time early call, then the sweep's
     *  mainActivity call is a no-op for this half). */
    private static volatile boolean lifecycleInstalled;
    public static Activity getCurrentActivity() {
        return currentActivity;
    }

    /** Every Instagram activity coming to the front (reels and posts opened from a profile run in
     *  their own activities), so dialogs open on the screen the user is looking at. */
    public static void noteResumed(Activity a) {
        lastResumedActivity = new java.lang.ref.WeakReference<>(a);
        // Glass sheets and pop-up menus in every Instagram activity, not only the main and modal
        // ones setupHooks() runs for (both calls are cheap and repeat-safe).
        try {
            ps.reso.instaeclipse.mods.ui.GlassSheetHook.watchActivity(a);
            ps.reso.instaeclipse.mods.ui.GlassMenuHook.watchActivity(a);
        } catch (Throwable ignored) {}
    }

    public static Activity getLastResumedActivity() {
        Activity a = lastResumedActivity.get();
        if (a != null && !a.isFinishing() && !a.isDestroyed()) return a;
        return currentActivity;
    }

    /** Activity to show our dialogs on: the one {@code ctx} belongs to (posts, stories and
     *  highlights opened from a profile run in their own activity above the main one), else the
     *  main activity, else {@code ctx} itself. */
    public static android.content.Context dialogHost(android.content.Context ctx) {
        android.content.Context c = ctx;
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof Activity a) {
                if (!a.isFinishing() && !a.isDestroyed()) return a;
                break;
            }
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        Activity main = currentActivity;
        return main != null && !main.isFinishing() && !main.isDestroyed() ? main : ctx;
    }

    /**
     * Activities that already have a pending OnGlobalLayoutListener registered.
     * Used only to prevent duplicate listener registrations when the search view
     * is not yet visible at setup time.
     */
    private static final java.util.WeakHashMap<Activity, Boolean> sGlobalListenerPending =
            new java.util.WeakHashMap<>();
    /**
     * Tracks whether the GlobalLayoutListener path has completed for an activity,
     * so we don't keep registering new listeners on every resume after search is found.
     */
    private static final java.util.WeakHashMap<Activity, Boolean> sSearchWiringDone =
            new java.util.WeakHashMap<>();

    // Resource IDs are constant for a given IG install - cache them statically.
    private static volatile int sSearchTabId = 0;
    private static volatile int sActionBarEndId = 0;
    private static volatile int sInboxButtonId = 0;
    private static volatile int sDirectTabId = 0;

    @SuppressLint("DiscouragedApi")
    private static void ensureIdsCached(Activity activity) {
        if (sSearchTabId != 0 && sActionBarEndId != 0
                && sInboxButtonId != 0 && sDirectTabId != 0) return;
        String pkg = activity.getPackageName();
        android.content.res.Resources res = activity.getResources();
        if (sSearchTabId == 0)
            sSearchTabId = res.getIdentifier("search_tab", "id", pkg);
        if (sActionBarEndId == 0)
            sActionBarEndId = res.getIdentifier("action_bar_end_action_buttons", "id", pkg);
        if (sInboxButtonId == 0)
            sInboxButtonId = res.getIdentifier("action_bar_inbox_button", "id", pkg);
        if (sDirectTabId == 0)
            sDirectTabId = res.getIdentifier("direct_tab", "id", pkg);
    }

    public static void setupHooks(Activity activity) {
        // Ghost emoji visibility must update on every resume (reflects current ghost state).
        addGhostEmojiNextToInbox(activity, GhostModeUtils.isGhostModeActive());

        // Auto-clear IG cache if it has grown past the configured size (throttled internally).
        ps.reso.instaeclipse.utils.core.CacheAutoClear.maybeClear(activity);

        // Lock DMs: arm the inbox passcode watcher on the main activity (its onCreate is
        // obfuscated, so a direct hook fails - this runs from the module's resolved main hook).
        ps.reso.instaeclipse.mods.ui.LockDirectMessagesHook.watchActivity(activity);

        // Remove Meta AI: collapse the "About this reel" Content Deep Dive section (AI summary +
        // "Ask Meta AI…" composer) inside the reel/post action sheet. It is a Litho-rendered
        // section not reachable via the option/builder hooks, so we strip it at the view level.
        ps.reso.instaeclipse.mods.ui.RemoveMetaAIHook.watchActionSheet(activity);

        // Distraction Free: collapse the story tray / Reels tab at the view level (the network drop
        // alone leaves IG's cached stories/reels visible on IG 447.0.0.39+).
        ps.reso.instaeclipse.mods.ui.DistractionFreeUIHook.watchActivity(activity);

        // Fancy bio fonts: the bio's "Change font" button opens the module's font picker.
        ps.reso.instaeclipse.mods.ui.FancyBioFontHook.watchActivity(activity);
        ps.reso.instaeclipse.mods.extras.ReelsLimiter.watchActivity(activity);
        ps.reso.instaeclipse.mods.media.HistoryCapture.watchActivity(activity);

        // Hold Reels for quality: the Reels tab's hold opens the playback quality choice.
        ps.reso.instaeclipse.mods.media.ReelsQualityHold.watchActivity(activity);

        // Story tray size: re-apply scaling on every resume (was never wired - dead path).
        ps.reso.instaeclipse.mods.ui.StoryTrayHook.watchActivity(activity);

        // Glass navigation bar: draw Instagram's floating tab bar as blurred glass.
        ps.reso.instaeclipse.mods.ui.GlassTabBarHook.watchActivity(activity);
        // Glass sheets: comments, share and the menus that slide up.
        ps.reso.instaeclipse.mods.ui.GlassSheetHook.watchActivity(activity);
        // Glass top bar: Home's feed scrolls under a glass logo row.
        ps.reso.instaeclipse.mods.ui.GlassTopBarHook.watchActivity(activity);
        // Glass chats: DM header with round glass buttons, glass message bar.
        ps.reso.instaeclipse.mods.ui.GlassChatHook.watchActivity(activity);
        // Living chat background: slow colours behind DMs that react when you send.
        ps.reso.instaeclipse.mods.extras.ChatBackdropHook.watchActivity(activity);
        // Glass Reels buttons: round glass drops behind the Reels side buttons.
        ps.reso.instaeclipse.mods.ui.GlassReelsButtonsHook.watchActivity(activity);
        // Glass story reply bar: the reply pill and buttons under a story.
        ps.reso.instaeclipse.mods.ui.GlassStoryBarHook.watchActivity(activity);
        // Glass pop-up menus: small menus that open next to a button.
        ps.reso.instaeclipse.mods.ui.GlassMenuHook.watchActivity(activity);

        // Edge to edge: pages run behind the status bar and the navigation bar.
        ps.reso.instaeclipse.mods.ui.EdgeToEdgeHook.watchActivity(activity);

        // Cache resource IDs once per IG install (string table lookup is non-trivial).
        ensureIdsCached(activity);

        // Always re-apply the search long-press listener. Instagram may overwrite it after
        // a config change (e.g. when InstaEclipse settings are toggled), so we cannot skip
        // this on resume - we just avoid the expensive getIdentifier() call via the cache.
        boolean anySearchFound = false;
        if (sSearchTabId != 0) {
            View v = activity.findViewById(sSearchTabId);
            if (v != null) { processSearchView(activity, v, "search_tab"); anySearchFound = true; }
        }
        if (!anySearchFound && sActionBarEndId != 0) {
            View v = activity.findViewById(sActionBarEndId);
            if (v != null) { processSearchView(activity, v, "action_bar_end_action_buttons"); anySearchFound = true; }
        }

        // Register at most ONE GlobalLayoutListener per activity to retry search wiring
        // when the view isn't inflated yet. Skip if we already found search, if a listener
        // is already pending, or if the listener already completed successfully.
        if (!anySearchFound
                && !Boolean.TRUE.equals(sGlobalListenerPending.get(activity))
                && !Boolean.TRUE.equals(sSearchWiringDone.get(activity))) {
            sGlobalListenerPending.put(activity, true);
            final View decorView = activity.getWindow().getDecorView();
            decorView.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    boolean found = false;
                    if (sSearchTabId != 0) {
                        View lateView = activity.findViewById(sSearchTabId);
                        if (lateView != null) { processSearchView(activity, lateView, "search_tab"); found = true; }
                    }
                    if (!found && sActionBarEndId != 0) {
                        View lateView = activity.findViewById(sActionBarEndId);
                        if (lateView != null) { processSearchView(activity, lateView, "action_bar_end_action_buttons"); found = true; }
                    }
                    if (found) {
                        decorView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        sGlobalListenerPending.remove(activity);
                        sSearchWiringDone.put(activity, true);
                    }
                }
            });
        }

    }

    /** Sweep-time entry: the lifecycle half is normally already installed from
     *  Application.attach (guarded no-op here); the DexKit bottom-sheet half runs now. */
    public void mainActivity(ClassLoader classLoader) {
        installLifecycleHooks(classLoader);
        installBottomSheetHook(Module.dexKitBridge);
    }

    /**
     * Hooks that must exist before Instagram's first activity is created. Reflection-only and
     * cheap: call this from {@code Application.attach}, so the settings entry works immediately
     * instead of after the background DexKit discovery sweep (minutes on a cold cache).
     */
    public void installLifecycleHooks(ClassLoader classLoader) {
        if (lifecycleInstalled) return;
        synchronized (UIHookManager.class) {
            if (lifecycleInstalled) return;
            lifecycleInstalled = true;
        }
        // Hook onCreate / onResume of Instagram Main.
        // IG 448+ no longer declares these overrides on InstagramMainActivity (they live in the
        // shared base com.instagram.base.activity.IgFragmentActivity, and the activity only has
        // obfuscated delegates like A1p(Bundle, X)). The old DexKit lookup (declaredClass +
        // "onCreate"/(Bundle)V, then a "public void() with >=20 opcodes" guess for onResume) found
        // nothing there, so setupHooks() - the settings entry, ghost emoji, Distraction-Free view
        // hooks, feature toast - never ran from the main activity. LifecycleHookUtil hooks the
        // class that actually declares the method and filters by instance, so it resolves on old
        // builds (declared override, same as before) and new ones alike.
        try {
            String where = LifecycleHookUtil.hookAfter(classLoader, INSTAGRAM_MAIN_ACTIVITY, "onCreate",
                    (activity, param) -> onMainActivityCreated(activity), Bundle.class);
            ModuleLog.line("(InstaEclipse): ✅ main onCreate hooked via " + where);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse): ❌ main onCreate hook failed: " + t);
        }

        try {
            String where = LifecycleHookUtil.hookAfter(classLoader, INSTAGRAM_MAIN_ACTIVITY, "onResume",
                    (activity, param) -> {
                        currentActivity = activity;
                        lastResumedActivity = new java.lang.ref.WeakReference<>(activity);
                        activity.runOnUiThread(() -> {
                            try {
                                ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.onResume(activity);
                                setupHooks(activity);
                            } catch (Exception e) {
                                ModuleLog.line("(InstaEclipse) UI Error: " + e);
                            }
                        });
                    });
            ModuleLog.line("(InstaEclipse): ✅ main onResume hooked via " + where);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse): ❌ main onResume hook failed: " + t);
        }

        try {
            LifecycleHookUtil.hookAfter(classLoader, INSTAGRAM_MAIN_ACTIVITY, "onDestroy",
                    (activity, param) -> {
                        // Static field: never keep a destroyed activity alive.
                        if (currentActivity == activity) currentActivity = null;
                    });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse): ❌ main onDestroy hook failed: " + t);
        }

        // The getBottomSheetNavigator DexKit lookup stays out of this early path: a cold
        // query here would scan the dex on the attach thread. installBottomSheetHook runs
        // it from the background sweep (see mainActivity).


        // Hook View.performLongClick - inbox long-press override.
        // setOnLongClickListener is unreliable when Instagram has a parent-level touch
        // interceptor or a custom view that overrides long-press dispatch. Hooking
        // performLongClick() fires BEFORE any listener/interceptor chain and lets us
        // fully own the event by returning true via setResult.
        // This only fires when the user actually long-presses something - not a hot path.
        try {
            XposedHelpers.findAndHookMethod(View.class, "performLongClick", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (sInboxButtonId == 0 && sDirectTabId == 0) return;
                    View view = (View) param.thisObject;
                    int id = view.getId();
                    if (id != sInboxButtonId && id != sDirectTabId) return;
                    Activity activity = currentActivity;
                    if (activity == null) return;
                    GhostModeUtils.toggleSelectedGhostOptions(activity);
                    VibrationUtil.vibrate(activity);
                    param.setResult(true); // consume - skip Instagram's handler entirely
                }
            });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse): ❌ performLongClick hook failed: " + t);
        }

        // Hook onResume - Modal
        try {
            LifecycleHookUtil.hookAfter(classLoader, "com.instagram.modal.ModalActivity", "onResume",
                    (activity, param) -> {
                        lastResumedActivity = new java.lang.ref.WeakReference<>(activity);
                        activity.runOnUiThread(() -> {
                            try {
                                setupHooks(activity);
                            } catch (Exception e) {
                                ModuleLog.line("(InstaEclipse) modal UI error: " + e);
                            }
                        });
                    });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse): ⚠️ ModalActivity onResume hook failed: " + t);
        }
    }

    /**
     * DexKit lookup for InstagramMainActivity's bottom-sheet navigator. Deferred to the
     * background sweep: the first cold query scans Instagram's dex, and the sheet cannot be
     * opened until the user interacts anyway.
     */
    public void installBottomSheetHook(org.luckypray.dexkit.DexKitBridge bridge) {
        BottomSheetHookUtil.hookBottomSheetNavigator(bridge);
    }

    private static void onMainActivityCreated(Activity activity) {
        currentActivity = activity;

        // Use runOnUiThread to ensure we are touching the UI safely
        activity.runOnUiThread(() -> {
            try {
                // 1. Initialize Hooks
                setupHooks(activity);

                // 2. Delay UI injections slightly.
                // Instagram's Main is complex; the Inbox/UI might not be inflated immediately.
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    try {
                        // Add the Ghost Emoji next to Inbox
                        addGhostEmojiNextToInbox(activity, GhostModeUtils.isGhostModeActive());

                        // 3. Show Success Toast
                        if (FeatureFlags.showFeatureToasts && !CustomToast.toastShown) {
                            CustomToast.toastShown = true;

                            // Compact status banner; the full per-feature list is opt-in via Details.
                            java.util.LinkedHashMap<String, FeatureStatusTracker.HealthState> status =
                                    new java.util.LinkedHashMap<>(FeatureStatusTracker.getHealthStatus());
                            CustomToast.showFeatureSummary(activity,
                                    I18n.t(activity, R.string.ig_toast_features_loaded), status);
                        }
                    } catch (Exception innerE) {
                        ModuleLog.line("(InstaEclipse): UI Injection Error: " + innerE.getMessage());
                    }
                }, 1500); // 1.5s delay to let the UI settle

                // First start with the module: how to open its menu (once, never blocks).
                MenuHoldTip.maybeSchedule(activity);

            } catch (Exception e) {
                ModuleLog.line("(InstaEclipse): UI logic error in onCreate: " + e);
            }
        });
    }

    private static void applySearchHook(Activity activity, View v) {
        v.setOnLongClickListener(view -> {
            MenuHoldTip.markMenuOpened(activity);
            DialogUtils.showEclipseOptionsDialog(activity);
            VibrationUtil.vibrate(activity);
            return true;
        });
    }

    private static void processSearchView(Activity activity, View view, String id) {
        if (id.equals("action_bar_end_action_buttons") && view instanceof ViewGroup container) {
            for (int i = 0; i < container.getChildCount(); i++) {
                View child = container.getChildAt(i);
                CharSequence description = child.getContentDescription();
                if (description != null && description.toString().toLowerCase(java.util.Locale.ROOT).contains("search")) {
                    applySearchHook(activity, child);
                }
            }
        } else {
            applySearchHook(activity, view);
        }
    }

    /** Registers a broadcast receiver in the Instagram process to handle config imports. */
    public static void registerConfigImportReceiver(android.content.Context context) {
        ps.reso.instaeclipse.utils.ipc.CompanionReceiver receiver = new ps.reso.instaeclipse.utils.ipc.CompanionReceiver() {
            @Override
            protected void onCommand(android.content.Context ctx, Intent intent) {
                if (intent.getBooleanExtra(ConfigManager.EXTRA_RESTORE_DEFAULT, false) && ps.reso.instaeclipse.Xposed.Module.moduleSourceDir != null) {
                    // The defaults of the code running here, which may be an over-the-air update.
                    ConfigManager.restoreDefaultConfig(ctx, ps.reso.instaeclipse.Xposed.Module.moduleSourceDir);
                    return;
                }
                String json = intent.getStringExtra("json_content");
                try { ps.reso.instaeclipse.utils.ipc.BrokerPayload.validateConfig(json); }
                catch (IllegalArgumentException malformed) {
                    ModuleLog.line("(InstaEclipse | Config) Invalid or oversized configuration rejected");
                    return;
                }
                if (json != null && !json.isEmpty()) {
                    ConfigManager.importConfigFromJson(ctx, json);
                }
            }
        };
        ps.reso.instaeclipse.utils.core.IpcSecurity.registerCompanionOnlyReceiver(context, receiver,
                new IntentFilter("ps.reso.instaeclipse.ACTION_IMPORT_CONFIG"));
    }

    /** Shows the companion app's download toasts in Instagram, in the InstaEclipse style. */
    public static void registerToastRelayReceiver(android.content.Context context) {
        ps.reso.instaeclipse.utils.ipc.CompanionReceiver receiver = new ps.reso.instaeclipse.utils.ipc.CompanionReceiver() {
            @Override
            protected void onCommand(android.content.Context ctx, Intent intent) {
                String text = intent.getStringExtra(ps.reso.instaeclipse.utils.toast.IeToast.EXTRA_TEXT);
                if (text == null || text.isEmpty() || text.length() > 500) return;
                if (!ps.reso.instaeclipse.utils.toast.IeToast.inForeground()) return; // the companion shows its own
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx.getApplicationContext(), text,
                        intent.getBooleanExtra(ps.reso.instaeclipse.utils.toast.IeToast.EXTRA_LONG, false)
                                ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                if (isOrderedBroadcast()) setResultCode(1);
            }
        };
        try {
            ps.reso.instaeclipse.utils.core.IpcSecurity.registerCompanionOnlyReceiver(context, receiver,
                    new IntentFilter(ps.reso.instaeclipse.utils.toast.IeToast.ACTION_RELAY));
        } catch (Throwable e) {
            ModuleLog.line("(InstaEclipse | ToastRelay): ❌ " + e.getMessage());
        }
    }

    /** Registers a receiver in the Instagram process to restore settings from a backup JSON. */
    public static void registerSettingsRestoreReceiver(android.content.Context context) {
        ps.reso.instaeclipse.utils.ipc.CompanionReceiver receiver = new ps.reso.instaeclipse.utils.ipc.CompanionReceiver() {
            @Override
            protected void onCommand(android.content.Context ctx, Intent intent) {
                if (intent.getBooleanExtra(ConfigManager.EXTRA_RESTORE_DEFAULT, false) && ps.reso.instaeclipse.Xposed.Module.moduleSourceDir != null) {
                    // The defaults of the code running here, which may be an over-the-air update.
                    ConfigManager.restoreDefaultConfig(ctx, ps.reso.instaeclipse.Xposed.Module.moduleSourceDir);
                    return;
                }
                String json = intent.getStringExtra("json_content");
                try { ps.reso.instaeclipse.utils.ipc.BrokerPayload.validateConfig(json); }
                catch (IllegalArgumentException malformed) {
                    ModuleLog.line("(InstaEclipse | Config) Invalid or oversized configuration rejected");
                    return;
                }
                if (json == null || json.isEmpty()) return;
                new Thread(() -> {
                    try {
                        ps.reso.instaeclipse.utils.backup.SettingsBackupManager.fromJson(json);
                        SettingsManager.saveAllFlags();
                        ps.reso.instaeclipse.utils.feature.FeatureManager.refreshFeatureStatus();
                        Handler mainHandler = new Handler(Looper.getMainLooper());
                        mainHandler.post(() -> ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx.getApplicationContext(),
                                I18n.t(ctx, R.string.ig_toast_settings_restored), Toast.LENGTH_SHORT).show());
                    } catch (Exception e) {
                        Handler mainHandler = new Handler(Looper.getMainLooper());
                        mainHandler.post(() -> ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx.getApplicationContext(),
                                I18n.t(ctx, R.string.ig_toast_restore_failed, e.getMessage()), Toast.LENGTH_LONG).show());
                    }
                }).start();
            }
        };
        try {
            ps.reso.instaeclipse.utils.core.IpcSecurity.registerCompanionOnlyReceiver(context, receiver,
                    new IntentFilter("ps.reso.instaeclipse.ACTION_RESTORE_SETTINGS"));
            } catch (Throwable e) {
            ModuleLog.line("(InstaEclipse | RestoreReceiver): ❌ " + e.getMessage());
        }
    }

}
