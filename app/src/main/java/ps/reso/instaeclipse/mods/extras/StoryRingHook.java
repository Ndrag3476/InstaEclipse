package ps.reso.instaeclipse.mods.extras;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.mods.ui.StoryTrayHook;
import ps.reso.instaeclipse.ui.seekbar.RingArt;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Moving story rings: unseen story rings (GradientSpinner in its still, unseen state) are drawn as
 * the Characters design's glossy tube with a pearl riding around it. Many rings show at once, so
 * battery comes first: one shared ticker moves them all at about 20 frames a second, only rings
 * that are on screen right now are moved, and they stand still with phone animations off or
 * battery saver on. Seen rings, the loading spin and Close Friends' green ring stay Instagram's.
 */
public final class StoryRingHook {

    private static final String TAG = "(InstaEclipse | StoryRing): ";
    private static final String SPINNER = "com.instagram.ui.widget.gradientspinner.GradientSpinner";
    private static final long FRAME_MS = 50;

    private static Field stateField, modeField, rectField, gradientField;
    private static Field[] colorFields;
    private static Method strokeWidth;
    private static final Map<View, RingArt> ARTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<View> LIVE = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Rect TMP = new Rect();
    private static final RectF RING = new RectF();
    private static boolean ticking;
    private static PowerManager pm;
    private static volatile boolean loggedDraw, loggedFailure;

    public void install(ClassLoader cl) {
        try {
            Class<?> spinner = cl.loadClass(SPINNER);
            ArrayList<Field> ints = new ArrayList<>();
            for (Field f : spinner.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> t = f.getType();
                if (t == RectF.class) rectField = f;
                else if (t == int[].class) ints.add(f);
                else if (t == android.graphics.LinearGradient.class) gradientField = f;
                else if (t.isEnum()) {
                    for (Object k : t.getEnumConstants()) {
                        String n = ((Enum<?>) k).name();
                        if (n.equals("INACTIVE")) stateField = f;
                        else if (n.equals("SPINNING")) modeField = f;
                    }
                }
            }
            colorFields = ints.toArray(new Field[0]);
            strokeWidth = spinner.getDeclaredMethod("getActiveStrokeWidth");
            if (stateField == null || modeField == null || rectField == null) {
                ModuleLog.line(TAG + "❌ fields not found: state=" + stateField + " mode=" + modeField + " rect=" + rectField);
                return;
            }
            for (Field f : new Field[]{stateField, modeField, rectField, gradientField}) if (f != null) f.setAccessible(true);
            for (Field f : colorFields) f.setAccessible(true);
            strokeWidth.setAccessible(true);
            Method onDraw = spinner.getDeclaredMethod("onDraw", Canvas.class);
            XposedBridge.hookMethod(onDraw, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int style = FeatureFlags.seekBarDesign(FeatureFlags.seekBarRing);
                    if (style <= 0 || !(param.args[0] instanceof Canvas c)) return;
                    JitGuard.tick(param.method);
                    View v = (View) param.thisObject;
                    try {
                        if (draw(v, c, style)) param.setResult(null);
                    } catch (Throwable t) {
                        if (!loggedFailure) {
                            loggedFailure = true;
                            ModuleLog.line(TAG + "draw failed, using Instagram's ring: " + t);
                        }
                    }
                }
            });
            ModuleLog.line(TAG + "✅ " + SPINNER + ".onDraw");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    private static boolean draw(View v, Canvas c, int style) throws Exception {
        Object state = stateField.get(v), mode = modeField.get(v);
        if (state == null || mode == null) return false;
        // Only the still, unseen ring: seen (grey), error and the loading spin stay Instagram's.
        if (!"ACTIVE".equals(((Enum<?>) state).name()) || !"SOLID".equals(((Enum<?>) mode).name())) return false;
        if (gradientField != null && gradientField.get(v) == null) return false;
        for (Field f : colorFields) {
            int[] cols = (int[]) f.get(v);
            if (cols != null && cols.length > 0 && StoryTrayHook.isCloseFriends(cols)) return false;
        }
        RectF r = (RectF) rectField.get(v);
        float w = (Float) strokeWidth.invoke(v);
        if (r == null || r.width() <= 0f || w <= 0f) return false;
        RING.set(r);
        RingArt art = ARTS.get(v);
        if (art == null || art.style() != style) {
            art = new RingArt(style, System.identityHashCode(v));
            ARTS.put(v, art);
        }
        boolean moving = moving(v.getContext());
        art.draw(c, RING, w, moving ? SystemClock.uptimeMillis() : 0L, moving);
        if (!loggedDraw) {
            loggedDraw = true;
            ModuleLog.line(TAG + "first ring: design " + style + ", size " + v.getWidth() + ", stroke " + w + ", moving " + moving);
        }
        if (moving && LIVE.add(v)) startTicker();
        return true;
    }

    private static boolean moving(Context ctx) {
        if (!ValueAnimator.areAnimatorsEnabled()) return false;
        if (pm == null) pm = (PowerManager) ctx.getApplicationContext().getSystemService(Context.POWER_SERVICE);
        return pm == null || !pm.isPowerSaveMode();
    }

    private static void startTicker() {
        if (ticking) return;
        ticking = true;
        MAIN.postDelayed(TICK, FRAME_MS);
    }

    /**
     * One frame for every ring that is still on screen. A ring that scrolled away, went behind
     * another screen or got seen drops out; it joins again the next time Instagram draws it.
     */
    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            View[] rings;
            synchronized (LIVE) {
                rings = LIVE.toArray(new View[0]);
            }
            boolean any = false;
            boolean moving = rings.length > 0 && moving(rings[0].getContext());
            for (View v : rings) {
                if (v == null) continue;
                if (moving && v.isAttachedToWindow() && v.getWindowVisibility() == View.VISIBLE
                        && v.isShown() && v.getGlobalVisibleRect(TMP) && v.hasWindowFocus()) {
                    v.invalidate();
                    any = true;
                } else {
                    synchronized (LIVE) {
                        LIVE.remove(v);
                    }
                }
            }
            if (any) MAIN.postDelayed(this, FRAME_MS);
            else ticking = false;
        }
    };
}
