package ps.reso.instaeclipse.ui.seekbar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.mods.extras.ChatBackdropHook;
import ps.reso.instaeclipse.mods.extras.VoiceWaveHook;

/**
 * A live preview of one place the Characters drive, drawn with the same code Instagram's copy
 * uses: the feed video bar, pull to refresh, the double-tap like, the story bar, the story rings,
 * the voice recording wave and the chat background. Only the scenery around it (a post, a list,
 * a few bubbles) is made up. It plays by itself; a double-tap on the like preview likes again.
 */
public final class PlacePreviewView extends View {

    public static final int REELS = 0, FEED = 1, REFRESH = 2, LIKE = 3, STORY = 4, CHAT = 5, RING = 6, VOICE = 7;

    private static final float[][] AVATARS = {{0.93f, 0.55f, 0.45f}, {0.45f, 0.62f, 0.93f}, {0.55f, 0.80f, 0.55f}, {0.85f, 0.62f, 0.90f}};

    private final int place, style;
    private final float dp;
    private final boolean dark;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final long born = SystemClock.uptimeMillis();
    private SeekBarArt bar;
    private StoryBarArt story;
    private RingArt[] rings;
    private LikeBurst burst;
    private float burstX = Float.NaN, burstY;
    private long nextLike, lastTap;
    private final List<RectF> filled = new ArrayList<>();
    private float[] wave;
    private long waveAt;
    private int waveSeed = 7;
    private ChatBackdropHook.Backdrop backdrop;
    private long nextSend;

