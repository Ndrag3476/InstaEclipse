package ps.reso.instaeclipse.ui.theme;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.ui.theme.IgThemePalette;
import ps.reso.instaeclipse.mods.ui.theme.ThemePreset;
import ps.reso.instaeclipse.mods.ui.theme.ThemePresets;
import ps.reso.instaeclipse.mods.ui.theme.ThemeSettingsHelper;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;

public class ThemeCustomizerActivity extends SubScreenActivity implements AdvancedColorPickerDialog.Listener {

    private static final String CACHE_NAME = "instaeclipse_cache";
    private static final String KEY_ENABLED = "customThemeEnabled";
    private static final String KEY_PRESET_ID = "themePresetId";
    private static final String KEY_PALETTE_JSON = "themePaletteJson";
    private static final String KEY_LIGHT_PRESET_ID = "themeLightPresetId";

    private static final int[] SLOT_LABELS = {
            R.string.theme_slot_background, R.string.theme_slot_surface, R.string.theme_slot_primary_text,
            R.string.theme_slot_secondary_text, R.string.theme_slot_accent, R.string.theme_slot_button,
            R.string.theme_slot_icon, R.string.theme_slot_glyph, R.string.theme_slot_divider,
            R.string.theme_slot_border, R.string.theme_slot_status_bar, R.string.theme_slot_navigation,
            R.string.theme_slot_link, R.string.theme_slot_error, R.string.theme_slot_destructive
    };
    private static final String STATE_PRESETS_EXPANDED = "presets_expanded";
    private static final String STATE_CUSTOM_EXPANDED = "custom_expanded";
    private static final String STATE_PENDING_SLOT = "pending_slot";

    private Row enableRow;
    private View presetsContent;
    private View customContent;
    private PresetAdapter presetAdapter;
    private final List<SlotHolder> slotHolders = new ArrayList<>();
    private IgThemePalette workingPalette;
    private String pendingSlotKey;
    private boolean customMode;
    private boolean presetsExpanded = true;
    private boolean customExpanded = true;
    private int selectedPresetId = 1;
    private boolean lightMode;

