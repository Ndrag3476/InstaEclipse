package ps.reso.instaeclipse.ui.seekbar;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.PrefsSyncProvider;

/**
 * "Your picture": a picture or GIF the user picked from the gallery rides the bar (and plays on
 * refresh, likes and stories) instead of one of our drawings. The companion keeps one small file
 * ({@link #FILE}); Instagram copies it through {@link PrefsSyncProvider} and decodes it scaled down,
 * so only a frame of about {@link #MAX_PX} pixels is ever in memory, never the full photo.
 */
public final class CustomCharacter {

    /** The design number of "Your picture". */
    public static final int STYLE = 20;
    /** Settings key: when the picture last changed (seconds), 0 when there is none. */
    public static final String PREF = "characterPicture";
    public static final String FILE = "character_picture";
    /** Longest side of the decoded picture. */
    static final int MAX_PX = 160;
    /** Biggest GIF we keep as it is (still pictures are always shrunk). */
    public static final int MAX_ANIMATED_BYTES = 3 * 1024 * 1024;
    private static final int MAX_INPUT_BYTES = 24 * 1024 * 1024;

    private static volatile Drawable current;
    private static volatile int loadedStamp, stamp;
    private static volatile boolean loading;
    private static volatile long retryAt;

    private CustomCharacter() {}

    /** The current picture stamp from the settings (both processes keep it up to date). */
    public static void stamp(int value) {
        stamp = value;
    }

    /** The picture to draw, or null while it loads or when there is none (then the plain bar shows). */
    @Nullable
    public static Drawable drawable() {
        int want = stamp;
        if (want == 0) return null;
        if (want == loadedStamp) return current;
        if (!loading && SystemClock.uptimeMillis() >= retryAt) {
            loading = true;
            new Thread(() -> load(want), "IE-character").start();
        }
        return current;
    }

    private static void load(int want) {
        Drawable d = null;
        try {
            Context ctx = ps.reso.instaeclipse.compat.AndroidAppHelper.currentApplication();
            if (ctx != null) {
                File f;
                if (CommonUtils.MY_PACKAGE_NAME.equals(ctx.getPackageName())) {
                    f = new File(ctx.getFilesDir(), FILE);
                } else {
                    // Written next to it and swapped in: a GIF that is playing keeps reading the old file.
                    f = new File(ctx.getCacheDir(), "ie_" + FILE);
                    File part = new File(ctx.getCacheDir(), "ie_" + FILE + ".part");
                    try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(
                            Uri.withAppendedPath(PrefsSyncProvider.URI, FILE), "r");
                         InputStream in = new FileInputStream(pfd.getFileDescriptor());
                         FileOutputStream out = new FileOutputStream(part)) {
                        copy(in, out, MAX_ANIMATED_BYTES + 1);
                    }
                    if (!part.renameTo(f)) throw new java.io.IOException("rename");
                }
                if (f.length() > 0) d = decode(ImageDecoder.createSource(f));
            }
        } catch (Throwable t) {
            android.util.Log.w("InstaEclipse", "character picture: " + t);
        }
        Drawable done = d;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (done instanceof AnimatedImageDrawable a) {
                a.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) a.start();
            }
            Drawable old = current;
            current = done;
            if (old instanceof AnimatedImageDrawable a && old != done) a.stop();
            if (done != null) loadedStamp = want;
            else retryAt = SystemClock.uptimeMillis() + 30_000;
            loading = false;
        });
    }

    /** Decodes a picture with its longest side at most {@link #MAX_PX}; GIFs stay animated. */
    static Drawable decode(ImageDecoder.Source src) throws java.io.IOException {
        Drawable d = ImageDecoder.decodeDrawable(src, (dec, info, s) -> {
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);   // also fine on software canvases
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float k = Math.min(1f, MAX_PX / (float) Math.max(1, Math.max(w, h)));
            if (k < 1f) dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
        });
        d.setBounds(0, 0, Math.max(1, d.getIntrinsicWidth()), Math.max(1, d.getIntrinsicHeight()));
        return d;
    }

    /**
     * Companion side: checks and stores the picked picture. Still pictures are shrunk and saved as
     * PNG; a GIF or animated WebP is kept as it is when small enough. Returns 0 on success, or a
     * string resource saying what was wrong.
     */
    public static int save(Context ctx, Uri uri) {
        File tmp = new File(ctx.getFilesDir(), FILE + ".part");
        try {
            try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                if (in == null) return ps.reso.instaeclipse.R.string.sb_pic_failed;
                copy(in, out, MAX_INPUT_BYTES);
            }
            Drawable d = decode(ImageDecoder.createSource(tmp));
            if (d instanceof AnimatedImageDrawable) {
                if (tmp.length() > MAX_ANIMATED_BYTES) return ps.reso.instaeclipse.R.string.sb_pic_too_big;
            } else {
                Bitmap b = Bitmap.createBitmap(d.getIntrinsicWidth(), d.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
                d.draw(new Canvas(b));
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.PNG, 100, png);
                b.recycle();
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    png.writeTo(out);
                }
            }
            File dest = new File(ctx.getFilesDir(), FILE);
            if (!tmp.renameTo(dest)) return ps.reso.instaeclipse.R.string.sb_pic_failed;
            return 0;
        } catch (TooBig e) {
            return ps.reso.instaeclipse.R.string.sb_pic_too_big;
        } catch (Throwable t) {
            android.util.Log.w("InstaEclipse", "character picture save: " + t);
            return ps.reso.instaeclipse.R.string.sb_pic_failed;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** Whether the companion has a picture saved. */
    public static boolean has(Context ctx) {
        return new File(ctx.getFilesDir(), FILE).length() > 0;
    }

    private static final class TooBig extends java.io.IOException {}

    private static void copy(InputStream in, java.io.OutputStream out, int max) throws java.io.IOException {
        byte[] buf = new byte[16384];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) throw new TooBig();
            out.write(buf, 0, n);
        }
    }

    // ---- drawing ----

    /**
     * Draws the picture centred on (cx, cy), {@code h} tall (width follows the picture), or a
     * plain white dot while there is none.
     */
    static void draw(Canvas c, float cx, float cy, float h, android.graphics.Paint dotPaint) {
        Drawable d = drawable();
        if (d == null) {
            dotPaint.setShader(null);
            dotPaint.setStyle(android.graphics.Paint.Style.FILL);
            dotPaint.setColor(0xFFFFFFFF);
            c.drawCircle(cx, cy, h * 0.22f, dotPaint);
            return;
        }
        int iw = Math.max(1, d.getIntrinsicWidth()), ih = Math.max(1, d.getIntrinsicHeight());
        float k = h / ih;
        float w = iw * k;
        if (w > h * 2f) {          // very wide pictures: keep them to twice the height
            k = h * 2f / iw;
            w = h * 2f;
        }
        int n = c.save();
        c.translate(cx - w / 2f, cy - ih * k / 2f);
        c.scale(k, k);
        d.draw(c);
        c.restoreToCount(n);
    }
}
