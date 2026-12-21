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
import android.view.animation.PathInterpolator;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.ui.GlassConfig;
import ps.reso.instaeclipse.mods.ui.GlassLook;
import ps.reso.instaeclipse.mods.ui.LiquidMotion;
import ps.reso.instaeclipse.ui.glass.Motion;

/**
 * Interactive live optical preview for the global Liquid Glass system, rendered through the exact
 * same {@link GlassLook}, {@link LiquidMotion}, and AGSL shader pipeline used inside Instagram.
 *
 * <p>Supports all four surfaces ({@link GlassConfig.Surface#NAV_BAR}, {@link GlassConfig.Surface#TOP_BAR},
 * {@link GlassConfig.Surface#SHEETS}, {@link GlassConfig.Surface#CHATS}), live Adaptive / Expanded /
 * Compact / Classic nav modes, Top / Bottom nav positioning, light / dark preview toggle,
 * direct tap/drag interaction with the animated liquid selection lens, and direct vertical drag
 * to scroll the background content behind the glass on every surface.
 */
public final class GlassPreview extends View {
    /**
     * Part of the preview a studio control changes. While the user adjusts a control the preview
     * outlines that part (no zoom, so the whole bar stays in view), then fades out.
     */
    public enum Focus {
        NONE,
        /** The glass body of the shown surface (blur, tint, style, refraction, vibrancy, glow). */
        BODY,
        /** The curved start end of the glass, where the rim and lens edge show (edge, depth, chroma). */
        EDGE,
        /** The glass with the room below it where its shadow falls. */
        SHADOW,
        /** The selected-tab lens on the nav bar (lens motion, elasticity). */
        LENS,
        /** The whole nav bar, outlined without zoom since its size and place change (mode, position). */
        LAYOUT
    }

    private static final long FOCUS_IN_MS = 320;
    private static final long FOCUS_OUT_MS = 420;
    private static final long FOCUS_HOLD_MS = 1200;

    private static final int[][] POSTS = {
            {0xFFFF5F6D, 0xFFFFC371}, {0xFF2193B0, 0xFF6DD5ED}, {0xFF8E2DE2, 0xFF4A00E0},
            {0xFF11998E, 0xFF38EF7D}, {0xFFFC466B, 0xFF3F5EFB}, {0xFFF7971E, 0xFFFFD200},
    };
    private static final int[] HOPS = {0, 2, 1, 4, 3};

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint();
    private final RectF r = new RectF();
    private final RectF pill = new RectF();
    private final RectF subRect = new RectF();
    private final RectF target = new RectF();
    private final Path clipPath = new Path();
    private final Path iconPath = new Path();
    private final LiquidMotion motion = new LiquidMotion();

    // Focus zoom: regions noted by the last frame, the camera that follows them, and the outline.
    private final RectF bodyRect = new RectF();
    private float bodyRadius;
    private final RectF lensRect = new RectF();
    private final RectF focusRect = new RectF();
    private final RectF camRect = new RectF();
    private final Path dimPath = new Path();
    private final android.util.TypedValue focusTypedValue = new android.util.TypedValue();
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable focusRelease = () -> animateFocus(0f, FOCUS_OUT_MS);
    private Focus focus = Focus.NONE;
    private float focusProgress;
    private float focusRadius;
    private boolean camReady;
    private ValueAnimator focusAnim;
    // Current zoom transform (screen = content * zoomScale + zoomT), kept for touch mapping.
    private float zoomScale = 1f, zoomTx, zoomTy;

    private GlassConfig.Snapshot snapshot;
    private GlassConfig.Surface surface = GlassConfig.Surface.NAV_BAR;
    private Boolean darkOverride; // null = follow system
    private int accentColorOverride;
    private boolean interactive;
    private int previewHeightDp = 156;

    private float scroll;
    private float manualScrollOffset;
    private ValueAnimator anim;
    private Object sceneNode, clipNode, lens;
    private Object sceneNode2, clipNode2, lens2;
    private int effectKey = Integer.MIN_VALUE;
    private int effectKey2 = Integer.MIN_VALUE;

