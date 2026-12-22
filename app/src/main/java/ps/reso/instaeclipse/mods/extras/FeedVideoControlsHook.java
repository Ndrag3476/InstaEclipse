package ps.reso.instaeclipse.mods.extras;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.SeekBar;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import ps.reso.instaeclipse.mods.media.PlaybackSpeedHook;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;

/**
 * In-feed video controls for the home feed, the feed counterparts of the reel controls in
 * {@link PlaybackSpeedHook} (hold-for-2x, scrubber) - this reuses that hook's tracked feed player
 * ({@link PlaybackSpeedHook#currentFeedPlayer()}) and its speed-apply path
 * ({@link PlaybackSpeedHook#applyLiveSpeed(float)}), and adds the gestures IG only gives reels:
 *
 * <ul>
 *   <li><b>Tap to pause/play</b> - a tap on the playing feed video toggles it, through the feed
 *   player's own play (the {@code (…, "start", …)} static, X.05fU.A03 on 452) and pause-with-reason
 *   (the {@code (String)} method, X.05fU.A0F("tapped")) methods.</li>
 *   <li><b>Hold for 2x</b> - a long press sets 2x on every live player (reusing the reel hold path),
 *   restored on release.</li>
 *   <li><b>Double-tap to skip</b> - a double tap on the left/right third seeks the underlying Groot
 *   player (X.01Om.A03, anchored on "seekTo: seekTimeMsWithPreview") by a chosen number of seconds.</li>
 *   <li><b>Seek bar</b> - a scrubber overlaid along the bottom of the feed video, fed by the player's
 *   progress callback ((int,int,boolean) on X.05fU, "FyN") and seeking through the same Groot seek.</li>
 * </ul>
 *
 * Each sub-control binds independently; a build missing one anchor loses only that control. All of the
 * seek/position work rides on anchors verified against IG 451/452 - see the field javadoc for fallbacks.
 */
public class FeedVideoControlsHook {

    private static final String TAG = "(InstaEclipse | FeedVideo): ";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /**
     * Feed-player static play: {@code A03(player, "start", false, false, false)} on X.05fU (452),
     * {@code A0J(player, "start", false, true, false, true)} on X.00V0 (459, one more boolean).
     */
    private Method feedPlay;
    /** Feed-player pause-with-reason: {@code A0F(String)} on X.05fU, {@code A0X(String)} on 459; we pass "tapped". */
    private Method feedPause;
    /**
     * IG's own play/pause switch {@code (String reason, boolean play)} that calls exactly the play and
     * pause above (X.00V0.A0Z on 459). Preferred over calling play directly, as it picks the right flags.
     */
    private Method feedToggle;
    /** No-arg state getter returning the player's state enum (IDLE/PREPARING/PREPARED/PLAYING/PAUSED/STOPPING). */
    private Method feedState;
    /** The IgFeedVideoPlayer class (X.00V0 on 459) play/pause/state belong to. */
    private Class<?> feedClass;
    /** Set once the feed video's single-tap listener is hooked. */
    private boolean tapHooked;
    /** Feed players our tap paused, so the next tap resumes them even though their progress went quiet. */
    private static final Set<Object> TAP_PAUSED =
            Collections.synchronizedSet(Collections.newSetFromMap(new java.util.WeakHashMap<>()));
    /** Uptime of the last double-tap skip; a single-tap confirm for a tap before it is swallowed. */
    private static volatile long lastSkipAt;
    /** Groot seek: static {@code A03(grootPlayer, int seekMs, boolean, boolean)} on X.01Om. */
    private Method grootSeek;
    /** The Groot player class (grootSeek's declaring class), for the reflective reach from a feed player. */
    private Class<?> grootClass;

    // Latest progress the feed player reported, and which player reported it.
    private static volatile WeakReference<Object> progressPlayer = new WeakReference<>(null);
    private static volatile int posMs;
    private static volatile int durMs;
    private static volatile boolean playing;
    private static volatile long progressAt;

