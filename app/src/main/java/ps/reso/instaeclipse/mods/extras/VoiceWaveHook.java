package ps.reso.instaeclipse.mods.extras;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;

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
 * The voice message recording wave in the Characters design (on Instagram 459 the sent bubbles'
 * wave is drawn by Compose inside the chat list, so only the recording bar uses this view).
 * Instagram's VoiceVisualizer draws its wave as plain
 * round lines: once for the whole wave, then again for the played part under a clip. We run its
 * onDraw into a recording canvas, then paint every bar as a lit capsule (soft shadow, rounded
 * shading, a glint), the played bars in the design's colours, and a glossy pearl riding the
 * playing point. While it plays, the bars around the pearl bounce with a little squash and stretch.
 * The scrub handle and anything we don't know are replayed as Instagram drew them.
 */
public final class VoiceWaveHook {

    private static final String TAG = "(InstaEclipse | VoiceWave): ";
    private static final String VIEW = "com.facebook.xapp.messaging.feature.audiomessage.waveforms.VoiceVisualizer";
    private static final long MOVE_MS = 450;

    private static final Recorder REC = new Recorder();
    private static final Map<View, float[]> HEADS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Paint SHADOW = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint BODY = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint SHADE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint GLINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint PEARL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Matrix M = new Matrix();
    private static LinearGradient shade;
    private static float shadeW;
    private static PowerManager pm;
    private static volatile boolean loggedDraw, loggedFailure;

