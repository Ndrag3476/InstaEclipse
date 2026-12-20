package ps.reso.instaeclipse.ui.kit;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

import ps.reso.instaeclipse.mods.ui.GlassConfig;
import ps.reso.instaeclipse.mods.ui.GlassLook;
import ps.reso.instaeclipse.mods.ui.LiquidMotion;

/**
 * Interactive live optical preview for the global Liquid Glass system, rendered through the exact
 * same {@link GlassLook}, {@link LiquidMotion}, and AGSL shader pipeline used inside Instagram.
 *
 * <p>Supports all four surfaces ({@link GlassConfig.Surface#NAV_BAR}, {@link GlassConfig.Surface#TOP_BAR},
 * {@link GlassConfig.Surface#SHEETS}, {@link GlassConfig.Surface#CHATS}), live Adaptive / Expanded /
 * Compact / Classic nav modes, Top / Bottom nav positioning, light / dark preview toggle, and
 * direct tap/drag interaction with the animated liquid selection lens.
 */
public final class GlassPreview extends View {
    private static final int[][] POSTS = {
            {0xFFFF5F6D, 0xFFFFC371}, {0xFF2193B0, 0xFF6DD5ED}, {0xFF8E2DE2, 0xFF4A00E0},
            {0xFF11998E, 0xFF38EF7D}, {0xFFFC466B, 0xFF3F5EFB}, {0xFFF7971E, 0xFFFFD200},
    };
    private static final int[] HOPS = {0, 2, 1, 4, 3};

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final RectF pill = new RectF();
    private final RectF subRect = new RectF();
    private final RectF target = new RectF();
    private final Path clipPath = new Path();
    private final LiquidMotion motion = new LiquidMotion();

    private GlassConfig.Snapshot snapshot;
    private GlassConfig.Surface surface = GlassConfig.Surface.NAV_BAR;
    private Boolean darkOverride; // null = follow system
    private boolean interactive;
    private int previewHeightDp = 156;

    private float scroll;
    private float prevScroll;
    private ValueAnimator anim;
    private Object sceneNode, clipNode, lens;
    private Object sceneNode2, clipNode2, lens2; // second surface (e.g. chat composer + header)
    private int effectKey = Integer.MIN_VALUE;
    private int effectKey2 = Integer.MIN_VALUE;

    // Interactive tab selection & adaptive preview state
    private int selectedTab = 0;
    private boolean tabPressed;
    private float touchX, touchY;
    private long lastInteractionMs;
    private float adaptiveCompact;

    public GlassPreview(Context context, boolean liquid) {
        this(context, GlassConfig.defaults(liquid), GlassConfig.Surface.NAV_BAR, false, 150);
    }

    public GlassPreview(Context context, GlassConfig.Style style) {
        this(context,
                new GlassConfig.Snapshot(1, GlassConfig.NavMode.EXPANDED, GlassConfig.NavPosition.BOTTOM,
                        GlassConfig.Params.preset(style), null),
                GlassConfig.Surface.NAV_BAR, false, 132);
    }