    // Interactive tab selection, vertical drag scrolling & adaptive preview state
    private int selectedTab = 0;
    private boolean tabPressed;
    private boolean draggingScene;
    private float touchX, touchY, lastDragY;
    private long lastInteractionMs;
    private long lastScrollDragMs;
    private boolean manualAdaptiveCompact;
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
        fadePaint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT));
        ringPaint.setStyle(Paint.Style.STROKE);
        dimPaint.setStyle(Paint.Style.FILL);
        dimPath.setFillType(Path.FillType.EVEN_ODD);
    }

    /**
     * Zooms into and outlines {@code region} while a control is being adjusted. With {@code hold}
     * the focus stays until {@link #releaseFocus()}; without it, it eases out on its own after a
     * short pause (a tap on an option, a key press on a slider).
     */
    public void focus(Focus region, boolean hold) {
        removeCallbacks(focusRelease);
        if (region == null || region == Focus.NONE) {
            animateFocus(0f, FOCUS_OUT_MS);
            return;
        }
        if (region != focus) {
            // Switching regions while zoomed: the camera glides from where it is to the new one.
            if (focusProgress <= 0.001f) camReady = false;
            focus = region;
        }
        animateFocus(1f, FOCUS_IN_MS);
        if (!hold) postDelayed(focusRelease, FOCUS_HOLD_MS);
    }

    /** The control was let go: ease back out after a short pause so the change can still be seen. */
    public void releaseFocus() {
        removeCallbacks(focusRelease);
        postDelayed(focusRelease, FOCUS_HOLD_MS);
    }

    /** Drops the focus at once (surface switched, reset). */
    public void clearFocus() {
        removeCallbacks(focusRelease);
        if (focusAnim != null) focusAnim.cancel();
        focusAnim = null;
        focus = Focus.NONE;
        focusProgress = 0f;
        camReady = false;
        invalidate();
    }

    private void animateFocus(float end, long duration) {
        if (focusAnim != null) focusAnim.cancel();
        if (Math.abs(focusProgress - end) < 0.001f) {
            focusProgress = end;
            if (end == 0f) { focus = Focus.NONE; camReady = false; }
            invalidate();
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat(focusProgress, end);
        a.setDuration(duration);
        a.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        a.addUpdateListener(v -> {
            focusProgress = (float) v.getAnimatedValue();
            invalidate();
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean canceled;
            @Override public void onAnimationCancel(android.animation.Animator animation) { canceled = true; }
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (canceled) return;
                focusProgress = end;
                if (end == 0f) { focus = Focus.NONE; camReady = false; }
                if (focusAnim == animation) focusAnim = null;
                invalidate();
            }
        });
        focusAnim = a;
        a.start();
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

    public void setAccentColor(int accentRgb) {
        this.accentColorOverride = accentRgb;
        invalidate();
    }

    /** Triggers an immediate smooth tab hop so the user sees selection lens bounce live. */
    public void pulseLensBounce() {
        if (surface != GlassConfig.Surface.NAV_BAR) return;
        selectedTab = (selectedTab + 2) % 5;
        lastInteractionMs = SystemClock.uptimeMillis();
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
        boolean reduce = false;
        try { reduce = Motion.reduceMotion(); } catch (Throwable ignored) {}
        if (reduce) {
            scroll = 0.12f;
            return;
        }
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(11000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            if (!draggingScene && SystemClock.uptimeMillis() - lastScrollDragMs > 2400) {
                scroll = (float) a.getAnimatedValue();
            }
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        anim = null;
        removeCallbacks(focusRelease);
        if (focusAnim != null) focusAnim.cancel();
        focusAnim = null;
        focus = Focus.NONE;
        focusProgress = 0f;
        camReady = false;
        super.onDetachedFromWindow();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!interactive) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        // Map the finger back into the unzoomed preview while a focus zoom is on.
        float x = (event.getX() - zoomTx) / zoomScale, y = (event.getY() - zoomTy) / zoomScale;
        if (action == MotionEvent.ACTION_DOWN) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            if (surface == GlassConfig.Surface.NAV_BAR
                    && !pill.isEmpty() && y >= pill.top - 16 * density && y <= pill.bottom + 16 * density) {
                tabPressed = true;
                draggingScene = false;
                touchX = x;
                touchY = y;
                lastInteractionMs = SystemClock.uptimeMillis();
                selectTabAt(x);
                invalidate();
                return true;
            }
            draggingScene = true;
            tabPressed = false;
            lastDragY = y;
            lastScrollDragMs = SystemClock.uptimeMillis();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (tabPressed) {
                touchX = x;
                touchY = y;
                lastInteractionMs = SystemClock.uptimeMillis();
                selectTabAt(x);
                invalidate();
                return true;
            }
            if (draggingScene) {
                float dy = lastDragY - y; // >0 = scrolling down (finger moves up)
                lastDragY = y;
                manualScrollOffset += dy;
                lastScrollDragMs = SystemClock.uptimeMillis();
                if (dy > 2f * density) manualAdaptiveCompact = true;
                else if (dy < -2f * density) manualAdaptiveCompact = false;
                invalidate();
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (tabPressed || draggingScene) {
                boolean wasTab = tabPressed;
                tabPressed = false;
                draggingScene = false;
                if (wasTab) lastInteractionMs = SystemClock.uptimeMillis();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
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

    private float effectiveOffset(float cycleLength) {
        float raw = scroll * cycleLength + manualScrollOffset;
        float mod = raw % cycleLength;
        return mod < 0 ? mod + cycleLength : mod;
    }

    /** Card gradients in card-local space, built once per width (no allocations per frame). */
    private final LinearGradient[] postShaders = new LinearGradient[POSTS.length];
    private int postShaderW = -1;

    /**
     * Pulls a post colour {@code k} of the way toward its own grey so the card looks like a photo
     * (mid saturation): the Vibrancy slider then has colour to boost.
     */
    private static int muted(int c, float k) {
        float l = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c);
        return Color.rgb(Math.round(Color.red(c) + (l - Color.red(c)) * k),
                Math.round(Color.green(c) + (l - Color.green(c)) * k),
                Math.round(Color.blue(c) + (l - Color.blue(c)) * k));
    }

    private LinearGradient postShader(int i, int w, float post) {
        if (postShaderW != w) {
            java.util.Arrays.fill(postShaders, null);
            postShaderW = w;
        }
        LinearGradient g = postShaders[i];
        if (g == null) {
            int[] c = POSTS[i];
            g = new LinearGradient(0, 0, w, post, muted(c[0], 0.42f), muted(c[1], 0.42f), Shader.TileMode.CLAMP);
            postShaders[i] = g;
        }
        return g;
    }

    /**
     * Scrolling colourful feed scene used behind Nav Bar, Top Bar, and Sheets. Each card carries
     * sharp lines and dots so the lens has edges to bend (Refraction, Depth) and split into
     * colour fringes (Chromatic aberration); a flat gradient would hide all three.
     */
    private void drawFeedScene(Canvas c, int w, int h, boolean dark) {
        c.drawColor(dark ? 0xFF0E1014 : 0xFFF7F8FA);
        float post = 112 * density, gap = 36 * density, step = post + gap;
        float off = effectiveOffset(step * POSTS.length);
        int first = (int) (off / step);
        float base = first * step - off;
        float side = 12 * density;
        float line = Math.max(1f, 1.5f * density);
        for (int i = 0; base + i * step < h + step; i++) {
            float top = base + i * step;
            int idx = (first + i) % POSTS.length;
            int save = c.save();
            c.translate(0, top);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(postShader(idx, w, post));
            r.set(side, 0, w - side, post);
            c.drawRoundRect(r, 14 * density, 14 * density, paint);
            paint.setShader(null);
            // Horizon stripes: the glass top and bottom edges bend these.
            paint.setColor(0x8CFFFFFF);
            for (int s = 1; s <= 4; s++) {
                float y = post * s / 5f;
                c.drawRect(side, y - line / 2f, w - side, y + line / 2f, paint);
            }
            // Thin dark posts across the card: the rounded glass ends bend and split these.
            paint.setColor(0x73000000);
            float cols = 14 * density + (idx % 3) * 4 * density;
            for (float x = side + cols; x < w - side - 14 * density; x += cols * 2f) {
                c.drawRect(x - line / 2f, 0, x + line / 2f, post, paint);
            }
            // Bright and dark shapes (white sun, dark hill) for strong colour fringes.
            paint.setColor(0xE6FFFFFF);
            c.drawCircle(w * 0.74f, post * 0.36f, post * 0.22f, paint);
            paint.setColor(0x66000000);
            c.drawCircle(w * 0.28f, post * 0.65f, post * 0.16f, paint);
            c.restoreToCount(save);
            paint.setColor(dark ? 0xFF353842 : 0xFFD5D8E0);
            r.set(side, top + post + 9 * density, side + w * 0.56f, top + post + 16 * density);
            c.drawRoundRect(r, 4 * density, 4 * density, paint);
            r.set(side, top + post + 21 * density, side + w * 0.34f, top + post + 27 * density);
            c.drawRoundRect(r, 4 * density, 4 * density, paint);
        }
    }

    /** Scrolling DM conversation scene used behind Chat header & message bar capsule. */
    private void drawChatScene(Canvas c, int w, int h, boolean dark) {
        c.drawColor(dark ? 0xFF0E1015 : 0xFFFFFFFF);
        float step = 56 * density;
        float off = effectiveOffset(step * 6f);
        int first = (int) (off / step);
        float base = first * step - off;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        for (int i = 0; base + i * step < h + step; i++) {
            float top = base + i * step;
            int idx = (first + i) % 6;
            boolean mine = idx % 2 == 1;
            boolean onRight = rtl ? !mine : mine;
            int[] g = POSTS[idx % POSTS.length];
            if (idx == 2 || idx == 5) {
                float bw = w * 0.44f, bh = 44 * density;
                float left = onRight ? w - 14 * density - bw : 14 * density;
                paint.setShader(new LinearGradient(left, top, left + bw, top + bh, g[0], g[1], Shader.TileMode.CLAMP));
                r.set(left, top, left + bw, top + bh);
                c.drawRoundRect(r, 14 * density, 14 * density, paint);
                paint.setShader(null);
            } else {
                float bw = w * (mine ? 0.54f : 0.48f), bh = 34 * density;
                float left = onRight ? w - 14 * density - bw : 14 * density;
                if (mine) {
                    paint.setShader(new LinearGradient(left, top, left + bw, top + bh, 0xFF7B2FF7, 0xFFF107A3, Shader.TileMode.CLAMP));
                } else {
                    paint.setShader(null);
                    paint.setColor(dark ? 0xFF262A34 : 0xFFEAECEF);
                }
                r.set(left, top, left + bw, top + bh);
                c.drawRoundRect(r, 17 * density, 17 * density, paint);
                paint.setShader(null);
                paint.setColor(mine ? 0x88FFFFFF : (dark ? 0x55FFFFFF : 0x44000000));
                r.set(left + 12 * density, top + 13 * density, left + bw - 18 * density, top + 20 * density);
                c.drawRoundRect(r, 4 * density, 4 * density, paint);
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        boolean dark = isPreviewDark();
        float radius = 26 * density;
        int save = canvas.save();
        r.set(0, 0, w, h);
        clipPath.reset();
        clipPath.addRoundRect(r, radius, radius, Path.Direction.CW);
        canvas.clipPath(clipPath);

        boolean focused = focus != Focus.NONE && focusProgress > 0.001f;
        if (focused) applyFocusZoom(canvas, w, h);
        else { zoomScale = 1f; zoomTx = 0f; zoomTy = 0f; }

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
        if (focused) drawFocusOutline(canvas, w, h, dark);
        canvas.restoreToCount(save);
    }

    private boolean zoomAllowed() {
        boolean reduce = false;
        try { reduce = Motion.reduceMotion(); } catch (Throwable ignored) {}
        return !reduce;
    }

    /**
     * Resolves the focused region from the shapes the last frame drew into {@link #focusRect}
     * and {@link #focusRadius}, and returns how far to zoom into it.
     */
    private float resolveFocus(int w, int h) {
        focusRadius = bodyRadius;
        switch (focus) {
            case LENS:
                if (surface == GlassConfig.Surface.NAV_BAR && !lensRect.isEmpty()) {
                    focusRect.set(lensRect);
                    focusRadius = lensRect.height() / 2f;
                    return 1f;
                }
                focusRect.set(bodyRect);
                return 1f;
            case EDGE: {
                boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                float ew = Math.min(bodyRect.width(), Math.max(bodyRect.height() * 1.8f, 72f * density));
                float eh = Math.min(bodyRect.height(), 76f * density);
                if (rtl) focusRect.set(bodyRect.right - ew, bodyRect.top, bodyRect.right, bodyRect.top + eh);
                else focusRect.set(bodyRect.left, bodyRect.top, bodyRect.left + ew, bodyRect.top + eh);
                return 1f;
            }
            case SHADOW:
                focusRect.set(bodyRect);
                focusRect.inset(-8f * density, -4f * density);
                focusRect.bottom += 10f * density;
                focusRadius = bodyRadius + 8f * density;
                return 1f;
            case LAYOUT:
                focusRect.set(bodyRect);
                return 1f;
            case BODY:
            default:
                focusRect.set(bodyRect);
                return 1f;
        }
    }

    private void applyFocusZoom(Canvas canvas, int w, int h) {
        float want = resolveFocus(w, h);
        if (focusRect.isEmpty()) focusRect.set(0, 0, w, h);
        // The camera glides after the region (the lens hops between tabs, the adaptive bar shrinks).
        if (!camReady) {
            camRect.set(focusRect);
            camReady = true;
        } else {
            float k = 0.22f;
            camRect.left += (focusRect.left - camRect.left) * k;
            camRect.top += (focusRect.top - camRect.top) * k;
            camRect.right += (focusRect.right - camRect.right) * k;
            camRect.bottom += (focusRect.bottom - camRect.bottom) * k;
            if (Math.abs(focusRect.centerX() - camRect.centerX()) > 0.5f
                    || Math.abs(focusRect.centerY() - camRect.centerY()) > 0.5f) {
                postInvalidateOnAnimation();
            }
        }
        float s = zoomAllowed() ? 1f + (want - 1f) * focusProgress : 1f;
        // Centre the region, but never pull the scene's edge into view.
        float tx = w / 2f - camRect.centerX() * s;
        float ty = h / 2f - camRect.centerY() * s;
        tx = Math.max(w - w * s, Math.min(0f, tx));
        ty = Math.max(h - h * s, Math.min(0f, ty));
        zoomScale = s;
        zoomTx = tx;
        zoomTy = ty;
        if (s != 1f || tx != 0f || ty != 0f) {
            canvas.translate(tx, ty);
            canvas.scale(s, s);
        }
    }

    /** Soft dim around the region and a thin accent outline on it, drawn in zoomed coordinates. */
    private void drawFocusOutline(Canvas canvas, int w, int h, boolean dark) {
        if (focusRect.isEmpty()) return;
        float s = Math.max(1f, zoomScale);
        float pad = 3f * density / s;
        r.set(camRect.isEmpty() ? focusRect : camRect);
        r.inset(-pad, -pad);
        float rad = Math.min(focusRadius + pad, Math.min(r.width(), r.height()) / 2f);

        // Everything outside the region steps back a little.
        dimPath.reset();
        float l = -zoomTx / s, t = -zoomTy / s;
        dimPath.addRect(l, t, l + w / s, t + h / s, Path.Direction.CW);
        dimPath.addRoundRect(r, rad, rad, Path.Direction.CW);
        dimPaint.setColor(Color.argb(Math.round((dark ? 0.32f : 0.18f) * 255 * focusProgress), 0, 0, 0));
        canvas.drawPath(dimPath, dimPaint);

        int accent = accentColorOverride != 0 ? accentColorOverride : themePrimary();
        ringPaint.setColor((accent & 0x00FFFFFF) | (Math.round(230 * focusProgress) << 24));
        ringPaint.setStrokeWidth(2f * density / s);
        canvas.drawRoundRect(r, rad, rad, ringPaint);
    }

    private int themePrimary() {
        android.util.TypedValue tv = focusTypedValue;
        if (getContext().getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            return tv.data;
        }
        return Color.GRAY;
    }

    private void noteBody(RectF shape, float radius) {
        bodyRect.set(shape);
        bodyRadius = radius;
    }

    private void drawNavBarPreview(Canvas canvas, int w, int h, boolean dark) {
        drawFeedScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.NAV_BAR);
        boolean topPos = snapshot.navPosition == GlassConfig.NavPosition.TOP;
        boolean classic = snapshot.navMode == GlassConfig.NavMode.CLASSIC;

        float targetCompact = 0f;
        if (snapshot.navMode == GlassConfig.NavMode.COMPACT) {
            targetCompact = 1f;
        } else if (snapshot.navMode == GlassConfig.NavMode.ADAPTIVE) {
            long now = SystemClock.uptimeMillis();
            boolean recentDrag = now - lastScrollDragMs < 2400;
            boolean recentTab = now - lastInteractionMs < 2200;
            if (tabPressed || recentTab) {
                targetCompact = 0f;
            } else if (draggingScene || recentDrag) {
                targetCompact = manualAdaptiveCompact ? 1f : 0f;
            } else {
                targetCompact = (scroll > 0.28f && scroll < 0.72f) ? 1f : 0f;
            }
        }
        boolean reduce = false;
        try { reduce = Motion.reduceMotion(); } catch (Throwable ignored) {}
        if (reduce) {
            adaptiveCompact = targetCompact;
        } else {
            adaptiveCompact += (targetCompact - adaptiveCompact) * 0.16f;
            if (Math.abs(targetCompact - adaptiveCompact) < 0.005f) {
                adaptiveCompact = targetCompact;
            } else {
                postInvalidateOnAnimation();
            }
        }

        float scale = classic ? 1f : (1f - 0.14f * adaptiveCompact);
        float barH = (classic ? 54f : 56f) * density * scale;
        float baseW = classic ? w : (w - 28f * density) * scale;
        float left = (w - baseW) / 2f;
        float marginV = classic ? 0f : 14f * density;
        if (topPos) {
            pill.set(left, marginV, left + baseW, marginV + barH);
        } else {
            pill.set(left, h - marginV - barH, left + baseW, h - marginV);
        }
        float pr = classic ? 0f : barH / 2f;

        int baseColor = dark ? 0xFF101216 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p, accentColorOverride);
        boolean solid = p.style == GlassConfig.Style.SOLID;

        if (p.shadow > 0 && !classic) GlassLook.shadow(canvas, pill, pr, density, dark, p);

        boolean blurred = false;
        if (!solid && GlassLook.needsBackdrop(p) && canUseHardwareBackdrop(canvas)) {
            blurred = drawBackdrop(canvas, w, h, dark, pill, pr, p, false, true, true);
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
        noteBody(pill, pr);
        drawNavIcons(canvas, dark, p);
    }

    /** Matches real seamless single-piece GlassTopBarHook (no seam, soft bottom fade). */
    private void drawTopBarPreview(Canvas canvas, int w, int h, boolean dark) {
        drawFeedScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.TOP_BAR);
        float barH = 68 * density;
        pill.set(0, 0, w, barH);
        noteBody(pill, 0f);
        int baseColor = dark ? 0xFF0E1014 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p, accentColorOverride);
        boolean solid = p.style == GlassConfig.Style.SOLID;

        int layer = canvas.saveLayer(0, 0, w, barH, null);
        boolean blurred = false;
        if (!solid && GlassLook.needsBackdrop(p) && canUseHardwareBackdrop(canvas)) {
            blurred = drawBackdrop(canvas, w, h, dark, pill, 0f, p, false, true, false);
        }
        float a = p.tintAlpha(dark, !solid && (blurred || !GlassLook.needsBackdrop(p)));
        if (!solid && p.style != GlassConfig.Style.CLEAR) a = Math.min(0.92f, a + 0.14f);
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
        canvas.drawRect(pill, fill);
        if (!solid) {
            float fadeStart = barH * 0.62f;
            fadePaint.setShader(new LinearGradient(0, fadeStart, 0, barH,
                    new int[]{0x00000000, 0x35000000, 0xA8000000, 0xFF000000},
                    new float[]{0f, 0.35f, 0.75f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, fadeStart, w, barH, fadePaint);
        } else if (p.edgeHighlight > 0) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, density * 0.75f));
            paint.setColor((Math.round(255 * (dark ? 0.18f : 0.12f) * p.edgeFactor()) << 24)
                    | (dark ? 0x00FFFFFF : 0x00000000));
            canvas.drawLine(0, barH - 0.5f, w, barH - 0.5f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        canvas.restoreToCount(layer);

        // Clean IG header: + on start, Instagram wordmark centered, heart on end
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int ink = dark ? Color.WHITE : 0xFF14161A;
        float cy = 36 * density;
        float edgePad = 22 * density;
        float plusX = rtl ? w - edgePad : edgePad;
        float heartX = rtl ? edgePad : w - edgePad;

        paint.setShader(null);
        paint.setColor(ink);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        float ps = 7.5f * density;
        canvas.drawLine(plusX - ps, cy, plusX + ps, cy, paint);
        canvas.drawLine(plusX, cy - ps, plusX, cy + ps, paint);
        drawHeartIcon(canvas, heartX, cy, 8f * density, ink);

        textPaint.setColor(ink);
        textPaint.setAlpha(255);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(17.5f * density);
        canvas.drawText("Instagram", w / 2f, cy + 6f * density, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
        paint.setStyle(Paint.Style.FILL);
    }

    /** Matches real GlassSheetHook (rounded top sheet over feed, no fake shadow). */
    private void drawSheetPreview(Canvas canvas, int w, int h, boolean dark) {
        drawFeedScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.SHEETS);
        float sr = 24 * density;
        pill.set(0, h * 0.24f, w, h + sr);
        int baseColor = dark ? 0xFF181A20 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p, accentColorOverride);
        boolean solid = p.style == GlassConfig.Style.SOLID;

        boolean blurred = false;
        if (!solid && GlassLook.needsBackdrop(p) && canUseHardwareBackdrop(canvas)) {
            blurred = drawBackdrop(canvas, w, h, dark, pill, sr, p, false, true, true);
        }
        float a = p.tintAlpha(dark, !solid && (blurred || !GlassLook.needsBackdrop(p)));
        if (!solid && p.style != GlassConfig.Style.CLEAR && p.tint > 5) a = Math.min(0.95f, a + 0.14f);
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
        canvas.drawRoundRect(pill, sr, sr, fill);
        if (p.glassGlow > 0 && !solid) GlassLook.glow(canvas, pill, sr, density, dark, p);
        if (p.edgeHighlight > 0) GlassLook.rim(canvas, pill, sr, density, dark, p);
        subRect.set(pill.left, pill.top, pill.right, Math.min(h, pill.top + 84 * density));
        noteBody(subRect, sr);

        // Grab handle + mock comments with heart icons
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int ink = dark ? Color.WHITE : 0xFF1A1C20;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((ink & 0x00FFFFFF) | 0x55000000);
        float top = pill.top;
        r.set(w / 2f - 18 * density, top + 8 * density, w / 2f + 18 * density, top + 12 * density);
        canvas.drawRoundRect(r, 2 * density, 2 * density, paint);

        for (int i = 0; i < 2; i++) {
            float ry = top + (24 + i * 38) * density;
            float avX = rtl ? w - 26 * density : 26 * density;
            float heartX = rtl ? 24 * density : w - 24 * density;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(POSTS[i % POSTS.length][0]);
            canvas.drawCircle(avX, ry + 12 * density, 11 * density, paint);

            float line1W = w * (i == 0 ? 0.36f : 0.28f);
            float line2W = w * (i == 0 ? 0.56f : 0.46f);
            float startX = rtl ? w - 46 * density : 46 * density;
            paint.setColor((ink & 0x00FFFFFF) | 0xCC000000);
            r.set(rtl ? startX - line1W : startX, ry + 4 * density,
                    rtl ? startX : startX + line1W, ry + 11 * density);
            canvas.drawRoundRect(r, 4 * density, 4 * density, paint);
            paint.setColor((ink & 0x00FFFFFF) | 0x55000000);
            r.set(rtl ? startX - line2W : startX, ry + 16 * density,
                    rtl ? startX : startX + line2W, ry + 22 * density);
            canvas.drawRoundRect(r, 3 * density, 3 * density, paint);
            drawHeartIcon(canvas, heartX, ry + 13 * density, 5.5f * density, (ink & 0x00FFFFFF) | 0x77000000);
        }
    }

    private void drawChatPreview(Canvas canvas, int w, int h, boolean dark) {
        drawChatScene(canvas, w, h, dark);
        GlassConfig.Params p = snapshot.forSurface(GlassConfig.Surface.CHATS);
        int baseColor = dark ? 0xFF0E1015 : Color.WHITE;
        int tintRgb = GlassLook.resolveTintColor(baseColor, dark, p, accentColorOverride);
        boolean solid = p.style == GlassConfig.Style.SOLID;
        boolean hw = canUseHardwareBackdrop(canvas);
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;

        // 1) Seamless glass chat header with soft fade into messages
        float headH = 54 * density;
        pill.set(0, 0, w, headH);
        int layer = canvas.saveLayer(0, 0, w, headH, null);
        boolean headBlur = false;
        if (!solid && GlassLook.needsBackdrop(p) && hw) {
            headBlur = drawBackdrop(canvas, w, h, dark, pill, 0f, p, true, true, false);
        }
        float ha = p.tintAlpha(dark, !solid && (headBlur || !GlassLook.needsBackdrop(p))) * (solid ? 1f : 0.72f);
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * Math.min(1f, ha)) << 24));
        canvas.drawRect(pill, fill);
        if (!solid) {
            float fadeStart = headH * 0.72f;
            fadePaint.setShader(new LinearGradient(0, fadeStart, 0, headH,
                    new int[]{0x00000000, 0xA0000000, 0xFF000000},
                    new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, fadeStart, w, headH, fadePaint);
        }
        canvas.restoreToCount(layer);

        // Round glass header drops (back, call, video)
        float dr = 16 * density;
        float cy = headH * 0.50f;
        int ink = dark ? Color.WHITE : 0xFF14161A;
        float backX = rtl ? w - 24 * density : 24 * density;
        float callX = rtl ? 60 * density : w - 60 * density;
        float videoX = rtl ? 24 * density : w - 24 * density;
        float[] dropXs = {backX, callX, videoX};
        for (int i = 0; i < dropXs.length; i++) {
            float dx = dropXs[i];
            subRect.set(dx - dr, cy - dr, dx + dr, cy + dr);
            GlassLook.chatDrop(canvas, subRect, dr, density, dark, baseColor, p, accentColorOverride);
            paint.setShader(null);
            paint.setColor(ink);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if (i == 0) {
                float dir = rtl ? -1f : 1f;
                canvas.drawLine(dx - 5 * density * dir, cy, dx + 5 * density * dir, cy, paint);
                canvas.drawLine(dx - 5 * density * dir, cy, dx - 1 * density * dir, cy - 4 * density, paint);
                canvas.drawLine(dx - 5 * density * dir, cy, dx - 1 * density * dir, cy + 4 * density, paint);
            } else if (i == 1) {
                // Phone handset curve
                iconPath.reset();
                iconPath.moveTo(dx - 4.5f * density, cy - 3.5f * density);
                iconPath.quadTo(dx - 3f * density, cy + 3f * density, dx + 4.5f * density, cy + 4.5f * density);
                canvas.drawPath(iconPath, paint);
            } else {
                // Video camera box + lens triangle
                r.set(dx - 6 * density, cy - 4 * density, dx + 2 * density, cy + 4 * density);
                canvas.drawRoundRect(r, 2 * density, 2 * density, paint);
                iconPath.reset();
                iconPath.moveTo(dx + 2.5f * density, cy);
                iconPath.lineTo(dx + 6.5f * density, cy - 3 * density);
                iconPath.lineTo(dx + 6.5f * density, cy + 3 * density);
                iconPath.close();
                canvas.drawPath(iconPath, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
        float avX = rtl ? w - 58 * density : 58 * density;
        paint.setColor(POSTS[0][0]);
        canvas.drawCircle(avX, cy, 12 * density, paint);
        textPaint.setColor(ink);
        textPaint.setTextSize(13f * density);
        textPaint.setTextAlign(rtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
        String name = getContext().getString(R.string.ig_glass_preview_chat_name);
        canvas.drawText(name, rtl ? w - 76 * density : 76 * density, cy + 4.5f * density, textPaint);

        // 2) Message bar glass capsule
        float capH = 42 * density;
        subRect.set(12 * density, h - capH - 10 * density, w - 12 * density, h - 10 * density);
        float cr = capH / 2f;
        if (p.shadow > 0) GlassLook.shadow(canvas, subRect, cr, density, dark, p);
        boolean capBlur = false;
        if (!solid && GlassLook.needsBackdrop(p) && hw) {
            capBlur = drawBackdrop(canvas, w, h, dark, subRect, cr, p, true, false, true);
        }
        float ca = p.tintAlpha(dark, !solid && (capBlur || !GlassLook.needsBackdrop(p)));
        fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * ca) << 24));
        canvas.drawRoundRect(subRect, cr, cr, fill);
        if (p.glassGlow > 0 && !solid) GlassLook.glow(canvas, subRect, cr, density, dark, p);
        if (p.edgeHighlight > 0) GlassLook.rim(canvas, subRect, cr, density, dark, p);
        noteBody(subRect, cr);

        float camX = rtl ? subRect.right - 21 * density : subRect.left + 21 * density;
        paint.setColor(0xFF4C68D7);
        canvas.drawCircle(camX, subRect.centerY(), 14 * density, paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(camX, subRect.centerY(), 4.5f * density, paint);

        textPaint.setColor((ink & 0x00FFFFFF) | 0x88000000);
        textPaint.setTextSize(12.5f * density);
        String msgHint = getContext().getString(R.string.ig_glass_preview_message_hint);
        canvas.drawText(msgHint, rtl ? subRect.right - 44 * density : subRect.left + 44 * density,
                subRect.centerY() + 4.5f * density, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    @android.annotation.TargetApi(31)
    private boolean drawBackdrop(Canvas canvas, int w, int h, boolean dark, RectF box, float pr,
                                 GlassConfig.Params p, boolean chatScene, boolean primarySlot,
                                 boolean allowLens) {
        try {
            boolean useLens = allowLens && GlassLook.usesLens(p);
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
        float s = Math.min(9.5f * density, pill.height() * 0.21f);
        boolean reduce = false;
        try { reduce = Motion.reduceMotion(); } catch (Throwable ignored) {}
        boolean autoHop = !reduce && (!interactive || (!tabPressed && SystemClock.uptimeMillis() - lastInteractionMs > 5000));
        int sel = autoHop ? HOPS[(int) ((SystemClock.uptimeMillis() / 2200) % HOPS.length)] : selectedTab;
        if (autoHop) selectedTab = sel;

        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        float padH = 5f * density, padV = 5f * density;
        target.set(pill.left + slot * sel + padH, pill.top + padV,
                pill.left + slot * (sel + 1) - padH, pill.bottom - padV);
        boolean moving = motion.step(target, tabPressed, density, p.lensAnimation, p.lensElasticity);
        GlassLook.selectionLens(c, motion.out, density, dark, motion.pressAmount(), motion.velocityNorm(), p);
        lensRect.set(motion.out);
        if (moving) postInvalidateOnAnimation();

        for (int i = 0; i < 5; i++) {
            float cx = pill.left + slot * (i + 0.5f);
            boolean active = i == sel;
            drawIgTabIcon(c, i, cx, cy, s, ink, active);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    /** Clean Instagram-style tab icons: Home, Reels, DMs, Search, Profile. */
    private void drawIgTabIcon(Canvas c, int index, float cx, float cy, float s, int ink, boolean active) {
        paint.setShader(null);
        paint.setColor(ink);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        float sw = (active ? 2.1f : 1.75f) * density;
        paint.setStrokeWidth(sw);

        switch (index) {
            case 0: // Home house
                iconPath.reset();
                iconPath.moveTo(cx, cy - s);
                iconPath.lineTo(cx + s, cy - s * 0.15f);
                iconPath.lineTo(cx + s, cy + s);
                iconPath.lineTo(cx + s * 0.3f, cy + s);
                iconPath.lineTo(cx + s * 0.3f, cy + s * 0.35f);
                iconPath.lineTo(cx - s * 0.3f, cy + s * 0.35f);
                iconPath.lineTo(cx - s * 0.3f, cy + s);
                iconPath.lineTo(cx - s, cy + s);
                iconPath.lineTo(cx - s, cy - s * 0.15f);
                iconPath.close();
                paint.setStyle(active ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
                c.drawPath(iconPath, paint);
                break;
            case 1: // Reels frame + play triangle
                r.set(cx - s, cy - s, cx + s, cy + s);
                paint.setStyle(active ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
                c.drawRoundRect(r, s * 0.38f, s * 0.38f, paint);
                iconPath.reset();
                iconPath.moveTo(cx - s * 0.25f, cy - s * 0.38f);
                iconPath.lineTo(cx + s * 0.42f, cy);
                iconPath.lineTo(cx - s * 0.25f, cy + s * 0.38f);
                iconPath.close();
                paint.setStyle(Paint.Style.FILL);
                if (active) paint.setColor(isPreviewDark() ? 0xFF14161A : Color.WHITE);
                c.drawPath(iconPath, paint);
                break;
            case 2: // DM paper plane
                iconPath.reset();
                iconPath.moveTo(cx + s, cy - s * 0.85f);
                iconPath.lineTo(cx - s, cy - s * 0.15f);
                iconPath.lineTo(cx - s * 0.15f, cy + s * 0.18f);
                iconPath.lineTo(cx + s * 0.22f, cy + s);
                iconPath.close();
                paint.setStyle(active ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
                c.drawPath(iconPath, paint);
                break;
            case 3: // Search magnifying glass
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth((active ? 2.5f : 1.85f) * density);
                c.drawCircle(cx - s * 0.14f, cy - s * 0.14f, s * 0.68f, paint);
                c.drawLine(cx + s * 0.36f, cy + s * 0.36f, cx + s * 0.95f, cy + s * 0.95f, paint);
                break;
            case 4: // Profile circle + person
            default:
                paint.setStyle(Paint.Style.STROKE);
                c.drawCircle(cx, cy, s, paint);
                paint.setStyle(active ? Paint.Style.FILL : Paint.Style.STROKE);
                c.drawCircle(cx, cy - s * 0.22f, s * 0.32f, paint);
                r.set(cx - s * 0.58f, cy + s * 0.25f, cx + s * 0.58f, cy + s * 1.15f);
                c.drawArc(r, 200f, 140f, false, paint);
                break;
        }
    }

    private void drawHeartIcon(Canvas c, float cx, float cy, float s, int color) {
        paint.setShader(null);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f * density);
        paint.setStrokeJoin(Paint.Join.ROUND);
        iconPath.reset();
        iconPath.moveTo(cx, cy + s * 0.85f);
        iconPath.cubicTo(cx - s * 1.25f, cy + s * 0.15f, cx - s * 1.15f, cy - s * 0.95f, cx, cy - s * 0.25f);
        iconPath.cubicTo(cx + s * 1.15f, cy - s * 0.95f, cx + s * 1.25f, cy + s * 0.15f, cx, cy + s * 0.85f);
        c.drawPath(iconPath, paint);
        paint.setStyle(Paint.Style.FILL);
    }
}
