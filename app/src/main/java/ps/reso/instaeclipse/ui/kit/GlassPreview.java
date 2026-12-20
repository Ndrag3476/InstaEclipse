package ps.reso.instaeclipse.ui.kit;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.animation.LinearInterpolator;

import ps.reso.instaeclipse.mods.ui.GlassLook;

/**
 * A small moving feed with a glass tab bar over it, drawn the way the bar in Instagram is drawn
 * (same blur, lens and rim from {@link GlassLook}). The feed scrolls slowly so the bending at the
 * edges of the glass can be seen.
 */
public final class GlassPreview extends View {
    private static final int[][] POSTS = {
            {0xFFFF5F6D, 0xFFFFC371}, {0xFF2193B0, 0xFF6DD5ED}, {0xFF8E2DE2, 0xFF4A00E0},
            {0xFF11998E, 0xFF38EF7D}, {0xFFFC466B, 0xFF3F5EFB}, {0xFFF7971E, 0xFFFFD200},
    };

    private final boolean liquid;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final RectF pill = new RectF();
    private final android.graphics.Path clipPath = new android.graphics.Path();
    private float scroll;
    private ValueAnimator anim;
    private Object sceneNode, clipNode, lens; // RenderNode / RuntimeShader, Object for older phones
    private int effectKey = -1;

    public GlassPreview(Context context, boolean liquid) {
        super(context);
        this.liquid = liquid;
        this.density = context.getResources().getDisplayMetrics().density;
    }

    private boolean dark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(w, Math.round(170 * density));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(9000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            scroll = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        anim = null;
        super.onDetachedFromWindow();
    }

    /** One feed "page": posts of colour with caption lines, moving up. */
    private void drawScene(Canvas c, int w, int h, boolean dark) {
        c.drawColor(dark ? 0xFF101014 : 0xFFFFFFFF);
        float post = 120 * density, gap = 44 * density, step = post + gap;
        float off = scroll * step * POSTS.length;
        int first = (int) (off / step);
        float base = first * step - off;
        float side = 12 * density;
        for (int i = 0; base + i * step < h; i++) {
            float top = base + i * step;
            int[] g = POSTS[(first + i) % POSTS.length];
            paint.setShader(new LinearGradient(0, top, w, top + post, g[0], g[1], Shader.TileMode.CLAMP));
            r.set(side, top, w - side, top + post);
            c.drawRoundRect(r, 14 * density, 14 * density, paint);
            paint.setShader(null);
            paint.setColor(0x59FFFFFF);
            c.drawCircle(w * 0.72f, top + post * 0.38f, post * 0.22f, paint);
            paint.setColor(dark ? 0xFF3A3A42 : 0xFFDADCE0);
            r.set(side, top + post + 12 * density, side + w * 0.55f, top + post + 20 * density);
            c.drawRoundRect(r, 4 * density, 4 * density, paint);
            r.set(side, top + post + 26 * density, side + w * 0.35f, top + post + 34 * density);
            c.drawRoundRect(r, 4 * density, 4 * density, paint);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        boolean dark = dark();
        float radius = 16 * density;
        int save = canvas.save();
        r.set(0, 0, w, h);
        clipPath.reset();
        clipPath.addRoundRect(r, radius, radius, android.graphics.Path.Direction.CW);
        canvas.clipPath(clipPath);
        drawScene(canvas, w, h, dark);

        float barH = 56 * density, side = 14 * density;
        pill.set(side, h - barH - 12 * density, w - side, h - 12 * density);
        float pr = barH / 2f;
        boolean blurred = false;
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated()) {
            try {
                blurred = drawGlass(canvas, w, h, dark, pr);
            } catch (Throwable t) {
                blurred = false;
            }
        }
        int color = dark ? Color.BLACK : Color.WHITE;
        fill.setColor((color & 0x00FFFFFF) | (Math.round(255 * GlassLook.tint(liquid, dark, blurred)) << 24));
        canvas.drawRoundRect(pill, pr, pr, fill);
        if (liquid) GlassLook.rim(canvas, pill, pr, density, dark);
        else GlassLook.edge(canvas, pill, pr, density, dark);
        drawIcons(canvas, dark);
        canvas.restoreToCount(save);
    }

