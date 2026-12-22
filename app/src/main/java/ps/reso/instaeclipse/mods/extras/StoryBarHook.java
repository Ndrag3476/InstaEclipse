package ps.reso.instaeclipse.mods.extras;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.ui.seekbar.StoryBarArt;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * The Characters design on the story progress bar. Instagram's SegmentedProgressBar draws its
 * segments with plain rounded rectangles: we let it draw them into a recording canvas, keep its grey
 * tracks as they are, and paint the played parts (and the playing tip) in the design's simple look.
 * Anything we don't recognise is replayed untouched, so Instagram's own animations still show.
 */
public final class StoryBarHook {

    private static final String TAG = "(InstaEclipse | StoryBar): ";
    private static final String BAR_CLASS = "com.instagram.ui.widget.segmentedprogressbar.SegmentedProgressBar";

    private static final Map<View, StoryBarArt> ARTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Recorder REC = new Recorder();
    private static final Map<View, Boolean> ROOMY = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean loggedDraw, loggedFailure, loggedRoom;

    public void install(ClassLoader cl) {
        try {
            Class<?> bar = cl.loadClass(BAR_CLASS);
            Method onDraw = bar.getDeclaredMethod("onDraw", Canvas.class);
            XposedBridge.hookMethod(onDraw, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int style = FeatureFlags.seekBarDesign(FeatureFlags.seekBarStory);
                    if (style <= 0 || !(param.args[0] instanceof Canvas)) return;
                    JitGuard.tick(param.method);
                    View v = (View) param.thisObject;
                    Canvas real = (Canvas) param.args[0];
                    try {
                        REC.begin(real);
                        XposedBridge.invokeOriginalMethod(param.method, v, new Object[]{REC});
                        paint(v, real, style);
                        param.setResult(null);
                    } catch (Throwable t) {
                        if (!loggedFailure) {
                            loggedFailure = true;
                            ModuleLog.line(TAG + "draw failed, using Instagram's bar: " + t);
                        }
                    } finally {
                        REC.end();
                    }
                }
            });
            ModuleLog.line(TAG + "✅ " + BAR_CLASS + ".onDraw");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    private static void paint(View v, Canvas c, int style) {
        List<Op> ops = REC.ops;
        // Played parts are painted fully opaque; tracks are see-through. A shader means one of
        // Instagram's own effects is running: show it as it is.
        boolean plain = !ops.isEmpty();
        for (Op o : ops) if (o.bitmap == null && o.paint.getShader() != null) plain = false;
        if (!plain) {
            for (Op o : ops) o.replay(c);
            return;
        }
        List<RectF> filled = new ArrayList<>();
        float barL = Float.MAX_VALUE, barR = -Float.MAX_VALUE, radius = 0f;
        float headX = Float.NaN, headY = 0f;
        int dir = 1;
        Op track = null;
        for (Op o : ops) {
            if (o.bitmap != null) continue;
            barL = Math.min(barL, o.rect.left);
            barR = Math.max(barR, o.rect.right);
            if (o.paint.getAlpha() < 250) {
                track = o;
                continue;
            }
            radius = o.rx;
            filled.add(o.rect);
            // The playing segment's played part is narrower than its track, which was drawn just before it.
            if (track != null && Math.abs(track.rect.top - o.rect.top) < 0.5f && o.rect.width() < track.rect.width() - 0.5f) {
                boolean rtl = o.rect.left > track.rect.left + 0.5f && Math.abs(o.rect.right - track.rect.right) < 0.5f;
                dir = rtl ? -1 : 1;
                headX = rtl ? o.rect.left : o.rect.right;
                headY = o.rect.centerY();
            }
            track = null;
        }
        // Grey tracks first, then the design, then Instagram's sparkles on top.
        for (Op o : ops) if (o.bitmap == null && o.paint.getAlpha() < 250) o.replay(c);
        StoryBarArt art = ARTS.get(v);
        if (art == null || art.style() != style) ARTS.put(v, art = new StoryBarArt(style));
        float dp = v.getResources().getDisplayMetrics().density;
        makeRoom(v, dp);
        float t = ValueAnimator.areAnimatorsEnabled() ? SystemClock.uptimeMillis() / 1000f : 0f;
        art.draw(c, filled, radius, barL, barR, headX, headY, dir, dp, t);
        for (Op o : ops) if (o.bitmap != null) o.replay(c);
        if (!loggedDraw) {
            loggedDraw = true;
            ModuleLog.line(TAG + "first draw: style " + style + ", parts " + ops.size() + ", played " + filled.size()
                    + ", bar " + v.getWidth() + "x" + v.getHeight());
        }
    }

