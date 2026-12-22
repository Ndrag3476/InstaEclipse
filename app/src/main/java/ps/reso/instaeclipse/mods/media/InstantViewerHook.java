package ps.reso.instaeclipse.mods.media;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.result.ClassData;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Extras for the Instants (quicksnap) viewer: swipe to the next Instant, pinch to zoom, a save
 * button and screenshots.
 *
 * <p>The viewer and the Instants camera are two modes of one Compose fragment, so everything here
 * works on the fragment's window and root view and never touches Compose. The fragment is found by
 * its QuickSnapViewerQPPlugin field (a name Instagram keeps), its mode by the MutableState field
 * holding the enum CAMERA / CONSUMPTION.
 */
public class InstantViewerHook {

    private static final String TAG = "(InstaEclipse | InstantViewer) ";
    private static final String PLUGIN = "com.instagram.quicksnap.unified.QuickSnapViewerQPPlugin";
    private static final String MUTABLE_STATE = "androidx.compose.runtime.MutableState";
    private static final String[] STATUS = {
            "InstantsSwipe", "InstantsZoom", "InstantsDownloadButton", "InstantsScreenshots"};

    // The open Instants screen (main thread, except the window which the screenshot hooks read).
    private static WeakReference<Object> fragment = new WeakReference<>(null);
    private static volatile WeakReference<Window> window = new WeakReference<>(null);
    private static Field modeField;
    private static Method stateValue;