    static {
        for (Paint p : new Paint[]{SHADOW, BODY, SHADE, GLINT}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
    }

    public void install(ClassLoader cl) {
        try {
            Class<?> wave = cl.loadClass(VIEW);
            Method onDraw = wave.getDeclaredMethod("onDraw", Canvas.class);
            XposedBridge.hookMethod(onDraw, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int style = FeatureFlags.seekBarDesign(FeatureFlags.seekBarVoice);
                    if (style <= 0 || !(param.args[0] instanceof Canvas)) return;
                    JitGuard.tick(param.method);
                    View v = (View) param.thisObject;
                    Canvas real = (Canvas) param.args[0];
                    try {
                        REC.begin(real);
                        XposedBridge.invokeOriginalMethod(param.method, v, new Object[]{REC});
                        REC.end();
                        paint(v, real, style, REC.ops, false);
                        param.setResult(null);
                    } catch (Throwable t) {
                        REC.end();
                        if (!loggedFailure) {
                            loggedFailure = true;
                            ModuleLog.line(TAG + "draw failed, using Instagram's wave: " + t);
                        }
                    }
                }
            });
            ModuleLog.line(TAG + "✅ " + VIEW + ".onDraw");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    /**
     * Draws a made-up wave the same way, for the live preview in the app: {@code halves} are the bars'
     * half heights around {@code cy}, every {@code stride} from {@code left}; {@code headX} is the
     * playing point, or NaN while recording.
     */
    public static void preview(View v, Canvas c, int style, float left, float stride, float cy, float[] halves,
                               float barW, int color, float headX) {
        List<Op> ops = new ArrayList<>();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(barW);
        p.setColor(color);
        for (int pass = 0; pass < (Float.isNaN(headX) ? 1 : 2); pass++) {
            for (int i = 0; i < halves.length; i++) {
                Op o = new Op();
                o.kind = Op.LINE;
                o.x0 = o.x1 = left + i * stride;
                o.y0 = cy - halves[i];
                o.y1 = cy + halves[i];
                o.paint = p;
                if (pass == 1) o.clip = new RectF(0f, 0f, headX, v.getHeight());
                ops.add(o);
            }
            if (pass == 0) {                                   // ends the first run, as Instagram's played pass does
                Op gap = new Op();
                gap.kind = Op.RECT;
                gap.paint = new Paint();
                gap.paint.setColor(0);
                ops.add(gap);
            }
        }
        paint(v, c, style, ops, true);
    }

    private static void paint(View v, Canvas c, int style, List<Op> ops, boolean preview) {
        // The first run of plain lines is the whole wave; lines drawn later under a clip are the
        // played part, and the clip's right edge is the playing point.
        List<Op> bars = new ArrayList<>();
        float headX = Float.NaN;
        boolean inFirst = false, firstDone = false;
        for (Op o : ops) {
            boolean bar = o.kind == Op.LINE && o.paint.getMaskFilter() == null && Math.abs(o.x0 - o.x1) < 0.5f;
            if (bar && !firstDone) {
                bars.add(o);
                inFirst = true;
            } else if (inFirst) {
                firstDone = true;
            }
            if (bar && firstDone && o.clip != null) headX = o.clip.right;
        }
        if (bars.isEmpty()) {
            for (Op o : ops) o.replay(c);
            return;
        }
        // No played pass means the wave is recording (or Instagram shows it all as one colour):
        // colour every bar and let the pearl ride the newest bar, at the right end.
        boolean recording = Float.isNaN(headX);
        float sig = bars.size();
        if (recording) {
            headX = -Float.MAX_VALUE;
            for (Op o : bars) {
                headX = Math.max(headX, o.x0);
                sig += Math.abs(o.y1 - o.y0) * 0.01f;
            }
        }
        float dp = v.getResources().getDisplayMetrics().density;
        long now = SystemClock.uptimeMillis();
        float[] last = HEADS.get(v);
        if (last == null) HEADS.put(v, last = new float[]{Float.NaN, 0f, 0f});
        boolean moved = recording ? Math.abs(sig - last[2]) > 0.001f
                : !Float.isNaN(last[0]) && Math.abs(headX - last[0]) > 0.3f;
        if (moved) last[1] = now;
        last[0] = headX;
        last[2] = sig;
        boolean anim = moving(v.getContext());
        float play = anim ? Math.max(0f, 1f - (now - (long) last[1]) / (float) MOVE_MS) : 0f;
        float t = anim ? now / 1000f : 0f;

        // Instagram's own background box (only in some layouts) goes first.
        for (Op o : ops) if (o.kind == Op.RECT) o.replay(c);

        int[] pal = StoryBarArt.palette(style);
        float left = bars.get(0).x0, right = bars.get(bars.size() - 1).x0;
        for (Op o : bars) {
            left = Math.min(left, o.x0);
            right = Math.max(right, o.x0);
        }
        float span = Math.max(1f, right - left);
        float stride = bars.size() > 1 ? span / (bars.size() - 1) : 6f * dp;
        float mid = (bars.get(0).y0 + bars.get(0).y1) / 2f;
        for (int i = 0; i < bars.size(); i++) {
            Op o = bars.get(i);
            float w = o.paint.getStrokeWidth();
            float top = Math.min(o.y0, o.y1), bot = Math.max(o.y0, o.y1), cy = (top + bot) / 2f;
            float half = (bot - top) / 2f;
            boolean played = o.x0 <= headX + 0.5f;
            // Bounce: bars near the pearl stretch up and get thinner, then settle (keeps volume).
            float s = 1f;
            if (play > 0f) {
                float d = (o.x0 - headX) / (stride * 2.6f);
                float near = (float) Math.exp(-d * d);
                s = 1f + 0.55f * play * near * (0.55f + 0.45f * (float) Math.sin(t * 13f - i * 0.8f));
            }
            float ww = w / (float) Math.sqrt(s);
            // Stretch only as far as the view lets the round caps and shadow show.
            float room = Math.min(cy, v.getHeight() - cy) - ww / 2f - 2f * dp;
            float hh = Math.max(Math.min(half * s, Math.max(half, room)), w * 0.05f);
            int base = o.paint.getColor();
            int a = played ? 255 : Math.max(110, android.graphics.Color.alpha(base));
            int body = played ? mix(pal[0], pal[1], (o.x0 - left) / span) : base | 0xFF000000;
            if (!played) body = mix(body, 0xFF9AA4B0, 0.15f);
            // Soft shadow: two wider, faint strokes a little below.
            float off = 1.1f * dp;
            SHADOW.setShader(null);
            SHADOW.setColor(0xFF000000);
            SHADOW.setAlpha((int) (26 * a / 255f));
            SHADOW.setStrokeWidth(ww + 2.4f * dp);
            c.drawLine(o.x0, cy - hh + off, o.x0, cy + hh + off * 1.6f, SHADOW);
            SHADOW.setAlpha((int) (44 * a / 255f));
            SHADOW.setStrokeWidth(ww + 0.9f * dp);
            c.drawLine(o.x0, cy - hh + off * 0.6f, o.x0, cy + hh + off, SHADOW);
            // Body.
            BODY.setColor(body);
            BODY.setAlpha(a);
            BODY.setStrokeWidth(ww);
            c.drawLine(o.x0, cy - hh, o.x0, cy + hh, BODY);
            // Rounded shading across the capsule: dark rim, soft light left of centre.
            SHADE.setShader(shader(w));
            M.setScale(ww / w, 1f);
            M.postTranslate(o.x0 - ww, 0f);
            shade.setLocalMatrix(M);
            SHADE.setColor(0xFF000000);
            SHADE.setAlpha(a);
            SHADE.setStrokeWidth(ww);
            c.drawLine(o.x0, cy - hh, o.x0, cy + hh, SHADE);
            // Glint near the top, plus a small bounce light at the bottom.
            if (hh > ww * 0.6f) {
                GLINT.setColor(0xFFFFFFFF);
                GLINT.setAlpha((int) ((played ? 190 : 110) * a / 255f));
                GLINT.setStrokeWidth(Math.max(1f, ww * 0.26f));
                float gx = o.x0 - ww * 0.2f;
                c.drawLine(gx, cy - hh + ww * 0.15f, gx, cy - hh + Math.max(ww * 0.3f, hh * 0.55f), GLINT);
                GLINT.setAlpha((int) ((played ? 70 : 40) * a / 255f));
                c.drawLine(o.x0 + ww * 0.18f, cy + hh - ww * 0.05f, o.x0 + ww * 0.18f, cy + hh - Math.min(hh * 0.3f, ww * 0.4f), GLINT);
            }
            mid = cy;
        }
        boolean handle = false;
        for (Op o : ops) {
            if (o.kind == Op.CIRCLE || (o.kind == Op.LINE && o.paint.getMaskFilter() != null)) {
                handle = true;
                o.replay(c);
            }
        }
        if (!handle && headX > left - stride && headX < right + stride) {
            drawPearl(c, Math.min(Math.max(headX, left), right), mid, bars.get(0).paint.getStrokeWidth(), dp, pal, play, t);
        }
        if (play > 0f) v.postInvalidateDelayed(33);
        if (!loggedDraw && !preview) {
            loggedDraw = true;
            ModuleLog.line(TAG + "first wave: design " + style + ", bars " + bars.size() + ", ops " + ops.size()
                    + ", head " + headX + ", recording " + recording + ", size " + v.getWidth() + "x" + v.getHeight());
        }
    }

    /** A glass pearl with a soft contact shadow; it squashes a little as it rolls. */
    private static void drawPearl(Canvas c, float x, float y, float barW, float dp, int[] pal, float play, float t) {
        float r = Math.max(barW * 1.5f, 5.2f * dp);
        float wob = play * (float) Math.sin(t * 16f);
        float sx = 1f + 0.10f * wob, sy = 1f - 0.10f * wob;
        float lift = play * 1.2f * dp * (0.5f + 0.5f * (float) Math.sin(t * 8f));
        float cy = y - lift;
        c.save();
        // Contact shadow, flatter and lighter when the pearl lifts.
        PEARL.setShader(null);
        PEARL.setStyle(Paint.Style.FILL);
        PEARL.setColor(0xFF000000);
        PEARL.setAlpha((int) (70 - 30 * play));
        c.drawOval(x - r * 1.0f, y + r * 0.55f, x + r * 1.0f, y + r * 1.15f, PEARL);
        c.scale(sx, sy, x, cy + r);
        int deep = mix(pal[1], 0xFF000000, 0.35f), lit = mix(pal[0], 0xFFFFFFFF, 0.45f);
        PEARL.setColor(0xFFFFFFFF);
        PEARL.setShader(new RadialGradient(x - r * 0.35f, cy - r * 0.4f, r * 1.5f,
                new int[]{lit, pal[0], pal[1], deep}, new float[]{0f, 0.35f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(x, cy, r, PEARL);
        // Rim light on the lower right and a sharp highlight on the upper left.
        PEARL.setShader(new RadialGradient(x + r * 0.45f, cy + r * 0.5f, r * 0.8f,
                new int[]{0x66FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, cy, r, PEARL);
        PEARL.setShader(null);
        PEARL.setColor(0xFFFFFFFF);
        PEARL.setAlpha(225);
        c.drawOval(x - r * 0.58f, cy - r * 0.68f, x - r * 0.08f, cy - r * 0.32f, PEARL);
        c.restore();
    }

    private static Shader shader(float w) {
        if (shade == null || Math.abs(shadeW - w) > 0.01f) {
            shadeW = w;
            // Spans one bar width plus half on each side so the round caps get the same light.
            float span = w * 2f;
            shade = new LinearGradient(0f, 0f, span, 0f,
                    new int[]{0x00000000, 0x55000000, 0x00000000, 0x30FFFFFF, 0x00FFFFFF, 0x66000000, 0x00000000},
                    new float[]{0f, 0.25f, 0.36f, 0.44f, 0.56f, 0.75f, 1f}, Shader.TileMode.CLAMP);
        }
        return shade;
    }

    private static boolean moving(Context ctx) {
        if (!ValueAnimator.areAnimatorsEnabled()) return false;
        if (pm == null) pm = (PowerManager) ctx.getApplicationContext().getSystemService(Context.POWER_SERVICE);
        return pm == null || !pm.isPowerSaveMode();
    }

    private static int mix(int a, int b, float k) {
        k = Math.max(0f, Math.min(1f, k));
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | ((int) (ar + (br - ar) * k) << 16) | ((int) (ag + (bg - ag) * k) << 8) | (int) (ab + (bb - ab) * k);
    }

    /** One draw call Instagram made, with the clip that was set when it made it. */
    private static final class Op {
        static final int LINE = 0, RECT = 1, CIRCLE = 2;
        int kind;
        float x0, y0, x1, y1, r;
        Paint paint;
        RectF clip;

        void replay(Canvas c) {
            if (clip != null) {
                c.save();
                c.clipRect(clip);
            }
            if (kind == LINE) c.drawLine(x0, y0, x1, y1, paint);
            else if (kind == RECT) c.drawRect(x0, y0, x1, y1, paint);
            else c.drawCircle(x0, y0, r, paint);
            if (clip != null) c.restore();
        }
    }

    /** A canvas that writes down the wave's draw calls (lines, a box, circles, clips) instead of drawing them. */
    private static final class Recorder extends Canvas {
        final List<Op> ops = new ArrayList<>();
        private final ArrayList<RectF> clips = new ArrayList<>();
        private Canvas real;

        void begin(Canvas c) {
            ops.clear();
            clips.clear();
            real = c;
        }

        void end() {
            real = null;
        }

        private Op add(int kind, Paint p) {
            Op o = new Op();
            o.kind = kind;
            o.paint = new Paint(p);
            RectF top = clips.isEmpty() ? null : clips.get(clips.size() - 1);
            o.clip = top == null ? null : new RectF(top);
            ops.add(o);
            return o;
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
        public int save() {
            clips.add(clips.isEmpty() ? null : clips.get(clips.size() - 1));
            return clips.size();
        }

        @Override
        public void restore() {
            if (!clips.isEmpty()) clips.remove(clips.size() - 1);
        }

        @Override
        public void restoreToCount(int n) {
            while (clips.size() >= n && !clips.isEmpty()) clips.remove(clips.size() - 1);
        }

        private boolean clip(float l, float t, float r, float b) {
            RectF now = new RectF(l, t, r, b);
            RectF top = clips.isEmpty() ? null : clips.get(clips.size() - 1);
            if (top != null && !now.intersect(top)) now.setEmpty();
            if (clips.isEmpty()) clips.add(now);
            else clips.set(clips.size() - 1, now);
            return !now.isEmpty();
        }

        @Override
        public boolean clipRect(RectF r) {
            return clip(r.left, r.top, r.right, r.bottom);
        }

        @Override
        public boolean clipRect(Rect r) {
            return clip(r.left, r.top, r.right, r.bottom);
        }

        @Override
        public boolean clipRect(float l, float t, float r, float b) {
            return clip(l, t, r, b);
        }

        @Override
        public boolean clipRect(int l, int t, int r, int b) {
            return clip(l, t, r, b);
        }

        @Override
        public void drawLine(float x0, float y0, float x1, float y1, Paint p) {
            Op o = add(Op.LINE, p);
            o.x0 = x0;
            o.y0 = y0;
            o.x1 = x1;
            o.y1 = y1;
        }

        @Override
        public void drawRect(float l, float t, float r, float b, Paint p) {
            Op o = add(Op.RECT, p);
            o.x0 = l;
            o.y0 = t;
            o.x1 = r;
            o.y1 = b;
        }

        @Override
        public void drawRect(RectF r, Paint p) {
            drawRect(r.left, r.top, r.right, r.bottom, p);
        }

        @Override
        public void drawCircle(float cx, float cy, float radius, Paint p) {
            Op o = add(Op.CIRCLE, p);
            o.x0 = cx;
            o.y0 = cy;
            o.r = radius;
        }
    }
}