    /**
     * The bar view is only as tall as the line (4 px), so the needle, ink drop or glint would be cut
     * off. Grow it the same amount up and down with negative margins, so the line stays where it was
     * (Instagram centres the line in the view). If the line moves anyway, put the view back.
     */
    private static void makeRoom(View v, float dp) {
        if (ROOMY.containsKey(v)) return;
        ROOMY.put(v, Boolean.TRUE);
        int h = v.getHeight(), need = Math.round(22f * dp);
        if (h <= 0 || h >= need || !(v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
        int extra = (need - h) / 2;
        v.post(() -> {
            try {
                ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                int[] at = new int[2];
                v.getLocationInWindow(at);
                final float before = at[1] + v.getHeight() / 2f;
                final int top = m.topMargin, bottom = m.bottomMargin, height = m.height;
                m.topMargin = top - extra;
                m.bottomMargin = bottom - extra;
                m.height = h + 2 * extra;
                v.setLayoutParams(m);
                v.post(() -> {
                    int[] now = new int[2];
                    v.getLocationInWindow(now);
                    float after = now[1] + v.getHeight() / 2f;
                    if (Math.abs(after - before) > 1.5f) {
                        m.topMargin = top;
                        m.bottomMargin = bottom;
                        m.height = height;
                        v.setLayoutParams(m);
                        ModuleLog.line(TAG + "no room around the bar in " + v.getParent().getClass().getName() + ", drawing in its own line");
                    } else if (!loggedRoom) {
                        loggedRoom = true;
                        ModuleLog.line(TAG + "bar grown to " + v.getHeight() + " px in " + v.getParent().getClass().getName());
                    }
                });
            } catch (Throwable t) {
                ModuleLog.line(TAG + "room: " + t);
            }
        });
    }

    /** One draw call Instagram made: a rounded rectangle or a bitmap. */
    private static final class Op {
        RectF rect;
        float rx, ry;
        Paint paint;
        Bitmap bitmap;
        Rect src;
        float bx, by;

        void replay(Canvas c) {
            if (bitmap == null) c.drawRoundRect(rect, rx, ry, paint);
            else if (rect == null) c.drawBitmap(bitmap, bx, by, paint);
            else c.drawBitmap(bitmap, src, rect, paint);
        }
    }

    /** A canvas that writes down the bar's draw calls instead of drawing them. */
    private static final class Recorder extends Canvas {
        final List<Op> ops = new ArrayList<>();
        private Canvas real;

        void begin(Canvas c) {
            ops.clear();
            real = c;
        }

        void end() {
            real = null;
        }

        private Paint copy(Paint p) {
            return p == null ? null : new Paint(p);
        }

        @Override
        public int getWidth() {
            return real != null ? real.getWidth() : super.getWidth();
        }

        @Override
        public int getHeight() {
            return real != null ? real.getHeight() : super.getHeight();
        }

        @Override
        public boolean isHardwareAccelerated() {
            return real != null && real.isHardwareAccelerated();
        }

        @Override
        public void drawRoundRect(RectF r, float rx, float ry, Paint p) {
            Op o = new Op();
            o.rect = new RectF(r);
            o.rx = rx;
            o.ry = ry;
            o.paint = copy(p);
            ops.add(o);
        }

        @Override
        public void drawRoundRect(float l, float t, float r, float b, float rx, float ry, Paint p) {
            drawRoundRect(new RectF(l, t, r, b), rx, ry, p);
        }

        @Override
        public void drawBitmap(Bitmap bm, float x, float y, Paint p) {
            Op o = new Op();
            o.bitmap = bm;
            o.bx = x;
            o.by = y;
            o.paint = copy(p);
            ops.add(o);
        }

        @Override
        public void drawBitmap(Bitmap bm, Rect src, RectF dst, Paint p) {
            Op o = new Op();
            o.bitmap = bm;
            o.src = src == null ? null : new Rect(src);
            o.rect = new RectF(dst);
            o.paint = copy(p);
            ops.add(o);
        }

        @Override
        public void drawBitmap(Bitmap bm, Rect src, Rect dst, Paint p) {
            drawBitmap(bm, src, new RectF(dst), p);
        }
    }
}