    private boolean isLightGallery() {
        return (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    @NonNull @Override
    protected CharSequence title() {
        return getString(R.string.theme_title);
    }

    @Nullable @Override
    protected CharSequence note() {
        lightMode = isLightGallery();
        return getString(lightMode ? R.string.theme_set_light : R.string.theme_set_dark);
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle savedInstanceState) {
        screen.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        screen.setFocusableInTouchMode(true);
        lightMode = isLightGallery();
        if (savedInstanceState != null) {
            presetsExpanded = savedInstanceState.getBoolean(STATE_PRESETS_EXPANDED, true);
            customExpanded = savedInstanceState.getBoolean(STATE_CUSTOM_EXPANDED, true);
            pendingSlotKey = savedInstanceState.getString(STATE_PENDING_SLOT);
        }
        reloadPaletteState();
        boolean enabled = cache().getBoolean(KEY_ENABLED, false);

        // Master enable switch in a 1.0 RowGroup
        RowGroup enableGroup = Ui.section(screen, null);
        enableRow = new Row(this)
                .title(R.string.theme_enable)
                .toggle(enabled, on -> persist());
        enableGroup.addView(enableRow, Ui.matchWrap());

        // Presets collapsible section
        LinearLayout presetsBox = new LinearLayout(this);
        presetsBox.setOrientation(LinearLayout.VERTICAL);
        presetsContent = presetsBox;
        RecyclerView presetList = new RecyclerView(this);
        presetList.setFocusable(false);
        presetList.setNestedScrollingEnabled(false);
        presetList.setClipToPadding(false);
        LinearLayout.LayoutParams gridLp = Ui.matchWrap();
        int neg = -Ui.dp(this, 6);
        gridLp.setMarginStart(neg);
        gridLp.setMarginEnd(neg);
        List<ThemePreset> modePresets = CuratedPresets.forMode(lightMode, selectedPresetId);
        presetAdapter = new PresetAdapter(modePresets);
        presetList.setLayoutManager(new GridLayoutManager(this, 2));
        presetList.setAdapter(presetAdapter);
        presetsBox.addView(presetList, gridLp);

        View presetsHeader = collapsibleHeader(getString(R.string.theme_section_presets), presetsBox, presetsExpanded, true);
        LinearLayout.LayoutParams phLp = Ui.matchWrap();
        phLp.topMargin = Ui.dp(this, 16);
        screen.addView(presetsHeader, phLp);
        screen.addView(presetsBox, Ui.matchWrap());

        // Custom colors section (dark theme only)
        slotHolders.clear();
        if (!lightMode) {
            LinearLayout customBox = new LinearLayout(this);
            customBox.setOrientation(LinearLayout.VERTICAL);
            customContent = customBox;

            RowGroup slotsGroup = Ui.group(this);
            for (int i = 0; i < IgThemePalette.SLOT_KEYS.length; i++) {
                final int pos = i;
                final String key = IgThemePalette.SLOT_KEYS[i];
                LinearLayout slotRow = new LinearLayout(this);
                slotRow.setOrientation(LinearLayout.HORIZONTAL);
                slotRow.setGravity(Gravity.CENTER_VERTICAL);
                slotRow.setMinimumHeight(Ui.dp(this, 56));
                slotRow.setPaddingRelative(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));

                View swatch = new View(this);
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28));
                swLp.setMarginEnd(Ui.dp(this, 14));
                slotRow.addView(swatch, swLp);

                TextView label = Ui.text(this, R.style.TextAppearance_IE_M3_Row, slotLabel(i));
                slotRow.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView hex = Ui.text(this, R.style.TextAppearance_IE_M3_Support, "");
                hex.setTypeface(android.graphics.Typeface.MONOSPACE);
                hex.setTextDirection(View.TEXT_DIRECTION_LTR);
                LinearLayout.LayoutParams hexLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hexLp.setMarginStart(Ui.dp(this, 12));
                slotRow.addView(hex, hexLp);

                slotRow.setOnClickListener(v -> {
                    if (!customMode && selectedPresetId > 0) {
                        workingPalette = ThemePresets.getById(selectedPresetId).palette.copy();
                    }
                    openPicker(key, activePalette().get(key), slotLabel(pos));
                });
                slotsGroup.addView(slotRow, Ui.matchWrap());
                slotHolders.add(new SlotHolder(key, swatch, hex));
            }
            customBox.addView(slotsGroup, Ui.matchWrap());

            MaterialButton resetButton = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonTonalStyle);
            resetButton.setText(R.string.theme_reset_custom);
            resetButton.setIconResource(R.drawable.m3_restart);
            resetButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
            resetButton.setMinHeight(Ui.dp(this, 52));
            resetButton.setCornerRadius(Ui.dp(this, 26));
            resetButton.setOnClickListener(v ->
                    GlassDialogs.builder(this)
                            .setTitle(R.string.theme_reset_custom)
                            .setMessage(R.string.theme_reset_confirm)
                            .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                                workingPalette = ThemePresets.getById(1).palette.copy();
                                customMode = true;
                                selectedPresetId = 0;
                                presetAdapter.notifyDataSetChanged();
                                refreshSlots();
                                persist();
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show());
            LinearLayout.LayoutParams rlp = Ui.matchWrap();
            rlp.topMargin = Ui.dp(this, 16);
            customBox.addView(resetButton, rlp);

