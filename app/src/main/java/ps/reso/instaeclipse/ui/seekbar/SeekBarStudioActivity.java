package ps.reso.instaeclipse.ui.seekbar;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;

/** Pick the Reels seek bar design: every design plays live in its own card. */
public final class SeekBarStudioActivity extends SubScreenActivity {

    public static final String PREF = "reelSeekBarStyle";

    private int selected;

    @NonNull @Override
    protected CharSequence title() {
        return getString(R.string.sb_title);
    }

    @Nullable @Override
    protected CharSequence note() {
        return getString(R.string.sb_hint);
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        selected = CompanionPrefs.get(this).getInt(PREF, 0);
        for (int i = 0; i <= SeekBarArt.COUNT; i++) screen.addView(card(i), cardParams());
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(this, 12);
        return lp;
    }

    private View card(int style) {
        boolean on = style == selected;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 20));
        bg.setColor(Ui.rowColor(this));
        if (on) bg.setStroke(Ui.dp(this, 2), Appearance.color(this, androidx.appcompat.R.attr.colorPrimary));
        card.setBackground(bg);
        card.setClipToOutline(true);
        card.setClickable(true);
        card.setOnClickListener(v -> choose(style));
        int pad = Ui.dp(this, 14);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(pad, pad, pad, Ui.dp(this, 8));
        TextView name = Ui.text(this, R.style.TextAppearance_IE_M3_AppName, getString(SeekBarArt.NAMES[style]));
        name.setTextSize(17);
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (on) {
            TextView tag = Ui.text(this, R.style.TextAppearance_IE_M3_Note, "✓ " + getString(R.string.sb_selected));
            tag.setTextColor(Appearance.color(this, androidx.appcompat.R.attr.colorPrimary));
            head.addView(tag);
        }
        card.addView(head, Ui.matchWrap());

        if (style > 0) {
            View preview = new SeekBarPreviewView(this, style);
            GradientDrawable stage = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF1B1730, 0xFF0C0C14});
            stage.setCornerRadius(Ui.dp(this, 14));
            preview.setBackground(stage);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 88));
            plp.setMargins(pad, 0, pad, 0);
            card.addView(preview, plp);
            // a tap picks the design, a drag only plays with the preview
            preview.setOnClickListener(v -> choose(style));
        }
        TextView desc = Ui.text(this, R.style.TextAppearance_IE_M3_Note, getString(SeekBarArt.DESCS[style]));
        desc.setTextColor(Appearance.color(this, com.google.android.material.R.attr.colorOnSurfaceVariant));
        desc.setPadding(pad, Ui.dp(this, 8), pad, pad);
        card.addView(desc, Ui.matchWrap());
        return card;
    }

    private void choose(int style) {
        if (style == selected) return;
        selected = style;
        SharedPreferences prefs = CompanionPrefs.get(this);
        prefs.edit().putInt(PREF, style).commit();
        CompanionPrefs.makeReadable(this);
        CommonUtils.broadcastToInstagram(this, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_INT")
                .putExtra("key", PREF).putExtra("value", style));
        // A design is drawn on Instagram's own bar, so make sure the bar is there.
        if (style > 0 && !prefs.getBoolean("forceReelScrubber", false)) CompanionPrefs.setFeature(this, "forceReelScrubber", true);
        rebuild();
    }
}
