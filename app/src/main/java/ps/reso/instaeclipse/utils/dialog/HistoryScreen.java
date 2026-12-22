package ps.reso.instaeclipse.utils.dialog;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.ui.LockedCollectionsHook;
import ps.reso.instaeclipse.mods.ui.ProfileSpoofHook;
import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.history.HistoryRules;
import ps.reso.instaeclipse.utils.history.HistoryStore;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/** The history itself: by day, newest first, with type chips and a search. Opened from the History menu. */
final class HistoryScreen {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String[] KINDS = {null, HistoryRules.POST, HistoryRules.REEL, HistoryRules.STORY,
            HistoryRules.HIGHLIGHT, HistoryRules.PROFILE};

    private static boolean unlocked;

    private final Context ctx;
    private final String account;
    private final float d;
    private final int card, field, text, sub, accent, onAccent;
    private final LruCache<String, Bitmap> pictures = new LruCache<>(80);
    private final List<HistoryStore.Item> all = new ArrayList<>();
    /** A day's title (String) or an entry. */
    private final List<Object> rows = new ArrayList<>();
    private final Rows adapter = new Rows();
    private final List<TextView> chips = new ArrayList<>();
    private TextView empty, storage;
    private AlertDialog dialog;
    private String kind, query = "";
    private boolean loaded;

    private HistoryScreen(Context c, String account) {
        ctx = c;
        this.account = account;
        d = c.getResources().getDisplayMetrics().density;
        int[] p = DialogUtils.sheetColors();
        card = p[1];
        field = p[2];
        text = p[3];
        sub = p[4];
        accent = p[5];
        onAccent = p[6];
    }

    /** Asks for the Lock menu's passcode when the history is locked; true while it waits for it. */
    static boolean locked(Activity a, Runnable then) {
        if (unlocked) {
            unlocked = false;
            return false;
        }
        if (a == null || !FeatureCatalog.on("history_lock") || !hasPasscode()) return false;
        LockedCollectionsHook.askPasscode(a, I18n.t(a, R.string.menu_history), () -> {
            unlocked = true;
            then.run();
        }, () -> { });
        return true;
    }

    private static boolean hasPasscode() {
        return FeatureFlags.lockDirectPasscode != null && !FeatureFlags.lockDirectPasscode.isEmpty();
    }

    static void open(Context context) {
        if (FeatureCatalog.on("history_lock") && !hasPasscode()) {
            DialogUtils.showSimpleDialog(context, I18n.t(context, R.string.hist_lock), I18n.t(context, R.string.hist_lock_no_pass));
            return;
        }
        IgColorRemapEngine.withBypass(() -> new HistoryScreen(context, ProfileSpoofHook.selfId()).show());
    }

    // ---- page ----

    private int dp(float v) { return Math.round(v * d); }

