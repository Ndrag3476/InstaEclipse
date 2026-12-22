package ps.reso.instaeclipse.ui.glass;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;

import java.util.function.IntConsumer;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.ui.GlassConfig;
import ps.reso.instaeclipse.mods.ui.theme.ThemeSettingsHelper;
import ps.reso.instaeclipse.ui.kit.GlassPreview;
import ps.reso.instaeclipse.ui.kit.GlassStylePicker;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.ScreenHeader;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.ui.theme.AdvancedColorPickerDialog;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * Central Liquid Glass look customizer ("Customize look"):
 *  - Clean surface preview tabs (Nav bar | Top bar | Sheets | Chats) + Light/Dark toggle ABOVE
 *    the live interactive preview so no controls ever obscure the glass.
 *  - Edits apply to all glass screens by default; one clear switch lets power users customize
 *    the currently previewed screen separately without hiding controls when browsing surfaces.
 *  - Zero duplication with the Features > Liquid glass on/off switches: this screen only controls
 *    how the glass looks and behaves (style, nav layout, blur & tint, expandable fine-tune optics).
 */
public final class LiquidGlassStudioActivity extends AppCompatActivity
        implements AdvancedColorPickerDialog.Listener {

    private static final String STATE_PREVIEW_SURFACE = "preview_surface";
    private static final String STATE_PREVIEW_DARK = "preview_dark";
    private static final String STATE_ADVANCED_OPEN = "advanced_open";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable flushConfig = this::broadcastConfigNow;

    private GlassConfig.Snapshot snapshot;
    private GlassConfig.Surface previewSurface = GlassConfig.Surface.NAV_BAR;
    private boolean previewDark;
    private boolean advancedOpen;
    /** Opened from the InstaEclipse menu inside Instagram (in a task of its own). */
    private boolean openedFromInstagram;

    private GlassPreview preview;
    private LinearLayout previewTabStrip;
    private TextView darkToggleBtn;
    private TextView previewHint;
    private NestedScrollView scrollView;
    private LinearLayout controlsRoot;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Appearance.wrapBase(base));
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        Appearance.applyNightMode(this);
        Appearance.applyTheme(this);
        super.onCreate(state);
        Appearance.apply(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        SharedPreferences prefs = CompanionPrefs.get(this);
        snapshot = GlassConfig.parse(prefs.getString("glassConfigJson", ""),
                prefs.getBoolean("liquidGlass", false));

        boolean appDark = Appearance.isNight(this);
        previewDark = state != null ? state.getBoolean(STATE_PREVIEW_DARK, appDark) : appDark;
        if (state != null) {
            GlassConfig.Surface ps = GlassConfig.Surface.parse(state.getString(STATE_PREVIEW_SURFACE, null));
            if (ps != null) previewSurface = ps;
            advancedOpen = state.getBoolean(STATE_ADVANCED_OPEN, false);
        }

        openedFromInstagram = isOpenedFromInstagram(getIntent());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { goBack(); }
        });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Header: Back + Title + Reset (with confirmation)
        LinearLayout header = ScreenHeader.sub(this,
                getString(R.string.ig_glass_studio_title),
                null,
                this::goBack);
        if (header.getChildCount() > 0 && header.getChildAt(0) instanceof LinearLayout line) {
            MaterialButton resetBtn = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            resetBtn.setText(R.string.ig_glass_reset);
            resetBtn.setMinHeight(Ui.dp(this, 48));
            resetBtn.setInsetTop(Ui.dp(this, 4));
            resetBtn.setInsetBottom(Ui.dp(this, 4));
            resetBtn.setOnClickListener(v -> confirmResetAll());
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMarginStart(Ui.dp(this, 8));
            line.addView(resetBtn, rlp);
        }
        root.addView(header, Ui.matchWrap());

        // Sticky preview area: clean toolbar above, unobstructed live preview below
        root.addView(buildPreviewStage(), Ui.matchWrap());

        // Scrollable controls column
        controlsRoot = new LinearLayout(this);
        controlsRoot.setOrientation(LinearLayout.VERTICAL);
        int side = Ui.dp(this, 16);
        controlsRoot.setPadding(side, Ui.dp(this, 4), side, Ui.dp(this, 28));
        scrollView = new NestedScrollView(this);
        scrollView.setClipToPadding(false);
        scrollView.addView(controlsRoot, Ui.matchWrap());
        root.addView(scrollView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
        Appearance.applySystemBars(this);
        Appearance.applyStatusBarVisibility(this);

        rebuildPreviewTabs();
        updateDarkToggleStyle();
        updatePreviewHint();
        rebuildControls(false);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_PREVIEW_SURFACE, previewSurface.id);
        out.putBoolean(STATE_PREVIEW_DARK, previewDark);
        out.putBoolean(STATE_ADVANCED_OPEN, advancedOpen);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(flushConfig);
        broadcastConfigNow();
    }

    /**
     * The companion broker opens screens asked for by Instagram with an
     * {@code instaeclipse-broker://} job URI, in a document task of their own.
     */
    private static boolean isOpenedFromInstagram(@Nullable Intent intent) {
        return intent != null && intent.getData() != null
                && "instaeclipse-broker".equals(intent.getData().getScheme());
    }

    /**
     * Back from the header arrow, the back key or the back gesture. Opened from Instagram, the
     * screen closes its own task so Instagram (with the menu still open) comes back to the front;
     * it never opens the InstaEclipse app. Opened from the app, it simply closes.
     */
    private void goBack() {
        flushNow();
        if (openedFromInstagram) {
            finishAndRemoveTask();
        } else {
            finish();
        }
    }

    private boolean isEditingOverride() {
        return snapshot.hasOverride(previewSurface);
    }

    private GlassConfig.Params activeParams() {
        return isEditingOverride() ? snapshot.overrideFor(previewSurface).params : snapshot.global;
    }

    private View buildPreviewStage() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int padH = Ui.dp(this, 16);
        container.setPadding(padH, Ui.dp(this, 2), padH, Ui.dp(this, 8));

        // 1) Clean toolbar ABOVE the preview: 4 surface tabs + Dark/Light toggle
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = Ui.matchWrap();
        blp.bottomMargin = Ui.dp(this, 8);

        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setFillViewport(true);
        previewTabStrip = new LinearLayout(this);
        previewTabStrip.setOrientation(LinearLayout.HORIZONTAL);
        previewTabStrip.setGravity(Gravity.CENTER_VERTICAL);
        tabScroll.addView(previewTabStrip, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(tabScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        darkToggleBtn = new TextView(this);
        darkToggleBtn.setTextAppearance(R.style.TextAppearance_IE_M3_Section);
        darkToggleBtn.setSingleLine(true);
        darkToggleBtn.setGravity(Gravity.CENTER);
        darkToggleBtn.setMinHeight(Ui.dp(this, 48));
        darkToggleBtn.setMinWidth(Ui.dp(this, 56));
        darkToggleBtn.setPaddingRelative(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        darkToggleBtn.setContentDescription(getString(R.string.ig_glass_preview_switch_desc));
        darkToggleBtn.setOnClickListener(v -> {
            previewDark = !previewDark;
            preview.setDarkOverride(previewDark);
            updateDarkToggleStyle();
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMarginStart(Ui.dp(this, 8));
        bar.addView(darkToggleBtn, tlp);
        container.addView(bar, blp);

        // 2) Live interactive preview card (zero overlay buttons blocking the glass!)
        int heightDp = getResources().getConfiguration().screenHeightDp < 640 ? 136 : 158;
        preview = new GlassPreview(this, snapshot, previewSurface, true, heightDp);
        preview.setDarkOverride(previewDark);
        preview.setAccentColor(resolveCompanionAccent());

        FrameLayout frame = new FrameLayout(this);
        float cornerPx = Ui.dp(this, 26);
        frame.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerPx);
            }
        });
        frame.setClipToOutline(true);
        GradientDrawable border = new GradientDrawable();
        border.setCornerRadius(cornerPx);
        border.setColor(Color.TRANSPARENT);
        border.setStroke(Ui.dp(this, 1), ColorUtils.setAlphaComponent(
                Appearance.color(this, com.google.android.material.R.attr.colorOutlineVariant), 0xBB));
        frame.setForeground(border);
        frame.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(frame, Ui.matchWrap());

        // 3) Stable helper caption (always visible so preview never shifts vertically)
        previewHint = Ui.text(this, R.style.TextAppearance_IE_M3_Support,
                getString(R.string.ig_glass_preview_hint));
        previewHint.setMaxLines(2);
        previewHint.setEllipsize(TextUtils.TruncateAt.END);
        previewHint.setPaddingRelative(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), 0);
        container.addView(previewHint, Ui.matchWrap());
        return container;
    }

    private int resolveCompanionAccent() {
        try {
            SharedPreferences prefs = CompanionPrefs.get(this);
            if (prefs.getBoolean("customThemeEnabled", false) || prefs.getBoolean("themeAccentOnly", false)) {
                int saved = prefs.getInt("themeAccentColor", 0);
                if (saved != 0) return saved | 0xFF000000;
                int presetId = prefs.getInt("themePresetId", 1);
                String json = prefs.getString("themePaletteJson", "");
                return ThemeSettingsHelper.resolveEffectivePalette(presetId, json).accent | 0xFF000000;
            }
        } catch (Throwable ignored) {}
        return Appearance.color(this, androidx.appcompat.R.attr.colorPrimary);
    }

    private void rebuildPreviewTabs() {
        previewTabStrip.removeAllViews();
        GlassConfig.Surface[] all = GlassConfig.Surface.values();
        for (int i = 0; i < all.length; i++) {
            GlassConfig.Surface s = all[i];
            String label = getString(surfaceLabelRes(s));
            if (snapshot.hasOverride(s)) label = label + " \u2022";
            boolean selected = s == previewSurface;
            TextView tab = makePill(label, selected, () -> {
                if (previewSurface == s) return;
                previewSurface = s;
                preview.clearFocus();
                preview.setSurface(s);
                rebuildPreviewTabs();
                updatePreviewHint();
                rebuildControls(false);
            });
            tab.setEllipsize(null);
            tab.setPaddingRelative(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMarginStart(Ui.dp(this, 5));
            previewTabStrip.addView(tab, lp);
        }
    }

    private void updateDarkToggleStyle() {
        darkToggleBtn.setText(previewDark ? R.string.ig_glass_preview_dark : R.string.ig_glass_preview_light);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 24));
        bg.setColor(Appearance.color(this, com.google.android.material.R.attr.colorSurfaceContainerHigh));
        bg.setStroke(Ui.dp(this, 1), Appearance.color(this, com.google.android.material.R.attr.colorOutlineVariant));
        darkToggleBtn.setBackground(bg);
        darkToggleBtn.setTextColor(Appearance.color(this, com.google.android.material.R.attr.colorOnSurface));
    }

    private void updatePreviewHint() {
        previewHint.setText(previewSurface == GlassConfig.Surface.NAV_BAR
                ? R.string.ig_glass_preview_hint
                : R.string.ig_glass_preview_hint_scroll);
    }

    private boolean isCompactGrid() {
        return getResources().getConfiguration().screenWidthDp < 370
                || getResources().getConfiguration().fontScale >= 1.2f;
    }

    private TextView makePill(String text, boolean selected, Runnable onClick) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextAppearance(R.style.TextAppearance_IE_M3_Section);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        int ph = Ui.dp(this, 10);
        int pv = Ui.dp(this, 10);
        v.setPaddingRelative(ph, pv, ph, pv);
        int bgColor = selected
                ? Appearance.color(this, com.google.android.material.R.attr.colorPrimaryContainer)
                : Appearance.color(this, com.google.android.material.R.attr.colorSurfaceContainerHigh);
        int textColor = selected
                ? Appearance.color(this, com.google.android.material.R.attr.colorOnPrimaryContainer)
                : Appearance.color(this, com.google.android.material.R.attr.colorOnSurfaceVariant);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 24));
        bg.setColor(bgColor);
        if (selected) {
            bg.setStroke(Ui.dp(this, 1), ColorUtils.setAlphaComponent(
                    Appearance.color(this, androidx.appcompat.R.attr.colorPrimary), 0x80));
        }
        v.setBackground(bg);
        v.setTextColor(textColor);
        v.setMinHeight(Ui.dp(this, 48));
        v.setGravity(Gravity.CENTER);
        v.setSelected(selected);
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(view -> onClick.run());
        return v;
    }

    private void rebuildControls(boolean preserveScroll) {
        int savedY = (preserveScroll && scrollView != null) ? scrollView.getScrollY() : 0;
        controlsRoot.removeAllViews();

        SharedPreferences prefs = CompanionPrefs.get(this);
        boolean anySurfaceOn = prefs.getBoolean("glassTabBar", false)
                || prefs.getBoolean("glassTopBar", false)
                || prefs.getBoolean("glassSheets", false)
                || prefs.getBoolean("glassChats", false)
                || prefs.getBoolean("glassReelsButtons", false)
                || prefs.getBoolean("glassExploreBar", false)
                || prefs.getBoolean("glassProfileBar", false)
                || prefs.getBoolean("glassStoryBar", false)
                || prefs.getBoolean("glassMenus", false);
        if (!anySurfaceOn) {
            TextView banner = Ui.text(this, R.style.TextAppearance_IE_M3_Support,
                    getString(R.string.ig_glass_turn_on_hint));
            banner.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.dp(this, 24));
            bg.setColor(Appearance.color(this, com.google.android.material.R.attr.colorSurfaceContainerHigh));
            banner.setBackground(bg);
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.topMargin = Ui.dp(this, 4);
            lp.bottomMargin = Ui.dp(this, 8);
            controlsRoot.addView(banner, lp);
        }

        boolean customScope = isEditingOverride();
        String surfaceName = getString(surfaceLabelRes(previewSurface));
        GlassConfig.Params p = activeParams();
        ParamsSink sink = updated -> {
            if (isEditingOverride()) {
                updateSnapshot(snapshot.withOverride(previewSurface, true, updated), false);
            } else {
                updateSnapshot(snapshot.withGlobal(updated), false);
            }
        };

        // 1) Scope toggle card: clearly explains whether edits apply to All screens or just this screen
        RowGroup scopeGroup = Ui.group(this);
        LinearLayout.LayoutParams sglp = Ui.matchWrap();
        sglp.topMargin = Ui.dp(this, 4);
        controlsRoot.addView(scopeGroup, sglp);
        scopeGroup.addView(new Row(this)
                .title(getString(R.string.ig_glass_override_toggle, surfaceName))
                .support(customScope
                        ? getString(R.string.ig_glass_scope_custom_note, surfaceName)
                        : getString(R.string.ig_glass_scope_all_note))
                .toggle(customScope, on -> {
                    if (on) {
                        updateSnapshot(snapshot.withOverride(previewSurface, true, snapshot.global), true);
                    } else {
                        updateSnapshot(snapshot.clearOverride(previewSurface), true);
                    }
                    rebuildPreviewTabs();
                    rebuildControls(true);
                }));
        if (customScope) {
            scopeGroup.addView(new Row(this)
                    .title(R.string.ig_glass_override_reset)
                    .end(getString(R.string.ig_glass_scope_global))
                    .tap(() -> {
                        updateSnapshot(snapshot.clearOverride(previewSurface), true);
                        rebuildPreviewTabs();
                        rebuildControls(true);
                    }));
        }

        // 2) Glass style (4 presets + plain description)
        RowGroup styleGroup = Ui.section(controlsRoot, getString(R.string.ig_glass_section_style));
        styleGroup.addView(buildOptionGrid(
                new String[]{
                        getString(GlassStylePicker.styleNameRes(GlassConfig.Style.LIQUID)),
                        getString(GlassStylePicker.styleNameRes(GlassConfig.Style.FROSTED)),
                        getString(GlassStylePicker.styleNameRes(GlassConfig.Style.CLEAR)),
                        getString(GlassStylePicker.styleNameRes(GlassConfig.Style.SOLID))
                },
                p.style.ordinal(),
                isCompactGrid() ? 2 : 4,
                idx -> {
                    GlassConfig.Style st = GlassConfig.Style.values()[idx];
                    GlassConfig.Params next = activeParams().toBuilder().applyPreset(st).build();
                    if (isEditingOverride()) {
                        updateSnapshot(snapshot.withOverride(previewSurface, true, next), true);
                    } else {
                        updateSnapshot(snapshot.withGlobal(next), true);
                    }
                    preview.focus(GlassPreview.Focus.BODY, false);
                    rebuildControls(true);
                }));
        Ui.note(styleGroup, getString(styleDescRes(p.style)));

        // 3) Navigation bar layout (only when previewing Nav bar — zero clipped chips!)
        if (previewSurface == GlassConfig.Surface.NAV_BAR) {
            RowGroup navGroup = Ui.section(controlsRoot, getString(R.string.ig_glass_section_nav));
            navGroup.addView(buildLabeledGrid(
                    getString(R.string.ig_glass_nav_mode),
                    getString(navModeDescRes(snapshot.navMode)),
                    new String[]{
                            getString(R.string.ig_glass_nav_adaptive),
                            getString(R.string.ig_glass_nav_expanded),
                            getString(R.string.ig_glass_nav_compact),
                            getString(R.string.ig_glass_nav_classic)
                    },
                    snapshot.navMode.ordinal(),
                    2,
                    idx -> {
                        updateSnapshot(snapshot.withNavMode(GlassConfig.NavMode.values()[idx]), true);
                        preview.focus(GlassPreview.Focus.LAYOUT, false);
                        rebuildControls(true);
                    }));

            navGroup.addView(buildLabeledGrid(
                    getString(R.string.ig_glass_nav_pos),
                    null,
                    new String[]{
                            getString(R.string.ig_glass_nav_bottom),
                            getString(R.string.ig_glass_nav_top)
                    },
                    snapshot.navPosition.ordinal(),
                    2,
                    idx -> {
                        updateSnapshot(snapshot.withNavPosition(GlassConfig.NavPosition.values()[idx]), true);
                        preview.focus(GlassPreview.Focus.LAYOUT, false);
                        rebuildControls(true);
                    }));
        }

        // 4) Basics: Blur & Tint (what 95% of users tweak immediately)
        boolean solid = p.style == GlassConfig.Style.SOLID;
        RowGroup basics = Ui.section(controlsRoot, getString(R.string.ig_glass_section_basics));
        if (!solid) {
            basics.addView(sliderRow(getString(R.string.ig_glass_param_blur),
                    getString(R.string.ig_glass_param_blur_sub), p.blur, GlassPreview.Focus.BODY, v -> {
                        GlassConfig.Params.Builder b = activeParams().toBuilder();
                        b.blur = v;
                        sink.accept(b.build());
                    }));
        }
        basics.addView(sliderRow(getString(R.string.ig_glass_param_tint),
                getString(R.string.ig_glass_param_tint_sub), p.tint, GlassPreview.Focus.BODY, v -> {
                    GlassConfig.Params.Builder b = activeParams().toBuilder();
                    b.tint = v;
                    sink.accept(b.build());
                }));
        basics.addView(buildTintModeRow(p, sink));

        // 5) Expandable "Fine-tune glass & motion" (progressive disclosure; hides no-op controls)
        RowGroup advToggle = Ui.group(this);
        LinearLayout.LayoutParams atlp = Ui.matchWrap();
        atlp.topMargin = Ui.dp(this, 18);
        controlsRoot.addView(advToggle, atlp);
        Row advRow = new Row(this)
                .title(R.string.ig_glass_section_advanced)
                .support(getString(R.string.ig_glass_section_advanced_sub))
                .tap(() -> {
                    advancedOpen = !advancedOpen;
                    rebuildControls(true);
                });
        android.widget.ImageView chev = new android.widget.ImageView(this);
        chev.setImageResource(R.drawable.m3_go);
        chev.setImageTintList(android.content.res.ColorStateList.valueOf(
                Appearance.color(this, com.google.android.material.R.attr.colorOnSurfaceVariant)));
        chev.setRotation(advancedOpen ? 270f : 90f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
        clp.setMarginStart(Ui.dp(this, 8));
        advRow.addView(chev, clp);
        advToggle.addView(advRow);

        if (advancedOpen) {
            buildAdvancedSections(p, sink);
        }

        if (preserveScroll && scrollView != null) {
            scrollView.post(() -> scrollView.scrollTo(0, savedY));
        }
    }

    private void buildAdvancedSections(GlassConfig.Params p, ParamsSink sink) {
        boolean solid = p.style == GlassConfig.Style.SOLID;
        boolean topBarOnly = isEditingOverride() && previewSurface == GlassConfig.Surface.TOP_BAR;

        // Optics & material (only when not Solid)
        if (!solid) {
            RowGroup optics = Ui.section(controlsRoot, getString(R.string.ig_glass_section_optics));
            if (!topBarOnly) {
                LinearLayout depthRow = sliderRow(getString(R.string.ig_glass_param_depth),
                        getString(R.string.ig_glass_param_depth_sub), p.depth, GlassPreview.Focus.EDGE, v -> {
                            GlassConfig.Params.Builder b = activeParams().toBuilder();
                            b.depth = v;
                            sink.accept(b.build());
                        });
                LinearLayout chromaRow = sliderRow(getString(R.string.ig_glass_param_chroma),
                        getString(R.string.ig_glass_param_chroma_sub), p.chromaticAberration, GlassPreview.Focus.EDGE, v -> {
                            GlassConfig.Params.Builder b = activeParams().toBuilder();
                            b.chromaticAberration = v;
                            sink.accept(b.build());
                        });
                depthRow.setVisibility(p.refraction > 0 ? View.VISIBLE : View.GONE);
                chromaRow.setVisibility(p.refraction > 0 ? View.VISIBLE : View.GONE);

                // Toggle dependent lens rows in place so dragging across 0 never cancels the touch gesture.
                optics.addView(sliderRow(getString(R.string.ig_glass_param_refraction),
                        getString(R.string.ig_glass_param_refraction_sub), p.refraction, GlassPreview.Focus.BODY, v -> {
                            GlassConfig.Params.Builder b = activeParams().toBuilder();
                            b.refraction = v;
                            sink.accept(b.build());
                            int vis = v > 0 ? View.VISIBLE : View.GONE;
                            if (depthRow.getVisibility() != vis) depthRow.setVisibility(vis);
                            if (chromaRow.getVisibility() != vis) chromaRow.setVisibility(vis);
                        }));
                optics.addView(depthRow);
                optics.addView(chromaRow);
            }
            optics.addView(sliderRow(getString(R.string.ig_glass_param_vibrancy),
                    getString(R.string.ig_glass_param_vibrancy_sub), p.vibrancy, GlassPreview.Focus.BODY, v -> {
                        GlassConfig.Params.Builder b = activeParams().toBuilder();
                        b.vibrancy = v;
                        sink.accept(b.build());
                    }));
            if (!topBarOnly && Build.VERSION.SDK_INT < 33) {
                Ui.note(optics, getString(R.string.ig_glass_lens_api_note));
            }
        }

        // Lighting & edges (hides Shadow/Glow/Rim on surfaces that don't draw them)
        boolean showShadow = (previewSurface == GlassConfig.Surface.NAV_BAR
                && snapshot.navMode != GlassConfig.NavMode.CLASSIC)
                || previewSurface == GlassConfig.Surface.CHATS;
        boolean showEdge = !topBarOnly || solid;
        boolean showGlow = !solid && !topBarOnly;
        if (showEdge || showGlow || showShadow) {
            RowGroup lighting = Ui.section(controlsRoot, getString(R.string.ig_glass_section_lighting));
            if (showEdge) {
                lighting.addView(sliderRow(getString(R.string.ig_glass_param_edge),
                        getString(R.string.ig_glass_param_edge_sub), p.edgeHighlight, GlassPreview.Focus.EDGE, v -> {
                            GlassConfig.Params.Builder b = activeParams().toBuilder();
                            b.edgeHighlight = v;
                            sink.accept(b.build());
                        }));
            }
            if (showGlow) {
                lighting.addView(sliderRow(getString(R.string.ig_glass_param_glow),
                        getString(R.string.ig_glass_param_glow_sub), p.glassGlow, GlassPreview.Focus.BODY, v -> {
                            GlassConfig.Params.Builder b = activeParams().toBuilder();
                            b.glassGlow = v;
                            sink.accept(b.build());
                        }));
            }
            if (showShadow) {
                lighting.addView(sliderRow(getString(R.string.ig_glass_param_shadow),
                        getString(R.string.ig_glass_param_shadow_sub), p.shadow, GlassPreview.Focus.SHADOW, v -> {
                            GlassConfig.Params.Builder b = activeParams().toBuilder();
                            b.shadow = v;
                            sink.accept(b.build());
                        }));
            }
        }

        // Selection lens (only relevant on Nav bar)
        if (previewSurface == GlassConfig.Surface.NAV_BAR) {
            RowGroup lens = Ui.section(controlsRoot, getString(R.string.ig_glass_section_lens));
            lens.addView(new Row(this)
                    .title(R.string.ig_glass_param_lens_anim)
                    .support(getString(R.string.ig_glass_param_lens_anim_sub))
                    .toggle(p.lensAnimation, on -> {
                        GlassConfig.Params.Builder b = activeParams().toBuilder();
                        b.lensAnimation = on;
                        sink.accept(b.build());
                        flushNow();
                        preview.focus(GlassPreview.Focus.LENS, false);
                        if (on) preview.pulseLensBounce();
                        rebuildControls(true);
                    }));
            if (p.lensAnimation) {
                lens.addView(sliderRow(getString(R.string.ig_glass_param_lens_elasticity),
                        getString(R.string.ig_glass_param_lens_elasticity_sub), p.lensElasticity, GlassPreview.Focus.LENS, v -> {
                            GlassConfig.Params.Builder b = activeParams().toBuilder();
                            b.lensElasticity = v;
                            sink.accept(b.build());
                        }, () -> preview.pulseLensBounce()));
            }
        }
    }

    private interface ParamsSink { void accept(GlassConfig.Params updated); }

    private View buildOptionGrid(String[] items, int selectedIdx, int cols, IntConsumer onPick) {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 12);
        grid.setPadding(pad, pad, pad, pad);
        populateGridRows(grid, items, selectedIdx, cols, onPick);
        return grid;
    }

    private View buildLabeledGrid(String label, @Nullable String note, String[] items,
                                  int selectedIdx, int cols, IntConsumer onPick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));

        TextView title = Ui.text(this, R.style.TextAppearance_IE_M3_Row, label);
        box.addView(title, Ui.matchWrap());
        if (note != null) {
            TextView sub = Ui.text(this, R.style.TextAppearance_IE_M3_Support, note);
            LinearLayout.LayoutParams slp = Ui.matchWrap();
            slp.topMargin = Ui.dp(this, 2);
            box.addView(sub, slp);
        }

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, Ui.dp(this, 10), 0, 0);
        populateGridRows(grid, items, selectedIdx, cols, onPick);
        box.addView(grid, Ui.matchWrap());
        return box;
    }

    private void populateGridRows(LinearLayout grid, String[] items, int selectedIdx,
                                  int cols, IntConsumer onPick) {
        int gap = Ui.dp(this, 6);
        for (int start = 0; start < items.length; start += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                int idx = start + c;
                if (idx >= items.length) {
                    View spacer = new View(this);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1f);
                    if (c > 0) slp.setMarginStart(gap);
                    row.addView(spacer, slp);
                    continue;
                }
                final int pickIdx = idx;
                TextView pill = makePill(items[idx], idx == selectedIdx, () -> onPick.accept(pickIdx));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) lp.setMarginStart(gap);
                row.addView(pill, lp);
            }
            LinearLayout.LayoutParams rlp = Ui.matchWrap();
            if (start > 0) rlp.topMargin = gap;
            grid.addView(row, rlp);
        }
    }

    private View buildTintModeRow(GlassConfig.Params p, ParamsSink sink) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, R.style.TextAppearance_IE_M3_Row,
                getString(R.string.ig_glass_param_tint_color));
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (p.tintMode == GlassConfig.TintMode.CUSTOM) {
            FrameLayout swatchHit = new FrameLayout(this);
            int hit = Ui.dp(this, 48);
            swatchHit.setMinimumWidth(hit);
            swatchHit.setMinimumHeight(hit);
            swatchHit.setContentDescription(getString(R.string.ig_glass_tint_pick_desc));
            swatchHit.setOnClickListener(v -> openTintColorPicker(p.tintColor));

            View swatch = new View(this);
            GradientDrawable sd = new GradientDrawable();
            sd.setShape(GradientDrawable.OVAL);
            sd.setColor(p.tintColor | 0xFF000000);
            sd.setStroke(Ui.dp(this, 1.5f),
                    Appearance.color(this, com.google.android.material.R.attr.colorOutline));
            swatch.setBackground(sd);
            int sw = Ui.dp(this, 28);
            swatchHit.addView(swatch, new FrameLayout.LayoutParams(sw, sw, Gravity.CENTER));
            header.addView(swatchHit, new LinearLayout.LayoutParams(hit, hit));
        }
        box.addView(header, Ui.matchWrap());

        GlassConfig.TintMode[] modes = GlassConfig.TintMode.values();
        String[] labels = {
                getString(R.string.ig_glass_tint_auto),
                getString(R.string.ig_glass_tint_neutral),
                getString(R.string.ig_glass_tint_accent),
                getString(R.string.ig_glass_tint_custom)
        };
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, Ui.dp(this, 8), 0, 0);
        populateGridRows(grid, labels, p.tintMode.ordinal(), isCompactGrid() ? 2 : 4, idx -> {
            GlassConfig.TintMode mode = modes[idx];
            GlassConfig.Params.Builder b = activeParams().toBuilder();
            b.tintMode = mode;
            sink.accept(b.build());
            flushNow();
            preview.focus(GlassPreview.Focus.BODY, false);
            rebuildControls(true);
            if (mode == GlassConfig.TintMode.CUSTOM) openTintColorPicker(activeParams().tintColor);
        });
        box.addView(grid, Ui.matchWrap());
        return box;
    }

    private void openTintColorPicker(int currentColor) {
        AdvancedColorPickerDialog.newInstance(
                getString(R.string.ig_glass_param_tint_color), currentColor | 0xFF000000)
                .show(getSupportFragmentManager(), "glass_tint_picker");
    }

    @Override
    public void onColorPicked(int color) {
        GlassConfig.Params.Builder b = activeParams().toBuilder();
        b.tintMode = GlassConfig.TintMode.CUSTOM;
        b.tintColor = color | 0xFF000000;
        GlassConfig.Params next = b.build();
        if (isEditingOverride()) {
            updateSnapshot(snapshot.withOverride(previewSurface, true, next), true);
        } else {
            updateSnapshot(snapshot.withGlobal(next), true);
        }
        preview.focus(GlassPreview.Focus.BODY, false);
        rebuildControls(true);
    }

    private LinearLayout sliderRow(String label, String subtitle, int initialValue,
                                   GlassPreview.Focus focus, IntConsumer onValue) {
        return sliderRow(label, subtitle, initialValue, focus, onValue, null);
    }

    private LinearLayout sliderRow(String label, String subtitle, int initialValue,
                                   GlassPreview.Focus focus, IntConsumer onValue,
                                   @Nullable Runnable onRelease) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Ui.dp(this, 4));

        Row row = new Row(this).title(label).support(subtitle)
                .end(getString(R.string.ig_glass_percent, initialValue));
        box.addView(row, Ui.matchWrap());

        Slider slider = new Slider(this);
        slider.setValueFrom(0f);
        slider.setValueTo(100f);
        slider.setStepSize(1f);
        slider.setTickVisible(false);
        slider.setValue(Math.max(0, Math.min(100, initialValue)));
        slider.setContentDescription(label);
        slider.setLabelFormatter(v -> getString(R.string.ig_glass_percent, Math.round(v)));
        // While the finger is on the slider the preview stays zoomed on the part it changes.
        boolean[] tracking = {false};
        slider.addOnChangeListener((s, value, fromUser) -> {
            int iv = Math.round(value);
            row.end(getString(R.string.ig_glass_percent, iv));
            if (fromUser) {
                onValue.accept(iv);
                preview.focus(focus, tracking[0]);
            }
        });
        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(@NonNull Slider s) {
                tracking[0] = true;
                previewHint.setText(label + " · " + subtitle);
                preview.focus(focus, true);
            }
            @Override public void onStopTrackingTouch(@NonNull Slider s) {
                tracking[0] = false;
                flushNow();
                updatePreviewHint();
                preview.releaseFocus();
                if (onRelease != null) onRelease.run();
            }
        });

        LinearLayout.LayoutParams slp = Ui.matchWrap();
        slp.setMarginStart(Ui.dp(this, 10));
        slp.setMarginEnd(Ui.dp(this, 10));
        box.addView(slider, slp);
        return box;
    }

    private void updateSnapshot(GlassConfig.Snapshot next, boolean immediateBroadcast) {
        snapshot = next;
        preview.setSnapshot(snapshot);
        if (immediateBroadcast) {
            flushNow();
        } else {
            main.removeCallbacks(flushConfig);
            main.postDelayed(flushConfig, 75);
        }
    }

    private void flushNow() {
        main.removeCallbacks(flushConfig);
        broadcastConfigNow();
    }

    private void broadcastConfigNow() {
        if (snapshot == null) return;
        String json = snapshot.toJson();
        boolean liquidFamily = snapshot.global.style.isLiquidFamily();
        SharedPreferences prefs = CompanionPrefs.get(this);
        prefs.edit()
                .putString("glassConfigJson", json)
                .putBoolean("liquidGlass", liquidFamily)
                .commit();
        CompanionPrefs.makeReadable(this);
        CommonUtils.broadcastToInstagram(this, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING")
                .putExtra("key", "glassConfigJson").putExtra("value", json));
        CommonUtils.broadcastToInstagram(this, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF")
                .putExtra("key", "liquidGlass").putExtra("value", liquidFamily));
    }

    private void confirmResetAll() {
        GlassDialogs.builder(this)
                .setTitle(R.string.ig_glass_reset_confirm_title)
                .setMessage(R.string.ig_glass_reset_confirm_body)
                .setPositiveButton(R.string.ig_glass_reset, (d, w) -> resetAllToDefaults())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void resetAllToDefaults() {
        GlassConfig.Snapshot def = GlassConfig.defaults(true);
        previewSurface = GlassConfig.Surface.NAV_BAR;
        preview.clearFocus();
        preview.setSurface(previewSurface);
        updateSnapshot(def, true);
        rebuildPreviewTabs();
        updatePreviewHint();
        rebuildControls(false);
        IeToast.makeText(this, R.string.ig_glass_reset_done, Toast.LENGTH_SHORT).show();
    }

    private static int surfaceLabelRes(GlassConfig.Surface s) {
        switch (s) {
            case TOP_BAR: return R.string.ig_glass_scope_top;
            case SHEETS:  return R.string.ig_glass_scope_sheets;
            case CHATS:   return R.string.ig_glass_scope_chats;
            case NAV_BAR:
            default:      return R.string.ig_glass_scope_nav;
        }
    }

    private static int styleDescRes(GlassConfig.Style st) {
        switch (st) {
            case FROSTED: return R.string.ig_glass_style_desc_frosted;
            case CLEAR:   return R.string.ig_glass_style_desc_clear;
            case SOLID:   return R.string.ig_glass_style_desc_solid;
            case LIQUID:
            default:      return R.string.ig_glass_style_desc_liquid;
        }
    }

    private static int navModeDescRes(GlassConfig.NavMode mode) {
        switch (mode) {
            case EXPANDED: return R.string.ig_glass_nav_mode_desc_expanded;
            case COMPACT:  return R.string.ig_glass_nav_mode_desc_compact;
            case CLASSIC:  return R.string.ig_glass_nav_mode_desc_classic;
            case ADAPTIVE:
            default:       return R.string.ig_glass_nav_mode_desc_adaptive;
        }
    }
}