    @android.annotation.TargetApi(31)
    private boolean drawGlass(Canvas canvas, int w, int h, boolean dark, float pr) {
        boolean useLens = liquid && GlassLook.lensAvailable();
        int m = useLens ? Math.round(GlassLook.MARGIN_DP * density) : 0;
        int pw = Math.round(pill.width()), ph = Math.round(pill.height());
        if (sceneNode == null) {
            sceneNode = new RenderNode("ie_glass_preview");
            clipNode = new RenderNode("ie_glass_preview_clip");
        }
        RenderNode scene = (RenderNode) sceneNode;
        RenderNode clip = (RenderNode) clipNode;
        int key = !liquid ? 0 : useLens ? 1 : 2;
        boolean moved = false;
        if (useLens) {
            try {
                if (lens == null) lens = GlassLook.newLens();
                moved = GlassLook.setUniforms(lens, m, pw, ph, pr, density);
            } catch (Throwable t) {
                GlassLook.broken = true;
                return false;
            }
        }
        if (key != effectKey || moved) {
            try {
                scene.setRenderEffect(GlassLook.effect(liquid, density, lens));
            } catch (Throwable t) {
                GlassLook.broken = true;
                return false;
            }
            effectKey = key;
        }
        int bw = pw + 2 * m, bh = ph + 2 * m;
        scene.setPosition(0, 0, bw, bh);
        RecordingCanvas rc = scene.beginRecording(bw, bh);
        try {
            rc.translate(m - pill.left, m - pill.top);
            drawScene(rc, w, h, dark);
        } finally {
            scene.endRecording();
        }
        clip.setPosition(Math.round(pill.left), Math.round(pill.top), Math.round(pill.left) + pw, Math.round(pill.top) + ph);
        Outline o = new Outline();
        o.setRoundRect(0, 0, pw, ph, pr);
        clip.setOutline(o);
        clip.setClipToOutline(true);
        RecordingCanvas cc = clip.beginRecording(pw, ph);
        try {
            if (m != 0) cc.translate(-m, -m);
            cc.drawRenderNode(scene);
        } finally {
            clip.endRecording();
        }
        canvas.drawRenderNode(clip);
        return true;
    }

    private static final int[] HOPS = {0, 2, 1, 4, 3};
    private final ps.reso.instaeclipse.mods.ui.LiquidMotion motion = new ps.reso.instaeclipse.mods.ui.LiquidMotion();
    private final RectF target = new RectF();

    /** Five simple tab icons; the selected one hops to another tab every 1.6 s to show the motion. */
    private void drawIcons(Canvas c, boolean dark) {
        int ink = dark ? Color.WHITE : 0xFF111111;
        float cy = pill.centerY(), slot = pill.width() / 5f, s = 9 * density;
        int sel = HOPS[(int) ((android.os.SystemClock.uptimeMillis() / 1600) % HOPS.length)];
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        target.set(pill.left + slot * sel + 6 * density, pill.top + 6 * density,
                pill.left + slot * (sel + 1) - 6 * density, pill.bottom - 6 * density);
        if (liquid) {
            motion.step(target, false, density);
            GlassLook.bubble(c, motion.out, density, dark);
        } else {
            paint.setColor(dark ? 0x33FFFFFF : 0x1F000000);
            c.drawRoundRect(target, target.height() / 2f, target.height() / 2f, paint);
        }
        paint.setColor(ink);
        for (int i = 0; i < 5; i++) {
            float cx = pill.left + slot * (i + 0.5f);
            paint.setStyle(i == sel ? Paint.Style.FILL : Paint.Style.STROKE);
            paint.setStrokeWidth(2 * density);
            if (i == 4) c.drawCircle(cx, cy, s, paint);
            else {
                r.set(cx - s, cy - s, cx + s, cy + s);
                c.drawRoundRect(r, s * (i == 3 ? 1f : 0.4f), s * (i == 3 ? 1f : 0.4f), paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }
}
