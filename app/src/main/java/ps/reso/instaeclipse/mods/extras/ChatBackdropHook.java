package ps.reso.instaeclipse.mods.extras;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.ui.seekbar.StoryBarArt;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Living chat background: three soft blobs in the Characters design's colours drift slowly behind
 * the messages of a DM chat, and a wave rolls up from the message bar when you send. Drawn by our
 * own view, put into {@code thread_fragment_container} right above Instagram's chat background.
 * It runs at about 15 frames a second (full speed only for the second a send wave lasts), stops as
 * soon as the chat is not on screen, and stays still with phone animations off or battery saver on.
 */
public final class ChatBackdropHook {
    private static final String TAG = "(InstaEclipse | ChatBackdrop): ";

    private static int containerId = -1, backgroundId, editId;
    private static final Set<View> watched = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<View> watchedEdits = Collections.newSetFromMap(new WeakHashMap<>());
    private static WeakReference<Backdrop> current = new WeakReference<>(null);

    private ChatBackdropHook() {}

    private static int style() {
        return FeatureFlags.seekBarDesign(FeatureFlags.seekBarChat);
    }

    /** Called on every activity resume. */
    @SuppressLint("DiscouragedApi")
    public static void watchActivity(Activity a) {
        if (a == null) return;
        try {
            if (containerId == -1) {
                String pkg = a.getPackageName();
                containerId = a.getResources().getIdentifier("thread_fragment_container", "id", pkg);
                backgroundId = a.getResources().getIdentifier("thread_background_view_container", "id", pkg);
                editId = a.getResources().getIdentifier("row_thread_composer_edittext", "id", pkg);
                if (containerId == 0) ModuleLog.line(TAG + "no thread_fragment_container in this Instagram");
            }
            if (containerId == 0) return;
            View root = a.getWindow().getDecorView();
            if (watched.add(root)) root.getViewTreeObserver().addOnGlobalLayoutListener(() -> find(root));
            find(root);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    private static void find(View root) {
        try {
            int style = style();
            Backdrop known = current.get();
            if (known != null && known.isAttachedToWindow() && known.getRootView() == root.getRootView()) {
                known.restyle(style);
                return;
            }
            if (style <= 0) return;
            View c = root.findViewById(containerId);
            if (!(c instanceof ViewGroup frame) || !c.isShown()) return;
            Backdrop b = null;
            for (int i = 0; i < frame.getChildCount(); i++)
                if (frame.getChildAt(i) instanceof Backdrop old) b = old;
            if (b == null) {
                int at = 0;
                View bg = backgroundId == 0 ? null : frame.findViewById(backgroundId);
                if (bg != null && bg.getParent() == frame) at = frame.indexOfChild(bg) + 1;
                b = new Backdrop(frame.getContext());
                frame.addView(b, at, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ModuleLog.line(TAG + "living background in chat, design " + style);
            }
            b.restyle(style);
            current = new WeakReference<>(b);
            View edit = editId == 0 ? null : frame.findViewById(editId);
            if (edit instanceof TextView tv && watchedEdits.add(tv)) tv.addTextChangedListener(new SendWatcher());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ find: " + t);
        }
    }

    /** Instagram empties the message box in one go when a message is sent. */
    private static final class SendWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void afterTextChanged(Editable s) {}

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
            if (start != 0 || count != 0 || before == 0 || s.length() != 0) return;
            Backdrop b = current.get();
            if (b != null && b.isAttachedToWindow()) b.pulse();
        }
    }

    public static final class Backdrop extends View {
        private static final float R0 = 1000f;          // shaders are made at this radius and scaled
        private static final long WAVE_MS = 1400;
        private static final float[] SX = {0.19f, 0.13f, 0.16f}, SY = {0.15f, 0.21f, 0.11f};
        private static final float[] OX = {0f, 2.1f, 4.2f}, OY = {1.3f, 3.6f, 0.4f};

        private final Paint paint = new Paint(Paint.DITHER_FLAG);
        private final Matrix m = new Matrix();
        private final RadialGradient[] blobs = new RadialGradient[3];
        private RadialGradient wave;
        private final Runnable tick = this::invalidate;
        private int style = -1;
        private int first;                               // which blob gets which colour, moves on each send
        private float phase = (SystemClock.uptimeMillis() % 100000) / 1000f;
        private long last, waveAt = -1;
        private boolean visible;
        private PowerManager pm;

        public Backdrop(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        public void restyle(int s) {
            if (s <= 0) {
                if (getVisibility() != GONE) setVisibility(GONE);
                return;
            }
            if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
            if (s == style) return;
            style = s;
            build();
            invalidate();
        }

        private void build() {
            int[] p = StoryBarArt.palette(style);
            float[] hsv = new float[3];
            Color.colorToHSV(blend(p[0], p[1]), hsv);
            hsv[0] = (hsv[0] + 40f) % 360f;
            int[] cols = {p[0], p[1], Color.HSVToColor(hsv)};
            boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            int alpha = dark ? 0x70 : 0x48;
            for (int i = 0; i < 3; i++) {
                int c = cols[i];
                blobs[i] = new RadialGradient(0, 0, R0,
                        new int[]{withAlpha(c, alpha), withAlpha(c, alpha / 3), withAlpha(c, 0)},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            }
            int w = cols[1];
            wave = new RadialGradient(0, 0, R0,
                    new int[]{withAlpha(w, 0), withAlpha(w, 0), withAlpha(w, dark ? 0x90 : 0x60), withAlpha(w, 0)},
                    new float[]{0f, 0.7f, 0.9f, 1f}, Shader.TileMode.CLAMP);
        }

        public void pulse() {
            first = (first + 1) % 3;
            waveAt = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override
        protected void onConfigurationChanged(Configuration c) {
            super.onConfigurationChanged(c);
            if (style > 0) build();
        }

        @Override
        public void onVisibilityAggregated(boolean isVisible) {
            super.onVisibilityAggregated(isVisible);
            visible = isVisible;
            if (isVisible) {
                last = 0;
                invalidate();
            } else {
                removeCallbacks(tick);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(tick);
            super.onDetachedFromWindow();
        }

        private boolean moving() {
            if (!visible || !isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) return false;
            if (pm == null) pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
            return pm == null || !pm.isPowerSaveMode();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (style <= 0 || blobs[0] == null) return;
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            boolean moving = moving();
            long now = SystemClock.uptimeMillis();
            float k = waveAt < 0 ? 1f : (now - waveAt) / (float) WAVE_MS;
            if (k >= 1f) waveAt = -1;
            if (moving && last != 0) {
                float dt = Math.min(100, now - last) / 1000f;
                float rush = waveAt < 0 ? 0f : (1f - k) * (1f - k) * 6f;   // blobs rush for a moment after a send
                phase += dt * (1f + rush);
            }
            last = now;

            float r = Math.max(w, h) * 0.6f;
            for (int i = 0; i < 3; i++) {
                float x = w * (0.5f + 0.42f * (float) Math.sin(phase * SX[i] + OX[i]));
                float y = h * (0.5f + 0.42f * (float) Math.cos(phase * SY[i] + OY[i]));
                m.setScale(r / R0, r / R0);
                m.postTranslate(x, y);
                RadialGradient g = blobs[(i + first) % 3];
                g.setLocalMatrix(m);
                paint.setShader(g);
                paint.setAlpha(255);
                canvas.drawRect(0, 0, w, h, paint);
            }
            if (waveAt >= 0 && moving) {
                float e = 1f - (1f - k) * (1f - k) * (1f - k);     // ease out
                float wr = Math.max(1f, h * 1.2f * e);
                m.setScale(wr / R0, wr / R0);
                m.postTranslate(w * 0.8f, h);
                wave.setLocalMatrix(m);
                paint.setShader(wave);
                paint.setAlpha((int) (255 * (1f - k)));
                canvas.drawRect(0, 0, w, h, paint);
            } else if (!moving) {
                waveAt = -1;
            }
            paint.setShader(null);

            removeCallbacks(tick);
            if (!moving) return;
            if (waveAt >= 0) postInvalidateOnAnimation();
            else postDelayed(tick, 66);
        }

        private static int blend(int a, int b) {
            return Color.rgb((Color.red(a) + Color.red(b)) / 2, (Color.green(a) + Color.green(b)) / 2, (Color.blue(a) + Color.blue(b)) / 2);
        }

        private static int withAlpha(int c, int a) {
            return (c & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24);
        }
    }
}