    public void install(DexKitBridge bridge, ClassLoader cl) {
        Class<?> feedCls = findFeedPlayerClass(bridge, cl);
        if (feedCls != null) {
            feedClass = feedCls;
            resolveFeedPlayPause(bridge, cl, feedCls);
            hookProgress(feedCls);
            FeatureStatusTracker.setHooked("feedVideoHold2x");
        } else {
            unavailable(true, "feedVideoHold2x", "the feed video player was not found in this Instagram version");
        }
        if (feedPlay != null && feedPause != null) hookSingleTap(bridge, cl);
        if (feedPlay == null || feedPause == null) {
            unavailable(true, "feedVideoTapPause", "the feed player's play method was not found in this Instagram version");
        } else if (!tapHooked) {
            unavailable(true, "feedVideoTapPause", "the feed video tap was not found in this Instagram version");
        } else {
            FeatureStatusTracker.setHooked("feedVideoTapPause");
        }
        resolveGrootSeek(bridge, cl);
        unavailable(grootSeek == null, "feedVideoSeekBar", "video seeking was not found in this Instagram version");
        unavailable(grootSeek == null, "feedVideoDoubleTapSkip", "video seeking was not found in this Instagram version");
        installTouch();
        installSeekBarTicker();
    }

    private static void unavailable(boolean yes, String key, String reason) {
        if (yes) FeatureStatusTracker.setMissing(key, reason);
    }

    // ---- discovery ----------------------------------------------------------

