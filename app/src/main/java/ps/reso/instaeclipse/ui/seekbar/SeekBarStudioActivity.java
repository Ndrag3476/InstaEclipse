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
 * Custom animations (Custom theme): the Characters that move across Instagram. One synced design
 * for every place, or (Sync off) each place with its own. Every place has a live preview drawn
 * with the same code Instagram's copy uses; only one preview plays at a time, all start closed.
 * Below, every design with its seek bar preview, to browse and pick the synced one.
 */
public final class SeekBarStudioActivity extends SubScreenActivity {

    public static final String PREF = "reelSeekBarStyle";
    public static final String SYNC = "syncCharacters";

    private static final String TINT = "reelSeekBarTint";
    /** Per place: its own design (used while Sync is off), or -1 for the synced one. */
    private static final String[] PLACES = {"seekBarReels", "seekBarFeed", "seekBarRefresh", "seekBarLike", "seekBarStory", "seekBarChat", "seekBarRing", "seekBarVoice"};
    private static final int[] PLACE_NAMES = {R.string.anim_place_reels, R.string.anim_place_feed, R.string.sb_place_refresh, R.string.sb_place_like, R.string.sb_place_story, R.string.anim_place_chat, R.string.sb_place_ring, R.string.sb_place_voice};
    /** The double-tap like's place, and the switch that hands the like to Characters. */
    private static final int LIKE = 3;
    private static final String FOLLOWS = "likeFollowsCharacters";
    private static final String STATE_OPEN = "open";
    /** Open ids at and above this are places, below are designs. */
    private static final int PLACE_BASE = 1000;

    private int selected;
    private boolean sync;
    /** The one design or place whose preview is open; -1 when all are closed. */
    private int open = -1;
    private Row characterRow;
    private final LinearLayout[] placeItems = new LinearLayout[PLACES.length];
    private LinearLayout[] designItems;
    private RowGroup group;
    @Nullable private SeekBarPreviewView playing;

    @NonNull @Override
    protected CharSequence title() {
        return getString(R.string.anim_title);
    }

