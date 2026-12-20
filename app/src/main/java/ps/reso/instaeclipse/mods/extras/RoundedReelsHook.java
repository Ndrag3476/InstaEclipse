package ps.reso.instaeclipse.mods.extras;

import android.graphics.Color;
import android.view.View;
import android.widget.FrameLayout;

import org.luckypray.dexkit.DexKitBridge;

import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;

/**
 * Rounded reel corners (HushGram gap "Rounded reel/story corners"): rounds the corners
 * of each reel page, matching the Rounded-Posts look in the feed.
 *
 * <p>Shares the reel container discovery with {@link ReelsBlurBarsHook} (the obfuscated
 * LithoClipsViewerVideoLayout FrameLayout). On each container's layout the radius is set on the
 * reel page's own RoundedCornerFrameLayout (see {@link #roundedPage}); the radius reuses {@link FeatureFlags#feedCornerRadius} (so one corner-size
 * control drives feed + reels), falling back to {@value #DEFAULT_DP}dp when the feed radius is 0,
 * so the toggle always does something. Fully gated by the flag and fail-open.
 */
public final class RoundedReelsHook {

    private static final String TAG = "(InstaEclipse | RoundedReels): ";
    private static final int DEFAULT_DP = 24;
    /** Tag marking a reel page we rounded, so turning the toggle off can put it back to 0. */
    private static final int RADIUS_TAG = 0x7e1e0451;
    private static volatile boolean loggedFailure;

    public void install(DexKitBridge bridge, ClassLoader cl) {
        try {
            Class<?> layout = ReelsBlurBarsHook.findLayoutClass(bridge, cl);
            if (layout == null) {
                ModuleLog.line(TAG + "❌ reel container not found");
                FeatureStatusTracker.setMissing("roundReelCorners", "the reel container was not found in this Instagram version");
                return;
            }
            View.OnLayoutChangeListener onLayout = (v, l, t, r, b, ol, ot, or, ob) -> apply(v);
            XposedBridge.hookAllConstructors(layout, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    JitGuard.tick(param.method);
                    if (param.thisObject instanceof FrameLayout host) host.addOnLayoutChangeListener(onLayout);
                }
            });
            FeatureStatusTracker.setHooked("roundReelCorners");
            ModuleLog.line(TAG + "✅ reel container " + layout.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    private static void apply(View host) {
        try {
            View page = roundedPage(host);
            if (page == null) return;
            Object applied = page.getTag(RADIUS_TAG);
            int radius = 0;
            if (FeatureFlags.roundReelCorners) {
                int dp = FeatureFlags.feedCornerRadius > 0 ? FeatureFlags.feedCornerRadius : DEFAULT_DP;
                radius = Math.round(dp * host.getResources().getDisplayMetrics().density);
            } else if (applied == null) {
                return;                           // never rounded, leave Instagram's own value
            }
            // Instagram's setters return early when nothing changed, so calling them on every
            // layout is cheap and re-applies the radius if Instagram resets a recycled page.
            Class<?> k = page.getClass();
            if (radius > 0) k.getMethod("setCornerBackgroundColor", int.class).invoke(page, Color.BLACK);
            k.getMethod("setCornerRadius", int.class).invoke(page, radius);
            page.setTag(RADIUS_TAG, radius == 0 ? null : radius);
        } catch (Throwable t) {
            if (!loggedFailure) {
                loggedFailure = true;
                ModuleLog.line(TAG + "round failed: " + t);
            }
        }
    }

    /**
     * The reel page's own RoundedCornerFrameLayout (a few levels above the video container).
     * Instagram rounds through it natively: it masks the corners in the corner colour after its
     * children draw, which also covers the SurfaceView video IG 459 uses, where a plain outline
     * clip or our own overlay has no effect.
     */
    private static View roundedPage(View host) {
        android.view.ViewParent vp = host.getParent();
        for (int i = 0; i < 10 && vp instanceof View v; i++, vp = v.getParent()) {
            if (v.getClass().getName().endsWith(".RoundedCornerFrameLayout")) return v;
        }
        return null;
    }
}
