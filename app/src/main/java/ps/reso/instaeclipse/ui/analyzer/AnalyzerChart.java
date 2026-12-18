package ps.reso.instaeclipse.ui.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.kit.Ui;

/**
 * The Analyzer's two small charts: new (up) and lost (down) followers per day as bars around a
 * middle line, or the follower count over time as a line. Plain drawing, no chart library.
 */
final class AnalyzerChart extends View {

    private final Paint up = new Paint(Paint.ANTI_ALIAS_FLAG), down = new Paint(Paint.ANTI_ALIAS_FLAG),
            axis = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();
    private int[] gained, lost;
    private long[] times, values;

    AnalyzerChart(Context ctx) {
        super(ctx);
        up.setColor(Appearance.color(ctx, androidx.appcompat.R.attr.colorPrimary));
        down.setColor(Appearance.color(ctx, androidx.appcompat.R.attr.colorError));
        axis.setColor(Appearance.color(ctx, com.google.android.material.R.attr.colorOutlineVariant));
        axis.setStrokeWidth(Ui.dp(ctx, 1));
        label.setColor(Appearance.color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant));
        label.setTextSize(Ui.dp(ctx, 11));
    }

    /** Bars: {@code gained[i]} up and {@code lost[i]} down for day i, oldest first. */
    void bars(int[] gained, int[] lost) {
        this.gained = gained;
        this.lost = lost;
        this.times = null;
        invalidate();
    }

    /** A line through {@code values} at {@code times}, oldest first. */
    void line(long[] times, long[] values) {
        this.times = times;
        this.values = values;
        this.gained = null;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(getContext(), 120));
    }

    @Override
    protected void onDraw(Canvas c) {
        float pad = Ui.dp(getContext(), 4);
        float w = getWidth() - 2 * pad, h = getHeight() - 2 * pad;
        if (gained != null) drawBars(c, pad, w, h);
        else if (times != null && times.length > 0) drawLine(c, pad, w, h);
    }

    private void drawBars(Canvas c, float pad, float w, float h) {
        int n = gained.length, max = 1;
        boolean any = false;
        for (int i = 0; i < n; i++) {
            max = Math.max(max, Math.max(gained[i], lost[i]));
            any |= gained[i] > 0 || lost[i] > 0;
        }
        float mid = pad + h / 2f, slot = w / n, half = h / 2f - Ui.dp(getContext(), 12), r = Ui.dp(getContext(), 2);
        c.drawLine(pad, mid, pad + w, mid, axis);
        for (int i = 0; i < n; i++) {
            float x = pad + i * slot + slot * 0.2f, x2 = pad + (i + 1) * slot - slot * 0.2f;
            if (gained[i] > 0) { bar.set(x, mid - Math.max(r * 2, half * gained[i] / max), x2, mid); c.drawRoundRect(bar, r, r, up); }
            if (lost[i] > 0) { bar.set(x, mid, x2, mid + Math.max(r * 2, half * lost[i] / max)); c.drawRoundRect(bar, r, r, down); }
        }
        if (any) c.drawText(String.valueOf(max), pad, pad + label.getTextSize(), label);
    }

    private void drawLine(Canvas c, float pad, float w, float h) {
        long t0 = times[0], t1 = times[times.length - 1], lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
        for (long v : values) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (hi == lo) { hi++; lo--; }
        float top = pad + label.getTextSize() + Ui.dp(getContext(), 4), bottom = pad + h - Ui.dp(getContext(), 4);
        Path p = new Path();
        for (int i = 0; i < times.length; i++) {
            float x = t1 == t0 ? pad + w / 2f : pad + w * (times[i] - t0) / (float) (t1 - t0);
            float y = bottom - (bottom - top) * (values[i] - lo) / (float) (hi - lo);
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
            if (times.length == 1) c.drawCircle(x, y, Ui.dp(getContext(), 3), up);
        }
        Paint stroke = new Paint(up);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Ui.dp(getContext(), 2));
        stroke.setStrokeJoin(Paint.Join.ROUND);
        c.drawLine(pad, bottom, pad + w, bottom, axis);
        c.drawPath(p, stroke);
        c.drawText(String.valueOf(hi), pad, pad + label.getTextSize(), label);
        String low = String.valueOf(lo);
        c.drawText(low, pad + w - label.measureText(low), bottom - Ui.dp(getContext(), 4), label);
    }
}
