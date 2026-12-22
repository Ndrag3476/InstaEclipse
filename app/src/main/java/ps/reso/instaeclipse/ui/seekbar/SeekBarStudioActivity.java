package ps.reso.instaeclipse.ui.seekbar;

import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;

/**
 * Characters: one seek bar design for every place at once (Reels, feed videos), one row per
 * design and the open row plays it live. Each place can keep its own design instead.
 */
public final class SeekBarStudioActivity extends SubScreenActivity {

    public static final String PREF = "reelSeekBarStyle";

    private static final String TINT = "reelSeekBarTint";
    /** Per place: its own design, or -1 for the Characters one. */
    private static final String[] PLACES = {"seekBarReels", "seekBarFeed", "seekBarRefresh", "seekBarLike", "seekBarStory", "seekBarChat", "seekBarRing", "seekBarVoice"};
    private static final int[] PLACE_NAMES = {R.string.sb_place_reels, R.string.sb_place_feed, R.string.sb_place_refresh, R.string.sb_place_like, R.string.sb_place_story, R.string.sb_place_chat, R.string.sb_place_ring, R.string.sb_place_voice};
    private final Row[] placeRows = new Row[PLACES.length];
    /** The double-tap like's place, and the switch that hands the like to Characters. */
    private static final int LIKE = 3;
    private static final String FOLLOWS = "likeFollowsCharacters";
    private static final String STATE_OPEN = "open";

    private int selected;
    /** The one design whose preview is open; -1 when all are closed. */
    private int open = -1;
    private RowGroup group;
    @Nullable private SeekBarPreviewView playing;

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
        CustomCharacter.stamp(CompanionPrefs.get(this).getInt(CustomCharacter.PREF, 0));
        if (state != null) open = state.getInt(STATE_OPEN, -1);
        else if (group == null && selected > 0) open = selected;
        Row tint = new Row(this).title(R.string.sb_tint).support(R.string.sb_tint_desc)
                .toggle(CompanionPrefs.get(this).getBoolean(TINT, false), on -> {
                    CompanionPrefs.setFeature(this, TINT, on);
                    if (playing != null) playing.tinted(on);
                });
        if (Build.VERSION.SDK_INT < 33) tint.unsupported(R.string.sb_needs_13);
        Ui.section(screen, null).addView(tint);
        RowGroup places = Ui.section(screen, getString(R.string.sb_places));
        for (int i = 0; i < PLACES.length; i++) {
            final int place = i;
            if (i == LIKE) {
                // One switch decides whose double-tap like plays: ours, or Instagram's own animations.
                places.addView(new Row(this).title(R.string.sb_like_follows).support(R.string.sb_like_follows_desc)
                        .toggle(CompanionPrefs.get(this).getBoolean(FOLLOWS, true), on -> {
                            CompanionPrefs.setFeature(this, FOLLOWS, on);
                            showPlaces();
                        }));
            }
            placeRows[i] = new Row(this).title(PLACE_NAMES[i]).opens(() -> choosePlace(place));
            places.addView(placeRows[i]);
        }
        showPlaces();
        group = Ui.section(screen, null);
        for (int i = 0; i <= SeekBarArt.COUNT; i++) {
            View item = item(i);
            if (!SeekBarArt.available(i)) item.setVisibility(View.GONE);   // drawn on the GPU, this Android is too old
            group.addView(item);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(STATE_OPEN, open);
    }

