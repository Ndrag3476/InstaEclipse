package ps.reso.instaeclipse.utils.dialog;

import android.content.Context;
import android.text.format.DateFormat;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormatSymbols;
import java.util.Calendar;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.feature.FocusSchedule;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.toast.IeToast;

/** The focus schedule and Reels limit pickers, the same in the app and in Instagram. */
public final class LimitDialogs {
    public static final int MAX_REELS = 999, MAX_MINUTES = 600, MAX_BREAK = 720;

    private LimitDialogs() { }

    // ── Focus schedule ──

    public static String scheduleLabel(Context c, String saved) {
        FocusSchedule s = FocusSchedule.parse(saved);
        String title = I18n.t(c, R.string.ig_focus_schedule);
        if (s == null) return title;
        if (s.isActive(Calendar.getInstance())) return title + " · " + I18n.t(c, R.string.ig_focus_schedule_until, time(c, s.to));
        return title + " · " + time(c, s.from) + " - " + time(c, s.to);
    }

    /** @param save gets the new schedule, or "" for none; not called while one is running */
    public static void schedule(Context c, String saved, Consumer<String> save) {
        FocusSchedule s = FocusSchedule.parse(saved);
        if (s != null && s.isActive(Calendar.getInstance())) {
            IeToast.makeText(c, I18n.t(c, R.string.ig_focus_schedule_until, time(c, s.to)), Toast.LENGTH_SHORT).show();
            return;
        }
        int[] v = s == null ? new int[]{FocusSchedule.WEEKDAYS, 9 * 60, 17 * 60} : new int[]{s.days, s.from, s.to};
        IeDialog d = new IeDialog(c).title(I18n.t(c, R.string.ig_focus_schedule)).message(I18n.t(c, R.string.ig_focus_schedule_desc));

        LinearLayout days = new LinearLayout(c);
        String[] names = new DateFormatSymbols().getShortWeekdays();
        int first = Calendar.getInstance().getFirstDayOfWeek();
        for (int i = 0; i < 7; i++) {
            int day = (first - 1 + i) % 7 + 1;
            TextView chip = new TextView(c);
            chip.setText(names[day]);
            chip.setTextSize(12);
            chip.setSingleLine();
            chip.setGravity(Gravity.CENTER);
            Runnable paint = () -> {
                boolean on = (v[0] & 1 << (day - 1)) != 0;
                chip.setBackground(d.round(on ? d.accent : d.field, 20));
                chip.setTextColor(on ? d.bg : d.text);
                chip.setSelected(on);
            };
            paint.run();
            chip.setOnClickListener(x -> { v[0] ^= 1 << (day - 1); paint.run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, d.dp(44), 1);
            lp.setMargins(d.dp(2), d.dp(6), d.dp(2), d.dp(6));
            days.addView(chip, lp);
        }
        LinearLayout times = new LinearLayout(c);
        times.addView(timeField(c, d, R.string.ig_focus_schedule_from, v, 1), new LinearLayout.LayoutParams(0, d.dp(56), 1));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, d.dp(56), 1);
        gap.setMarginStart(d.dp(8));
        times.addView(timeField(c, d, R.string.ig_focus_schedule_to, v, 2), gap);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(days);
        box.addView(times);
        d.view(box);

        if (s != null) d.secondary(I18n.t(c, R.string.ig_off), () -> save.accept(""));
        else d.secondary(I18n.t(c, R.string.ig_dialog_cancel), null);
        d.primary(I18n.t(c, R.string.ig_profile_spoofer_save), () -> {
            FocusSchedule n = new FocusSchedule(v[0], v[1], v[2]);
            if (n.isValid()) save.accept(n.save());
            else IeToast.makeText(c, I18n.t(c, R.string.ig_focus_schedule_invalid), Toast.LENGTH_LONG).show();
        });
        d.show();
    }

    private static TextView timeField(Context c, IeDialog d, int label, int[] v, int at) {
        TextView t = new TextView(c);
        Runnable show = () -> t.setText(I18n.t(c, label) + "  " + time(c, v[at]));
        show.run();
        t.setTextColor(d.text);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setBackground(d.round(d.field, 14));
        t.setOnClickListener(x -> pickTime(c, label, v[at], picked -> { v[at] = picked; show.run(); }));
        return t;
    }