    private PlacePreviewView(Context ctx, int place, int style, boolean dark) {
        super(ctx);
        this.place = place;
        this.style = style;
        this.dark = dark;
        dp = ctx.getResources().getDisplayMetrics().density;
        if (place == FEED || place == REFRESH) bar = new SeekBarArt(style);
        if (place == STORY) story = new StoryBarArt(style);
        if (place == RING) {
            rings = new RingArt[4];
            for (int i = 0; i < rings.length; i++) rings[i] = new RingArt(style, 9173 * (i + 1));
        }
        nextLike = born + 500;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** The preview for {@code place} in design {@code style}; the chat one comes with its moving background. */
    public static View make(Context ctx, int place, int style, boolean dark) {
        if (place == REELS) return new SeekBarPreviewView(ctx, style);
        PlacePreviewView v = new PlacePreviewView(ctx, place, style, dark);
        if (place != CHAT) return v;
        FrameLayout stage = new FrameLayout(ctx);
        ChatBackdropHook.Backdrop back = new ChatBackdropHook.Backdrop(ctx);
        back.restyle(style);
        v.backdrop = back;
        stage.addView(back, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        stage.addView(v, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return stage;
    }

    /** How tall the preview card is for a place, in dp. */
    public static int heightDp(int place) {
        switch (place) {
            case FEED: case LIKE: return 200;
            case REFRESH: case CHAT: return 180;
            case RING: return 112;
            case STORY: return 150;
            case VOICE: return 96;
            default: return 132;
        }
    }

    /** The stage colour behind a place (dark for media, the page's own for app screens). */
    public static int stage(int place, boolean dark) {
        switch (place) {
            case REELS: case STORY: case FEED: case LIKE: return 0xFF23262B;
            default: return dark ? 0xFF1C1B1F : 0xFFF4F1F2;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        switch (place) {
            case FEED: drawFeed(c, w, h, now); break;
            case REFRESH: drawRefresh(c, w, h, now); break;
            case LIKE: drawLike(c, w, h, now); break;
            case STORY: drawStory(c, w, h, now); break;
            case CHAT: drawChat(c, w, h, now); return;          // the backdrop moves by itself, the bubbles stay still
            case RING: drawRings(c, w, h, now); break;
            case VOICE: drawVoice(c, w, h, now); break;
            default: break;
        }
        postInvalidateOnAnimation();
    }

    private int ink(int alpha) {
        return (dark ? 0x00FFFFFF : 0x00000000) | (alpha << 24);
    }

    private void line(Canvas c, float l, float t, float r, float hgt, int color) {
        fill.setShader(null);
        fill.setColor(color);
        rect.set(l, t, r, t + hgt);
        c.drawRoundRect(rect, hgt / 2f, hgt / 2f, fill);
    }

    /** A video post: the design on our feed seek bar at the bottom of the video, as on the feed. */
    private void drawFeed(Canvas c, int w, int h, long now) {
        float pad = 12f * dp;
        fill.setColor(0x33FFFFFF);
        c.drawCircle(pad + 12f * dp, pad + 12f * dp, 12f * dp, fill);
        line(c, pad + 32f * dp, pad + 8f * dp, pad + 120f * dp, 8f * dp, 0x55FFFFFF);
        float top = pad * 2f + 24f * dp;
        rect.set(0f, top, w, h);
        fill.setShader(new android.graphics.LinearGradient(0f, top, w, h, 0xFF3A4D63, 0xFF6B4A5E, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);
        fill.setShader(null);
        // The same numbers as the feed bar: smaller characters, the track 14dp above the bar's bottom.
        float u = dp * 1.4f * (bar.below() >= 8f ? 0.5f : 0.6f);
        float cy = Math.min(h - 14f * dp, h - bar.below() * u);
        float prog = (now - born) % 12000L / 12000f;
        bar.tint(null);
        bar.draw(c, pad + 4f * dp, w - pad - 4f * dp, cy, prog, false, u, now);
    }

    /** A list pulled down and let go, with the character drawn the way the refresh hook does. */
    private void drawRefresh(Canvas c, int w, int h, long now) {
        long t = (now - born) % 4200L;
        float distance = 64f * dp, pull;
        boolean refreshing = false;
        if (t < 1100) {
            float k = t / 1100f;
            pull = 1.2f * (1f - (1f - k) * (1f - k));
        } else if (t < 1300) {
            pull = 1.2f - 0.2f * (t - 1100) / 200f;
        } else if (t < 3100) {
            pull = 1f;
            refreshing = true;
        } else if (t < 3500) {
            float k = (t - 3100) / 400f;
            pull = 1f - k * k;
        } else {
            pull = 0f;
        }
        float open = pull * distance;
        if (pull > 0f) {
            float u = Math.min(dp * 1.15f, distance / 44f);
            float below = bar.below() * u, above = 30f * u;
            float grow = Math.min(pull, 1f);
            float half = w * (0.18f + 0.24f * grow);
            float mid = w / 2f;
            float sy = Math.max(0.55f, Math.min(1.45f, open / distance));
            float cy = Math.min((open + above - below) / 2f, open - below * sy);
            float prog = refreshing ? ((t - 1300) % 1400L) / 1400f : grow;
            int n = c.save();
            c.clipRect(0f, 0f, w, open + 1f);
            c.scale(1f, sy, mid, cy);
            bar.tint(null);
            bar.draw(c, mid - half, mid + half, cy, prog, refreshing, u, now);
            c.restoreToCount(n);
        }
        // The list itself, a few placeholder rows.
        c.save();
        c.translate(0f, open);
        float pad = 16f * dp;
        for (int i = 0; i < 4; i++) {
            float y = pad + i * 52f * dp;
            fill.setShader(null);
            fill.setColor(ink(28));
            c.drawCircle(pad + 18f * dp, y + 18f * dp, 18f * dp, fill);
            line(c, pad + 48f * dp, y + 8f * dp, w * (0.55f + 0.1f * (i % 2)), 9f * dp, ink(40));
            line(c, pad + 48f * dp, y + 24f * dp, w * (0.75f - 0.1f * (i % 3)), 8f * dp, ink(22));
        }
        c.restore();
    }

    /** A post that gets double-tapped every few seconds; a double-tap of yours likes it too. */
    private void drawLike(Canvas c, int w, int h, long now) {
        fill.setShader(new android.graphics.LinearGradient(0f, 0f, w, h, 0xFF2E5A57, 0xFF5B4B72, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0f, 0f, w, h, fill);
        fill.setShader(null);
        if (burst == null && now >= nextLike) {
            burst = LikeBurst.of(style, now);
            burstX = w / 2f;
            burstY = h / 2f;
        }
        if (burst != null && !burst.draw(c, burstX, burstY, Math.min(h * 0.5f, 96f * dp), now)) {
            burst = null;
            nextLike = now + 1600;
        }
    }

    /** Three story segments filling one after another, the design on the played parts. */
    private void drawStory(Canvas c, int w, int h, long now) {
        float pad = 8f * dp, gap = 4f * dp, top = 12f * dp, th = 2.5f * dp;
        int parts = 3;
        float seg = (w - 2 * pad - gap * (parts - 1)) / parts;
        float p = (now - born) % 15000L / 5000f;               // 0..3 across the three segments
        filled.clear();
        float headX = Float.NaN, headY = top + th / 2f;
        fill.setShader(null);
        for (int i = 0; i < parts; i++) {
            float l = pad + i * (seg + gap);
            fill.setColor(0x59FFFFFF);
            rect.set(l, top, l + seg, top + th);
            c.drawRoundRect(rect, th / 2f, th / 2f, fill);
            float k = Math.max(0f, Math.min(1f, p - i));
            if (k > 0f) filled.add(new RectF(l, top, l + seg * k, top + th));
            if (k > 0f && k < 1f) headX = l + seg * k;
        }
        float t = android.animation.ValueAnimator.areAnimatorsEnabled() ? now / 1000f : 0f;
        story.draw(c, filled, th / 2f, pad, w - pad, headX, headY, 1, dp, t);
        // The poster's name under the bar.
        fill.setColor(0x40FFFFFF);
        c.drawCircle(pad + 14f * dp, top + 28f * dp, 14f * dp, fill);
        line(c, pad + 36f * dp, top + 23f * dp, pad + 120f * dp, 9f * dp, 0x66FFFFFF);
    }

    /** A row of unseen story rings, each with its own moving ring. */
    private void drawRings(Canvas c, int w, int h, long now) {
        int n = rings.length;
        float r = 30f * dp, stroke = 2.5f * dp, cell = w / (float) n, cy = 12f * dp + r;
        boolean moving = android.animation.ValueAnimator.areAnimatorsEnabled();
        for (int i = 0; i < n; i++) {
            float cx = cell * (i + 0.5f);
            float[] a = AVATARS[i];
            fill.setShader(null);
            fill.setColor(android.graphics.Color.rgb((int) (a[0] * 200), (int) (a[1] * 200), (int) (a[2] * 200)));
            c.drawCircle(cx, cy, r - 2.5f * stroke, fill);
            rect.set(cx - r + stroke / 2f, cy - r + stroke / 2f, cx + r - stroke / 2f, cy + r - stroke / 2f);
            rings[i].draw(c, rect, stroke, moving ? now : 0L, moving);
            line(c, cx - 22f * dp, cy + r + 10f * dp, cx + 22f * dp, 8f * dp, ink(40));
        }
    }

    /** The recording bar: the wave grows as you speak and the pearl rides the newest bar. */
    private void drawVoice(Canvas c, int w, int h, long now) {
        float pad = 12f * dp, pillH = 48f * dp, top = (h - pillH) / 2f;
        fill.setShader(null);
        fill.setColor(dark ? 0xFF2B2930 : 0xFFFFFFFF);
        rect.set(pad, top, w - pad, top + pillH);
        c.drawRoundRect(rect, pillH / 2f, pillH / 2f, fill);
        fill.setColor(0xFFE5484D);
        c.drawCircle(pad + 24f * dp, top + pillH / 2f, 5f * dp, fill);
        float left = pad + 44f * dp, right = w - pad - 24f * dp, stride = 5f * dp;
        int max = Math.max(4, (int) ((right - left) / stride));
        int count = (int) Math.min(max, 4 + (now - born) % 9000L / 140L);
        if (wave == null || wave.length != count || now - waveAt > 140) {
            float[] next = new float[count];
            for (int i = 0; i < count; i++) {
                int s = (i * 7919 + waveSeed * 104729) & 0xFFFF;
                float v = 0.25f + 0.75f * Math.abs((float) Math.sin(s * 0.37f + i * 0.9f));
                next[i] = Math.max(1.5f * dp, v * 14f * dp);
            }
            if (count < 6) waveSeed++;
            wave = next;
            waveAt = now;
        }
        VoiceWaveHook.preview(this, c, style, left, stride, top + pillH / 2f, wave, 2.6f * dp,
                dark ? 0x99FFFFFF : 0x99000000, Float.NaN);
    }

    /** A few bubbles over the moving background; every few seconds one is "sent" and the background waves. */
    private void drawChat(Canvas c, int w, int h, long now) {
        float pad = 12f * dp;
        float[][] msgs = {{0f, 0.55f}, {1f, 0.45f}, {0f, 0.35f}, {1f, 0.6f}};
        float y = pad;
        for (float[] m : msgs) {
            float bw = w * m[1], bh = 30f * dp;
            boolean mine = m[0] > 0f;
            fill.setShader(null);
            fill.setColor(mine ? 0xFF7B4DFF : (dark ? 0xFF2B2930 : 0xFFFFFFFF));
            float l = mine ? w - pad - bw : pad;
            rect.set(l, y, l + bw, y + bh);
            c.drawRoundRect(rect, bh / 2f, bh / 2f, fill);
            y += bh + 8f * dp;
        }
        if (backdrop != null && now >= nextSend) {
            if (nextSend != 0) backdrop.pulse();
            nextSend = now + 3600;
        }
        postInvalidateDelayed(nextSend - now);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (place != LIKE) return super.onTouchEvent(e);
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) return true;
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            long now = SystemClock.uptimeMillis();
            if (now - lastTap < 320) {
                burst = LikeBurst.of(style, now);
                burstX = e.getX();
                burstY = e.getY();
                lastTap = 0;
                invalidate();
            } else {
                lastTap = now;
            }
            performClick();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