    public GlassPreview(Context context, GlassConfig.Snapshot snapshot, GlassConfig.Surface surface,
                        boolean interactive, int heightDp) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.snapshot = snapshot == null ? GlassConfig.defaults(true) : snapshot;
        this.surface = surface == null ? GlassConfig.Surface.NAV_BAR : surface;
        this.interactive = interactive;
        this.previewHeightDp = heightDp;
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
    }

    public void setSnapshot(GlassConfig.Snapshot snap) {
        if (snap == null) return;
        this.snapshot = snap;
        effectKey = Integer.MIN_VALUE;
        effectKey2 = Integer.MIN_VALUE;
        invalidate();
    }

    public void setSurface(GlassConfig.Surface surface) {
        if (surface == null || this.surface == surface) return;
        this.surface = surface;
        effectKey = Integer.MIN_VALUE;
        effectKey2 = Integer.MIN_VALUE;
        invalidate();
    }

    public GlassConfig.Surface getSurface() {
        return surface;
    }

    public void setDarkOverride(Boolean dark) {
        this.darkOverride = dark;
        invalidate();
    }

    public boolean isPreviewDark() {
        if (darkOverride != null) return darkOverride;
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(w, Math.round(previewHeightDp * density));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(9500);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            prevScroll = scroll;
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

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!interactive || surface != GlassConfig.Surface.NAV_BAR) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        float x = event.getX(), y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!pill.isEmpty() && y >= pill.top - 16 * density && y <= pill.bottom + 16 * density) {
                getParent().requestDisallowInterceptTouchEvent(true);
                tabPressed = true;
                touchX = x;
                touchY = y;
                lastInteractionMs = SystemClock.uptimeMillis();
                selectTabAt(x);
                invalidate();
                return true;
            }
            return false;
        } else if (action == MotionEvent.ACTION_MOVE && tabPressed) {
            touchX = x;
            touchY = y;
            lastInteractionMs = SystemClock.uptimeMillis();
            selectTabAt(x);
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (tabPressed) {
                tabPressed = false;
                lastInteractionMs = SystemClock.uptimeMillis();
                getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    private void selectTabAt(float x) {
        if (pill.width() <= 0) return;
        float rel = (x - pill.left) / pill.width();
        selectedTab = Math.max(0, Math.min(4, (int) Math.floor(rel * 5f)));
    }

    private boolean canUseHardwareBackdrop(Canvas canvas) {
        if (Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated()) return false;
        return !"true".equals(System.getProperty("instaeclipse.softBlur"));
    }

    /** Scrolling colourful feed scene used behind Nav Bar, Top Bar, and Sheets. */
    private void drawFeedScene(Canvas c, int w, int h, boolean dark) {
        c.drawColor(dark ? 0xFF0E1014 : 0xFFF7F8FA);
        float post = 112 * density, gap = 38 * density, step = post + gap;
        float off = scroll * step * POSTS.length;
        int first = (int) (off / step);
        float base = first * step - off;
        float side = 12 * density;
        for (int i = 0; base + i * step < h + step; i++) {
            float top = base + i * step;
            int[] g = POSTS[(first + i) % POSTS.length];
            paint.setShader(new LinearGradient(0, top, w, top + post, g[0], g[1], Shader.TileMode.CLAMP));
            r.set(side, top, w - side, top + post);
            c.drawRoundRect(r, 14 * density, 14 * density, paint);
            paint.setShader(null);
            // Bright accent shapes inside the card so refraction/chroma pop visibly.
            paint.setColor(0x66FFFFFF);
            c.drawCircle(w * 0.74f, top + post * 0.36f, post * 0.22f, paint);
            paint.setColor(0x44000000);
            c.drawCircle(w * 0.28f, top + post * 0.65f, post * 0.16f, paint);
            paint.setColor(dark ? 0xFF353842 : 0xFFD5D8E0);
            r.set(side, top + post + 10 * density, side + w * 0.56f, top + post + 17 * density);
            c.drawRoundRect(r, 4 * density, 4 * density, paint);
            r.set(side, top + post + 22 * density, side + w * 0.34f, top + post + 29 * density);
            c.drawRoundRect(r, 4 * density, 4 * density, paint);
        }
    }

    /** Scrolling DM conversation scene used behind Chat header & message bar capsule. */
    private void drawChatScene(Canvas c, int w, int h, boolean dark) {
        c.drawColor(dark ? 0xFF0E1015 : 0xFFFFFFFF);
        float step = 58 * density;
        float off = scroll * step * 6f;
        int first = (int) (off / step);
        float base = first * step - off;
        for (int i = 0; base + i * step < h + step; i++) {
            float top = base + i * step;
            int idx = (first + i) % 6;
            boolean mine = idx % 2 == 1;
            int[] g = POSTS[idx % POSTS.length];
            if (idx == 2 || idx == 5) {
                // Media bubble
                float bw = w * 0.44f, bh = 46 * density;
                float left = mine ? w - 14 * density - bw : 14 * density;
                paint.setShader(new LinearGradient(left, top, left + bw, top + bh, g[0], g[1], Shader.TileMode.CLAMP));
                r.set(left, top, left + bw, top + bh);
                c.drawRoundRect(r, 14 * density, 14 * density, paint);
                paint.setShader(null);
            } else {
                float bw = w * (mine ? 0.54f : 0.48f), bh = 36 * density;
                float left = mine ? w - 14 * density - bw : 14 * density;
                if (mine) {
                    paint.setShader(new LinearGradient(left, top, left + bw, top + bh, 0xFF7B2FF7, 0xFFF107A3, Shader.TileMode.CLAMP));
                } else {
                    paint.setShader(null);
                    paint.setColor(dark ? 0xFF262A34 : 0xFFEAECEF);
                }
                r.set(left, top, left + bw, top + bh);
                c.drawRoundRect(r, 18 * density, 18 * density, paint);
                paint.setShader(null);
                paint.setColor(mine ? 0x88FFFFFF : (dark ? 0x55FFFFFF : 0x44000000));
                r.set(left + 12 * density, top + 14 * density, left + bw - 18 * density, top + 21 * density);
                c.drawRoundRect(r, 4 * density, 4 * density, paint);
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        boolean dark = isPreviewDark();
        float radius = 18 * density;
        int save = canvas.save();
        r.set(0, 0, w, h);
        clipPath.reset();
        clipPath.addRoundRect(r, radius, radius, Path.Direction.CW);
        canvas.clipPath(clipPath);

        switch (surface) {
            case TOP_BAR:
                drawTopBarPreview(canvas, w, h, dark);
                break;
            case SHEETS:
                drawSheetPreview(canvas, w, h, dark);
                break;
            case CHATS:
                drawChatPreview(canvas, w, h, dark);
                break;
            case NAV_BAR:
            default:
                drawNavBarPreview(canvas, w, h, dark);
                break;
        }
        canvas.restoreToCount(save);
    }

    private void drawNavBarPreview(Canvas canvas, int w, int h, boolean dark) {
        drawFeedScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.NAV_BAR);
        boolean topPos = snapshot.navPosition == GlassConfig.NavPosition.TOP;
        boolean classic = snapshot.navMode == GlassConfig.NavMode.CLASSIC;

        // Adaptive demo cycles smoothly between expanded (first 40%) and compact (middle 40%)
        // while scrolling, and always expands when the user taps/drags a tab.
        float targetCompact = 0f;
        if (snapshot.navMode == GlassConfig.NavMode.COMPACT) {
            targetCompact = 1f;
        } else if (snapshot.navMode == GlassConfig.NavMode.ADAPTIVE) {
            boolean recentTouch = SystemClock.uptimeMillis() - lastInteractionMs < 2200;
            targetCompact = (!recentTouch && !tabPressed && scroll > 0.25f && scroll < 0.72f) ? 1f : 0f;
        }
        adaptiveCompact += (targetCompact - adaptiveCompact) * 0.14f;
        if (Math.abs(targetCompact - adaptiveCompact) < 0.005f) adaptiveCompact = targetCompact;

        float scale = classic ? 1f : (1f - 0.14f * adaptiveCompact);
        float barH = (classic ? 54f : 56f) * density * scale;
        float baseW = classic ? w : (w - 28f * density) * scale;
        float left = (w - baseW) / 2f;
        float marginV = classic ? 0f : 12f * density;
        if (topPos) {
            pill.set(left, marginV, left + baseW, marginV + barH);
        } else {
            pill.set(left, h - marginV - barH, left + baseW, h - marginV);
        }
        float pr = classic ? 0f : barH / 2f;

        int baseColor = dark ? 0xFF101216 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p);
        boolean solid = p.style == GlassConfig.Style.SOLID;

        if (p.shadow > 0 && !classic) GlassLook.shadow(canvas, pill, pr, density, dark, p);

        boolean blurred = false;
        if (!solid && GlassLook.needsBackdrop(p) && canUseHardwareBackdrop(canvas)) {
            blurred = drawBackdrop(canvas, w, h, dark, pill, pr, p, false, true);
        }
        float alpha = p.tintAlpha(dark, !solid && (blurred || !GlassLook.needsBackdrop(p)));
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * alpha) << 24));
        canvas.drawRoundRect(pill, pr, pr, fill);

        if (p.glassGlow > 0 && !solid) {
            GlassLook.glow(canvas, pill, pr, density, dark, p,
                    tabPressed ? touchX : pill.centerX(),
                    tabPressed ? touchY : pill.centerY(),
                    motion.pressAmount());
        }
        if (p.edgeHighlight > 0) GlassLook.rim(canvas, pill, Math.max(pr, 1f), density, dark, p);
        drawNavIcons(canvas, dark, p);
    }

    private void drawTopBarPreview(Canvas canvas, int w, int h, boolean dark) {
        drawFeedScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.TOP_BAR);
        float barH = 68 * density;
        pill.set(0, 0, w, barH);
        int baseColor = dark ? 0xFF0E1014 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p);
        boolean solid = p.style == GlassConfig.Style.SOLID;

        boolean blurred = false;
        if (!solid && GlassLook.needsBackdrop(p) && canUseHardwareBackdrop(canvas)) {
            blurred = drawBackdrop(canvas, w, h, dark, pill, 0f, p, false, true);
        }
        float a = p.tintAlpha(dark, !solid && (blurred || !GlassLook.needsBackdrop(p)));
        if (!solid && p.style != GlassConfig.Style.CLEAR) a = Math.min(0.92f, a + 0.14f);
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
        canvas.drawRect(pill, fill);
        if (p.glassGlow > 0 && !solid) GlassLook.glow(canvas, pill, 0f, density, dark, p);
        if (p.edgeHighlight > 0) GlassLook.rim(canvas, pill, 1f, density, dark, p);

        // Status time + Instagram wordmark + heart / DM icons
        int ink = dark ? Color.WHITE : 0xFF14161A;
        textPaint.setColor(ink);
        textPaint.setAlpha(185);
        textPaint.setTextSize(10f * density);
        canvas.drawText("9:41", 16 * density, 18 * density, textPaint);
        textPaint.setAlpha(255);
        textPaint.setTextSize(18f * density);
        canvas.drawText("Instagram", 16 * density, 48 * density, textPaint);

        paint.setShader(null);
        paint.setColor(ink);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f * density);
        float cy = 42 * density;
        canvas.drawCircle(w - 54 * density, cy, 8 * density, paint);
        r.set(w - 30 * density, cy - 8 * density, w - 14 * density, cy + 8 * density);
        canvas.drawRoundRect(r, 4 * density, 4 * density, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSheetPreview(Canvas canvas, int w, int h, boolean dark) {
        drawFeedScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.SHEETS);
        float sr = 24 * density;
        pill.set(0, h * 0.28f, w, h + sr);
        int baseColor = dark ? 0xFF181A20 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p);
        boolean solid = p.style == GlassConfig.Style.SOLID;

        if (p.shadow > 0) GlassLook.shadow(canvas, pill, sr, density, dark, p);

        boolean blurred = false;
        if (!solid && GlassLook.needsBackdrop(p) && canUseHardwareBackdrop(canvas)) {
            blurred = drawBackdrop(canvas, w, h, dark, pill, sr, p, false, true);
        }
        float a = p.tintAlpha(dark, !solid && (blurred || !GlassLook.needsBackdrop(p)));
        if (!solid && p.style != GlassConfig.Style.CLEAR && p.tint > 5) a = Math.min(0.95f, a + 0.14f);
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
        canvas.drawRoundRect(pill, sr, sr, fill);
        if (p.glassGlow > 0 && !solid) GlassLook.glow(canvas, pill, sr, density, dark, p);
        if (p.edgeHighlight > 0) GlassLook.rim(canvas, pill, sr, density, dark, p);

        // Grab handle + mock comments inside the sheet
        int ink = dark ? Color.WHITE : 0xFF1A1C20;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((ink & 0x00FFFFFF) | 0x55000000);
        float top = pill.top;
        r.set(w / 2f - 18 * density, top + 8 * density, w / 2f + 18 * density, top + 12 * density);
        canvas.drawRoundRect(r, 2 * density, 2 * density, paint);

        for (int i = 0; i < 2; i++) {
            float ry = top + (26 + i * 38) * density;
            paint.setColor(POSTS[i % POSTS.length][0]);
            canvas.drawCircle(26 * density, ry + 12 * density, 11 * density, paint);
            paint.setColor((ink & 0x00FFFFFF) | 0xCC000000);
            r.set(46 * density, ry + 4 * density, 46 * density + w * (i == 0 ? 0.42f : 0.30f), ry + 11 * density);
            canvas.drawRoundRect(r, 4 * density, 4 * density, paint);
            paint.setColor((ink & 0x00FFFFFF) | 0x55000000);
            r.set(46 * density, ry + 16 * density, 46 * density + w * (i == 0 ? 0.62f : 0.50f), ry + 22 * density);
            canvas.drawRoundRect(r, 3 * density, 3 * density, paint);
        }
    }

    private void drawChatPreview(Canvas canvas, int w, int h, boolean dark) {
        drawChatScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.CHATS);
        int baseColor = dark ? 0xFF0E1015 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p);
        boolean solid = p.style == GlassConfig.Style.SOLID;
        boolean hw = canUseHardwareBackdrop(canvas);

        // 1) Chat header glass backdrop
        float headH = 52 * density;
        pill.set(0, 0, w, headH);
        boolean headBlur = false;
        if (!solid && GlassLook.needsBackdrop(p) && hw) {
            headBlur = drawBackdrop(canvas, w, h, dark, pill, 0f, p, true, true);
        }
        float ha = p.tintAlpha(dark, !solid && (headBlur || !GlassLook.needsBackdrop(p))) * 0.78f;
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * Math.min(1f, solid ? 0.96f : ha)) << 24));
        canvas.drawRect(pill, fill);

        // Round glass header drops (back, call, video)
        float dr = 16 * density;
        float cy = headH * 0.52f;
        int ink = dark ? Color.WHITE : 0xFF14161A;
        float[] dropXs = {24 * density, w - 60 * density, w - 24 * density};
        for (int i = 0; i < dropXs.length; i++) {
            subRect.set(dropXs[i] - dr, cy - dr, dropXs[i] + dr, cy + dr);
            GlassLook.chatDrop(canvas, subRect, dr, density, dark, baseColor, p);
            paint.setShader(null);
            paint.setColor(ink);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f * density);
            if (i == 0) {
                canvas.drawLine(dropXs[i] - 5 * density, cy, dropXs[i] + 5 * density, cy, paint);
                canvas.drawLine(dropXs[i] - 5 * density, cy, dropXs[i] - 1 * density, cy - 4 * density, paint);
                canvas.drawLine(dropXs[i] - 5 * density, cy, dropXs[i] - 1 * density, cy + 4 * density, paint);
            } else {
                canvas.drawCircle(dropXs[i], cy, 5 * density, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(POSTS[0][0]);
        canvas.drawCircle(58 * density, cy, 12 * density, paint);
        textPaint.setColor(ink);
        textPaint.setTextSize(13f * density);
        canvas.drawText("Alex", 78 * density, cy + 4 * density, textPaint);

        // 2) Message bar glass capsule
        float capH = 42 * density;
        subRect.set(12 * density, h - capH - 10 * density, w - 12 * density, h - 10 * density);
        float cr = capH / 2f;
        if (p.shadow > 0) GlassLook.shadow(canvas, subRect, cr, density, dark, p);
        boolean capBlur = false;
        if (!solid && GlassLook.needsBackdrop(p) && hw) {
            capBlur = drawBackdrop(canvas, w, h, dark, subRect, cr, p, true, false);
        }
        float ca = p.tintAlpha(dark, !solid && (capBlur || !GlassLook.needsBackdrop(p)));
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * ca) << 24));
        canvas.drawRoundRect(subRect, cr, cr, fill);
        if (p.glassGlow > 0 && !solid) GlassLook.glow(canvas, subRect, cr, density, dark, p);
        if (p.edgeHighlight > 0) GlassLook.rim(canvas, subRect, cr, density, dark, p);

        paint.setColor(0xFF4C68D7);
        canvas.drawCircle(subRect.left + 21 * density, subRect.centerY(), 14 * density, paint);
        textPaint.setColor((ink & 0x00FFFFFF) | 0x88000000);
        textPaint.setTextSize(12.5f * density);
        canvas.drawText("Message...", subRect.left + 44 * density, subRect.centerY() + 4 * density, textPaint);
    }

    @android.annotation.TargetApi(31)
    private boolean drawBackdrop(Canvas canvas, int w, int h, boolean dark, RectF box, float pr,
                                 GlassConfig.Params p, boolean chatScene, boolean primarySlot) {
        try {
            boolean useLens = GlassLook.usesLens(p);
            int m = (useLens || p.blur > 0) ? Math.round(GlassLook.MARGIN_DP * density) : 0;
            int pw = Math.max(1, Math.round(box.width()));
            int ph = Math.max(1, Math.round(box.height()));

            Object sNode = primarySlot ? sceneNode : sceneNode2;
            Object cNode = primarySlot ? clipNode : clipNode2;
            Object lShader = primarySlot ? lens : lens2;
            int oldKey = primarySlot ? effectKey : effectKey2;

            if (sNode == null) {
                sNode = new RenderNode(primarySlot ? "ie_glass_preview_1" : "ie_glass_preview_2");
                cNode = new RenderNode(primarySlot ? "ie_glass_preview_clip_1" : "ie_glass_preview_clip_2");
                if (primarySlot) { sceneNode = sNode; clipNode = cNode; }
                else { sceneNode2 = sNode; clipNode2 = cNode; }
            }
            RenderNode scene = (RenderNode) sNode;
            RenderNode clip = (RenderNode) cNode;
            int key = (p.effectFingerprint() * 31) ^ (useLens ? 1 : 0);
            boolean moved = false;
            if (useLens) {
                if (lShader == null) {
                    lShader = GlassLook.newLens();
                    if (primarySlot) lens = lShader; else lens2 = lShader;
                }
                moved = GlassLook.setUniforms(lShader, m, pw, ph, pr, density, p);
            }
            if (key != oldKey || moved) {
                RenderEffect fx = GlassLook.effect(p, density, useLens ? lShader : null);
                scene.setRenderEffect(fx);
                if (primarySlot) effectKey = key; else effectKey2 = key;
            }
            int bw = pw + 2 * m, bh = ph + 2 * m;
            scene.setPosition(0, 0, bw, bh);
            RecordingCanvas rc = scene.beginRecording(bw, bh);
            try {
                rc.translate(m - box.left, m - box.top);
                if (chatScene) drawChatScene(rc, w, h, dark);
                else drawFeedScene(rc, w, h, dark);
            } finally {
                scene.endRecording();
            }
            clip.setPosition(Math.round(box.left), Math.round(box.top),
                    Math.round(box.left) + pw, Math.round(box.top) + ph);
            Outline o = new Outline();
            o.setRoundRect(0, 0, pw, ph, Math.min(pr, Math.min(pw, ph) / 2f));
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
        } catch (Throwable t) {
            return false;
        }
    }

    private void drawNavIcons(Canvas c, boolean dark, GlassConfig.Params p) {
        int ink = dark ? Color.WHITE : 0xFF14161A;
        float cy = pill.centerY(), slot = pill.width() / 5f;
        float s = Math.min(8.5f * density, pill.height() * 0.19f);
        boolean autoHop = !interactive || (!tabPressed && SystemClock.uptimeMillis() - lastInteractionMs > 4200);
        int sel = autoHop ? HOPS[(int) ((SystemClock.uptimeMillis() / 1700) % HOPS.length)] : selectedTab;
        if (autoHop) selectedTab = sel;

        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        float padH = 5f * density, padV = 5f * density;
        target.set(pill.left + slot * sel + padH, pill.top + padV,
                pill.left + slot * (sel + 1) - padH, pill.bottom - padV);
        motion.step(target, tabPressed, density, p.lensAnimation, p.lensElasticity);
        GlassLook.selectionLens(c, motion.out, density, dark, motion.pressAmount(), motion.velocityNorm(), p);

        paint.setColor(ink);
        for (int i = 0; i < 5; i++) {
            float cx = pill.left + slot * (i + 0.5f);
            paint.setStyle(i == sel ? Paint.Style.FILL : Paint.Style.STROKE);
            paint.setStrokeWidth(1.9f * density);
            if (i == 4) {
                c.drawCircle(cx, cy, s, paint);
            } else {
                r.set(cx - s, cy - s, cx + s, cy + s);
                c.drawRoundRect(r, s * (i == 3 ? 1f : 0.42f), s * (i == 3 ? 1f : 0.42f), paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }
}
