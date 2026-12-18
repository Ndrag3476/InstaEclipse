package ps.reso.instaeclipse.utils.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

/**
 * The small "New" pill shown after the label of features added in the current release.
 *
 * <p>It is a span on the label's own text (not a separate view), so it wraps with the label, can
 * never be pushed off the row, and screen readers read it as part of the label. The default
 * yellow fill with near-black text has contrast 13.9:1 (WCAG AA needs 4.5:1); the companion's
 * Glass mode passes the palette's inverse surface pair instead (prototype .new-pill).
 */
public final class NewBadge {
    public static final int FILL = 0xFFFFD60A;
    public static final int TEXT = 0xFF1C1C1E;

    private NewBadge() {}

    /**
     * Runs {@code seen} once, the first time at least half of {@code row} is on screen (checked
     * before each frame while it is attached, so scrolling to it counts). Nothing else changes:
     * the pill stays on this row until the list is drawn again.
     */
    public static void onceOnScreen(android.view.View row, Runnable seen) {
        row.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            private android.view.ViewTreeObserver.OnPreDrawListener check;
            private boolean done;

            @Override public void onViewAttachedToWindow(android.view.View v) {
                if (done || check != null) return;
                check = () -> {
                    android.graphics.Rect r = new android.graphics.Rect();
                    if (!done && v.isShown() && v.getHeight() > 0 && v.getGlobalVisibleRect(r)
                            && r.height() * 2 >= v.getHeight()) {
                        done = true;
                        v.post(() -> stop(v));
                        seen.run();
                    }
                    return true;
                };
                v.getViewTreeObserver().addOnPreDrawListener(check);
            }

            @Override public void onViewDetachedFromWindow(android.view.View v) {
                stop(v);
            }

            private void stop(android.view.View v) {
                if (check == null) return;
                v.getViewTreeObserver().removeOnPreDrawListener(check);
                check = null;
            }
        });
    }

    /** True when {@code text} already carries the pill. */
    public static boolean has(CharSequence text) {
        return text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), Pill.class).length > 0;
    }

    /** {@code label + " " + badgeText} with the badge text drawn as a pill. */
    public static CharSequence append(CharSequence label, String badgeText, float density) {
        return append(label, badgeText, density, FILL, TEXT);
    }

    /** Same pill with caller-resolved colors (e.g. the active palette's inverse pair). */
    public static CharSequence append(CharSequence label, String badgeText, float density,
                                      int fillColor, int textColor) {
        SpannableStringBuilder b = new SpannableStringBuilder(label == null ? "" : label);
        b.append(' ');
        int start = b.length();
        b.append(badgeText);
        b.setSpan(new Pill(density, fillColor, textColor), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    static final class Pill extends ReplacementSpan {
        private final float d;
        private final int fillColor;
        private final int textColor;

        Pill(float density, int fillColor, int textColor) {
            d = density;
            this.fillColor = fillColor;
            this.textColor = textColor;
        }

        private Paint textPaint(Paint base) {
            Paint p = new Paint(base);
            p.setTextSize(base.getTextSize() * 0.68f);
            p.setTypeface(Typeface.create(base.getTypeface(), Typeface.BOLD));
            p.setColor(textColor);
            p.setAntiAlias(true);
            return p;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            return Math.round(textPaint(paint).measureText(text, start, end) + 12 * d);
        }

        @Override
        public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            Paint tp = textPaint(paint);
            float w = tp.measureText(text, start, end) + 12 * d;
            Paint.FontMetrics m = tp.getFontMetrics();
            float h = (m.descent - m.ascent) + 4 * d;
            float centre = y + (paint.getFontMetrics().ascent + paint.getFontMetrics().descent) / 2f;
            RectF r = new RectF(x + 2 * d, centre - h / 2f, x + w - 2 * d, centre + h / 2f);
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(fillColor);
            c.drawRoundRect(r, h / 2f, h / 2f, fill);
            c.drawText(text, start, end, x + 6 * d, centre - (m.ascent + m.descent) / 2f, tp);
        }
    }
}