    /** A row with the name; tapping it opens its live preview below and closes the one before. */
    private View item(int style) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setLayoutParams(Ui.matchWrap());
        fill(item, style);
        return item;
    }

    private void fill(LinearLayout item, int style) {
        item.removeAllViews();
        boolean on = style == selected, opened = style == open;
        int side = Ui.dp(this, 16), primary = Appearance.color(this, androidx.appcompat.R.attr.colorPrimary),
                quiet = Appearance.color(this, com.google.android.material.R.attr.colorOnSurfaceVariant);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Ui.dp(this, 56));
        head.setPaddingRelative(side, 0, side, 0);
        TextView name = Ui.text(this, R.style.TextAppearance_IE_M3_Row, getString(SeekBarArt.NAMES[style]));
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (on) head.addView(icon(R.drawable.ic_ui_check, primary));
        head.addView(icon(opened ? R.drawable.ic_ui_expand_less : R.drawable.ic_ui_expand_more, quiet));
        head.setContentDescription(getString(SeekBarArt.NAMES[style]) + (on ? ", " + getString(R.string.sb_selected) : ""));
        head.setBackground(new RippleDrawable(ColorStateList.valueOf(Ui.ripple(this)), null, new ColorDrawable(Color.WHITE)));
        head.setOnClickListener(v -> toggle(style));
        item.addView(head, Ui.matchWrap());
        if (!opened) return;

        if (style > 0) {
            SeekBarPreviewView preview = playing = new SeekBarPreviewView(this, style);
            preview.tinted(CompanionPrefs.get(this).getBoolean(TINT, false));
            GradientDrawable stage = new GradientDrawable();      // a plain dark stage, like a dim reel
            stage.setColor(0xFF23262B);
            stage.setCornerRadius(Ui.dp(this, 16));
            preview.setBackground(stage);
            preview.setClipToOutline(true);
            preview.setContentDescription(getString(SeekBarArt.DESCS[style]));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 132));
            plp.setMargins(side, 0, side, 0);
            item.addView(preview, plp);
        }
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPaddingRelative(side, Ui.dp(this, style > 0 ? 10 : 0), side, Ui.dp(this, 12));
        TextView desc = Ui.text(this, R.style.TextAppearance_IE_M3_Support, getString(SeekBarArt.DESCS[style]));
        desc.setTextColor(quiet);
        foot.addView(desc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean mine = style == CustomCharacter.STYLE, has = mine && CustomCharacter.has(this);
        if (mine) {
            View pick = Ui.button(this, getString(has ? R.string.sb_pic_change : R.string.sb_pic_pick), !has || on, this::pickPicture);
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            klp.setMarginStart(Ui.dp(this, 12));
            foot.addView(pick, klp);
        }
        if (!on && (!mine || has)) {
            View use = Ui.button(this, getString(R.string.patch_use), true, () -> choose(style));
            LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ulp.setMarginStart(Ui.dp(this, 12));
            foot.addView(use, ulp);
        }
        item.addView(foot, Ui.matchWrap());
    }

    private ImageView icon(int res, int tint) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(tint));
        int size = Ui.dp(this, 24);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.setMarginStart(Ui.dp(this, 8));
        v.setLayoutParams(lp);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    private void toggle(int style) {
        int before = open;
        open = style == open ? -1 : style;
        refresh(before, style);
        if (open < 0) return;
        View item = group.getChildAt(style);                       // keep the whole preview in view
        item.postDelayed(() -> item.requestRectangleOnScreen(new Rect(0, 0, item.getWidth(), item.getHeight())), 240);
    }

    /** Redraws only the rows that changed, the rest slides. */
    private void refresh(int a, int b) {
        View root = group.getRootView();
        if (root instanceof ViewGroup scene && ValueAnimator.areAnimatorsEnabled()) {
            TransitionManager.beginDelayedTransition(scene, new AutoTransition().setOrdering(TransitionSet.ORDERING_TOGETHER)
                    .setDuration(220).setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)));
        }
        if (a >= 0) fill((LinearLayout) group.getChildAt(a), a);
        if (b >= 0 && b != a) fill((LinearLayout) group.getChildAt(b), b);
    }

    private void showPlaces() {
        SharedPreferences prefs = CompanionPrefs.get(this);
        for (int i = 0; i < PLACES.length; i++) {
            int v = prefs.getInt(PLACES[i], -1);
            CharSequence now = v < 0 || v > SeekBarArt.COUNT || i == LIKE && v == 0
                    ? getString(R.string.sb_place_same) : getString(SeekBarArt.NAMES[v]);
            // The feed design is drawn on our own feed seek bar, which is a switch of its own.
            boolean off = i == 1 && !prefs.getBoolean("feedVideoSeekBar", false);
            placeRows[i].support(off ? now + "\n" + getString(R.string.sb_place_feed_off) : now);
        }
        placeRows[LIKE].setVisibility(prefs.getBoolean(FOLLOWS, true) ? View.VISIBLE : View.GONE);
    }

    private void choosePlace(int place) {
        java.util.List<Integer> values = new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        values.add(-1);
        labels.add(getString(R.string.sb_place_same));
        for (int i = 0; i <= SeekBarArt.COUNT; i++) {
            if (!SeekBarArt.available(i) || place == LIKE && i == 0) continue;   // Instagram's like is the switch's off
            values.add(i);
            labels.add(getString(SeekBarArt.NAMES[i]));
        }
        int now = CompanionPrefs.get(this).getInt(PLACES[place], -1);
        GlassDialogs.builder(this).setTitle(PLACE_NAMES[place])
                .setSingleChoiceItems(labels.toArray(new String[0]), Math.max(0, values.indexOf(now)), (d, w) -> {
                    d.dismiss();
                    int v = values.get(w);
                    savePlace(PLACES[place], v);
                    if (place == 0 && v > 0) needReelBar();
                    showPlaces();
                }).show();
    }

    private void savePlace(String key, int value) {
        CompanionPrefs.get(this).edit().putInt(key, value).commit();
        CompanionPrefs.makeReadable(this);
        CommonUtils.broadcastToInstagram(this, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_INT")
                .putExtra("key", key).putExtra("value", value));
    }

    /** A design is drawn on Instagram's own Reels bar, so make sure the bar is there. */
    private void needReelBar() {
        if (!CompanionPrefs.get(this).getBoolean("forceReelScrubber", false)) CompanionPrefs.setFeature(this, "forceReelScrubber", true);
    }

    private static final int PICK_PICTURE = 7301;

    /** Opens the gallery for "Your picture"; no permission needed, the picker hands us the one file. */
    private void pickPicture() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), PICK_PICTURE);
        } catch (android.content.ActivityNotFoundException e) {
            Ui.toast(this, R.string.sb_pic_failed);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, @Nullable Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_PICTURE || result != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        new Thread(() -> {
            int error = CustomCharacter.save(getApplicationContext(), uri);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (error != 0) {
                    Ui.toast(this, error);
                    return;
                }
                int stamp = (int) (System.currentTimeMillis() / 1000L);
                CustomCharacter.stamp(stamp);
                savePlace(CustomCharacter.PREF, stamp);
                if (selected != CustomCharacter.STYLE) choose(CustomCharacter.STYLE);
                else refresh(selected, -1);
            });
        }, "IE-character-save").start();
    }

    private void choose(int style) {
        if (style == selected) return;
        int before = selected;
        selected = style;
        savePlace(PREF, style);
        if (style > 0 && CompanionPrefs.get(this).getInt(PLACES[0], -1) < 0) needReelBar();
        refresh(before, style);
    }
}
