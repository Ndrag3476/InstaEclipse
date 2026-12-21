package ps.reso.instaeclipse.mods.feed;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Adds a long-press-to-zoom overlay to feed photos (issue #174) so photos can be examined
 * full-screen without navigating away to the post's profile/permalink view - Instagram's
 * classic feed row (com.instagram.feed.widget.IgProgressImageView) has no zoom machinery of
 * its own, so this hook grabs the currently-displayed Drawable and shows it in a
 * self-contained pinch/pan zoom overlay (ZoomableImageView) rather than trying to graft in
 * Instagram's own zoom classes (used for profile-picture/Stories zoom), which are tightly
 * coupled to their own render/animation callbacks.
 */
public class FeedPhotoZoomHook {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // IG 448+ moved the view to common.ui.widget.imageview; the legacy feed.widget name is kept
    // as a fallback for older builds. Same API in both (onAttachedToWindow + getIgImageView).
    private static final String[] VIEW_CLASSES = {
            "com.instagram.common.ui.widget.imageview.IgProgressImageView",
            "com.instagram.feed.widget.IgProgressImageView",
    };

    // IgProgressImageView is a shared, general-purpose component - reused for feed rows,
    // DM media previews, and story frames alike - so it carries no identity of its own.
    // "row_feed_button_like" is the same feed-row-only anchor FeedVideoDownloadHook already
    // relies on to tell a feed post apart from a reel/DM context. Cached once resolved.
    private static volatile int sFeedLikeButtonId = 0;

    public void install(ClassLoader classLoader) {
        try {
            ViewBinding binding = ViewBinding.resolve(classLoader, VIEW_CLASSES);
            if (binding == null) {
                ModuleLog.line("(InstaEclipse | PhotoZoom) compatible image wrapper not found");
                FeatureStatusTracker.setMissing("PhotoZoom");
                return;
            }

            // Photo views are only remembered here; whether one is a feed post is checked when it
            // is pressed (at attach time its row may not be built yet). No listener goes on the
            // view: a long-click listener makes it LONG_CLICKABLE, so it consumes every touch and
            // Instagram's double-tap to like on the MediaFrameLayout above it never fires.
            XposedBridge.hookMethod(binding.attach, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!FeatureFlags.enablePhotoZoom) return;
                    try {
                        synchronized (PHOTOS) { PHOTOS.add((View) param.thisObject); }
                    } catch (Throwable t) {
                        ModuleLog.line("(InstaEclipse | PhotoZoom) ❌ attach hook: " + t);
                    }
                }
            });

            // The long press is timed from the activity's touch stream, which sees every event
            // of the gesture without taking it from Instagram's views.
            Method dispatch = touchDispatch(classLoader);
            XposedBridge.hookMethod(dispatch, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    try {
                        onTouch((MotionEvent) param.args[0], binding);
                    } catch (Throwable t) {
                        cancelPress();
                    }
                }
            });

            FeatureStatusTracker.setHooked("PhotoZoom");
            ModuleLog.line("(InstaEclipse | PhotoZoom) ✅ hook installed on " + binding.attach.getDeclaringClass().getName());
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | PhotoZoom) ❌ install: " + t);
            FeatureStatusTracker.setBroken("PhotoZoom");
        }
    }

    private static final java.util.Set<View> PHOTOS =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static Runnable sPendingPress;
    private static float sDownX, sDownY;
    private static int sSlop;
    private static int sDownViewY;

    // The system long-press time (about 400 ms) is too short here: a finger that rests a moment
    // before scrolling, or that stops a fling, opened the zoom by accident. Hold a bit longer.
    private static final int MIN_HOLD_MS = 700;

    /** IG's activities route touches through IgFragmentActivity.dispatchTouchEvent; Activity's as a fallback. */
    private static Method touchDispatch(ClassLoader loader) throws NoSuchMethodException {
        try {
            return loader.loadClass("com.instagram.base.activity.IgFragmentActivity")
                    .getMethod("dispatchTouchEvent", MotionEvent.class);
        } catch (ClassNotFoundException e) {
            return android.app.Activity.class.getMethod("dispatchTouchEvent", MotionEvent.class);
        }
    }

    private static void onTouch(MotionEvent ev, ViewBinding binding) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                cancelPress();
                if (!FeatureFlags.enablePhotoZoom) return;
                View target = photoAt(ev.getRawX(), ev.getRawY());
                if (target == null || !isInsideFeedRow(target)) return;
                sDownX = ev.getRawX();
                sDownY = ev.getRawY();
                sSlop = ViewConfiguration.get(target.getContext()).getScaledTouchSlop();
                sDownViewY = screenY(target);
                Runnable press = () -> {
                    sPendingPress = null;
                    // The feed moved under a still finger (a fling slowing down): not a hold.
                    if (Math.abs(screenY(target) - sDownViewY) > sSlop) return;
                    zoom(target, binding);
                };
                sPendingPress = press;
                MAIN.postDelayed(press, Math.max(MIN_HOLD_MS, ViewConfiguration.getLongPressTimeout() + 300));
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (sPendingPress == null) return;
                if (Math.hypot(ev.getRawX() - sDownX, ev.getRawY() - sDownY) > sSlop) cancelPress();
                break;
            }
            default: // up, cancel, a second finger (pinch)
                cancelPress();
        }
    }

    private static int screenY(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return at[1];
    }

    private static void cancelPress() {
        Runnable p = sPendingPress;
        sPendingPress = null;
        if (p != null) MAIN.removeCallbacks(p);
    }

    /** The remembered feed photo on screen under this point, if any. */
    private static View photoAt(float x, float y) {
        int[] at = new int[2];
        synchronized (PHOTOS) {
            for (View v : PHOTOS) {
                if (!v.isAttachedToWindow() || !v.isShown()) continue;
                v.getLocationOnScreen(at);
                if (x >= at[0] && x < at[0] + v.getWidth() && y >= at[1] && y < at[1] + v.getHeight()) return v;
            }
        }
        return null;
    }

    private static void zoom(View v, ViewBinding binding) {
        if (!FeatureFlags.enablePhotoZoom || !v.isAttachedToWindow() || !isInsideFeedRow(v)) return;
        try {
            Object imgViewObj = binding.image.invoke(v);
            if (!(imgViewObj instanceof ImageView)) return;
            Bitmap snapshot = viewToBitmap((ImageView) imgViewObj);
            if (snapshot == null) return;
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            showZoomOverlay(v.getContext(), snapshot);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | PhotoZoom) ❌ long-press: " + t);
        }
    }

    /** Resolve a typed child and an owned lifecycle before changing any host listener. */
    static final class ViewBinding {
        final Method attach;
        final Method image;

        private ViewBinding(Method attach, Method image) {
            this.attach = attach;
            this.image = image;
        }

        static ViewBinding resolve(ClassLoader loader, String... names) {
            for (String name : names) {
                try {
                    Class<?> type = loader.loadClass(name);
                    if (!ViewGroup.class.isAssignableFrom(type)) continue;
                    Method attach = type.getDeclaredMethod("onAttachedToWindow");
                    Method image = type.getMethod("getIgImageView");
                    if (attach.getReturnType() != void.class
                            || Modifier.isStatic(attach.getModifiers())
                            || Modifier.isAbstract(attach.getModifiers())
                            || Modifier.isStatic(image.getModifiers())
                            || !ImageView.class.isAssignableFrom(image.getReturnType())) continue;
                    attach.setAccessible(true);
                    image.setAccessible(true);
                    return new ViewBinding(attach, image);
                } catch (ReflectiveOperationException | LinkageError ignored) {
                }
            }
            return null;
        }
    }

    /**
     * True only when {@code view} sits inside a classic feed post row - verified by finding
     * "row_feed_button_like" somewhere in the same row's view tree. Walks a bounded number of
     * ancestors (the row root is typically a few levels up) and, at each level, searches that
     * ancestor's own subtree (siblings like the like/save buttons, not just further ancestors).
     */
    private static boolean isInsideFeedRow(View view) {
        sFeedLikeButtonId = ps.reso.instaeclipse.utils.ui.ResIds.id(view.getContext(), "row_feed_button_like");
        if (sFeedLikeButtonId == 0) return false; // can't verify - be conservative and skip

        ViewParent parent = view.getParent();
        for (int depth = 0; depth < 6 && parent instanceof ViewGroup group; depth++) {
            if (containsDescendantWithId(group, sFeedLikeButtonId, 4)) return true;
            parent = group.getParent();
        }
        return false;
    }

    private static boolean containsDescendantWithId(ViewGroup group, int targetId, int depth) {
        if (depth < 0) return false;
        int count = group.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getId() == targetId) return true;
            if (child instanceof ViewGroup childGroup && containsDescendantWithId(childGroup, targetId, depth - 1)) {
                return true;
            }
        }
        return false;
    }

    private static void showZoomOverlay(Context ctx, Bitmap bitmap) {
        MAIN.post(() -> {
            try {
                Dialog dialog = new Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
                dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

                ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                    ZoomableImageView zoomView = new ZoomableImageView(ctx);
                    ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(zoomView);
                    zoomView.setImageBitmap(bitmap);
                    zoomView.setBackgroundColor(Color.BLACK);
                    zoomView.setOnDismissRequest(dialog::dismiss);

                    dialog.setContentView(zoomView);
                    Window w = dialog.getWindow();
                    if (w != null) {
                        w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                    }
                    dialog.show();
                });
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | PhotoZoom) ❌ overlay: " + t);
            }
        });
    }

    // Instagram's feed image view is backed by a Fresco-style drawable that manages its own
    // internal scaling and ignores ImageView's matrix/scaleType, so re-drawing the Drawable
    // directly onto a bare canvas didn't work. Screenshotting the actual View instead captures
    // exactly what's on screen, regardless of how the underlying drawable renders itself.
    private static Bitmap viewToBitmap(View v) {
        int w = v.getWidth(), h = v.getHeight();
        if (w <= 0 || h <= 0) return null;
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        v.draw(canvas);
        return bitmap;
    }
}