    public void install(ClassLoader cl) {
        try {
            Class<?> host = findFragment(cl);
            if (host == null) {
                missing();
                return;
            }
            stateValue = Class.forName(MUTABLE_STATE, false, cl).getMethod("getValue");
            hook(host, "onCreate", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { JitGuard.tick(p.method);
                    // Before Instagram marks the window secure in this very method.
                    opened(p.thisObject);
                }
            }, Bundle.class);
            hook(host, "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { JitGuard.tick(p.method);
                    opened(p.thisObject);
                    resumed(p.thisObject);
                }
            });
            hook(host, "onPause", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { JitGuard.tick(p.method);
                    if (fragment.get() == p.thisObject) paused();
                }
            });
            hook(host, "onDestroy", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { JitGuard.tick(p.method);
                    if (fragment.get() != p.thisObject) return;
                    paused();
                    fragment = new WeakReference<>(null);
                    window = new WeakReference<>(null);
                }
            });
            FeatureStatusTracker.setHooked("InstantsSwipe");
            FeatureStatusTracker.setHooked("InstantsZoom");
            FeatureStatusTracker.setHooked("InstantsDownloadButton");
            FeatureStatusTracker.setHooked("InstantsScreenshots");
            ModuleLog.line(TAG + "✅ viewer hooked: " + host.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ install: " + t);
            for (String id : STATUS) FeatureStatusTracker.setBroken(id);
        }
    }

    private static void missing() {
        ModuleLog.line(TAG + "⚠️ viewer screen not found");
        for (String id : STATUS) {
            FeatureStatusTracker.setMissing(id, "the Instants viewer was not found in this Instagram version");
        }
    }

    private static void hook(Class<?> host, String name, XC_MethodHook hook, Class<?>... args) throws Throwable {
        Method m = host.getDeclaredMethod(name, args);
        m.setAccessible(true);
        XposedBridge.hookMethod(m, hook);
    }

    private static Class<?> findFragment(ClassLoader cl) throws Throwable {
        if (Module.dexKitBridge == null) {
            FeatureStatusTracker.lookupFailed();
            return null;
        }
        Class<?> base = Class.forName("androidx.fragment.app.Fragment", false, cl);
        for (ClassData cd : DexKitQueryCache.findClass(Module.dexKitBridge, FindClass.create().matcher(
                ClassMatcher.create().addField(FieldMatcher.create().type(PLUGIN))))) {
            try {
                Class<?> c = cd.getInstance(cl);
                if (base.isAssignableFrom(c)) return c;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    // ── The open screen ───────────────────────────────────────────────────────

    private static Activity activityOf(Object f) {
        try {
            return (Activity) f.getClass().getMethod("requireActivity").invoke(f);
        } catch (Throwable t) {
            return null;
        }
    }

    private static View rootOf(Object f) {
        try {
            return f == null ? null : (View) f.getClass().getMethod("getView").invoke(f);
        } catch (Throwable t) {
            return null;
        }
    }

    /** True while photos are shown (not the camera, not the archive). */
    private static boolean viewing() {
        Object f = fragment.get();
        if (f == null) return false;
        try {
            if (modeField != null) return isViewing(stateValue.invoke(modeField.get(f)));
            for (Field field : f.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !MUTABLE_STATE.equals(field.getType().getName())) continue;
                field.setAccessible(true);
                Object state = field.get(f);
                Object value = state == null ? null : stateValue.invoke(state);
                if (value instanceof Enum<?> e && ("CAMERA".equals(e.name()) || "CONSUMPTION".equals(e.name()))) {
                    modeField = field;
                    return isViewing(value);
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isViewing(Object mode) {
        return mode instanceof Enum<?> e && "CONSUMPTION".equals(e.name());
    }

    private static void opened(Object f) {
        Activity act = activityOf(f);
        if (act == null) return;
        fragment = new WeakReference<>(f);
        window = new WeakReference<>(act.getWindow());
    }

    private static void resumed(Object f) {
        try {
            Activity act = activityOf(f);
            if (act == null) return;
            if (FeatureCatalog.on("instants_screenshots")) {
                act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            }
            if (FeatureCatalog.on("instants_swipe") || FeatureCatalog.on("instants_zoom")) Gestures.attach(act);
            if (FeatureCatalog.on("instants_download_button")) SaveButton.attach(act);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ open: " + t);
        }
    }

    private static void paused() {
        Gestures.detach();
        SaveButton.detach();
    }

    // ── Screenshots (asked by ScreenshotPermissionHook) ───────────────────────

    /** The Instants screen is open and its own screenshot switch is on. */
    public static boolean allowsScreenshots() {
        return window.get() != null && FeatureCatalog.on("instants_screenshots");
    }

    public static boolean allowsScreenshots(Object target) {
        return target != null && target == window.get() && FeatureCatalog.on("instants_screenshots");
    }

    // ── Swipe and zoom ────────────────────────────────────────────────────────

    /** Sits in front of the window's touch handling while the Instants screen is on top. */
    private static final class Gestures {
        private static final int NONE = 0, SWIPE = 1, ZOOM = 2, DONE = 3;
        private static final float MAX_ZOOM = 4f;
        // Two taps close together are a like, so photos never advance faster than this.
        private static final long MIN_ADVANCE_GAP_MS = 700;

        private static Gestures current;

        private final WeakReference<Activity> host;
        private final Window.Callback inner;
        private final float density;
        private final int slop;
        private Window.Callback outer;
        private boolean active = true;
        private int mode = NONE;
        private boolean eligible;
        private float startX, startY, startSpan, startFocusX, startFocusY;
        private long lastAdvance;

        private Gestures(Activity act, Window.Callback inner) {
            this.host = new WeakReference<>(act);
            this.inner = inner;
            this.density = act.getResources().getDisplayMetrics().density;
            this.slop = ViewConfiguration.get(act).getScaledTouchSlop();
        }

        static void attach(Activity act) {
            if (current != null && current.host.get() == act && act.getWindow().getCallback() == current.outer) return;
            detach();
            Window.Callback inner = act.getWindow().getCallback();
            if (inner == null) return;
            Gestures g = new Gestures(act, inner);
            g.outer = (Window.Callback) Proxy.newProxyInstance(Gestures.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class}, (proxy, method, args) -> {
                        if (g.active && "dispatchTouchEvent".equals(method.getName())
                                && g.handle((MotionEvent) args[0])) return true;
                        try {
                            return method.invoke(inner, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause() != null ? e.getCause() : e;
                        }
                    });
            act.getWindow().setCallback(g.outer);
            current = g;
        }

        static void detach() {
            Gestures g = current;
            current = null;
            if (g == null) return;
            g.active = false;
            View root = rootOf(fragment.get());
            if (root != null) resetZoom(root, false);
            Activity act = g.host.get();
            if (act != null && act.getWindow().getCallback() == g.outer) act.getWindow().setCallback(g.inner);
        }

        private boolean handle(MotionEvent e) {
            try {
                return onTouch(e);
            } catch (Throwable t) {
                active = false;
                ModuleLog.line(TAG + "⚠️ gesture: " + t);
                return false;
            }
        }

        /** True when the event belongs to a swipe or zoom and Instagram must not see it. */
        private boolean onTouch(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                mode = NONE;
                startX = e.getX();
                startY = e.getY();
                eligible = viewing();
                View root = rootOf(fragment.get());
                if (root != null && root.getScaleX() != 1f) resetZoom(root, false);
                return false;
            }
            if (!eligible) return false;
            if (mode == NONE) {
                if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2
                        && FeatureCatalog.on("instants_zoom")) {
                    takeOver(e, ZOOM);
                    startZoom(e);
                    return true;
                }
                if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() == 1
                        && FeatureCatalog.on("instants_swipe") && isSwipe(e)) {
                    takeOver(e, SWIPE);
                    return true;
                }
                return false;
            }
            boolean end = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
            if (mode == ZOOM) {
                if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() >= 2) {
                    zoom(e);
                } else if (end || action == MotionEvent.ACTION_POINTER_UP) {
                    View root = rootOf(fragment.get());
                    if (root != null) resetZoom(root, true);
                    mode = DONE;
                }
            } else if (mode == SWIPE && action == MotionEvent.ACTION_UP) {
                if (distance(e) >= 64 * density) advance();
            }
            if (end) mode = NONE;
            if (end) eligible = false;
            return true;
        }

        private void takeOver(MotionEvent e, int newMode) {
            mode = newMode;
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            inner.dispatchTouchEvent(cancel);
            cancel.recycle();
        }

        /** How far the finger moved towards the next photo: left, or right in RTL languages. */
        private float distance(MotionEvent e) {
            Activity act = host.get();
            boolean rtl = act != null && act.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            return rtl ? e.getX() - startX : startX - e.getX();
        }

        private boolean isSwipe(MotionEvent e) {
            View root = rootOf(fragment.get());
            if (root == null || root.getHeight() == 0) return false;
            float at = startY / root.getHeight();
            if (at < 0.1f || at > 0.62f) return false; // the photo, not the header or the reply bar
            float dx = distance(e);
            return dx > 2 * slop && dx > 2 * Math.abs(e.getY() - startY);
        }

        /** Goes to the next photo the way Instagram does it itself: one tap on the photo. */
        private void advance() {
            View root = rootOf(fragment.get());
            long now = SystemClock.uptimeMillis();
            if (root == null || now - lastAdvance < MIN_ADVANCE_GAP_MS) return;
            lastAdvance = now;
            root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            float x = root.getWidth() / 2f, y = root.getHeight() * 0.34f;
            root.postDelayed(() -> {
                if (!active || !viewing()) return;
                long down = SystemClock.uptimeMillis();
                tap(down, down, MotionEvent.ACTION_DOWN, x, y);
                root.postDelayed(() -> tap(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y), 40);
            }, 16);
        }

        private void tap(long down, long at, int action, float x, float y) {
            try {
                MotionEvent e = MotionEvent.obtain(down, at, action, x, y, 0);
                e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                inner.dispatchTouchEvent(e);
                e.recycle();
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ next: " + t);
            }
        }

        private void startZoom(MotionEvent e) {
            startSpan = Math.max(1f, span(e));
            startFocusX = (e.getX(0) + e.getX(1)) / 2f;
            startFocusY = (e.getY(0) + e.getY(1)) / 2f;
            View root = rootOf(fragment.get());
            if (root == null) return;
            int[] at = new int[2];
            root.getLocationInWindow(at);
            root.setPivotX(startFocusX - at[0]);
            root.setPivotY(startFocusY - at[1]);
        }

        private void zoom(MotionEvent e) {
            View root = rootOf(fragment.get());
            if (root == null) return;
            float scale = Math.max(1f, Math.min(MAX_ZOOM, span(e) / startSpan));
            root.setScaleX(scale);
            root.setScaleY(scale);
            // At 1x the photo stays put instead of sliding off its place.
            float follow = Math.min(1f, (scale - 1f) * 4f);
            root.setTranslationX(((e.getX(0) + e.getX(1)) / 2f - startFocusX) * follow);
            root.setTranslationY(((e.getY(0) + e.getY(1)) / 2f - startFocusY) * follow);
        }

        private static float span(MotionEvent e) {
            return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
        }

        private static void resetZoom(View root, boolean animate) {
            root.animate().cancel();
            if (animate) {
                root.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(180).start();
                return;
            }
            root.setScaleX(1f);
            root.setScaleY(1f);
            root.setTranslationX(0f);
            root.setTranslationY(0f);
        }
    }

    // ── Save button ───────────────────────────────────────────────────────────

    private static final class SaveButton {
        private static final long WATCH_MS = 300;
        private static View button;

        private static final Runnable WATCH = new Runnable() {
            @Override public void run() {
                View b = button;
                if (b == null) return;
                b.setVisibility(viewing() ? View.VISIBLE : View.GONE);
                b.postDelayed(this, WATCH_MS);
            }
        };

        static void attach(Activity act) {
            detach();
            View decor = act.getWindow().getDecorView();
            if (!(decor instanceof ViewGroup parent)) return;
            Drawable icon = InstantUploadHook.moduleDrawable(act, R.drawable.ic_download);
            if (icon == null) return;
            float d = act.getResources().getDisplayMetrics().density;
            int size = Math.round(48 * d), inset = Math.round(4 * d);

            ImageView b = new ImageView(act);
            b.setImageDrawable(icon);
            b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int pad = Math.round(13 * d);
            b.setPadding(pad, pad, pad, pad);
            b.setContentDescription(I18n.t(act, R.string.instants_download_action));
            IgColorRemapEngine.withBypass(() -> {
                b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
                GradientDrawable disc = new GradientDrawable();
                disc.setShape(GradientDrawable.OVAL);
                disc.setColor(0x99000000);
                b.setBackground(new android.graphics.drawable.InsetDrawable(
                        new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), disc, null), inset));
            });
            b.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                InstantSaveHook.saveCurrent();
            });

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
            lp.topMargin = statusInset(decor) + Math.round(52 * d); // under Instagram's own top row
            lp.setMarginEnd(Math.round(8 * d));
            b.setVisibility(View.GONE);
            parent.addView(b, lp);
            button = b;
            WATCH.run();
        }

        static void detach() {
            View b = button;
            button = null;
            if (b == null) return;
            b.removeCallbacks(WATCH);
            if (b.getParent() instanceof ViewGroup p) p.removeView(b);
        }

        @SuppressWarnings("deprecation")
        private static int statusInset(View decor) {
            android.view.WindowInsets insets = decor.getRootWindowInsets();
            if (insets != null) return insets.getStableInsetTop();
            return Math.round(24 * decor.getResources().getDisplayMetrics().density);
        }
    }
}
