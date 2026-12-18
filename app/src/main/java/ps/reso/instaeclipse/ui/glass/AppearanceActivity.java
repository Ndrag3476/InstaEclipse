package ps.reso.instaeclipse.ui.glass;

import android.os.Build;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.slider.Slider;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;

/** Theme, colours and text size of this app. The tabs behind it pick the changes up on return. */
public final class AppearanceActivity extends SubScreenActivity {

    @NonNull @Override protected CharSequence title() { return getString(R.string.look_title); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        RowGroup theme = Ui.section(screen, getString(R.string.look_theme));
        choice(theme, R.string.look_system, Appearance.ThemeMode.SYSTEM);
        choice(theme, R.string.look_light, Appearance.ThemeMode.LIGHT);
        choice(theme, R.string.look_dark, Appearance.ThemeMode.DARK);

        RowGroup colours = Ui.section(screen, getString(R.string.look_colours));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            colours.addView(new Row(this).title(R.string.look_wallpaper)
                    .toggle(Appearance.dynamicColor(this), on -> {
                        Appearance.setDynamicColor(this, on);
                        recreate();
                    }));
        }
        colours.addView(new Row(this).title(R.string.look_black).support(R.string.look_black_sub)
                .toggle(Appearance.amoled(this), on -> {
                    Appearance.setAmoled(this, on);
                    recreate();
                }));

        RowGroup display = Ui.section(screen, getString(R.string.look_screen));
        display.addView(textSize());
        display.addView(new Row(this).title(R.string.look_motion)
                .toggle(Appearance.screenAnimations(this), on -> Appearance.setScreenAnimations(this, on)));
        display.addView(new Row(this).title(R.string.look_status_bar)
                .toggle(Appearance.hideStatusBar(this), on -> {
                    Appearance.setHideStatusBar(this, on);
                    Appearance.applyStatusBarVisibility(this);
                }));
    }

    private void choice(RowGroup group, int label, Appearance.ThemeMode mode) {
        boolean chosen = Appearance.themeMode(this) == mode;
        Row row = new Row(this).title(label).tap(() -> {
            if (Appearance.themeMode(this) == mode) return;
            Appearance.setThemeMode(this, mode);
            Appearance.applyNightMode(this);
            recreate();
        });
        row.setSelected(chosen);
        if (chosen) {
            ImageView check = new ImageView(this);
            check.setImageResource(R.drawable.m3_check);
            check.setImageTintList(android.content.res.ColorStateList.valueOf(
                    Appearance.color(this, androidx.appcompat.R.attr.colorPrimary)));
            row.addView(check, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        }
        group.addView(row);
    }

    private LinearLayout textSize() {
        int now = Appearance.interfaceSize(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Ui.dp(this, 4));
        Row row = new Row(this).title(R.string.look_text_size).end(getString(R.string.look_text_size_value, now));
        box.addView(row, Ui.matchWrap());
        Slider slider = new Slider(this);
        slider.setValueFrom(85);
        slider.setValueTo(115);
        slider.setStepSize(5);
        slider.setValue(Math.round(Math.max(85, Math.min(115, now)) / 5f) * 5);
        slider.setContentDescription(getString(R.string.look_text_size));
        slider.setLabelFormatter(v -> getString(R.string.look_text_size_value, Math.round(v)));
        slider.addOnChangeListener((s, v, user) ->
                row.end(getString(R.string.look_text_size_value, Math.round(v))));
        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(@NonNull Slider s) { }

            @Override public void onStopTrackingTouch(@NonNull Slider s) {
                int size = Math.round(s.getValue());
                if (size == Appearance.interfaceSize(AppearanceActivity.this)) return;
                Appearance.setInterfaceSize(AppearanceActivity.this, size);
                recreate();
            }
        });
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        box.addView(slider, lp);
        return box;
    }
}