    private Class<?> findFeedPlayerClass(DexKitBridge bridge, ClassLoader cl) {
        try {
            Method cached = DexKitCache.isCacheValid() ? DexKitCache.loadMethod("FeedVideo_progress", cl) : null;
            if (cached != null) return cached.getDeclaringClass();
            for (ClassData cd : DexKitQueryCache.findClass(bridge, FindClass.create().matcher(ClassMatcher.create()
                    .usingStrings("IgFeedVideoPlayer: Persistent Visible Cover Image")))) {
                return cd.getInstance(cl);
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ feed player class: " + t);
        }
        return null;
    }

    /**
     * Play is the only static {@code (self, String, boolean...)} void (3 booleans up to 452, 4 on 459);
     * pause the only instance {@code (String)} void; state the no-arg getter returning an enum with a
     * PLAYING constant.
     */
    private void resolveFeedPlayPause(DexKitBridge bridge, ClassLoader cl, Class<?> feedCls) {
        for (Method m : SafeReflect.methods(feedCls)) {
            Class<?>[] p = m.getParameterTypes();
            boolean stat = Modifier.isStatic(m.getModifiers());
            if (feedState == null && !stat && p.length == 0 && Enum.class.isAssignableFrom(m.getReturnType())
                    && hasConstant(m.getReturnType(), "PLAYING")) {
                m.setAccessible(true);
                feedState = m;
                continue;
            }
            if (m.getReturnType() != void.class) continue;
            if (feedPlay == null && stat && (p.length == 5 || p.length == 6) && p[0] == feedCls
                    && p[1] == String.class && allBooleans(p, 2)) {
                m.setAccessible(true);
                feedPlay = m;
            } else if (feedPause == null && !stat && p.length == 1 && p[0] == String.class) {
                m.setAccessible(true);
                feedPause = m;
            }
        }
        if (feedPlay != null && feedPause != null) resolveToggle(bridge, cl, feedCls);
        if (feedPlay != null && feedPause != null) {
            ModuleLog.line(TAG + "✅ tap pause: play " + feedPlay.getName() + "/" + feedPlay.getParameterCount()
                    + ", pause " + feedPause.getName()
                    + ", toggle " + (feedToggle != null ? feedToggle.getName() : "none")
                    + ", state " + (feedState != null ? feedState.getName() : "none"));
        } else {
            ModuleLog.line(TAG + "⚠️ tap pause: play=" + feedPlay + " pause=" + feedPause);
        }
    }

    private static boolean allBooleans(Class<?>[] p, int from) {
        for (int i = from; i < p.length; i++) if (p[i] != boolean.class) return false;
        return true;
    }

    /** Reads the static constants directly: an optimizer may drop the ENUM flag getEnumConstants() needs. */
    private static boolean hasConstant(Class<?> e, String name) {
        for (Field f : SafeReflect.fields(e)) {
            if (!Modifier.isStatic(f.getModifiers()) || f.getType() != e) continue;
            try {
                f.setAccessible(true);
                if (f.get(null) instanceof Enum<?> c && name.equals(c.name())) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /** IG's own {@code (String reason, boolean play)} switch: the one method calling both play and pause. */
    private void resolveToggle(DexKitBridge bridge, ClassLoader cl, Class<?> feedCls) {
        try {
            Method m = DexKitCache.isCacheValid() ? DexKitCache.loadMethod("FeedVideo_toggle", cl) : null;
            if (m == null && bridge != null) {
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(feedCls.getName()).paramTypes("java.lang.String", "boolean").returnType("void")
                        .addInvoke(MethodMatcher.create(feedPlay)).addInvoke(MethodMatcher.create(feedPause))))) {
                    Method c = md.getMethodInstance(cl);
                    if (!Modifier.isStatic(c.getModifiers())) { m = c; break; }
                }
                if (m != null) DexKitCache.saveMethod("FeedVideo_toggle", m);
            }
            if (m != null) {
                m.setAccessible(true);
                feedToggle = m;
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ tap pause toggle: " + t);
        }
    }

    /**
     * Hooks the feed video's single-tap-confirmed handler: the {@code GestureDetector} listener on the
     * feed {@code MediaFrameLayout} whose single tap toggles sound or opens Reels (X.05Ii on 459, the
     * only method using "video_placeholder_click"). Single taps only: a double tap (like) never reaches it.
     */
    private void hookSingleTap(DexKitBridge bridge, ClassLoader cl) {
        try {
            java.util.List<Method> found = DexKitCache.methods("FeedVideo_singleTap", cl, () -> {
                java.util.List<Method> out = new java.util.ArrayList<>();
                if (bridge == null) return null;
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .name("onSingleTapConfirmed").usingStrings("video_placeholder_click")))) {
                    try {
                        Method m = md.getMethodInstance(cl);
                        if (frameHolderField(m.getDeclaringClass()) != null) out.add(m);
                    } catch (Throwable ignored) {
                    }
                }
                if (out.isEmpty()) {
                    // Fallback: a SimpleOnGestureListener whose owner holds a MediaFrameLayout.
                    for (ClassData cd : DexKitQueryCache.findClass(bridge, FindClass.create().matcher(ClassMatcher.create()
                            .superClass("android.view.GestureDetector$SimpleOnGestureListener")))) {
                        try {
                            Class<?> c = cd.getInstance(cl);
                            if (frameHolderField(c) == null) continue;
                            Method m = c.getDeclaredMethod("onSingleTapConfirmed", MotionEvent.class);
                            out.add(m);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                return out;
            });
            for (Method m : found) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        if (!FeatureFlags.feedVideoTapPause || !(param.args[0] instanceof MotionEvent ev)) return;
                        try {
                            if (onSingleTap(param.thisObject, ev)) param.setResult(true);
                        } catch (Throwable t) {
                            ModuleLog.line(TAG + "⚠️ tap: " + t);
                        }
                    }
                });
                tapHooked = true;
                ModuleLog.line(TAG + "✅ feed video tap " + m.getDeclaringClass().getName() + "." + m.getName());
            }
            if (!tapHooked) ModuleLog.line(TAG + "⚠️ feed video tap listener not found");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ feed video tap: " + t);
        }
    }

    private static final String MEDIA_FRAME = "com.instagram.ui.widget.framelayout.MediaFrameLayout";

    /** The field of {@code listener} whose object declares a MediaFrameLayout field (the listener's owner). */
    private static Field frameHolderField(Class<?> listener) {
        for (Field f : SafeReflect.fields(listener)) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
            for (Field g : SafeReflect.fields(f.getType())) {
                if (MEDIA_FRAME.equals(g.getType().getName())) return f;
            }
        }
        return null;
    }

    /** The MediaFrameLayout the tapped listener belongs to, or null. */
    private static View frameOf(Object listener) {
        try {
            for (Field f : SafeReflect.fields(listener.getClass())) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                f.setAccessible(true);
                Object owner = f.get(listener);
                if (owner == null) continue;
                for (Field g : SafeReflect.fields(owner.getClass())) {
                    if (!MEDIA_FRAME.equals(g.getType().getName())) continue;
                    g.setAccessible(true);
                    Object v = g.get(owner);
                    if (v instanceof View view) return view;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** @return true to consume the single tap (IG then neither toggles sound nor opens Reels). */
    private boolean onSingleTap(Object listener, MotionEvent ev) {
        if (lastSkipAt != 0 && lastSkipAt >= ev.getDownTime()) {
            return true;                           // the first half of a double-tap skip
        }
        View frame = frameOf(listener);
        Object fp = tapPlayer();
        if (frame == null || fp == null || !frame.isShown()) {
            ModuleLog.line(TAG + "tap: no player for this video (frame=" + (frame != null) + ", player=" + (fp != null) + ")");
            return false;
        }
        if (!playerShownIn(fp, frame)) {
            ModuleLog.line(TAG + "tap: not the playing video (photo or another post), leaving the tap to Instagram");
            return false;
        }
        String state = stateOf(fp);
        boolean ours = TAP_PAUSED.contains(fp);
        boolean doPause;
        if ("PLAYING".equals(state)) doPause = true;
        else if ("PAUSED".equals(state) || ours) doPause = false;
        else if (state == null && playing && SystemClock.uptimeMillis() - progressAt < 1500) doPause = true;
        else {
            ModuleLog.line(TAG + "tap: video not started (state=" + state + "), leaving the tap to Instagram");
            return false;
        }
        boolean ok = doPause ? pause(fp) : play(fp);
        ModuleLog.line(TAG + "tap " + (doPause ? "pause" : "play") + " ok=" + ok + " state=" + state);
        return ok;
    }

    /**
     * The feed player to pause/play: the one that last reported progress (an IgFeedVideoPlayer), else
     * PlaybackSpeedHook's tracked player when it is one (that can also be the inner core player).
     */
    private Object tapPlayer() {
        Object p = progressPlayer.get();
        if (feedClass != null && feedClass.isInstance(p)) return p;
        Object c = PlaybackSpeedHook.currentFeedPlayer();
        return feedClass != null && feedClass.isInstance(c) ? c : null;
    }

    /** {@link #tapPlayer()}, else whatever feed player PlaybackSpeedHook tracked last. */
    private Object anyPlayer() {
        Object p = tapPlayer();
        return p != null ? p : PlaybackSpeedHook.currentFeedPlayer();
    }

    /**
     * True when the player's video view is in, or overlaps, the tapped frame; when that view can't be
     * found, when the frame holds a video surface (photos share this tap listener).
     */
    private boolean playerShownIn(Object fp, View frame) {
        View v = findVideoView(fp);
        if (v == null) return hasVideoSurface(frame);
        for (View p = v; p != null; p = p.getParent() instanceof View pv ? pv : null) {
            if (p == frame) return true;
        }
        int[] a = new int[2], b = new int[2];
        v.getLocationOnScreen(a);
        frame.getLocationOnScreen(b);
        android.graphics.Rect rv = new android.graphics.Rect(a[0], a[1], a[0] + v.getWidth(), a[1] + v.getHeight());
        android.graphics.Rect rf = new android.graphics.Rect(b[0], b[1], b[0] + frame.getWidth(), b[1] + frame.getHeight());
        return android.graphics.Rect.intersects(rv, rf);
    }

    private static boolean hasVideoSurface(View root) {
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof android.view.TextureView || v instanceof android.view.SurfaceView) return true;
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i));
        }
        return false;
    }

    /** The player's state enum name (PLAYING, PAUSED, ...), or null when unknown. */
    private String stateOf(Object fp) {
        if (feedState == null || fp == null) return null;
        try {
            Object s = feedState.invoke(fp);
            return s instanceof Enum<?> e ? e.name() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean isPlaying(Object fp) {
        String s = stateOf(fp);
        return s != null ? "PLAYING".equals(s) : playing && !TAP_PAUSED.contains(fp);
    }

    /** Hooks the feed player's (int,int,boolean) progress callback to track position/duration. */
    private void hookProgress(Class<?> feedCls) {
        Method found = null;
        for (Method m : SafeReflect.methods(feedCls)) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getReturnType() == void.class && p.length == 3
                    && p[0] == int.class && p[1] == int.class && p[2] == boolean.class) {
                found = m;
                break;
            }
        }
        if (found == null) {
            ModuleLog.line(TAG + "⚠️ progress callback not found");
            return;
        }
        DexKitCache.saveMethod("FeedVideo_progress", found);
        XposedBridge.hookMethod(found, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                try {
                    progressPlayer = new WeakReference<>(param.thisObject);
                    posMs = (int) param.args[0];
                    durMs = (int) param.args[1];
                    playing = Boolean.TRUE.equals(param.args[2]);
                    progressAt = SystemClock.uptimeMillis();
                } catch (Throwable ignored) {
                }
            }
        });
        ModuleLog.line(TAG + "✅ progress " + feedCls.getName() + "." + found.getName());
    }

    private void resolveGrootSeek(DexKitBridge bridge, ClassLoader cl) {
        try {
            Method m = DexKitCache.isCacheValid() ? DexKitCache.loadMethod("FeedVideo_grootSeek", cl) : null;
            if (m == null) {
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .usingStrings("seekTo: seekTimeMsWithPreview: %d, jumpSeek: %s").returnType("void")))) {
                    Method c = md.getMethodInstance(cl);
                    Class<?>[] p = c.getParameterTypes();
                    if (!Modifier.isStatic(c.getModifiers())) continue;
                    // Pre-460: (groot, int ms, boolean, boolean)
                    // 460+:    (groot, String source, int ms, boolean, boolean)
                    boolean v4 = p.length == 4 && p[1] == int.class && p[2] == boolean.class && p[3] == boolean.class;
                    boolean v5 = p.length == 5 && p[1] == String.class && p[2] == int.class
                            && p[3] == boolean.class && p[4] == boolean.class;
                    if (v4 || v5) {
                        m = c;
                        break;
                    }
                }
                if (m != null) DexKitCache.saveMethod("FeedVideo_grootSeek", m);
            }
            if (m == null) {
                ModuleLog.line(TAG + "⚠️ groot seek not found (seek/skip disabled)");
                return;
            }
            m.setAccessible(true);
            grootSeek = m;
            grootClass = m.getParameterTypes()[0];
            FeatureStatusTracker.setHooked("feedVideoDoubleTapSkip");
            FeatureStatusTracker.setHooked("feedVideoSeekBar");
            ModuleLog.line(TAG + "✅ groot seek " + grootClass.getName() + "." + m.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ groot seek: " + t);
        }
    }

    // ---- player actions -----------------------------------------------------

    private boolean play(Object feedPlayer) {
        if (feedPlay == null || feedPlayer == null) return false;
        try {
            if (feedToggle != null) feedToggle.invoke(feedPlayer, "start", true);
            else if (feedPlay.getParameterCount() == 6) feedPlay.invoke(null, feedPlayer, "start", false, true, false, true);
            else feedPlay.invoke(null, feedPlayer, "start", false, false, false);
            TAP_PAUSED.remove(feedPlayer);
            return true;
        } catch (Throwable t) { ModuleLog.line(TAG + "play: " + t); return false; }
    }

    private boolean pause(Object feedPlayer) {
        if (feedPause == null || feedPlayer == null) return false;
        try {
            feedPause.invoke(feedPlayer, "tapped");
            TAP_PAUSED.add(feedPlayer);
            playing = false;
            return true;
        } catch (Throwable t) { ModuleLog.line(TAG + "pause: " + t); return false; }
    }

    /** Seeks the Groot player reachable from the feed player to {@code ms}. */
    private boolean seek(Object feedPlayer, int ms) {
        if (grootSeek == null) return false;
        Object groot = reachGroot(feedPlayer, 0, Collections.newSetFromMap(new IdentityHashMap<>()));
        if (groot == null) return false;
        try {
            int target = Math.max(0, ms);
            if (grootSeek.getParameterCount() == 5) {
                grootSeek.invoke(null, groot, "", target, false, false);
            } else {
                grootSeek.invoke(null, groot, target, false, false);
            }
            return true;
        }
        catch (Throwable t) { ModuleLog.line(TAG + "seek: " + t); return false; }
    }

    private Object reachGroot(Object o, int depth, Set<Object> seen) {
        if (o == null || depth > 4 || grootClass == null || !seen.add(o)) return null;
        if (grootClass.isInstance(o)) return o;
        String n = o.getClass().getName();
        if (depth > 0 && !n.startsWith("X.") && !n.startsWith("com.instagram.")) return null;
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object r = reachGroot(f.get(o), depth + 1, seen);
                    if (r != null) return r;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** Current playback position, extrapolated a little while the video is playing. */
    private static int currentPos() {
        int p = posMs;
        if (playing) {
            long since = SystemClock.uptimeMillis() - progressAt;
            if (since > 0 && since < 1500) p += (int) since;
        }
        return durMs > 0 ? Math.max(0, Math.min(durMs, p)) : p;
    }

    /** True while a feed video is actively playing and no reel is on screen. */
    private boolean feedActionable(Activity a) {
        Object fp = anyPlayer();
        if (fp == null) return false;
        if (SystemClock.uptimeMillis() - progressAt > 1500 && !TAP_PAUSED.contains(fp)) return false;
        try { if (PlaybackSpeedHook.reelShowing(a)) return false; } catch (Throwable ignored) {}
        return true;
    }

    // ---- touch: tap / double-tap / hold ------------------------------------

    private boolean injecting;
    private boolean streamDead;      // a scroll took this gesture: ignore the rest
    private boolean holdActive;      // a 2x hold is running
    private float downX, downY;
    private long downAt;
    private WeakReference<Activity> touchActivity = new WeakReference<>(null);

    private final Runnable holdStart = () -> {
        Activity a = touchActivity.get();
        if (a == null || streamDead || holdActive || !FeatureFlags.feedVideoHold2x) return;
        holdActive = true;
        cancelDownstream(a);          // stop IG's own long-press (e.g. opening the reel)
        boolean ok = PlaybackSpeedHook.applyLiveSpeed(2f);
        ModuleLog.line(TAG + "feed hold: 2x applied=" + ok);
    };

    private void installTouch() {
        try {
            XposedBridge.hookMethod(Activity.class.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (injecting || !(param.args[0] instanceof MotionEvent ev)) return;
                    if (!anyTouchControl()) return;
                    if (onTouch((Activity) param.thisObject, ev)) param.setResult(true);
                }
            });
            ModuleLog.line(TAG + "✅ feed gesture layer");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ gesture layer: " + t);
        }
    }

    /** Single taps (pause/play) go through the hooked tap listener; this layer does hold and double-tap skip. */
    private static boolean anyTouchControl() {
        return FeatureFlags.feedVideoHold2x || FeatureFlags.feedVideoDoubleTapSkip;
    }

    private boolean swallowStream;   // the second tap of a skip: keep the whole gesture from IG
    private long lastUpAt;
    private float lastUpX, lastUpY;

    /** @return true to swallow the event. */
    private boolean onTouch(Activity a, MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                streamDead = holdActive = swallowStream = false;
                touchActivity = new WeakReference<>(a);
                downX = ev.getRawX();
                downY = ev.getRawY();
                downAt = SystemClock.uptimeMillis();
                if (!inVideoRegion(a, downX, downY) || !feedActionable(a)) {
                    streamDead = true;
                    return false;
                }
                if (trySkip(a, downX, downY)) {
                    swallowStream = true;
                    return true;
                }
                if (FeatureFlags.feedVideoHold2x) {
                    MAIN.postDelayed(holdStart, ViewConfiguration.getLongPressTimeout());
                }
                return false;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (swallowStream) return true;
                if (streamDead) return holdActive;
                int slop = ViewConfiguration.get(a).getScaledTouchSlop();
                if (!holdActive && Math.hypot(ev.getRawX() - downX, ev.getRawY() - downY) > slop) {
                    MAIN.removeCallbacks(holdStart);     // it's a scroll
                    streamDead = true;
                }
                return holdActive;
            }
            case MotionEvent.ACTION_UP -> {
                MAIN.removeCallbacks(holdStart);
                if (swallowStream) {
                    swallowStream = false;
                    return true;
                }
                if (holdActive) {
                    holdActive = false;
                    PlaybackSpeedHook.applyLiveSpeed(PlaybackSpeedHook.activeSpeed());
                    return true;
                }
                if (streamDead) return false;
                if (SystemClock.uptimeMillis() - downAt <= ViewConfiguration.getTapTimeout() + 120) {
                    lastUpAt = SystemClock.uptimeMillis();   // a quick tap: may be the first half of a skip
                    lastUpX = ev.getRawX();
                    lastUpY = ev.getRawY();
                }
                return false;
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                MAIN.removeCallbacks(holdStart);
                if (swallowStream) return true;
                boolean was = holdActive;
                if (holdActive) {
                    holdActive = false;
                    PlaybackSpeedHook.applyLiveSpeed(PlaybackSpeedHook.activeSpeed());
                }
                streamDead = true;
                return was;
            }
            default -> {
                return holdActive || swallowStream;
            }
        }
    }

    /**
     * The second touch of a double tap on the left/right third seeks. It's taken on DOWN, before IG's
     * GestureDetector sees it, so IG gets no double tap (no like) there; the middle third keeps the
     * like. The first tap's single-tap confirm is then swallowed in {@link #onSingleTap}.
     */
    private boolean trySkip(Activity a, float x, float y) {
        if (!FeatureFlags.feedVideoDoubleTapSkip || grootSeek == null) return false;
        long now = SystemClock.uptimeMillis();
        if (lastUpAt == 0 || now - lastUpAt > ViewConfiguration.getDoubleTapTimeout()
                || Math.hypot(x - lastUpX, y - lastUpY) >= dp(a, 64)) return false;
        int side = thirdOfScreen(a, x);
        if (side == 0) return false;
        lastUpAt = 0;
        Object fp = anyPlayer();
        int target = currentPos() + side * FeatureFlags.feedVideoSkipSeconds * 1000;
        boolean ok = fp != null && seek(fp, target);
        ModuleLog.line(TAG + "double-tap skip " + (side < 0 ? "-" : "+")
                + FeatureFlags.feedVideoSkipSeconds + "s ok=" + ok);
        if (ok) lastSkipAt = now;
        return ok;
    }

    /** Sends IG an ACTION_CANCEL so a gesture we took doesn't also fire IG's own handler. */
    private void cancelDownstream(Activity a) {
        if (a.getWindow() == null) return;
        long t = SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, downX, downY, 0);
        injecting = true;
        try { a.dispatchTouchEvent(cancel); }
        catch (Throwable ignored) { }
        finally { injecting = false; cancel.recycle(); }
    }

    private static boolean inVideoRegion(Activity a, float x, float y) {
        DisplayMetrics dm = a.getResources().getDisplayMetrics();
        return y > dm.heightPixels * 0.12f && y < dm.heightPixels * 0.88f;
    }

    /** -1 left third, 1 right third, 0 middle. */
    private static int thirdOfScreen(Activity a, float x) {
        float w = a.getResources().getDisplayMetrics().widthPixels;
        if (x < w / 3f) return -1;
        if (x > w * 2f / 3f) return 1;
        return 0;
    }

    private static int dp(View v, int value) {
        return Math.round(value * v.getResources().getDisplayMetrics().density);
    }

    private static int dp(Activity a, int value) {
        return Math.round(value * a.getResources().getDisplayMetrics().density);
    }

    // ---- seek bar overlay ---------------------------------------------------

    private static final int BAR_DP = 28;
    /** Extra height above the track when a Characters design is drawn, so the characters fit inside the bar. */
    private static final int DESIGN_DP = 20;
    private WeakReference<SeekBar> barRef = new WeakReference<>(null);
    private WeakReference<Object> barPlayer = new WeakReference<>(null);
    private boolean barDragging;
    private boolean resumeAfterDrag;
    private boolean barDesigned;

    /** A 250ms ticker keeps the scrubber attached to the playing feed video and in sync. */
    private void installSeekBarTicker() {
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                try { tickBar(); } catch (Throwable ignored) { }
                MAIN.postDelayed(this, 250);
            }
        }, 500);
    }

    private void tickBar() {
        SeekBar bar = barRef.get();
        if (!FeatureFlags.feedVideoSeekBar || grootSeek == null) {
            if (bar != null) detachBar(bar);
            return;
        }
        Object fp = anyPlayer();
        boolean fresh = durMs > 0 && fp != null
                && (SystemClock.uptimeMillis() - progressAt < 1500 || TAP_PAUSED.contains(fp));
        View cover = fp != null && fresh ? findVideoView(fp) : null;
        FrameLayout frame = cover != null && cover.getParent() instanceof FrameLayout fl ? fl : null;
        if (frame == null || !frame.isShown() || storyOpen(frame)) {
            if (bar != null) detachBar(bar);
            return;
        }
        boolean designed = ReelSeekBarHook.feedStyle() > 0;
        if (bar == null || bar.getParent() != frame || barPlayer.get() != fp || designed != barDesigned) {
            if (bar != null) detachBar(bar);
            bar = new SeekBar(frame.getContext()) {
                @Override
                protected void onDraw(android.graphics.Canvas c) {
                    if (!ReelSeekBarHook.drawFeed(this, c)) super.onDraw(c);
                }
            };
            barDesigned = designed;
            int accent = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(0xFFFFB1C2);
            final SeekBar createdBar = bar;
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                createdBar.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
                createdBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x55FFFFFF));
                createdBar.setThumbTintList(android.content.res.ColorStateList.valueOf(accent));
                android.graphics.drawable.GradientDrawable thumb = new android.graphics.drawable.GradientDrawable();
                thumb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                thumb.setColor(accent);
                int tsz = dp(frame, 14);
                thumb.setSize(tsz, tsz);
                createdBar.setThumb(thumb);
            });
            bar.setSplitTrack(false);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(frame, designed ? BAR_DP + DESIGN_DP : BAR_DP), android.view.Gravity.BOTTOM);
            final Object player = fp;
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onStartTrackingTouch(SeekBar sb) {
                    barDragging = true;
                    resumeAfterDrag = isPlaying(player) && pause(player);
                }
                @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) { }
                @Override public void onStopTrackingTouch(SeekBar sb) {
                    barDragging = false;
                    seek(player, sb.getProgress());
                    if (resumeAfterDrag) play(player);
                    resumeAfterDrag = false;
                }
            });
            // In a scrolling parent a SeekBar only claims the drag after some movement; by then
            // Instagram's Home/Reels pager has taken a leftward drag. Claim it on the first touch.
            bar.setOnTouchListener((v, ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                return false;
            });
            frame.addView(bar, frame.indexOfChild(cover) + 1, lp);
            barRef = new WeakReference<>(bar);
            barPlayer = new WeakReference<>(fp);
            ModuleLog.line(TAG + "✅ feed seek bar attached");
        }
        if (!barDragging) {
            if (bar.getMax() != durMs) bar.setMax(durMs);
            bar.setProgress(currentPos());
        }
    }

    private static int storyRootId;

    /**
     * True while a story viewer is open in the frame's window. The feed keeps its view (isShown stays
     * true) under the story, and a feed video still reporting progress kept its bar drawn over the
     * story's bottom edge.
     */
    private static boolean storyOpen(View frame) {
        if (storyRootId == 0) {
            int id = frame.getResources().getIdentifier("reel_viewer_root", "id", frame.getContext().getPackageName());
            storyRootId = id != 0 ? id : View.NO_ID - 1;
        }
        View story = frame.getRootView().findViewById(storyRootId);
        return story != null && story.isShown();
    }

    private void detachBar(SeekBar bar) {
        barDragging = false;
        resumeAfterDrag = false;
        if (bar.getParent() instanceof ViewGroup g) g.removeView(bar);
        barRef = new WeakReference<>(null);
        barPlayer = new WeakReference<>(null);
    }

    /** The feed video's cover/surface view reachable from the feed player (for the scrubber to sit over). */
    private View findVideoView(Object feedPlayer) {
        return findView(feedPlayer, 0, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private View findView(Object o, int depth, Set<Object> seen) {
        if (o == null || depth > 3 || !seen.add(o)) return null;
        if (o instanceof View v) {
            return v.getParent() instanceof FrameLayout && v.isShown() ? v : null;
        }
        String n = o.getClass().getName();
        if (depth > 0 && !n.startsWith("X.") && !n.startsWith("com.instagram.")) return null;
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    View r = findView(f.get(o), depth + 1, seen);
                    if (r != null) return r;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }
}