    /** Hour and minute to type; the cursor moves on by itself. */
    private static void pickTime(Context c, int title, int now, IntConsumer save) {
        IeDialog d = new IeDialog(c).title(I18n.t(c, title));
        boolean day24 = DateFormat.is24HourFormat(c);
        boolean[] pm = {now >= 12 * 60};
        int hour = now / 60;
        EditText h = timeBox(d, day24 ? hour : (hour + 11) % 12 + 1), m = timeBox(d, now % 60);
        h.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void afterTextChanged(Editable s) { if (s.length() == 2 && h.hasFocus()) m.requestFocus(); }
        });
        TextView colon = new TextView(d.ctx);
        colon.setText(":");
        colon.setTextSize(34);
        colon.setTextColor(d.sub);
        colon.setGravity(Gravity.CENTER);

        LinearLayout row = new LinearLayout(d.ctx);
        row.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, d.dp(10), 0, d.dp(10));
        row.addView(h, new LinearLayout.LayoutParams(d.dp(88), d.dp(72)));
        row.addView(colon, new LinearLayout.LayoutParams(d.dp(28), d.dp(72)));
        row.addView(m, new LinearLayout.LayoutParams(d.dp(88), d.dp(72)));
        if (!day24) {
            String[] names = new DateFormatSymbols().getAmPmStrings();
            TextView half = stepButton(d, names[pm[0] ? 1 : 0], () -> { });
            half.setTextSize(16);
            half.setOnClickListener(x -> { pm[0] = !pm[0]; half.setText(names[pm[0] ? 1 : 0]); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(d.dp(64), d.dp(56));
            lp.setMarginStart(d.dp(12));
            row.addView(half, lp);
        }
        d.view(row);
        d.secondary(I18n.t(c, R.string.ig_dialog_cancel), null);
        d.primary(I18n.t(c, R.string.ig_profile_spoofer_save), () ->
                save.accept(minuteOfDay(value(h, 0), value(m, 0), day24, pm[0])));
        d.show();
    }

    private static EditText timeBox(IeDialog d, int value) {
        EditText e = bigNumber(d, String.format(java.util.Locale.getDefault(), "%02d", value), 2);
        e.setBackground(d.round(d.field, 18));
        return e;
    }

    /** Too large a number becomes the last hour or minute. */
    static int minuteOfDay(int hour, int minute, boolean day24, boolean pm) {
        int h = day24 ? Math.min(hour, 23) : Math.min(Math.max(hour, 1), 12) % 12 + (pm ? 12 : 0);
        return h * 60 + Math.min(minute, 59);
    }

    private static String time(Context c, int minutes) {
        Calendar at = Calendar.getInstance();
        at.set(Calendar.HOUR_OF_DAY, minutes / 60);
        at.set(Calendar.MINUTE, minutes % 60);
        return DateFormat.getTimeFormat(c).format(at.getTime());
    }

    // ── Reels limit ──

    public static String countLabel(Context c, int reels) {
        return I18n.t(c, R.string.ig_reels_limit_count_label) + " · " + reels;
    }

    public static String minutesLabel(Context c, int minutes) {
        return I18n.t(c, R.string.ig_reels_limit_time_label) + " · " + I18n.t(c, R.string.ig_minutes, minutes);
    }

    public static String breakLabel(Context c, int minutes) {
        return I18n.t(c, R.string.ig_reels_break) + " · " + I18n.t(c, R.string.ig_minutes, minutes);
    }

    /** A number to type, with a minus and a plus next to it. Kept between 1 and {@code max}. */
    public static void number(Context c, int title, boolean minutes, int now, int max, int step, IntConsumer save) {
        IeDialog d = new IeDialog(c).title(I18n.t(c, title));
        EditText field = bigNumber(d, String.valueOf(now), String.valueOf(max).length());
        field.setContentDescription(I18n.t(c, title));

        LinearLayout row = new LinearLayout(d.ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, d.dp(10), 0, d.dp(10));
        row.addView(stepButton(d, "−", () -> step(field, -step, max)), new LinearLayout.LayoutParams(d.dp(56), d.dp(56)));
        row.addView(field, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(stepButton(d, "+", () -> step(field, step, max)), new LinearLayout.LayoutParams(d.dp(56), d.dp(56)));
        d.view(row);
        if (minutes) {
            TextView unit = new TextView(d.ctx);
            unit.setText(I18n.t(c, R.string.ig_minutes_unit));
            unit.setTextColor(d.sub);
            unit.setTextSize(14);
            unit.setGravity(Gravity.CENTER);
            d.view(unit);
        }
        d.secondary(I18n.t(c, R.string.ig_dialog_cancel), null);
        d.primary(I18n.t(c, R.string.ig_profile_spoofer_save), () -> save.accept(clamp(value(field, now), max)));
        d.show();
    }

    private static EditText bigNumber(IeDialog d, String value, int digits) {
        EditText field = new EditText(d.ctx);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(digits)});
        field.setText(value);
        field.setSelectAllOnFocus(true);
        field.setSingleLine();
        field.setGravity(Gravity.CENTER);
        field.setTextColor(d.text);
        field.setTextSize(34);
        field.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        field.setBackground(null);
        return field;
    }

    private static TextView stepButton(IeDialog d, String sign, Runnable onTap) {
        TextView b = new TextView(d.ctx);
        b.setText(sign);
        b.setTextSize(26);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(d.accent);
        b.setBackground(d.round(d.field, 28));
        b.setOnClickListener(v -> onTap.run());
        return b;
    }

    /** 1, 5, 10, 15: from 1 the first step of 5 lands on 5, not on 6. */
    static int stepped(int value, int by, int max) {
        int size = Math.abs(by);
        int next = by > 0 ? (value / size + 1) * size : ((value + size - 1) / size - 1) * size;
        return clamp(next, max);
    }

    private static void step(EditText field, int by, int max) {
        field.setText(String.valueOf(stepped(value(field, 1), by, max)));
        field.setSelection(field.length());
    }

    private static int value(EditText field, int fallback) {
        try {
            return Integer.parseInt(field.getText().toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int clamp(int value, int max) {
        return Math.max(1, Math.min(max, value));
    }
}
