package ps.reso.instaeclipse.utils.dialog;

import ps.reso.instaeclipse.utils.feature.ExtrasFeatures;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.animation.ValueAnimator;
import android.os.Bundle;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.ViewGroup;
import android.view.Window;
import android.os.Handler;
import android.os.Looper;
import android.view.inputmethod.InputMethodManager;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.mods.devops.config.ConfigManager;
import ps.reso.instaeclipse.mods.ghost.ui.GhostEmojiManager;
import ps.reso.instaeclipse.mods.location.LocationPickerActivity;
import ps.reso.instaeclipse.mods.ui.UIHookManager;
import ps.reso.instaeclipse.ui.glass.Motion;
import ps.reso.instaeclipse.utils.core.ModuleActivityLauncher;
import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.feature.FeatureSupport;
import ps.reso.instaeclipse.utils.ghost.GhostModeUtils;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class DialogUtils {

    private static AlertDialog currentDialog;

    // ==== COLOURS ====
    // Always dark, whatever Instagram's own mode is. The same rose as the companion app, over
    // Instagram's neutral greys. Fixed values: our theme attributes do not exist in here.
    // Recomputed by refreshColors() each time a sheet opens: a dark custom theme's palette when
    // one is on, so the menu follows the theme; otherwise these neutral greys.
    private static int C_SHEET      = 0xFF12171C;
    private static int C_CARD       = 0xFF1C2126; // rows
    private static int C_HIGH       = 0xFF2A3036; // search field, restart bar, pressed rows
    private static int C_LINE       = 0xFF8B9299; // outline of a switch that is off
    private static int C_GRAB       = 0xFF6D757D;
    private static int C_TEXT       = 0xFFF5F5F5;
    private static int C_TEXT2      = 0xFFB4BAC0;
    private static final int C_PRIMARY    = 0xFFFFB1C2;
    private static final int C_ON_PRIMARY = 0xFF5E1130;
    private static int C_PRIMARY_CONTAINER    = 0xFF7B2946;
    private static int C_ON_PRIMARY_CONTAINER = 0xFFFFD9E0;

    /** Point the sheet colours at the custom theme (dark palettes only: the menu is always dark). */
    private static void refreshColors() {
        try {
            ps.reso.instaeclipse.mods.ui.theme.IgThemePalette p =
                    ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.fullPalette();
            if (p != null && ps.reso.instaeclipse.utils.ui.Contrast.luminance(0xFF000000 | p.background) < 0.18) {
                ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors ui =
                        ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.of(true);
                C_SHEET = 0xFF000000 | p.background;
                C_CARD = ui.bg;
                C_HIGH = ui.field;
                C_TEXT = ui.text;
                C_TEXT2 = ui.sub;
                C_LINE = blendOpaque(C_CARD, C_TEXT2, 0.65f);
                C_GRAB = blendOpaque(C_SHEET, C_TEXT2, 0.5f);
            } else {
                C_SHEET = 0xFF12171C;
                C_CARD = 0xFF1C2126;
                C_HIGH = 0xFF2A3036;
                C_LINE = 0xFF8B9299;
                C_GRAB = 0xFF6D757D;
                C_TEXT = 0xFFF5F5F5;
                C_TEXT2 = 0xFFB4BAC0;
            }
            int a = accent();
            if (a == C_PRIMARY) {
                C_PRIMARY_CONTAINER = 0xFF7B2946;
                C_ON_PRIMARY_CONTAINER = 0xFFFFD9E0;
            } else {
                C_PRIMARY_CONTAINER = blendOpaque(C_CARD, a, 0.3f);
                C_ON_PRIMARY_CONTAINER = ps.reso.instaeclipse.utils.ui.Contrast.ensure(
                        0xFFFFFFFF, C_PRIMARY_CONTAINER, 4.5);
            }
        } catch (Throwable ignored) { }
    }

    /** Icons, counts and switches: the custom theme's accent when one is on, lifted for contrast on our dark sheet. */
    private static int accent() {
        int a = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(C_PRIMARY);
        if (ps.reso.instaeclipse.utils.ui.Contrast.ratio(a, C_CARD) >= 4.5) return a;
        for (float t = 0.15f; t <= 0.85f; t += 0.1f) {
            int lifted = blendOpaque(a, 0xFFFFFFFF, t);
            if (ps.reso.instaeclipse.utils.ui.Contrast.ratio(lifted, C_CARD) >= 4.5) return lifted;
        }
        return C_PRIMARY;
    }

    /** Text and marks on top of {@link #accent()}. */
    private static int onAccent() {
        int a = accent();
        if (a == C_PRIMARY) return C_ON_PRIMARY;
        return ps.reso.instaeclipse.utils.ui.Contrast.ratio(Color.BLACK, a)
                >= ps.reso.instaeclipse.utils.ui.Contrast.ratio(Color.WHITE, a) ? Color.BLACK : Color.WHITE;
    }

    // Which area of the menu a row belongs to. Rows no longer differ in colour by area.
    private static final String A_APPEARANCE = "appearance", A_PRIVACY = "privacy", A_MEDIA = "media",
            A_SOCIAL = "social", A_TOOLS = "tools", A_PRIMARY = "primary", A_DANGER = "danger",
            A_SUCCESS = "success", A_FEED = "feed", A_LOCATION = "location", A_THEME = "theme",
            A_TELEGRAM = "telegram";

    private static final int C_BLACK_ALPHA_20 = 0x33000000;
    private static final int C_BLACK_ALPHA_33 = 0x55000000;

    // Disabled/dimmed view alphas (setAlpha sites).
    private static final float ALPHA_DISABLED = 0.4f;
    private static final float ALPHA_DIMMED   = 0.38f;

    // Text sizes (sp), mirroring the companion type scale steps; values are the exact
    // literals the call sites used. One step per distinct size the in-IG sheets use.
    private static final float SMALL_LABEL_SP    = 11f;   // tiny labels, status badges
    private static final float CAPTION_SP        = 12f;   // captions, meta lines, footers
    private static final float FOOTNOTE_SP       = 13f;   // footnotes, group labels, chips, hints
    private static final float LABEL_SP          = 14f;   // labels, empty-state and button text
    private static final float BODY_SP           = 15f;   // body text and row descriptions
    private static final float ROW_TITLE_SP      = 16f;   // row titles, search field, dialog messages
    private static final float GLYPH_LARGE_SP    = 20f;   // reorder arrow glyphs
    private static final float PIN_INPUT_SP      = 20f;   // centred PIN/number entry text
    private static final float SECTION_TITLE_SP  = 22f;   // title of the menu and of each section

    public static void showEclipseOptionsDialog(Context context) {
        refreshColors();
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                () -> showEclipseOptionsDialogImpl(context));
    }

    private static void showEclipseOptionsDialogImpl(Context context) {
        if (Module.moduleSourceDir != null
                && !ps.reso.instaeclipse.compat.XModuleResources.available(Module.moduleSourceDir)
                && !moduleTableReadable(context)) {
            // Our strings and icons are gone: the module was updated while Instagram kept running.
            // Plain English, as no translation can be read now.
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                    "InstaEclipse was updated. Close and reopen Instagram to open its menu.",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        SettingsManager.init(context);
        clearSectionStack();
        currentMenu = null;

        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(sheetTopBackground(context));
        outer.setFitsSystemWindows(true);
        outer.addView(grabHandle(context));

        // As in 0.8.3: the name in the middle, versions and state as chips under it.
        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(context, 8), dp(context, 6), dp(context, 8), 0);
        TextView name = pageTitle(context, I18n.t(context, R.string.ig_dialog_title));
        name.setTextSize(24f);
        name.setGravity(Gravity.CENTER);
        name.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        View searchButton = iconButton(context, R.drawable.m3_search, R.string.menu_search);
        top.addView(searchButton);
        top.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        View close = iconButton(context, R.drawable.m3_close, R.string.menu_close_sheet);
        close.setOnClickListener(v -> {
            if (currentDialog != null) { try { currentDialog.cancel(); } catch (Exception ignored) {} }
        });
        top.addView(close);
        outer.addView(top);

        // Chips, quick buttons and notices scroll away with the list, so the list gets the room;
        // only the handle and the title row stay put (and the search field when it is open).
        LinearLayout mainLayout = new LinearLayout(context);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.addView(statusChips(context));
        View repatch = repatchBar(context);
        if (repatch != null) mainLayout.addView(repatch);
        mainLayout.addView(buildMainMenu(context));
        ScrollView scrollView = new ScrollView(context);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.addView(mainLayout);

        // Searches every switch in every section. Hidden until asked for.
        View search = buildSearchField(context, scrollView, () -> mainLayout);
        search.setVisibility(menuSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        outer.addView(search);
        searchButton.setOnClickListener(v -> {
            if (menuSearchField == null) return;
            if (search.getVisibility() == View.VISIBLE) {
                hideImeIfVisible(menuSearchField);
                menuSearchField.setText("");
                search.setVisibility(View.GONE);
                return;
            }
            search.setVisibility(View.VISIBLE);
            final View field = menuSearchField;
            field.requestFocus();
            InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) field.post(() -> imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT));
        });
        // Back from a section opened by a search: the query and its results are still there.
        if (menuSearchField != null && !menuSearchQuery.isEmpty()) {
            menuSearchField.setText(menuSearchQuery);
            menuSearchField.setSelection(menuSearchField.getText().length());
            if (pendingSearchRun != null) { SEARCH_HANDLER.removeCallbacks(pendingSearchRun); pendingSearchRun = null; }
            applyMenuSearch(context, scrollView, () -> mainLayout);
        }
        outer.addView(scrollView);

        int changes = changesNeedingRestart();
        if (changes > 0) outer.addView(restartBar(context, changes));

        SettingsManager.saveAllFlags();

        Activity activity = UIHookManager.getCurrentActivity();
        if (activity != null) {
            GhostEmojiManager.addGhostEmojiNextToInbox(activity, GhostModeUtils.isGhostModeActive());
        }

        // Show the new page first, then drop the old one: no blank frame between pages.
        AlertDialog previous = currentDialog;
        currentDialog = createFullScreenDialog(context, outer);
        attachMenuDismissCleanup(currentDialog);
        // First Back with the search field focused closes the IME only (and is consumed
        // only when the IME actually hid); the next Back closes the menu as usual.
        final boolean[] imeBackConsumed = {false};
        currentDialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                if (menuSearchField != null && menuSearchField.hasFocus()
                        && hideImeIfVisible(menuSearchField)) {
                    imeBackConsumed[0] = true;
                    return true;
                }
                return false;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP && imeBackConsumed[0]) {
                imeBackConsumed[0] = false;
                return true;
            }
            return false;
        });
        // The sheet itself rises only when it opens; coming back from a section moves the page inside it.
        boolean opening = previous == null && !Motion.reduceMotion();
        if (opening) outer.setTranslationY(Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.925f));
        if (!showPage(currentDialog)) {
            currentDialog = previous;
            outer.setTranslationY(0f);
            return;
        }
        if (opening) {
            outer.animate().translationY(0f)
                    .setDuration(Motion.SHEET_ENTER_MS)
                    .setInterpolator(Motion.EMPHASIZED)
                    .start();
        } else {
            turnPage(outer, -1);
        }
        if (previous != null) dropBehind(outer, previous, false);
        mainScroll = new java.lang.ref.WeakReference<>(scrollView);
        final int restore = mainScrollY;
        mainScrollY = 0;
        if (restore > 0) scrollView.post(() -> scrollView.scrollTo(0, restore));
    }

    /** Whether any copy of our string table can be read (installed package or embedded APK). */
    private static boolean moduleTableReadable(Context context) {
        try {
            return !I18n.t(context, R.string.ig_dialog_title).isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Runs {@code go} for Back, swiped or pressed, where Android reports it without a key. */
    private static void onBack(AlertDialog d, java.util.function.Consumer<AlertDialog> go) {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        try {
            d.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, () -> go.accept(d));
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Menu) back: " + t);
        }
    }

    /**
     * Takes away the page that {@code now} replaced, but only once the new one is on screen. Showing
     * a window takes a few frames, and Instagram would flash through if the old one went first.
     */
    private static void dropBehind(View now, AlertDialog old, boolean keep) {
        now.postDelayed(() -> {
            if (old == currentDialog) return; // the user is back on it already
            try {
                if (keep && isStacked(old)) old.hide();
                else old.dismiss();
            } catch (Exception ignored) { }
        }, 120);
    }

    private static boolean isStacked(AlertDialog dialog) {
        for (Object[] entry : sectionStack) if (entry[0] == dialog) return true;
        return false;
    }

    /**
     * Moves between pages of the open sheet: the sheet stays put and what is on it slides in a little
     * way while it fades in, from the end for a step deeper (1) and from the start for a step back (-1).
     */
    private static void turnPage(ViewGroup page, int direction) {
        if (Motion.reduceMotion()) return;
        float from = dp(page.getContext(), 48) * direction * (rtl(page.getContext()) ? -1 : 1);
        for (int i = 1; i < page.getChildCount(); i++) { // 0 is the grab handle
            View v = page.getChildAt(i);
            v.animate().cancel();
            v.setTranslationX(from);
            v.setAlpha(0f);
            v.animate().translationX(0f).alpha(1f).setDuration(Motion.SECTION_ENTER_MS)
                    .setInterpolator(Motion.EMPHASIZED).start();
        }
    }

    /** Main menu scroll position, kept while a section is open so Back lands in the same place. */
    private static int mainScrollY;
    private static java.lang.ref.WeakReference<ScrollView> mainScroll = new java.lang.ref.WeakReference<>(null);

    private static TextView pageTitle(Context context, String text) {
        TextView title = new TextView(context);
        title.setText(stripEdgeEmoji(text));
        title.setTextColor(C_TEXT);
        title.setTextSize(SECTION_TITLE_SP);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setAccessibilityHeading(true);
        return title;
    }

    /** A 48dp button in a page header. */
    private static View iconButton(Context context, int iconRes, int labelRes) {
        View button = glyph(context, iconRes, "", C_TEXT, 24);
        int pad = dp(context, 12);
        button.setPadding(pad, pad, pad, pad);
        button.setBackground(rowRipple(context, dp(context, 24)));
        button.setClickable(true);
        button.setFocusable(true);
        button.setContentDescription(I18n.t(context, labelRes));
        button.setTooltipText(button.getContentDescription());
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        return button;
    }

    /** Switches that only take effect at Instagram's start, as they were when the menu first opened. */
    private static java.util.Map<String, Boolean> startedWith;

    private static int changesNeedingRestart() {
        java.util.Map<String, Boolean> now = new java.util.HashMap<>();
        for (String key : ps.reso.instaeclipse.utils.feature.RestartRequired.KEYS) now.put(key, flagValue(key));
        for (ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e : ps.reso.instaeclipse.utils.feature.FeatureCatalog.ALL) {
            if (e.restart && e.type == ps.reso.instaeclipse.utils.feature.FeatureCatalog.Type.BOOL) now.put(e.key, ps.reso.instaeclipse.utils.feature.FeatureCatalog.raw(e.key));
        }
        if (startedWith == null) startedWith = now;
        int changes = 0;
        for (java.util.Map.Entry<String, Boolean> e : now.entrySet())
            if (!e.getValue().equals(startedWith.get(e.getKey()))) changes++;
        return changes;
    }

    private static View restartBar(Context context, int changes) {
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(roundedColor(C_HIGH, dp(context, 28)));
        bar.setPaddingRelative(dp(context, 20), dp(context, 4), dp(context, 4), dp(context, 4));
        TextView text = new TextView(context);
        text.setText(quantity(context, R.plurals.menu_restart_changes, "menu_restart_changes", changes));
        text.setTextColor(C_TEXT);
        text.setTextSize(BODY_SP);
        bar.addView(text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView restart = pillButton(context, I18n.t(context, R.string.menu_restart_button), () -> restartApp(context));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMarginStart(dp(context, 12));
        bar.addView(restart, rlp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 12));
        bar.setLayoutParams(lp);
        return bar;
    }

    /** Filled accent button, as on the restart bar. */
    private static TextView pillButton(Context context, String label, Runnable onClick) {
        TextView button = new TextView(context);
        button.setText(label);
        button.setTextColor(onAccent());
        button.setTextSize(BODY_SP);
        button.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(context, 48));
        button.setPadding(dp(context, 20), 0, dp(context, 20), 0);
        button.setBackground(roundedColor(accent(), dp(context, 24)));
        button.setForeground(rowRipple(context, dp(context, 24)));
        button.setClickable(true);
        button.setFocusable(true);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    /**
     * This is a patched Instagram with an older InstaEclipse inside than the app (the app says so
     * on the settings push). Only a notice: Instagram keeps working as it is. Null otherwise.
     */
    private static View repatchBar(Context context) {
        if (!ps.reso.instaeclipse.utils.core.CompanionSync.repatchSuggested()) return null;
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(roundedColor(C_HIGH, dp(context, 24)));
        bar.setPadding(dp(context, 20), dp(context, 14), dp(context, 20), dp(context, 14));
        TextView title = new TextView(context);
        title.setText(I18n.t(context, R.string.menu_repatch_title));
        title.setTextColor(C_TEXT);
        title.setTextSize(BODY_SP);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setAccessibilityHeading(true);
        bar.addView(title);
        TextView body = new TextView(context);
        body.setText(I18n.t(context, R.string.menu_repatch_sub));
        body.setTextColor(C_TEXT2);
        body.setTextSize(LABEL_SP);
        body.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(context, 4);
        bar.addView(body, blp);
        TextView patch = pillButton(context, I18n.t(context, R.string.clone_patch_again), () -> openRepatch(context));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.END;
        plp.topMargin = dp(context, 10);
        bar.addView(patch, plp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 4));
        bar.setLayoutParams(lp);
        return bar;
    }

    /** Opens the InstaEclipse app at "patch again" for this Instagram (the app takes the caller's package). */
    private static void openRepatch(Context context) {
        Activity activity = UIHookManager.getCurrentActivity();
        Intent intent = new Intent().setComponent(new ComponentName(
                ps.reso.instaeclipse.utils.core.CommonUtils.MY_PACKAGE_NAME,
                ps.reso.instaeclipse.utils.ipc.BrokerPayload.PATCHER));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ps.reso.instaeclipse.utils.ipc.CompanionBridge.launchActivity(
                activity != null && !activity.isFinishing() ? activity : context, intent);
    }

    /** A counted string, found by name because ids can differ from the loaded resource table. */
    private static String quantity(Context context, int id, String name, int count) {
        try {
            android.content.res.Resources res = I18n.moduleResources(context);
            int byName = res.getIdentifier(name, "plurals", ps.reso.instaeclipse.utils.core.CommonUtils.MY_PACKAGE_NAME);
            return res.getQuantityString(byName != 0 ? byName : id, count, count);
        } catch (Exception e) {
            return String.valueOf(count);
        }
    }

    /** A tinted module icon, or {@code fallback} text when module drawables cannot be loaded. */
    private static View glyph(Context context, int iconRes, String fallback, int color, int sizeDp) {
        Drawable d = loadModuleIcon(iconRes, color);
        if (d != null || fallback.isEmpty()) {
            ImageView iv = new ImageView(context);
            if (d != null) iv.setImageDrawable(d);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            return iv;
        }
        TextView tv = new TextView(context);
        tv.setText(fallback);
        tv.setTextColor(color);
        tv.setTextSize(sizeDp * 0.8f);
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    public static void showSimpleDialog(Context context, String title, String message) {
        refreshColors();
        try {
            IeDialog dlg = new IeDialog(context).title(title).message(message);
            dlg.primary(I18n.t(context, R.string.ig_dialog_ok), null);
            dlg.show();
        } catch (Throwable t) {
            ModuleLog.line("InstaEclipse: info dialog failed to show", t);
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                    I18n.t(context, R.string.ig_dialog_unable_open_ui), Toast.LENGTH_LONG).show();
        }
    }

    /** Debounce for menu search rebuilds (ms): typing fast must not rebuild the list per keystroke. */
    private static final long SEARCH_DEBOUNCE_MS = 120;

    /** The live search field / clear button of the showing main menu (null between menus). */
    private static android.widget.EditText menuSearchField;
    private static View menuSearchClear;
    /** Query kept across List/Grid switches and Back-rebuilds; cleared when the menu chain dismisses. */
    private static String menuSearchQuery = "";
    private static final Handler SEARCH_HANDLER = new Handler(Looper.getMainLooper());
    private static Runnable pendingSearchRun;

    /** Target of the search result just tapped; its row is scrolled to + highlighted in the section. */
    private static String pendingHighlightFlag;
    private static String pendingHighlightLabel;
    private static String pendingHighlightSection;

    /** Maps rendered setting rows to their flag/catalog key so search highlight finds them reliably. */
    private static final java.util.WeakHashMap<View, String> ROW_FLAGS = new java.util.WeakHashMap<>();

    private static <V extends View> V tagRowFlag(V view, String flag) {
        if (view != null && flag != null && !flag.isEmpty()) ROW_FLAGS.put(view, flag);
        return view;
    }

    /** Cached localized search labels/rows, rebuilt only when the locale changes. */
    private static java.util.Locale searchCacheLocale;
    private static java.util.List<String> searchCacheLabels;
    private static java.util.List<String> searchCacheEnglish;
    private static java.util.List<String> searchCacheSecTitles;
    private static java.util.List<Object[]> searchCacheRows;
    /** Paused-work state the cache was built with: the reset screen appears and disappears with it. */
    private static boolean searchCachePausedWork;

    /** Search box above the category list; typing swaps the list for matching settings.
     *  Leading search icon + trailing clear (x) button, mirroring the companion search field. */
    private static View buildSearchField(Context context, ScrollView scroll, java.util.function.Supplier<? extends View> mainList) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setMinimumHeight(dp(context, 56));
        box.setBackground(roundedColor(C_HIGH, dp(context, 28)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(context, 16), dp(context, 4), dp(context, 16), dp(context, 10));
        box.setLayoutParams(lp);

        View searchIcon = glyph(context, R.drawable.m3_search, "", C_TEXT2, 24);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24));
        iconLp.setMarginStart(dp(context, 18));
        iconLp.setMarginEnd(dp(context, 14));
        searchIcon.setLayoutParams(iconLp);
        box.addView(searchIcon);

        android.widget.EditText field = new android.widget.EditText(context);
        field.setSingleLine(true);
        field.setHint(I18n.t(context, R.string.ig_menu_search_hint));
        field.setHintTextColor(C_TEXT2);
        field.setTextColor(C_TEXT);
        field.setTextSize(ROW_TITLE_SP);
        field.setBackground(null);
        field.setPadding(0, dp(context, 10), 0, dp(context, 10));
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        field.setContentDescription(I18n.t(context, R.string.ig_menu_search_hint));
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        field.setLayoutParams(fieldLp);
        box.addView(field);

        View clear = glyph(context, R.drawable.m3_close, "", C_TEXT2, 24);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48));
        clear.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        clear.setLayoutParams(clearLp);
        clear.setClickable(true);
        clear.setFocusable(true);
        clear.setContentDescription(I18n.t(context, R.string.clear_search));
        clear.setVisibility(View.GONE);
        clear.setOnClickListener(v -> {
            field.setText("");
            field.requestFocus();
        });
        box.addView(clear);

        menuSearchField = field;
        menuSearchClear = clear;
        if (pendingSearchRun != null) { SEARCH_HANDLER.removeCallbacks(pendingSearchRun); pendingSearchRun = null; }
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                String q = e.toString();
                menuSearchQuery = q;
                clear.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                if (pendingSearchRun != null) SEARCH_HANDLER.removeCallbacks(pendingSearchRun);
                if (q.trim().isEmpty()) {
                    pendingSearchRun = null;
                    applyMenuSearch(context, scroll, mainList);
                } else {
                    pendingSearchRun = () -> applyMenuSearch(context, scroll, mainList);
                    SEARCH_HANDLER.postDelayed(pendingSearchRun, SEARCH_DEBOUNCE_MS);
                }
            }
        });
        return box;
    }

    /** Rebuilds the scroll content for the current query: main list when empty, results otherwise. */
    private static void applyMenuSearch(Context context, ScrollView scroll, java.util.function.Supplier<? extends View> mainList) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            String q = menuSearchField != null && menuSearchField.getText() != null
                    ? menuSearchField.getText().toString() : menuSearchQuery;
            menuSearchQuery = q;
            if (menuSearchClear != null) menuSearchClear.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
            scroll.removeAllViews();
            scroll.addView(q.trim().isEmpty() ? mainList.get() : buildSearchResults(context, q));
            scroll.scrollTo(0, 0);
        });
    }

    /** Localized labels/section titles/rows for search, cached per locale (built once, not per keystroke). */
    private static void ensureSearchCache(Context context) {
        java.util.Locale locale;
        try {
            locale = context.getResources().getConfiguration().getLocales().get(0);
        } catch (Throwable t) {
            locale = java.util.Locale.getDefault();
        }
        final boolean pausedWork = ps.reso.instaeclipse.utils.crash.StartupGuard.hasPausedWork();
        if (searchCacheLabels != null && locale.equals(searchCacheLocale)
                && pausedWork == searchCachePausedWork) return;
        java.util.Map<String, Object[]> sections = new java.util.HashMap<>();
        for (Object[] sec : MenuSearchIndex.SECTIONS) {
            if (MenuSearch.sectionVisible((String) sec[0], pausedWork)) sections.put((String) sec[0], sec);
        }
        java.util.List<String> labels = new java.util.ArrayList<>(), secTitles = new java.util.ArrayList<>();
        // English names too, so "edge" finds "De ponta a ponta"
        java.util.List<String> english = new java.util.ArrayList<>();
        java.util.List<Object[]> rows = new java.util.ArrayList<>();
        for (Object[] r : MenuSearchIndex.ROWS) {
            Object[] sec = sections.get((String) r[2]);
            if (sec == null) continue;
            int labelRes = (Integer) r[0];
            String label;
            try {
                label = labelRes != 0 ? I18n.t(context, labelRes) : I18n.t(context, ExtrasFeatures.entry((String) r[1]).label);
            } catch (Throwable t) { continue; }
            labels.add(stripEdgeEmoji(label));
            english.add(stripEdgeEmoji(I18n.english(context,
                    labelRes != 0 ? labelRes : ExtrasFeatures.entry((String) r[1]).label)));
            secTitles.add(I18n.t(context, (Integer) sec[2]));
            rows.add(new Object[]{r[1], r[2], sec[1]});
        }
        // catalog features: same shape as index rows; the screen comes from the entry's section
        for (ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e
                : ps.reso.instaeclipse.utils.feature.FeatureCatalog.ALL) {
            String screen = catalogScreen(e.section);
            Object[] sec = screen == null ? null : sections.get(screen);
            if (sec == null) continue;
            labels.add(I18n.t(context, e.label));
            english.add(I18n.english(context, e.label));
            secTitles.add(I18n.t(context, (Integer) sec[2]));
            rows.add(new Object[]{e.key, screen, sec[1]});
        }
        // sections themselves are searchable too (same visibility rule as their menu row)
        for (Object[] sec : MenuSearchIndex.SECTIONS) {
            if (!MenuSearch.sectionVisible((String) sec[0], pausedWork)) continue;
            labels.add(I18n.t(context, (Integer) sec[2]));
            english.add(I18n.english(context, (Integer) sec[2]));
            secTitles.add("");
            rows.add(new Object[]{null, sec[0], sec[1]});
        }
        searchCacheLocale = locale;
        searchCachePausedWork = pausedWork;
        searchCacheLabels = labels;
        searchCacheEnglish = english;
        searchCacheSecTitles = secTitles;
        searchCacheRows = rows;
    }

    /** Hides the IME from {@code v}'s window; true only when the IME was actually showing there. */
    private static boolean hideImeIfVisible(View v) {
        if (v == null) return false;
        try {
            InputMethodManager imm = (InputMethodManager) v.getContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            return imm != null && v.getWindowToken() != null
                    && imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Scrolls the tapped search result's row into view in a freshly opened section and
     *  pulses it twice in the accent color (matching the companion app's section-focus flash).
     *  Consumes the pending target either way. */
    private static void scrollAndHighlightPending(Context context, ScrollView scroll,
                                                  ViewGroup scrollContent, View contentRoot) {
        String flag = pendingHighlightFlag;
        String label = pendingHighlightLabel;
        pendingHighlightFlag = null;
        pendingHighlightLabel = null;
        pendingHighlightSection = null;
        if ((flag == null && label == null) || scroll == null || scrollContent == null || contentRoot == null) return;
        final View target = findTargetRow(contentRoot, flag, label);
        if (target == null) return;

        final boolean[] ran = {false};
        Runnable runFocus = () -> {
            if (ran[0]) return;
            ran[0] = true;
            try {
                if (!scroll.isAttachedToWindow() || !target.isAttachedToWindow()) return;
                android.graphics.Rect rect = new android.graphics.Rect(0, 0, target.getWidth(), target.getHeight());
                scrollContent.offsetDescendantRectToMyCoords(target, rect);
                int y = MenuSearch.computeFocusScrollY(
                        rect.top, target.getHeight(), scroll.getHeight(), scrollContent.getHeight(), dp(context, 24));
                if (Motion.reduceMotion()) scroll.scrollTo(0, y);
                else scroll.smoothScrollTo(0, y);
                long flashDelay = Motion.reduceMotion() ? 60L : Motion.SECTION_ENTER_MS + 40L;
                target.postDelayed(() -> flashRow(target, accent()), flashDelay);
            } catch (Throwable ignored) {}
        };

        if (scroll.getHeight() > 0 && target.getHeight() > 0) {
            scroll.post(runFocus);
            return;
        }
        android.view.ViewTreeObserver vto = scroll.getViewTreeObserver();
        if (!vto.isAlive()) {
            scroll.post(runFocus);
            return;
        }
        android.view.ViewTreeObserver.OnGlobalLayoutListener listener =
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        if (ran[0] || !scroll.isAttachedToWindow()) {
                            android.view.ViewTreeObserver o = scroll.getViewTreeObserver();
                            if (o.isAlive()) o.removeOnGlobalLayoutListener(this);
                            return;
                        }
                        if (scroll.getHeight() > 0 && target.getHeight() > 0) {
                            android.view.ViewTreeObserver o = scroll.getViewTreeObserver();
                            if (o.isAlive()) o.removeOnGlobalLayoutListener(this);
                            scroll.post(runFocus);
                        }
                    }
                };
        vto.addOnGlobalLayoutListener(listener);
        scroll.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                android.view.ViewTreeObserver o = v.getViewTreeObserver();
                if (o.isAlive()) o.removeOnGlobalLayoutListener(listener);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    /** Pulses {@code row} twice in {@code accent}, matching the companion app's focus highlight. */
    private static void flashRow(View row, int accent) {
        if (row == null || !row.isAttachedToWindow() || row.getWidth() <= 0 || row.getHeight() <= 0) return;
        final Drawable prevForeground = row.getForeground();
        final int rgb = accent & 0x00FFFFFF;
        final int strokePx = Math.max(1, Math.round(1.5f * row.getResources().getDisplayMetrics().density));
        final GradientDrawable glow = new GradientDrawable();
        float[] radii = ps.reso.instaeclipse.ui.kit.RowGroup.cornerRadiiOf(row);
        if (radii != null) glow.setCornerRadii(radii);
        else glow.setCornerRadius(dp(row.getContext(), 20));
        final Runnable restore = () -> {
            try {
                if (row.getForeground() == glow) {
                    row.setForeground(prevForeground);
                    row.invalidate();
                }
            } catch (Throwable ignored) {}
        };
        if (Motion.reduceMotion() || !ValueAnimator.areAnimatorsEnabled()) {
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                glow.setColor(rgb | (80 << 24));
                glow.setStroke(strokePx, rgb | (165 << 24));
            });
            row.setForeground(glow);
            row.invalidate();
            row.postDelayed(restore, 1500);
            return;
        }
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            glow.setColor(0);
            glow.setStroke(strokePx, 0);
        });
        row.setForeground(glow);
        row.invalidate();
        ValueAnimator va = ValueAnimator.ofInt(0, 92, 0, 92, 0);
        va.setDuration(1600);
        va.addUpdateListener(a -> {
            int fillAlpha = (int) a.getAnimatedValue();
            int strokeAlpha = Math.min(210, Math.round(fillAlpha * 2.1f));
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                glow.setColor(rgb | (fillAlpha << 24));
                glow.setStroke(strokePx, rgb | (strokeAlpha << 24));
            });
            row.invalidate();
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { restore.run(); }
            @Override public void onAnimationCancel(android.animation.Animator a) { restore.run(); }
        });
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                va.cancel();
                restore.run();
                v.removeOnAttachStateChangeListener(this);
            }
        });
        va.start();
    }

    /** Finds a rendered row by its tagged flag/catalog key first, then falls back to label matching. */
    private static View findTargetRow(View root, String flag, String label) {
        if (flag != null && !flag.isEmpty()) {
            java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
            stack.push(root);
            while (!stack.isEmpty()) {
                View v = stack.pop();
                if (flag.equals(ROW_FLAGS.get(v))) return v;
                if (v instanceof ViewGroup g) {
                    for (int i = g.getChildCount() - 1; i >= 0; i--) stack.push(g.getChildAt(i));
                }
            }
        }
        return label == null ? null : findRowByLabel(root, label);
    }

    /** Deepest clickable ancestor (bounded walk up) of the TextView carrying {@code label}. */
    private static View findRowByLabel(View root, String label) {
        String badge = null;
        try { badge = I18n.t(root.getContext(), R.string.badge_new); } catch (Throwable ignored) {}
        java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            View v = stack.pop();
            if (v instanceof TextView) {
                CharSequence t = ((TextView) v).getText();
                if (t != null && MenuSearch.matchesRowLabel(stripEdgeEmoji(t.toString()), label, badge)) {
                    View cur = v;
                    for (int depth = 0; depth < 6 && cur != null && cur != root; depth++) {
                        if (cur.hasOnClickListeners() || cur instanceof ToggleRow) return cur;
                        if (cur.getParent() instanceof View) cur = (View) cur.getParent();
                        else break;
                    }
                    return v;
                }
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = g.getChildCount() - 1; i >= 0; i--) stack.push(g.getChildAt(i));
            }
        }
        return null;
    }

    private static LinearLayout buildSearchResults(Context context, String query) {
        ensureSearchCache(context);
        java.util.List<String> labels = searchCacheLabels;
        java.util.List<String> secTitles = searchCacheSecTitles;
        java.util.List<Object[]> rows = searchCacheRows;
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(context, 16), 0, dp(context, 16), dp(context, 16));
        LinearLayout card = card(context);
        java.util.List<Integer> hits = MenuSearch.search(query, labels, secTitles, searchCacheEnglish);
        for (int i : hits) {
            Object[] r = rows.get(i);
            String flag = (String) r[0];
            String section = (String) r[1];
            String label = labels.get(i);
            String sub = flag == null ? null : secTitles.get(i) + "  ·  "
                    + (searchValue(flag) ? I18n.t(context, R.string.feat_status_on) : I18n.t(context, R.string.feat_count_off));
            // Section-opened rows keep their menu key (currentMenu, DEV-3(c)
            // regression guard); a setting row also arms scroll+highlight for its target row.
            card.addView(createPlainMenuRow(context, (Integer) r[2], label, () -> {
                hideImeIfVisible(menuSearchField);
                if (flag != null) {
                    pendingHighlightFlag = flag;
                    pendingHighlightLabel = label;
                    pendingHighlightSection = section;
                }
                openSection(context, section);
            }, sub, sectionMenuKey(section)));
        }
        if (hits.isEmpty()) {
            TextView none = new TextView(context);
            none.setText(I18n.t(context, R.string.ig_menu_search_empty));
            none.setTextColor(C_TEXT2);
            none.setTextSize(LABEL_SP);
            none.setGravity(Gravity.CENTER);
            none.setPadding(dp(context, 16), dp(context, 24), dp(context, 16), dp(context, 24));
            list.addView(none);
        } else {
            list.addView(card);
        }
        return list;
    }

    /** The screen (show* method) that renders a catalog section; null for sections not yet in the menu. */
    static String catalogScreen(String section) {
        switch (section) {
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_MESSAGES: return "showMessagesOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_UNSENT: return "showUnsentOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_INSTANTS: return "showInstantsOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_HISTORY: return "showHistoryOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_PROFILES: return "showProfilesOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_DOWNLOADS: return "showDownloaderOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_FEED: return "showFeedOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_PERSONAL: return "showThemeOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_REELS: return "showReelsOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_LIKES: return "showLikesCommentsOptions";
            case ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_PRIVACY: return "showAdOptions";
            default: return null;
        }
    }

    private static boolean searchValue(String key) {
        if ("forceReelQuality".equals(key)) return FeatureFlags.forceReelQuality > 0;
        return ps.reso.instaeclipse.utils.feature.FeatureCatalog.entry(key) != null
                ? ps.reso.instaeclipse.utils.feature.FeatureCatalog.raw(key) : flagValue(key);
    }

    /** Category key for a section builder, so search-opened sections get the same sticker and
     *  subtitle as main-menu-opened ones. Null when the section has no scene/description. */
    static String sectionMenuKey(String name) {
        if (name == null) return null;
        switch (name) {
            case "showGhostOptions": return "ghost";
            case "showHideChatsOptions": return "hidechats";
            case "showLockOptions": return "lock";
            case "showAdOptions": return "ads";
            case "showLocationOptions": return "location";
            case "showMessagesOptions": return "messages";
            case "showFeedOptions": return "feed";
            case "showNavigationOptions": return "navigation";
            case "showReelsOptions": return "reels";
            case "showStoriesOptions": return "stories";
            case "showProfilesOptions": return "profiles";
            case "showLikesCommentsOptions": return "interactions";
            case "showDownloaderOptions": return "downloader";
            case "showPostMenuOptions": return "postmenu";
            case "showThemeOptions": return "theme";
            case "showGlassOptions": return "glass";
            case "showDistractionOptions": return "distract";
            case "showAppOptions": return "app";
            case "showRestartSection": return "restart";
            case "showClearCacheSection": return "clear_cache";
            case "showAutoClearCacheSection": return "auto_clear_cache";
            case "showSafetyPauseSection": return "safety_pause";
            case "showDevOptions": return "dev";
            case "showQualityOptions": return "quality";
            case "showUnsentOptions": return "unsent";
            case "showInstantsOptions": return "instants";
            case "showHistoryOptions": return "history";
            default: return null;
        }
    }

    /** Opens a main-menu section by its builder name (names come from MenuSearchIndex). */
    static void openSection(Context context, String name) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> openSectionImpl(context, name));
    }

    private static void openSectionImpl(Context context, String name) {
        switch (name) {
            case "showAboutDialog": showAboutDialog(context); break;
            case "showAdOptions": showAdOptions(context); break;
            case "showAppOptions": showAppOptions(context); break;
            case "showAutoClearCacheSection": showAutoClearCacheSection(context); break;
            case "showBackupRestoreOptions": showBackupRestoreOptions(context); break;
            case "showClearCacheSection": showClearCacheSection(context); break;
            case "showDevOptions": showDevOptions(context); break;
            case "showDistractionOptions": showDistractionOptions(context); break;
            case "showDownloaderOptions": showDownloaderOptions(context); break;
            case "showFeedOptions": showFeedOptions(context); break;
            case "showGhostOptions": showGhostOptions(context); break;
            case "showHideChatsOptions": showHideChatsOptions(context); break;
            case "showLikesCommentsOptions": showLikesCommentsOptions(context); break;
            case "showLocationOptions": showLocationOptions(context); break;
            case "showLockOptions": showLockOptions(context); break;
            case "showMessagesOptions": showMessagesOptions(context); break;
            case "showNavigationOptions": showNavigationOptions(context); break;
            case "showPostMenuOptions": showPostMenuOptions(context); break;
            case "showProfilesOptions": showProfilesOptions(context); break;
            case "showQualityOptions": showQualityOptions(context); break;
            case "showReelsOptions": showReelsOptions(context); break;
            case "showRestartSection": showRestartSection(context); break;
            case "showSafetyPauseSection": showSafetyPauseSection(context); break;
            case "showStoriesOptions": showStoriesOptions(context); break;
            case "showThemeOptions": showThemeOptions(context); break;
            case "showGlassOptions": showGlassOptions(context); break;
            case "showUnsentOptions": showUnsentOptions(context); break;
            case "showInstantsOptions": showInstantsOptions(context); break;
            case "showHistoryOptions": showHistoryOptions(context); break;
            default: ModuleLog.line("(InstaEclipse | Menu): unknown section " + name);
        }
    }

    private static final String TAG_STATUS_CHIPS = "ie_status_chips";

    /** The sections, grouped, named and ordered like 0.8.3 and like the companion's Features list. */
    private static View statusChips(Context context) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(context, 12), 0, dp(context, 12), dp(context, 10));
        box.setTag(TAG_STATUS_CHIPS);
        LinearLayout versions = new ChipRow(context);
        versions.addView(chip(context, "InstaEclipse " + ps.reso.instaeclipse.ota.OtaVersion.build(ps.reso.instaeclipse.ota.OtaVersion.base(context)), C_TEXT2));
        versions.addView(chip(context, "Instagram " + hostVersion(context), C_TEXT2));
        box.addView(versions);
        LinearLayout second = new ChipRow(context);
        box.addView(second);
        // Says it for exactly the code that runs: an over-the-air update brings its own answer.
        TextView tested = new TextView(context);
        tested.setText(I18n.t(context, R.string.menu_tested_with, ps.reso.instaeclipse.utils.core.ExportBrand.TARGET_INSTAGRAM));
        tested.setTextColor(C_TEXT2);
        tested.setTextSize(CAPTION_SP);
        tested.setGravity(Gravity.CENTER);
        tested.setPadding(0, dp(context, 4), 0, 0);
        box.addView(tested);
        box.addView(quickButtons(context));
        int number = ps.reso.instaeclipse.BuildConfig.OTA_NUMBER;
        if (number > 0) second.addView(chip(context, ps.reso.instaeclipse.ota.OtaVersion.name(number), C_TEXT2));
        java.util.Collection<FeatureStatusTracker.HealthState> health = FeatureStatusTracker.getHealthStatus().values();
        if (health.isEmpty()) return box;
        int attached = 0, failed = 0;
        for (FeatureStatusTracker.HealthState h : health) {
            if (h == FeatureStatusTracker.HealthState.INSTALLED || h == FeatureStatusTracker.HealthState.RUNTIME_OBSERVED) attached++;
            else if (h == FeatureStatusTracker.HealthState.FAILED) failed++;
        }
        TextView state = chip(context, I18n.t(context, R.string.menu_active, attached, health.size()),
                attached == health.size() ? 0xFF30D158 : failed > 0 ? 0xFFFF9F0A : C_TEXT2);
        state.setOnClickListener(v -> showHealth(context));
        state.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        second.addView(state);
        // The chip is small; touches up to 48dp around it count too.
        box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            android.graphics.Rect area = new android.graphics.Rect(0, 0, state.getWidth(), state.getHeight());
            box.offsetDescendantRectToMyCoords(state, area);
            area.inset(0, -Math.max(0, dp(context, 48) - area.height()) / 2);
            box.setTouchDelegate(new android.view.TouchDelegate(area, state));
        });
        return box;
    }

    /** Analyzer and Media Center, one tap from the top of the menu. */
    private static View quickButtons(Context context) {
        boolean stack = context.getResources().getConfiguration().fontScale >= 1.35f;
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(context, 12), 0, dp(context, 4));
        row.addView(quickButton(context, R.drawable.ic_ui_chart_analyzer, I18n.t(context, R.string.menu_quick_analyzer),
                stack, false,
                v -> openCompanionScreen(context, ps.reso.instaeclipse.utils.ipc.BrokerPayload.ANALYZER)));
        row.addView(quickButton(context, R.drawable.ic_ui_gallery, I18n.t(context, R.string.menu_quick_media_center),
                stack, true,
                v -> openCompanionScreen(context, ps.reso.instaeclipse.utils.ipc.BrokerPayload.MEDIA_CENTER)));
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** Linear RGB blend of {@code base} toward {@code tint} by {@code ratio} (0..1), always opaque. */
    private static int blendOpaque(int base, int tint, float ratio) {
        float inv = 1f - ratio;
        int r = Math.round(Color.red(base) * inv + Color.red(tint) * ratio);
        int g = Math.round(Color.green(base) * inv + Color.green(tint) * ratio);
        int b = Math.round(Color.blue(base) * inv + Color.blue(tint) * ratio);
        return Color.rgb(r, g, b);
    }

    /** A Material 3 rounded action tile: subtle tonal card, soft hairline border, tinted icon badge, crisp ripple. */
    private static View quickButton(Context context, int iconRes, String label,
                                    boolean stacked, boolean second, View.OnClickListener onClick) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            LinearLayout button = new LinearLayout(context);
            button.setOrientation(LinearLayout.HORIZONTAL);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setMinimumHeight(dp(context, 52));
            button.setPaddingRelative(dp(context, 10), dp(context, 10), dp(context, 14), dp(context, 10));
            int accentColor = accent();
            int surfaceColor = blendOpaque(blendOpaque(C_CARD, C_HIGH, 0.4f), accentColor, 0.08f);
            int iconColor = ps.reso.instaeclipse.utils.ui.Contrast.ratio(accentColor, surfaceColor) >= 3.0
                    ? accentColor : blendOpaque(accentColor, C_TEXT, 0.65f);
            int radius = dp(context, 20);
            GradientDrawable fill = new GradientDrawable();
            fill.setColor(surfaceColor);
            fill.setCornerRadius(radius);
            fill.setStroke(Math.max(1, dp(context, 1)), (iconColor & 0x00FFFFFF) | 0x2E000000);
            try {
                button.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf((iconColor & 0x00FFFFFF) | 0x29000000),
                        fill, null));
            } catch (Throwable t) {
                button.setBackground(fill);
            }
            button.setClickable(true);
            button.setFocusable(true);
            button.setContentDescription(label);
            View icon = glyph(context, iconRes, "", iconColor, 18);
            int tile = dp(context, 32);
            int pad = dp(context, 7);
            icon.setPadding(pad, pad, pad, pad);
            icon.setBackground(roundedColor((iconColor & 0x00FFFFFF) | 0x24000000, dp(context, 10)));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(tile, tile);
            ilp.setMarginEnd(dp(context, 10));
            button.addView(icon, ilp);
            TextView text = new TextView(context);
            text.setText(label);
            text.setTextColor(C_TEXT);
            text.setTextSize(LABEL_SP);
            text.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
            text.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            text.setMaxLines(2);
            text.setEllipsize(android.text.TextUtils.TruncateAt.END);
            text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            button.addView(text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName("android.widget.Button");
                }
            });
            button.setOnClickListener(onClick);
            LinearLayout.LayoutParams lp = stacked
                    ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            lp.setMargins(dp(context, 4), stacked && second ? dp(context, 8) : 0, dp(context, 4), 0);
            button.setLayoutParams(lp);
            return button;
        });
    }

    /** Chips beside each other, or under each other when they don't fit: small screens, large text. */
    private static final class ChipRow extends LinearLayout {
        ChipRow(Context context) {
            super(context);
            setGravity(Gravity.CENTER);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int needed = getPaddingLeft() + getPaddingRight();
            int any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            for (int i = 0; i < getChildCount(); i++) {
                View chip = getChildAt(i);
                MarginLayoutParams lp = (MarginLayoutParams) chip.getLayoutParams();
                chip.measure(any, any);
                needed += chip.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            }
            boolean fits = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED || needed <= MeasureSpec.getSize(widthSpec);
            setOrientation(fits ? HORIZONTAL : VERTICAL);
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    /** The chip's own colour on a faint fill of it. */
    private static TextView chip(Context context, String text, int color) {
        TextView chip = new TextView(context);
        chip.setText(text);
        chip.setTextColor(color);
        chip.setTextSize(CAPTION_SP);
        chip.setSingleLine(true);
        chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.setPadding(dp(context, 12), dp(context, 5), dp(context, 12), dp(context, 5));
        chip.setBackground(roundedColor((color & 0x00FFFFFF) | 0x22000000, dp(context, 14)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(context, 4), dp(context, 3), dp(context, 4), dp(context, 3));
        chip.setLayoutParams(lp);
        return chip;
    }

    private static LinearLayout buildMainMenu(Context context) {
        LinearLayout list = new SectionLayout(context);
        list.setPadding(dp(context, 16), 0, dp(context, 16), dp(context, 16));
        View broken = brokenRow(context);
        if (broken != null) list.addView(cardOf(context, broken));

        LinearLayout appearance = card(context);
        appearance.addView(menuRow(context, R.drawable.m3_paint, R.string.ig_dialog_menu_theme, "theme", () -> showThemeOptions(context),
                sectionCount(context, "theme", catalogOn(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_PERSONAL), "customThemeEnabled", "customFontEnabled", "customEmojiEnabled", "freeAppIcons", "edgeToEdge", "themeDynamicAccent", "themeOledSurfaces", "themeAccentOnly")));
        appearance.addView(menuRow(context, R.drawable.m3_sliders, R.string.ig_glass_liquid, "glass", () -> showGlassOptions(context),
                sectionCount(context, "glass", "glassTabBar", "floatingTabBar", "glassReelsBehind", "glassSheets", "glassTopBar", "glassChats", "glassReelsButtons", "glassExploreBar", "glassProfileBar", "glassStoryBar", "glassMenus")));
        appearance.addView(withNew(context, menuRow(context, R.drawable.m3_feed, R.string.menu_feed, "feed", () -> showFeedOptions(context),
                sectionCount(context, "feed", "hideSuggestionsInFeed", "hideThreadsSuggestions", "hideLikedPosts", "hideCommunityNotes", "hidePlusUpsells", "followingOnlyFeed", "hideStoriesTray", "disableDiscoverPeople", "expandCaptions", "exactTimestamps", "highResolutionImages", "enablePhotoZoom", "disableVideoAutoPlay", "confirmFeedRefresh", "hideSuggestionsInReels", "hidePaidPartnerships", "hideExploreGrid", "exploreNoPersonalization", "hideSearchSuggestions", "hideFeedFollowButton", "feedVideoSeekBar", "feedVideoHold2x", "feedVideoDoubleTapSkip", "feedVideoTapPause", "open_home_following", "full_screen_home", "comments_without_keyboard", "comment_gif_name", "select_text", "hide_repost_home", "hide_repost_other", "hide_save_home", "hide_save_other", "disable_home_retap_refresh", "disable_pull_to_refresh", "disable_swipe_to_navigate", "disable_double_tap_comments", "disable_pinch_zoom", "disable_long_press_preview")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_FEED)));
        appearance.addView(menuRow(context, R.drawable.m3_home, R.string.menu_navigation, "navigation", () -> showNavigationOptions(context),
                navCount(context)));
        appearance.addView(withNew(context, menuRow(context, R.drawable.m3_reel, R.string.menu_reels, "reels", () -> showReelsOptions(context),
                sectionCount(context, "reels", "reelsLimitByCount", "reelsLimitByTime", "reelsAutoScroll", "reelsLockScroll", "forceReelScrubber", "holdLeftSlowMotion", "disableRepost", "keepVideoPlayingBackground", "videoPictureInPicture", "reelsBlurBars", "roundReelCorners", "reelsHideFollow", "reelsHideMetaAi", "reelsHidePills", "reelsHideCommentBar", "hideReelsByCaption", "hideReelsByLanguage", "hideLowViewReels")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_REELS)));
        appearance.addView(menuRow(context, R.drawable.m3_story, R.string.menu_stories, "stories", () -> showStoriesOptions(context),
                sectionCount(context, "stories", "disableStoryFlipping", "enableStoryMentions", "storyLinks", "storyInfo", "storyViewerSearch", "hideStorySuggestions")));
        list.addView(sectionHeader(context, I18n.t(context, R.string.feat_group_appearance)));
        list.addView(appearance);

        LinearLayout privacy = card(context);
        privacy.addView(menuRow(context, R.drawable.m3_eye, R.string.ig_dialog_section_ghost_mode, "ghost", () -> showGhostOptions(context),
                ghostCount(context, "ghost",
                        "isGhostSeen", "markSeenReadLocally", "markReadAfterReply", "seenAfterReacting", "markChatRead", "markReadEyeButton",
                        "readReceiptChats", "isGhostTyping", "secretVoiceNotes", "hideBlendVisits",
                        "isGhostStory", "storySeenAfterInteraction", "isGhostLive",
                        "isGhostScreenshot", "allowScreenshots",
                        "isGhostViewOnce", "unlimitedViewOnceReplays", "permanentViewMode",
                        "spoofLastSeen", "airplaneMode")));
        privacy.addView(withNew(context, menuRow(context, R.drawable.m3_chat, R.string.menu_messages, "messages", () -> showMessagesOptions(context),
                sectionCount(context, "messages", catalogOn(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_MESSAGES), "keepEphemeralMessages", "keepEditHistory", "jumpToFirstMessage", "translateMessages", "bulkUnsend", "chatExport", "hideNotesTray", "hideDmBlend", "hideShareCreateGroup", "confirmCalls", "hideDmSuggestions", "voiceMessagesList")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_MESSAGES)));
        privacy.addView(withNew(context, menuRow(context, R.drawable.m3_undo, R.string.ig_dialog_unsent_title, "unsent", () -> showUnsentOptions(context),
                sectionCount(context, "unsent", catalogOn(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_UNSENT), "keepUnsentMessages", "keepUnsentInChat", "hideUnsentLabel", "showDeletedMessagesButton")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_UNSENT)));
        privacy.addView(menuRow(context, R.drawable.m3_user, R.string.ig_hide_chats_title, "hidechats", () -> showHideChatsOptions(context),
                sectionCount(context, "hidechats", "hideSpecificChats", "showHideChatButton")));
        privacy.addView(menuRow(context, R.drawable.m3_lock, R.string.ig_dialog_misc_lock_section, "lock", () -> showLockOptions(context),
                sectionCount(context, "lock", "lockDirectMessages", "lockWholeApp", "lockDirectAlways", "lockSavedCollections", "lockUseFingerprint")));
        privacy.addView(withNew(context, menuRow(context, R.drawable.m3_block, R.string.menu_ads_tracking, "ads", () -> showAdOptions(context),
                sectionCount(context, "ads", "isAdBlockEnabled", "isAnalyticsBlocked", "disableTrackingLinks", "openLinksExternally", "removeMetaAI", "hideOnboardingPrompts", "disableSearchHistory")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_PRIVACY)));
        privacy.addView(menuRow(context, R.drawable.m3_pin, R.string.ig_dialog_menu_location, "location", () -> showLocationOptions(context),
                sectionCount(context, "location", "spoofLocation")));
        privacy.addView(menuRow(context, R.drawable.m3_moon, R.string.ig_dialog_menu_distraction_free, "distract", () -> showDistractionOptions(context),
                sectionCount(context, "distract", "disableStories", "disableFeed", "disableReels", "disableReelsExceptDM", "disableExplore", "disableComments")));
        list.addView(sectionHeader(context, I18n.t(context, R.string.feat_group_privacy)));
        list.addView(privacy);

        LinearLayout media = card(context);
        media.addView(withNew(context, menuRow(context, R.drawable.m3_down, R.string.ig_dialog_menu_downloader, "downloader", () -> showDownloaderOptions(context),
                sectionCount(context, "downloader", catalogOn(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_DOWNLOADS), "downloaderCompatibility", "downloaderAllowFallback", "enablePostDownload", "enableStoryDownload", "enableReelDownload", "enableProfileDownload", "enableVoiceDownload", "enableDmMediaDownload", "offerAudioDownload", "cacheStories", "downloaderUsernameFolder", "downloaderAddTimestamp", "enableStickerDownload")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_DOWNLOADS)));
        media.addView(withNew(context, menuRow(context, R.drawable.m3_bolt, R.string.menu_instants, "instants", () -> showInstantsOptions(context),
                sectionCount(context, "instants", catalogOn(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_INSTANTS), "saveInstants", "keepInstantHistory", "uploadInstants", "hideInstants")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_INSTANTS)));
        media.addView(withNew(context, menuRow(context, R.drawable.m3_history, R.string.menu_history, "history", () -> showHistoryOptions(context),
                sectionCount(context, "history", catalogOn(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_HISTORY))),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_HISTORY)));
        media.addView(menuRow(context, R.drawable.m3_share, R.string.menu_post_menu, "postmenu", () -> showPostMenuOptions(context),
                sectionCount(context, "postmenu", "copyMediaLink", "offerCopyImage", "offerMediaInfo", "offerPlaybackSpeed", "maxUploadQuality")));
        media.addView(menuRow(context, R.drawable.m3_sliders, R.string.menu_quality, "quality", () -> showQualityOptions(context),
                sectionCount(context, "quality", "highResolutionImages", "maxUploadQuality")));
        list.addView(sectionHeader(context, I18n.t(context, R.string.feat_group_media)));
        list.addView(media);

        LinearLayout social = card(context);
        social.addView(withNew(context, menuRow(context, R.drawable.m3_heart, R.string.menu_likes_comments, "interactions", () -> showLikesCommentsOptions(context),
                sectionCount(context, "interactions", "disableDoubleTapLike", "likeUndo", "enableCopyComment", "commentSearch", "enableCaptionCopy", "confirmLikes", "confirmFollows")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_LIKES)));
        social.addView(withNew(context, menuRow(context, R.drawable.m3_user, R.string.menu_profiles, "profiles", () -> showProfilesOptions(context),
                sectionCount(context, "profiles", "profileFollowsYouLabel", "fancyBioFont", "confirmFollow", "confirmUnfollow", "showFollowerToast", "followListExport", "followersHistory", "savedOnProfile", "hideThreadsButton", "profileSpoofer", "profileMenuTools", "postCountSpoof", "profileAnalyzer", "hideProfileHighlights", "hideProfileBanners")),
                sectionHasNew(ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_PROFILES)));
        list.addView(sectionHeader(context, I18n.t(context, R.string.feat_group_social)));
        list.addView(social);

        LinearLayout tools = card(context);
        tools.addView(menuRow(context, R.drawable.m3_tune, R.string.menu_app, "app", () -> showAppOptions(context),
                sectionCount(context, "app", "unlimitedAccounts", "fixNotificationRegistration", "showFeatureToasts", "safePacing", "stopBackgroundHeartbeat", "stopUploadAlarm", "stopBackgroundPrefetch", "groupNotifications", "groupNotificationsByType")));
        tools.addView(menuRow(context, R.drawable.m3_code, R.string.ig_dialog_menu_dev_options, "dev", () -> showDevOptions(context), null));
        tools.addView(menuRow(context, R.drawable.m3_save, R.string.ig_dialog_menu_backup_restore, "backup", () -> showBackupRestoreOptions(context), null));
        tools.addView(menuRow(context, R.drawable.m3_restart, R.string.ig_dialog_menu_restart, "restart", () -> showRestartSection(context), null));
        tools.addView(menuRow(context, R.drawable.m3_broom, R.string.ig_dialog_clear_cache, "clear_cache", () -> showClearCacheSection(context), null));
        tools.addView(menuRow(context, R.drawable.m3_broom, R.string.ig_dialog_section_auto_clear_cache, "auto_clear_cache", () -> showAutoClearCacheSection(context), null));
        tools.addView(menuRow(context, R.drawable.m3_info, R.string.ig_dialog_menu_about, "about", () -> showAboutDialog(context), null));
        // Only while the startup guard has something paused: the way back, reachable in safe mode
        // too because the menu is installed from the attach-time lifecycle hooks.
        if (ps.reso.instaeclipse.utils.crash.StartupGuard.hasPausedWork()) {
            tools.addView(menuRow(context, R.drawable.m3_shield, R.string.ig_dialog_safety_pause, "safety_pause", () -> showSafetyPauseSection(context), null));
        }
        list.addView(sectionHeader(context, I18n.t(context, R.string.feat_group_tools)));
        list.addView(tools);
        return list;
    }

    /** Shown while an enabled feature failed to hook on this Instagram version; null otherwise. */
    private static View brokenRow(Context context) {
        int failed = 0;
        for (FeatureStatusTracker.HealthState h : FeatureStatusTracker.getHealthStatus().values())
            if (h == FeatureStatusTracker.HealthState.FAILED) failed++;
        if (failed == 0) return null;
        return createPlainMenuRow(context, R.drawable.m3_warn,
                quantity(context, R.plurals.menu_not_working, "menu_not_working", failed),
                () -> showHealth(context), I18n.t(context, R.string.menu_not_working_sub), null);
    }

    /** Label above a group of rows. */
    private static TextView sectionHeader(Context context, String text) {
        TextView header = new SectionHeader(context);
        header.setText(text == null ? "" : stripEdgeEmoji(text));
        header.setTextColor(accent());
        header.setTextSize(LABEL_SP);
        header.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        header.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        header.setPadding(dp(context, 4), dp(context, 18), dp(context, 4), dp(context, 8));
        header.setAccessibilityHeading(true);
        return header;
    }

    @SuppressLint("AppCompatCustomView")
    private static final class SectionHeader extends TextView {
        SectionHeader(Context context) { super(context); }
    }

    private static final class Spacer extends View {
        Spacer(Context context) { super(context); }
    }

    /**
     * Content of a page: groups and single rows under each other. Rows added without a group are
     * joined into one, so a section builder may add either.
     */
    private static final class SectionLayout extends LinearLayout {
        SectionLayout(Context context) {
            super(context);
            setOrientation(VERTICAL);
        }

        private static boolean isRow(View v) {
            return v instanceof ToggleRow || v instanceof ActionRow || v instanceof RadioRow;
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            View prev = null;
            boolean gap = false; // a spacer ends the run of rows before it
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                if (v instanceof Spacer) { gap = true; continue; }
                boolean row = isRow(v);
                if (row || v instanceof ps.reso.instaeclipse.ui.kit.RowGroup) {
                    boolean joined = row && !gap && prev != null && isRow(prev);
                    ((LayoutParams) v.getLayoutParams()).topMargin = dp(getContext(),
                            joined ? 3 : prev == null ? 4 : prev instanceof SectionHeader ? 0 : 16);
                    if (row) ps.reso.instaeclipse.ui.kit.RowGroup.shape(v, C_CARD, C_HIGH, !joined, !joinsNext(i));
                }
                prev = v;
                gap = false;
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        private boolean joinsNext(int i) {
            for (int n = i + 1; n < getChildCount(); n++) {
                View next = getChildAt(n);
                if (next.getVisibility() != GONE) return isRow(next);
            }
            return false;
        }
    }

    /** A section's row in the menu: icon, name, how many switches are on. */
    private static View menuRow(Context context, int iconRes, int labelRes, String key, Runnable onClick, String count) {
        LinearLayout row = createPlainMenuRow(context, iconRes, I18n.t(context, labelRes), onClick, null, key);
        // The section keeps its pill while one of its new switches hasn't been seen.
        String[] flags = SECTION_FLAGS.get(key);
        if (flags != null) {
            java.util.List<String> fresh = new java.util.ArrayList<>();
            for (String f : flags) if (NEW_FLAGS.contains(f)) fresh.add(f);
            withNew(context, row, flagsHaveNew(fresh));
        }
        if (count != null && !count.equals(I18n.t(context, R.string.feat_count_off))) {
            TextView end = new TextView(context);
            end.setText(count);
            end.setTextColor(accent());
            end.setTextSize(LABEL_SP);
            end.setMaxWidth(dp(context, 140)); // a long count may not squeeze the name away
            end.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(context, 12));
            row.addView(end, row.getChildCount() - 1, lp);
        }
        return row;
    }

    /** "N on" / "Off" for a category, read live from FeatureFlags (counted every time the menu opens). */
    private static String onCount(Context context, String... flagNames) {
        return onCount(context, 0, flagNames);
    }

    /** Navigation: the switch count, plus "· Tab order changed" when the tab order isn't Instagram's. */
    private static String navCount(Context context) {
        String base = sectionCount(context, "navigation", "hideTabHome", "hideTabReels", "hideTabCreate", "hideTabMessages",
                "hideTabActivity", "hideTabProfile", "disableSwipeToCamera", "backLeavesHome");
        return ps.reso.instaeclipse.mods.ui.DistractionFreeUIHook.isCustomTabOrder(FeatureFlags.navTabOrder)
                ? base + " · " + I18n.t(context, R.string.nav_tab_order_changed) : base;
    }

    private static String onCount(Context context, int extra, String... flagNames) {
        int on = extra;
        for (String name : flagNames) {
            try {
                java.lang.reflect.Field f = FeatureFlags.class.getField(name);
                if (f.getType() == boolean.class && f.getBoolean(null) && FeatureSupport.isSupported(name)) on++;
            } catch (NoSuchFieldException e) {
                // Catalog features (snake_case keys) live in FeatureCatalog, not on FeatureFlags.
                ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry c = ps.reso.instaeclipse.utils.feature.FeatureCatalog.entry(name);
                if (c != null && c.type == ps.reso.instaeclipse.utils.feature.FeatureCatalog.Type.BOOL
                        && ps.reso.instaeclipse.utils.feature.FeatureCatalog.on(name)) on++;
            } catch (Throwable ignored) {}
        }
        return on > 0 ? I18n.t(context, R.string.feat_count_on, on) : I18n.t(context, R.string.feat_count_off);
    }

    // ==== SECTION COUNTS FROM RENDERED ROWS ====
    // A section's "N on" is counted from the ToggleRows its builder actually rendered:
    // builders register their layout (registerSectionToggleRows) before showing, and the
    // count reads isChecked() on those same rows. Enable-all / mode masters are controls,
    // not features, and are excluded (mirrors the companion count definition). The flag
    // lists passed to sectionCount are the cold-start fallback before a section is first
    // built; they must list exactly the section's rendered feature toggles.

    private static final java.util.Map<String, java.util.List<ToggleRow>> SECTION_TOGGLE_ROWS =
            new java.util.HashMap<>();

    private static void registerSectionToggleRows(String sectionId, View root) {
        java.util.List<ToggleRow> rows = new java.util.ArrayList<>();
        collectToggleRows(root, rows);
        if (!rows.isEmpty()) SECTION_TOGGLE_ROWS.put(sectionId, rows);
    }

    private static void collectToggleRows(View v, java.util.List<ToggleRow> out) {
        if (v instanceof ToggleRow && !((ToggleRow) v).isCountExcluded()) out.add((ToggleRow) v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectToggleRows(g.getChildAt(i), out);
        }
    }

    /** Ghost mode row: the same count as its page header (main protections only), so "2 on" never sits beside "All protections off". */
    private static String ghostCount(Context context, String sectionId, String... flagNames) {
        SECTION_FLAGS.put(sectionId, flagNames);
        int on = ps.reso.instaeclipse.utils.ghost.GhostPolicy.activeProtectionCount();
        return on > 0 ? I18n.t(context, R.string.feat_count_on, on) : I18n.t(context, R.string.feat_count_off);
    }

    private static String sectionCount(Context context, String sectionId, String... flagNames) {
        return sectionCount(context, sectionId, 0, flagNames);
    }

    /** The switches each main-menu row counts (recorded by sectionCount), for the row's "New" pill. */
    private static final java.util.Map<String, String[]> SECTION_FLAGS = new java.util.concurrent.ConcurrentHashMap<>();

    private static String sectionCount(Context context, String sectionId, int extra, String... flagNames) {
        SECTION_FLAGS.put(sectionId, flagNames);
        java.util.List<ToggleRow> rows = SECTION_TOGGLE_ROWS.get(sectionId);
        if (rows != null && !rows.isEmpty()) {
            int on = extra;
            for (ToggleRow r : rows) if (r.isChecked() && !r.isUnsupported()) on++;
            return on > 0 ? I18n.t(context, R.string.feat_count_on, on) : I18n.t(context, R.string.feat_count_off);
        }
        return onCount(context, extra, flagNames);
    }

    // ==== FLAG-BOUND ROWS ====
    // Rows bound to a FeatureFlags boolean by field name (read/written by reflection, like onCount),
    // so a menu is just a list of rows and no index→flag switch has to be kept in step with it.

    private static boolean flagValue(String flag) {
        try {
            return FeatureFlags.class.getField(flag).getBoolean(null);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void setFlagValue(String flag, boolean value) {
        try {
            FeatureFlags.class.getField(flag).setBoolean(null, value);
        } catch (Throwable ignored) {}
    }

    /** Switch for FeatureFlags.{flag}: toggling sets the flag, saves, then runs {@code after} (may be null). */
    private static ToggleRow flagSwitch(Context context, int iconRes, String accentHex, int labelRes, String flag, Runnable after) {
        ToggleRow row = createSwitch(context, iconRes, accentHex, restartLabel(context, I18n.t(context, labelRes), flag), flagValue(flag));
        tagRowFlag(row, flag);
        if (NEW_FLAGS.contains(flag) && pillOnce(row, flag)) row.markNew();
        row.setOnCheckedChangeListener((b, checked) -> {
            setFlagValue(flag, checked);
            SettingsManager.saveAllFlags();
            if (after != null) after.run();
        });
        return ifSupported(context, row, flag);
    }

    /** Greys {@code row} out, with the reason, when this Instagram version has nothing for {@code setting}. */
    private static ToggleRow ifSupported(Context context, ToggleRow row, String setting) {
        tagRowFlag(row, setting);
        if (!FeatureSupport.isSupported(setting)) row.setUnsupported(I18n.t(context, R.string.feature_unsupported));
        return row;
    }

    /** The same for a row that opens something. */
    private static View actionIfSupported(Context context, View row, String setting) {
        if (FeatureSupport.isSupported(setting)) return row;
        TextView title = (TextView) findFirstText(row);
        if (title != null) {
            title.setText(title.getText() + "\n" + I18n.t(context, R.string.feature_unsupported));
            title.setTextColor(C_TEXT2);
        }
        row.setEnabled(false);
        return row;
    }

    /** FeatureFlags switches added in this release (catalog entries carry their own "since"). */
    static final java.util.Set<String> NEW_FLAGS = ps.reso.instaeclipse.utils.feature.NewSeen.NEW_FLAGS;

    /** Appends "Restart Instagram to apply" for features that only install at startup. */
    private static String restartLabel(Context context, String label, String flag) {
        return ps.reso.instaeclipse.utils.feature.RestartRequired.withNote(
                label, flag, I18n.t(context, R.string.ig_feat_restart_needed));
    }

    private static ToggleRow flagSwitch(Context context, int iconRes, String accentHex, int labelRes, String flag) {
        return flagSwitch(context, iconRes, accentHex, labelRes, flag, null);
    }

    /** Greys {@code row} out with a reason when this Android version is older than {@code minSdk}. */
    private static ToggleRow needsSdk(Context context, ToggleRow row, int minSdk, int reason) {
        if (android.os.Build.VERSION.SDK_INT < minSdk) {
            row.setSummary(I18n.t(context, reason));
            row.setEnabled(false);
        }
        return row;
    }
    /** Switch for an Extras feature, with the label and icon from its ExtrasFeatures entry. */
    private static ToggleRow extraSwitch(Context context, String accentHex, String flag, Runnable after) {
        ExtrasFeatures.Entry e = ExtrasFeatures.entry(flag);
        return flagSwitch(context, e.icon, accentHex, e.label, flag, after);
    }

    private static ToggleRow extraSwitch(Context context, String accentHex, String flag) {
        return extraSwitch(context, accentHex, flag, null);
    }

    /**
     * Adds the "Enable/Disable all" master switch plus a card holding {@code rows} to layout. The
     * master flips every row (each row's own listener sets its flag); any row change re-syncs it.
     * Returns the card so a menu can append extra rows to it.
     */
    private static LinearLayout addMasterGroup(Context context, LinearLayout layout, ToggleRow... rows) {
        ToggleRow master = createSwitch(context, I18n.t(context, R.string.ig_dialog_enable_disable_all), areAllEnabled(rows));
        master.markCountExcluded();
        CompoundButton.OnCheckedChangeListener flipAll = (b, checked) -> {
            for (ToggleRow r : rows) r.setChecked(checked);
        };
        master.setOnCheckedChangeListener(flipAll);
        for (ToggleRow r : rows) {
            r.addOnCheckedChangeListener((b, checked) -> {
                master.setOnCheckedChangeListener(null);
                master.setChecked(areAllEnabled(rows));
                master.setOnCheckedChangeListener(flipAll);
            });
        }

        layout.addView(createDivider(context));
        layout.addView(createEnableAllSwitch(context, master));
        layout.addView(createDivider(context));
        LinearLayout group = cardOf(context, rows);
        layout.addView(group);
        return group;
    }

    /** A grouped card holding the given rows. */
    private static LinearLayout cardOf(Context context, View... rows) {
        LinearLayout group = card(context);
        for (View r : rows) group.addView(r);
        return group;
    }

    /** InstaEclipse's version, with the over-the-air update when one is running. */
    private static String moduleVersion(Context context) {
        return ps.reso.instaeclipse.ota.OtaVersion.running(context);
    }

    private static String hostVersion(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** Which enabled features hooked on this Instagram version, and why the others did not. */
    private static void showHealth(Context context) {
        java.util.Map<String, FeatureStatusTracker.HealthState> health = FeatureStatusTracker.getHealthStatus();
        if (ps.reso.instaeclipse.utils.toast.CustomToast.showFeatureDetails(context, health)) return;
        java.util.List<String> runtime = new java.util.ArrayList<>();
        java.util.List<String> installed = new java.util.ArrayList<>();
        java.util.List<String> unverified = new java.util.ArrayList<>();
        java.util.List<String> failed = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, FeatureStatusTracker.HealthState> e : health.entrySet()) {
            String label = FeatureStatusTracker.getLabel(context, e.getKey());
            switch (e.getValue()) {
                case RUNTIME_OBSERVED: runtime.add(label); break;
                case INSTALLED: installed.add(label); break;
                case FAILED: failed.add(label + ": " + FeatureStatusTracker.getFailureReason(e.getKey())); break;
                case NOT_EXERCISED:
                default: unverified.add(label); break;
            }
        }
        java.util.Collections.sort(runtime);
        java.util.Collections.sort(installed);
        java.util.Collections.sort(unverified);
        java.util.Collections.sort(failed);
        StringBuilder msg = new StringBuilder(I18n.t(context, R.string.menu_health_note));
        appendHealthGroup(msg, I18n.t(context, R.string.menu_health_short_failed) + " (" + failed.size() + ")", failed);
        appendHealthGroup(msg, I18n.t(context, R.string.menu_health_short_runtime) + " (" + runtime.size() + ")", runtime);
        appendHealthGroup(msg, I18n.t(context, R.string.menu_health_short_installed) + " (" + installed.size() + ")", installed);
        appendHealthGroup(msg, I18n.t(context, R.string.menu_health_short_unverified) + " (" + unverified.size() + ")", unverified);
        showSimpleDialog(context, I18n.t(context, R.string.menu_health_title), msg.toString());
    }

    private static void appendHealthGroup(StringBuilder out, String heading, java.util.List<String> rows) {
        if (rows.isEmpty()) return;
        out.append("\n\n").append(heading);
        for (String row : rows) out.append("\n•  ").append(row);
    }

    /** Icon, name and an optional second line; opens something. */
    private static LinearLayout createPlainMenuRow(Context context, int iconRes, String label,
                                                   Runnable onClick, String subtitleText, String menuKey) {
        ActionRow row = new ActionRow(context);
        int area = areaColor(menuKey);
        View icon = glyph(context, iconRes, "", area == 0 ? accent() : area, 24);
        int side = dp(context, area == 0 ? 24 : 36);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(side, side);
        if (area == 0) {
            ilp.setMarginEnd(dp(context, 16));
        } else {
            int pad = dp(context, 8);
            icon.setPadding(pad, pad, pad, pad);
            icon.setBackground(roundedColor((area & 0x00FFFFFF) | 0x1F000000, dp(context, 11)));
            ilp.setMarginEnd(dp(context, 14));
            row.setPaddingRelative(dp(context, 14), dp(context, 10), dp(context, 16), dp(context, 10));
        }
        row.addView(icon, ilp);
        View texts = rowTitle(context, label);
        if (subtitleText != null) {
            LinearLayout lines = new LinearLayout(context);
            lines.setOrientation(LinearLayout.VERTICAL);
            lines.addView(texts);
            TextView sub = new TextView(context);
            sub.setText(subtitleText);
            sub.setTextColor(C_TEXT2);
            sub.setTextSize(LABEL_SP);
            sub.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            lines.addView(sub);
            texts = lines;
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(chevron(context));
        row.setOnClickListener(v -> ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            currentMenu = menuKey;
            onClick.run();
        }));
        return row;
    }

    /** Category icon tint: unified single accent matching DESIGN.md; 0 for non-category rows. */
    private static int areaColor(String menuKey) {
        return menuKey == null ? 0 : accent();
    }

    private static TextView rowTitle(Context context, String label) {
        TextView title = new TextView(context);
        title.setText(stripEdgeEmoji(label));
        title.setTextColor(C_TEXT);
        title.setTextSize(ROW_TITLE_SP);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return title;
    }

    private static boolean rtl(Context context) {
        return context.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    private static View chevron(Context context) {
        View v = glyph(context, R.drawable.m3_go, "", C_TEXT2, 24);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24));
        lp.setMarginStart(dp(context, 8));
        v.setLayoutParams(lp);
        return v;
    }

    /** A row that does something when tapped. */
    private static final class ActionRow extends LinearLayout {
        ActionRow(Context context) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(context, 56));
            setPaddingRelative(dp(context, 20), dp(context, 12), dp(context, 16), dp(context, 12));
            setBackground(rowRipple(context, dp(context, 6)));
            setClickable(true);
            setFocusable(true);
        }

        @Override public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
    }

    private static GradientDrawable roundedColor(int color, int radiusDp) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            GradientDrawable d = new GradientDrawable();
            d.setColor(color);
            d.setCornerRadius(radiusDp);
            return d;
        });
    }

    // Matches a run of emoji-ish codepoints (Unicode "Symbol, Other"/"Symbol, Modifier" plus
    // variation selectors and ZWJ) anchored to either end of the string, with any adjoining
    // whitespace. \p{So} covers the vast majority of emoji; the rest are combining marks used
    // alongside them (skin tone modifiers, VS16, ZWJ for multi-part emoji).
    private static final java.util.regex.Pattern LEADING_EMOJI =
            java.util.regex.Pattern.compile("^[\\p{So}\\p{Sk}\\u200D\\uFE0F]+\\s*");
    private static final java.util.regex.Pattern TRAILING_EMOJI =
            java.util.regex.Pattern.compile("\\s*[\\p{So}\\p{Sk}\\u200D\\uFE0F]+$");

    private static String stripEdgeEmoji(String text) {
        String stripped = LEADING_EMOJI.matcher(text).replaceFirst("");
        stripped = TRAILING_EMOJI.matcher(stripped).replaceFirst("");
        return stripped.trim();
    }


    public static void showGhostQuickToggleOptions(Context context) {
        refreshColors();
        showGhostQuickToggleOptions(context, null);
    }

    private static void showGhostQuickToggleOptions(Context context, Runnable onDismiss) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                () -> showGhostQuickToggleOptionsImpl(context, onDismiss));
    }

    private static void showGhostQuickToggleOptionsImpl(Context context, Runnable onDismiss) {
        LinearLayout layout = createSwitchLayout(context);

        final String[] keys = {
                "quickToggleSpoofLastSeen",
                "quickToggleSeen",
                "quickToggleTyping",
                "quickToggleSecretVoice",
                "quickToggleBlendVisits",
                "quickToggleStory",
                "quickToggleLive",
                "quickToggleScreenshot",
                "quickToggleAllowScreenshots",
                "quickToggleViewOnce",
                "quickToggleUnlimitedReplays",
                "quickTogglePermanentView",
                "quickToggleEphemeral"
        };

        ToggleRow[] toggleSwitches = new ToggleRow[]{
                ifSupported(context, createSwitch(context, R.drawable.ic_ui_eye_off, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_spoof_last_seen), FeatureFlags.quickToggleSpoofLastSeen), "quickToggleSpoofLastSeen"),
                ifSupported(context, createSwitch(context, R.drawable.ic_eye_off, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_hide_seen), FeatureFlags.quickToggleSeen), "quickToggleSeen"),
                ifSupported(context, createSwitch(context, R.drawable.ic_chat, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_hide_typing), FeatureFlags.quickToggleTyping), "quickToggleTyping"),
                ifSupported(context, createSwitch(context, R.drawable.ic_mic, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_secret_voice), FeatureFlags.quickToggleSecretVoice), "quickToggleSecretVoice"),
                ifSupported(context, createSwitch(context, R.drawable.ic_ui_chat, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_hide_blend_visits), FeatureFlags.quickToggleBlendVisits), "quickToggleBlendVisits"),
                ifSupported(context, createSwitch(context, R.drawable.ic_story_ring, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_hide_story_seen), FeatureFlags.quickToggleStory), "quickToggleStory"),
                ifSupported(context, createSwitch(context, R.drawable.ic_live, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_hide_live_seen), FeatureFlags.quickToggleLive), "quickToggleLive"),
                ifSupported(context, createSwitch(context, R.drawable.ic_camera, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_disable_screenshot), FeatureFlags.quickToggleScreenshot), "quickToggleScreenshot"),
                ifSupported(context, createSwitch(context, R.drawable.ic_camera, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_allow_screenshots), FeatureFlags.quickToggleAllowScreenshots), "quickToggleAllowScreenshots"),
                ifSupported(context, createSwitch(context, R.drawable.ic_eye_off, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_hide_view_once), FeatureFlags.quickToggleViewOnce), "quickToggleViewOnce"),
                ifSupported(context, createSwitch(context, R.drawable.ic_eye, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_unlimited_replays), FeatureFlags.quickToggleUnlimitedReplays), "quickToggleUnlimitedReplays"),
                ifSupported(context, createSwitch(context, R.drawable.ic_eye, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_permanent_view), FeatureFlags.quickTogglePermanentView), "quickTogglePermanentView"),
                ifSupported(context, createSwitch(context, R.drawable.ic_timer, A_PRIVACY, I18n.t(context, R.string.ig_dialog_quick_keep_ephemeral), FeatureFlags.quickToggleEphemeral), "quickToggleEphemeral")
        };

        ToggleRow enableAllSwitch = createSwitch(context, I18n.t(context, R.string.ig_dialog_enable_disable_all), areAllEnabled(toggleSwitches));
        CompoundButton.OnCheckedChangeListener flipAll = (buttonView, isChecked) -> {
            for (ToggleRow s : toggleSwitches) s.setChecked(isChecked);
        };
        enableAllSwitch.setOnCheckedChangeListener(flipAll);

        for (int i = 0; i < toggleSwitches.length; i++) {
            final String flagKey = keys[i];
            toggleSwitches[i].setOnCheckedChangeListener((buttonView, isChecked) -> {
                enableAllSwitch.setOnCheckedChangeListener(null);
                enableAllSwitch.setChecked(areAllEnabled(toggleSwitches));
                enableAllSwitch.setOnCheckedChangeListener(flipAll);

                setQuickToggleFlag(flagKey, isChecked);
                SettingsManager.saveAllFlags();

                Activity activity = UIHookManager.getCurrentActivity();
                if (activity != null) {
                    GhostEmojiManager.addGhostEmojiNextToInbox(activity, GhostModeUtils.isGhostModeActive());
                }
            });
        }

        layout.addView(createDivider(context));
        layout.addView(createEnableAllSwitch(context, enableAllSwitch));
        layout.addView(createDivider(context));
        layout.addView(cardOf(context, (View[]) toggleSwitches));

        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_quick_toggle), layout, () -> {
            if (onDismiss != null) onDismiss.run();
        });
    }

    private static boolean getQuickToggleFlag(String key) {
        try {
            return FeatureFlags.class.getField(key).getBoolean(null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void setQuickToggleFlag(String key, boolean value) {
        try {
            FeatureFlags.class.getField(key).setBoolean(null, value);
        } catch (Throwable ignored) {}
    }


    /** Separates two groups of rows. */
    private static View createDivider(Context context) {
        View divider = new Spacer(context);
        divider.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0));
        return divider;
    }

    /** Rounded ripple for any tappable row; falls back to a pressed-state drawable if unavailable. */
    private static Drawable rowRipple(Context ctx, int cornerPx) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            try {
                GradientDrawable mask = new GradientDrawable();
                mask.setColor(Color.WHITE);
                mask.setCornerRadius(cornerPx);
                return new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(C_HIGH), null, mask);
            } catch (Throwable t) {
                StateListDrawable sld = new StateListDrawable();
                sld.addState(new int[]{android.R.attr.state_pressed}, roundedColor(C_HIGH, cornerPx));
                sld.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
                return sld;
            }
        });
    }

    /** A group of rows; the group gives each row its background and corners. */
    private static LinearLayout card(Context ctx) {
        LinearLayout group = new ps.reso.instaeclipse.ui.kit.RowGroup(ctx, C_CARD, C_HIGH);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 16);
        group.setLayoutParams(lp);
        return group;
    }

    /**
     * Clears the application's cache and restarts it.
     * Works for any package name this module is running in.
     *
     * @param context The application context.
     */
    private static void restartApp(Context context) {
        try {
            String packageName = context.getPackageName();
            Intent launchIntent = context.getPackageManager().getLaunchIntentForPackage(packageName);

            if (launchIntent != null) {
                clearAppCache(context);
                ps.reso.instaeclipse.utils.core.RestartActivity.restartHost(context);
            } else {
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_restart_not_found), Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            String packageName = context.getPackageName();
            ModuleLog.line("InstaEclipse: Restart failed for " + packageName + " - " + e.getMessage());
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_restart_failed, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Clears the cache directory for the current application.
     *
     * @param context The application context.
     */
    private static void clearAppCache(Context context) {
        try {
            File cacheDir = context.getCacheDir();
            if (cacheDir != null && cacheDir.isDirectory()) {
                deleteRecursive(cacheDir);
                ModuleLog.line("InstaEclipse: Cache cleared for " + context.getPackageName());
            } else {
                ModuleLog.line("InstaEclipse: Cache directory not found for " + context.getPackageName());
            }
        } catch (Exception e) {
            ModuleLog.line("InstaEclipse: Failed to clear cache for " + context.getPackageName() + " - " + e.getMessage());
        }
    }

    /**
     * Recursively deletes a file or directory.
     *
     * @param fileOrDirectory The file or directory to delete.
     */
    private static void deleteRecursive(File fileOrDirectory) {
        if (fileOrDirectory.isDirectory()) {
            File[] children = fileOrDirectory.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        // A direct result for a file or an empty directory
        fileOrDirectory.delete();
    }


    // ==== SECTIONS ====

    @SuppressLint("SetTextI18n")
    /** Launches Instagram's developer settings; needs Developer mode on and a restart to apply. */
    private static void openInstagramDevOptions(Context context) {
        if (!FeatureFlags.isDevEnabled) {
            showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_dev_open_ig),
                    I18n.t(context, R.string.ig_dialog_dev_open_ig_needs_dev));
            return;
        }
        Activity activity = UIHookManager.getCurrentActivity();
        if (activity == null || activity.isFinishing()) {
            showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_instagram_not_ready));
            return;
        }
        // Instagram's own launcher first (loads the devoptions module, then pushes the screen);
        // the deep link is the fallback, its gate is forced open by DevOptionsLauncher too.
        if (ps.reso.instaeclipse.mods.devops.DevOptionsLauncher.open(activity)) {
            dismissMenuForInstagramScreen();
            return;
        }
        try {
            ModuleLog.line("(InstaEclipse | DevOptionsLaunch): falling back to instagram://settings_devoptions");
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("instagram://settings_devoptions"));
            i.setPackage(activity.getPackageName());
            activity.startActivity(i);
            dismissMenuForInstagramScreen();
        } catch (Throwable t) {
            ModuleLog.line("InstaEclipse | ❌ Failed to open Instagram developer options: " + t);
            showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_unable_open_ui));
        }
    }

    /** Closes the module menu so a screen Instagram opens behind it is visible. */
    private static void dismissMenuForInstagramScreen() {
        if (currentDialog != null) {
            try { currentDialog.dismiss(); } catch (Exception ignored) {}
            currentDialog = null;
        }
    }

    private static void showDevOptions(Context context) {
        currentMenu = "dev";
        LinearLayout layout = createSwitchLayout(context);

        // Developer Mode Switch
        ToggleRow devModeSwitch = ifSupported(context, createSwitch(context, R.drawable.ic_terminal, A_PRIMARY, I18n.t(context, R.string.ig_dialog_dev_enable), FeatureFlags.isDevEnabled), "isDevEnabled");
        devModeSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            FeatureFlags.isDevEnabled = isChecked;
            SettingsManager.saveAllFlags();
        });

        layout.addView(devModeSwitch);
        layout.addView(createDivider(context));

        // Opens Instagram's own internal developer settings (deep link settings_devoptions). The
        // screen is an on-demand module that Instagram may download the first time it opens.
        layout.addView(withNew(context, createActionRow(context, R.drawable.ic_ui_external,
                I18n.t(context, R.string.ig_dialog_dev_open_ig), A_PRIMARY, v -> openInstagramDevOptions(context)), "row:igDevOptions"));

        layout.addView(createActionRow(context, R.drawable.ic_download, I18n.t(context, R.string.ig_dialog_dev_import), A_SUCCESS, v -> {
            Activity instagramActivity = UIHookManager.getCurrentActivity();
            if (instagramActivity != null && !instagramActivity.isFinishing()) {
                Intent importIntent = new Intent();
                importIntent.setComponent(new ComponentName("ps.reso.instaeclipse", "ps.reso.instaeclipse.mods.devops.config.JsonImportActivity"));
                importIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                importIntent.putExtra("target_package", context.getPackageName());
                try {
                    ps.reso.instaeclipse.utils.ipc.CompanionBridge.launchActivity(instagramActivity, importIntent);
                } catch (Exception e) {
                    ModuleLog.line("InstaEclipse | ❌ Failed to start JsonImportActivity: " + e.getMessage());
                    showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_unable_open_ui));
                }
            } else {
                showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_instagram_not_ready));
            }
        }));

        layout.addView(createActionRow(context, R.drawable.ic_upload, I18n.t(context, R.string.ig_dialog_dev_export), A_PRIMARY, v -> {
            Activity instagramActivity = UIHookManager.getCurrentActivity();
            if (instagramActivity != null && !instagramActivity.isFinishing()) {
                try {
                    File source = new File(context.getFilesDir(), "mobileconfig/mc_overrides.json");
                    if (!source.exists()) {
                        showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_mc_overrides_not_found));
                        return;
                    }
                    String json;
                    try (java.io.InputStream input = new java.io.FileInputStream(source)) {
                        json = ps.reso.instaeclipse.utils.ipc.BrokerPayload.readConfig(input);
                    }
                    Intent exportIntent = new Intent();
                    exportIntent.setComponent(new ComponentName("ps.reso.instaeclipse", "ps.reso.instaeclipse.mods.devops.config.JsonExportActivity"));
                    exportIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    exportIntent.putExtra("json_content", json);
                    ps.reso.instaeclipse.utils.ipc.CompanionBridge.launchActivity(instagramActivity, exportIntent);
                } catch (Exception e) {
                    showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_failed_read_config, e.getMessage()));
                }
            } else {
                showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_instagram_not_ready));
            }
        }));

        layout.addView(createActionRow(context, R.drawable.ic_restart, I18n.t(context, R.string.ig_dialog_dev_restore_default_config), A_MEDIA, v -> {
            IeDialog dlg = new IeDialog(context)
                    .title(I18n.t(context, R.string.ig_dialog_dev_restore_default_config))
                    .message(I18n.t(context, R.string.ig_dialog_dev_restore_default_config_confirm));
            dlg.secondary(I18n.t(context, R.string.ig_dialog_cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_dialog_yes), () ->
                    ConfigManager.restoreDefaultConfig(context, Module.moduleSourceDir));
            dlg.show();
        }));

        layout.addView(createDivider(context));

        ToggleRow buildExpiredSwitch = ifSupported(context, createSwitch(context, R.drawable.ic_block, A_DANGER, I18n.t(context, R.string.ig_dialog_dev_remove_build_expired), FeatureFlags.removeBuildExpiredPopup), "removeBuildExpiredPopup");
        buildExpiredSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            FeatureFlags.removeBuildExpiredPopup = isChecked;
            SettingsManager.saveAllFlags();
        });
        layout.addView(buildExpiredSwitch);

        // Save current dev mode flag when dialog is closed
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_dev_options), layout, SettingsManager::saveAllFlags);
    }

    /** Viewer for the persistent Unsent Messages log (captured by KeepUnsentMessagesHook). */
    public static void showThreadUnsent(Context context, String threadId) { showThreadUnsent(context, threadId, null); }

    /** Port: {@code onBack} variant. InstaEclipse's section-dialog back stack handles Back,
     *  so this delegates to the 3-arg viewer (the callback is accepted for API compatibility). */
    public static void showThreadUnsent(Context context, String threadId, String chatName, Runnable onBack) {
        refreshColors();
        showThreadUnsent(context, threadId, chatName);
    }

    /** A typed count, or -1 (keep the real one) when empty or not a number. (Port) */
    public static int parseSpoofCount(String s) {
        try {
            long v = Long.parseLong(s.trim());
            return v < 0 ? -1 : (int) Math.min(v, Integer.MAX_VALUE);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Styled per-thread Unsent Messages viewer, opened from the in-thread bin button. */
    public static void showThreadUnsent(Context context, String threadId, String chatName) {
        refreshColors();
        openLocked(context, "unsent_lock", () -> ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                () -> showThreadUnsentImpl(context, threadId, chatName)));
    }

    private static void showThreadUnsentImpl(Context context, String threadId, String chatName) {
        LinearLayout layout = createSwitchLayout(context);

        // Never widen to every chat: an unknown thread (null) shows only the entries that were
        // logged without a chat, so one chat's unsent messages can't appear inside another.
        final java.util.List<ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry> entries =
                ps.reso.instaeclipse.utils.ghost.UnsentLog.getForThread(threadId != null ? threadId : "");

        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault());
        final String who = (chatName != null && !chatName.trim().isEmpty()) ? chatName.trim()
                : (threadId != null ? threadId : "unknown");

        if (!entries.isEmpty()) {
            layout.addView(createActionRow(context, R.drawable.ic_upload, I18n.t(context, R.string.ig_dialog_unsent_export), A_PRIMARY, v -> {
                String path = exportUnsentJson(context, who, entries);
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, path != null
                        ? I18n.t(context, R.string.ig_dialog_unsent_exported, path)
                        : I18n.t(context, R.string.ig_toast_download_failed, "export"), Toast.LENGTH_LONG).show();
            }));
            layout.addView(createActionRow(context, R.drawable.ic_delete, I18n.t(context, R.string.ig_dialog_unsent_clear), A_DANGER, v -> {
                try {
                    IeDialog dlg = new IeDialog(context)
                            .title(I18n.t(context, R.string.ig_dialog_unsent_clear))
                            .message(I18n.t(context, R.string.ig_dialog_unsent_clear_confirm));
                    dlg.secondary(context.getString(android.R.string.cancel), null);
                    dlg.primary(I18n.t(context, R.string.ig_dialog_unsent_clear_yes), () -> {
                        ps.reso.instaeclipse.utils.ghost.UnsentLog.clearThread(threadId != null ? threadId : "");
                        ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_unsent_cleared), Toast.LENGTH_SHORT).show();
                        showThreadUnsent(context, threadId, who);
                    });
                    dlg.show();
                } catch (Throwable ignored) {}
            }));
            layout.addView(createDivider(context));
        }

        if (entries.isEmpty()) {
            layout.addView(createInfoSection(context, I18n.t(context, R.string.ig_dialog_unsent_title),
                    I18n.t(context, R.string.ig_dialog_unsent_empty)));
        } else {
            // One card per deleted message: sender (accent) and time on top, text below.
            for (int i = 0; i < entries.size(); i++) {
                ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry e = entries.get(i);
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);
                int pad = dp(context, 20);
                row.setPadding(pad, dp(context, 12), pad, dp(context, 4));
                row.setBackground(roundedColor(C_CARD, dp(context, 24)));

                LinearLayout meta = new LinearLayout(context);
                meta.setGravity(Gravity.CENTER_VERTICAL);
                TextView sender = new TextView(context);
                sender.setText(e.own ? I18n.t(context, R.string.unsent_you) : e.sender);
                if (e.sender.isEmpty() && !e.own) sender.setVisibility(View.GONE);
                sender.setTextColor(accent());
                sender.setTextSize(FOOTNOTE_SP);
                sender.setTypeface(Typeface.DEFAULT_BOLD);
                sender.setSingleLine(true);
                sender.setEllipsize(android.text.TextUtils.TruncateAt.END);
                meta.addView(sender, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView when = new TextView(context);
                when.setText(fmt.format(new java.util.Date(e.time)));
                when.setTextColor(C_TEXT2);
                when.setTextSize(CAPTION_SP);
                when.setPadding(e.sender.isEmpty() && !e.own ? 0 : dp(context, 8), 0, 0, 0);
                meta.addView(when);

                TextView body = new TextView(context);
                body.setText(e.text);
                body.setTextColor(C_TEXT);
                body.setTextSize(BODY_SP);
                body.setPadding(0, dp(context, 5), 0, 0);
                body.setTextIsSelectable(true);
                row.addView(meta);
                row.addView(body);
                addUnsentMedia(context, row, e);

                row.addView(createActionRow(context, R.drawable.ic_delete,
                        I18n.t(context, R.string.ie_unsent_remove_copy), A_DANGER, v -> {
                    IeDialog confirmation = new IeDialog(context)
                            .title(I18n.t(context, R.string.ie_unsent_remove_copy))
                            .message(I18n.t(context, R.string.ie_unsent_remove_copy_confirm));
                    confirmation.secondary(context.getString(android.R.string.cancel), null);
                    confirmation.primary(I18n.t(context, R.string.ie_unsent_remove_copy), () -> {
                                ps.reso.instaeclipse.utils.ghost.UnsentLog.RemovalResult result =
                                        ps.reso.instaeclipse.utils.ghost.UnsentLog.removeEntry(e);
                                int notice = result == ps.reso.instaeclipse.utils.ghost.UnsentLog.RemovalResult.REMOVED
                                        ? R.string.ie_unsent_copy_removed
                                        : result == ps.reso.instaeclipse.utils.ghost.UnsentLog.RemovalResult.STALE
                                        ? R.string.ie_unsent_copy_stale : R.string.ie_unsent_copy_remove_failed;
                                if (result != ps.reso.instaeclipse.utils.ghost.UnsentLog.RemovalResult.FAILED)
                                    layout.removeView(row);
                                ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                                        I18n.t(context, notice), Toast.LENGTH_SHORT).show();
                            });
                    confirmation.show();
                }));
                row.getChildAt(row.getChildCount() - 1).setPadding(0, 0, 0, 0); // in line with the text above

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, i == 0 ? dp(context, 4) : dp(context, 8), 0, 0);
                layout.addView(row, lp);
            }
        }

        showSectionDialog(context, who != null && !who.isEmpty() ? who : I18n.t(context, R.string.ig_dialog_unsent_title), layout, () -> {});
    }

    /** The saved photo, video, voice message or GIF of an entry: a small picture and a row that opens it. */
    private static void addUnsentMedia(Context context, LinearLayout row, ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry e) {
        java.io.File file = ps.reso.instaeclipse.utils.ghost.UnsentMedia.file(e.media);
        if (file == null) return;
        boolean plays = file.getName().endsWith(".mp4") || file.getName().endsWith(".m4a") || file.getName().endsWith(".aac");
        Runnable open = () -> openCachedStory(context, new ps.reso.instaeclipse.utils.media.StoryCache.Entry(
                "unsent_" + e.time, e.sender, "", plays, file.getPath(), e.time, 0));
        if (!plays) try {
            android.graphics.BitmapFactory.Options small = new android.graphics.BitmapFactory.Options();
            small.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(file.getPath(), small);
            small.inSampleSize = Math.max(1, Math.max(small.outWidth, small.outHeight) / UNSENT_THUMB_PX);
            small.inJustDecodeBounds = false;
            android.graphics.Bitmap picture = android.graphics.BitmapFactory.decodeFile(file.getPath(), small);
            if (picture != null) {
                ImageView thumb = new ImageView(context);
                thumb.setImageBitmap(picture);
                thumb.setAdjustViewBounds(true);
                thumb.setMaxHeight(dp(context, 180));
                thumb.setScaleType(ImageView.ScaleType.FIT_START);
                thumb.setPadding(0, dp(context, 8), 0, 0);
                thumb.setOnClickListener(v -> open.run());
                row.addView(thumb);
            }
        } catch (Throwable ignored) {}
        View action = createActionRow(context, plays ? R.drawable.ic_movie : R.drawable.ic_ui_gallery,
                I18n.t(context, R.string.unsent_open_media), A_PRIMARY, v -> open.run());
        action.setPadding(0, 0, 0, 0);
        row.addView(action);
    }

    private static final int UNSENT_THUMB_PX = 720;

    /** Write the thread's unsent messages as JSON into Download/InstaEclipse/<chat>/ ; returns a
     *  display path, or null on failure. Uses MediaStore on API 29+, direct file otherwise. */
    private static String exportUnsentJson(Context context, String chatName,
                                           java.util.List<ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry> entries) {
        try {
            String safe = chatName.replaceAll("[^A-Za-z0-9._-]", "_");
            if (safe.length() > 40) safe = safe.substring(0, 40);
            String fileName = "unsent_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",
                    java.util.Locale.US).format(new java.util.Date()) + ".json";

            org.json.JSONObject root = new org.json.JSONObject();
            root.put("chat", chatName);
            root.put("exported_at", System.currentTimeMillis());
            org.json.JSONArray arr = new org.json.JSONArray();
            java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            for (ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry e : entries) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("time", e.time);
                o.put("time_iso", iso.format(new java.util.Date(e.time)));
                if (e.sender != null && !e.sender.isEmpty()) o.put("sender", e.sender);
                o.put("text", e.text);
                arr.put(o);
            }
            root.put("messages", arr);
            byte[] data = root.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String relDir = "Download/InstaEclipse/" + safe;

            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/json");
                cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, relDir);
                android.net.Uri uri = context.getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (java.io.OutputStream os = context.getContentResolver().openOutputStream(uri)) {
                        if (os != null) { os.write(data); os.flush(); }
                    }
                    return relDir + "/" + fileName;
                }
            }
            // Fallback: direct file into public Downloads.
            java.io.File dir = new java.io.File(
                    android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                    "InstaEclipse/" + safe);
            if (dir.exists() || dir.mkdirs()) {
                java.io.File out = new java.io.File(dir, fileName);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) { fos.write(data); }
                return out.getAbsolutePath();
            }
            return null;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | UnsentExport) ❌ " + t.getMessage());
            return null;
        }
    }

    private static void showUnsentSearch(Context context) {
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_unsent_search));
            android.widget.EditText query = dlg.input(I18n.t(context, R.string.ig_unsent_search_hint));
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_unsent_search_go), () -> showUnsentResults(context, query.getText().toString().trim()));
            dlg.show();
        } catch (Throwable ignored) {}
    }

    private static void showUnsentResults(Context context, String query) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                () -> showUnsentResultsImpl(context, query));
    }

    private static void showUnsentResultsImpl(Context context, String query) {
        LinearLayout layout = createSwitchLayout(context);
        String needle = query.toLowerCase(java.util.Locale.getDefault());
        java.util.List<ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry> hits = new java.util.ArrayList<>();
        java.util.Map<ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry, String> chats = new java.util.IdentityHashMap<>();
        for (ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry e : ps.reso.instaeclipse.utils.ghost.UnsentLog.getAll()) {
            String chat = ps.reso.instaeclipse.utils.ghost.ThreadNames.resolve(e.thread);
            if (chat == null || chat.isEmpty()) chat = e.sender;
            String hay = (e.text + " " + e.sender + " " + chat).toLowerCase(java.util.Locale.getDefault());
            if (needle.isEmpty() || hay.contains(needle)) {
                hits.add(e);
                chats.put(e, chat == null ? "" : chat);
            }
        }
        if (hits.isEmpty()) {
            layout.addView(createInfoSection(context, I18n.t(context, R.string.ig_unsent_search), I18n.t(context, R.string.ig_unsent_search_none)));
        } else {
            layout.addView(createActionRow(context, R.drawable.ic_upload, I18n.t(context, R.string.ig_dialog_unsent_export), A_PRIMARY, v -> {
                String path = exportUnsentJson(context, query.isEmpty() ? "all_chats" : "search_" + query, hits);
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, path != null
                        ? I18n.t(context, R.string.ig_dialog_unsent_exported, path)
                        : I18n.t(context, R.string.ig_toast_download_failed, "export"), Toast.LENGTH_LONG).show();
            }));
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault());
            for (ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry e : hits) {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);
                int pad = dp(context, 14);
                row.setPadding(pad, dp(context, 11), pad, dp(context, 12));
                GradientDrawable bg = roundedColor(C_CARD, dp(context, 26));
                bg.setStroke(Math.max(1, dp(context, 1)), 0x33FFFFFF);
                row.setBackground(bg);
                TextView meta = new TextView(context);
                String chat = chats.get(e);
                meta.setText((chat == null || chat.isEmpty() ? "" : chat + "  ") + fmt.format(new java.util.Date(e.time)));
                meta.setTextColor(accent());
                meta.setTextSize(FOOTNOTE_SP);
                meta.setTypeface(Typeface.DEFAULT_BOLD);
                TextView body = new TextView(context);
                body.setText(e.text);
                body.setTextColor(C_TEXT);
                body.setTextSize(LABEL_SP);
                body.setPadding(0, dp(context, 5), 0, 0);
                body.setTextIsSelectable(true);
                row.addView(meta);
                row.addView(body);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(context, 8);
                layout.addView(row, lp);
            }
        }
        showSectionDialog(context, I18n.t(context, R.string.ig_unsent_search), layout, () -> {});
    }
    private static void showUnsentMessages(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        ps.reso.instaeclipse.utils.ghost.UnsentLog.cleanUp();

        java.util.List<ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry> entries =
                ps.reso.instaeclipse.utils.ghost.UnsentLog.getAll();

        if (entries.isEmpty()) {
            layout.addView(createInfoSection(context, I18n.t(context, R.string.ig_dialog_ghost_keep_unsent),
                    I18n.t(context, R.string.ig_dialog_unsent_empty)));
            showSectionDialog(context, I18n.t(context, R.string.ig_dialog_unsent_title), layout, () -> {});
            return;
        }

        // Folder drill-down (like the story cache): one folder per chat/thread. Entries come
        // newest-first, so the first non-empty sender seen for a thread is its most recent label.
        java.util.LinkedHashMap<String, java.util.List<ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry>> byThread =
                new java.util.LinkedHashMap<>();
        java.util.HashMap<String, String> nameFor = new java.util.HashMap<>();
        for (ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry e : entries) {
            String key = (e.thread == null || e.thread.isEmpty()) ? "" : e.thread;
            byThread.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(e);
            if (!nameFor.containsKey(key) && e.sender != null && !e.sender.trim().isEmpty()) {
                nameFor.put(key, e.sender.trim());
            }
        }

        layout.addView(createActionRow(context, R.drawable.ic_search, I18n.t(context, R.string.ig_unsent_search), A_PRIMARY,
                v -> showUnsentSearch(context)));
        layout.addView(createActionRow(context, R.drawable.ic_upload, I18n.t(context, R.string.ig_unsent_export_all), A_PRIMARY, v -> {
            String path = exportUnsentJson(context, "all_chats", entries);
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, path != null
                    ? I18n.t(context, R.string.ig_dialog_unsent_exported, path)
                    : I18n.t(context, R.string.ig_toast_download_failed, "export"), Toast.LENGTH_LONG).show();
        }));
        LinearLayout foldersCard = card(context);
        for (java.util.Map.Entry<String, java.util.List<ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry>> t : byThread.entrySet()) {
            final String threadId = t.getKey();
            final int count = t.getValue().size();
            // Prefer the live resolved thread name (updated from the header on every thread open) over
            // the per-entry sender captured at log time - the latter can be stale/wrong (e.g. a token
            // grabbed before the name resolved), and the live map is always the most current label.
            String name = ps.reso.instaeclipse.utils.ghost.ThreadNames.resolve(threadId);
            if (name == null || name.isEmpty()) {
                name = nameFor.get(threadId); // stored per-entry sender fallback
            }
            if (name == null || name.isEmpty()) {
                name = threadId.isEmpty() ? I18n.t(context, R.string.ig_dialog_unsent_unknown_chat) : threadId;
            }
            final String display = name;
            foldersCard.addView(createActionRow(context, R.drawable.ic_folder,
                    display + "   (" + count + ")", A_PRIVACY,
                    v -> showThreadUnsent(context, threadId.isEmpty() ? null : threadId, display)));
        }
        layout.addView(foldersCard);

        layout.addView(createActionRow(context, R.drawable.ic_delete, I18n.t(context, R.string.ig_dialog_unsent_clear), A_DANGER, v -> {
            try {
                IeDialog dlg = new IeDialog(context)
                        .title(I18n.t(context, R.string.ig_dialog_unsent_clear))
                        .message(I18n.t(context, R.string.ig_dialog_unsent_clear_confirm));
                dlg.secondary(context.getString(android.R.string.cancel), null);
                dlg.primary(I18n.t(context, R.string.ig_dialog_unsent_clear_yes), () -> {
                    ps.reso.instaeclipse.utils.ghost.UnsentLog.clear();
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_unsent_cleared), Toast.LENGTH_SHORT).show();
                    showUnsentMessages(context); // refresh
                });
                dlg.show();
            } catch (Throwable ignored) {}
        }));

        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_unsent_title), layout, () -> {});
    }


    // ---- Ported value dialogs (device spoof, feed corners, story tray/ring, profile spoof) ----

    static String[] spoofDeviceNames(Context context) {
        String[] ids = ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.DEVICES;
        String[] names = new String[ids.length];
        for (int i = 0; i < ids.length; i++) {
            String n = ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.deviceName(ids[i]);
            names[i] = n != null ? n : I18n.t(context, R.string.ig_dialog_extras_share_domain_off);
        }
        return names;
    }

    private static String spoofDeviceLabel(Context context) {
        int i = java.util.Arrays.asList(ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.DEVICES).indexOf(FeatureFlags.spoofDevice);
        return I18n.t(context, R.string.ig_spoof_device) + "  \u00b7  " + spoofDeviceNames(context)[Math.max(i, 0)];
    }

    /** Which device Instagram sees (FeatureFlags.spoofDevice); applies on the next start. */
    private static void showSpoofDeviceDialog(Context context, TextView label) {
        String[] ids = ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.DEVICES;
        int current = Math.max(java.util.Arrays.asList(ids).indexOf(FeatureFlags.spoofDevice), 0);
        new IeDialog(context)
                .title(I18n.t(context, R.string.ig_spoof_device))
                .message(I18n.t(context, R.string.ig_spoof_device_note))
                .choices(spoofDeviceNames(context), current, which -> {
                    FeatureFlags.spoofDevice = ids[which];
                    SettingsManager.saveAllFlags();
                    if (label != null) label.setText(spoofDeviceLabel(context));
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                            I18n.t(context, R.string.ig_toast_restart_manual), Toast.LENGTH_LONG).show();
                })
                .show();
    }

    private static String glassSummaryLabel(Context context) {
        ps.reso.instaeclipse.mods.ui.GlassConfig.Snapshot snap = ps.reso.instaeclipse.mods.ui.GlassConfig.current();
        String style = I18n.t(context, ps.reso.instaeclipse.ui.kit.GlassStylePicker.styleNameRes(snap.global.style));
        int modeRes;
        switch (snap.navMode) {
            case EXPANDED: modeRes = R.string.ig_glass_nav_expanded; break;
            case COMPACT:  modeRes = R.string.ig_glass_nav_compact; break;
            case CLASSIC:  modeRes = R.string.ig_glass_nav_classic; break;
            case ADAPTIVE:
            default:       modeRes = R.string.ig_glass_nav_adaptive; break;
        }
        String pos = I18n.t(context, snap.navPosition == ps.reso.instaeclipse.mods.ui.GlassConfig.NavPosition.TOP
                ? R.string.ig_glass_nav_top : R.string.ig_glass_nav_bottom);
        return I18n.t(context, R.string.ig_glass_customize) + "  \u00b7  "
                + style + " / " + I18n.t(context, modeRes) + " / " + pos;
    }

    public static final int[] FEED_CORNER_RADII = {0, 8, 12, 16, 20, 24};

    static String feedCornerName(Context context, int dp) {
        return dp <= 0 ? I18n.t(context, R.string.ig_dialog_extras_share_domain_off) : dp + " dp";
    }

    private static String feedCornerLabel(Context context) {
        return I18n.t(context, R.string.ig_feed_corner_radius) + "  \u00b7  " + feedCornerName(context, FeatureFlags.feedCornerRadius);
    }

    /** Rounded feed post corners: applies to posts as they are laid out. */
    private static void showFeedCornerDialog(Context context, TextView label) {
        CharSequence[] rows = new CharSequence[FEED_CORNER_RADII.length];
        int checked = 0;
        for (int i = 0; i < rows.length; i++) {
            rows[i] = feedCornerName(context, FEED_CORNER_RADII[i]);
            if (FEED_CORNER_RADII[i] == FeatureFlags.feedCornerRadius) checked = i;
        }
        new IeDialog(context)
                .title(I18n.t(context, R.string.ig_feed_corner_radius))
                .choices(rows, checked, which -> {
                    FeatureFlags.feedCornerRadius = FEED_CORNER_RADII[which];
                    SettingsManager.saveAllFlags();
                    if (label != null) label.setText(feedCornerLabel(context));
                })
                .show();
    }

    public static final int[] STORY_TRAY_SIZES = {100, 90, 80, 70, 60, 50};

    private static String storyTraySizeLabel(Context context) {
        return I18n.t(context, R.string.ig_story_tray_size) + "  \u00b7  " + FeatureFlags.storyTrayScale + "%";
    }

    /** Story tray size: applies at once, the tray resizes on its next layout. */
    private static void showStoryTraySizeDialog(Context context, TextView label) {
        CharSequence[] rows = new CharSequence[STORY_TRAY_SIZES.length];
        int checked = 0;
        for (int i = 0; i < rows.length; i++) {
            rows[i] = STORY_TRAY_SIZES[i] + "%";
            if (STORY_TRAY_SIZES[i] == FeatureFlags.storyTrayScale) checked = i;
        }
        new IeDialog(context)
                .title(I18n.t(context, R.string.ig_story_tray_size))
                .choices(rows, checked, which -> {
                    FeatureFlags.storyTrayScale = STORY_TRAY_SIZES[which];
                    SettingsManager.saveAllFlags();
                    if (label != null) label.setText(storyTraySizeLabel(context));
                })
                .show();
    }

    /** A color value shown as swatch(es) and its hex. */
    public static CharSequence storyRingSwatch(String value) {
        int[] colors = ps.reso.instaeclipse.mods.ui.StoryTrayHook.parseColors(value);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        if (colors != null) for (int c : colors) {
            int start = sb.length();
            sb.append("\u25CF");
            sb.setSpan(new android.text.style.ForegroundColorSpan(c), start, sb.length(), 0);
        }
        return sb.append("  ").append(value.replace(",", " \u2192 "));
    }

    private static CharSequence storyRingColorLabel(Context context) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(
                I18n.t(context, R.string.ig_story_ring_color) + "  \u00b7  ");
        return FeatureFlags.storyRingColor.isEmpty()
                ? sb.append(I18n.t(context, R.string.ig_story_ring_default))
                : sb.append(storyRingSwatch(FeatureFlags.storyRingColor));
    }

    /** Unseen story ring color: Instagram's, one color, or a gradient of up to 4, with a live preview. */
    private static void showStoryRingColorDialog(Context context, TextView label) {
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_story_ring_color));
            String[] picked = {FeatureFlags.storyRingColor};
            dlg.view(RingColorPicker.build(context, FeatureFlags.storyRingColor,
                    new RingColorPicker.Palette(dlg.text, dlg.sub, dlg.field, dlg.accent), v -> picked[0] = v));
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(context.getString(android.R.string.ok), () -> saveStoryRingColor(context, picked[0], label));
            dlg.show();
        } catch (Throwable t) {
            ModuleLog.line("InstaEclipse: story ring colour picker failed to open", t);
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                    I18n.t(context, R.string.ig_dialog_unable_open_ui), Toast.LENGTH_LONG).show();
        }
    }

    private static void saveStoryRingColor(Context context, String value, TextView label) {
        FeatureFlags.storyRingColor = value;
        SettingsManager.saveAllFlags();
        if (label != null) label.setText(storyRingColorLabel(context));
        ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                I18n.t(context, R.string.ig_toast_restart_manual), Toast.LENGTH_SHORT).show();
    }

    /**
     * Profile spoofer editor: live preview of your profile header, then name / username / bio,
     * counts (empty = real), the badge and the picture. The picture is chosen in the companion
     * app (Instagram's process can't open a picker for us): "Choose photo" saves what is typed,
     * closes this and opens the app's picker, which sends the picture back.
     */
    private static void showProfileSpoofDialog(Context context) {
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_profile_spoofer_editor_title));
            ProfileSpoofEditor.Values v = new ProfileSpoofEditor.Values();
            v.username = FeatureFlags.spoofUsername;
            v.name = FeatureFlags.spoofName;
            v.bio = FeatureFlags.spoofBio;
            v.avatar = FeatureFlags.spoofAvatar;
            v.targetId = FeatureFlags.spoofTargetId;
            v.posts = FeatureFlags.spoofPosts;
            v.followers = FeatureFlags.spoofFollowers;
            v.following = FeatureFlags.spoofFollowing;
            v.verified = FeatureFlags.spoofVerified;
            ProfileSpoofEditor[] editor = new ProfileSpoofEditor[1];
            editor[0] = new ProfileSpoofEditor(dlg.ctx, v,
                    new ProfileSpoofEditor.Palette(dlg.text, dlg.sub, dlg.field, dlg.accent, dlg.border),
                    () -> {
                        saveProfileSpoof(editor[0].values());
                        dlg.dismiss();
                        ps.reso.instaeclipse.utils.core.ModuleActivityLauncher.launch(context, ps.reso.instaeclipse.utils.ipc.BrokerPayload.PROFILE_PHOTO, null);
                    },
                    I18n.t(context, R.string.ig_profile_spoofer_photo_in_app),
                    ps.reso.instaeclipse.mods.ui.ProfileSpoofHook.knownUsername());
            dlg.view(editor[0].view());
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_profile_spoofer_save), () -> saveProfileSpoof(editor[0].values()));
            dlg.show();
        } catch (Throwable t) {
            ModuleLog.line("InstaEclipse: profile spoofer editor failed to open", t);
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                    I18n.t(context, R.string.ig_dialog_unable_open_ui), Toast.LENGTH_LONG).show();
        }
    }

    private static void saveProfileSpoof(ProfileSpoofEditor.Values v) {
        boolean copyRemoved = !FeatureFlags.spoofTargetId.isEmpty() && v.targetId.isEmpty();
        FeatureFlags.spoofTargetId = v.targetId;
        FeatureFlags.spoofUsername = v.username;
        FeatureFlags.spoofName = v.name;
        FeatureFlags.spoofBio = v.bio;
        FeatureFlags.spoofAvatar = v.avatar;
        FeatureFlags.spoofPosts = v.posts;
        FeatureFlags.spoofFollowers = v.followers;
        FeatureFlags.spoofFollowing = v.following;
        FeatureFlags.spoofVerified = v.verified;
        SettingsManager.saveAllFlags();
        ps.reso.instaeclipse.mods.ui.ProfileSpoofHook.refreshNow();
        if (copyRemoved) askRestartAfterCopy(UIHookManager.getCurrentActivity());
    }

    private static void askRestartAfterCopy(Context context) {
        if (context == null) return;
        try {
            IeDialog dlg = new IeDialog(context)
                    .title(I18n.t(context, R.string.ig_profile_spoofer_editor_title))
                    .message(I18n.t(context, R.string.ig_profile_spoofer_restart));
            dlg.secondary(I18n.t(context, R.string.ig_profile_spoofer_restart_later), null);
            dlg.primary(I18n.t(context, R.string.ig_dialog_restart_now), () -> {
                // Start the new task from the screen in front, then exit: a delayed alarm launch is
                // blocked from the background on Android 10+, which left Instagram closed.
                Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    context.startActivity(launch);
                }
                ps.reso.instaeclipse.ota.Ota.restarting(context);
                Runtime.getRuntime().exit(0);
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    private static void showGhostOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        // Live Ghost protection count + inline quick-toggle star hint
        LinearLayout statusCard = new LinearLayout(context);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPaddingRelative(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 8));
        TextView statusTitle = new TextView(context);
        statusTitle.setTextSize(14f);
        statusTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusTitle.setTextColor(accent());
        statusTitle.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        TextView statusHint = new TextView(context);
        statusHint.setTextSize(LABEL_SP);
        statusHint.setTextColor(C_TEXT2);
        statusHint.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        statusHint.setText(I18n.t(context, R.string.ig_ghost_star_hint));
        statusCard.addView(statusTitle);
        statusCard.addView(statusHint);
        layout.addView(statusCard);

        Runnable updateStatusText = () -> {
            int active = ps.reso.instaeclipse.utils.ghost.GhostPolicy.activeProtectionCount();
            int total = ps.reso.instaeclipse.utils.ghost.GhostPolicy.PROTECTION_KEYS.size();
            statusTitle.setText(active > 0
                    ? I18n.t(context, R.string.ig_ghost_status_active, active, total)
                    : I18n.t(context, R.string.ig_ghost_status_none));
        };
        updateStatusText.run();

        Runnable refreshGhostUi = () -> {
            updateStatusText.run();
            Activity activity = UIHookManager.getCurrentActivity();
            if (activity != null) {
                GhostEmojiManager.addGhostEmojiNextToInbox(activity, GhostModeUtils.isGhostModeActive());
            }
        };

        // Activity
        ToggleRow spoofLastSeenRow = flagSwitch(context, R.drawable.ic_timer, A_PRIVACY, R.string.ig_dialog_misc_spoof_last_seen, "spoofLastSeen", refreshGhostUi);
        spoofLastSeenRow.attachQuickStar("quickToggleSpoofLastSeen", refreshGhostUi);
        ToggleRow airplaneRow = extraSwitch(context, A_PRIVACY, "airplaneMode", () -> {
            ps.reso.instaeclipse.mods.extras.AirplaneModeHook.apply();
            refreshGhostUi.run();
        });

        // Messages
        Runnable refreshMarkReadUi = ps.reso.instaeclipse.mods.ghost.GhostDMMarkAsReadHook::refreshCurrentActivity;
        ToggleRow hideSeenRow = flagSwitch(context, R.drawable.ic_eye_off, A_PRIVACY, R.string.ig_dialog_ghost_hide_dm_seen, "isGhostSeen", () -> {
            refreshGhostUi.run();
            refreshMarkReadUi.run();
        });
        hideSeenRow.attachQuickStar("quickToggleSeen", refreshGhostUi);
        ToggleRow markReadLocalRow = flagSwitch(context, R.drawable.ic_eye, A_PRIVACY, R.string.ig_dialog_ghost_mark_read_local, "markSeenReadLocally");
        markReadLocalRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_mark_read_local_hint));
        ToggleRow seenAfterReplyRow = flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ig_dialog_ghost_seen_after_reply, "markReadAfterReply");
        seenAfterReplyRow.setSummary(I18n.t(context, R.string.ig_feat_mark_read_after_reply_hint));
        ToggleRow seenAfterReactRow = flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ig_dialog_ghost_seen_after_reacting, "seenAfterReacting");
        seenAfterReactRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_seen_after_reacting_hint));
        ToggleRow markChatReadRow = flagSwitch(context, R.drawable.ic_eye, A_PRIVACY, R.string.ig_dialog_ghost_mark_chat_read, "markChatRead", refreshMarkReadUi);
        markChatReadRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_mark_chat_read_hint));
        ToggleRow markReadEyeRow = flagSwitch(context, R.drawable.ic_eye, A_PRIVACY, R.string.ig_dialog_ghost_mark_read_eye, "markReadEyeButton", refreshMarkReadUi);
        markReadEyeRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_mark_read_eye_hint));
        ToggleRow[] seenChildren = new ToggleRow[]{markReadLocalRow, seenAfterReplyRow, seenAfterReactRow, markChatReadRow, markReadEyeRow};
        for (ToggleRow child : seenChildren) child.setEnabled(FeatureFlags.isGhostSeen);
        hideSeenRow.addOnCheckedChangeListener((b, checked) -> {
            for (ToggleRow child : seenChildren) child.setEnabled(checked);
        });
        ToggleRow whitelistRow = flagSwitch(context, R.drawable.ic_eye, A_PRIVACY, R.string.ig_dialog_ghost_read_receipt_chats, "readReceiptChats");
        ToggleRow hideTypingRow = flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ig_dialog_ghost_hide_typing, "isGhostTyping", refreshGhostUi);
        hideTypingRow.attachQuickStar("quickToggleTyping", refreshGhostUi);
        ToggleRow secretVoiceRow = flagSwitch(context, R.drawable.ic_mic, A_PRIVACY, R.string.ig_dialog_ghost_secret_voice, "secretVoiceNotes", refreshGhostUi);
        secretVoiceRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_secret_voice_hint));
        secretVoiceRow.attachQuickStar("quickToggleSecretVoice", refreshGhostUi);
        ToggleRow blendVisitsRow = flagSwitch(context, R.drawable.ic_ui_chat, A_PRIVACY, R.string.ig_dialog_ghost_hide_blend_visits, "hideBlendVisits", refreshGhostUi);
        blendVisitsRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_hide_blend_visits_hint));
        blendVisitsRow.attachQuickStar("quickToggleBlendVisits", refreshGhostUi);

        // Stories & Live
        ToggleRow hideStoryRow = flagSwitch(context, R.drawable.ic_story_ring, A_PRIVACY, R.string.ig_dialog_ghost_hide_story_views, "isGhostStory", refreshGhostUi);
        hideStoryRow.attachQuickStar("quickToggleStory", refreshGhostUi);
        ToggleRow storyInteractRow = flagSwitch(context, R.drawable.ic_story_ring, A_PRIVACY, R.string.ig_dialog_ghost_story_seen_interaction, "storySeenAfterInteraction");
        storyInteractRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_story_seen_interaction_hint));
        storyInteractRow.setEnabled(FeatureFlags.isGhostStory);
        hideStoryRow.addOnCheckedChangeListener((b, checked) -> storyInteractRow.setEnabled(checked));
        ToggleRow hideLiveRow = flagSwitch(context, R.drawable.ic_live, A_PRIVACY, R.string.ig_dialog_ghost_hide_live_presence, "isGhostLive", refreshGhostUi);
        hideLiveRow.attachQuickStar("quickToggleLive", refreshGhostUi);

        // Screenshots & Recording
        ToggleRow bypassScreenshotRow = flagSwitch(context, R.drawable.ic_camera, A_PRIVACY, R.string.ig_dialog_ghost_bypass_screenshot, "isGhostScreenshot", refreshGhostUi);
        bypassScreenshotRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_screenshots_info));
        bypassScreenshotRow.attachQuickStar("quickToggleScreenshot", refreshGhostUi);
        ToggleRow allowScreenshotRow = flagSwitch(context, R.drawable.ic_camera, A_PRIVACY, R.string.ig_dialog_ghost_allow_screenshots_dms, "allowScreenshots", refreshGhostUi);
        allowScreenshotRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_allow_screenshots_info));
        allowScreenshotRow.attachQuickStar("quickToggleAllowScreenshots", refreshGhostUi);

        // View Once
        ToggleRow hideViewOnceRow = flagSwitch(context, R.drawable.ic_eye_off, A_PRIVACY, R.string.ig_dialog_ghost_hide_view_once, "isGhostViewOnce", refreshGhostUi);
        hideViewOnceRow.attachQuickStar("quickToggleViewOnce", refreshGhostUi);
        ToggleRow unlimitedReplaysRow = flagSwitch(context, R.drawable.ic_eye, A_PRIVACY, R.string.ig_dialog_ghost_unlimited_replays, "unlimitedViewOnceReplays", refreshGhostUi);
        unlimitedReplaysRow.setSummary(I18n.t(context, R.string.ig_dialog_ghost_unlimited_replays_hint));
        unlimitedReplaysRow.attachQuickStar("quickToggleUnlimitedReplays", refreshGhostUi);
        ToggleRow permanentViewRow = flagSwitch(context, R.drawable.ic_eye, A_PRIVACY, R.string.ig_dialog_ghost_permanent_view_once, "permanentViewMode", refreshGhostUi);
        permanentViewRow.attachQuickStar("quickTogglePermanentView", refreshGhostUi);

        ToggleRow[] starredRows = new ToggleRow[]{
                spoofLastSeenRow, hideSeenRow, hideTypingRow, secretVoiceRow, blendVisitsRow,
                hideStoryRow, hideLiveRow, bypassScreenshotRow, allowScreenshotRow,
                hideViewOnceRow, unlimitedReplaysRow, permanentViewRow
        };

        // Master switch matching FeatureFlags.GHOST_MASTER_KEYS (8 core Ghost rows)
        ToggleRow[] masterRows = new ToggleRow[]{
                hideSeenRow, hideTypingRow,
                hideStoryRow, hideLiveRow, bypassScreenshotRow, allowScreenshotRow,
                hideViewOnceRow, permanentViewRow
        };
        ToggleRow master = createSwitch(context, I18n.t(context, R.string.ig_dialog_enable_disable_all), areAllEnabled(masterRows));
        master.markCountExcluded();
        CompoundButton.OnCheckedChangeListener flipAll = (b, checked) -> {
            for (ToggleRow r : masterRows) r.setChecked(checked);
            refreshGhostUi.run();
        };
        master.setOnCheckedChangeListener(flipAll);
        for (ToggleRow r : masterRows) {
            r.addOnCheckedChangeListener((b, checked) -> {
                master.setOnCheckedChangeListener(null);
                master.setChecked(areAllEnabled(masterRows));
                master.setOnCheckedChangeListener(flipAll);
            });
        }

        layout.addView(createEnableAllSwitch(context, master));
        layout.addView(createDivider(context));
        layout.addView(createActionRow(context, R.drawable.ic_tune, I18n.t(context, R.string.ig_dialog_customize_quick_toggle), A_PRIVACY,
                v -> showGhostQuickToggleOptions(context, () -> {
                    for (ToggleRow r : starredRows) r.refreshQuickStar();
                })));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_ghost_group_activity)));
        layout.addView(cardOf(context, spoofLastSeenRow, airplaneRow));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_ghost_group_messages)));
        layout.addView(cardOf(context, hideSeenRow, markReadLocalRow, seenAfterReplyRow, seenAfterReactRow,
                markChatReadRow, markReadEyeRow, whitelistRow, hideTypingRow, secretVoiceRow, blendVisitsRow));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_ghost_group_stories_live)));
        layout.addView(cardOf(context, hideStoryRow, storyInteractRow, hideLiveRow));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_ghost_group_screenshots)));
        layout.addView(cardOf(context, bypassScreenshotRow, allowScreenshotRow));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_ghost_group_view_once)));
        layout.addView(cardOf(context, hideViewOnceRow, unlimitedReplaysRow, permanentViewRow));

        registerSectionToggleRows("ghost", layout);
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_ghost_mode), layout, () -> {});
    }

    /** DM extras: keep disappearing/unsent messages, edit history, chat tools, inbox cleanup. */
    private static void showMessagesOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_timer, A_PRIVACY, R.string.ig_dialog_ghost_keep_disappearing, "keepEphemeralMessages"),
                createActionRow(context, R.drawable.ic_chat, I18n.t(context, R.string.ie_chat_actions), A_PRIVACY,
                        v -> ps.reso.instaeclipse.mods.ghost.ConversationMenuHook.show(activityOf(context))),
                flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ig_dialog_ghost_edit_history, "keepEditHistory"),
                flagSwitch(context, R.drawable.ic_jump_first, A_PRIVACY, R.string.ig_dialog_ghost_jump_first, "jumpToFirstMessage"),
                flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ig_dialog_translate_messages, "translateMessages"),
                flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ig_dialog_bulk_unsend, "bulkUnsend"),
                flagSwitch(context, R.drawable.ic_download, A_PRIVACY, R.string.ig_dialog_ghost_chat_export, "chatExport"),
                flagSwitch(context, R.drawable.ic_mic, A_PRIVACY, R.string.ig_dialog_voice_messages_list, "voiceMessagesList"),
                flagSwitch(context, R.drawable.ic_block, A_PRIVACY, R.string.ig_dialog_distraction_hide_notes_tray, "hideNotesTray"),
                flagSwitch(context, R.drawable.ic_block, A_PRIVACY, R.string.ig_dialog_hide_dm_blend, "hideDmBlend"),
                flagSwitch(context, R.drawable.ic_block, A_PRIVACY, R.string.ig_dialog_misc_hide_share_create_group, "hideShareCreateGroup"),
                flagSwitch(context, R.drawable.ic_ui_phone_check, A_PRIVACY, R.string.ig_call_confirm, "confirmCalls"),
                actionIfSupported(context, createActionRow(context, R.drawable.ic_block, I18n.t(context, R.string.ig_call_block_title), A_PRIVACY,
                        v -> showCallBlockerOptions(context)), "callBlockMode"),
                flagSwitch(context, R.drawable.ic_block, A_PRIVACY, R.string.ig_hide_dm_suggestions, "hideDmSuggestions")));
        addCatalogCard(context, layout, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_MESSAGES, A_PRIVACY);
        registerSectionToggleRows("messages", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_messages), layout, () -> {});
    }

    /** Messages other people took back: the archive, what is kept, storage and lock. */
    private static void showUnsentOptions(Context context) {
        openLocked(context, "unsent_lock", () -> showUnsentOptionsImpl(context));
    }

    private static void showUnsentOptionsImpl(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                createActionRow(context, R.drawable.ic_chat, I18n.t(context, R.string.ig_dialog_unsent_title), A_PRIVACY, v -> showUnsentMessages(context))));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ig_dialog_ghost_keep_unsent, "keepUnsentMessages", () -> {
                    ps.reso.instaeclipse.mods.ghost.KeepUnsentMessagesHook.onSettingsChanged();
                    ps.reso.instaeclipse.mods.ghost.ConversationMenuHook.refreshAll();
                }),
                flagSwitch(context, R.drawable.ic_chat, A_PRIVACY, R.string.ie_keep_unsent_in_chat, "keepUnsentInChat",
                        ps.reso.instaeclipse.mods.ghost.KeepUnsentMessagesHook::onSettingsChanged),
                flagSwitch(context, R.drawable.ic_eye_off, A_PRIVACY, R.string.ie_hide_unsent_label, "hideUnsentLabel",
                        ps.reso.instaeclipse.mods.ghost.KeepUnsentMessagesHook::onSettingsChanged),
                flagSwitch(context, R.drawable.ic_delete, A_PRIVACY, R.string.ie_show_deleted_button, "showDeletedMessagesButton",
                        ps.reso.instaeclipse.mods.ghost.ConversationMenuHook::refreshAll)));
        addCatalogCard(context, layout, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_UNSENT, A_PRIVACY);
        layout.addView(cardOf(context, passcodeRow(context)));
        layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ie_keep_unsent_in_chat_hint) + "\n\n"
                + I18n.t(context, R.string.unsent_storage, ps.reso.instaeclipse.utils.ghost.UnsentLog.size(),
                android.text.format.Formatter.formatShortFileSize(context, ps.reso.instaeclipse.utils.ghost.UnsentMedia.size()))));
        registerSectionToggleRows("unsent", layout);
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_unsent_title), layout, () -> {});
    }

    /** Instants (quicksnap): save, history, gallery upload and the viewer extras. */
    private static void showInstantsOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                // Save Instants (#184) - long-press a received Instant to save its media.
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_misc_save_instants, "saveInstants"),
                // Instants history - keep viewed Instants on this phone; "View past Instants" opens them.
                flagSwitch(context, R.drawable.ic_timer, A_MEDIA, R.string.ig_instant_history_title, "keepInstantHistory"),
                createActionRow(context, R.drawable.ic_eye, I18n.t(context, R.string.ig_instant_history_view), A_MEDIA, v -> showInstantHistory(context)),
                flagSwitch(context, R.drawable.ic_upload, A_MEDIA, R.string.ig_dialog_misc_upload_instants, "uploadInstants"),
                flagSwitch(context, R.drawable.ic_ui_bolt_off, A_MEDIA, R.string.ig_hide_instants, "hideInstants")));
        addCatalogCard(context, layout, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_INSTANTS, A_MEDIA);
        registerSectionToggleRows("instants", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_instants), layout, () -> {});
    }

    /** History: posts, Reels, stories and profiles you have seen, kept on this phone. */
    private static void showHistoryOptions(Context context) {
        if (HistoryScreen.locked(activityOf(context), () -> showHistoryOptions(context))) return;
        LinearLayout layout = createSwitchLayout(context);
        LinearLayout openCard = cardOf(context, createActionRow(context, R.drawable.m3_history,
                I18n.t(context, R.string.hist_open), A_MEDIA, v -> HistoryScreen.open(context)));
        layout.addView(openCard);
        if (openCard.getLayoutParams() instanceof LinearLayout.LayoutParams lp) lp.bottomMargin = dp(context, 12);
        addCatalogCard(context, layout, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_HISTORY, A_MEDIA);
        registerSectionToggleRows("history", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_history), layout,
                ps.reso.instaeclipse.mods.media.HistoryCapture::start);
    }

    /** The menu's colours for a page in its own class: sheet, card, field, text, second text, accent, on accent. */
    static int[] sheetColors() {
        refreshColors();
        return new int[]{C_SHEET, C_CARD, C_HIGH, C_TEXT, C_TEXT2, accent(), onAccent()};
    }

    /** A sheet like the menu's own pages, for a page in its own class; {@code body} fills it under the title. */
    static AlertDialog sheet(Context context, String title, View action, View body) {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(sheetTopBackground(context));
        page.setFitsSystemWindows(true);
        page.addView(grabHandle(context));
        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(context, 8), dp(context, 10), dp(context, 8), dp(context, 8));
        View back = iconButton(context, R.drawable.m3_back, R.string.back);
        top.addView(back);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(dp(context, 4));
        lp.setMarginEnd(dp(context, 4));
        top.addView(pageTitle(context, title), lp);
        if (action != null) top.addView(action);
        page.addView(top);
        page.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        AlertDialog d = createFullScreenDialog(context, page);
        back.setOnClickListener(v -> d.cancel());
        return d;
    }

    static View sheetButton(Context context, int icon, int label, Runnable onClick) {
        View b = iconButton(context, icon, label);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    /** Closes the menu with every page behind the current one. */
    static void closeMenu() {
        if (currentDialog != null) { try { currentDialog.cancel(); } catch (Throwable ignored) { } }
    }


    private static String[] callBlockModeNames(Context context) {
        return new String[]{
                I18n.t(context, R.string.ig_call_block_mode_everyone),
                I18n.t(context, R.string.ig_call_block_mode_nobody),
                I18n.t(context, R.string.ig_call_block_mode_only),
                I18n.t(context, R.string.ig_call_block_mode_except)};
    }

    /** Incoming-call blocker: pick one of the 4 modes and edit the account list. */
    public static void showCallBlockerOptions(Context context) {
        refreshColors();
        try {
            SettingsManager.init(context);
            SettingsManager.init(context); // ensure prefs is ready before Save (see saveAllFlags)
            IeDialog dlg = new IeDialog(context)
                    .title(I18n.t(context, R.string.ig_call_block_title))
                    .message(I18n.t(context, R.string.ig_call_block_note));

            final String[] names = callBlockModeNames(context);
            final int[] mode = { Math.max(0, Math.min(3, FeatureFlags.callBlockMode)) };

            // Tappable row showing the current mode; opens a single-choice picker without closing this dialog.
            final TextView modeRow = new TextView(context);
            modeRow.setTextColor(dlg.text);
            modeRow.setTextSize(15);
            modeRow.setPadding(dlg.dp(16), dlg.dp(13), dlg.dp(14), dlg.dp(13));
            modeRow.setBackground(dlg.cardBg());
            modeRow.setText(I18n.t(context, R.string.ig_call_block_mode) + "  ·  " + names[mode[0]]);
            modeRow.setOnClickListener(v -> new IeDialog(context)
                    .title(I18n.t(context, R.string.ig_call_block_mode))
                    .choices(names, mode[0], which -> {
                        mode[0] = which;
                        modeRow.setText(I18n.t(context, R.string.ig_call_block_mode) + "  ·  " + names[which]);
                    })
                    .show());
            dlg.view(modeRow);

            // Multi-line account list (caller names or user ids, one per line).
            final android.widget.EditText accounts = new android.widget.EditText(context);
            accounts.setHint(I18n.t(context, R.string.ig_call_block_accounts_hint));
            accounts.setSingleLine(false);
            accounts.setMinLines(3);
            accounts.setGravity(Gravity.TOP | Gravity.START);
            accounts.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            accounts.setTextColor(dlg.text);
            accounts.setHintTextColor(dlg.sub);
            accounts.setTextSize(15);
            accounts.setBackground(dlg.round(dlg.field, 14));
            accounts.setPadding(dlg.dp(16), dlg.dp(13), dlg.dp(16), dlg.dp(13));
            accounts.setText(FeatureFlags.callBlockAccounts);
            dlg.view(accounts);

            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_profile_spoofer_save), () -> {
                FeatureFlags.callBlockMode = mode[0];
                FeatureFlags.callBlockAccounts = accounts.getText().toString().trim();
                SettingsManager.saveAllFlags();
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }
    private static void showAdOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        LinearLayout adCard = addMasterGroup(context, layout,
                flagSwitch(context, R.drawable.ic_shield, A_DANGER, R.string.ig_dialog_ad_block_ads, "isAdBlockEnabled"),
                flagSwitch(context, R.drawable.ic_shield, A_DANGER, R.string.ig_dialog_ad_block_analytics, "isAnalyticsBlocked"),
                flagSwitch(context, R.drawable.ic_link, A_DANGER, R.string.ig_dialog_ad_disable_tracking, "disableTrackingLinks"),
                flagSwitch(context, R.drawable.ic_link, A_DANGER, R.string.ig_dialog_open_links_externally, "openLinksExternally"));
        // The master group's card ends with the custom share-domain row, as before.
        adCard.addView(createActionRow(context, R.drawable.ic_link, shareDomainLabel(context), A_DANGER,
                v -> showShareDomainDialog(context, (TextView) findFirstText(v))));

        // Outside the master switch.
        layout.addView(createDivider(context));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_sparkle, A_DANGER, R.string.ig_dialog_misc_remove_meta_ai, "removeMetaAI"),
                flagSwitch(context, R.drawable.ic_ui_search_off, A_DANGER, R.string.ig_disable_search_history, "disableSearchHistory"),
                extraSwitch(context, A_DANGER, "hideOnboardingPrompts")));

        registerSectionToggleRows("ads", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_ads_tracking), layout, () -> {});
    }


    private static void showDistractionOptions(Context context) {
        SettingsManager.expireFocusLock(); // a finished Focus Lock unlocks the switches again
        LinearLayout layout = createSwitchLayout(context);

        // Child switches
        ToggleRow extremeModeSwitch = createSwitch(context, R.drawable.ic_block, A_DANGER, I18n.t(context, R.string.ig_dialog_distraction_extreme_mode), FeatureFlags.isExtremeMode);
        extremeModeSwitch.markCountExcluded(); // mode master, not a feature switch (see b4 count definition)
        ToggleRow disableStoriesSwitch = createSwitch(context, R.drawable.ic_story_ring, A_SUCCESS, I18n.t(context, R.string.ig_dialog_distraction_disable_stories), FeatureFlags.disableStories);
        ToggleRow disableFeedSwitch = createSwitch(context, R.drawable.ic_block, A_SUCCESS, I18n.t(context, R.string.ig_dialog_distraction_disable_feed), FeatureFlags.disableFeed);
        ToggleRow disableReelsSwitch = createSwitch(context, R.drawable.ic_movie, A_SUCCESS, I18n.t(context, R.string.ig_dialog_distraction_disable_reels), FeatureFlags.disableReels);
        ToggleRow onlyInDMSwitch = createSwitch(context, R.drawable.ic_movie, A_SUCCESS, I18n.t(context, R.string.ig_dialog_distraction_disable_reels_except_dm), FeatureFlags.disableReelsExceptDM);
        ToggleRow disableExploreSwitch = createSwitch(context, R.drawable.ic_search, A_SUCCESS, I18n.t(context, R.string.ig_dialog_distraction_disable_explore), FeatureFlags.disableExplore);
        ToggleRow disableCommentsSwitch = createSwitch(context, R.drawable.ic_chat, A_SUCCESS, I18n.t(context, R.string.ig_dialog_distraction_disable_comments), FeatureFlags.disableComments);

        ToggleRow[] switches = new ToggleRow[]{disableStoriesSwitch, disableFeedSwitch, disableReelsSwitch, onlyInDMSwitch, disableExploreSwitch, disableCommentsSwitch};


        // Enable/Disable All
        ToggleRow enableAllSwitch = createSwitch(context, I18n.t(context, R.string.ig_dialog_enable_disable_all), areAllEnabled(switches));
        enableAllSwitch.markCountExcluded();

        if (FeatureFlags.isExtremeMode) {
            disableAllSwitches(switches, enableAllSwitch, onlyInDMSwitch);
            extremeModeSwitch.setChecked(true);
            extremeModeSwitch.setEnabled(false);
        }

        // Helper: extreme mode is only available when at least one feature is selected
        Runnable updateExtremeSwitchEnabled = () -> {
            if (!FeatureFlags.isExtremeMode) {
                boolean anyEnabled = false;
                for (ToggleRow s : switches) {
                    if (s.isChecked()) { anyEnabled = true; break; }
                }
                extremeModeSwitch.setEnabled(anyEnabled);
            }
        };

        // Initial state: disable extreme mode toggle if nothing is selected yet
        updateExtremeSwitchEnabled.run();

        extremeModeSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && !FeatureFlags.isExtremeMode) { // Focus Lock sets the flag before checking it
                IeDialog builder = new IeDialog(context)
                        .title(I18n.t(context, R.string.ig_dialog_distraction_extreme_title))
                        .message(I18n.t(context, R.string.ig_dialog_distraction_extreme_message));
                Runnable cancelExtreme = () -> extremeModeSwitch.setChecked(false);
                builder.secondary(I18n.t(context, R.string.ig_dialog_cancel), cancelExtreme);
                builder.onClose(cancelExtreme); // ✕ = Cancel
                builder.primary(I18n.t(context, R.string.ig_dialog_yes), () -> {
                    FeatureFlags.isExtremeMode = true;
                    FeatureFlags.isDistractionFree = true;
                    FeatureFlags.focusLockUntil = ""; // permanent: no Focus Lock end time

                    // Save user’s current selections before freezing them
                    FeatureFlags.disableStories = disableStoriesSwitch.isChecked();
                    FeatureFlags.disableFeed = disableFeedSwitch.isChecked();
                    FeatureFlags.disableReels = disableReelsSwitch.isChecked();
                    FeatureFlags.disableReelsExceptDM = onlyInDMSwitch.isChecked();
                    FeatureFlags.disableExplore = disableExploreSwitch.isChecked();
                    FeatureFlags.disableComments = disableCommentsSwitch.isChecked();
                    SettingsManager.saveAllFlags();

                    // Disable all UI switches to lock them
                    disableAllSwitches(switches, enableAllSwitch, onlyInDMSwitch);
                    extremeModeSwitch.setEnabled(false);
                });
                builder.show();
            }
        });

        // Master switch listener
        enableAllSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            for (ToggleRow s : switches) {
                s.setChecked(isChecked);
                s.setEnabled(!FeatureFlags.isExtremeMode);
            }
            if (!isChecked) {
                onlyInDMSwitch.setChecked(false);
                onlyInDMSwitch.setEnabled(false);
            }
            updateExtremeSwitchEnabled.run();
        });

        // Parent-child logic for Reels. Set the live FeatureFlag immediately (not only on dialog
        // dismiss) so the network interceptor picks up the change on the very next request - no
        // Instagram restart needed to switch the option.
        disableReelsSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            FeatureFlags.disableReels = isChecked;
            onlyInDMSwitch.setEnabled(!FeatureFlags.isExtremeMode && isChecked);
            if (!isChecked) {
                onlyInDMSwitch.setChecked(false);
                onlyInDMSwitch.setEnabled(false);
                FeatureFlags.disableReelsExceptDM = false;
            }
            updateMasterSwitch(enableAllSwitch, switches, disableReelsSwitch, onlyInDMSwitch);
            updateExtremeSwitchEnabled.run();
            SettingsManager.saveAllFlags();
        });

        // Child logic for "Except in DMs"
        onlyInDMSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            FeatureFlags.disableReelsExceptDM = isChecked;
            if (isChecked && !disableReelsSwitch.isChecked()) {
                disableReelsSwitch.setChecked(true);
                FeatureFlags.disableReels = true;
            }
            updateMasterSwitch(enableAllSwitch, switches, disableReelsSwitch, onlyInDMSwitch);
            updateExtremeSwitchEnabled.run();
            SettingsManager.saveAllFlags();
        });

        // All other switches - set the matching live FeatureFlag immediately too.
        for (ToggleRow s : new ToggleRow[]{disableStoriesSwitch, disableFeedSwitch, disableExploreSwitch, disableCommentsSwitch}) {
            s.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (s == disableStoriesSwitch) FeatureFlags.disableStories = isChecked;
                else if (s == disableFeedSwitch) FeatureFlags.disableFeed = isChecked;
                else if (s == disableExploreSwitch) FeatureFlags.disableExplore = isChecked;
                else if (s == disableCommentsSwitch) FeatureFlags.disableComments = isChecked;
                updateMasterSwitch(enableAllSwitch, switches, disableReelsSwitch, onlyInDMSwitch);
                updateExtremeSwitchEnabled.run();
                SettingsManager.saveAllFlags();
            });
        }

        // Init "Except in DMs" state
        onlyInDMSwitch.setEnabled(!FeatureFlags.isExtremeMode && disableReelsSwitch.isChecked());

        // Focus Lock (Piko port): Extreme Mode with an end time.
        final View[] focusRow = new View[1];
        long lockLeft = ps.reso.instaeclipse.utils.feature.FocusLock.until(FeatureFlags.focusLockUntil) - System.currentTimeMillis();
        String focusLabel = FeatureFlags.isExtremeMode && lockLeft > 0
                ? I18n.t(context, R.string.ig_focus_lock) + " · " + I18n.t(context, R.string.ig_focus_lock_active,
                        ps.reso.instaeclipse.utils.feature.FocusLock.format(lockLeft))
                : I18n.t(context, R.string.ig_focus_lock);
        focusRow[0] = createActionRow(context, R.drawable.ic_timer, focusLabel, A_MEDIA, v -> {
            if (FeatureFlags.isExtremeMode) {
                long left = ps.reso.instaeclipse.utils.feature.FocusLock.until(FeatureFlags.focusLockUntil) - System.currentTimeMillis();
                if (left > 0) ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_focus_lock_locked_toast,
                        ps.reso.instaeclipse.utils.feature.FocusLock.format(left)), Toast.LENGTH_SHORT).show();
                return;
            }
            boolean any = false;
            for (ToggleRow s : switches) if (s.isChecked()) { any = true; break; }
            if (!any) {
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_focus_lock_none), Toast.LENGTH_SHORT).show();
                return;
            }
            long[] durations = ps.reso.instaeclipse.utils.feature.FocusLock.DURATIONS_MS;
            CharSequence[] labels = new CharSequence[durations.length];
            for (int i = 0; i < durations.length; i++)
                labels[i] = ps.reso.instaeclipse.utils.feature.FocusLock.format(durations[i]);
            new IeDialog(context).title(I18n.t(context, R.string.ig_focus_lock_pick))
                    .message(I18n.t(context, R.string.ig_focus_lock_desc))
                    .choices(labels, -1, idx -> {
                        IeDialog confirm = new IeDialog(context)
                                .title(I18n.t(context, R.string.ig_focus_lock))
                                .message(I18n.t(context, R.string.ig_focus_lock_confirm, labels[idx]));
                        confirm.secondary(I18n.t(context, R.string.ig_dialog_cancel), () -> {});
                        confirm.primary(I18n.t(context, R.string.ig_focus_lock_start), () -> {
                                FeatureFlags.disableStories = disableStoriesSwitch.isChecked();
                                FeatureFlags.disableFeed = disableFeedSwitch.isChecked();
                                FeatureFlags.disableReels = disableReelsSwitch.isChecked();
                                FeatureFlags.disableReelsExceptDM = onlyInDMSwitch.isChecked();
                                FeatureFlags.disableExplore = disableExploreSwitch.isChecked();
                                FeatureFlags.disableComments = disableCommentsSwitch.isChecked();
                                FeatureFlags.focusLockUntil = ps.reso.instaeclipse.utils.feature.FocusLock.endFor(System.currentTimeMillis(), durations[idx]);
                                FeatureFlags.isDistractionFree = true;
                                FeatureFlags.isExtremeMode = true;
                                SettingsManager.saveAllFlags();
                                extremeModeSwitch.setChecked(true);
                                disableAllSwitches(switches, enableAllSwitch, onlyInDMSwitch);
                                extremeModeSwitch.setEnabled(false);
                                if (focusRow[0] != null) {
                                    View t = findFirstText(focusRow[0]);
                                    if (t instanceof TextView) ((TextView) t).setText(I18n.t(context, R.string.ig_focus_lock) + " · "
                                            + I18n.t(context, R.string.ig_focus_lock_active, labels[idx]));
                                }
                            });
                        confirm.show();
                    })
                    .show();
        });

        // Layout building
        layout.addView(extremeModeSwitch);
        layout.addView(focusRow[0]);
        layout.addView(createActionRow(context, R.drawable.ic_timer, LimitDialogs.scheduleLabel(context, FeatureFlags.focusSchedule), A_MEDIA,
                v -> LimitDialogs.schedule(context, FeatureFlags.focusSchedule, saved -> {
                    FeatureFlags.focusSchedule = saved;
                    SettingsManager.saveAllFlags();
                    if (findFirstText(v) instanceof TextView t) t.setText(LimitDialogs.scheduleLabel(context, saved));
                })));
        layout.addView(createDivider(context));
        layout.addView(createEnableAllSwitch(context, enableAllSwitch));
        layout.addView(createDivider(context));

        LinearLayout groupCard = card(context);
        for (ToggleRow s :switches) {
            groupCard.addView(s);
        }
        layout.addView(groupCard);

        registerSectionToggleRows("distract", layout);
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_distraction_free), layout, () -> {
            FeatureFlags.disableStories = disableStoriesSwitch.isChecked();
            FeatureFlags.disableFeed = disableFeedSwitch.isChecked();
            FeatureFlags.disableReels = disableReelsSwitch.isChecked();
            FeatureFlags.disableReelsExceptDM = onlyInDMSwitch.isChecked();
            FeatureFlags.disableExplore = disableExploreSwitch.isChecked();
            FeatureFlags.disableComments = disableCommentsSwitch.isChecked();
        });

        SettingsManager.saveAllFlags();
    }

    /** Bottom navigation bar (#238): hide tabs, reorder them, pick the startup tab, gestures. */
    private static void showNavigationOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        layout.addView(sectionHeader(context, I18n.t(context, R.string.menu_nav_tabs)));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_block, A_SUCCESS, R.string.ig_nav_tab_home, "hideTabHome"),
                flagSwitch(context, R.drawable.ic_block, A_SUCCESS, R.string.ig_nav_tab_reels, "hideTabReels"),
                flagSwitch(context, R.drawable.ic_block, A_SUCCESS, R.string.ig_nav_tab_create, "hideTabCreate"),
                flagSwitch(context, R.drawable.ic_block, A_SUCCESS, R.string.ig_nav_tab_messages, "hideTabMessages"),
                flagSwitch(context, R.drawable.ic_block, A_SUCCESS, R.string.ig_nav_tab_activity, "hideTabActivity"),
                flagSwitch(context, R.drawable.ic_block, A_SUCCESS, R.string.ig_nav_tab_profile, "hideTabProfile")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.menu_nav_order)));
        layout.addView(cardOf(context,
                createActionRow(context, R.drawable.ic_tune, I18n.t(context, R.string.ig_nav_tab_order), A_SUCCESS,
                        v -> showTabOrderDialog(context)),
                createActionRow(context, R.drawable.ic_tune, startupTabLabel(context), A_SUCCESS,
                        v -> showStartupTabDialog(context, (TextView) findFirstText(v)))));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.menu_nav_gestures)));
        layout.addView(cardOf(context, extraSwitch(context, A_SUCCESS, "disableSwipeToCamera"),
                flagSwitch(context, R.drawable.ic_block, A_SUCCESS, R.string.ig_back_leaves_home, "backLeavesHome")));

        registerSectionToggleRows("navigation", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_navigation), layout, () -> {});
    }

    static String[] startupTabNames(Context context) {
        return new String[]{
                I18n.t(context, R.string.ig_dialog_extras_share_domain_off),
                I18n.t(context, R.string.ig_nav_name_home),
                I18n.t(context, R.string.ig_nav_name_reels),
                I18n.t(context, R.string.ig_nav_name_messages),
                I18n.t(context, R.string.ig_nav_name_search),
                I18n.t(context, R.string.ig_nav_name_profile),
                I18n.t(context, R.string.ig_nav_name_activity)};
    }

    private static String startupTabLabel(Context context) {
        int i = java.util.Arrays.asList(ps.reso.instaeclipse.mods.ui.StartupTabHook.TABS).indexOf(FeatureFlags.startupTab);
        return I18n.t(context, R.string.ig_dialog_extras_startup_tab) + "  ·  " + startupTabNames(context)[Math.max(i, 0)];
    }

    /** Which tab Instagram opens on (FeatureFlags.startupTab). */
    private static void showStartupTabDialog(Context context, TextView label) {
        String[] tabs = ps.reso.instaeclipse.mods.ui.StartupTabHook.TABS;
        int current = Math.max(java.util.Arrays.asList(tabs).indexOf(FeatureFlags.startupTab), 0);
        new IeDialog(context)
                .title(I18n.t(context, R.string.ig_dialog_extras_startup_tab))
                .choices(startupTabNames(context), current, which -> {
                    FeatureFlags.startupTab = tabs[which];
                    SettingsManager.saveAllFlags();
                    if (label != null) label.setText(startupTabLabel(context));
                })
                .show();
    }

    /** #238: reorder the bottom-nav tabs (FeatureFlags.navTabOrder). */
    private static void showTabOrderDialog(Context context) {
        final String[] ids = ps.reso.instaeclipse.mods.ui.DistractionFreeUIHook.ORDERABLE_TABS;
        final java.util.Map<String, String> labels = new java.util.HashMap<>();
        labels.put("feed_tab", I18n.t(context, R.string.ig_nav_name_home));
        labels.put("clips_tab", I18n.t(context, R.string.ig_nav_name_reels));
        labels.put("search_tab", I18n.t(context, R.string.ig_nav_name_search));
        labels.put("creation_tab", I18n.t(context, R.string.ig_nav_name_create));
        labels.put("direct_tab", I18n.t(context, R.string.ig_nav_name_messages));
        labels.put("news_tab", I18n.t(context, R.string.ig_nav_name_activity));
        labels.put("profile_tab", I18n.t(context, R.string.ig_nav_name_profile));
        final java.util.List<String> order = new java.util.ArrayList<>();
        for (String n : FeatureFlags.navTabOrder.split(","))
            if (java.util.Arrays.asList(ids).contains(n.trim()) && !order.contains(n.trim())) order.add(n.trim());
        for (String n : ids) if (!order.contains(n)) order.add(n);
        final IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_nav_tab_order));
        final LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            for (int i = 0; i < order.size(); i++) {
                final int idx = i;
                LinearLayout row = new LinearLayout(context);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dlg.dp(16), dlg.dp(2), dlg.dp(6), dlg.dp(2));
                row.setBackground(dlg.cardBg());
                TextView name = new TextView(context);
                name.setText((i + 1) + ".  " + labels.get(order.get(i)));
                name.setTextColor(dlg.text);
                name.setTextSize(BODY_SP);
                row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                for (final int dir : new int[]{-1, 1}) {
                    boolean on = dir < 0 ? idx > 0 : idx < order.size() - 1;
                    int tint = on ? dlg.accent : (dlg.sub & 0x00FFFFFF) | C_BLACK_ALPHA_33;
                    String cd = I18n.t(context, dir < 0 ? R.string.ig_nav_move_up : R.string.ig_nav_move_down);
                    android.graphics.drawable.Drawable arrow = I18n.drawable(context, R.drawable.ic_ui_expand_more);
                    View btn;
                    if (arrow != null) {
                        ImageView iv = new ImageView(context);
                        iv.setImageDrawable(arrow);
                        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                                () -> iv.setImageTintList(android.content.res.ColorStateList.valueOf(tint)));
                        if (dir < 0) iv.setRotation(180f);
                        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                        int p = dlg.dp(13);
                        iv.setPadding(p, p, p, p);
                        btn = iv;
                    } else {
                        TextView b = new TextView(context);
                        b.setText(dir < 0 ? "↑" : "↓");
                        b.setTextSize(GLYPH_LARGE_SP);
                        b.setGravity(Gravity.CENTER);
                        b.setTextColor(tint);
                        btn = b;
                    }
                    btn.setContentDescription(cd);
                    btn.setEnabled(on);
                    if (on) btn.setOnClickListener(v -> {
                        java.util.Collections.swap(order, idx, idx + dir);
                        render[0].run();
                    });
                    row.addView(btn, new LinearLayout.LayoutParams(dlg.dp(48), dlg.dp(48)));
                }
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dlg.dp(8);
                list.addView(row, rlp);
            }
        };
        render[0].run();
        dlg.view(list);
        TextView hint = new TextView(context);
        hint.setText(I18n.t(context, R.string.ig_nav_tab_order_hint));
        hint.setTextColor(dlg.sub);
        hint.setTextSize(FOOTNOTE_SP);
        dlg.view(hint);
        dlg.secondary(I18n.t(context, R.string.ig_nav_tab_order_reset), () -> { FeatureFlags.navTabOrder = ""; SettingsManager.saveAllFlags(); });
        dlg.secondary(context.getString(android.R.string.cancel), null);
        dlg.primary(context.getString(android.R.string.ok), () -> { FeatureFlags.navTabOrder = String.join(",", order); SettingsManager.saveAllFlags(); });
        dlg.show();
    }

    private static void disableAllSwitches(ToggleRow[] switches, ToggleRow master, ToggleRow onlyInDMSwitch) {
        // Extreme Mode / Focus Lock: every row is locked, checked or not, so a feature cannot be
        // turned on (or off) from the very screen that claims to be locked.
        for (ToggleRow s : switches) {
            s.setEnabled(false);
        }
        master.setEnabled(false);
    }

    private static void updateMasterSwitch(ToggleRow enableAllRow, ToggleRow[] switches, ToggleRow disableReelsSwitch, ToggleRow onlyInDMSwitch) {
        enableAllRow.setOnCheckedChangeListener(null);
        enableAllRow.setChecked(areAllEnabled(switches));
        enableAllRow.setOnCheckedChangeListener((buttonView, isChecked) -> {
            for (ToggleRow s : switches) {
                s.setChecked(isChecked);
            }
            onlyInDMSwitch.setEnabled(!FeatureFlags.isExtremeMode && disableReelsSwitch.isChecked());
        });
    }


    /** Feed: what shows up in it (clean-feed filters) and how posts render. */
    private static void showFeedOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_nav_name_home)));
        layout.addView(cardOf(context, feedCatalogRows(context, "open_home_following", "full_screen_home", "disable_home_retap_refresh")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_menu_clean_feed)));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_hide_suggested, "hideSuggestionsInFeed"),
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_hide_threads, "hideThreadsSuggestions"),
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_hide_suggested_reels, "hideSuggestionsInReels"),
                flagSwitch(context, R.drawable.ic_block, A_FEED, R.string.ig_dialog_clean_feed_hide_paid, "hidePaidPartnerships"),
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_hide_liked, "hideLikedPosts"),
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_hide_community_notes, "hideCommunityNotes"),
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_hide_plus, "hidePlusUpsells"),
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_following_only, "followingOnlyFeed"),
                extraSwitch(context, A_FEED, "hideStoriesTray"),
                flagSwitch(context, R.drawable.ic_block, A_FEED, R.string.ig_dialog_misc_disable_discover_people, "disableDiscoverPeople")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_menu_explore)));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_search, A_FEED, R.string.ig_explore_hide_grid, "hideExploreGrid"),
                flagSwitch(context, R.drawable.ic_search, A_FEED, R.string.ig_explore_no_personalization, "exploreNoPersonalization"),
                flagSwitch(context, R.drawable.ic_search, A_FEED, R.string.ig_explore_hide_search_suggestions, "hideSearchSuggestions")));


        // feat_options reads "Options:" (written for the companion app), so drop the colon for a header.
        layout.addView(sectionHeader(context, I18n.t(context, R.string.feat_options).replaceAll("[:：]\\s*$", "")));
        // Date format: only used (and tappable) while "Show exact dates" is on (#265).
        View tsFormat = createActionRow(context, R.drawable.ic_timer, timestampFormatLabel(context), A_FEED,
                v -> showTimestampFormatDialog(context, (TextView) findFirstText(v)));
        setRowEnabled(tsFormat, FeatureFlags.exactTimestamps);
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.ig_dialog_clean_feed_expand_captions, "expandCaptions"),
                flagSwitch(context, R.drawable.ic_timer, A_FEED, R.string.ig_dialog_misc_exact_timestamps, "exactTimestamps",
                        () -> setRowEnabled(tsFormat, FeatureFlags.exactTimestamps)),
                tsFormat,
                extraSwitch(context, A_FEED, "highResolutionImages"),
                flagSwitch(context, R.drawable.ic_search, A_FEED, R.string.ig_dialog_misc_photo_zoom, "enablePhotoZoom"),
                flagSwitch(context, R.drawable.ic_movie, A_FEED, R.string.ig_dialog_misc_disable_video_autoplay, "disableVideoAutoPlay"),
                flagSwitch(context, R.drawable.ic_restart, A_FEED, R.string.ig_confirm_refresh, "confirmFeedRefresh"),
                createActionRow(context, R.drawable.ic_ui_corner_radius, feedCornerLabel(context), A_FEED,
                        v -> showFeedCornerDialog(context, (TextView) findFirstText(v)))));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_post_counts_likes)));
        View likeAnim = createActionRow(context, R.drawable.ic_heart, likeAnimLabel(context), A_FEED, null);
        likeAnim.setOnClickListener(v -> LikeAnimationPicker.show(context, () -> {
            TextView t = (TextView) findFirstText(likeAnim);
            if (t != null) t.setText(likeAnimLabel(context));
        }));
        // One switch: our Characters likes, or Instagram's own like animations, never both.
        setRowEnabled(likeAnim, !FeatureFlags.likeFollowsCharacters);
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_sparkle, A_FEED, R.string.sb_like_follows, "likeFollowsCharacters", () -> {
                    setRowEnabled(likeAnim, !FeatureFlags.likeFollowsCharacters);
                    TextView t = (TextView) findFirstText(likeAnim);
                    if (t != null) t.setText(likeAnimLabel(context));
                }),
                likeAnim));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_post_counts_comments)));
        layout.addView(cardOf(context, feedCatalogRows(context, "comments_without_keyboard", "comment_gif_name", "select_text")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.cat_section_gestures)));
        layout.addView(cardOf(context, feedCatalogRows(context, "disable_pull_to_refresh", "disable_swipe_to_navigate",
                "disable_double_tap_comments", "disable_pinch_zoom", "disable_long_press_preview")));

        // Hide Follow is a real view; Repost and Save are removed from the Litho action bar (FeedUfiButtonsHook).
        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_feed_declutter)));
        java.util.List<View> declutter = new java.util.ArrayList<>();
        declutter.add(flagSwitch(context, R.drawable.ic_eye_off, A_FEED, R.string.ig_feat_hide_feed_follow, "hideFeedFollowButton"));
        java.util.Collections.addAll(declutter, feedCatalogRows(context, "hide_repost_home", "hide_repost_other", "hide_save_home", "hide_save_other"));
        layout.addView(cardOf(context, declutter.toArray(new View[0])));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_feed_video_controls)));
        View skipRow = createActionRow(context, R.drawable.ic_timer, feedSkipLabel(context), A_FEED,
                v -> showFeedSkipDialog(context, (TextView) findFirstText(v)));
        setRowEnabled(skipRow, FeatureFlags.feedVideoDoubleTapSkip);
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_movie, A_FEED, R.string.ig_dialog_feed_video_tap_pause, "feedVideoTapPause"),
                flagSwitch(context, R.drawable.ic_movie, A_FEED, R.string.ig_dialog_feed_video_seek_bar, "feedVideoSeekBar"),
                flagSwitch(context, R.drawable.ic_movie, A_FEED, R.string.ig_dialog_feed_video_hold_2x, "feedVideoHold2x"),
                flagSwitch(context, R.drawable.ic_movie, A_FEED, R.string.ig_dialog_feed_video_double_tap_skip, "feedVideoDoubleTapSkip",
                        () -> setRowEnabled(skipRow, FeatureFlags.feedVideoDoubleTapSkip)),
                skipRow));
        registerSectionToggleRows("feed", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_feed), layout, () -> {});
    }

    private static String likeAnimLabel(Context context) {
        return I18n.t(context, R.string.feed_like_anim) + "  ·  " + (FeatureFlags.likeFollowsCharacters
                ? I18n.t(context, R.string.sb_like_follows_on) : LikeAnimationPicker.label(context));
    }

    /** Rows for the given Feed catalog keys, in this order; unknown keys are skipped. */
    private static View[] feedCatalogRows(Context context, String... keys) {
        java.util.List<View> rows = new java.util.ArrayList<>();
        for (String k : keys) {
            ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e = ps.reso.instaeclipse.utils.feature.FeatureCatalog.entry(k);
            if (e != null) rows.add(catalogRow(context, e, A_FEED, () -> {}));
        }
        return rows.toArray(new View[0]);
    }

    public static final int[] FEED_SKIP_SECONDS = {5, 10, 15, 30};

    private static String feedSkipLabel(Context context) {
        return I18n.t(context, R.string.ig_feed_video_skip_seconds) + "  ·  " + FeatureFlags.feedVideoSkipSeconds + "s";
    }

    /** How far a feed-video double-tap seeks. */
    private static void showFeedSkipDialog(Context context, TextView label) {
        CharSequence[] rows = new CharSequence[FEED_SKIP_SECONDS.length];
        int checked = 0;
        for (int i = 0; i < rows.length; i++) {
            rows[i] = FEED_SKIP_SECONDS[i] + "s";
            if (FEED_SKIP_SECONDS[i] == FeatureFlags.feedVideoSkipSeconds) checked = i;
        }
        new IeDialog(context)
                .title(I18n.t(context, R.string.ig_feed_video_skip_seconds))
                .choices(rows, checked, which -> {
                    FeatureFlags.feedVideoSkipSeconds = FEED_SKIP_SECONDS[which];
                    SettingsManager.saveAllFlags();
                    if (label != null) label.setText(feedSkipLabel(context));
                })
                .show();
    }
    /** Reels, photo and upload quality in one place. */
    private static void showQualityOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        addReelQuality(context, layout);
        layout.addView(cardOf(context,
                extraSwitch(context, A_MEDIA, "highResolutionImages"),
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_max_upload_quality, "maxUploadQuality")));
        registerSectionToggleRows("quality", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_quality), layout, () -> {});
    }

    /** The Reels quality choice on its own (Hold Reels for quality). */
    public static void showReelQualityPicker(Context context) {
        refreshColors();
        String[] labels = {
                I18n.t(context, R.string.ig_dialog_quality_auto),
                I18n.t(context, R.string.ig_dialog_quality_360),
                I18n.t(context, R.string.ig_dialog_quality_480),
                I18n.t(context, R.string.ig_dialog_quality_720),
                I18n.t(context, R.string.ig_dialog_quality_1080),
                I18n.t(context, R.string.ig_dialog_quality_max)
        };
        int[] values = {0, 360, 480, 720, 1080, Integer.MAX_VALUE};
        int selected = 0;
        for (int i = 0; i < values.length; i++) if (values[i] == FeatureFlags.forceReelQuality) selected = i;
        new IeDialog(context)
                .title(I18n.t(context, R.string.ig_dialog_quality_force_reels))
                .message(I18n.t(context, R.string.dl_hold_reels_next))
                .choices(labels, selected, which -> {
                    FeatureFlags.forceReelQuality = values[which];
                    SettingsManager.saveAllFlags();
                })
                .show();
    }

    private static void addReelQuality(Context context, LinearLayout layout) {
        // Force Reels Quality - inline single choice (FeatureFlags.forceReelQuality, 0 = auto).
        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_quality_force_reels)));
        String[] labels = {
                I18n.t(context, R.string.ig_dialog_quality_auto),
                I18n.t(context, R.string.ig_dialog_quality_360),
                I18n.t(context, R.string.ig_dialog_quality_480),
                I18n.t(context, R.string.ig_dialog_quality_720),
                I18n.t(context, R.string.ig_dialog_quality_1080),
                I18n.t(context, R.string.ig_dialog_quality_max)
        };
        int[] values = {0, 360, 480, 720, 1080, Integer.MAX_VALUE};
        int current = FeatureFlags.forceReelQuality;
        LinearLayout qualityCard = tagRowFlag(card(context), "forceReelQuality");
        RadioRow[] rows = new RadioRow[labels.length];
        for (int i = 0; i < labels.length; i++) {
            int idx = i;
            rows[i] = new RadioRow(context, labels[i], values[i] == current);
            rows[i].setOnClickListener(v -> {
                FeatureFlags.forceReelQuality = values[idx];
                SettingsManager.saveAllFlags();
                for (RadioRow r : rows) r.setChecked(false);
                rows[idx].setChecked(true);
            });
            qualityCard.addView(rows[i]);
        }
        layout.addView(qualityCard);
    }

    /** Reels & Stories: forced reel quality, reel scrolling/scrubber, story behaviour. */
    private static void showReelsOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        addReelQuality(context, layout);

        layout.addView(createDivider(context));
        layout.addView(cardOf(context,
                extraSwitch(context, A_APPEARANCE, "reelsAutoScroll"),
                extraSwitch(context, A_APPEARANCE, "reelsLockScroll"),
                flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_dialog_downloader_reel_scrubber, "forceReelScrubber"),
                flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_dialog_reels_hold_left_slow, "holdLeftSlowMotion"),
                flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_background_play_title, "keepVideoPlayingBackground"),
                needsSdk(context, flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_video_pip_title, "videoPictureInPicture"), 35, R.string.requires_android_15),
                extraSwitch(context, A_APPEARANCE, "reelsBlurBars"),
                extraSwitch(context, A_APPEARANCE, "roundReelCorners"),
                flagSwitch(context, R.drawable.ic_block, A_APPEARANCE, R.string.ig_dialog_misc_disable_repost, "disableRepost")));

        // The Characters live in Custom theme > Custom animations; Reels keeps a way there.
        layout.addView(sectionHeader(context, I18n.t(context, R.string.anim_title)));
        layout.addView(cardOf(context, animationsRow(context, A_APPEARANCE)));

        Runnable[] limitChanged = {null};
        Runnable onLimit = () -> {
            limitChanged[0].run();
            ps.reso.instaeclipse.mods.extras.ReelsLimiter.start();
        };
        limitChanged[0] = addReelsLimit(context, layout,
                flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_reels_limit_by_count, "reelsLimitByCount", onLimit),
                flagSwitch(context, R.drawable.ic_timer, A_APPEARANCE, R.string.ig_reels_limit_by_time, "reelsLimitByTime", onLimit));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_reels_clean_up)));
        layout.addView(cardOf(context,
                extraSwitch(context, A_APPEARANCE, "reelsHideFollow"),
                extraSwitch(context, A_APPEARANCE, "reelsHideMetaAi"),
                extraSwitch(context, A_APPEARANCE, "reelsHidePills"),
                extraSwitch(context, A_APPEARANCE, "reelsHideCommentBar")));

        // No row for hideAiReels: like 0.8.3, Instagram's AI label is not readable on every version.
        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_reels_filter_section)));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_reels_filter_caption, "hideReelsByCaption"),
                createActionRow(context, R.drawable.ic_search, I18n.t(context, R.string.ig_reels_filter_caption_title), A_APPEARANCE,
                        v -> showReelCaptionWords(context)),
                flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_reels_filter_language, "hideReelsByLanguage"),
                createActionRow(context, R.drawable.ic_search, I18n.t(context, R.string.ig_reels_filter_language_title), A_APPEARANCE,
                        v -> showReelLanguages(context)),
                flagSwitch(context, R.drawable.ic_movie, A_APPEARANCE, R.string.ig_reels_filter_low_views, "hideLowViewReels"),
                createActionRow(context, R.drawable.ic_movie, I18n.t(context, R.string.ig_reels_filter_threshold_title), A_APPEARANCE,
                        v -> showReelThresholds(context))));
        registerSectionToggleRows("reels", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_reels), layout, () -> {});
    }

    /** Two switches; each one's number, and the break, show only while they matter. */
    private static Runnable addReelsLimit(Context context, LinearLayout layout, View byCount, View byTime) {
        View count = numberRow(context, LimitDialogs.countLabel(context, FeatureFlags.reelsLimitCount), v ->
                LimitDialogs.number(context, R.string.ig_reels_limit_count_label, false, FeatureFlags.reelsLimitCount, LimitDialogs.MAX_REELS, 5, n -> {
                    FeatureFlags.reelsLimitCount = n;
                    saveRow(v, LimitDialogs.countLabel(context, n));
                }));
        View minutes = numberRow(context, LimitDialogs.minutesLabel(context, FeatureFlags.reelsLimitMinutes), v ->
                LimitDialogs.number(context, R.string.ig_reels_limit_time_label, true, FeatureFlags.reelsLimitMinutes, LimitDialogs.MAX_MINUTES, 5, n -> {
                    FeatureFlags.reelsLimitMinutes = n;
                    saveRow(v, LimitDialogs.minutesLabel(context, n));
                }));
        View rest = numberRow(context, LimitDialogs.breakLabel(context, FeatureFlags.reelsBreakMinutes), v ->
                LimitDialogs.number(context, R.string.ig_reels_break, true, FeatureFlags.reelsBreakMinutes, LimitDialogs.MAX_BREAK, 5, n -> {
                    FeatureFlags.reelsBreakMinutes = n;
                    saveRow(v, LimitDialogs.breakLabel(context, n));
                }));
        Runnable show = () -> {
            count.setVisibility(FeatureFlags.reelsLimitByCount ? View.VISIBLE : View.GONE);
            minutes.setVisibility(FeatureFlags.reelsLimitByTime ? View.VISIBLE : View.GONE);
            rest.setVisibility(ps.reso.instaeclipse.utils.feature.ReelsLimit.isOn() ? View.VISIBLE : View.GONE);
        };
        show.run();
        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_reels_limit)));
        layout.addView(cardOf(context, byCount, count, byTime, minutes, rest));
        return show;
    }

    private static View numberRow(Context context, String label, View.OnClickListener onClick) {
        return createActionRow(context, R.drawable.ic_tune, label, A_APPEARANCE, onClick);
    }

    private static void saveRow(View row, String label) {
        SettingsManager.saveAllFlags();
        if (findFirstText(row) instanceof TextView t) t.setText(label);
    }

    /** Multi-line caption word / phrase list for the reel caption filter. */
    public static void showReelCaptionWords(Context context) {
        refreshColors();
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_reels_filter_caption_title));
            final android.widget.EditText words = new android.widget.EditText(context);
            words.setHint(I18n.t(context, R.string.ig_reels_filter_caption_hint));
            words.setSingleLine(false);
            words.setMinLines(3);
            words.setGravity(Gravity.TOP | Gravity.START);
            words.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            words.setTextColor(dlg.text);
            words.setHintTextColor(dlg.sub);
            words.setTextSize(15);
            words.setBackground(dlg.round(dlg.field, 14));
            words.setPadding(dlg.dp(16), dlg.dp(13), dlg.dp(16), dlg.dp(13));
            words.setText(FeatureFlags.reelsBlockedWords);
            dlg.view(words);
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_profile_spoofer_save), () -> {
                FeatureFlags.reelsBlockedWords = words.getText().toString().trim();
                SettingsManager.saveAllFlags();
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    /** Multi-line language list (codes or names) for the reel language filter. */
    public static void showReelLanguages(Context context) {
        refreshColors();
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_reels_filter_language_title));
            final android.widget.EditText langs = new android.widget.EditText(context);
            langs.setHint(I18n.t(context, R.string.ig_reels_filter_language_hint));
            langs.setSingleLine(false);
            langs.setMinLines(2);
            langs.setGravity(Gravity.TOP | Gravity.START);
            langs.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            langs.setTextColor(dlg.text);
            langs.setHintTextColor(dlg.sub);
            langs.setTextSize(15);
            langs.setBackground(dlg.round(dlg.field, 14));
            langs.setPadding(dlg.dp(16), dlg.dp(13), dlg.dp(16), dlg.dp(13));
            langs.setText(FeatureFlags.reelsBlockedLanguages);
            dlg.view(langs);
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_profile_spoofer_save), () -> {
                FeatureFlags.reelsBlockedLanguages = langs.getText().toString().trim();
                SettingsManager.saveAllFlags();
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    /** Minimum view and like thresholds for the low-view reel filter (0 = ignore that count). */
    public static void showReelThresholds(Context context) {
        refreshColors();
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_reels_filter_threshold_title));
            android.widget.EditText views = dlg.input(I18n.t(context, R.string.ig_reels_filter_min_views));
            views.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            views.setText(String.valueOf(FeatureFlags.reelMinViews));
            android.widget.EditText likes = dlg.input(I18n.t(context, R.string.ig_reels_filter_min_likes));
            likes.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            likes.setText(String.valueOf(FeatureFlags.reelMinLikes));
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_profile_spoofer_save), () -> {
                FeatureFlags.reelMinViews = Math.max(0, parseSpoofCount(views.getText().toString()));
                FeatureFlags.reelMinLikes = Math.max(0, parseSpoofCount(likes.getText().toString()));
                SettingsManager.saveAllFlags();
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }
    private static void showStoriesOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_story_ring, A_APPEARANCE, R.string.ig_dialog_misc_disable_story_autoswipe, "disableStoryFlipping"),
                flagSwitch(context, R.drawable.ic_at, A_APPEARANCE, R.string.ig_dialog_misc_view_story_mentions, "enableStoryMentions"),
                flagSwitch(context, R.drawable.ic_link, A_APPEARANCE, R.string.ig_dialog_misc_story_links, "storyLinks"),
                flagSwitch(context, R.drawable.ic_info, A_APPEARANCE, R.string.ig_dialog_misc_story_info, "storyInfo"),
                flagSwitch(context, R.drawable.ic_search, A_APPEARANCE, R.string.ig_dialog_misc_viewer_search, "storyViewerSearch"),
                flagSwitch(context, R.drawable.ic_ui_person, A_APPEARANCE, R.string.ig_dialog_clean_feed_hide_suggested_stories, "hideStorySuggestions")));

        // Story tray filter and ring size (Piko ports)
        // Story tray size + ring color (Ports)
        View ringColorRow = createActionRow(context, R.drawable.ic_ui_droplet, storyRingColorLabel(context).toString(), A_APPEARANCE,
                v -> showStoryRingColorDialog(context, (TextView) findFirstText(v)));
        View ringSwatchText = findFirstText(ringColorRow);
        if (ringSwatchText instanceof TextView tv) tv.setText(storyRingColorLabel(context));
        layout.addView(cardOf(context,
                createActionRow(context, R.drawable.ic_ui_layers_tray, storyTraySizeLabel(context), A_APPEARANCE,
                        v -> showStoryTraySizeDialog(context, (TextView) findFirstText(v))),
                ringColorRow));

        registerSectionToggleRows("stories", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_stories), layout, () -> {});
    }


    /**
     * Builds the grouped "Lock" card: the two independent lock toggles (Lock DMs / Lock whole app - 
     * enable either, or both), the "always ask" option, and the set/change-passcode row. Disabling
     * either lock requires the current passcode.
     */
    private static LinearLayout buildLockCard(Context context) {
        LinearLayout cardView = card(context);

        // 1. Set / change the passcode (shared by both locks; stored as a salted SHA-256 hash).
        cardView.addView(createActionRow(context, R.drawable.ic_shield,
                I18n.t(context, R.string.ig_dialog_misc_lock_dms_set), A_SOCIAL,
                v -> promptChangeDmPasscode(context)));

        // 2. Lock whole app - gate the ENTIRE app (independent of Lock DMs).
        ToggleRow lockApp = createSwitch(context, R.drawable.ic_shield, A_SOCIAL,
                I18n.t(context, R.string.ig_dialog_misc_lock_whole_app), FeatureFlags.lockWholeApp);
        lockApp.setOnCheckedChangeListener((b, checked) -> {
            if (suppressLockToggle) return;
            if (!checked && FeatureFlags.lockDirectPasscode != null && !FeatureFlags.lockDirectPasscode.isEmpty()) {
                suppressLockToggle = true;
                lockApp.setChecked(true);
                suppressLockToggle = false;
                promptDisableLock(context, lockApp, true);
            } else {
                FeatureFlags.lockWholeApp = checked;
                SettingsManager.saveAllFlags();
            }
        });
        cardView.addView(lockApp);

        // 3. Lock DMs - gate just the DM inbox.
        ToggleRow lockDms = createSwitch(context, R.drawable.ic_shield, A_SOCIAL,
                I18n.t(context, R.string.ig_dialog_misc_lock_dms), FeatureFlags.lockDirectMessages);
        lockDms.setOnCheckedChangeListener((b, checked) -> {
            if (suppressLockToggle) return;
            if (!checked && FeatureFlags.lockDirectPasscode != null && !FeatureFlags.lockDirectPasscode.isEmpty()) {
                suppressLockToggle = true;
                lockDms.setChecked(true);
                suppressLockToggle = false;
                promptDisableLock(context, lockDms, false);
            } else {
                FeatureFlags.lockDirectMessages = checked;
                SettingsManager.saveAllFlags();
            }
        });
        cardView.addView(lockDms);

        // 4. Re-lock every time - re-prompt whenever you leave the locked surface (not just on close).
        ToggleRow alwaysAsk = createSwitch(context, R.drawable.ic_shield, A_SOCIAL,
                I18n.t(context, R.string.ig_dialog_misc_lock_dms_always), FeatureFlags.lockDirectAlways);
        alwaysAsk.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.lockDirectAlways = checked;
            SettingsManager.saveAllFlags();
        });
        cardView.addView(alwaysAsk);

        // 5. Use fingerprint - prompt biometrics on unlock when the device has one enrolled.
        ToggleRow useFp = createSwitch(context, R.drawable.ic_shield, A_SOCIAL,
                I18n.t(context, R.string.ig_dialog_misc_lock_fingerprint), FeatureFlags.lockUseFingerprint);
        useFp.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.lockUseFingerprint = checked;
            SettingsManager.saveAllFlags();
        });
        cardView.addView(useFp);

        // 6. Lockable Saved collections (#219) - 🔒 button in a collection; uses the code above.
        ToggleRow lockColl = createSwitch(context, R.drawable.ic_shield, A_SOCIAL,
                I18n.t(context, R.string.ig_locked_coll_setting_short), FeatureFlags.lockSavedCollections);
        lockColl.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.lockSavedCollections = checked;
            SettingsManager.saveAllFlags();
        });
        cardView.addView(lockColl);

        return cardView;
    }

    /** Likes & Comments: like gestures, copy/search in comments and captions. */
    private static void showLikesCommentsOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_heart, A_SOCIAL, R.string.ig_dialog_misc_disable_double_tap_like, "disableDoubleTapLike"),
                flagSwitch(context, R.drawable.ic_heart, A_SOCIAL, R.string.ig_dialog_misc_like_undo, "likeUndo"),
                flagSwitch(context, R.drawable.ic_content_copy, A_SOCIAL, R.string.ig_dialog_misc_copy_comment, "enableCopyComment"),
                flagSwitch(context, R.drawable.ic_search, A_SOCIAL, R.string.ig_dialog_misc_comment_search, "commentSearch"),
                flagSwitch(context, R.drawable.ic_content_copy, A_SOCIAL, R.string.ig_dialog_misc_copy_caption, "enableCaptionCopy"),
                flagSwitch(context, R.drawable.ic_ui_heart_check, A_SOCIAL, R.string.ig_confirm_likes, "confirmLikes"),
                flagSwitch(context, R.drawable.ic_notification, A_SOCIAL, R.string.ig_confirm_follows, "confirmFollows")));
        registerSectionToggleRows("interactions", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_likes_comments), layout, () -> {});
    }

    /** Profiles: follows-you label, follower toast, follow-list export, Saved on profile. */
    private static void showProfilesOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_notification, A_SOCIAL, R.string.ig_dialog_misc_profile_follows_label, "profileFollowsYouLabel"),
                flagSwitch(context, R.drawable.ic_notification, A_SOCIAL, R.string.ig_dialog_fancy_bio_font, "fancyBioFont"),
                flagSwitch(context, R.drawable.ic_notification, A_SOCIAL, R.string.ig_dialog_confirm_follow, "confirmFollow"),
                flagSwitch(context, R.drawable.ic_notification, A_SOCIAL, R.string.ig_dialog_confirm_unfollow, "confirmUnfollow"),
                flagSwitch(context, R.drawable.ic_block, A_SOCIAL, R.string.ig_dialog_hide_threads_button, "hideThreadsButton"),
                flagSwitch(context, R.drawable.ic_notification, A_SOCIAL, R.string.ig_dialog_misc_show_follower_toast, "showFollowerToast"),
                flagSwitch(context, R.drawable.ic_download, A_SOCIAL, R.string.ig_dialog_misc_follow_export, "followListExport"),
                flagSwitch(context, R.drawable.ic_eye, A_SOCIAL, R.string.ig_feat_followers_history, "followersHistory"),
                flagSwitch(context, R.drawable.ic_save, A_SOCIAL, R.string.ig_saved_on_profile, "savedOnProfile"),
                flagSwitch(context, R.drawable.ic_story_ring, A_SOCIAL, R.string.ig_dialog_hide_profile_highlights, "hideProfileHighlights"),
                // Song, bio links and interests have no row: Instagram draws them in Compose, so they can't be hidden by view id.
                flagSwitch(context, R.drawable.ic_block, A_SOCIAL, R.string.ig_dialog_hide_profile_banners, "hideProfileBanners"),
                flagSwitch(context, R.drawable.ic_content_copy, A_SOCIAL, R.string.ig_profile_menu_tools, "profileMenuTools"),
                flagSwitch(context, R.drawable.ic_heart, A_SOCIAL, R.string.ig_post_counts_feature, "postCountSpoof"),
                flagSwitch(context, R.drawable.ic_eye, A_SOCIAL, R.string.ig_profile_spoofer, "profileSpoofer"),
                createActionRow(context, R.drawable.ic_tune, I18n.t(context, R.string.ig_profile_spoofer_edit), A_SOCIAL,
                        v -> showProfileSpoofDialog(context)),
                createActionRow(context, R.drawable.ic_ui_chart_analyzer, I18n.t(context, R.string.an_open), A_SOCIAL,
                        v -> openCompanionScreen(context, ps.reso.instaeclipse.utils.ipc.BrokerPayload.ANALYZER)),
                flagSwitch(context, R.drawable.ic_ui_chart_analyzer, A_SOCIAL, R.string.an_enable, "ownAnalyzer"),
                flagSwitch(context, R.drawable.ic_ui_timer, A_SOCIAL, R.string.an_full_enable, "ownAnalyzerFullUpdate"),
                flagSwitch(context, R.drawable.ic_search, A_SOCIAL, R.string.ig_profile_analyzer, "profileAnalyzer"),
                createActionRow(context, R.drawable.ic_eye, I18n.t(context, R.string.ig_pa_watchlist), A_SOCIAL,
                        v -> ps.reso.instaeclipse.mods.misc.ProfileAnalyzer.showWatchlist(context))));
        registerSectionToggleRows("profiles", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_profiles), layout, () -> {});
    }

    // ==== CATALOG ROWS ====
    // Rows for FeatureCatalog entries (declarative features added in 0.10.0): one renderer for every
    // type, so a feature only needs its catalog line, strings and hook.

    /** {@code label} followed by the "New" pill. */
    private static CharSequence newLabel(Context context, CharSequence label) {
        return ps.reso.instaeclipse.utils.ui.NewBadge.append(label, I18n.t(context, R.string.badge_new),
                context.getResources().getDisplayMetrics().density, C_PRIMARY_CONTAINER, C_ON_PRIMARY_CONTAINER);
    }

    /** Adds a card with every catalog entry of {@code section}; nothing when the section has none. */
    private static void addCatalogCard(Context context, LinearLayout layout, String section, String accentHex) {
        java.util.List<ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry> entries =
                ps.reso.instaeclipse.utils.feature.FeatureCatalog.section(section);
        if (entries.isEmpty()) return;
        java.util.Map<String, View> rows = new java.util.LinkedHashMap<>();
        Runnable syncParents = () -> {
            for (ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e : entries) {
                if (e.parent != null && rows.get(e.key) != null) {
                    setRowEnabled(rows.get(e.key), ps.reso.instaeclipse.utils.feature.FeatureCatalog.on(e.parent));
                }
            }
        };
        for (ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e : entries) {
            rows.put(e.key, catalogRow(context, e, accentHex, syncParents));
        }
        syncParents.run();
        layout.addView(cardOf(context, rows.values().toArray(new View[0])));
    }

    private static View catalogRow(Context context, ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e,
                                   String accentHex, Runnable afterChange) {
        String label = I18n.t(context, e.label);
        if (e.restart) label = label + " · " + I18n.t(context, R.string.ig_feat_restart_needed);
        String summary = e.summary == 0 ? null : I18n.t(context, e.summary);
        switch (e.type) {
            case BOOL: {
                ToggleRow row = createSwitch(context, e.icon, accentHex, label,
                        ps.reso.instaeclipse.utils.feature.FeatureCatalog.raw(e.key));
                row.setSummary(summary);
                if (e.isNew() && pillOnce(row, e.key)) row.markNew();
                row.setOnCheckedChangeListener((b, checked) -> {
                    ps.reso.instaeclipse.utils.feature.FeatureCatalog.set(e.key, checked);
                    SettingsManager.saveAllFlags();
                    afterChange.run();
                });
                return ifSupported(context, tagRowFlag(row, e.key), e.key);
            }
            default: {
                View row = tagRowFlag(createActionRow(context, e.icon, label, accentHex, v -> editCatalogValue(context, e, v, afterChange)), e.key);
                CharSequence title = e.isNew() && pillOnce(row, e.key) ? newLabel(context, label) : label;
                TextView t = (TextView) findFirstText(row);
                if (t != null) t.setText(title);
                setCatalogSubtitle(context, row, e, summary);
                return row;
            }
        }
    }

    /** Summary line for value rows: the current value, then the description. */
    private static void setCatalogSubtitle(Context context, View row, ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e, String summary) {
        if (!(row instanceof LinearLayout)) return;
        String value = catalogValueText(context, e);
        String text = summary == null ? value : value + " · " + summary;
        Object tag = row.getTag(R.id.ie_catalog_subtitle);
        TextView sub;
        if (tag instanceof TextView) {
            sub = (TextView) tag;
        } else {
            TextView label = (TextView) findFirstText(row);
            if (label == null || !(label.getParent() instanceof LinearLayout)) return;
            LinearLayout parent = (LinearLayout) label.getParent();
            int i = parent.indexOfChild(label);
            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(label.getLayoutParams());
            parent.removeViewAt(i);
            label.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            texts.addView(label);
            sub = new TextView(context);
            sub.setTextSize(LABEL_SP);
            sub.setTextColor(C_TEXT2);
            texts.addView(sub);
            parent.addView(texts, i);
            row.setTag(R.id.ie_catalog_subtitle, sub);
        }
        sub.setText(text);
    }

    private static String catalogValueText(Context context, ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e) {
        Object v = ps.reso.instaeclipse.utils.feature.FeatureCatalog.value(e);
        switch (e.type) {
            case CHOICE: {
                int i = v instanceof Integer ? (Integer) v : e.def;
                return e.choices != null && i >= 0 && i < e.choices.length ? I18n.t(context, e.choices[i]) : String.valueOf(i);
            }
            case NUMBER:
                return String.valueOf(v);
            case TEXT: {
                int n = ps.reso.instaeclipse.utils.feature.FeatureCatalog.lines(e.key).size();
                return n == 0 ? I18n.t(context, R.string.feat_count_off) : I18n.t(context, R.string.cat_items_count, n);
            }
            default:
                return "";
        }
    }

    private static void editCatalogValue(Context context, ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e,
                                         View row, Runnable afterChange) {
        IeDialog dlg = new IeDialog(context).title(I18n.t(context, e.label));
        Runnable done = () -> {
            SettingsManager.saveAllFlags();
            setCatalogSubtitle(context, row, e, e.summary == 0 ? null : I18n.t(context, e.summary));
            afterChange.run();
        };
        if (e.type == ps.reso.instaeclipse.utils.feature.FeatureCatalog.Type.CHOICE) {
            String[] items = new String[e.choices.length];
            for (int i = 0; i < items.length; i++) items[i] = I18n.t(context, e.choices[i]);
            Object cur = ps.reso.instaeclipse.utils.feature.FeatureCatalog.value(e);
            dlg.choices(items, cur instanceof Integer ? (Integer) cur : e.def, which -> {
                ps.reso.instaeclipse.utils.feature.FeatureCatalog.set(e.key, which);
                done.run();
            });
        } else {
            android.widget.EditText input = new android.widget.EditText(context);
            Object cur = ps.reso.instaeclipse.utils.feature.FeatureCatalog.value(e);
            if (e.type == ps.reso.instaeclipse.utils.feature.FeatureCatalog.Type.NUMBER) {
                input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
                input.setHint(e.range[0] + " – " + e.range[1]);
            } else {
                input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                input.setMinLines(4);
                input.setHint(R.string.cat_text_hint);
            }
            input.setText(cur == null ? "" : String.valueOf(cur));
            int pad = dp(context, 20);
            android.widget.FrameLayout wrap = new android.widget.FrameLayout(context);
            wrap.setPadding(pad, dp(context, 8), pad, 0);
            wrap.addView(input);
            dlg.view(wrap);
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(context.getString(android.R.string.ok), () -> {
                String t = input.getText().toString();
                if (e.type == ps.reso.instaeclipse.utils.feature.FeatureCatalog.Type.NUMBER) {
                    int n;
                    try { n = Integer.parseInt(t.trim()); } catch (NumberFormatException ex) { n = e.def; }
                    ps.reso.instaeclipse.utils.feature.FeatureCatalog.set(e.key,
                            ps.reso.instaeclipse.utils.feature.FeatureCatalog.clamp(e, n));
                } else {
                    ps.reso.instaeclipse.utils.feature.FeatureCatalog.set(e.key, t.length() > 20000 ? t.substring(0, 20000) : t);
                }
                done.run();
            });
        }
        dlg.show();
    }

    /** Appends the "New" pill to a menu row's label when {@code isNew}. */
    private static View withNew(Context context, View row, boolean isNew) {
        if (!isNew) return row;
        View t = findFirstText(row);
        if (t instanceof TextView && !ps.reso.instaeclipse.utils.ui.NewBadge.has(((TextView) t).getText()))
            ((TextView) t).setText(newLabel(context, ((TextView) t).getText()));
        return row;
    }

    /**
     * True while {@code section} has a feature added in this release whose row the user hasn't
     * seen yet (the menu row gets the pill). Opening the section marks its rows seen as they show.
     */
    private static boolean sectionHasNew(String... sections) {
        java.util.List<String> fresh = new java.util.ArrayList<>();
        for (String sec : sections) {
            for (ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e
                    : ps.reso.instaeclipse.utils.feature.FeatureCatalog.section(sec)) {
                if (e.isNew()) fresh.add(e.key);
            }
        }
        return ps.reso.instaeclipse.utils.feature.NewSeen.anyUnseen(fresh, SettingsManager.newSeen());
    }

    private static boolean flagsHaveNew(java.util.Collection<String> flags) {
        return ps.reso.instaeclipse.utils.feature.NewSeen.anyUnseen(flags, SettingsManager.newSeen());
    }

    /**
     * True when {@code key}'s pill hasn't been seen yet; then the row is watched and the pill is
     * remembered as seen once the row is on screen (it stays on this row until the menu is drawn again).
     */
    private static boolean pillOnce(View row, String key) {
        if (ps.reso.instaeclipse.utils.feature.NewSeen.isSeen(SettingsManager.newSeen(), key)) return false;
        ps.reso.instaeclipse.utils.ui.NewBadge.onceOnScreen(row, () -> SettingsManager.markNewSeen(key));
        return true;
    }

    /** The pill on an action row until the row has been seen once. */
    private static View withNew(Context context, View row, String key) {
        return withNew(context, row, pillOnce(row, key));
    }

    /** Count of switched-on catalog features in the sections, for a menu row's subtitle. */
    private static int catalogOn(String... sections) {
        int n = 0;
        for (String sec : sections) {
            for (ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e
                    : ps.reso.instaeclipse.utils.feature.FeatureCatalog.section(sec)) {
                if (e.type == ps.reso.instaeclipse.utils.feature.FeatureCatalog.Type.BOOL
                        && ps.reso.instaeclipse.utils.feature.FeatureCatalog.raw(e.key)) n++;
            }
        }
        return n;
    }

    /** Action row (icon, label, tap). */
    public static View actionRow(Context context, int iconRes, String label, String accentHex, Runnable onTap) {
        refreshColors();
        return createActionRow(context, iconRes, label, accentHex, v -> onTap.run());
    }

    /** App & Account: account limit, notification fix, InstaEclipse's own toasts. */
    private static void showAppOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                extraSwitch(context, A_PRIMARY, "unlimitedAccounts"),
                extraSwitch(context, A_PRIMARY, "fixNotificationRegistration"),
                flagSwitch(context, R.drawable.ic_notification, A_PRIMARY, R.string.ig_dialog_misc_show_feature_toasts, "showFeatureToasts"),
                flagSwitch(context, R.drawable.ic_timer, A_PRIMARY, R.string.ig_stop_background_heartbeat, "stopBackgroundHeartbeat"),
                flagSwitch(context, R.drawable.ic_timer, A_PRIMARY, R.string.ig_stop_upload_alarm, "stopUploadAlarm"),
                flagSwitch(context, R.drawable.ic_timer, A_PRIMARY, R.string.ig_stop_background_prefetch, "stopBackgroundPrefetch"),
                flagSwitch(context, R.drawable.ic_timer, A_PRIMARY, R.string.ie_safe_pacing, "safePacing")));
        layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ie_safe_pacing_hint)));
        if (ps.reso.instaeclipse.ota.Ota.available()) {
            layout.addView(cardOf(context, flagSwitch(context, R.drawable.ic_restart, A_PRIMARY, R.string.ie_auto_fixes, "autoFixes")));
            layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ie_auto_fixes_hint)));
        }
        layout.addView(createDivider(context));
        layout.addView(withNew(context, createActionRow(context, R.drawable.ic_ui_external,
                I18n.t(context, R.string.ig_open_links_here), A_PRIMARY, v -> openLinkHandlingSettings(context)), "row:openLinksHere"));
        layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ig_open_links_here_hint)));
        // Group / mute Instagram's notifications (ported from HushGram).
        ToggleRow group = flagSwitch(context, R.drawable.ic_notification, A_PRIMARY, R.string.ig_notif_group_title, "groupNotifications", () -> {
            // Turned off: our summaries come down at once; the notifications under them stay.
            if (!FeatureFlags.groupNotifications) ps.reso.instaeclipse.mods.extras.NotificationControlHook.switchedOff(context);
        });
        layout.addView(createInfoSection(context, I18n.t(context, R.string.ig_notif_group_title),
                I18n.t(context, R.string.ig_notif_group_sub)));
        layout.addView(cardOf(context,
                group,
                flagSwitch(context, R.drawable.ic_notification, A_PRIMARY, R.string.ig_notif_group_by_type, "groupNotificationsByType"),
                createActionRow(context, R.drawable.ic_block, mutedChannelsLabel(context), A_PRIMARY,
                        v -> showMutedChannelsDialog(context, (TextView) findFirstText(v)))));
        registerSectionToggleRows("app", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_app), layout, () -> {});
    }

    /** "Mute notification types" action-row label, with the count when something is muted. */
    private static String mutedChannelsLabel(Context context) {
        int n = ps.reso.instaeclipse.mods.extras.NotificationControlHook
                .mutedChannels(FeatureFlags.mutedNotificationChannels).size();
        return n == 0 ? I18n.t(context, R.string.ig_notif_mute_title)
                : I18n.t(context, R.string.ig_notif_mute_count, n);
    }

    /** Multi-select of Instagram's notification channels; checked ones are dropped before the shade. */
    private static void showMutedChannelsDialog(Context context, TextView label) {
        java.util.Set<String> muted = ps.reso.instaeclipse.mods.extras.NotificationControlHook
                .mutedChannels(FeatureFlags.mutedNotificationChannels);
        java.util.List<String[]> offered = ps.reso.instaeclipse.mods.extras.NotificationControlHook
                .offeredChannels(context, muted);

        IeDialog dlg = new IeDialog(context)
                .title(I18n.t(context, R.string.ig_notif_mute_title))
                .message(I18n.t(context, R.string.ig_notif_mute_sub));

        if (offered.isEmpty()) {
            dlg.quote(I18n.t(context, R.string.ig_notif_mute_empty), 6); // quote() adds itself to the dialog
            dlg.secondary(context.getString(android.R.string.ok), null);
            dlg.show();
            return;
        }

        final java.util.List<String> ids = new java.util.ArrayList<>();
        final java.util.List<android.widget.CheckBox> boxes = new java.util.ArrayList<>();
        for (String[] each : offered) {
            ids.add(each[0]);
            boxes.add(dlg.checkBox(each[1], muted.contains(each[0])));
        }

        dlg.secondary(context.getString(android.R.string.cancel), null);
        dlg.primary(I18n.t(context, R.string.ig_profile_spoofer_save), () -> {
            java.util.Set<String> picked = new java.util.HashSet<>();
            for (int i = 0; i < boxes.size(); i++) {
                if (boxes.get(i).isChecked()) picked.add(ids.get(i));
            }
            FeatureFlags.mutedNotificationChannels =
                    ps.reso.instaeclipse.mods.extras.NotificationControlHook.joinChannels(picked);
            SettingsManager.saveAllFlags();
            if (label != null) label.setText(mutedChannelsLabel(context));
        });
        dlg.show();
    }
    /** Android's "Open by default" page for Instagram (API 31+), else its app info page. */
    private static void openLinkHandlingSettings(Context context) {
        String pkg = context.getPackageName();
        android.net.Uri data = android.net.Uri.parse("package:" + pkg);
        for (String action : linkSettingsActions(android.os.Build.VERSION.SDK_INT)) {
            try {
                context.startActivity(new android.content.Intent(action, data)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (Throwable ignored) { /* try the next page */ }
        }
        ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_open_links_here_failed), android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Pure, unit-tested: settings pages to try, best first. */
    static String[] linkSettingsActions(int sdk) {
        String details = "android.settings.APPLICATION_DETAILS_SETTINGS";
        return sdk >= 31 ? new String[]{"android.settings.APP_OPEN_BY_DEFAULT_SETTINGS", details} : new String[]{details};
    }

    /** Top-level "Lock" section (Privacy group) - the grouped passcode-lock card. */
    private static void showLockOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(buildLockCard(context));
        registerSectionToggleRows("lock", layout);
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_misc_lock_section), layout, () -> {});
    }

    /** Hide Specific Chats: account-scoped manager and an independent optional header shortcut. */
    private static void showHideChatsOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        LinearLayout hideCard = card(context);
        ToggleRow hideChats = ifSupported(context, createSwitch(context, R.drawable.ic_eye_off, A_PRIVACY,
                I18n.t(context, R.string.ig_dialog_misc_hide_chats), FeatureFlags.hideSpecificChats), "hideSpecificChats");
        hideChats.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.hideSpecificChats = checked;
            SettingsManager.saveAllFlags();
            ps.reso.instaeclipse.mods.ghost.ConversationMenuHook.refreshAll();
            ps.reso.instaeclipse.mods.ghost.HideChatsHook.refreshKnownAccounts();
        });
        hideCard.addView(hideChats);
        hideCard.addView(flagSwitch(context, R.drawable.ic_eye_off, A_PRIVACY,
                R.string.ie_show_hide_button, "showHideChatButton",
                ps.reso.instaeclipse.mods.ghost.ConversationMenuHook::refreshAll));
        hideCard.addView(createActionRow(context, R.drawable.ic_chat,
                I18n.t(context, R.string.ie_chat_actions), A_PRIVACY,
                v -> ps.reso.instaeclipse.mods.ghost.ConversationMenuHook.show(activityOf(context))));
        hideCard.addView(createActionRow(context, R.drawable.ic_eye,
                I18n.t(context, R.string.ig_hide_chats_manage), A_PRIVACY, v -> showHiddenChats(context)));
        layout.addView(hideCard);

        layout.addView(createInfoSection(context, "",
                I18n.t(context, R.string.ig_hide_chats_hint)));

        registerSectionToggleRows("hidechats", layout);
        showSectionDialog(context, I18n.t(context, R.string.ig_hide_chats_title), layout, () -> {});
    }

    /** Unwraps an Activity from a Context (dialogs run inside IG's activity, possibly wrapped). */
    private static Activity activityOf(Context c) {
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    /** Manager listing hidden chats with per-row unhide buttons. */
    private static void showHiddenChats(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        Activity activity = activityOf(context);
        String account = ps.reso.instaeclipse.utils.ghost.CurrentConversation.accountId(activity);
        if (account == null) {
            layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ie_chat_account_unresolved)));
            showSectionDialog(context, I18n.t(context, R.string.ig_hide_chats_manage), layout, () -> {});
            return;
        }
        java.util.Map<String, String> hidden = ps.reso.instaeclipse.utils.ghost.HiddenThreads.all(account);
        if (ps.reso.instaeclipse.utils.ghost.HiddenThreads.lastError() != null) {
            layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ie_hidden_state_unavailable)));
        }
        if (!ps.reso.instaeclipse.utils.ghost.HiddenThreads.legacyEntries().isEmpty()) {
            layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ie_hidden_legacy)));
        }
        if (hidden.isEmpty()) {
            layout.addView(createInfoSection(context, I18n.t(context, R.string.ig_hide_chats_title),
                    I18n.t(context, R.string.ig_hide_chats_empty)));
            showSectionDialog(context, I18n.t(context, R.string.ig_hide_chats_manage), layout, () -> {});
            return;
        }
        LinearLayout cardView = card(context);
        for (java.util.Map.Entry<String, String> e : hidden.entrySet()) {
            final String id = e.getKey();
            String label = (e.getValue() == null || e.getValue().isEmpty()) ? id : e.getValue();
            cardView.addView(createActionRow(context, R.drawable.ic_eye, label + "  ·  "
                    + I18n.t(context, R.string.ig_hide_chats_unhide), A_SOCIAL, v -> {
                if (!account.equals(ps.reso.instaeclipse.utils.ghost.CurrentConversation.accountId(activity))) {
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                            I18n.t(context, R.string.ie_chat_changed), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!ps.reso.instaeclipse.utils.ghost.HiddenThreads.unhide(account, id).success) {
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context,
                            I18n.t(context, R.string.ie_hidden_save_failed), Toast.LENGTH_SHORT).show();
                    return;
                }
                ps.reso.instaeclipse.mods.ghost.HideChatsHook.refreshAccount(account);
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_hide_chat_unhidden), Toast.LENGTH_SHORT).show();
                ((View) v).setEnabled(false);
                ((View) v).setAlpha(ALPHA_DISABLED);
            }));
        }
        layout.addView(cardView);
        showSectionDialog(context, I18n.t(context, R.string.ig_hide_chats_manage), layout, () -> {});
    }

    private static boolean suppressLockToggle = false;

    /** A numeric passcode field for the lock dialogs: the dialog's rounded input, centered and large. */
    private static android.widget.EditText pinInput(IeDialog dlg, String hint) {
        android.widget.EditText e = dlg.input(hint);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        e.setGravity(Gravity.CENTER);
        e.setTextSize(PIN_INPUT_SP);
        e.setLetterSpacing(0.2f);
        return e;
    }

    private static void toastWrongPass(Context context) {
        ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, ps.reso.instaeclipse.mods.ui.LockDirectMessagesHook.lockoutSecondsLeft() > 0
                ? ps.reso.instaeclipse.mods.ui.LockDirectMessagesHook.failureText(context)
                : I18n.t(context, R.string.ig_dialog_misc_lock_dms_wrong), Toast.LENGTH_SHORT).show();
    }

    /** Turning the Lock-DMs toggle OFF requires the current passcode. */
    private static void promptDisableLock(Context context, ToggleRow lockSwitch) {
        promptDisableLock(context, lockSwitch, false);
    }

    /** Turning a lock toggle OFF requires the current passcode; on success disable + save, otherwise
     *  the toggle stays on. wholeApp=true disables the whole-app lock, else the DM lock.
     *  Cancel / ✕ leave the toggle on. */
    private static void promptDisableLock(Context context, ToggleRow lockSwitch, boolean wholeApp) {
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_dialog_misc_lock_dms_disable));
            final android.widget.EditText cur = pinInput(dlg, I18n.t(context, R.string.ig_dialog_misc_lock_dms_current));
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(context.getString(android.R.string.ok), () -> {
                if (ps.reso.instaeclipse.mods.ui.LockDirectMessagesHook.checkPass(cur.getText().toString())) {
                    if (wholeApp) FeatureFlags.lockWholeApp = false;
                    else          FeatureFlags.lockDirectMessages = false;
                    suppressLockToggle = true;
                    lockSwitch.setChecked(false);
                    suppressLockToggle = false;
                    SettingsManager.saveAllFlags();
                } else {
                    toastWrongPass(context);
                }
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    /** If a DM passcode already exists, require the current one before changing it. */
    private static void promptChangeDmPasscode(Context context) {
        String existing = FeatureFlags.lockDirectPasscode;
        if (existing == null || existing.isEmpty()) { promptSetNewDmPasscode(context); return; }
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_dialog_misc_lock_dms_current));
            final android.widget.EditText cur = pinInput(dlg, I18n.t(context, R.string.ig_dialog_misc_lock_dms_current));
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(context.getString(android.R.string.ok), () -> {
                if (ps.reso.instaeclipse.mods.ui.LockDirectMessagesHook.checkPass(cur.getText().toString())) {
                    promptSetNewDmPasscode(context);
                } else {
                    toastWrongPass(context);
                }
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    /** Lists opened with the passcode stay open for this long, so going back and forth doesn't ask again. */
    private static final long UNLOCKED_MS = 60_000;
    private static final java.util.Map<String, Long> unlockedAt = new java.util.HashMap<>();

    /** Runs {@code open}, after the passcode when the lock {@code key} is on and a passcode is set. */
    static void openLocked(Context context, String key, Runnable open) {
        String pass = FeatureFlags.lockDirectPasscode;
        Long last = unlockedAt.get(key);
        if (!ps.reso.instaeclipse.utils.feature.FeatureCatalog.on(key) || pass == null || pass.isEmpty()
                || last != null && android.os.SystemClock.elapsedRealtime() - last < UNLOCKED_MS) {
            open.run();
            return;
        }
        Activity a = null;
        for (Context c = context; c instanceof android.content.ContextWrapper; c = ((android.content.ContextWrapper) c).getBaseContext())
            if (c instanceof Activity) { a = (Activity) c; break; }
        if (a == null) return;
        ps.reso.instaeclipse.mods.ui.LockedCollectionsHook.askPasscode(a, I18n.t(context, R.string.ig_dialog_unsent_title), () -> {
            unlockedAt.put(key, android.os.SystemClock.elapsedRealtime());
            open.run();
        }, null);
    }

    /** A lock without a passcode protects nothing: says so and lets one be set right away. */
    private static View passcodeRow(Context context) {
        return createActionRow(context, R.drawable.m3_lock, I18n.t(context, R.string.unsent_lock_passcode), A_PRIVACY,
                v -> promptChangeDmPasscode(context));
    }

    /** The sounds of the phone for one chat; a tap plays the sound and keeps it. */
    public static void showChatSound(Activity a, String threadId) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            java.util.List<CharSequence> names = new java.util.ArrayList<>();
            java.util.List<android.net.Uri> sounds = new java.util.ArrayList<>();
            names.add(I18n.t(a, R.string.chat_sound_default));
            sounds.add(null);
            try {
                android.media.RingtoneManager all = new android.media.RingtoneManager(a.getApplicationContext());
                all.setType(android.media.RingtoneManager.TYPE_NOTIFICATION);
                android.database.Cursor c = all.getCursor();
                while (c.moveToNext()) {
                    names.add(c.getString(android.media.RingtoneManager.TITLE_COLUMN_INDEX));
                    sounds.add(all.getRingtoneUri(c.getPosition()));
                }
            } catch (Throwable t) { ModuleLog.line("(InstaEclipse | ChatSounds): list: " + t.getClass().getSimpleName()); }
            android.net.Uri now = ps.reso.instaeclipse.utils.ghost.ChatSounds.get(a, threadId);
            new IeDialog(a).title(I18n.t(a, R.string.chat_sound))
                    .choices(names.toArray(new CharSequence[0]), Math.max(0, now == null ? 0 : sounds.indexOf(now)), which -> {
                        android.net.Uri picked = sounds.get(which);
                        ps.reso.instaeclipse.utils.ghost.ChatSounds.set(a, threadId, picked);
                        if (picked != null) ps.reso.instaeclipse.utils.ghost.ChatSounds.preview(a, picked);
                        ps.reso.instaeclipse.utils.toast.IeToast.makeText(a, I18n.t(a, R.string.chat_sound_set, names.get(which)), Toast.LENGTH_SHORT).show();
                    }).show();
        });
    }

    private static void setRowEnabled(View row, boolean on) {
        row.setEnabled(on);
        row.setAlpha(on ? 1f : ALPHA_DISABLED);
    }

    /** The format, or "Device default", with a sample of the current time. */
    private static String timestampFormatName(Context context, String pattern) {
        String sample = ps.reso.instaeclipse.utils.text.TimestampFormat.format(pattern, new java.util.Date(), java.util.Locale.getDefault());
        return pattern.isEmpty() ? I18n.t(context, R.string.ig_timestamp_format_default) + "  ·  " + sample : sample;
    }

    private static String timestampFormatLabel(Context context) {
        return I18n.t(context, R.string.ig_timestamp_format) + "  ·  " + timestampFormatName(context, FeatureFlags.exactTimestampFormat);
    }

    /** Date format chooser: presets shown as today's date in that format, plus a custom pattern. */
    private static void showTimestampFormatDialog(Context context, TextView label) {
        try {
            String[] presets = ps.reso.instaeclipse.utils.text.TimestampFormat.PRESETS;
            String current = FeatureFlags.exactTimestampFormat;
            CharSequence[] rows = new CharSequence[presets.length + 1];
            int checked = presets.length; // custom
            for (int i = 0; i < presets.length; i++) {
                rows[i] = timestampFormatName(context, presets[i]);
                if (presets[i].equals(current)) checked = i;
            }
            rows[presets.length] = checked == presets.length
                    ? I18n.t(context, R.string.ig_timestamp_format_custom) + "  ·  " + timestampFormatName(context, current)
                    : I18n.t(context, R.string.ig_timestamp_format_custom);
            new IeDialog(context)
                    .title(I18n.t(context, R.string.ig_timestamp_format))
                    .choices(rows, checked, i -> {
                        if (i == presets.length) { showCustomTimestampFormat(context, label); return; }
                        saveTimestampFormat(context, presets[i], label);
                    })
                    .show();
        } catch (Throwable ignored) {}
    }

    private static void showCustomTimestampFormat(Context context, TextView label) {
        try {
            IeDialog dlg = new IeDialog(context)
                    .title(I18n.t(context, R.string.ig_timestamp_format_custom))
                    .message(I18n.t(context, R.string.ig_timestamp_format_custom_hint));
            final android.widget.EditText input = dlg.input("yyyy-MM-dd HH:mm:ss");
            input.setText(FeatureFlags.exactTimestampFormat.isEmpty() ? "yyyy-MM-dd HH:mm:ss" : FeatureFlags.exactTimestampFormat);
            final TextView preview = dlg.quote("", 2);
            Runnable update = () -> {
                String p = input.getText().toString();
                preview.setText(ps.reso.instaeclipse.utils.text.TimestampFormat.isValid(p) && !p.isEmpty()
                        ? ps.reso.instaeclipse.utils.text.TimestampFormat.format(p, new java.util.Date(), java.util.Locale.getDefault())
                        : I18n.t(context, R.string.ig_timestamp_format_invalid));
            };
            input.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                public void onTextChanged(CharSequence s, int a, int b, int c) {}
                public void afterTextChanged(android.text.Editable s) { update.run(); }
            });
            update.run();
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(context.getString(android.R.string.ok), () -> {
                String p = input.getText().toString().trim();
                if (!ps.reso.instaeclipse.utils.text.TimestampFormat.isValid(p)) {
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_timestamp_format_invalid), Toast.LENGTH_SHORT).show();
                    return;
                }
                saveTimestampFormat(context, p, label);
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    private static void saveTimestampFormat(Context context, String pattern, TextView label) {
        FeatureFlags.exactTimestampFormat = pattern;
        SettingsManager.saveAllFlags();
        if (label != null) label.setText(timestampFormatLabel(context));
    }

    private static String shareDomainLabel(Context context) {
        String d = FeatureFlags.customShareDomain;
        return I18n.t(context, R.string.ig_dialog_extras_share_domain) + "  ·  "
                + (d.isEmpty() ? I18n.t(context, R.string.ig_dialog_extras_share_domain_off) : d);
    }

    private static View findFirstText(View v) {
        if (v instanceof TextView) return v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (c instanceof TextView && ((TextView) c).getText().length() > 2) return c;
                View inner = findFirstText(c);
                if (inner != null && ((TextView) inner).getText().length() > 2) return inner;
            }
        }
        return null;
    }

    // ── Piko ports (batch 2): pickers ──────────────────────────────────────────

    /** Multi-select over {@code choices}, saved as CSV in storyFilterTypes or storyFilterUsers. */

    /** Custom share domain: replaces instagram.com in links Instagram copies or shares. */
    private static void showShareDomainDialog(Context context, TextView label) {
        try {
            IeDialog dlg = new IeDialog(context)
                    .title(I18n.t(context, R.string.ig_dialog_extras_share_domain))
                    .message(I18n.t(context, R.string.ig_dialog_extras_share_domain_hint));
            final android.widget.EditText input = dlg.input("ddinstagram.com");
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
            input.setText(FeatureFlags.customShareDomain);
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(context.getString(android.R.string.ok), () -> {
                String raw = input.getText().toString();
                String domain = ps.reso.instaeclipse.mods.ads.ShareDomain.normalize(raw);
                if (domain == null) {
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_extras_share_domain_invalid), Toast.LENGTH_SHORT).show();
                    return;
                }
                FeatureFlags.customShareDomain = domain;
                SettingsManager.saveAllFlags();
                if (label != null) label.setText(shareDomainLabel(context));
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    /** Prompt for a new passcode (empty clears it). */
    private static void promptSetNewDmPasscode(Context context) {
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_dialog_misc_lock_dms_set));
            final android.widget.EditText input = pinInput(dlg, I18n.t(context, R.string.ig_dialog_misc_lock_dms_hint));
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(context.getString(android.R.string.ok), () -> {
                String pass = input.getText().toString();
                if (pass.isEmpty()) {
                    FeatureFlags.lockDirectPasscode = "";
                    FeatureFlags.lockDirectSalt = "";
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_misc_lock_dms_cleared), Toast.LENGTH_SHORT).show();
                } else {
                    ps.reso.instaeclipse.mods.ui.LockDirectMessagesHook.newSalt(); // fresh salt per set
                    FeatureFlags.lockDirectPasscode =
                            ps.reso.instaeclipse.mods.ui.LockDirectMessagesHook.hashPass(pass);
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_misc_lock_dms_saved), Toast.LENGTH_SHORT).show();
                }
                SettingsManager.saveAllFlags();
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }

    private static void showLocationOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        ToggleRow spoofSwitch = createSwitch(context, R.drawable.ic_pin, A_LOCATION,
                I18n.t(context, R.string.ig_dialog_location_spoof_enable), FeatureFlags.spoofLocation);
        spoofSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            FeatureFlags.spoofLocation = isChecked;
            SettingsManager.saveAllFlags();
        });

        LinearLayout toggleCard = card(context);
        toggleCard.addView(spoofSwitch);
        layout.addView(toggleCard);

        boolean set = ps.reso.instaeclipse.mods.location.LocationPresets.valid(FeatureFlags.spoofLat, FeatureFlags.spoofLng);
        String place = !set ? I18n.t(context, R.string.ig_dialog_location_unset)
                : !FeatureFlags.spoofLabel.isEmpty() ? FeatureFlags.spoofLabel
                : ps.reso.instaeclipse.mods.location.LocationPresets.coords(FeatureFlags.spoofLat, FeatureFlags.spoofLng);

        LinearLayout current = card(context);
        current.addView(createInfoSection(context, I18n.t(context, R.string.ig_dialog_location_current_title), place));
        current.addView(createActionRow(context, R.drawable.ic_search, I18n.t(context, R.string.ig_dialog_location_pick), A_LOCATION, v -> {
            Bundle extras = new Bundle();
            extras.putDouble(LocationPickerActivity.EXTRA_LAT, FeatureFlags.spoofLat);
            extras.putDouble(LocationPickerActivity.EXTRA_LNG, FeatureFlags.spoofLng);
            if (ModuleActivityLauncher.launch(context,
                    "ps.reso.instaeclipse.mods.location.LocationPickerActivity", extras)) {
                if (currentDialog != null) {
                    try { currentDialog.dismiss(); } catch (Exception ignored) {}
                    currentDialog = null;
                }
            }
        }));
        layout.addView(current);

        java.util.List<ps.reso.instaeclipse.mods.location.LocationPresets.Preset> recent =
                ps.reso.instaeclipse.mods.location.LocationPresets.parse(FeatureFlags.spoofRecent);
        if (!recent.isEmpty()) {
            layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_location_recent)));
            LinearLayout recentCard = card(context);
            for (ps.reso.instaeclipse.mods.location.LocationPresets.Preset p : recent) {
                boolean active = set && ps.reso.instaeclipse.mods.location.LocationPresets.distanceMeters(
                        p.lat, p.lng, FeatureFlags.spoofLat, FeatureFlags.spoofLng) < 5;
                RadioRow row = new RadioRow(context, p.title(), active);
                row.setOnClickListener(v -> {
                    FeatureFlags.spoofLat = p.lat;
                    FeatureFlags.spoofLng = p.lng;
                    FeatureFlags.spoofLabel = p.label;
                    FeatureFlags.spoofRecent = ps.reso.instaeclipse.mods.location.LocationPresets.serialize(
                            ps.reso.instaeclipse.mods.location.LocationPresets.remember(recent, p));
                    SettingsManager.saveAllFlags();
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_location_applied), Toast.LENGTH_SHORT).show();
                    if (currentDialog != null) {
                        try { currentDialog.dismiss(); } catch (Exception ignored) {}
                        currentDialog = null;
                    }
                    showLocationOptions(context);
                });
                recentCard.addView(row);
            }
            layout.addView(recentCard);
        }

        registerSectionToggleRows("location", layout);
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_location), layout, () -> {
        });
    }

    private static void showGlassOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        // The menu stays open behind "Customize look": Back from the studio comes straight back
        // here, and the summary follows the new look through the live glass updates.
        View customizeRow = createActionRow(context, R.drawable.ic_sparkle, glassSummaryLabel(context), A_THEME, v ->
                ModuleActivityLauncher.launch(context, ps.reso.instaeclipse.utils.ipc.BrokerPayload.GLASS, null));
        if (customizeRow instanceof ViewGroup group && group.getChildCount() > 0
                && group.getChildAt(0) instanceof TextView summary) {
            // Weak: GlassLive keys are weak, so the callback must not hold the row itself.
            java.lang.ref.WeakReference<TextView> ref = new java.lang.ref.WeakReference<>(summary);
            java.lang.ref.WeakReference<Context> ctxRef = new java.lang.ref.WeakReference<>(context);
            ps.reso.instaeclipse.mods.ui.GlassLive.register(summary, () -> {
                TextView label = ref.get();
                Context c = ctxRef.get();
                if (label != null && c != null && label.isAttachedToWindow()) {
                    label.setText(stripEdgeEmoji(glassSummaryLabel(c)));
                }
            });
        }
        layout.addView(cardOf(context, customizeRow));

        ToggleRow tabBar = flagSwitch(context, R.drawable.ic_tune, A_THEME, R.string.ig_glass_tab_bar, "glassTabBar");
        ToggleRow floating = flagSwitch(context, R.drawable.ic_tune, A_THEME, R.string.ig_glass_floating, "floatingTabBar");
        ToggleRow reelsBehind = flagSwitch(context, R.drawable.ic_tune, A_THEME, R.string.ig_glass_reels_behind, "glassReelsBehind");
        tabBar.addOnCheckedChangeListener((b, on) -> {
            if (!on) {
                if (floating.isChecked()) floating.setChecked(false);
                if (reelsBehind.isChecked()) reelsBehind.setChecked(false);
            }
        });
        floating.addOnCheckedChangeListener((b, on) -> {
            if (on && !tabBar.isChecked()) tabBar.setChecked(true);
            if (!on && reelsBehind.isChecked()) reelsBehind.setChecked(false);
        });
        reelsBehind.addOnCheckedChangeListener((b, on) -> {
            if (on) {
                if (!tabBar.isChecked()) tabBar.setChecked(true);
                if (!floating.isChecked()) floating.setChecked(true);
            }
        });

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_glass_section_nav)));
        layout.addView(cardOf(context, tabBar, floating, reelsBehind));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_glass_section_top_bars)));
        layout.addView(cardOf(context,
                glassSurface(context, R.string.ig_glass_top_bar, "glassTopBar"),
                glassSurface(context, R.string.ig_glass_explore_bar, "glassExploreBar"),
                glassSurface(context, R.string.ig_glass_profile_bar, "glassProfileBar")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_glass_section_stories)));
        layout.addView(cardOf(context,
                glassSurface(context, R.string.ig_glass_chats, "glassChats"),
                glassSurface(context, R.string.ig_glass_story_bar, "glassStoryBar")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_glass_section_sheets)));
        layout.addView(cardOf(context,
                glassSurface(context, R.string.ig_glass_sheets, "glassSheets"),
                glassSurface(context, R.string.ig_glass_menus, "glassMenus")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_glass_section_reels)));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_tune, A_THEME, R.string.ig_glass_reels_buttons, "glassReelsButtons")));

        registerSectionToggleRows("glass", layout);
        showSectionDialog(context, I18n.t(context, R.string.ig_glass_liquid), layout, () -> {});
    }

    /** A glass surface switch: blur needs Android 12+, older phones see why it is greyed out. */
    private static ToggleRow glassSurface(Context context, int labelRes, String flag) {
        return needsSdk(context, flagSwitch(context, R.drawable.ic_tune, A_THEME, labelRes, flag),
                31, R.string.ig_glass_requires_android_12);
    }

    private static void showThemeOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        // ---- App icon (long-press the Instagram logo opens the free picker) ----
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_palette, A_THEME, R.string.ig_free_app_icons, "freeAppIcons")));

        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_glass_tab_bar_section)));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_tune, A_THEME, R.string.ig_edge_to_edge, "edgeToEdge")));

        // ---- Colors ----
        // Enable-custom-theme + open the full color customizer.
        ToggleRow themeSwitch = createSwitch(context, R.drawable.ic_palette, A_THEME,
                restartLabel(context, I18n.t(context, R.string.theme_enable), "customThemeEnabled"), FeatureFlags.customThemeEnabled);
        themeSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            FeatureFlags.customThemeEnabled = isChecked;
            SettingsManager.saveAllFlags();
            ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.invalidate();
            // The hooks are not installed when the theme was off at startup. Install them now
            // instead of making the user restart Instagram.
            if (isChecked) ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.ensureInstalled();
            ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.refreshCurrentActivity();
        });

        LinearLayout colorsCard = card(context);
        colorsCard.addView(themeSwitch);
        colorsCard.addView(createActionRow(context, R.drawable.ic_palette,
                I18n.t(context, R.string.theme_customize), A_THEME, v -> {
                    if (ModuleActivityLauncher.launch(context,
                            "ps.reso.instaeclipse.ui.theme.ThemeCustomizerActivity", null)) {
                        if (currentDialog != null) {
                            try { currentDialog.dismiss(); } catch (Exception ignored) {}
                            currentDialog = null;
                        }
                    }
                }));
        // Follow the phone's mode, like the customizer: in dark mode pick the dark theme, in light
        // mode the light-mode behaviour.
        if (ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.isNightNow()) {
            colorsCard.addView(createActionRow(context, R.drawable.ic_palette,
                    I18n.t(context, R.string.theme_dark_mode) + ": " + darkModeLabel(context, FeatureFlags.themePresetId),
                    A_THEME, v -> pickDarkModeTheme(context)));
        } else {
            colorsCard.addView(createActionRow(context, R.drawable.ic_palette,
                    I18n.t(context, R.string.theme_light_mode) + ": " + lightModeLabel(context, FeatureFlags.themeLightPresetId),
                    A_THEME, v -> pickLightModeTheme(context)));
        }
        layout.addView(sectionHeader(context, I18n.t(context, R.string.theme_section_colors)));
        layout.addView(colorsCard);

        // ---- Theme extras (layer on the engine; all default off) ----
        // Material You accent + OLED surfaces modify the active custom theme; accent-only recolor
        // works on its own (no full theme). Each applies live via invalidate + refresh.
        Runnable refreshTheme = () -> {
            // Accent-only works without a custom theme, so its hooks may not be installed yet.
            if (FeatureFlags.themeAccentOnly) ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.ensureInstalled();
            ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.invalidate();
            ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.refreshCurrentActivity();
        };
        LinearLayout extrasCard = card(context);
        extrasCard.addView(flagSwitch(context, R.drawable.ic_palette, A_THEME, R.string.theme_dynamic_accent, "themeDynamicAccent", refreshTheme));
        extrasCard.addView(flagSwitch(context, R.drawable.ic_palette, A_THEME, R.string.theme_oled_surfaces, "themeOledSurfaces", refreshTheme));
        extrasCard.addView(flagSwitch(context, R.drawable.ic_palette, A_THEME, R.string.theme_accent_only, "themeAccentOnly", refreshTheme));
        extrasCard.addView(createActionRow(context, R.drawable.ic_palette,
                I18n.t(context, R.string.theme_accent_color) + ": " + accentColorLabel(context, FeatureFlags.themeAccentColor),
                A_THEME, v -> pickAccentColor(context)));
        layout.addView(sectionHeader(context, I18n.t(context, R.string.theme_section_extras)));
        layout.addView(extrasCard);
        // ---- Fonts & Emoji ----
        // Custom Font + Custom Emoji now live under Custom Theme (moved out of Misc). Both apply on
        // the next Instagram start (Typeface cache). Emoji uses the font-fallback method, so any
        // color emoji .ttf/.otf works.
        layout.addView(sectionHeader(context, I18n.t(context, R.string.theme_section_fonts)));
        layout.addView(buildFontsCard(context));
        layout.addView(sectionHeader(context, I18n.t(context, R.string.anim_title)));
        layout.addView(cardOf(context, animationsRow(context, A_THEME),
                needsSdk(context, extraSwitch(context, A_THEME, "reelSeekBarTint"), 33, R.string.sb_needs_13)));

        addCatalogCard(context, layout, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_PERSONAL, A_SOCIAL);
        registerSectionToggleRows("theme", layout);
        showSectionDialog(context, I18n.t(context, R.string.theme_title), layout, () -> {
        });
    }

    /** Opens Custom animations (the Characters) in the app, with the synced character's name. */
    private static View animationsRow(Context context, String area) {
        return createActionRow(context, R.drawable.ic_movie, I18n.t(context, R.string.anim_title) + "  \u00b7  "
                + I18n.t(context, ps.reso.instaeclipse.ui.seekbar.SeekBarArt.NAMES[Math.max(0, Math.min(
                ps.reso.instaeclipse.ui.seekbar.SeekBarArt.COUNT, FeatureFlags.reelSeekBarStyle))]), area,
                v -> ModuleActivityLauncher.launch(context, ps.reso.instaeclipse.utils.ipc.BrokerPayload.SEEK_BAR, null));
    }

    private static String lightModeLabel(Context context, int value) {
        if (value == 0) return I18n.t(context, R.string.theme_light_same);
        if (value == -1) return I18n.t(context, R.string.theme_light_stock);
        return ps.reso.instaeclipse.mods.ui.theme.ThemePresets.getDisplayName(context, value);
    }

    private static String darkModeLabel(Context context, int value) {
        if (value == 0) return I18n.t(context, R.string.theme_section_custom);
        return ps.reso.instaeclipse.mods.ui.theme.ThemePresets.getDisplayName(context, value);
    }

    // Curated accent colors for the "Recolor accent only" picker (localized names, parallel RGB).
    private static final int[] ACCENT_NAME_RES = {
            R.string.theme_accent_blue, R.string.theme_accent_purple, R.string.theme_accent_pink,
            R.string.theme_accent_red, R.string.theme_accent_orange, R.string.theme_accent_green,
            R.string.theme_accent_teal, R.string.theme_accent_indigo, R.string.theme_accent_magenta,
            R.string.theme_accent_amber
    };
    private static final int[] ACCENT_COLORS = {0xFF3897F0, 0xFF7638FA, 0xFFD6005A, 0xFFE0010D,
            0xFFD95700, 0xFF118841, 0xFF00838F, 0xFF5E5CE6, 0xFFFF2D92, 0xFFFFB300};

    private static CharSequence[] accentNames(Context context) {
        CharSequence[] names = new CharSequence[ACCENT_NAME_RES.length];
        for (int i = 0; i < ACCENT_NAME_RES.length; i++) names[i] = I18n.t(context, ACCENT_NAME_RES[i]);
        return names;
    }

    private static String accentColorLabel(Context context, int color) {
        int rgb = color | 0xFF000000;
        for (int i = 0; i < ACCENT_COLORS.length; i++) if (ACCENT_COLORS[i] == rgb) return I18n.t(context, ACCENT_NAME_RES[i]);
        return String.format("#%06X", rgb & 0xFFFFFF);
    }

    /** Accent color used by the "Recolor accent only" layer (also the dynamic-accent fallback). */
    private static void pickAccentColor(Context context) {
        int sel = 0;
        int current = FeatureFlags.themeAccentColor | 0xFF000000;
        for (int i = 0; i < ACCENT_COLORS.length; i++) if (ACCENT_COLORS[i] == current) sel = i;
        new IeDialog(context)
                .title(I18n.t(context, R.string.theme_accent_color))
                .choices(accentNames(context), sel, which -> {
                    FeatureFlags.themeAccentColor = ACCENT_COLORS[which];
                    SettingsManager.saveAllFlags();
                    if (currentDialog != null) {
                        try { currentDialog.dismiss(); } catch (Exception ignored) {}
                        currentDialog = null;
                    }
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.invalidate();
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.refreshCurrentActivity();
                })
                .show();
    }
    /** Dark-mode theme: one of the dark presets, or the custom palette when that is in use. */
    private static void pickDarkModeTheme(Context context) {
        int[] presets = ps.reso.instaeclipse.mods.ui.theme.ThemePresets.darkModeChoices();
        final int[] values;
        if (FeatureFlags.themePresetId == 0) {
            values = new int[presets.length + 1];
            System.arraycopy(presets, 0, values, 1, presets.length);
        } else {
            values = presets;
        }
        IeDialog sheet = new IeDialog(context);
        sheet.title(I18n.t(context, R.string.theme_dark_mode))
                .view(ps.reso.instaeclipse.ui.kit.ThemePresetPicker.build(context, values, FeatureFlags.themePresetId,
                        id -> darkModeLabel(context, id),
                        id -> ps.reso.instaeclipse.mods.ui.theme.ThemeSettingsHelper.resolveEffectivePalette(
                                id, FeatureFlags.themePaletteJson), sheet.text, id -> {
                    sheet.dismiss();
                    FeatureFlags.themePresetId = id;
                    SettingsManager.saveAllFlags();
                    if (currentDialog != null) {
                        try { currentDialog.dismiss(); } catch (Exception ignored) {}
                        currentDialog = null;
                    }
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.invalidate();
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.ensureInstalled();
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.refreshCurrentActivity();
                }))
                .show();
    }

    /** Light-mode behaviour of the custom theme (#251): same theme, stock Instagram, or a preset. */
    private static void pickLightModeTheme(Context context) {
        final int[] values = ps.reso.instaeclipse.mods.ui.theme.ThemePresets.lightModeChoices();
        IeDialog sheet = new IeDialog(context);
        sheet.title(I18n.t(context, R.string.theme_light_mode))
                .view(ps.reso.instaeclipse.ui.kit.ThemePresetPicker.build(context, values, FeatureFlags.themeLightPresetId,
                        id -> lightModeLabel(context, id),
                        id -> ps.reso.instaeclipse.ui.kit.ThemePresetPicker.lightModePalette(id,
                                FeatureFlags.themePresetId, FeatureFlags.themePaletteJson), sheet.text, id -> {
                    sheet.dismiss();
                    FeatureFlags.themeLightPresetId = id;
                    SettingsManager.saveAllFlags();
                    if (currentDialog != null) {
                        try { currentDialog.dismiss(); } catch (Exception ignored) {}
                        currentDialog = null;
                    }
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.invalidate();
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.ensureInstalled();
                    ps.reso.instaeclipse.mods.ui.theme.IgThemeHook.refreshCurrentActivity();
                }))
                .show();
    }

    /** Grouped card: Custom Font (toggle + picker) and Custom Emoji (toggle + picker). Shared by the
     *  Custom Theme section. Applies on next Instagram start. */
    private static LinearLayout buildFontsCard(Context context) {
        LinearLayout fontCard = card(context);

        ToggleRow fontSwitch = createSwitch(context, R.drawable.ic_palette, A_THEME,
                restartLabel(context, I18n.t(context, R.string.ig_dialog_misc_custom_font), "customFontEnabled"), FeatureFlags.customFontEnabled);
        fontSwitch.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.customFontEnabled = checked;
            SettingsManager.saveAllFlags();
        });
        fontCard.addView(fontSwitch);
        fontCard.addView(createActionRow(context, R.drawable.ic_palette,
                I18n.t(context, R.string.ig_custom_font_pick), A_THEME, v -> {
                    Activity act = activityOf(context);
                    if (act != null) ps.reso.instaeclipse.mods.ui.CustomFontHook.launchPicker(act);
                    else ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_downloader_cannot_open_picker),
                            Toast.LENGTH_SHORT).show();
                }));
        if (ps.reso.instaeclipse.mods.ui.FontCatalog.available()) {
            fontCard.addView(createActionRow(context, R.drawable.ic_download,
                    I18n.t(context, R.string.ig_font_browse), A_THEME, v -> browseFonts(context, false)));
        }

        ToggleRow emojiSwitch = createSwitch(context, R.drawable.ic_palette, A_THEME,
                restartLabel(context, I18n.t(context, R.string.ig_dialog_misc_custom_emoji), "customEmojiEnabled"), FeatureFlags.customEmojiEnabled);
        emojiSwitch.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.customEmojiEnabled = checked;
            SettingsManager.saveAllFlags();
        });
        fontCard.addView(emojiSwitch);
        fontCard.addView(createActionRow(context, R.drawable.ic_palette,
                I18n.t(context, R.string.ig_custom_emoji_pick), A_THEME, v -> {
                    Activity act = activityOf(context);
                    if (act != null) ps.reso.instaeclipse.mods.ui.CustomFontHook.launchEmojiPicker(act);
                    else ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_downloader_cannot_open_picker),
                            Toast.LENGTH_SHORT).show();
                }));
        if (ps.reso.instaeclipse.mods.ui.FontCatalog.available()) {
            fontCard.addView(createActionRow(context, R.drawable.ic_download,
                    I18n.t(context, R.string.ig_emoji_browse), A_THEME, v -> browseFonts(context, true)));
        }
        return fontCard;
    }

    /** Opens the free fonts / emoji sheet; once one is set the menu closes (its switches would be stale). */
    private static void browseFonts(Context context, boolean emoji) {
        Activity act = activityOf(context);
        if (act == null) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_dialog_downloader_cannot_open_picker),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        FontBrowser.show(act, emoji, () -> {
            if (currentDialog != null) {
                try { currentDialog.dismiss(); } catch (Exception ignored) {}
                currentDialog = null;
            }
        });
    }

    /** One choice out of several; the chosen one carries a check mark. */
    private static class RadioRow extends LinearLayout {
        private final View checkmark;
        private boolean checked;

        RadioRow(Context context, String label, boolean checked) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(context, 56));
            setPaddingRelative(dp(context, 20), dp(context, 12), dp(context, 16), dp(context, 12));
            setClickable(true);
            setFocusable(true);
            addView(rowTitle(context, label), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            checkmark = glyph(context, R.drawable.m3_check, "✓", accent(), 24);
            checkmark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams lp = new LayoutParams(dp(context, 24), dp(context, 24));
            lp.setMarginStart(dp(context, 12));
            addView(checkmark, lp);
            setChecked(checked);
        }

        void setChecked(boolean checked) {
            this.checked = checked;
            checkmark.setVisibility(checked ? VISIBLE : INVISIBLE);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.RadioButton");
            info.setCheckable(true);
            info.setChecked(checked);
        }
    }

    private static String downloadQualityLabel(Context context, int ceiling) {
        return ceiling <= 0 ? I18n.t(context, R.string.ie_download_best)
                : I18n.t(context, R.string.ie_download_ceiling, ceiling);
    }

    /** Standard (the original downloader) or Best, with its resolution cap. */
    private static String downloadModeLabel(Context context) {
        return FeatureFlags.downloaderUseOriginal ? I18n.t(context, R.string.ie_downloader_original)
                : downloadQualityLabel(context, FeatureFlags.downloaderQualityMaxShortSide);
    }

    /** One choice for both: Standard, or Best with no cap / up to a resolution. */
    private static void showDownloadQuality(Context context, TextView label, Runnable onChange) {
        int[] ceilings = {-1, 0, 2160, 1440, 1080, 720, 480}; // -1 = Standard
        String[] labels = new String[ceilings.length];
        int selected = 0;
        for (int i = 0; i < ceilings.length; i++) {
            labels[i] = ceilings[i] < 0 ? I18n.t(context, R.string.ie_downloader_original)
                    : downloadQualityLabel(context, ceilings[i]);
            if (!FeatureFlags.downloaderUseOriginal && ceilings[i] == FeatureFlags.downloaderQualityMaxShortSide) selected = i;
        }
        new IeDialog(context)
                .title(I18n.t(context, R.string.ie_download_quality))
                .message(I18n.t(context, R.string.ie_download_quality_hint))
                .choices(labels, selected, which -> {
                    FeatureFlags.downloaderUseOriginal = ceilings[which] < 0;
                    if (ceilings[which] >= 0) FeatureFlags.downloaderQualityMaxShortSide = ceilings[which];
                    SettingsManager.saveAllFlags();
                    if (label != null) label.setText(I18n.t(context, R.string.ie_download_quality) + " · " + downloadModeLabel(context));
                    onChange.run();
                })
                .show();
    }
    /** Opens a companion screen (Media Center, Analyzer) for the signed-in account. */
    private static void openCompanionScreen(Context context, String screen) {
        android.os.Bundle extras = new android.os.Bundle();
        String self = ps.reso.instaeclipse.mods.ui.ProfileSpoofHook.selfId();
        if (self != null && self.matches("\\d{1,32}")) extras.putString("account", self);
        if (ModuleActivityLauncher.launch(context, screen, extras) && currentDialog != null) {
            try { currentDialog.dismiss(); } catch (Exception ignored) {}
            currentDialog = null;
        }
    }

    private static void showDownloaderOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                createActionRow(context, R.drawable.ic_ui_gallery, I18n.t(context, R.string.mc_open), A_MEDIA,
                        v -> openCompanionScreen(context, ps.reso.instaeclipse.utils.ipc.BrokerPayload.MEDIA_CENTER))));

        ToggleRow compatibility = createSwitch(context, R.drawable.ic_tune, A_MEDIA,
                I18n.t(context, R.string.ie_download_compatibility), FeatureFlags.downloaderCompatibility);
        compatibility.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.downloaderCompatibility = checked;
            SettingsManager.saveAllFlags();
        });
        ToggleRow lowerFallback = createSwitch(context, R.drawable.ic_download, A_MEDIA,
                I18n.t(context, R.string.ie_download_fallback), FeatureFlags.downloaderAllowFallback);
        lowerFallback.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.downloaderAllowFallback = checked;
            SettingsManager.saveAllFlags();
        });
        // "Play everywhere" works in both modes (#309, #311); the lower-quality fallback only in Best.
        Runnable updateBestControls = () -> {
            int visibility = FeatureFlags.downloaderUseOriginal ? View.GONE : View.VISIBLE;
            lowerFallback.setVisibility(visibility);
        };
        View quality = createActionRow(context, R.drawable.ic_download,
                I18n.t(context, R.string.ie_download_quality) + " · " + downloadModeLabel(context),
                A_MEDIA, v -> showDownloadQuality(context, (TextView) findFirstText(v), updateBestControls));
        layout.addView(cardOf(context, quality, compatibility, lowerFallback));
        updateBestControls.run();
        addMasterGroup(context, layout,
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_downloader_posts, "enablePostDownload"),
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_downloader_stories, "enableStoryDownload"),
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_downloader_reels, "enableReelDownload"),
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_downloader_profiles, "enableProfileDownload"));

        layout.addView(createDivider(context));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_downloader_voice, "enableVoiceDownload"),
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_downloader_dm_media, "enableDmMediaDownload"),
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_downloader_offer_audio, "offerAudioDownload"),
                // Cache Stories (24h) - keep viewed stories locally so they survive expiry/deletion.
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_misc_cache_stories, "cacheStories"),
                flagSwitch(context, R.drawable.ic_ui_sticker_face, A_MEDIA, R.string.ig_feat_sticker_download, "enableStickerDownload"),
                createActionRow(context, R.drawable.ic_eye, I18n.t(context, R.string.ig_story_cache_view), A_MEDIA, v -> showCachedStories(context)),
                createActionRow(context, R.drawable.ic_download, I18n.t(context, R.string.ig_story_pinned_title), A_MEDIA, v -> showPinnedStories(context))));

        // Where and how files are saved.
        String folderRaw = FeatureFlags.downloaderCustomPath.isEmpty()
                ? android.os.Environment.getExternalStorageDirectory().getAbsolutePath()
                        + "/Download/InstaEclipse"
                : FeatureFlags.downloaderCustomPath;
        // Strip everything up to and including the primary storage root ("…/0/")
        // so "/storage/emulated/0/Download/InstaEclipse" → "Download/InstaEclipse"
        String folderDisplay = folderRaw.replaceFirst("^.*/0/", "");
        layout.addView(sectionHeader(context, I18n.t(context, R.string.ig_dialog_section_downloader_settings)));
        // The folder is picked with the system folder picker, which only the companion app can run.
        TextView folderHint = new TextView(context);
        folderHint.setText(I18n.t(context, R.string.ig_downloader_folder_hint));
        folderHint.setTextSize(LABEL_SP);
        folderHint.setTextColor(C_TEXT2);
        folderHint.setPadding(dp(context, 20), 0, dp(context, 20), dp(context, 12));
        LinearLayout folderBlock = new LinearLayout(context);
        folderBlock.setOrientation(LinearLayout.VERTICAL);
        folderBlock.addView(createInfoSection(context, I18n.t(context, R.string.ig_dialog_downloader_folder), folderDisplay));
        folderBlock.addView(folderHint);
        layout.addView(cardOf(context,
                folderBlock,
                flagSwitch(context, R.drawable.ic_folder, A_MEDIA, R.string.ig_dialog_downloader_username_subfolder, "downloaderUsernameFolder"),
                flagSwitch(context, R.drawable.ic_timer, A_MEDIA, R.string.ig_dialog_downloader_add_timestamp, "downloaderAddTimestamp")));
        registerSectionToggleRows("downloader", layout);
        // After the count above: the menu row adds the catalog's own switches with catalogOn.
        addCatalogCard(context, layout, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_DOWNLOADS, A_MEDIA);
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_downloader), layout, () -> {});
    }

    /** Post ⋮ menu extras (copy link/image, media info, playback speed) and upload/Instants tweaks. */
    private static void showPostMenuOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(cardOf(context,
                // Copy Media Link (#117) - copies the current slide's direct CDN url to the clipboard.
                flagSwitch(context, R.drawable.ic_link, A_MEDIA, R.string.ig_dialog_downloader_copy_link, "copyMediaLink"),
                flagSwitch(context, R.drawable.ic_content_copy, A_MEDIA, R.string.ig_dialog_downloader_offer_copy_image, "offerCopyImage"),
                flagSwitch(context, R.drawable.ic_search, A_MEDIA, R.string.ig_dialog_downloader_offer_media_info, "offerMediaInfo"),
                flagSwitch(context, R.drawable.ic_movie, A_MEDIA, R.string.ig_dialog_downloader_offer_speed, "offerPlaybackSpeed")));
        layout.addView(createDivider(context));
        layout.addView(cardOf(context,
                flagSwitch(context, R.drawable.ic_download, A_MEDIA, R.string.ig_dialog_max_upload_quality, "maxUploadQuality"),
                createActionRow(context, R.drawable.ic_ui_phone_spoof, spoofDeviceLabel(context), A_MEDIA,
                        v -> showSpoofDeviceDialog(context, (TextView) findFirstText(v)))));
        registerSectionToggleRows("postmenu", layout);
        showSectionDialog(context, I18n.t(context, R.string.menu_post_menu), layout, () -> {});
    }

    /** Viewer for the 24h story cache - a list per author; tap to view; plus a clear action. */
    private static void showCachedStories(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry> entries =
                ps.reso.instaeclipse.utils.media.StoryCache.entries();
        if (entries.isEmpty()) {
            layout.addView(createInfoSection(context, I18n.t(context, R.string.ig_story_cache_title),
                    I18n.t(context, R.string.ig_story_cache_empty)));
            showSectionDialog(context, I18n.t(context, R.string.ig_story_cache_view), layout, () -> {});
            return;
        }
        // Level 1: one "folder" row per username; tap opens that user's cached stories.
        java.util.LinkedHashMap<String, java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry>> byUser =
                new java.util.LinkedHashMap<>();
        for (ps.reso.instaeclipse.utils.media.StoryCache.Entry e : entries) {
            String author = (e.author == null || e.author.isEmpty()) ? "unknown" : e.author;
            byUser.computeIfAbsent(author, k -> new java.util.ArrayList<>()).add(e);
        }
        LinearLayout foldersCard = card(context);
        for (java.util.Map.Entry<String, java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry>> u : byUser.entrySet()) {
            final String author = u.getKey();
            final java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry> list = u.getValue();
            foldersCard.addView(createActionRow(context, R.drawable.ic_folder,
                    author + "   (" + list.size() + ")", A_MEDIA, v -> showUserStories(context, author, list)));
        }
        layout.addView(foldersCard);
        layout.addView(createActionRow(context, R.drawable.ic_delete, I18n.t(context, R.string.ig_story_cache_clear),
                A_DANGER, v -> {
                    // Confirm before permanently deleting every cached story, then refresh the view.
                    try {
                        IeDialog dlg = new IeDialog(context)
                                .title(I18n.t(context, R.string.ig_story_cache_clear))
                                .message(I18n.t(context, R.string.ig_story_cache_clear_confirm));
                        dlg.secondary(context.getString(android.R.string.cancel), null);
                        dlg.primary(I18n.t(context, R.string.ig_story_cache_clear), () -> {
                            ps.reso.instaeclipse.utils.media.StoryCache.clearAll();
                            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_story_cache_cleared), Toast.LENGTH_SHORT).show();
                            showCachedStories(context); // refresh so the deleted rows disappear
                        });
                        dlg.show();
                    } catch (Throwable ignored) {}
                }));
        showSectionDialog(context, I18n.t(context, R.string.ig_story_cache_view), layout, () -> {});
    }

    /** Viewer for kept Instants, a list per author. */
    private static void showInstantHistory(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry> entries =
                ps.reso.instaeclipse.utils.media.InstantHistory.entries();
        if (entries.isEmpty()) {
            layout.addView(createInfoSection(context, I18n.t(context, R.string.ig_instant_history_title),
                    I18n.t(context, R.string.ig_instant_history_empty)));
            showSectionDialog(context, I18n.t(context, R.string.ig_instant_history_view), layout, () -> {});
            return;
        }
        java.util.LinkedHashMap<String, java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry>> byUser =
                new java.util.LinkedHashMap<>();
        for (ps.reso.instaeclipse.utils.media.StoryCache.Entry e : entries) {
            String author = (e.author == null || e.author.isEmpty()) ? "unknown" : e.author;
            byUser.computeIfAbsent(author, k -> new java.util.ArrayList<>()).add(e);
        }
        LinearLayout folders = card(context);
        for (java.util.Map.Entry<String, java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry>> u : byUser.entrySet()) {
            final String author = u.getKey();
            final java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry> list = u.getValue();
            folders.addView(createActionRow(context, R.drawable.ic_folder,
                    author + "   (" + list.size() + ")", A_MEDIA, v -> showUserStories(context, author, list)));
        }
        layout.addView(folders);
        layout.addView(createActionRow(context, R.drawable.ic_delete, I18n.t(context, R.string.ig_instant_history_clear),
                A_DANGER, v -> {
                    try {
                        IeDialog dlg = new IeDialog(context)
                                .title(I18n.t(context, R.string.ig_instant_history_clear))
                                .message(I18n.t(context, R.string.ig_instant_history_clear_confirm));
                        dlg.secondary(context.getString(android.R.string.cancel), null);
                        dlg.primary(I18n.t(context, R.string.ig_instant_history_clear), () -> {
                            ps.reso.instaeclipse.utils.media.InstantHistory.clearAll();
                            showInstantHistory(context);
                        });
                        dlg.show();
                    } catch (Throwable ignored) {}
                }));
        showSectionDialog(context, I18n.t(context, R.string.ig_instant_history_view), layout, () -> {});
    }

    /** Accounts whose stories are kept past 24 hours, and how many per account. */
    private static void showPinnedStories(Context context) {
        try {
            IeDialog dlg = new IeDialog(context).title(I18n.t(context, R.string.ig_story_pinned_title))
                    .message(I18n.t(context, R.string.ig_story_pinned_note));
            android.widget.EditText users = dlg.input(I18n.t(context, R.string.ig_story_pinned_users));
            users.setText(FeatureFlags.pinnedStoryUsers);
            android.widget.EditText limit = dlg.input(I18n.t(context, R.string.ig_story_pinned_limit));
            limit.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            limit.setText(String.valueOf(FeatureFlags.pinnedStoryLimit));
            dlg.secondary(context.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(context, R.string.ig_profile_spoofer_save), () -> {
                FeatureFlags.pinnedStoryUsers = users.getText().toString().trim();
                int n = parseSpoofCount(limit.getText().toString());
                FeatureFlags.pinnedStoryLimit = n < 1 ? 30 : n;
                SettingsManager.saveAllFlags();
            });
            dlg.show();
        } catch (Throwable ignored) {}
    }
    /** Level 2: the cached stories for one username. */
    private static void showUserStories(Context context, String author,
                                        java.util.List<ps.reso.instaeclipse.utils.media.StoryCache.Entry> list) {
        LinearLayout layout = createSwitchLayout(context);
        LinearLayout cardView = card(context);
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault());
        for (ps.reso.instaeclipse.utils.media.StoryCache.Entry e : list) {
            String typeLabel = I18n.t(context, e.video ? R.string.ie_dl_title_video_plain : R.string.ie_dl_title_photo_plain);
            String label = typeLabel + "  ·  " + fmt.format(new java.util.Date(e.at))
                    + (e.isExpired() ? "  ·  " + I18n.t(context, R.string.menu_story_expired) : "");
            cardView.addView(createActionRow(context, e.video ? R.drawable.m3_reel : R.drawable.ic_ui_gallery,
                    label, A_MEDIA, v -> openCachedStory(context, e)));
        }
        layout.addView(cardView);
        showSectionDialog(context, author, layout, () -> {});
    }

    /** Opens one cached story full-screen: ImageView for photos, VideoView for videos. */
    private static void openCachedStory(Context context, ps.reso.instaeclipse.utils.media.StoryCache.Entry e) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> openCachedStoryImpl(context, e));
    }

    private static void openCachedStoryImpl(Context context, ps.reso.instaeclipse.utils.media.StoryCache.Entry e) {
        try {
            android.app.Dialog dialog = new android.app.Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            android.widget.FrameLayout root = new android.widget.FrameLayout(context);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(root);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> root.setBackgroundColor(Color.BLACK));
            root.setOnClickListener(v -> dialog.dismiss());
            if (e.video) {
                android.widget.VideoView vv = new android.widget.VideoView(context);
                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(-1, -1);
                lp.gravity = Gravity.CENTER;
                vv.setLayoutParams(lp);
                vv.setVideoPath(e.path);
                vv.setOnPreparedListener(mp -> { mp.setLooping(true); vv.start(); });
                root.addView(vv);
            } else {
                android.widget.ImageView iv = new android.widget.ImageView(context);
                iv.setLayoutParams(new android.widget.FrameLayout.LayoutParams(-1, -1));
                iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(e.path));
                root.addView(iv);
            }
            float d = context.getResources().getDisplayMetrics().density;
            int pad = Math.round(12 * d);

            View bar = new View(context);
            bar.setBackgroundColor(Color.WHITE);
            int baseBarTop = Math.round(8 * d);
            android.widget.FrameLayout.LayoutParams barLp = new android.widget.FrameLayout.LayoutParams(-1, Math.round(3 * d));
            barLp.leftMargin = pad; barLp.rightMargin = pad; barLp.topMargin = baseBarTop;
            bar.setLayoutParams(barLp);
            root.addView(bar);

            LinearLayout header = new LinearLayout(context);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            int baseHeaderTop = Math.round(16 * d);
            android.widget.FrameLayout.LayoutParams hLp = new android.widget.FrameLayout.LayoutParams(-1, -2);
            hLp.topMargin = baseHeaderTop; hLp.leftMargin = pad; hLp.rightMargin = pad;
            header.setLayoutParams(hLp);

            TextView name = new TextView(context);
            String who = (e.author == null || e.author.isEmpty()) ? "story" : e.author;
            java.text.SimpleDateFormat f2 = new java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault());
            name.setText(who + "   " + f2.format(new java.util.Date(e.at)));
            name.setTextColor(Color.WHITE);
            name.setTextSize(LABEL_SP);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, -2, 1f);
            name.setLayoutParams(nLp);
            header.addView(name);

            TextView badge = new TextView(context);
            boolean expired = e.isExpired();
            badge.setText(I18n.t(context, expired ? R.string.menu_story_expired : R.string.menu_story_saved));
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(SMALL_LABEL_SP);
            badge.setTypeface(null, android.graphics.Typeface.BOLD);
            badge.setPadding(Math.round(10 * d), Math.round(4 * d), Math.round(10 * d), Math.round(4 * d));
            badge.setBackground(roundedColor(expired ? C_HIGH : C_PRIMARY_CONTAINER, Math.round(12 * d)));
            header.addView(badge);

            ImageView closeBtn = new ImageView(context);
            android.graphics.drawable.Drawable closeIc = I18n.drawable(context, R.drawable.m3_close);
            if (closeIc != null) {
                closeBtn.setImageDrawable(closeIc);
                ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                        () -> closeBtn.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE)));
            }
            closeBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int cp = Math.round(12 * d);
            closeBtn.setPadding(cp, cp, cp, cp);
            closeBtn.setContentDescription(I18n.t(context, R.string.ig_dialog_close));
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(Math.round(48 * d), Math.round(48 * d));
            cLp.setMarginStart(Math.round(6 * d));
            header.addView(closeBtn, cLp);
            root.addView(header);

            // Save-to-gallery button (bottom-right): copies the cached file to the gallery.
            int accentCol = accent();
            TextView save = new TextView(context);
            save.setText(I18n.t(context, R.string.menu_story_save));
            save.setGravity(Gravity.CENTER);
            save.setMinHeight(Math.round(48 * d));
            save.setTextColor(ps.reso.instaeclipse.utils.ui.Contrast.on(accentCol));
            save.setTextSize(LABEL_SP);
            save.setTypeface(null, android.graphics.Typeface.BOLD);
            save.setPadding(Math.round(20 * d), Math.round(10 * d), Math.round(20 * d), Math.round(10 * d));
            save.setBackground(roundedColor(accentCol, Math.round(24 * d)));
            int baseSaveBottom = Math.round(24 * d);
            android.widget.FrameLayout.LayoutParams sLp = new android.widget.FrameLayout.LayoutParams(-2, -2);
            sLp.gravity = Gravity.BOTTOM | Gravity.END;
            sLp.setMarginEnd(pad); sLp.bottomMargin = baseSaveBottom;
            save.setLayoutParams(sLp);
            save.setOnClickListener(v -> saveCachedStoryToGallery(context, e));
            root.addView(save);

            final boolean isRtl = rtl(context);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int top = 0, bottom = 0, left = 0, right = 0;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                    top = bars.top; bottom = bars.bottom; left = bars.left; right = bars.right;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                    left = insets.getSystemWindowInsetLeft();
                    right = insets.getSystemWindowInsetRight();
                }
                barLp.topMargin = baseBarTop + top;
                barLp.leftMargin = pad + left;
                barLp.rightMargin = pad + right;
                bar.setLayoutParams(barLp);
                hLp.topMargin = baseHeaderTop + top;
                hLp.leftMargin = pad + left;
                hLp.rightMargin = pad + right;
                header.setLayoutParams(hLp);
                sLp.bottomMargin = baseSaveBottom + bottom;
                sLp.setMarginEnd(pad + (isRtl ? left : right));
                save.setLayoutParams(sLp);
                return insets;
            });

            dialog.setContentView(root);
            dialog.show();
            root.requestApplyInsets();
        } catch (Throwable t) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_story_open_failed), Toast.LENGTH_SHORT).show();
        }
    }

    /** Copies a cached story's local file into the gallery/download folder (off the UI thread). */
    private static void saveCachedStoryToGallery(Context context, ps.reso.instaeclipse.utils.media.StoryCache.Entry e) {
        ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_story_cache_saving), Toast.LENGTH_SHORT).show();
        ps.reso.instaeclipse.mods.media.FeedVideoDownloadHook.saveLocalFileToGallery(
                context, e.path,
                (e.author == null || e.author.isEmpty()) ? "story" : e.author, e.id, e.video,
                I18n.t(context, R.string.ig_story_cache_saved), I18n.t(context, R.string.ig_story_cache_save_fail));
    }

    private static Activity unwrapActivity(Context context) {
        while (context instanceof android.content.ContextWrapper wrapper) {
            if (context instanceof Activity a) return a;
            context = wrapper.getBaseContext();
        }
        return null;
    }

    @SuppressLint("SetTextI18n")
    private static void showBackupRestoreOptions(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        layout.addView(createActionRow(context, R.drawable.ic_save, I18n.t(context, R.string.ig_dialog_backup_settings), A_SUCCESS, v -> {
            try {
                String json = ps.reso.instaeclipse.utils.backup.SettingsBackupManager.toJson();
                Activity instagramActivity = UIHookManager.getCurrentActivity();
                if (instagramActivity != null && !instagramActivity.isFinishing()) {
                    Intent exportIntent = new Intent();
                    exportIntent.setComponent(new ComponentName("ps.reso.instaeclipse",
                            "ps.reso.instaeclipse.mods.devops.config.JsonExportActivity"));
                    exportIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    exportIntent.putExtra("json_content", json);
                    exportIntent.putExtra("file_name", "instaeclipse_settings.json");
                    ps.reso.instaeclipse.utils.ipc.CompanionBridge.launchActivity(instagramActivity, exportIntent);
                }
            } catch (Exception e) {
                showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_backup_failed, e.getMessage()));
            }
        }));

        layout.addView(createActionRow(context, R.drawable.ic_folder, I18n.t(context, R.string.ig_dialog_restore_settings), A_PRIMARY, v -> {
            Activity instagramActivity = UIHookManager.getCurrentActivity();
            if (instagramActivity != null && !instagramActivity.isFinishing()) {
                Intent importIntent = new Intent();
                importIntent.setComponent(new ComponentName("ps.reso.instaeclipse",
                        "ps.reso.instaeclipse.mods.devops.config.JsonImportActivity"));
                importIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                importIntent.putExtra("target_package", context.getPackageName());
                importIntent.putExtra("broadcast_action", "ps.reso.instaeclipse.ACTION_RESTORE_SETTINGS");
                ps.reso.instaeclipse.utils.ipc.CompanionBridge.launchActivity(instagramActivity, importIntent);
            } else {
                showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_instagram_not_ready));
            }
        }));

        layout.addView(createActionRow(context, R.drawable.ic_download, I18n.t(context, R.string.ig_data_backup), A_SUCCESS, v -> {
            Activity a = UIHookManager.getCurrentActivity();
            if (a != null && !a.isFinishing()) ps.reso.instaeclipse.mods.media.DataBackup.export(a);
        }));
        layout.addView(createActionRow(context, R.drawable.ic_folder, I18n.t(context, R.string.ig_data_restore), A_PRIMARY, v -> {
            Activity a = UIHookManager.getCurrentActivity();
            if (a != null && !a.isFinishing()) ps.reso.instaeclipse.mods.media.DataBackup.pickAndRestore(a);
            else showSimpleDialog(context, I18n.t(context, R.string.ig_dialog_error), I18n.t(context, R.string.ig_dialog_instagram_not_ready));
        }));

        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_backup_restore), layout, () -> {});
    }

    private static void showAboutDialog(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        LinearLayout head = new LinearLayout(context);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPaddingRelative(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 14));
        Drawable appIcon = moduleAppIcon(context);
        if (appIcon != null) {
            ImageView icon = new ImageView(context);
            icon.setImageDrawable(appIcon);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(context, 60), dp(context, 60));
            ilp.setMarginEnd(dp(context, 16));
            head.addView(icon, ilp);
        }
        LinearLayout names = new LinearLayout(context);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView name = rowTitle(context, "InstaEclipse");
        name.setTextSize(22f);
        name.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        names.addView(name);
        TextView tagline = new TextView(context);
        tagline.setText(I18n.t(context, R.string.about_tagline));
        tagline.setTextColor(C_TEXT2);
        tagline.setTextSize(14f);
        names.addView(tagline);
        head.addView(names, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        layout.addView(head);
        LinearLayout app = card(context);
        LinearLayout version = new LinearLayout(context);
        version.setGravity(Gravity.CENTER_VERTICAL);
        version.setMinimumHeight(dp(context, 56));
        version.setPaddingRelative(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 12));
        version.addView(rowTitle(context, I18n.t(context, R.string.about_version_row)),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView number = new TextView(context);
        number.setText(I18n.t(context, R.string.menu_version_on, moduleVersion(context), hostVersion(context)));
        number.setTextColor(C_TEXT2);
        number.setTextSize(LABEL_SP);
        number.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f);
        nlp.setMarginStart(dp(context, 12));
        version.addView(number, nlp);
        app.addView(version);
        if (!FeatureStatusTracker.getHealthStatus().isEmpty()) {
            app.addView(createActionRow(context, 0, I18n.t(context, R.string.menu_health_title), A_TOOLS, v -> showHealth(context)));
        }
        layout.addView(app);

        LinearLayout links = card(context);
        boolean repo = ps.reso.instaeclipse.utils.core.RepoLinks.hasRepo();
        if (repo) links.addView(createActionRow(context, R.drawable.ic_github_logo, I18n.t(context, R.string.about_source), A_TOOLS,
                v -> openLink(context, ps.reso.instaeclipse.utils.core.RepoLinks.repoUrl())));
        links.addView(createActionRow(context, R.drawable.ic_telegram_logo, I18n.t(context, R.string.about_telegram), A_TELEGRAM,
                v -> openLink(context, ps.reso.instaeclipse.utils.core.ExportBrand.TELEGRAM)));
        if (ps.reso.instaeclipse.utils.core.RepoLinks.hasDiscord()) {
            links.addView(createActionRow(context, R.drawable.ic_discord_logo, "Discord", A_SOCIAL,
                    v -> openLink(context, ps.reso.instaeclipse.utils.core.RepoLinks.DISCORD_URL)));
        }
        links.addView(createActionRow(context, R.drawable.ic_kofi_logo, I18n.t(context, R.string.about_support), A_SOCIAL,
                v -> openLink(context, ps.reso.instaeclipse.utils.core.RepoLinks.SUPPORT_URL)));
        layout.addView(links);
        layout.addView(createInfoSection(context, "", I18n.t(context, R.string.about_footer)));
        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_about), layout, () -> {});
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        // Entrance: the icon turns into place, the rest rises in after it.
        if (appIcon != null) {
            View icon = head.getChildAt(0);
            icon.setScaleX(0.6f);
            icon.setScaleY(0.6f);
            icon.setRotation(-25f);
            icon.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(420)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
        }
        for (int i = 1; i < layout.getChildCount(); i++) {
            View v = layout.getChildAt(i);
            v.setAlpha(0f);
            v.setTranslationY(dp(context, 12));
            v.animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }

    /** The companion's own launcher icon, in its own colours; null when it can't be read from here. */
    private static Drawable moduleAppIcon(Context context) {
        try {
            return I18n.moduleResources(context).getDrawable(R.mipmap.ic_launcher, null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void openLink(Context context, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    @SuppressLint("SetTextI18n")
    private static void showRestartSection(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ig_dialog_restart_message)));
        layout.addView(createActionRow(context, R.drawable.ic_restart, I18n.t(context, R.string.ig_dialog_restart_now), A_DANGER, v -> restartApp(context)));

        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_restart), layout, () -> {
        });
    }


    private static void showClearCacheSection(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        layout.addView(createInfoSection(context, "", I18n.t(context, R.string.ig_dialog_clear_cache_message)));
        layout.addView(createActionRow(context, R.drawable.ic_delete, I18n.t(context, R.string.ig_dialog_clear_cache_now), A_MEDIA, v -> {
            ps.reso.instaeclipse.utils.core.DexKitCache.clearCache();
            restartApp(context);
        }));

        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_clear_cache), layout, () -> {});
    }

    /**
     * Startup-guard pause - shown only while a segment is quarantined or safe mode is on.
     * Names what is paused and why (the same lines the diagnostics report carries), then
     * offers the one-tap way back: reset the guard for this build and restart, which
     * retries the paused sweep. An Instagram or module update resets it automatically
     * without this row ever appearing.
     */
    private static void showSafetyPauseSection(Context context) {
        LinearLayout layout = createSwitchLayout(context);
        StringBuilder text = new StringBuilder(I18n.t(context, R.string.ig_dialog_safety_pause_message));
        for (String line : ps.reso.instaeclipse.utils.crash.StartupGuard.describe())
            text.append("\n\n").append(line);
        layout.addView(createInfoSection(context, "", text.toString()));
        layout.addView(createActionRow(context, R.drawable.ic_shield, I18n.t(context, R.string.ig_dialog_safety_pause_now), A_MEDIA, v -> {
            ps.reso.instaeclipse.utils.crash.StartupGuard.resetAll();
            restartApp(context);
        }));

        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_safety_pause), layout, () -> {});
    }

    /**
     * Auto-Clear Cache - its own Tools section, separate from the hooks-cache clear above.
     * Clears Instagram's media cache automatically when the app is closed/backgrounded, if the
     * cache is over the chosen size. Cache only (IG regenerates it); never touches app data.
     */
    private static void showAutoClearCacheSection(Context context) {
        LinearLayout layout = createSwitchLayout(context);

        layout.addView(createInfoSection(context,
                I18n.t(context, R.string.ig_dialog_auto_clear_cache),
                I18n.t(context, R.string.ig_dialog_auto_clear_cache_desc)));

        ToggleRow autoClear = createSwitch(context, R.drawable.ic_timer, A_MEDIA,
                I18n.t(context, R.string.ig_dialog_auto_clear_cache), FeatureFlags.autoClearCache);
        autoClear.setOnCheckedChangeListener((b, checked) -> {
            FeatureFlags.autoClearCache = checked;
            SettingsManager.saveAllFlags();
        });

        // IG's real cache is small (self-trimmed, typically <150MB) - high thresholds never
        // fire, so the reachable options are low. The bulk of IG storage is *data*, not cache.
        final int[] presets = {50, 100, 200, 500};
        final View sizeRow = createActionRow(context, R.drawable.ic_folder,
                I18n.t(context, R.string.ig_dialog_auto_clear_cache_size, FeatureFlags.autoClearCacheSizeMb), A_MEDIA, v -> {});
        sizeRow.setOnClickListener(v -> {
            int cur = FeatureFlags.autoClearCacheSizeMb, idx = 0;
            for (int i = 0; i < presets.length; i++) if (presets[i] == cur) { idx = i; break; }
            FeatureFlags.autoClearCacheSizeMb = presets[(idx + 1) % presets.length];
            SettingsManager.saveAllFlags();
            if (v instanceof android.view.ViewGroup) {
                android.view.ViewGroup vg = (android.view.ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    if (vg.getChildAt(i) instanceof TextView) {
                        ((TextView) vg.getChildAt(i)).setText(
                                I18n.t(context, R.string.ig_dialog_auto_clear_cache_size, FeatureFlags.autoClearCacheSizeMb));
                        break;
                    }
                }
            }
        });

        layout.addView(createDivider(context));
        LinearLayout card = card(context);
        card.addView(autoClear);
        card.addView(sizeRow);
        layout.addView(card);

        showSectionDialog(context, I18n.t(context, R.string.ig_dialog_section_auto_clear_cache), layout, () -> {});
    }

    // ==== HELPERS ====

    @SuppressLint("SetTextI18n")
    /** Section pages opened from another section (e.g. Ghost Mode -> Send read receipts to): the
     *  parent is hidden, not dismissed, so Back can bring it back as it was. {dialog, title, menuKey} */
    private static final java.util.ArrayDeque<Object[]> sectionStack = new java.util.ArrayDeque<>();
    private static String currentSectionTitle; // null while the main menu (or nothing) is showing
    // Key of the section being shown, set by the main-menu row that opened it.
    private static String currentMenu;

    private static void clearSectionStack() {
        for (Object[] e : sectionStack) {
            try { ((AlertDialog) e[0]).dismiss(); } catch (Exception ignored) {}
        }
        sectionStack.clear();
        currentSectionTitle = null;
        currentMenu = null;
    }

    /** Clears the static menu state once the last page of the chain is dismissed, so a dismissed
     *  dialog (and the Instagram Activity it holds) is not kept alive by these fields. A page that
     *  is merely swapped for another is dismissed after currentDialog already points at the new
     *  one, so it does not match here and the section stack stays intact. */
    private static final java.util.List<Runnable> AFTER_MENU = new java.util.ArrayList<>();

    /** True while any page of the InstaEclipse menu is showing. */
    public static boolean isMenuOpen() {
        AlertDialog d = currentDialog;
        return d != null && d.isShowing();
    }

    /** Runs once the whole menu has been closed (main thread). */
    public static void afterMenuClosed(Runnable r) {
        if (!isMenuOpen()) { r.run(); return; }
        synchronized (AFTER_MENU) { AFTER_MENU.add(r); }
    }

    private static void runAfterMenu() {
        java.util.List<Runnable> todo;
        synchronized (AFTER_MENU) { todo = new java.util.ArrayList<>(AFTER_MENU); AFTER_MENU.clear(); }
        for (Runnable r : todo) {
            try { r.run(); } catch (Throwable t) { ModuleLog.line("(InstaEclipse) after menu: " + t); }
        }
    }

    private static void attachMenuDismissCleanup(AlertDialog dialog) {
        dialog.setOnDismissListener(d -> {
            if (currentDialog != d && currentDialog != null) return;
            if (currentDialog == null) { runAfterMenu(); return; }
            currentDialog = null;
            currentSectionTitle = null;
            currentMenu = null;
            mainScrollY = 0;
            menuSearchQuery = "";
            menuSearchField = null;
            menuSearchClear = null;
            pendingHighlightFlag = null;
            pendingHighlightLabel = null;
            pendingHighlightSection = null;
            if (pendingSearchRun != null) { SEARCH_HANDLER.removeCallbacks(pendingSearchRun); pendingSearchRun = null; }
            clearSectionStack();
            runAfterMenu();
        });
    }

    private static void showSectionDialog(Context context, String title, LinearLayout contentLayout, Runnable onSave) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                () -> showSectionDialogImpl(context, title, contentLayout, onSave));
    }

    private static void showSectionDialogImpl(Context context, String title, LinearLayout contentLayout, Runnable onSave) {
        AlertDialog toDismiss = null, toHide = null;
        String prevSectionTitle = currentSectionTitle;
        String prevMenu = currentMenu;
        boolean pushed = false;
        if (currentDialog != null) {
            if (currentSectionTitle != null && !currentSectionTitle.equals(title) && currentDialog.isShowing()) {
                toHide = currentDialog; // opened from another section: keep it to come back to
                sectionStack.push(new Object[]{currentDialog, currentSectionTitle, currentMenu});
                pushed = true;
            } else {
                if (currentSectionTitle == null) {
                    ScrollView sv = mainScroll.get();
                    if (sv != null) mainScrollY = sv.getScrollY();
                }
                toDismiss = currentDialog;
            }
            currentDialog = null;
        }

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, 0, 0, 0);
        // Same sheet top treatment as the main menu: top-corner gradient + grab handle.
        container.setBackground(sheetTopBackground(context));
        container.setFitsSystemWindows(true);
        container.addView(grabHandle(context));

        LinearLayout topRow = new LinearLayout(context);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(dp(context, 8), dp(context, 10), dp(context, 8), dp(context, 8));
        View backBtn = iconButton(context, R.drawable.m3_back, sectionStack.isEmpty() ? R.string.menu_back : R.string.back);
        backBtn.setOnClickListener(v -> {
            onSave.run();
            SettingsManager.saveAllFlags();
            Object[] parent = sectionStack.poll();
            if (parent != null) {
                AlertDialog leaving = currentDialog;
                String leavingSectionTitle = currentSectionTitle;
                String leavingMenu = currentMenu;
                currentDialog = (AlertDialog) parent[0];
                currentSectionTitle = (String) parent[1];
                currentMenu = parent.length > 2 ? (String) parent[2] : null;
                if (!showPage(currentDialog)) {
                    // Parent page is dead (showPage dismissed it and cleared currentDialog):
                    // drop its state as one triple, then restore the page we were leaving,
                    // which is still showing because it is dismissed only after a successful pop.
                    // The dead parent entry stays popped; it is never re-pushed.
                    currentDialog = null;
                    currentSectionTitle = null;
                    currentMenu = null;
                    if (leaving != null) {
                        currentDialog = leaving;
                        currentSectionTitle = leavingSectionTitle;
                        currentMenu = leavingMenu;
                        if (!leaving.isShowing() && !showPage(leaving)) {
                            currentDialog = null;
                            currentSectionTitle = null;
                            currentMenu = null;
                        }
                    }
                } else {
                    ViewGroup content = currentDialog.findViewById(android.R.id.content);
                    if (leaving != null) dropBehind(backBtn, leaving, false);
                    if (content != null && content.getChildAt(0) instanceof ViewGroup page) turnPage(page, -1);
                }
            } else {
                currentSectionTitle = null;
                showEclipseOptionsDialog(context);
            }
        });
        topRow.addView(backBtn);

        LinearLayout.LayoutParams titleLp =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.setMarginStart(dp(context, 4));
        titleLp.setMarginEnd(dp(context, 4));
        topRow.addView(pageTitle(context, title), titleLp);
        View closeBtn = iconButton(context, R.drawable.m3_close, R.string.menu_close_sheet);
        closeBtn.setOnClickListener(v -> {
            onSave.run();
            SettingsManager.saveAllFlags();
            // The dismiss listener drops the pages behind this one too.
            if (currentDialog != null) { try { currentDialog.cancel(); } catch (Exception ignored) {} }
        });
        topRow.addView(closeBtn);
        container.addView(topRow);

        // Content with horizontal padding
        LinearLayout contentWrapper = new LinearLayout(context);
        contentWrapper.setOrientation(LinearLayout.VERTICAL);
        contentWrapper.setPadding(dp(context, 16), 0, dp(context, 16), 0);
        contentWrapper.addView(contentLayout);
        // Bottom padding for nav bar
        View bottomPad = new View(context);
        bottomPad.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 24)));
        contentWrapper.addView(bottomPad);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        scrollView.addView(contentWrapper);
        container.addView(scrollView);

        currentDialog = createFullScreenDialog(context, container);
        attachMenuDismissCleanup(currentDialog);
        currentSectionTitle = title;
        // Tapping outside closes the whole chain, including hidden parents.
        currentDialog.setOnCancelListener(d -> { clearSectionStack(); mainScrollY = 0; });
        // System Back on a section goes back to the main menu (same as the ‹ arrow); only the
        // main menu closes on Back. If an IME is up for a focused field in this section, the
        // first Back closes the IME only (consumed only when it actually hid).
        final boolean[] sectionImeConsumed = {false};
        currentDialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                View focused = null;
                try {
                    Window dw = ((AlertDialog) d).getWindow();
                    if (dw != null) focused = dw.getDecorView().findFocus();
                } catch (Throwable ignored) {}
                if (focused != null && hideImeIfVisible(focused)) {
                    sectionImeConsumed[0] = true;
                    return true;
                }
                return true; // sections consume Back (navigate on UP below), never fall through
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                if (sectionImeConsumed[0]) {
                    sectionImeConsumed[0] = false;
                    return true;
                }
                if (!event.isCanceled()) backBtn.performClick();
                return true;
            }
            return true;
        });
        // Newer Android doesn't send that key when the app uses its new back system, as Instagram
        // does: the window would just close, and the whole menu with it.
        onBack(currentDialog, d -> {
            View focused = d.getWindow() == null ? null : d.getWindow().getDecorView().findFocus();
            if (focused == null || !hideImeIfVisible(focused)) backBtn.performClick();
        });
        boolean fromSheet = toHide != null || toDismiss != null;
        // The same section drawn again after a change isn't a step anywhere.
        boolean redrawn = title.equals(prevSectionTitle);
        if (!fromSheet && !Motion.reduceMotion())
            container.setTranslationY(Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.925f));
        if (!showPage(currentDialog)) {
            // New section is dead (showPage dismissed it and cleared currentDialog): drop its
            // state as one triple, pop the entry just pushed for toHide, then restore the
            // previous page, which is still showing because hide()/dismiss() run only after
            // a successful show below.
            currentDialog = null;
            currentSectionTitle = null;
            currentMenu = null;
            if (pushed) {
                Object[] top = sectionStack.peek();
                if (top != null && top[0] == toHide) sectionStack.poll();
            }
            AlertDialog restore = toHide != null ? toHide : toDismiss;
            if (restore != null) {
                currentDialog = restore;
                currentSectionTitle = prevSectionTitle;
                currentMenu = prevMenu;
                if (!restore.isShowing() && !showPage(restore)) {
                    currentDialog = null;
                    currentSectionTitle = null;
                    currentMenu = null;
                }
            }
            return;
        }
        // Swap after the new page is up, so opening a section never flashes the app behind it.
        if (toHide != null) dropBehind(container, toHide, true);
        if (toDismiss != null) dropBehind(container, toDismiss, false);
        if (fromSheet) {
            if (!redrawn) turnPage(container, 1);
        } else if (!Motion.reduceMotion()) {
            container.animate().translationY(0f)
                    .setDuration(Motion.SHEET_ENTER_MS)
                    .setInterpolator(Motion.EMPHASIZED)
                    .start();
        }
        // Search-opened settings: bring their row into view and pulse it once the enter settles.
        if (pendingHighlightFlag != null || pendingHighlightLabel != null) {
            scrollAndHighlightPending(context, scrollView, contentWrapper, contentLayout);
        }
    }


    private static class ToggleRow extends LinearLayout {
        private final PillSwitch toggle;
        private final TextView labelView;
        // The row's own listener (replaceable / clearable) plus extra observers that always run
        // after it, e.g. a master switch keeping itself in sync (see addMasterGroup).
        private CompoundButton.OnCheckedChangeListener primary;
        private final java.util.List<CompoundButton.OnCheckedChangeListener> observers = new java.util.ArrayList<>();

        ToggleRow(Context context, String label, boolean checked) {
            this(context, 0, null, label, checked);
        }

        ToggleRow(Context context, int iconRes, String accentHex, String label, boolean checked) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(context, 56));
            setPaddingRelative(dp(context, 20), dp(context, 12), dp(context, 16), dp(context, 12));
            setClickable(true);
            setFocusable(true);
            labelView = rowTitle(context, label);
            LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            lp.setMarginEnd(dp(context, 16));

            toggle = new PillSwitch(context, checked);
            toggle.setClickable(false);
            toggle.setFocusable(false);
            // The row is the single TalkBack stop (see onInitializeAccessibilityNodeInfo): the
            // visual pill, icon and label texts stay out of the accessibility tree.
            toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            toggle.setOnCheckedChangeListener((b, c) -> {
                if (primary != null) primary.onCheckedChanged(b, c);
                for (CompoundButton.OnCheckedChangeListener o : observers) o.onCheckedChanged(b, c);
                sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            });

            texts = new LinearLayout(context);
            texts.setOrientation(VERTICAL);
            texts.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            texts.setLayoutParams(lp);
            labelView.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            texts.addView(labelView);
            addView(texts);
            addView(toggle);
            setOnClickListener(v -> { if (isEnabled()) toggle.setChecked(!toggle.isChecked()); });
            updateRowAccessibility();
        }

        private TextView summaryView;
        private boolean countExcluded;

        /** Marks this row a control, not a feature (enable-all masters): section counts skip it. */
        void markCountExcluded() { countExcluded = true; }
        boolean isCountExcluded() { return countExcluded; }

        /** The row's TalkBack name: label (plus summary line when present), refreshed on change. */
        private void updateRowAccessibility() {
            CharSequence name = labelView.getText();
            if (summaryView != null && summaryView.getText().length() > 0) {
                name = name + " · " + summaryView.getText();
            }
            setContentDescription(name);
        }

        @Override public CharSequence getAccessibilityClassName() {
            return "android.widget.Switch"; // TalkBack: "switch, on/off"
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(isChecked());
            info.setClickable(isEnabled());
        }

        private final LinearLayout texts;

        /** A muted second line under the label (catalog rows). */
        void setSummary(CharSequence summary) {
            if (summary == null || summary.length() == 0 || unsupported) return;
            if (summaryView != null) texts.removeView(summaryView);
            TextView sub = new TextView(getContext());
            sub.setText(summary);
            sub.setTextSize(LABEL_SP);
            sub.setTextColor(C_TEXT2);
            sub.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
            texts.addView(sub);
            summaryView = sub;
            updateRowAccessibility();
        }

        private boolean unsupported;
        private ImageView quickStarView;
        private String quickStarKey;

        boolean isUnsupported() { return unsupported; }

        /** Adds a 48dp inline quick-toggle star before the switch for Ghost rows. */
        void attachQuickStar(String quickToggleKey, Runnable onToggle) {
            if (unsupported || quickToggleKey == null) return;
            quickStarKey = quickToggleKey;
            Context ctx = getContext();
            if (quickStarView == null) {
                quickStarView = new ImageView(ctx);
                int target = dp(ctx, 48);
                int pad = dp(ctx, 12);
                quickStarView.setPadding(pad, pad, pad, pad);
                quickStarView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                quickStarView.setClickable(true);
                quickStarView.setFocusable(true);
                LayoutParams slp = new LayoutParams(target, target);
                slp.setMarginEnd(dp(ctx, 4));
                quickStarView.setLayoutParams(slp);
                if (texts.getLayoutParams() instanceof LayoutParams tlp) {
                    tlp.setMarginEnd(dp(ctx, 4));
                }
                int toggleIdx = indexOfChild(toggle);
                addView(quickStarView, toggleIdx >= 0 ? toggleIdx : getChildCount());
            }
            quickStarView.setOnClickListener(v -> {
                boolean next = !getQuickToggleFlag(quickToggleKey);
                setQuickToggleFlag(quickToggleKey, next);
                SettingsManager.saveAllFlags();
                refreshQuickStar();
                if (onToggle != null) onToggle.run();
            });
            refreshQuickStar();
        }

        void refreshQuickStar() {
            if (quickStarView == null || quickStarKey == null) return;
            boolean on = getQuickToggleFlag(quickStarKey);
            Drawable icon = loadModuleIcon(
                    on ? R.drawable.ic_ui_star_filled : R.drawable.ic_ui_star,
                    on ? accent() : C_TEXT2);
            if (icon != null) quickStarView.setImageDrawable(icon);
            quickStarView.setContentDescription(I18n.t(getContext(),
                    on ? R.string.ig_ghost_star_remove : R.string.ig_ghost_star_add));
        }

        /**
         * This Instagram version has nothing for the switch: it stays visible in its saved position
         * but nothing here moves or enables it. Only the switch is faded, so the reason stays readable.
         */
        void setUnsupported(CharSequence reason) {
            setSummary(reason);
            setEnabled(false);
            setAlpha(1f);
            toggle.setAlpha(ALPHA_DIMMED);
            labelView.setTextColor(C_TEXT2);
            unsupported = true;
        }

        /** Shows the "New" pill after the label. */
        void markNew() {
            labelView.setText(newLabel(getContext(), labelView.getText()));
            updateRowAccessibility();
        }

        boolean isChecked() { return toggle.isChecked(); }
        void setChecked(boolean checked) {
            if (unsupported) return;
            toggle.setChecked(checked);
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }

        @Override
        public void setEnabled(boolean enabled) {
            if (unsupported) return;
            super.setEnabled(enabled);
            toggle.setEnabled(enabled);
            setAlpha(enabled ? 1f : ALPHA_DIMMED);
        }

        void setOnCheckedChangeListener(CompoundButton.OnCheckedChangeListener l) {
            primary = l;
        }

        void addOnCheckedChangeListener(CompoundButton.OnCheckedChangeListener l) {
            observers.add(l);
        }

        /** The switch for every row below it. */
        void makeMaster() {
            ps.reso.instaeclipse.ui.kit.RowGroup.tint(this, C_PRIMARY_CONTAINER, C_HIGH);
            labelView.setTextColor(C_ON_PRIMARY_CONTAINER);
        }
    }

    /**
     * A Material switch drawn by hand: 52x32dp track, 24dp thumb when on and 16dp when off.
     * Extends {@link CompoundButton} on purpose: checked state, change listeners, master-group
     * sync and TalkBack's checked semantics stay the platform control's, only the drawing differs.
     */
    static final class PillSwitch extends CompoundButton {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean customColors;
        private final int offTrack, offOutline, onTrack, onKnob;
        private float knobT; // 0 = off, 1 = on
        private ValueAnimator animator;

        PillSwitch(Context context, boolean checked) {
            this(context, checked, false, 0, 0, 0);
        }

        PillSwitch(Context context, boolean checked, int offTrack, int offOutline, int onTrack) {
            this(context, checked, true, offTrack, offOutline, onTrack);
        }

        private PillSwitch(Context context, boolean checked, boolean customColors,
                           int offTrack, int offOutline, int onTrack) {
            super(context);
            this.customColors = customColors;
            this.offTrack = offTrack;
            this.offOutline = offOutline;
            this.onTrack = onTrack;
            this.onKnob = customColors ? ps.reso.instaeclipse.utils.ui.Contrast.on(onTrack) : 0;
            setBackground(null);
            setPadding(0, 0, 0, 0);
            setMinWidth(0);
            setMinHeight(0);
            super.setChecked(checked);
            knobT = checked ? 1f : 0f;
        }

        @Override public CharSequence getAccessibilityClassName() {
            return "android.widget.Switch"; // TalkBack: "switch, on/off"
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(resolveSize(dp(getContext(), 52), widthSpec),
                    resolveSize(dp(getContext(), 32), heightSpec));
        }

        @Override public void setChecked(boolean checked) {
            boolean changed = isChecked() != checked;
            super.setChecked(checked);
            if (changed) animateKnob(checked ? 1f : 0f);
        }

        private void animateKnob(float target) {
            if (animator != null) animator.cancel();
            if (Motion.reduceMotion()) {
                knobT = target;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(knobT, target);
            animator.setDuration(Motion.KNOB_MS);
            animator.setInterpolator(Motion.SPRING);
            animator.addUpdateListener(a -> { knobT = (float) a.getAnimatedValue(); invalidate(); });
            animator.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            float h = getHeight(), w = getWidth(), r = h / 2f, on = knobT;
            int offT = customColors ? offTrack : C_HIGH;
            int offL = customColors ? offOutline : C_LINE;
            int onT = customColors ? onTrack : accent();
            int onK = customColors ? onKnob : onAccent();
            trackPaint.setStyle(Paint.Style.FILL);
            trackPaint.setColor(mix(offT, onT, on));
            canvas.drawRoundRect(0, 0, w, h, r, r, trackPaint);
            if (on < 1f) {
                float line = 2 * getResources().getDisplayMetrics().density;
                trackPaint.setStyle(Paint.Style.STROKE);
                trackPaint.setStrokeWidth(line);
                trackPaint.setColor(mix(offL, onT, on));
                canvas.drawRoundRect(line / 2, line / 2, w - line / 2, h - line / 2, r - line / 2, r - line / 2, trackPaint);
            }
            float thumb = (isPressed() ? dp(getContext(), 28) : dp(getContext(), 16) + on * dp(getContext(), 8)) / 2f;
            float x = r + (w - h) * (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1f - on : on);
            knobPaint.setColor(mix(offL, onK, on));
            canvas.drawCircle(x, h / 2f, thumb, knobPaint);
        }

        private static int mix(int from, int to, float t) {
            return (int) new android.animation.ArgbEvaluator().evaluate(Math.max(0f, Math.min(1f, t)), from, to);
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) { animator.cancel(); animator = null; }
            super.onDetachedFromWindow();
        }
    }

    private static ToggleRow createSwitch(Context context, String label, boolean defaultState) {
        return new ToggleRow(context, label, defaultState);
    }

    private static ToggleRow createSwitch(Context context, int iconRes, String accentHex, String label, boolean defaultState) {
        return new ToggleRow(context, iconRes, accentHex, label, defaultState);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static LinearLayout createSwitchLayout(Context context) {
        return new SectionLayout(context);
    }

    /** Plain text between groups: an optional title over a note. */
    private static View createInfoSection(Context context, String label, String value) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 12));
        if (label != null && !label.isEmpty()) box.addView(rowTitle(context, label));
        TextView note = new TextView(context);
        note.setText(value);
        note.setTextColor(C_TEXT2);
        note.setTextSize(LABEL_SP);
        note.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        box.addView(note);
        return box;
    }

    /** A row inside a section that does something when tapped. Rows in a section carry no icon. */
    private static View createActionRow(Context context, int iconRes, String label, String area, View.OnClickListener onClick) {
        ActionRow row = new ActionRow(context);
        row.addView(rowTitle(context, label), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(chevron(context));
        row.setOnClickListener(onClick == null ? null
                : v -> ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> onClick.onClick(v)));
        return row;
    }

    /** This dialog runs inside Instagram's own process, so a drawable resource ID must be
     *  resolved against our OWN module's resource table (via XModuleResources), not Instagram's
     * - ContextCompat.getDrawable(context, iconRes) would resolve against whatever Instagram's
     *  own resource table happens to have at that numeric ID, since IDs aren't portable across
     *  APKs. Same pattern already used by GhostDMMarkAsReadHook for its icon. */
    @SuppressLint("UseCompatLoadingForDrawables")
    /** Public wrapper so hooks (e.g. the DM thread button) can load a tinted module vector. */
    public static Drawable moduleIcon(int iconRes, int tintColor) {
        return loadModuleIcon(iconRes, tintColor);
    }

    private static boolean iconFailureLogged;

    /**
     * Root cause of the blank icon chips: XModuleResources needs the host Application, which
     * Module never captured (its Application.attach hook reads the base context, whose
     * getApplicationContext() is still null there), so every icon load threw and was swallowed.
     * AndroidAppHelper now falls back to ActivityThread.currentApplication(); as a second route
     * icons use the same resource path as the menu's strings (I18n.moduleResources with a live
     * host context), which is known to work because the labels render.
     */
    private static Drawable loadModuleIcon(int iconRes, int tintColor) {
        Drawable icon = null;
        try {
            icon = ps.reso.instaeclipse.compat.XModuleResources.createInstance(Module.moduleSourceDir, null)
                    .getDrawable(iconRes, null);
        } catch (Throwable first) {
            try {
                Context host = ps.reso.instaeclipse.compat.AndroidAppHelper.currentApplication();
                if (host == null) host = UIHookManager.getCurrentActivity();
                if (host == null) throw new IllegalStateException("no host context");
                icon = I18n.moduleResources(host).getDrawable(iconRes, null);
            } catch (Throwable second) {
                if (!iconFailureLogged) {
                    iconFailureLogged = true;
                    ModuleLog.line("(InstaEclipse | Menu): module icons unavailable: " + first
                            + " / " + second);
                }
            }
        }
        if (icon == null) return null;
        try {
            final Drawable target = icon.mutate();
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() ->
                    target.setColorFilter(new android.graphics.PorterDuffColorFilter(tintColor, android.graphics.PorterDuff.Mode.SRC_IN)));
            return target;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Full-page window (main menu and section pages): fills the screen, content below the status bar. */
    /** Shows a menu page; a failure must never leave the static menu state on a dead dialog. */
    private static boolean showPage(AlertDialog dialog) {
        if (dialog == null) return false;
        if (isHostGone(dialog)) {
            try { dialog.dismiss(); } catch (Throwable ignored) { }
            android.util.Log.e("InstaEclipse", "menu page not shown: host activity finishing/destroyed");
            if (currentDialog == dialog) currentDialog = null;
            return false;
        }
        try {
            dialog.show();
            return true;
        } catch (Throwable t) {
            try { dialog.dismiss(); } catch (Throwable ignored) { }
            android.util.Log.e("InstaEclipse", "menu page failed to show", t);
            if (currentDialog == dialog) currentDialog = null;
            return false;
        }
    }

    /** True when the Activity hosting {@code dialog} is finishing/destroyed, so show() would throw. */
    private static boolean isHostGone(AlertDialog dialog) {
        try {
            Activity host = dialog.getOwnerActivity();
            Context ctx = host == null ? dialog.getContext() : null;
            while (host == null && ctx instanceof android.content.ContextWrapper) {
                if (ctx instanceof Activity) { host = (Activity) ctx; break; }
                ctx = ((android.content.ContextWrapper) ctx).getBaseContext();
            }
            return host != null && (host.isFinishing() || host.isDestroyed());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Sheet background shared by the main menu and section pages: C_SHEET, rounded top corners only. */
    private static GradientDrawable sheetTopBackground(Context context) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(C_SHEET);
            float r = dp(context, 28);
            bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            return bg;
        });
    }

    /** The muted grab handle at the top of every sheet (main menu and sections alike). */
    private static View grabHandle(Context context) {
        View grab = new View(context);
        grab.setBackground(roundedColor(C_GRAB, dp(context, 2)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(context, 36), dp(context, 4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(context, 10);
        grab.setLayoutParams(lp);
        return grab;
    }

    private static AlertDialog createFullScreenDialog(Context context, View contentView) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(contentView);
        AlertDialog dialog = new AlertDialog(context, android.R.style.Theme_DeviceDefault_NoActionBar) {
            private boolean leaving;

            /** Back, a tap outside and the close button: the sheet goes down before it is gone. */
            @Override
            public void cancel() {
                if (leaving) return;
                if (Motion.reduceMotion() || !contentView.isAttachedToWindow()) { super.cancel(); return; }
                leaving = true;
                contentView.animate().cancel();
                contentView.animate().translationY(contentView.getHeight()).setDuration(Motion.SHEET_EXIT_MS)
                        .setInterpolator(Motion.FAST_OUT_SLOW_IN).withEndAction(() -> {
                            try { super.cancel(); } catch (Throwable ignored) { } // Instagram's screen may be gone by now
                        }).start();
            }

            @Override
            protected void onCreate(Bundle savedInstanceState) {
                super.onCreate(savedInstanceState);
                setContentView(contentView); // replaces the alert frame with our page
                // AlertDialog marks its window "alt focusable IM", which keeps the keyboard from ever
                // opening for the search field in our page. Clear it so typing works.
                Window w = getWindow();
                if (w != null) {
                    w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                            | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                    w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                    // Rises from the bottom, 92.5% tall, 28dp top corners.
                    w.setGravity(android.view.Gravity.BOTTOM);
                    final int fullH = context.getResources().getDisplayMetrics().heightPixels;
                    final int sheetH = Math.round(fullH * 0.925f);
                    w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, sheetH);
                    w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    w.setDimAmount(0.45f);
                    // The window keeps its size; Android fits the page above the keyboard. Shrinking the
                    // window put it behind the keyboard, because it sits at the bottom of the screen.
                    View chips = contentView.findViewWithTag(TAG_STATUS_CHIPS);
                    if (chips != null) contentView.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                        android.graphics.Rect seen = new android.graphics.Rect();
                        contentView.getWindowVisibleDisplayFrame(seen);
                        // A keyboard takes far more than the system bars do. Search results get the room then.
                        boolean typing = fullH - seen.height() > fullH / 4;
                        int show = typing ? View.GONE : View.VISIBLE;
                        if (chips.getVisibility() != show) chips.setVisibility(show);
                    });
                }
            }
        };
        dialog.setCancelable(true);
        // Pages draw their own opaque C_SHEET background.
        Window window = dialog.getWindow();
        if (window != null) {
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                    () -> window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.getAttributes().windowAnimations = 0; // pages swap in place; see showSectionDialog
        }
        return dialog;
    }

    private static LinearLayout createEnableAllSwitch(Context context, ToggleRow enableAllRow) {
        LinearLayout group = cardOf(context, enableAllRow);
        enableAllRow.makeMaster();
        return group;
    }

    private static boolean areAllEnabled(ToggleRow[] rows) {
        boolean any = false;
        for (ToggleRow r : rows) {
            if (r.isUnsupported()) continue;
            if (!r.isChecked()) return false;
            any = true;
        }
        return any;
    }

}
