package ps.reso.instaeclipse.mods.extras;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * The main colour of the reel on screen, for the seek bar to wear: a thumbnail of the playing video
 * (a few hundred pixels, never kept) is looked at every second or so. Main thread only.
 */
final class ReelColor {

    private static final int W = 12, H = 20;
    private static final long EVERY_MS = 1200;

    private static float[] color;
    private static long nextAt;
    private static boolean busy, logged;
    private static Bitmap thumb;

    private ReelColor() {}

    /** Red, green and blue, 0..1; null while the reel is black and white or has not been seen yet. */
    static float[] of(View bar) {
        long now = SystemClock.uptimeMillis();
        if (busy || now < nextAt) return color;
        nextAt = now + EVERY_MS;
        try {
            View video = find(bar.getRootView(), new Rect(), new View[1], new int[1]);
            if (thumb == null) thumb = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            if (video instanceof TextureView t) {
                if (t.isAvailable() && t.getBitmap(thumb) != null) read();
            } else if (video instanceof SurfaceView s && s.getHolder().getSurface().isValid()) {
                busy = true;
                PixelCopy.request(s, thumb, result -> {
                    busy = false;
                    if (result == PixelCopy.SUCCESS) read();
                }, new Handler(Looper.getMainLooper()));
            }
        } catch (Throwable t) {
            busy = false;
            nextAt = now + 10_000;
            if (!logged) ModuleLog.line("(InstaEclipse | ReelSeekBar): reel colour not readable: " + t);
            logged = true;
        }
        return color;
    }

    /** The video view with the most of itself on screen: the reels before and after are laid out too. */
    private static View find(View v, Rect r, View[] best, int[] area) {
        if (v.getVisibility() != View.VISIBLE) return best[0];
        if (v instanceof TextureView || v instanceof SurfaceView) {
            int a = v.getGlobalVisibleRect(r) ? r.width() * r.height() : 0;
            if (a > area[0]) {
                area[0] = a;
                best[0] = v;
            }
        } else if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) find(g.getChildAt(i), r, best, area);
        }
        return best[0];
    }

    private static void read() {
        int[] px = new int[W * H];
        thumb.getPixels(px, 0, W, 0, 0, W, H);
        color = main(px);
    }

    /** The strongest hue, not the average: averages of a picture are always mud. */
    static float[] main(int[] px) {
        float[] weight = new float[12], hsv = new float[3];
        float[][] sum = new float[12][3];
        for (int c : px) {
            Color.colorToHSV(c, hsv);
            float w = hsv[1] * hsv[1] * hsv[2];
            if (hsv[1] < 0.18f || hsv[2] < 0.15f) continue;
            int b = (int) (hsv[0] / 30f) % 12;
            weight[b] += w;
            sum[b][0] += w * Color.red(c) / 255f;
            sum[b][1] += w * Color.green(c) / 255f;
            sum[b][2] += w * Color.blue(c) / 255f;
        }
        int best = 0;
        for (int i = 1; i < 12; i++) if (weight[i] > weight[best]) best = i;
        if (weight[best] < px.length * 0.008f) return null;
        float[] c = sum[best];
        float max = Math.max(c[0], Math.max(c[1], c[2])), min = Math.min(c[0], Math.min(c[1], c[2]));
        // Clean it up a little: full brightness, and never a washed out grey.
        float sat = max <= 0f ? 0f : (max - min) / max, want = Math.max(0.55f, Math.min(0.85f, sat * 1.25f)), k = sat <= 0f ? 0f : want / sat;
        for (int i = 0; i < 3; i++) c[i] = 1f - (1f - c[i] / max) * k;
        return c;
    }
}
