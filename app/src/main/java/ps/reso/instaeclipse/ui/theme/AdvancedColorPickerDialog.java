package ps.reso.instaeclipse.ui.theme;

import android.app.Dialog;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.fragment.app.DialogFragment;

import com.google.android.material.slider.Slider;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;

/** Full color editor: HSV picker, per-channel RGBA M3 sliders, and a hex text field, all kept in sync. */
public class AdvancedColorPickerDialog extends DialogFragment {

    private static final String ARG_TITLE = "title";
    private static final String ARG_COLOR = "color";
    private static final String STATE_COLOR = "picked_color";
    private static final String STATE_HEX = "picked_hex";

    public interface Listener {
        void onColorPicked(int color);
    }

    private AdvancedColorPickerView pickerView;
    private View previewSwatch;
    private EditText hexInput;
    private Slider alphaBar;
    private Slider redBar;
    private Slider greenBar;
    private Slider blueBar;
    private TextView rgbLabel;
    private TextView alphaLabel;
    private TextView hexError;
    private android.widget.Button applyButton;
    private boolean updating;

    public static AdvancedColorPickerDialog newInstance(String title, int color) {
        AdvancedColorPickerDialog dialog = new AdvancedColorPickerDialog();
        Bundle args = new Bundle();
        args.putString(ARG_TITLE, title);
        args.putInt(ARG_COLOR, color);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        View view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_advanced_color_picker, (ViewGroup) null);
        int initialColor = savedInstanceState != null
                ? savedInstanceState.getInt(STATE_COLOR, requireArguments().getInt(ARG_COLOR, Color.WHITE))
                : requireArguments().getInt(ARG_COLOR, Color.WHITE);
        String title = requireArguments().getString(ARG_TITLE, getString(R.string.theme_pick_color));

        pickerView = view.findViewById(R.id.color_picker_view);
        previewSwatch = view.findViewById(R.id.color_preview_swatch);
        hexInput = view.findViewById(R.id.color_hex_input);
        alphaBar = view.findViewById(R.id.color_alpha_bar);
        redBar = view.findViewById(R.id.color_red_bar);
        greenBar = view.findViewById(R.id.color_green_bar);
        blueBar = view.findViewById(R.id.color_blue_bar);
        rgbLabel = view.findViewById(R.id.color_rgb_label);
        alphaLabel = view.findViewById(R.id.color_alpha_label);
        hexError = view.findViewById(R.id.color_hex_error);

        hexInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(9)});
        pickerView.setColor(initialColor);
        syncUiFromColor(initialColor, true);
        pickerView.setOnColorChangedListener(color -> syncUiFromColor(color, true));
        hexInput.addTextChangedListener(hexWatcher());
        bindAlphaBar();
        bindRgbBar(redBar, 0);
        bindRgbBar(greenBar, 1);
        bindRgbBar(blueBar, 2);

        if (savedInstanceState != null) {
            String savedHex = savedInstanceState.getString(STATE_HEX);
            if (savedHex != null) hexInput.setText(savedHex);
        }

        androidx.appcompat.app.AlertDialog dialog = GlassDialogs.builder(requireContext())
                .setTitle(title)
                .setView(view)
                .setPositiveButton(R.string.theme_apply_color, (d, w) -> {
                    Listener l = getListener();
                    if (l != null) l.onColorPicked(pickerView.getColor());
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            applyButton = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            updateHexValidity(hexInput.getText());
        });
        return dialog;
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pickerView != null) outState.putInt(STATE_COLOR, pickerView.getColor());
        if (hexInput != null) outState.putString(STATE_HEX, hexInput.getText().toString());
    }

    private void updateHexValidity(CharSequence text) {
        boolean valid = parseHex(text) != null;
        if (hexError != null) hexError.setVisibility(valid ? View.GONE : View.VISIBLE);
        if (applyButton != null) applyButton.setEnabled(valid);
    }

    private static Integer parseHex(CharSequence text) {
        if (text == null) return null;
        String raw = text.toString().trim();
        if (raw.startsWith("#")) raw = raw.substring(1);
        if (raw.length() != 6 && raw.length() != 8) return null;
        try {
            return raw.length() == 8 ? (int) Long.parseLong(raw, 16) : Color.parseColor("#FF" + raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void bindAlphaBar() {
        alphaBar.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser || updating) return;
            updating = true;
            pickerView.setAlphaChannel(Math.round(value));
            syncUiFromColor(pickerView.getColor(), true);
            updating = false;
        });
    }

    private void bindRgbBar(Slider bar, int channel) {
        bar.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser || updating) return;
            int color = pickerView.getColor();
            int a = Color.alpha(color);
            int r = Color.red(color);
            int g = Color.green(color);
            int b = Color.blue(color);
            int v = Math.round(value);
            if (channel == 0) r = v;
            else if (channel == 1) g = v;
            else b = v;
            int next = Color.argb(a, r, g, b);
            updating = true;
            pickerView.setColor(next);
            syncUiFromColor(next, true);
            updating = false;
        });
    }

    private TextWatcher hexWatcher() {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                Integer color = parseHex(s);
                if (color == null) {
                    updateHexValidity(s);
                    return;
                }
                updating = true;
                pickerView.setColor(color);
                syncUiFromColor(color, false);
                updating = false;
                updateHexValidity(s);
            }
        };
    }

    private void syncUiFromColor(int color, boolean syncHex) {
        if (previewSwatch != null) {
            android.graphics.drawable.GradientDrawable sw = new android.graphics.drawable.GradientDrawable();
            sw.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            sw.setColor(color);
            sw.setStroke(Math.max(1, Math.round(getResources().getDisplayMetrics().density)),
                    Appearance.color(requireContext(), R.attr.ieSeparator));
            previewSwatch.setBackground(sw);
        }
        if (rgbLabel != null) {
            rgbLabel.setText(getString(R.string.theme_rgba_format, Color.red(color), Color.green(color), Color.blue(color), Color.alpha(color)));
        }
        if (alphaLabel != null) {
            alphaLabel.setText(getString(R.string.theme_alpha_format, Math.round((Color.alpha(color) / 255.0f) * 100.0f)));
        }
        if (alphaBar != null) alphaBar.setValue(Color.alpha(color));
        if (redBar != null) redBar.setValue(Color.red(color));
        if (greenBar != null) greenBar.setValue(Color.green(color));
        if (blueBar != null) blueBar.setValue(Color.blue(color));
        if (hexInput != null && syncHex) {
            boolean wasUpdating = updating;
            updating = true;
            hexInput.setText(String.format(java.util.Locale.ROOT, "#%08X", color));
            hexInput.setSelection(hexInput.getText().length());
            updating = wasUpdating;
            updateHexValidity(hexInput.getText());
        }
    }

    private Listener getListener() {
        if (getParentFragment() instanceof Listener) return (Listener) getParentFragment();
        if (requireActivity() instanceof Listener) return (Listener) requireActivity();
        return null;
    }
}
