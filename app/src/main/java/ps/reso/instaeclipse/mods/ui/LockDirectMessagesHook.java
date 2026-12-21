package ps.reso.instaeclipse.mods.ui;

import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.PasscodeHasher;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Lock DMs (GitHub #182): gate the Direct inbox behind the module passcode. When the inbox becomes
 * visible and the session isn't unlocked yet, a full-screen overlay covers the content until the
 * correct passcode is entered. Locks the WHOLE inbox (not individual chats). The passcode is stored
 * as a SHA-256 hash (FeatureFlags.lockDirectPasscode). Gated on FeatureFlags.lockDirectMessages.
 *
 * Inbox is detected by the stable view id `direct_search_bar_container` (fallback
 * `direct_inbox_null_state`); the thread screen is excluded via `direct_thread_header`.
 */
public class LockDirectMessagesHook {

    private static final String OVERLAY_TAG = "ie_dm_lock";
    private static boolean unlockedThisSession = false;
    private static boolean appUnlockedThisSession = false;
    private static boolean appLockLifecycleRegistered = false;
    private static int appStartedActivities = 0;
    private static int searchBarId, nullStateId, threadHeaderId;
    private static long lastGateLog = 0;

    public void install(ClassLoader classLoader) {
        // ModalActivity (a thread/inbox opened full-screen) fires onResume. The DM inbox TAB lives
        // inside InstagramMainActivity, whose onCreate is obfuscated/inherited (a literal hook
        // fails) - so main is covered from UIHookManager.setupHooks via watchActivity() instead.
        XC_MethodHook start = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                watchActivity((Activity) param.thisObject);
            }
        };
        try {
            XposedHelpers.findAndHookMethod("com.instagram.modal.ModalActivity",
                    classLoader, "onResume", start);
        } catch (Throwable t) { ModuleLog.line("(InstaEclipse | LockDMs) ⚠️ modal onResume: " + t.getMessage()); }
        // Reflect status at startup (the gate only runs when the inbox opens, so mark it hooked
        // now when armed - otherwise the load toast shows a ❌ even though it works).
        FeatureStatusTracker.setHooked("LockDirectMessages");
        ModuleLog.line("(InstaEclipse | LockDMs) ✅ installed");
    }

    /** Entry point usable from any activity hook (e.g. UIHookManager.setupHooks for the main tab). */
    public static void watchActivity(final Activity a) {
        if (a == null) return;
        try { a.runOnUiThread(() -> watch(a)); } catch (Throwable ignored) {}
    }

    private static final java.util.Set<View> watchedDecors =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    @SuppressLint("DiscouragedApi")
    private static void ensureIds(Activity a) {
        if (searchBarId != 0 || nullStateId != 0) return;
        String pkg = a.getPackageName();
        android.content.res.Resources r = a.getResources();
        // The DM inbox (a tab in InstagramMainActivity) is identified by these ids (confirmed via
        // live view dump); the old direct_search_bar_container/null_state don't exist here.
        searchBarId    = r.getIdentifier("direct_inbox_action_bar", "id", pkg);
        nullStateId    = r.getIdentifier("inbox_refreshable_thread_list_recyclerview", "id", pkg);
        threadHeaderId = r.getIdentifier("direct_thread_header", "id", pkg);
        ModuleLog.probe("(InstaEclipse | LockDMs | PROBE) ids searchBar=" + searchBarId + " nullState=" + nullStateId
                + " threadHeader=" + threadHeaderId);
    }

    private static void watch(final Activity a) {
        try {
            registerAppLockLifecycle(a);
            // Whole-app lock (#182 extension): gate the entire app the moment any screen shows while
            // locked - takes priority over the DM-only gate. Same passcode as Lock DMs.
            if (FeatureFlags.lockWholeApp && !appUnlockedThisSession
                    && FeatureFlags.lockDirectPasscode != null && !FeatureFlags.lockDirectPasscode.isEmpty()) {
                showOverlay(a, true);
            }
            ensureIds(a);
            ModuleLog.probe("(InstaEclipse | LockDMs | PROBE) armed flag=" + FeatureFlags.lockDirectMessages
                    + " passLen=" + (FeatureFlags.lockDirectPasscode == null ? -1 : FeatureFlags.lockDirectPasscode.length())
                    + " unlocked=" + unlockedThisSession);
            final View decor = a.getWindow().getDecorView();
            if (!watchedDecors.add(decor)) { gateIfInbox(a); return; } // already watching this window
            // Persistent listener: the inbox tab appears/disappears without an activity resume, so
            // we re-check on every layout while the feature is armed.
            decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                if (!FeatureFlags.lockDirectMessages
                        || FeatureFlags.lockDirectPasscode == null || FeatureFlags.lockDirectPasscode.isEmpty()) return;
                // "Always ask": once unlocked, re-lock as soon as the inbox is no longer on screen,
                // so returning to DMs prompts again (without needing to close Instagram).
                if (unlockedThisSession) {
                    if (FeatureFlags.lockDirectAlways && !isInbox(a)) unlockedThisSession = false;
                    return;
                }
                gateIfInbox(a);
            });
            gateIfInbox(a);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | LockDMs) ⚠️ watch: " + t.getMessage());
        }
    }

    /**
     * Whole-app lock lifecycle: re-lock whenever the app returns from the background, and gate any
     * screen that resumes while locked. Registered once per process. Uses the same passcode as DMs.
     */
    private static void registerAppLockLifecycle(Activity a) {
        if (appLockLifecycleRegistered) return;
        try {
            android.app.Application app = a.getApplication();
            if (app == null) return;
            app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityResumed(Activity act) {
                    if (!FeatureFlags.lockWholeApp || appUnlockedThisSession) return;
                    if (FeatureFlags.lockDirectPasscode == null || FeatureFlags.lockDirectPasscode.isEmpty()) return;
                    try {
                        act.runOnUiThread(() -> showOverlay(act, true));
                    } catch (Throwable t) {
                        // The app stays usable without the lock screen: say so instead of failing open silently.
                        ModuleLog.line("(InstaEclipse | AppLock) ❌ lock screen not shown on " + act.getClass().getName() + ": " + t);
                    }
                }
                @Override public void onActivityStarted(Activity act) { appStartedActivities++; }
                @Override public void onActivityStopped(Activity act) {
                    appStartedActivities--;
                    if (appStartedActivities <= 0) { appStartedActivities = 0; appUnlockedThisSession = false; }
                }
                @Override public void onActivityCreated(Activity act, android.os.Bundle b) {}
                @Override public void onActivityPaused(Activity act) {}
                @Override public void onActivitySaveInstanceState(Activity act, android.os.Bundle b) {}
                @Override public void onActivityDestroyed(Activity act) {}
            });
            appLockLifecycleRegistered = true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | AppLock) ❌ whole-app lock not registered: " + t);
            FeatureStatusTracker.setBroken("LockWholeApp");
        }
    }

    /** True when the DM inbox is on screen (and not a thread). */
    private static boolean isInbox(Activity a) {
        if (threadHeaderId != 0 && a.findViewById(threadHeaderId) != null) return false;
        return (searchBarId != 0 && a.findViewById(searchBarId) != null)
                || (nullStateId != 0 && a.findViewById(nullStateId) != null);
    }

    /** If the DM inbox is on screen (and not a thread), show the passcode overlay. Returns true if
     *  the inbox was detected (so the layout listener can detach). */
    private static boolean gateIfInbox(Activity a) {
        if (!FeatureFlags.lockDirectMessages || unlockedThisSession
                || FeatureFlags.lockDirectPasscode == null || FeatureFlags.lockDirectPasscode.isEmpty()) return false;
        boolean onThread = threadHeaderId != 0 && a.findViewById(threadHeaderId) != null;
        if (onThread) return false;
        boolean sb = searchBarId != 0 && a.findViewById(searchBarId) != null;
        boolean ns = nullStateId != 0 && a.findViewById(nullStateId) != null;
        boolean onInbox = sb || ns;
        long now = System.currentTimeMillis();
        if (now - lastGateLog > 1500) {
            lastGateLog = now;
            ModuleLog.probe("(InstaEclipse | LockDMs | PROBE) gate act=" + a.getClass().getSimpleName()
                    + " onThread=" + onThread + " searchBar=" + sb + " nullState=" + ns);
        }
        if (!onInbox) return false;
        showOverlay(a);
        return true;
    }

    private static void showOverlay(Activity a) { showOverlay(a, false); }

    /**
     * @param wholeApp when true this gates the entire app (title + which session flag it clears);
     *                 when false it gates just the DM inbox.
     */
    private static void showOverlay(Activity a, boolean wholeApp) {
        final ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null || content.findViewWithTag(OVERLAY_TAG) != null) return;

        // Let the window resize when the keyboard shows so the centered card floats ABOVE it
        // (previously the Unlock button was hidden behind the keyboard).
        try {
            a.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        } catch (Throwable ignored) {}

        boolean dark = (a.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int scrimColor = dark ? 0xFA12171C : 0xFAFFF8F8;
        int cardColor = dark ? 0xFF1C2126 : 0xFFFFFFFF;
        int fieldColor = dark ? 0xFF2A3036 : 0xFFF6E4E6;
        int borderColor = dark ? 0x33FFFFFF : 0x1F000000;
        int textColor = dark ? 0xFFF5F5F5 : 0xFF111111;
        int subColor = dark ? 0xFFB4BAC0 : 0xFF524345;
        int accent = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFFFB1C2 : 0xFF9A3D58);
        int iconAccent = ps.reso.instaeclipse.utils.ui.Contrast.ratio(accent, cardColor) >= 3.0
                ? accent : (dark ? 0xFFFFB1C2 : 0xFF9A3D58);
        int onAccent = ps.reso.instaeclipse.utils.ui.Contrast.on(accent);
        int errColor = dark ? 0xFFFF6B60 : 0xFFBA1A1A;

        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
        FrameLayout overlay = new FrameLayout(a);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(overlay);
        overlay.setTag(OVERLAY_TAG);
        overlay.setClickable(true);
        overlay.setBackgroundColor(scrimColor);
        overlay.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        overlay.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout()
                                | android.view.WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        // Scrollable so the card is always reachable even on short screens with the keyboard up.
        android.widget.ScrollView scroller = new android.widget.ScrollView(a);
        FrameLayout.LayoutParams svLp = new FrameLayout.LayoutParams(-1, -1);
        scroller.setLayoutParams(svLp);
        scroller.setFillViewport(true);

        // Responsive 1.0 rounded card holding the prompt.
        LinearLayout col = new LinearLayout(a);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(col);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(a, 24);
        col.setPadding(pad, dp(a, 28), pad, dp(a, 24));
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable();
            cardBg.setColor(cardColor);
            cardBg.setCornerRadius(dp(a, 28));
            cardBg.setStroke(Math.max(1, dp(a, 1)), borderColor);
            col.setBackground(cardBg);
        });
        int cardW = Math.min(dp(a, 340), Math.round(a.getResources().getDisplayMetrics().widthPixels * 0.88f));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(cardW, -2);
        clp.gravity = Gravity.CENTER;
        clp.topMargin = dp(a, 24);
        clp.bottomMargin = dp(a, 24);
        col.setLayoutParams(clp);

        // Lock vector badge in a soft tonal circle.
        android.widget.ImageView lockBadge = new android.widget.ImageView(a);
        android.graphics.drawable.Drawable lockIcon = I18n.drawable(a, R.drawable.m3_lock);
        if (lockIcon != null) {
            lockBadge.setImageDrawable(lockIcon);
            lockBadge.setImageTintList(android.content.res.ColorStateList.valueOf(iconAccent));
        }
        lockBadge.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        lockBadge.setPadding(dp(a, 14), dp(a, 14), dp(a, 14), dp(a, 14));
        android.graphics.drawable.GradientDrawable badgeBg = new android.graphics.drawable.GradientDrawable();
        badgeBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        badgeBg.setColor((iconAccent & 0x00FFFFFF) | (dark ? 0x26000000 : 0x1A000000));
        lockBadge.setBackground(badgeBg);
        lockBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lockLp = new LinearLayout.LayoutParams(dp(a, 56), dp(a, 56));
        lockLp.bottomMargin = dp(a, 14);
        lockBadge.setLayoutParams(lockLp);

        TextView title = new TextView(a);
        title.setText(I18n.t(a, wholeApp ? R.string.ig_lock_title_app : R.string.ig_lock_title_dm));
        title.setTextColor(textColor);
        title.setTextSize(18);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(a, 18));

        final EditText code = new EditText(a);
        code.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        code.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        code.setSingleLine(true);
        code.setHint(I18n.t(a, R.string.ig_lock_passcode_hint));
        code.setTextColor(textColor);
        code.setHintTextColor(subColor);
        code.setGravity(Gravity.CENTER);
        code.setTextSize(20);
        code.setLetterSpacing(0.15f);
        code.setMinHeight(dp(a, 48));
        code.setMinEms(6);
        code.setMinWidth(0);
        code.setMinimumWidth(0);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            android.graphics.drawable.GradientDrawable inBg = new android.graphics.drawable.GradientDrawable();
            inBg.setColor(fieldColor);
            inBg.setCornerRadius(dp(a, 14));
            inBg.setStroke(Math.max(1, dp(a, 1)), borderColor);
            code.setBackground(inBg);
        });
        int ip = dp(a, 14);
        code.setPadding(ip, dp(a, 12), ip, dp(a, 12));
        LinearLayout.LayoutParams codeLp = new LinearLayout.LayoutParams(-2, -2);
        codeLp.gravity = Gravity.CENTER_HORIZONTAL;
        code.setLayoutParams(codeLp);

        final TextView error = new TextView(a);
        error.setTextColor(errColor);
        error.setTextSize(13);
        error.setGravity(Gravity.CENTER);
        error.setPadding(0, dp(a, 8), 0, 0);
        error.setVisibility(View.GONE);

        Button unlock = new Button(a);
        unlock.setText(I18n.t(a, R.string.ig_lock_unlock));
        unlock.setAllCaps(false);
        unlock.setTextColor(onAccent);
        unlock.setTextSize(15);
        unlock.setTypeface(null, android.graphics.Typeface.BOLD);
        unlock.setMinHeight(dp(a, 48));
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            android.graphics.drawable.GradientDrawable btnBg = new android.graphics.drawable.GradientDrawable();
            btnBg.setColor(accent);
            btnBg.setCornerRadius(dp(a, 24));
            unlock.setBackground(btnBg);
        });
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-1, -2);
        btnLp.topMargin = dp(a, 18);
        unlock.setLayoutParams(btnLp);

        final Runnable attempt = () -> {
            if (checkPass(code.getText().toString())) {
                if (wholeApp) appUnlockedThisSession = true; else unlockedThisSession = true;
                hideKeyboard(a, code);
                content.removeView(overlay);
            } else {
                code.setText("");
                error.setText(failureText(a));
                error.setVisibility(View.VISIBLE);
            }
        };
        unlock.setOnClickListener(v -> attempt.run());
        // Keyboard "Done" also submits - so the unlock never depends on a button the keyboard hides.
        code.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { attempt.run(); return true; }
            return false;
        });

        col.addView(lockBadge);
        col.addView(title);
        col.addView(code);
        col.addView(error);
        col.addView(unlock);
        // Wrapper fills the viewport (via fillViewport) and centers the card - so the card itself
        // stays at its content height instead of the ScrollView stretching it to full screen.
        FrameLayout inner = new FrameLayout(a);
        inner.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        inner.addView(col);
        scroller.addView(inner);
        overlay.addView(scroller);
        content.addView(overlay);
        overlay.requestApplyInsets();
        FeatureStatusTracker.setHooked(wholeApp ? "LockWholeApp" : "LockDirectMessages");

        // Biometric unlock: if the device has an enrolled fingerprint/face and the user hasn't
        // disabled it, prompt automatically. Success unlocks exactly like a correct passcode; the
        // passcode field stays as the fallback (the prompt's negative button just dismisses it).
        if (FeatureFlags.lockUseFingerprint && canAuthenticate(a)) {
            promptBiometric(a, () -> {
                if (wholeApp) appUnlockedThisSession = true; else unlockedThisSession = true;
                hideKeyboard(a, code);
                try { content.removeView(overlay); } catch (Throwable ignored) {}
            });
        }
        });
    }

    /** True when the device has biometric hardware with something enrolled. */
    @android.annotation.SuppressLint("MissingPermission") // runs in Instagram, which holds USE_BIOMETRIC
    static boolean canAuthenticate(Activity a) {
        try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false;
            android.hardware.biometrics.BiometricManager bm =
                    (android.hardware.biometrics.BiometricManager) a.getSystemService(Activity.BIOMETRIC_SERVICE);
            if (bm == null) return false;
            int res;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                // No-arg canAuthenticate() is deprecated on R+ and can misreport; pass authenticators.
                res = bm.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK);
            } else {
                res = bm.canAuthenticate();
            }
            return res == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shows the system biometric prompt; runs onSuccess on the UI thread when auth succeeds. */
    @android.annotation.SuppressLint("MissingPermission") // runs in Instagram, which holds USE_BIOMETRIC
    static void promptBiometric(Activity a, Runnable onSuccess) {
        try {
            // Strings via I18n.t (module resources) - a.getString(R.string...) would miss our
            // resource table in IG's process. English fallbacks live in I18n.fallbackLabel.
            android.hardware.biometrics.BiometricPrompt prompt =
                    new android.hardware.biometrics.BiometricPrompt.Builder(a)
                            .setTitle(I18n.t(a, R.string.ig_lock_biometric_title))
                            .setDescription(I18n.t(a, R.string.ig_lock_biometric_description))
                            .setNegativeButton(I18n.t(a, R.string.ig_lock_biometric_negative), a.getMainExecutor(), (d, w) -> {})
                            .build();
            prompt.authenticate(new android.os.CancellationSignal(), a.getMainExecutor(),
                    new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(
                                android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                            a.runOnUiThread(onSuccess);
                        }
                    });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | LockDMs) ⚠️ biometric: " + t.getMessage());
        }
    }

    static int dp(Activity a, int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    /** Dismiss the soft keyboard after a successful unlock so it doesn't linger over the content. */
    static void hideKeyboard(Activity a, View focus) {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) a.getSystemService(Activity.INPUT_METHOD_SERVICE);
            if (imm != null && focus != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    /** SHA-256 hex of the input. */
    public static String sha256(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) { return s; }
    }

    /** Hash for a NEW passcode: PBKDF2 with the per-install salt (see {@link PasscodeHasher}). */
    public static String hashPass(String passcode) {
        String salt = FeatureFlags.lockDirectSalt == null ? "" : FeatureFlags.lockDirectSalt;
        return PasscodeHasher.hash(passcode, salt);
    }

    /** In Instagram's own storage, next to nothing else: never synced and not part of a settings backup. */
    private static final ps.reso.instaeclipse.utils.core.PasscodeLockout LOCKOUT =
            new ps.reso.instaeclipse.utils.core.PasscodeLockout(new ps.reso.instaeclipse.utils.core.PasscodeLockout.Store() {
        private int failures;
        private long until;
        private android.content.SharedPreferences file;

        private void load() {
            if (file != null) return;
            android.content.Context app = ps.reso.instaeclipse.compat.AndroidAppHelper.currentApplication();
            if (app == null) return;
            file = app.getSharedPreferences("instaeclipse_lockout", android.content.Context.MODE_PRIVATE);
            failures = file.getInt("failures", 0);
            until = file.getLong("until", 0);
        }
        @Override public int failures() { load(); return failures; }
        @Override public long until() { load(); return until; }
        @Override public void save(int f, long u) {
            load();
            failures = f;
            until = u;
            if (file != null) file.edit().putInt("failures", f).putLong("until", u).commit();
        }
    });

    /** Seconds left in the lockout after too many wrong passcodes, or 0. */
    public static int lockoutSecondsLeft() {
        long left = LOCKOUT.left(android.os.SystemClock.elapsedRealtime());
        return left > 0 ? (int) ((left + 999) / 1000) : 0;
    }

    /**
     * Checks a passcode against the stored hash (PBKDF2, or the older salted SHA-256, which is
     * re-hashed with PBKDF2 on the first successful unlock). Five wrong tries lock entry for 30 s;
     * during the lockout every attempt fails without being checked. Restarting Instagram changes neither.
     */
    public static synchronized boolean checkPass(String passcode) {
        if (lockoutSecondsLeft() > 0) return false;
        String salt = FeatureFlags.lockDirectSalt == null ? "" : FeatureFlags.lockDirectSalt;
        if (PasscodeHasher.verify(passcode, salt, FeatureFlags.lockDirectPasscode)) {
            LOCKOUT.right();
            if (PasscodeHasher.needsUpgrade(FeatureFlags.lockDirectPasscode)) {
                FeatureFlags.lockDirectPasscode = PasscodeHasher.hash(passcode, salt);
                ps.reso.instaeclipse.utils.core.SettingsManager.saveAllFlags();
            }
            return true;
        }
        LOCKOUT.wrong(android.os.SystemClock.elapsedRealtime());
        return false;
    }

    /** Message for a failed attempt: the lockout countdown when one is running. */
    public static String failureText(android.content.Context ctx) {
        int s = lockoutSecondsLeft();
        return s > 0 ? I18n.t(ctx, R.string.ig_lock_try_again_in, s) : I18n.t(ctx, R.string.ig_lock_wrong_passcode);
    }

    /** Generate + store a fresh random salt (call right before hashing a NEW passcode). */
    public static void newSalt() {
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        FeatureFlags.lockDirectSalt = sb.toString();
    }
}