    private void show() {
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(search(), margins(16, 0, 16, 8));
        body.addView(chipBar());
        storage = label("", 13, sub);
        body.addView(storage, margins(20, 8, 20, 4));
        empty = label("", 15, sub);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), dp(48), dp(32), dp(48));
        body.addView(empty);
        ListView list = new ListView(ctx);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(dp(16), 0, dp(16), dp(24));
        list.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        list.setAdapter(adapter);
        body.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        dialog = DialogUtils.sheet(ctx, I18n.t(ctx, R.string.menu_history),
                DialogUtils.sheetButton(ctx, R.drawable.m3_broom, R.string.hist_clear, this::askClear), body);
        dialog.show();
        refresh();
        load();
    }

    private View search() {
        EditText e = new EditText(ctx);
        e.setHint(I18n.t(ctx, R.string.hist_search));
        e.setHintTextColor(sub);
        e.setTextColor(text);
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setBackground(round(field, 24));
        e.setPadding(dp(18), 0, dp(18), 0);
        e.setMinHeight(dp(48));
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                refresh();
            }
        });
        return e;
    }

    private View chipBar() {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setPadding(dp(16), 0, dp(8), 0);
        for (String k : KINDS) {
            TextView chip = label(k == null ? I18n.t(ctx, R.string.hist_all) : name(k), 14, text);
            chip.setTag(k);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(dp(48));
            chip.setPadding(dp(16), 0, dp(16), 0);
            chip.setOnClickListener(v -> {
                kind = k;
                refresh();
            });
            chips.add(chip);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(8));
            bar.addView(chip, lp);
        }
        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(bar);
        return scroll;
    }

    private void load() {
        if (account == null) {
            loaded = true;
            refresh();
            return;
        }
        Context app = ctx.getApplicationContext();
        HistoryStore.IO.execute(() -> {
            try {
                HistoryStore store = HistoryStore.get(app);
                store.trim(System.currentTimeMillis(), true);
                List<HistoryStore.Item> found = store.all(account);
                MAIN.post(() -> {
                    all.clear();
                    all.addAll(found);
                    loaded = true;
                    refresh();
                });
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | History) ⚠️ not read: " + t);
            }
        });
        size();
    }

    private void size() {
        if (account == null) return;
        Context app = ctx.getApplicationContext();
        HistoryStore.IO.execute(() -> {
            long bytes = HistoryStore.get(app).previewSize(account);
            MAIN.post(() -> storage.setText(I18n.t(ctx, R.string.hist_storage, all.size(), Formatter.formatShortFileSize(ctx, bytes))));
        });
    }

    private void refresh() {
        IgColorRemapEngine.withBypass(() -> {
            for (TextView chip : chips) {
                boolean on = Objects.equals(chip.getTag(), kind);
                chip.setSelected(on);
                chip.setTextColor(on ? onAccent : text);
                chip.setBackground(new RippleDrawable(ColorStateList.valueOf((text & 0x00FFFFFF) | 0x33000000), round(on ? accent : card, 24), null));
            }
            rows.clear();
            long now = System.currentTimeMillis();
            String day = null;
            for (HistoryStore.Item it : all) {
                if (kind != null && !kind.equals(it.kind)) continue;
                if (!query.isEmpty() && (it.user == null || !it.user.toLowerCase(Locale.ROOT).contains(query))) continue;
                String s = DateUtils.getRelativeTimeSpanString(it.lastSeen, now, DateUtils.DAY_IN_MILLIS,
                        DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_DATE).toString();
                if (!s.equals(day)) rows.add(day = s);
                rows.add(it);
            }
            empty.setVisibility(loaded && rows.isEmpty() ? View.VISIBLE : View.GONE);
            empty.setText(I18n.t(ctx, !all.isEmpty() ? R.string.hist_no_match
                    : FeatureCatalog.on("history_enabled") ? R.string.hist_empty : R.string.hist_empty_off));
            storage.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
            adapter.notifyDataSetChanged();
        });
    }

    // ---- actions ----

    private void openItem(HistoryStore.Item it) {
        if (HistoryRules.storyGone(it.kind, it.pk, System.currentTimeMillis())) {
            IeDialog gone = new IeDialog(ctx).title(I18n.t(ctx, R.string.hist_story_gone))
                    .message(I18n.t(ctx, R.string.hist_story_gone_msg));
            gone.secondary(I18n.t(ctx, R.string.ig_dialog_cancel), null);
            if (HistoryRules.profileLink(it.user) != null)
                gone.primary(I18n.t(ctx, R.string.hist_open_profile), () -> go(HistoryRules.profileLink(it.user)));
            gone.show();
            return;
        }
        go(HistoryRules.link(it.kind, it.pk, it.user, it.highlight));
    }

    private void go(String link) {
        if (link == null) return;
        try {
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(ctx.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            dialog.dismiss();
            DialogUtils.closeMenu();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | History) ⚠️ not opened: " + t);
        }
    }

    private void options(HistoryStore.Item it) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        labels.add(I18n.t(ctx, R.string.hist_open_item));
        runs.add(() -> openItem(it));
        if (!HistoryRules.PROFILE.equals(it.kind) && HistoryRules.profileLink(it.user) != null) {
            labels.add(I18n.t(ctx, R.string.hist_open_profile));
            runs.add(() -> go(HistoryRules.profileLink(it.user)));
        }
        labels.add(I18n.t(ctx, R.string.hist_delete));
        runs.add(() -> {
            all.remove(it);
            refresh();
            Context app = ctx.getApplicationContext();
            HistoryStore.IO.execute(() -> HistoryStore.get(app).delete(account, it));
            size();
        });
        new IeDialog(ctx).title(it.user == null ? name(it.kind) : it.user)
                .choices(labels.toArray(new String[0]), -1, i -> runs.get(i).run()).show();
    }

    private void askClear() {
        if (all.isEmpty()) return;
        IeDialog ask = new IeDialog(ctx).title(I18n.t(ctx, R.string.hist_clear)).message(I18n.t(ctx, R.string.hist_clear_msg));
        ask.secondary(I18n.t(ctx, R.string.ig_dialog_cancel), null);
        ask.primary(I18n.t(ctx, R.string.hist_clear), () -> {
            all.clear();
            refresh();
            Context app = ctx.getApplicationContext();
            HistoryStore.IO.execute(() -> HistoryStore.get(app).clear(account));
        });
        ask.show();
    }

    // ---- rows ----

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return rows.get(i) instanceof String ? 0 : 1; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return false; } // the rows take their own taps

        @Override public View getView(int i, View old, ViewGroup parent) {
            return IgColorRemapEngine.withBypass(() -> rows.get(i) instanceof HistoryStore.Item it
                    ? entry(old instanceof Entry e ? e : new Entry(), it, i) : day(old, (String) rows.get(i)));
        }
    }

    private View day(View old, String title) {
        TextView t = old instanceof TextView v ? v : label("", 14, accent);
        t.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        t.setPadding(dp(4), dp(16), dp(4), dp(8));
        t.setAccessibilityHeading(true);
        t.setText(title);
        return t;
    }

    private final class Entry extends LinearLayout {
        final ImageView picture = new ImageView(ctx);
        final TextView name = label("", 16, text), info = label("", 14, sub);
        String shown;

        Entry() {
            super(ctx);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(12), dp(8), dp(4), dp(8));
            setMinimumHeight(dp(72));
            picture.setClipToOutline(true);
            addView(picture, new LayoutParams(dp(56), dp(56)));
            LinearLayout words = new LinearLayout(ctx);
            words.setOrientation(VERTICAL);
            name.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
            for (TextView t : new TextView[]{name, info}) {
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                words.addView(t);
            }
            LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            lp.setMarginStart(dp(14));
            addView(words, lp);
        }
    }

    private View entry(Entry v, HistoryStore.Item it, int at) {
        boolean first = !(rows.get(at - 1) instanceof HistoryStore.Item);
        boolean last = at == rows.size() - 1 || !(rows.get(at + 1) instanceof HistoryStore.Item);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(card);
        float a = first ? dp(26) : 0, b = last ? dp(26) : 0;
        bg.setCornerRadii(new float[]{a, a, a, a, b, b, b, b});
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(field), bg, null));
        v.name.setText(it.user == null ? name(it.kind) : it.user);
        String info = name(it.kind) + "  ·  " + DateUtils.formatDateTime(ctx, it.lastSeen, DateUtils.FORMAT_SHOW_TIME);
        v.info.setText(it.count > 1 ? info + "  ·  " + it.count + "×" : info);
        v.setContentDescription(v.name.getText() + ", " + v.info.getText());
        v.setOnClickListener(x -> openItem(it));
        v.setOnLongClickListener(x -> {
            options(it);
            return true;
        });
        if (v.getChildCount() == 2) v.addView(DialogUtils.sheetButton(ctx, R.drawable.m3_menu, R.string.hist_delete, () -> { }));
        v.getChildAt(2).setOnClickListener(x -> options(it));
        picture(v, it);
        return v;
    }

    private void picture(Entry v, HistoryStore.Item it) {
        String path = it.preview.getPath();
        v.shown = path;
        v.picture.setBackground(round(field, HistoryRules.PROFILE.equals(it.kind) ? 28 : 12));
        Bitmap ready = pictures.get(path);
        if (ready != null) {
            fill(v.picture, ready);
            return;
        }
        v.picture.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        v.picture.setPadding(dp(16), dp(16), dp(16), dp(16));
        v.picture.setImageDrawable(DialogUtils.moduleIcon(icon(it.kind), sub));
        HistoryStore.IO.execute(() -> {
            Bitmap b = it.preview.exists() ? BitmapFactory.decodeFile(path) : null;
            if (b == null) return;
            MAIN.post(() -> {
                pictures.put(path, b);
                if (path.equals(v.shown)) IgColorRemapEngine.withBypass(() -> fill(v.picture, b));
            });
        });
    }

    private static void fill(ImageView view, Bitmap b) {
        view.setPadding(0, 0, 0, 0);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImageBitmap(b);
    }

    private String name(String kind) {
        switch (kind) {
            case HistoryRules.REEL: return I18n.t(ctx, R.string.hist_type_reel);
            case HistoryRules.STORY: return I18n.t(ctx, R.string.hist_type_story);
            case HistoryRules.HIGHLIGHT: return I18n.t(ctx, R.string.hist_type_highlight);
            case HistoryRules.PROFILE: return I18n.t(ctx, R.string.hist_type_profile);
            default: return I18n.t(ctx, R.string.hist_type_post);
        }
    }

    private static int icon(String kind) {
        switch (kind) {
            case HistoryRules.REEL: return R.drawable.m3_reel;
            case HistoryRules.STORY: return R.drawable.m3_story;
            case HistoryRules.HIGHLIGHT: return R.drawable.ic_ui_star;
            case HistoryRules.PROFILE: return R.drawable.m3_user;
            default: return R.drawable.ic_ui_gallery;
        }
    }

    // ---- small parts ----

    private TextView label(String s, int sp, int color) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return t;
    }

    private GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private LinearLayout.LayoutParams margins(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(l));
        lp.topMargin = dp(t);
        lp.setMarginEnd(dp(r));
        lp.bottomMargin = dp(b);
        return lp;
    }
}
