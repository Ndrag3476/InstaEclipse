package ps.reso.instaeclipse.utils.dialog;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.i18n.I18n;

/**
 * The module's in-Instagram dialog look (same as Search comments): rounded card that follows
 * dark/light mode, bold title with a close ✕, message / custom view / choice rows, and pill
 * buttons (filled primary, plain secondary).
 *
 * <pre>
 * new IeDialog(activity).title("Media info").message(text).primary("Copy", () -> ...).show();
 * </pre>
 */
public class IeDialog {

    public final Context ctx;
    public final float d;
    public final boolean dark;
    public final int bg, field, text, sub, line, accent, onAccent, border;

    private final Dialog dialog;
    private final LinearLayout card, content, buttons;
    private final TextView titleView;
    private TextView messageView;
    private boolean hasButtons;
    private Runnable onDismiss;
    private Runnable onClose;

    public IeDialog(Context c) {
        Context a = c;
        while (!(a instanceof Activity) && a instanceof android.content.ContextWrapper w && w.getBaseContext() != null)
            a = w.getBaseContext();
        ctx = a instanceof Activity ? a : c;
        d = ctx.getResources().getDisplayMetrics().density;
        boolean night = (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (ps.reso.instaeclipse.BuildConfig.APPLICATION_ID.equals(ctx.getPackageName())) {
            dark = night;
            bg = own(R.attr.ieSurfaceHigh, dark ? 0xFF1C2126 : 0xFFFFF8F8);
            field = own(R.attr.ieSurfaceHighest, dark ? 0xFF2A3036 : 0xFFF6E4E6);
            text = dark ? 0xFFF5F5F5 : 0xFF111111;
            sub = dark ? 0xFFB4BAC0 : 0xFF524345;
            line = dark ? 0x22FFFFFF : 0x14000000;
            accent = own(R.attr.iePrimary, dark ? 0xFFFFB1C2 : 0xFF9A3D58);
            border = dark ? 0x33FFFFFF : 0x1F000000;
        } else {
            // Inside Instagram: the custom theme's palette when one is on (ModuleUiColors).
            ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors ui =
                    ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.of(night);
            dark = ui.dark;
            bg = ui.bg;
            field = ui.field;
            text = ui.text;
            sub = ui.sub;
            line = (ui.text & 0x00FFFFFF) | (ui.dark ? 0x22000000 : 0x14000000);
            accent = ui.accent;
            border = ui.line;
        }
        onAccent = ps.reso.instaeclipse.utils.ui.Contrast.on(accent);

        dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        card.setPadding(pad, dp(18), pad, dp(16));
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(card);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            GradientDrawable cardBg = round(bg, 28);
            cardBg.setStroke(Math.max(1, dp(1)), border);
            card.setBackground(cardBg);
        });