    @Nullable @Override
    protected CharSequence note() {
        return getString(R.string.anim_hint);
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        SharedPreferences prefs = CompanionPrefs.get(this);
        selected = prefs.getInt(PREF, 0);
        // Settings from before Sync: a place with its own design keeps it, with Sync off.
        sync = ps.reso.instaeclipse.utils.feature.FeatureFlags.syncCharacters(prefs);
        if (!prefs.contains(SYNC)) CompanionPrefs.setFeature(this, SYNC, sync);
        CustomCharacter.stamp(prefs.getInt(CustomCharacter.PREF, 0));
        if (state != null) open = state.getInt(STATE_OPEN, -1);

        RowGroup top = Ui.section(screen, null);
        top.addView(new Row(this).title(R.string.anim_sync).support(R.string.anim_sync_desc)
                .toggle(sync, on -> {
                    sync = on;
                    CompanionPrefs.setFeature(this, SYNC, on);
                    for (int i = 0; i < PLACES.length; i++) fillPlace(placeItems[i], i);
                }));
        characterRow = new Row(this).title(R.string.anim_character).opens(this::chooseCharacter);
        top.addView(characterRow);
        Row tint = new Row(this).title(R.string.sb_tint).support(R.string.sb_tint_desc)
                .toggle(prefs.getBoolean(TINT, false), on -> {
                    CompanionPrefs.setFeature(this, TINT, on);
                    if (playing != null) playing.tinted(on);
                });
        if (Build.VERSION.SDK_INT < 33) tint.unsupported(R.string.sb_needs_13);
        top.addView(tint);
        showCharacter();

        RowGroup places = Ui.section(screen, getString(R.string.sb_places));
        for (int i = 0; i < PLACES.length; i++) {
            if (i == LIKE) {
                // One switch decides whose double-tap like plays: ours, or Instagram's own animations.
                places.addView(new Row(this).title(R.string.sb_like_follows).support(R.string.sb_like_follows_desc)
                        .toggle(prefs.getBoolean(FOLLOWS, true), on -> {
                            CompanionPrefs.setFeature(this, FOLLOWS, on);
                            fillPlace(placeItems[LIKE], LIKE);
                        }));
            }
            placeItems[i] = new LinearLayout(this);
            placeItems[i].setOrientation(LinearLayout.VERTICAL);
            placeItems[i].setLayoutParams(Ui.matchWrap());
            fillPlace(placeItems[i], i);
            places.addView(placeItems[i]);
        }

        group = Ui.section(screen, getString(R.string.anim_all));
        designItems = new LinearLayout[SeekBarArt.COUNT + 1];
        for (int i = 0; i <= SeekBarArt.COUNT; i++) {
            designItems[i] = (LinearLayout) item(i);
            if (!SeekBarArt.available(i)) designItems[i].setVisibility(View.GONE);   // drawn on the GPU, this Android is too old
            group.addView(designItems[i]);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(STATE_OPEN, open);
    }

    private void showCharacter() {
        characterRow.support(getString(SeekBarArt.NAMES[Math.max(0, Math.min(SeekBarArt.COUNT, selected))]));
    }

    /** The design a place draws right now. */
    private int designOf(int place) {
        int own = CompanionPrefs.get(this).getInt(PLACES[place], -1);
        int style = !sync && own >= 0 && own <= SeekBarArt.COUNT ? own : selected;
        return SeekBarArt.available(style) ? style : 0;
    }

    /** A place: its name and design; open, a live preview of that place in that design. */
    private void fillPlace(LinearLayout item, int place) {
        item.removeAllViews();
        SharedPreferences prefs = CompanionPrefs.get(this);
        boolean opened = open == PLACE_BASE + place;
        boolean igLike = place == LIKE && !prefs.getBoolean(FOLLOWS, true);
        int side = Ui.dp(this, 16), quiet = Appearance.color(this, com.google.android.material.R.attr.colorOnSurfaceVariant);
        int own = prefs.getInt(PLACES[place], -1), style = designOf(place);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Ui.dp(this, 64));
        head.setPaddingRelative(side, Ui.dp(this, 10), side, Ui.dp(this, 10));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(Ui.text(this, R.style.TextAppearance_IE_M3_Row, getString(PLACE_NAMES[place])));
        CharSequence now;
        if (igLike) now = getString(R.string.anim_instagram_like);
        else if (sync) now = getString(R.string.anim_following) + " \u00b7 " + getString(SeekBarArt.NAMES[style]);
        else if (own < 0 || own > SeekBarArt.COUNT || place == LIKE && own == 0) now = getString(R.string.sb_place_same);
        else now = getString(SeekBarArt.NAMES[own]);
        // The feed design is drawn on our own feed seek bar, which is a switch of its own.
        if (place == PlacePreviewView.FEED && !prefs.getBoolean("feedVideoSeekBar", false)) now = now + "\n" + getString(R.string.sb_place_feed_off);
        TextView support = Ui.text(this, R.style.TextAppearance_IE_M3_Support, now);
        support.setTextColor(quiet);
        words.addView(support);
        head.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(icon(opened ? R.drawable.ic_ui_expand_less : R.drawable.ic_ui_expand_more, quiet));
        head.setContentDescription(getString(PLACE_NAMES[place]) + ", " + now);
        head.setBackground(new RippleDrawable(ColorStateList.valueOf(Ui.ripple(this)), null, new ColorDrawable(Color.WHITE)));
        head.setOnClickListener(v -> toggle(PLACE_BASE + place));
        item.addView(head, Ui.matchWrap());
        if (!opened) return;

        boolean night = Appearance.isNight(this);
        if (style > 0 && !igLike) {
            View preview = PlacePreviewView.make(this, place, style, night);
            if (preview instanceof SeekBarPreviewView bar) {
                playing = bar;
                bar.tinted(prefs.getBoolean(TINT, false));
            }
            GradientDrawable stage = new GradientDrawable();
            stage.setColor(PlacePreviewView.stage(place, night));
            stage.setCornerRadius(Ui.dp(this, 16));
            preview.setBackground(stage);
            preview.setClipToOutline(true);
            preview.setContentDescription(getString(PLACE_NAMES[place]) + ", " + getString(SeekBarArt.NAMES[style]));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, PlacePreviewView.heightDp(place)));
            plp.setMargins(side, 0, side, 0);
            item.addView(preview, plp);
        }
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPaddingRelative(side, Ui.dp(this, style > 0 && !igLike ? 10 : 0), side, Ui.dp(this, 12));
        TextView desc = Ui.text(this, R.style.TextAppearance_IE_M3_Support,
                getString(igLike ? R.string.sb_like_follows_desc : SeekBarArt.DESCS[style]));
        desc.setTextColor(quiet);
        foot.addView(desc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View change = Ui.button(this, getString(R.string.anim_change), false, () -> choosePlace(place));
        boolean can = !sync && !igLike;
        change.setEnabled(can);
        change.setAlpha(can ? 1f : 0.45f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMarginStart(Ui.dp(this, 12));
        foot.addView(change, clp);
        item.addView(foot, Ui.matchWrap());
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

    private void toggle(int key) {
        int before = open;
        open = key == open ? -1 : key;
        playing = null;
        refresh(before, key);
        if (open < 0) return;
        View item = viewOf(key);                                   // keep the whole preview in view
        item.postDelayed(() -> item.requestRectangleOnScreen(new Rect(0, 0, item.getWidth(), item.getHeight())), 240);
    }

    private LinearLayout viewOf(int key) {
        return key >= PLACE_BASE ? placeItems[key - PLACE_BASE] : designItems[key];
    }

    /** Redraws only the rows that changed, the rest slides. */
    private void refresh(int a, int b) {
        View root = group.getRootView();
        if (root instanceof ViewGroup scene && ValueAnimator.areAnimatorsEnabled()) {
            TransitionManager.beginDelayedTransition(scene, new AutoTransition().setOrdering(TransitionSet.ORDERING_TOGETHER)
                    .setDuration(220).setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)));
        }
        redraw(a);
        if (b != a) redraw(b);
    }

    private void redraw(int key) {
        if (key < 0) return;
        if (key >= PLACE_BASE) fillPlace(placeItems[key - PLACE_BASE], key - PLACE_BASE);
        else fill(designItems[key], key);
    }

    /** The synced character, picked from a list (the designs below show each one moving). */
    private void chooseCharacter() {
        java.util.List<Integer> values = new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (int i = 0; i <= SeekBarArt.COUNT; i++) {
            if (!SeekBarArt.available(i)) continue;
            values.add(i);
            labels.add(getString(SeekBarArt.NAMES[i]));
        }
        GlassDialogs.builder(this).setTitle(R.string.anim_character)
                .setSingleChoiceItems(labels.toArray(new String[0]), Math.max(0, values.indexOf(selected)), (d, w) -> {
                    d.dismiss();
                    int v = values.get(w);
                    if (v == CustomCharacter.STYLE && !CustomCharacter.has(this)) pickPicture();
                    else choose(v);
                }).show();
    }

    private void choosePlace(int place) {
        java.util.List<Integer> values = new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        values.add(-1);
        labels.add(getString(R.string.sb_place_same));
        for (int i = 0; i <= SeekBarArt.COUNT; i++) {
            if (!SeekBarArt.available(i) || place == LIKE && i == 0) continue;   // Instagram's like is the switch's off
            if (i == CustomCharacter.STYLE && !CustomCharacter.has(this)) continue;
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
                    refresh(PLACE_BASE + place, -1);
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
                for (int i = 0; i < PLACES.length; i++) fillPlace(placeItems[i], i);
            });
        }, "IE-character-save").start();
    }

    private void choose(int style) {
        if (style == selected) return;
        int before = selected;
        selected = style;
        savePlace(PREF, style);
        if (style > 0 && (sync || CompanionPrefs.get(this).getInt(PLACES[0], -1) < 0)) needReelBar();
        refresh(before, style);
        showCharacter();
        for (int i = 0; i < PLACES.length; i++) fillPlace(placeItems[i], i);
    }
}