            View customHeader = collapsibleHeader(getString(R.string.theme_section_custom), customBox, customExpanded, false);
            LinearLayout.LayoutParams chLp = Ui.matchWrap();
            chLp.topMargin = Ui.dp(this, 16);
            screen.addView(customHeader, chLp);
            screen.addView(customBox, Ui.matchWrap());
            refreshSlots();
        }
    }

    private View collapsibleHeader(CharSequence labelText, View content, boolean initialExpanded, boolean isPresets) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(Ui.dp(this, 48));
        header.setPaddingRelative(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        header.setClickable(true);
        header.setFocusable(true);

        TextView title = Ui.text(this, R.style.TextAppearance_IE_M3_Section, labelText);
        ViewCompat.setAccessibilityHeading(title, true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_ui_expand_more);
        chevron.setImageTintList(ColorStateList.valueOf(
                Appearance.color(this, androidx.appcompat.R.attr.colorPrimary)));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(chevron, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));

        setSectionExpanded(header, content, chevron, initialExpanded);
        header.setOnClickListener(v -> {
            if (isPresets) {
                presetsExpanded = !presetsExpanded;
                setSectionExpanded(header, content, chevron, presetsExpanded);
            } else {
                customExpanded = !customExpanded;
                setSectionExpanded(header, content, chevron, customExpanded);
            }
        });
        return header;
    }

    private void setSectionExpanded(View header, View content, ImageView chevron, boolean expanded) {
        content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        chevron.setRotation(expanded ? 180f : 0f);
        header.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                AccessibilityNodeInfoCompat.wrap(info).setStateDescription(
                        getString(expanded ? R.string.theme_section_expanded : R.string.theme_section_collapsed));
            }
        });
    }

    private void refreshSlots() {
        IgThemePalette palette = activePalette();
        int outline = Appearance.color(this, R.attr.ieSeparator);
        for (SlotHolder h : slotHolders) {
            int color = palette.get(h.key);
            h.hex.setText(formatColorHex(color));
            GradientDrawable sw = new GradientDrawable();
            sw.setCornerRadius(Ui.dp(this, 10));
            sw.setColor(color);
            sw.setStroke(Math.max(1, Ui.dp(this, 1)), outline);
            h.swatch.setBackground(sw);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        reloadPaletteState();
        if (presetAdapter != null) presetAdapter.notifyDataSetChanged();
        refreshSlots();
    }

    private SharedPreferences cache() {
        return ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(this);
    }

    private void reloadPaletteState() {
        if (lightMode) {
            selectedPresetId = cache().getInt(KEY_LIGHT_PRESET_ID, -1);
            customMode = false;
            int shown = selectedPresetId > 0 ? selectedPresetId : firstLightPresetId();
            workingPalette = ThemePresets.getById(shown).palette.copy();
            return;
        }
        selectedPresetId = cache().getInt(KEY_PRESET_ID, 1);
        String paletteJson = cache().getString(KEY_PALETTE_JSON, "");
        customMode = ThemeSettingsHelper.isCustomMode(selectedPresetId);
        workingPalette = ThemeSettingsHelper.resolveEffectivePalette(selectedPresetId, paletteJson);
    }

    private static int firstLightPresetId() {
        List<ThemePreset> curated = CuratedPresets.forMode(true, 0);
        if (!curated.isEmpty()) return curated.get(0).id;
        for (ThemePreset p : ThemePresets.all()) if (ThemePresets.isLightPreset(p.id)) return p.id;
        return 1;
    }

    private IgThemePalette activePalette() {
        if (!customMode && selectedPresetId > 0) return ThemePresets.getById(selectedPresetId).palette;
        return workingPalette;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_PRESETS_EXPANDED, presetsExpanded);
        outState.putBoolean(STATE_CUSTOM_EXPANDED, customExpanded);
        outState.putString(STATE_PENDING_SLOT, pendingSlotKey);
    }

    private void outlineSwatches(ViewGroup container) {
        int outline = Appearance.color(this, R.attr.ieSeparator);
        for (int i = 0; i < container.getChildCount(); i++) {
            if (container.getChildAt(i).getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) container.getChildAt(i).getBackground()).setStroke(Math.max(1, Ui.dp(this, 1)), outline);
            }
        }
    }

    private static String formatColorHex(int color) {
        if (Color.alpha(color) == 255) return String.format(java.util.Locale.ROOT, "#%06X", 0xFFFFFF & color);
        return String.format(java.util.Locale.ROOT, "#%08X", color);
    }

    private void persist() {
        boolean enabled = enableRow != null && enableRow.isChecked();
        if (lightMode) {
            persistLight(enabled);
            return;
        }
        int presetId = customMode ? 0 : selectedPresetId;
        String paletteJson = workingPalette.copy().toJson();

        SharedPreferences.Editor editor = cache().edit();
        editor.putBoolean(KEY_ENABLED, enabled);
        editor.putInt(KEY_PRESET_ID, presetId);
        editor.putString(KEY_PALETTE_JSON, paletteJson);
        editor.commit();
        makeCacheWorldReadable();

        Intent enabledIntent = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF");
        enabledIntent.putExtra("key", KEY_ENABLED);
        enabledIntent.putExtra("value", enabled);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(this, enabledIntent);

        Intent presetIntent = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_INT");
        presetIntent.putExtra("key", KEY_PRESET_ID);
        presetIntent.putExtra("value", presetId);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(this, presetIntent);

        Intent paletteIntent = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
        paletteIntent.putExtra("key", KEY_PALETTE_JSON);
        paletteIntent.putExtra("value", paletteJson);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(this, paletteIntent);

        showRestartCard();
    }

    private void persistLight(boolean enabled) {
        SharedPreferences.Editor editor = cache().edit();
        editor.putBoolean(KEY_ENABLED, enabled);
        if (selectedPresetId > 0) editor.putInt(KEY_LIGHT_PRESET_ID, selectedPresetId);
        editor.commit();
        makeCacheWorldReadable();

        Intent enabledIntent = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF");
        enabledIntent.putExtra("key", KEY_ENABLED);
        enabledIntent.putExtra("value", enabled);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(this, enabledIntent);

        if (selectedPresetId > 0) {
            Intent presetIntent = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_INT");
            presetIntent.putExtra("key", KEY_LIGHT_PRESET_ID);
            presetIntent.putExtra("value", selectedPresetId);
            ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(this, presetIntent);
        }
        showRestartCard();
    }

    private void showRestartCard() {
        String pkg = ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(this);
        ps.reso.instaeclipse.utils.toast.IeToast.hideAction(this);
        ps.reso.instaeclipse.utils.toast.IeToast.withAction(this,
                getString(R.string.theme_restart_prompt),
                getString(R.string.theme_restart_button),
                () -> ps.reso.instaeclipse.utils.ipc.HostCommands.restart(getApplicationContext(), pkg, false, null),
                null).show();
    }

    private void makeCacheWorldReadable() {
        try {
            File file = new File(getApplicationInfo().dataDir + "/shared_prefs/" + CACHE_NAME + ".xml");
            file.setReadable(true, false);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onColorPicked(int color) {
        if (pendingSlotKey == null) return;
        workingPalette.set(pendingSlotKey, color);
        customMode = true;
        selectedPresetId = 0;
        presetAdapter.notifyDataSetChanged();
        refreshSlots();
        pendingSlotKey = null;
        persist();
    }

    private void selectPreset(ThemePreset preset) {
        selectedPresetId = preset.id;
        customMode = false;
        workingPalette = preset.palette.copy();
        presetAdapter.notifyDataSetChanged();
        refreshSlots();
        persist();
    }

    private void openPicker(String slotKey, int color, String label) {
        pendingSlotKey = slotKey;
        AdvancedColorPickerDialog.newInstance(label, color).show(getSupportFragmentManager(), "colorPicker");
    }

    private String slotLabel(int position) {
        if (position < 0 || position >= SLOT_LABELS.length) return "";
        return getString(SLOT_LABELS[position]);
    }

    private void bindPreview(LinearLayout container, int[] colors) {
        IgThemePalette.bindCardPreview(this, container, colors);
        outlineSwatches(container);
    }

    private static final class SlotHolder {
        final String key;
        final View swatch;
        final TextView hex;
        SlotHolder(String key, View swatch, TextView hex) {
            this.key = key; this.swatch = swatch; this.hex = hex;
        }
    }

    private class PresetAdapter extends RecyclerView.Adapter<PresetAdapter.Holder> {
        private final List<ThemePreset> presets;

        PresetAdapter(List<ThemePreset> presets) {
            this.presets = presets;
        }

        @NonNull @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_theme_preset, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            ThemePreset preset = presets.get(position);
            holder.name.setText(ThemePresets.getDisplayName(holder.itemView.getContext(), preset.id));
            bindPreview(holder.preview, new int[]{preset.palette.background, preset.palette.accent});
            boolean selected = !customMode && preset.id == selectedPresetId;
            holder.card.setStrokeColor(MaterialColors.getColor(holder.card, androidx.appcompat.R.attr.colorPrimary));
            holder.card.setStrokeWidth(selected ? Ui.dp(ThemeCustomizerActivity.this, 2) : 0);
            holder.card.setSelected(selected);
            holder.card.setOnClickListener(v -> selectPreset(preset));
        }

        @Override
        public int getItemCount() {
            return presets.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final LinearLayout preview;
            final TextView name;

            Holder(View itemView) {
                super(itemView);
                card = itemView.findViewById(R.id.theme_preset_card);
                preview = itemView.findViewById(R.id.theme_preset_preview);
                name = itemView.findViewById(R.id.theme_preset_name);
            }
        }
    }
}
