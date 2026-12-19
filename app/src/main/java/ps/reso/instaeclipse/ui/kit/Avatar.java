package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

import ps.reso.instaeclipse.ui.glass.Appearance;

/**
 * A person's round picture: their first letter on a colour of the theme picked from the name
 * (so the same person always gets the same colour), replaced by the real picture once it loads.
 */
public final class Avatar {

    private static final int[][] PAIRS = {
            {com.google.android.material.R.attr.colorPrimaryContainer, com.google.android.material.R.attr.colorOnPrimaryContainer},
            {com.google.android.material.R.attr.colorSecondaryContainer, com.google.android.material.R.attr.colorOnSecondaryContainer},
            {com.google.android.material.R.attr.colorTertiaryContainer, com.google.android.material.R.attr.colorOnTertiaryContainer},
    };

    private Avatar() {}

    /** A round view for {@code name} ("@" and dots are skipped for the letter), loading {@code url} if given. */
    public static ImageView view(@NonNull Context ctx, @Nullable String name, @Nullable String url) {
        ImageView v = new ImageView(ctx);
        show(v, name, url);
        return v;
    }

    /** Puts {@code name}'s letter in {@code v}, then the picture at {@code url} when it loads. */
    public static void show(@NonNull ImageView v, @Nullable String name, @Nullable String url) {
        round(v);
        v.setImageTintList(null);
        v.setImageDrawable(letter(v.getContext(), name));
        if (url != null) ps.reso.instaeclipse.utils.ui.AvatarLoader.load(url, v);
    }

    /** Clips {@code v} to a circle and fills it. */
    public static void round(@NonNull ImageView v) {
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        v.setClipToOutline(true);
    }

    /** The letter picture alone. */
    public static Drawable letter(@NonNull Context ctx, @Nullable String name) {
        String n = name == null ? "" : name.replaceAll("^[@._\\s]+", "");
        String first = n.isEmpty() ? "?" : n.substring(0, n.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
        int[] pair = PAIRS[Math.floorMod(n.toLowerCase(Locale.ROOT).hashCode(), PAIRS.length)];
        return new Letter(first, Appearance.color(ctx, pair[0]), Appearance.color(ctx, pair[1]));
    }

    private static final class Letter extends Drawable {
        private final String text;
        private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG);

        Letter(String text, int background, int foreground) {
            this.text = text;
            back.setColor(background);
            ink.setColor(foreground);
            ink.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            ink.setTextAlign(Paint.Align.CENTER);
        }

        @Override public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            float r = Math.min(b.width(), b.height()) / 2f;
            c.drawCircle(b.exactCenterX(), b.exactCenterY(), r, back);
            ink.setTextSize(r * 0.95f);
            float y = b.exactCenterY() - (ink.descent() + ink.ascent()) / 2f;
            c.drawText(text, b.exactCenterX(), y, ink);
        }

        @Override public void setAlpha(int alpha) { back.setAlpha(alpha); ink.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { ink.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