        LinearLayout header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        titleView = new TextView(ctx);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            titleView.setTextColor(text);
            titleView.setTextSize(19);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
        });
        header.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        View close = closeControl();
        close.setOnClickListener(v -> { dismiss(); if (onClose != null) onClose.run(); });
        header.addView(close);
        card.addView(header);

        content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(content);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        slp.topMargin = dp(12);
        card.addView(scroll, slp);

        buttons = new LinearLayout(ctx);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(16);
        card.addView(buttons, blp);
        buttons.setVisibility(View.GONE);
    }

    public int dp(float v) { return (int) (v * d); }

    /** Close control: a >=48dp touch target with a spoken label. The vector
     *  loads from the module APK (this dialog also runs inside Instagram,
     *  where companion resource IDs do not resolve); the ✕ glyph is only a
     *  fallback when the module drawable is unavailable. */
    private View closeControl() {
        String label = I18n.t(ctx, R.string.ig_dialog_close);
        if (label == null || label.isEmpty()) label = "Close";
        android.graphics.drawable.Drawable icon = I18n.drawable(ctx, R.drawable.m3_close);
        if (icon == null) icon = I18n.drawable(ctx, R.drawable.ic_ui_close);
        int target = dp(48);
        if (icon != null) {
            ImageView iv = new ImageView(ctx);
            iv.setLayoutParams(new LinearLayout.LayoutParams(target, target));
            iv.setImageDrawable(icon);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                    () -> iv.setImageTintList(ColorStateList.valueOf(sub)));
            iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            iv.setPadding(dp(12), dp(12), dp(12), dp(12));
            iv.setContentDescription(label);
            iv.setClickable(true);
            iv.setFocusable(true);
            return iv;
        }
        TextView tv = new TextView(ctx);
        tv.setText("✕");
        tv.setTextSize(18);
        tv.setTextColor(sub);
        tv.setGravity(Gravity.CENTER);
        tv.setMinimumWidth(target);
        tv.setMinimumHeight(target);
        tv.setContentDescription(label);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    public GradientDrawable round(int color, float radiusDp) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            GradientDrawable g = new GradientDrawable();
            g.setColor(color);
            g.setCornerRadius(radiusDp * d);
            return g;
        });
    }

    /** Rounded row/card background with a hairline border, so rows stay distinct even when a
     *  custom theme maps the dialog and row fills to nearly the same colour. */
    public GradientDrawable cardBg() {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            GradientDrawable g = round(field, 14);
            g.setStroke(Math.max(1, dp(1)), border);
            return g;
        });
    }

    /** In the app itself, its theme's colour; inside Instagram there is no such theme. */
    private int own(int attr, int inInstagram) {
        if (!ps.reso.instaeclipse.BuildConfig.APPLICATION_ID.equals(ctx.getPackageName())) return inInstagram;
        android.util.TypedValue v = new android.util.TypedValue();
        return ctx.getTheme().resolveAttribute(attr, v, true) && v.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT
                && v.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT ? v.data : inInstagram;
    }

    public IeDialog title(CharSequence t) { titleView.setText(t); return this; }

    public IeDialog message(CharSequence m) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            if (messageView == null) {
                messageView = new TextView(ctx);
                messageView.setTextColor(text);
                messageView.setTextSize(15);
                messageView.setLineSpacing(3 * d, 1f);
                content.addView(messageView, 0);
            }
            messageView.setText(m);
        });
        return this;
    }

    /** Message the user can select / copy (e.g. technical info). */
    public IeDialog selectable() {
        if (messageView != null) messageView.setTextIsSelectable(true);
        return this;
    }

    public IeDialog view(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = content.getChildCount() > 0 ? dp(10) : 0;
        content.addView(v, lp);
        return this;
    }

    /** One tappable row per label; the row at {@code checked} (or -1) is marked. Tapping runs the
     *  listener with the index and closes the dialog. */
    public IeDialog choices(CharSequence[] labels, int checked, java.util.function.IntConsumer onPick) {
        return choicesWithIcons(labels, null, null, checked, onPick);
    }

    /** Same as {@link #choices}, with an optional leading outline icon on each row. */
    public IeDialog choicesWithIcons(CharSequence[] labels, int[] icons, int checked,
                                     java.util.function.IntConsumer onPick) {
        return choicesWithIcons(labels, null, icons, checked, onPick);
    }

    /** Choice rows with optional subtitles and leading outline icons. */
    public IeDialog choicesWithIcons(CharSequence[] labels, CharSequence[] subtitles, int[] icons,
                                     int checked, java.util.function.IntConsumer onPick) {
        return group(labels, subtitles, icons, checked, onPick);
    }

    /**
     * Rows in one rounded group, as in the menu: icon tile, title, optional second line, and
     * hairlines that start after the icon. Call it again for another group below.
     */
    public IeDialog group(CharSequence[] labels, CharSequence[] subtitles, int[] icons,
                          int checked, java.util.function.IntConsumer onPick) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            LinearLayout box = groupBox();
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                boolean on = i == checked;
                android.graphics.drawable.Drawable ic = icons != null && i < icons.length && icons[i] != 0
                        ? I18n.drawable(ctx, icons[i]) : null;
                if (i > 0) box.addView(hairline(), hairlineAt(dp(ic != null ? 62 : 16)));
                LinearLayout row = new LinearLayout(ctx);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(56));
                row.setPaddingRelative(ic != null ? dp(14) : dp(16), dp(8), dp(16), dp(8));
                row.setBackground(ripple());
                if (ic != null) {
                    android.widget.FrameLayout tile = new android.widget.FrameLayout(ctx);
                    tile.setBackground(round(bg, 11));
                    ImageView iv = new ImageView(ctx);
                    iv.setImageDrawable(ic);
                    iv.setImageTintList(ColorStateList.valueOf(on ? accent : sub));
                    iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    tile.addView(iv, new android.widget.FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(36), dp(36));
                    ilp.setMarginEnd(dp(12));
                    row.addView(tile, ilp);
                }
                LinearLayout textCol = new LinearLayout(ctx);
                textCol.setOrientation(LinearLayout.VERTICAL);
                TextView t = new TextView(ctx);
                t.setText(labels[i]);
                t.setTextColor(on ? accent : text);
                t.setTextSize(16);
                t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                textCol.addView(t);
                if (subtitles != null && i < subtitles.length && subtitles[i] != null && subtitles[i].length() > 0) {
                    TextView s = new TextView(ctx);
                    s.setText(subtitles[i]);
                    s.setTextColor(sub);
                    s.setTextSize(14);
                    textCol.addView(s);
                }
                row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                if (on) {
                    android.graphics.drawable.Drawable checkIc = I18n.drawable(ctx, R.drawable.m3_check);
                    ImageView tick = new ImageView(ctx);
                    tick.setImageDrawable(checkIc);
                    tick.setImageTintList(ColorStateList.valueOf(accent));
                    tick.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(20), dp(20));
                    tlp.setMarginStart(dp(8));
                    row.addView(tick, tlp);
                }
                final boolean pickOne = checked >= 0;
                row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override
                    public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        info.setClassName((pickOne ? android.widget.RadioButton.class : Button.class).getName());
                        info.setCheckable(pickOne);
                        info.setChecked(on);
                    }
                });
                row.setOnClickListener(v -> { dismiss(); onPick.accept(idx); });
                box.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = content.getChildCount() > 0 ? dp(12) : 0;
            content.addView(box, lp);
        });
        return this;
    }

    private LinearLayout openGroup;

    /** Adds a caller-built row to one rounded group: rows added in a row share it, with a hairline between. */
    public IeDialog grouped(View row) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            int last = content.getChildCount() - 1;
            if (openGroup == null || last < 0 || content.getChildAt(last) != openGroup) {
                openGroup = groupBox();
                view(openGroup);
            }
            if (openGroup.getChildCount() > 0) openGroup.addView(hairline(), hairlineAt(dp(16)));
            row.setBackground(ripple());
            openGroup.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        });
        return this;
    }

    private LinearLayout groupBox() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(field, 20));
        box.setClipToOutline(true);
        return box;
    }

    private View hairline() {
        View hair = new View(ctx);
        hair.setBackgroundColor((sub & 0x00FFFFFF) | 0x33000000);
        return hair;
    }

    private LinearLayout.LayoutParams hairlineAt(int start) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f)));
        lp.setMarginStart(start);
        return lp;
    }

    private android.graphics.drawable.Drawable ripple() {
        return new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf((text & 0x00FFFFFF) | 0x24000000), null, new ColorDrawable(Color.WHITE));
    }

    /** A segmented two-option pill switcher (e.g. Standard / Custom mode). */
    public IeDialog segmented(CharSequence firstLabel, CharSequence secondLabel, boolean firstActive,
                              java.util.function.Consumer<Boolean> onPickFirst) {
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            LinearLayout track = new LinearLayout(ctx);
            track.setOrientation(LinearLayout.HORIZONTAL);
            track.setPadding(dp(4), dp(4), dp(4), dp(4));
            GradientDrawable trackBg = round(field, 24);
            trackBg.setStroke(Math.max(1, dp(1)), border);
            track.setBackground(trackBg);
            track.addView(segmentOption(firstLabel, firstActive, () -> {
                if (!firstActive) { dismiss(); onPickFirst.accept(true); }
            }));
            track.addView(segmentOption(secondLabel, !firstActive, () -> {
                if (firstActive) { dismiss(); onPickFirst.accept(false); }
            }));
            view(track);
        });
        return this;
    }

    private TextView segmentOption(CharSequence label, boolean active, Runnable click) {
        TextView seg = new TextView(ctx);
        seg.setText(label);
        seg.setTextSize(14);
        seg.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        seg.setGravity(Gravity.CENTER);
        seg.setMinHeight(dp(44));
        seg.setPadding(dp(12), dp(10), dp(12), dp(10));
        seg.setTextColor(active ? onAccent : sub);
        if (active) seg.setBackground(round(accent, 20));
        seg.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                info.setSelected(active);
            }
        });
        seg.setOnClickListener(v -> click.run());
        return (TextView) applyWeight(seg);
    }

    private View applyWeight(View v) {
        v.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return v;
    }

    /** A rounded card quoting {@code t} (e.g. the comment being copied), cut at {@code maxLines}. */
    public TextView quote(CharSequence t, int maxLines) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            TextView q = new TextView(ctx);
            q.setText(t);
            q.setTextColor(text);
            q.setTextSize(14);
            q.setMaxLines(maxLines);
            q.setEllipsize(android.text.TextUtils.TruncateAt.END);
            q.setPadding(dp(14), dp(12), dp(14), dp(12));
            q.setBackground(round(field, 14));
            view(q);
            return q;
        });
    }

    /** A read-only, selectable text box (all text pre-selected) for "copy part of it" dialogs. */
    public EditText selectableText(CharSequence t, int maxLines) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            EditText et = new EditText(ctx);
            et.setText(t);
            et.setTextColor(text);
            et.setTextIsSelectable(true);
            et.setFocusableInTouchMode(true);
            et.setInputType(android.text.InputType.TYPE_NULL);
            et.setKeyListener(null);
            et.setHorizontallyScrolling(false);
            et.setMaxLines(maxLines);
            et.setTextSize(14);
            et.setPadding(dp(14), dp(12), dp(14), dp(12));
            et.setBackground(round(field, 14));
            et.setSelection(0, et.getText().length());
            view(et);
            return et;
        });
    }

    /** A rounded input in the dialog's style. */
    public EditText input(CharSequence hint) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            EditText et = new EditText(ctx);
            et.setHint(hint);
            et.setSingleLine(true);
            et.setTextColor(text);
            et.setHintTextColor(sub);
            et.setTextSize(16);
            et.setBackground(round(field, 14));
            et.setPadding(dp(16), dp(13), dp(16), dp(13));
            view(et);
            return et;
        });
    }

    /** A check box row in the dialog's style. */
    public android.widget.CheckBox checkBox(CharSequence label, boolean checked) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            android.widget.CheckBox cb = new android.widget.CheckBox(ctx);
            cb.setText(label);
            cb.setChecked(checked);
            cb.setTextColor(text);
            cb.setTextSize(15);
            cb.setButtonTintList(ColorStateList.valueOf(accent));
            cb.setPaddingRelative(dp(6), dp(6), 0, dp(6));
            view(cb);
            return cb;
        });
    }

    /** Filled accent pill; closes the dialog after {@code action} unless {@code keepOpen}. */
    public TextView primary(CharSequence label, Runnable action) { return button(label, action, true, false); }

    public TextView primaryKeepOpen(CharSequence label, Runnable action) { return button(label, action, true, true); }

    /** Plain secondary button (e.g. Cancel); {@code action} may be null. */
    public TextView secondary(CharSequence label, Runnable action) { return button(label, action, false, false); }

    /** Black or white, whichever reads better on the accent. */
    private int onAccent() {
        return onAccent;
    }

    private TextView button(CharSequence label, Runnable action, boolean filled, boolean keepOpen) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            TextView b = new TextView(ctx);
            b.setText(label);
            b.setTextSize(14);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(18), dp(10), dp(18), dp(10));
            b.setMinHeight(dp(48)); // A10: 48dp touch target
            b.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                }
            });
            b.setTextColor(filled ? onAccent() : sub);
            if (filled) b.setBackground(round(accent, 24));
            b.setOnClickListener(v -> {
                if (!keepOpen) dismiss();
                if (action != null) action.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (hasButtons) lp.setMarginStart(dp(8));
            buttons.addView(b, lp);
            buttons.setVisibility(View.VISIBLE);
            hasButtons = true;
            return b;
        });
    }

    public IeDialog cancelable(boolean c) {
        dialog.setCancelable(c);
        dialog.setCanceledOnTouchOutside(c);
        return this;
    }

    public IeDialog onDismiss(Runnable r) { onDismiss = r; return this; }

    /** What the ✕, Back and a tap outside do besides closing (e.g. the same as Cancel). */
    public IeDialog onClose(Runnable r) { onClose = r; return this; }

    public Dialog show() {
        dialog.setContentView(card);
        dialog.setOnCancelListener(x -> { if (onClose != null) onClose.run(); });
        dialog.setOnDismissListener(x -> { if (onDismiss != null) onDismiss.run(); });
        try {
            dialog.show();
        } catch (Throwable t) {
            try { dialog.dismiss(); } catch (Throwable ignored) { }
            android.util.Log.e("InstaEclipse", "dialog failed to show", t);
            return dialog;
        }
        Window w = dialog.getWindow();
        if (w != null) {
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                    () -> w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)));
            w.setLayout((int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }

    public void dismiss() {
        try { if (dialog.isShowing()) dialog.dismiss(); } catch (Throwable ignored) {}
    }

    public boolean isShowing() { return dialog.isShowing(); }

    public Dialog dialog() { return dialog; }
}
