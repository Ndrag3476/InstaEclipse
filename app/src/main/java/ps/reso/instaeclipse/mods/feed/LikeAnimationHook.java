package ps.reso.instaeclipse.mods.feed;

import android.view.View;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Like animation: picks which heart animation plays when a post is double-tapped
 * ({@link FeatureFlags#customLikeAnimation}, {@link FeatureFlags#likeAnimation} = a style name or
 * "RANDOM").
 *
 * <p>Instagram ships a set of special like animations (Lottie) for some posts. The big heart over a
 * post is {@code com.instagram.ui.mediaactions.LikeActionView} (a named class). When a post is
 * bound, IG calls its {@code (UserSession, LikeAnimationEnum)} method (IG 459: {@code A00}); for a
 * post with a special animation, and with IG's gate on, that calls
 * {@code setUpCustomLikesAnimation(enum)} and resets the view, otherwise it keeps the plain heart.
 * The enum constants are RINGS_LIKE_ADRIAN, ANYWAY_LIKE_ACTIVATION... plus UNRECOGNIZED.
 *
 * <p>Here the bind method sets up the chosen animation itself (skipping IG's gate) and returns.
 * The idea of using IG's own animations comes from MyInsta's LikeAnimation.
 */
public final class LikeAnimationHook {
    private static final String TAG = "(InstaEclipse | LikeAnimation): ";
    private static final String VIEW = "com.instagram.ui.mediaactions.LikeActionView";
    public static final String RANDOM = "RANDOM";

    /** Instagram 459's animations, for the picker before the hook has seen the real list. */
    public static final String[] KNOWN = {
            "ANYWAY_LIKE_ACTIVATION", "RINGS_LIKE_ADRIAN", "RINGS_LIKE_AKI_KOICHI", "RINGS_LIKE_ARI",
            "RINGS_LIKE_BRIAN", "RINGS_LIKE_BRICKLEY", "RINGS_LIKE_COLE", "RINGS_LIKE_DJAG",
            "RINGS_LIKE_DOLLY", "RINGS_LIKE_ELYSE", "RINGS_LIKE_FILM", "RINGS_LIKE_FUTURA",
            "RINGS_LIKE_GABRIEL", "RINGS_LIKE_GOLLORIA", "RINGS_LIKE_HOMESTEAD", "RINGS_LIKE_KIDS",
            "RINGS_LIKE_LAUFEY", "RINGS_LIKE_LINDA", "RINGS_LIKE_MIMLES", "RINGS_LIKE_NIGEL",
            "RINGS_LIKE_NINA", "RINGS_LIKE_OLIVIA", "RINGS_LIKE_SEB", "RINGS_LIKE_TWINS",
            "RINGS_LIKE_TYSHAWN", "RINGS_LIKE_ZARNA"};

    private static final Random RANDOMNESS = new Random();
    /** Playable constants of IG's enum, once the hook is installed. */
    private static volatile Enum<?>[] styles;
    /** LikeActionView, its setUpCustomLikesAnimation and play methods, for the picker's previews. */
    private static volatile Class<?> viewClass;
    private static volatile Method setUpMethod, playMethod;
    /** Where the picker's still frame is taken, as a fraction of the animation. */
    private static final float STILL_PROGRESS = 0.5f;
    /** Animation drawable class -> its setProgress(float) (IG 459: H4K), or null when it has none. */
    private static final java.util.Map<Class<?>, Method> PROGRESS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Method NONE;
    static {
        Method m = null;
        try { m = Object.class.getMethod("hashCode"); } catch (Throwable ignored) { }
        NONE = m;
    }

    /** Style names this Instagram has, or {@link #KNOWN} while the hook isn't installed. */
    public static String[] available() {
        Enum<?>[] s = styles;
        if (s == null || s.length == 0) return KNOWN.clone();
        String[] out = new String[s.length];
        for (int i = 0; i < s.length; i++) out[i] = s[i].name();
        return out;
    }

    public void install(ClassLoader cl) {
        try {
            Class<?> view = cl.loadClass(VIEW);
            Method bind = null, setUp = null;
            Class<?> type = null;
            for (Method m : view.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getReturnType() == void.class && p.length == 2
                        && p[0].getName().equals("com.instagram.common.session.UserSession") && isStyleEnum(p[1])) {
                    bind = m;
                    type = p[1];
                }
            }
            if (bind == null) {
                ModuleLog.line(TAG + "❌ bind method not found on " + VIEW);
                FeatureStatusTracker.setMissing("LikeAnimation");
                return;
            }
            for (Method m : view.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getReturnType() != void.class || p.length != 1 || p[0] != type) continue;
                if (setUp == null || m.getName().equals("setUpCustomLikesAnimation")) setUp = m;
            }
            if (setUp == null) {
                ModuleLog.line(TAG + "❌ setUpCustomLikesAnimation not found");
                FeatureStatusTracker.setMissing("LikeAnimation");
                return;
            }
            List<Enum<?>> playable = new ArrayList<>();
            for (Object o : type.getEnumConstants()) {
                String n = ((Enum<?>) o).name();
                if (n.startsWith("RINGS_LIKE_") || n.endsWith("_LIKE_ACTIVATION")) playable.add((Enum<?>) o);
            }
            styles = playable.toArray(new Enum<?>[0]);
            final Method setUpFinal = setUp;
            setUp.setAccessible(true);
            XposedBridge.hookMethod(bind, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (ourStyle() > 0) return; // our drawing replaces the heart drawable, Instagram sets up its plain heart
                    if (!igChoice() || !(param.thisObject instanceof View v)) return;
                    Enum<?> chosen = pick();
                    if (chosen == null) return;
                    try {
                        setUpFinal.invoke(v, chosen);
                        // What Instagram does after setting up one of its own animations.
                        v.setScaleX(0f);
                        v.setScaleY(0f);
                        v.setAlpha(1f);
                        v.setRotation(0f);
                        v.setTranslationX(0f);
                        v.setTranslationY(0f);
                        param.setResult(null);
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "set up failed: " + t);
                    }
                }
            });
            // While ours play, Instagram's own special animation for some posts stays off too.
            XposedBridge.hookMethod(setUp, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ourStyle() > 0) param.setResult(null);
                }
            });
            hookHeartDrawable(view, setUp);
            viewClass = view;
            setUpMethod = setUp;
            playMethod = findPlay(view);
            FeatureStatusTracker.setHooked("LikeAnimation");
            ModuleLog.line(TAG + "✅ hooked " + VIEW + "." + bind.getName() + " (" + styles.length + " animations)");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
            FeatureStatusTracker.setMissing("LikeAnimation");
        }
    }

    /**
     * IG 459's home feed is Compose, and carousels/videos use a plain overlay image: neither goes
     * through the bind method above. Both show the same gradient heart drawable (the type of
     * LikeActionView's other Drawable field, the one with a {@code (Context)} reset method), and IG
     * resets that drawable once per like. So on reset a hidden LikeActionView sets up the chosen
     * animation and starts it, and the heart drawable draws that animation instead of itself.
     */
    private static void hookHeartDrawable(Class<?> view, Method setUp) {
        try {
            Class<?> heart = null;
            Method reset = null;
            for (java.lang.reflect.Field f : view.getDeclaredFields()) {
                Class<?> t = f.getType();
                if (!android.graphics.drawable.Drawable.class.isAssignableFrom(t) || t == android.graphics.drawable.Drawable.class) continue;
                for (Method m : t.getDeclaredMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (m.getReturnType() == void.class && p.length == 1 && p[0] == android.content.Context.class
                            && !java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                        heart = t;
                        reset = m;
                    }
                }
            }
            Method play = findPlay(view);
            if (heart == null || play == null) {
                ModuleLog.line(TAG + "heart drawable not found");
                return;
            }
            play.setAccessible(true);
            setUp.setAccessible(true);
            final Method playFinal = play;
            XposedBridge.hookMethod(reset, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    android.graphics.drawable.Drawable self = (android.graphics.drawable.Drawable) param.thisObject;
                    int ours = ourStyle();
                    if (ours > 0) {
                        PLAYING.remove(self);
                        ps.reso.instaeclipse.ui.seekbar.LikeBurst b = ps.reso.instaeclipse.ui.seekbar.LikeBurst.of(ours, android.os.SystemClock.uptimeMillis());
                        if (b != null) BURSTS.put(self, b);
                        if (!loggedBurst) {
                            loggedBurst = true;
                            ModuleLog.line(TAG + "own like animation for design " + ours);
                        }
                        self.invalidateSelf();
                        return;
                    }
                    BURSTS.remove(self);
                    if (!igChoice()) {
                        PLAYING.remove(self);
                        return;
                    }
                    Enum<?> chosen = pick();
                    if (chosen == null) return;
                    try {
                        View player = (View) view.getConstructor(android.content.Context.class)
                                .newInstance((android.content.Context) param.args[0]);
                        setUp.invoke(player, chosen);
                        android.graphics.drawable.Drawable anim = ((android.widget.ImageView) player).getDrawable();
                        if (anim == null) return;
                        anim.setCallback(self.getCallback());
                        PLAYING.put(self, anim);
                        playFinal.invoke(player, 1f, true);
                        self.invalidateSelf();
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "heart: " + t);
                    }
                }
            });
            for (Method m : heart.getDeclaredMethods()) {
                if (!m.getName().equals("draw") || m.getParameterTypes().length != 1) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        android.graphics.drawable.Drawable self = (android.graphics.drawable.Drawable) param.thisObject;
                        ps.reso.instaeclipse.ui.seekbar.LikeBurst burst = BURSTS.get(self);
                        if (burst != null) {
                            android.graphics.Rect b = self.getBounds();
                            try {
                                if (burst.draw((android.graphics.Canvas) param.args[0], b.exactCenterX(), b.exactCenterY(),
                                        Math.min(b.width(), b.height()), android.os.SystemClock.uptimeMillis())) self.invalidateSelf();
                                param.setResult(null);
                            } catch (Throwable t) {
                                BURSTS.remove(self);
                                ModuleLog.line(TAG + "own like animation failed, using Instagram's: " + t);
                            }
                            return;
                        }
                        android.graphics.drawable.Drawable anim = PLAYING.get(self);
                        if (anim == null) return;
                        android.graphics.Rect b = self.getBounds();
                        // The animation is bigger than the heart: draw it centred at its own size.
                        int w = Math.max(anim.getIntrinsicWidth(), b.width()), h = Math.max(anim.getIntrinsicHeight(), b.height());
                        anim.setBounds(b.centerX() - w / 2, b.centerY() - h / 2, b.centerX() + w / 2, b.centerY() + h / 2);
                        if (anim.getCallback() == null) anim.setCallback(self.getCallback());
                        anim.draw((android.graphics.Canvas) param.args[0]);
                        param.setResult(null);
                    }
                });
            }
            ModuleLog.line(TAG + "✅ heart drawable " + heart.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "heart drawable: " + t);
        }
    }

    /** LikeActionView's {@code (float, boolean)} play method (IG 459: EzE), accessible, or null. */
    private static Method findPlay(Class<?> view) {
        Method play = null;
        for (Method m : view.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getReturnType() == void.class && p.length == 2 && p[0] == float.class && p[1] == boolean.class) play = m;
        }
        if (play != null) play.setAccessible(true);
        return play;
    }

    /** True when the picker can show Instagram's real animations (the hook is installed). */
    public static boolean canPreview() {
        return viewClass != null && setUpMethod != null && styles != null;
    }

    /**
     * A new drawable of Instagram's animation {@code style} for the picker, or null (hook not
     * installed, unknown style, or any failure). {@code play}: started once, like a double-tap;
     * otherwise held still on a frame from the middle of the animation. Instagram loads the
     * animation itself the first time the drawable is drawn, so it appears a moment later.
     * Must be called on the main thread.
     */
    public static android.graphics.drawable.Drawable preview(android.content.Context ctx, String style, boolean play) {
        Class<?> view = viewClass;
        Method setUp = setUpMethod;
        Enum<?>[] s = styles;
        if (ctx == null || style == null || view == null || setUp == null || s == null) return null;
        Enum<?> chosen = null;
        for (Enum<?> e : s) if (e.name().equals(style)) chosen = e;
        if (chosen == null) return null;
        try {
            View player = (View) view.getConstructor(android.content.Context.class).newInstance(ctx);
            setUp.invoke(player, chosen);
            android.graphics.drawable.Drawable anim = ((android.widget.ImageView) player).getDrawable();
            if (anim == null) return null;
            Method p = playMethod;
            if (play && p != null) {
                p.invoke(player, 1f, true);
            } else if (!setProgress(anim, STILL_PROGRESS) && p != null) {
                // No way to hold a frame: play it once so the cell isn't blank.
                p.invoke(player, 1f, true);
            }
            return anim;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "preview " + style + ": " + t);
            return null;
        }
    }

    /** Whether an animation from {@link #preview} is still running, or null when unknown. */
    public static Boolean isPlaying(android.graphics.drawable.Drawable anim) {
        if (anim == null) return null;
        try {
            Method m = anim.getClass().getMethod("isPlaying");
            if (m.getReturnType() != boolean.class) return null;
            return (Boolean) m.invoke(anim);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Moves an animation drawable to {@code fraction}. IG's animation drawable (IG 459:
     * KeyframesNetworkDrawableLite) is obfuscated; its setProgress is the only instance method
     * taking one float that returns the animation itself (its own interface), IG 459: H4K. The
     * value is kept until the animation has loaded.
     */
    private static boolean setProgress(android.graphics.drawable.Drawable anim, float fraction) {
        Class<?> c = anim.getClass();
        Method m = PROGRESS.get(c);
        if (m == null) {
            m = NONE;
            outer:
            for (Class<?> k = c; k != null && k != android.graphics.drawable.Drawable.class && k != Object.class; k = k.getSuperclass()) {
                for (Method x : k.getDeclaredMethods()) {
                    Class<?>[] p = x.getParameterTypes();
                    if (p.length != 1 || p[0] != float.class || java.lang.reflect.Modifier.isStatic(x.getModifiers())) continue;
                    Class<?> r = x.getReturnType();
                    if (r == void.class || r.isPrimitive() || r == Object.class || !r.isAssignableFrom(c)) continue;
                    x.setAccessible(true);
                    m = x;
                    break outer;
                }
            }
            if (m == NONE) ModuleLog.line(TAG + "no setProgress on " + c.getName() + ", previews play once instead");
            else ModuleLog.line(TAG + "preview frame via " + m.getDeclaringClass().getName() + "." + m.getName());
            PROGRESS.put(c, m);
        }
        if (m == NONE) return false;
        try {
            m.invoke(anim, fraction);
            return true;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "setProgress: " + t);
            return false;
        }
    }

    /** Heart drawable -> the animation it shows instead of itself. */
    private static final java.util.Map<android.graphics.drawable.Drawable, android.graphics.drawable.Drawable> PLAYING =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Heart drawable -> our own like animation playing on it. */
    private static final java.util.Map<android.graphics.drawable.Drawable, ps.reso.instaeclipse.ui.seekbar.LikeBurst> BURSTS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static volatile boolean loggedBurst;

    /** Instagram's like animation picked in our menu; off while the double-tap like follows Characters. */
    private static boolean igChoice() {
        return FeatureFlags.customLikeAnimation && !FeatureFlags.likeFollowsCharacters;
    }

    /** The Characters design for likes, or 0 for Instagram's (and when the phone has animations off). */
    private static int ourStyle() {
        if (!FeatureFlags.likeFollowsCharacters) return 0;
        int style = FeatureFlags.seekBarDesign(FeatureFlags.seekBarLike);
        if (style <= 0 || style > ps.reso.instaeclipse.ui.seekbar.SeekBarArt.COUNT) return 0;
        if (android.os.Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled()) return 0;
        return style;
    }

    /** The chosen animation, a random one, or null for Instagram's own choice. */
    private static Enum<?> pick() {
        Enum<?>[] s = styles;
        if (s == null || s.length == 0) return null;
        String want = FeatureFlags.likeAnimation;
        if (want == null || want.isEmpty() || RANDOM.equals(want)) return s[RANDOMNESS.nextInt(s.length)];
        for (Enum<?> e : s) if (e.name().equals(want)) return e;
        return null;
    }

    /** IG's like animation enum: has RINGS_LIKE_ constants. */
    private static boolean isStyleEnum(Class<?> c) {
        if (c == null || !c.isEnum()) return false;
        for (Object o : c.getEnumConstants()) if (((Enum<?>) o).name().startsWith("RINGS_LIKE_")) return true;
        return false;
    }
}
