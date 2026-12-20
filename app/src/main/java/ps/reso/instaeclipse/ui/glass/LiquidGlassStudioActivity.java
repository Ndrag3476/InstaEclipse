package ps.reso.instaeclipse.ui.glass;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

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
import ps.reso.instaeclipse.ui.kit.GlassPreview;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.ScreenHeader;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.ui.theme.AdvancedColorPickerDialog;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * Central Liquid Glass customisation hub: sticky interactive live optical preview (all four
 * Instagram surfaces, tappable/draggable selection lens, light/dark toggle) paired with real-time
 * global controls and per-surface overrides.
 *
 * <p>Accessible from both the companion app (Features > Liquid glass) and from inside Instagram's
 * menu via {@link ps.reso.instaeclipse.utils.core.ModuleActivityLauncher}.
 */
public final class LiquidGlassStudioActivity extends AppCompatActivity
        implements AdvancedColorPickerDialog.Listener {

    private static final String STATE_SCOPE = "scope";
    private static final String STATE_PREVIEW_SURFACE = "preview_surface";
    private static final String STATE_PREVIEW_DARK = "preview_dark";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable flushConfig = this::broadcastConfigNow;

    private GlassConfig.Snapshot snapshot;
    @Nullable private GlassConfig.Surface activeScope; // null = Global
    private GlassConfig.Surface previewSurface = GlassConfig.Surface.NAV_BAR;
    private boolean previewDark;

    private GlassPreview preview;
    private TextView darkToggleBtn;
    private TextView surfacePreviewBtn;
    private TextView previewHint;
    private LinearLayout scopeStrip;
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

        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        previewDark = state != null ? state.getBoolean(STATE_PREVIEW_DARK, systemDark) : systemDark;
        if (state != null) {
            activeScope = GlassConfig.Surface.parse(state.getString(STATE_SCOPE, null));
            GlassConfig.Surface ps = GlassConfig.Surface.parse(state.getString(STATE_PREVIEW_SURFACE, null));
            if (ps != null) previewSurface = ps;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Header with Back + Title + Reset
        LinearLayout header = ScreenHeader.sub(this,
                getString(R.string.ig_glass_studio_title),
                null,
                this::finish);
        if (header.getChildCount() > 0 && header.getChildAt(0) instanceof LinearLayout line) {
            MaterialButton resetBtn = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            resetBtn.setText(R.string.ig_glass_reset);
            resetBtn.setMinHeight(Ui.dp(this, 40));
            resetBtn.setInsetTop(0);
            resetBtn.setInsetBottom(0);
            resetBtn.setOnClickListener(v -> resetAllToDefaults());
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMarginStart(Ui.dp(this, 8));
            line.addView(resetBtn, rlp);
        }
        root.addView(header, Ui.matchWrap());

        // Sticky live interactive preview stage
        root.addView(buildPreviewStage(), Ui.matchWrap());

        // Scope selector strip (Global | Nav bar | Top bar | Sheets | Chats)
        scopeStrip = new LinearLayout(this);
        scopeStrip.setOrientation(LinearLayout.HORIZONTAL);
        scopeStrip.setPaddingRelative(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        HorizontalScrollView scopeScroll = new HorizontalScrollView(this);
        scopeScroll.setHorizontalScrollBarEnabled(false);
        scopeScroll.addView(scopeStrip);
        root.addView(scopeScroll, Ui.matchWrap());

        // Scrollable controls column
        controlsRoot = new LinearLayout(this);
        controlsRoot.setOrientation(LinearLayout.VERTICAL);
        int side = Ui.dp(this, 16);
        controlsRoot.setPadding(side, Ui.dp(this, 4), side, Ui.dp(this, 28));
        NestedScrollView scroll = new NestedScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(controlsRoot, Ui.matchWrap());
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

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

        rebuildScopeStrip();
        rebuildControls();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (activeScope != null) out.putString(STATE_SCOPE, activeScope.id);
        out.putString(STATE_PREVIEW_SURFACE, previewSurface.id);
        out.putBoolean(STATE_PREVIEW_DARK, previewDark);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(flushConfig);
        broadcastConfigNow();
    }

    private View buildPreviewStage() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int padH = Ui.dp(this, 16);
        container.setPadding(padH, Ui.dp(this, 2), padH, Ui.dp(this, 4));

        int heightDp = getResources().getConfiguration().screenHeightDp < 640 ? 148 : 172;
        preview = new GlassPreview(this, snapshot, previewSurface, true, heightDp);
        preview.setDarkOverride(previewDark);

        FrameLayout frame = new FrameLayout(this);
        float cornerPx = Ui.dp(this, 18);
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
                Appearance.color(this, com.google.android.material.R.attr.colorOutlineVariant), 0xAA));
        frame.setForeground(border);
        frame.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Preview surface cycle pill at top-start (visible in Global scope so user can inspect all 4 surfaces)
        surfacePreviewBtn = new TextView(this);
        surfacePreviewBtn.setTextSize(12);
        surfacePreviewBtn.setPaddingRelative(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        surfacePreviewBtn.setOnClickListener(v -> {
            GlassConfig.Surface[] all = GlassConfig.Surface.values();
            previewSurface = all[(previewSurface.ordinal() + 1) % all.length];
            preview.setSurface(previewSurface);
            updatePreviewMeta();
        });
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        slp.setMargins(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        frame.addView(surfacePreviewBtn, slp);

        // Light / Dark preview pill overlaid cleanly at top-end of preview
        darkToggleBtn = new TextView(this);
        darkToggleBtn.setTextSize(12);
        darkToggleBtn.setPaddingRelative(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        darkToggleBtn.setOnClickListener(v -> {
            previewDark = !previewDark;
            preview.setDarkOverride(previewDark);
            updateDarkToggleStyle();
        });
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        tlp.setMargins(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        frame.addView(darkToggleBtn, tlp);
        updateDarkToggleStyle();

        container.addView(frame, Ui.matchWrap());

        previewHint = Ui.text(this, R.style.TextAppearance_IE_M3_Support, getString(R.string.ig_glass_preview_hint));
        previewHint.setTextSize(12);
        previewHint.setPaddingRelative(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), 0);
        container.addView(previewHint, Ui.matchWrap());
        updatePreviewMeta();
        return container;
    }

    private void updateDarkToggleStyle() {
        darkToggleBtn.setText(previewDark ? R.string.ig_glass_preview_dark : R.string.ig_glass_preview_light);
        styleOverlayPill(darkToggleBtn);
        if (surfacePreviewBtn != null) styleOverlayPill(surfacePreviewBtn);
    }

    private void styleOverlayPill(TextView pill) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 12));
        bg.setColor(previewDark ? 0xC416181E : 0xE0FFFFFF);
        bg.setStroke(Ui.dp(this, 1), previewDark ? 0x44FFFFFF : 0x26000000);
        pill.setBackground(bg);
        pill.setTextColor(previewDark ? Color.WHITE : 0xFF14161A);
    }

    private void updatePreviewMeta() {
        previewHint.setVisibility(previewSurface == GlassConfig.Surface.NAV_BAR ? View.VISIBLE : View.GONE);
        if (activeScope != null) {
            surfacePreviewBtn.setVisibility(View.GONE);
        } else {
            surfacePreviewBtn.setVisibility(View.VISIBLE);
            surfacePreviewBtn.setText(getString(surfaceLabelRes(previewSurface)) + " \u25BE");
            styleOverlayPill(surfacePreviewBtn);
        }
    }

    private void rebuildScopeStrip() {
        scopeStrip.removeAllViews();
        addScopeChip(null, getString(R.string.ig_glass_scope_global));
        for (GlassConfig.Surface s : GlassConfig.Surface.values()) {
            String label = getString(surfaceLabelRes(s));
            if (snapshot.hasOverride(s)) label = label + " \u2022";
            addScopeChip(s, label);
        }
    }

    private void addScopeChip(@Nullable GlassConfig.Surface scope, String label) {
        boolean selected = activeScope == scope;
        TextView chip = makePill(label, selected, false, () -> {
            if (activeScope == scope) return;
            activeScope = scope;
            if (scope != null) {
                previewSurface = scope;
                preview.setSurface(scope);
            }
            rebuildScopeStrip();
            updatePreviewMeta();
            rebuildControls();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (scopeStrip.getChildCount() > 0) lp.setMarginStart(Ui.dp(this, 8));
        scopeStrip.addView(chip, lp);
    }

    private TextView makePill(String text, boolean selected, boolean compact, Runnable onClick) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setSingleLine(true);
        v.setTextSize(compact ? 11.5f : 13.5f);
        int ph = Ui.dp(this, compact ? 8 : 14);
        int pv = Ui.dp(this, compact ? 4 : 8);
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
        v.setMinHeight(Ui.dp(this, compact ? 28 : 36));
        v.setGravity(Gravity.CENTER);
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(view -> onClick.run());
        return v;
    }

    private void rebuildControls() {
        controlsRoot.removeAllViews();
        if (activeScope == null) {
            buildGlobalControls();
        } else {
            buildSurfaceOverrideControls(activeScope);
        }
    }

    private void buildGlobalControls() {
        GlassConfig.Params p = snapshot.global;
        SharedPreferences prefs = CompanionPrefs.get(this);

        // 1) Glass style selector (Liquid, Frosted, Clear, Solid)
        RowGroup styleGroup = Ui.section(controlsRoot, getString(R.string.ig_glass_section_style));
        styleGroup.addView(buildStyleChips(p.style, st -> {
            GlassConfig.Params next = snapshot.global.toBuilder().applyPreset(st).build();
            updateSnapshot(snapshot.withGlobal(next), true);
            rebuildControls();
        }));

        // 2) Navigation customisation (Adaptive / Expanded / Compact / Classic + Bottom / Top + switches)
        RowGroup navGroup = Ui.section(controlsRoot, getString(R.string.ig_glass_section_nav));
        boolean tabOn = prefs.getBoolean("glassTabBar", false);
        boolean floatOn = prefs.getBoolean("floatingTabBar", false);
        navGroup.addView(new Row(this).title(R.string.ig_glass_tab_bar)
                .toggle(tabOn, on -> {
                    setFeatureSwitch("glassTabBar", on);
                    if (!on && prefs.getBoolean("floatingTabBar", false)) setFeatureSwitch("floatingTabBar", false);
                    rebuildControls();
                }));
        Row floatRow = new Row(this).title(R.string.ig_glass_floating)
                .toggle(floatOn, on -> {
                    setFeatureSwitch("floatingTabBar", on);
                    if (!on && prefs.getBoolean("glassReelsBehind", false)) setFeatureSwitch("glassReelsBehind", false);
                    rebuildControls();
                });
        floatRow.setEnabled(tabOn);
        floatRow.setAlpha(tabOn ? 1f : 0.45f);
        navGroup.addView(floatRow);

        Row reelsRow = new Row(this).title(R.string.ig_glass_reels_behind)
                .toggle(prefs.getBoolean("glassReelsBehind", false), on -> setFeatureSwitch("glassReelsBehind", on));
        reelsRow.setEnabled(tabOn && floatOn);
        reelsRow.setAlpha(tabOn && floatOn ? 1f : 0.45f);
        navGroup.addView(reelsRow);

        navGroup.addView(buildChipRow(getString(R.string.ig_glass_nav_mode),
                new String[]{
                        getString(R.string.ig_glass_nav_adaptive),
                        getString(R.string.ig_glass_nav_expanded),
                        getString(R.string.ig_glass_nav_compact),
                        getString(R.string.ig_glass_nav_classic)
                },
                snapshot.navMode.ordinal(),
                idx -> {
                    updateSnapshot(snapshot.withNavMode(GlassConfig.NavMode.values()[idx]), true);
                    rebuildControls();
                }));

        navGroup.addView(buildChipRow(getString(R.string.ig_glass_nav_pos),
                new String[]{
                        getString(R.string.ig_glass_nav_bottom),
                        getString(R.string.ig_glass_nav_top)
                },
                snapshot.navPosition.ordinal(),
                idx -> {
                    updateSnapshot(snapshot.withNavPosition(GlassConfig.NavPosition.values()[idx]), true);
                    rebuildControls();
                }));

        // 3) Instagram surfaces toggles
        RowGroup surfacesGroup = Ui.section(controlsRoot, getString(R.string.ig_glass_section_surfaces));
        surfacesGroup.addView(new Row(this).title(R.string.ig_glass_top_bar)
                .toggle(prefs.getBoolean("glassTopBar", false), on -> setFeatureSwitch("glassTopBar", on)));
        surfacesGroup.addView(new Row(this).title(R.string.ig_glass_sheets)
                .toggle(prefs.getBoolean("glassSheets", false), on -> setFeatureSwitch("glassSheets", on)));
        surfacesGroup.addView(new Row(this).title(R.string.ig_glass_chats)
                .toggle(prefs.getBoolean("glassChats", false), on -> setFeatureSwitch("glassChats", on)));

        // 4) Material, Optics, Lighting & Selection lens
        addParamsSections(p, true, updated -> updateSnapshot(snapshot.withGlobal(updated), false));
    }

    private void buildSurfaceOverrideControls(GlassConfig.Surface surface) {
        GlassConfig.SurfaceOverride ov = snapshot.overrideFor(surface);
        RowGroup toggleGroup = Ui.section(controlsRoot, getString(surfaceLabelRes(surface)));
        toggleGroup.addView(new Row(this).title(R.string.ig_glass_override_toggle)
                .toggle(ov.enabled, on -> {
                    GlassConfig.Params seed = on ? (ov.enabled ? ov.params : snapshot.global) : ov.params;
                    updateSnapshot(snapshot.withOverride(surface, on, seed), true);
                    rebuildScopeStrip();
                    rebuildControls();
                }));
        if (!ov.enabled) {
            Ui.note(toggleGroup, getString(R.string.ig_glass_override_following));
            return;
        }

        GlassConfig.Params p = ov.params;
        RowGroup styleGroup = Ui.section(controlsRoot, getString(R.string.ig_glass_section_style));
        styleGroup.addView(buildStyleChips(p.style, st -> {
            GlassConfig.Params next = p.toBuilder().applyPreset(st).build();
            updateSnapshot(snapshot.withOverride(surface, true, next), true);
            rebuildControls();
        }));

        addParamsSections(p, surface == GlassConfig.Surface.NAV_BAR,
                updated -> updateSnapshot(snapshot.withOverride(surface, true, updated), false));

        MaterialButton resetSurf = Ui.button(this, getString(R.string.ig_glass_override_reset), false, () -> {
            updateSnapshot(snapshot.clearOverride(surface), true);
            rebuildScopeStrip();
            rebuildControls();
        });
        LinearLayout.LayoutParams rlp = Ui.matchWrap();
        rlp.topMargin = Ui.dp(this, 18);
        controlsRoot.addView(resetSurf, rlp);
    }

    private interface ParamsSink { void accept(GlassConfig.Params updated); }

    private void addParamsSections(GlassConfig.Params p, boolean includeLens, ParamsSink sink) {
        boolean solid = p.style == GlassConfig.Style.SOLID;

        // Optics & Material
        RowGroup optics = Ui.section(controlsRoot, getString(R.string.ig_glass_section_optics));
        if (!solid) {
            optics.addView(sliderRow(getString(R.string.ig_glass_param_blur), p.blur, v -> {
                GlassConfig.Params.Builder b = activeParams().toBuilder();
                b.blur = v;
                sink.accept(b.build());
            }));
            optics.addView(sliderRow(getString(R.string.ig_glass_param_refraction), p.refraction, v -> {
                GlassConfig.Params cur = activeParams();
                GlassConfig.Params.Builder b = cur.toBuilder();
                b.refraction = v;
                sink.accept(b.build());
            }));
            optics.addView(sliderRow(getString(R.string.ig_glass_param_depth), p.depth, v -> {
                GlassConfig.Params.Builder b = activeParams().toBuilder();
                b.depth = v;
                sink.accept(b.build());
            }));
            optics.addView(sliderRow(getString(R.string.ig_glass_param_chroma), p.chromaticAberration, v -> {
                GlassConfig.Params.Builder b = activeParams().toBuilder();
                b.chromaticAberration = v;
                sink.accept(b.build());
            }));
            optics.addView(sliderRow(getString(R.string.ig_glass_param_vibrancy), p.vibrancy, v -> {
                GlassConfig.Params.Builder b = activeParams().toBuilder();
                b.vibrancy = v;
                sink.accept(b.build());
            }));
            if (Build.VERSION.SDK_INT < 33) {
                Ui.note(optics, getString(R.string.ig_glass_lens_api_note));
            }
        } else {
            Ui.note(optics, getString(R.string.ig_glass_style_solid));
        }

        // Tint & Lighting
        RowGroup lighting = Ui.section(controlsRoot, getString(R.string.ig_glass_section_lighting));
        lighting.addView(sliderRow(getString(R.string.ig_glass_param_tint), p.tint, v -> {
            GlassConfig.Params.Builder b = activeParams().toBuilder();
            b.tint = v;
            sink.accept(b.build());
        }));
        lighting.addView(buildTintModeRow(p, sink));
        lighting.addView(sliderRow(getString(R.string.ig_glass_param_edge), p.edgeHighlight, v -> {
            GlassConfig.Params.Builder b = activeParams().toBuilder();
            b.edgeHighlight = v;
            sink.accept(b.build());
        }));
        if (!solid) {
            lighting.addView(sliderRow(getString(R.string.ig_glass_param_glow), p.glassGlow, v -> {
                GlassConfig.Params.Builder b = activeParams().toBuilder();
                b.glassGlow = v;
                sink.accept(b.build());
            }));
        }
        lighting.addView(sliderRow(getString(R.string.ig_glass_param_shadow), p.shadow, v -> {
            GlassConfig.Params.Builder b = activeParams().toBuilder();
            b.shadow = v;
            sink.accept(b.build());
        }));

        // Selection Lens (Global or Nav Bar override)
        if (includeLens) {
            RowGroup lens = Ui.section(controlsRoot, getString(R.string.ig_glass_section_lens));
            lens.addView(new Row(this).title(R.string.ig_glass_param_lens_anim)
                    .toggle(p.lensAnimation, on -> {
                        GlassConfig.Params.Builder b = activeParams().toBuilder();
                        b.lensAnimation = on;
                        sink.accept(b.build());
                        flushNow();
                        rebuildControls();
                    }));
            if (p.lensAnimation) {
                lens.addView(sliderRow(getString(R.string.ig_glass_param_lens_elasticity), p.lensElasticity, v -> {
                    GlassConfig.Params.Builder b = activeParams().toBuilder();
                    b.lensElasticity = v;
                    sink.accept(b.build());
                }));
            }
        }
    }

    private View buildStyleChips(GlassConfig.Style current, java.util.function.Consumer<GlassConfig.Style> onPick) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int p = Ui.dp(this, 12);
        row.setPadding(p, p, p, p);
        GlassConfig.Style[] styles = GlassConfig.Style.values();
        for (int i = 0; i < styles.length; i++) {
            GlassConfig.Style st = styles[i];
            TextView pill = makePill(getString(ps.reso.instaeclipse.ui.kit.GlassStylePicker.styleNameRes(st)),
                    st == current, false, () -> onPick.accept(st));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMarginStart(Ui.dp(this, 6));
            row.addView(pill, lp);
        }
        scroll.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private View buildChipRow(String label, String[] items, int selectedIdx, IntConsumer onPick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));

        TextView title = Ui.text(this, R.style.TextAppearance_IE_M3_Row, label);
        box.addView(title, Ui.matchWrap());

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView chip = makePill(items[i], i == selectedIdx, false, () -> onPick.accept(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(Ui.dp(this, 6));
            row.addView(chip, lp);
        }
        scroll.addView(row);
        box.addView(scroll, Ui.matchWrap());
        return box;
    }

    private View buildTintModeRow(GlassConfig.Params p, ParamsSink sink) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, R.style.TextAppearance_IE_M3_Row, getString(R.string.ig_glass_param_tint_color));
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (p.tintMode == GlassConfig.TintMode.CUSTOM) {
            View swatch = new View(this);
            GradientDrawable sd = new GradientDrawable();
            sd.setShape(GradientDrawable.OVAL);
            sd.setColor(p.tintColor | 0xFF000000);
            sd.setStroke(Ui.dp(this, 1.5f), Appearance.color(this, com.google.android.material.R.attr.colorOutline));
            swatch.setBackground(sd);
            swatch.setOnClickListener(v -> openTintColorPicker(p.tintColor));
            header.addView(swatch, new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)));
        }
        box.addView(header, Ui.matchWrap());

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 8), 0, 0);
        GlassConfig.TintMode[] modes = GlassConfig.TintMode.values();
        int[] labels = {
                R.string.ig_glass_tint_auto,
                R.string.ig_glass_tint_neutral,
                R.string.ig_glass_tint_accent,
                R.string.ig_glass_tint_custom
        };
        for (int i = 0; i < modes.length; i++) {
            GlassConfig.TintMode mode = modes[i];
            TextView chip = makePill(getString(labels[i]), p.tintMode == mode, false, () -> {
                GlassConfig.Params.Builder b = activeParams().toBuilder();
                b.tintMode = mode;
                sink.accept(b.build());
                flushNow();
                rebuildControls();
                if (mode == GlassConfig.TintMode.CUSTOM) openTintColorPicker(activeParams().tintColor);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(Ui.dp(this, 6));
            row.addView(chip, lp);
        }
        scroll.addView(row);
        box.addView(scroll, Ui.matchWrap());
        return box;
    }

    private void openTintColorPicker(int currentColor) {
        AdvancedColorPickerDialog.newInstance(getString(R.string.ig_glass_param_tint_color), currentColor | 0xFF000000)
                .show(getSupportFragmentManager(), "glass_tint_picker");
    }

    @Override
    public void onColorPicked(int color) {
        GlassConfig.Params.Builder b = activeParams().toBuilder();
        b.tintMode = GlassConfig.TintMode.CUSTOM;
        b.tintColor = color | 0xFF000000;
        GlassConfig.Params next = b.build();
        if (activeScope == null) {
            updateSnapshot(snapshot.withGlobal(next), true);
        } else {
            updateSnapshot(snapshot.withOverride(activeScope, true, next), true);
        }
        rebuildControls();
    }

    private LinearLayout sliderRow(String label, int initialValue, IntConsumer onValue) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Ui.dp(this, 4));

        Row row = new Row(this).title(label).end(getString(R.string.ig_glass_percent, initialValue));
        row.setMinimumHeight(Ui.dp(this, 44));
        box.addView(row, Ui.matchWrap());

        Slider slider = new Slider(this);
        slider.setValueFrom(0f);
        slider.setValueTo(100f);
        slider.setStepSize(1f);
        slider.setTickVisible(false);
        slider.setValue(Math.max(0, Math.min(100, initialValue)));
        slider.setContentDescription(label);
        slider.setLabelFormatter(v -> getString(R.string.ig_glass_percent, Math.round(v)));
        slider.addOnChangeListener((s, value, fromUser) -> {
            int iv = Math.round(value);
            row.end(getString(R.string.ig_glass_percent, iv));
            if (fromUser) onValue.accept(iv);
        });
        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(@NonNull Slider s) {}
            @Override public void onStopTrackingTouch(@NonNull Slider s) { flushNow(); }
        });

        LinearLayout.LayoutParams slp = Ui.matchWrap();
        slp.setMarginStart(Ui.dp(this, 10));
        slp.setMarginEnd(Ui.dp(this, 10));
        box.addView(slider, slp);
        return box;
    }

    private GlassConfig.Params activeParams() {
        return activeScope == null ? snapshot.global : snapshot.overrideFor(activeScope).params;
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

    private void setFeatureSwitch(String key, boolean on) {
        CompanionPrefs.setFeature(this, key, on);
    }

    private void resetAllToDefaults() {
        GlassConfig.Snapshot def = GlassConfig.defaults(true);
        activeScope = null;
        previewSurface = GlassConfig.Surface.NAV_BAR;
        preview.setSurface(previewSurface);
        updateSnapshot(def, true);
        rebuildScopeStrip();
        updatePreviewMeta();
        rebuildControls();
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
}
