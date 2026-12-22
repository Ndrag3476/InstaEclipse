package ps.reso.instaeclipse.mods.extras;

import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.ui.seekbar.SeekBarArt;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Pull to refresh with the Characters design: Instagram's refresh view
 * (RefreshableNestedScrollingParent) hands the drawing of its spinner to a renderer, with how far
 * the list is pulled. While a design is chosen the renderer draws the character instead: it walks
 * and stretches as you pull, and runs along its track while the feed loads. Off, nothing changes.
 */
public final class RefreshCharacterHook {

    private static final String TAG = "(InstaEclipse | RefreshCharacter): ";
    private static final String PARENT_CLASS = "com.instagram.ui.widget.refresh.RefreshableNestedScrollingParent";
    private static final long LAP_MS = 1400;

    private static final class State {
        SeekBarArt art;
        boolean refreshing;
        long since;
    }

    private static final Map<Object, State> STATES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Class<?>> HOOKED = Collections.synchronizedSet(new HashSet<>());
    private static Class<?> parentClass;
    private static String drawName, stateName;
    private static volatile boolean loggedDraw, loggedFailure;

    public void install(ClassLoader cl) {
        try {
            parentClass = cl.loadClass(PARENT_CLASS);
            Method setRenderer = null;
            for (Method m : parentClass.getDeclaredMethods()) {
                if (m.getName().equals("setRenderer") && m.getParameterTypes().length == 1) setRenderer = m;
            }
            if (setRenderer == null) throw new NoSuchMethodException("setRenderer");
            // The renderer interface: one draw call (canvas, list, parent, pull, distance, flag) and one "refreshing" call.
            Class<?> api = setRenderer.getParameterTypes()[0];
            for (Method m : api.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 6 && p[0] == Canvas.class && p[2] == parentClass && p[3] == float.class && p[4] == int.class) drawName = m.getName();
                else if (p.length == 1 && p[0] == boolean.class && m.getReturnType() == void.class) stateName = m.getName();
            }
            if (drawName == null || stateName == null) throw new NoSuchMethodException("renderer draw/state in " + api.getName());
            XposedBridge.hookMethod(setRenderer, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object r = param.args[0];
                    if (r != null) hookRenderer(r.getClass());
                }
            });
            ModuleLog.line(TAG + "✅ " + PARENT_CLASS + " renderer " + api.getName() + "." + drawName);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    private static void hookRenderer(Class<?> c) {
        if (!HOOKED.add(c)) return;
        try {
            Method draw = null, state = null;
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isAbstract(m.getModifiers())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals(drawName) && p.length == 6 && p[0] == Canvas.class) draw = m;
                else if (m.getName().equals(stateName) && p.length == 1 && p[0] == boolean.class) state = m;
            }
            if (draw == null) return;
            XposedBridge.hookMethod(draw, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int style = FeatureFlags.seekBarDesign(FeatureFlags.seekBarRefresh);
                    if (style <= 0 || !SeekBarArt.available(style)) return;
                    JitGuard.tick(param.method);
                    try {
                        if (draw(param.thisObject, (Canvas) param.args[0], (View) param.args[1], (View) param.args[2],
                                (float) param.args[3], (int) param.args[4], style)) param.setResult(null);
                    } catch (Throwable t) {
                        if (!loggedFailure) {
                            loggedFailure = true;
                            ModuleLog.line(TAG + "draw failed, using Instagram's spinner: " + t);
                        }
                    }
                }
            });
            if (state != null) {
                XposedBridge.hookMethod(state, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        State s = state(param.thisObject);
                        boolean on = (boolean) param.args[0];
                        if (on && !s.refreshing) s.since = SystemClock.uptimeMillis();
                        s.refreshing = on;
                    }
                });
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ renderer " + c.getName() + ": " + t);
        }
    }

    private static State state(Object renderer) {
        synchronized (STATES) {
            State s = STATES.get(renderer);
            if (s == null) STATES.put(renderer, s = new State());
            return s;
        }
    }

    private static boolean draw(Object renderer, Canvas c, View list, View parent, float pull, int distance, int style) {
        if (pull <= 0f || distance <= 0) return false;
        State s = state(renderer);
        if (s.art == null || s.art.style() != style) s.art = new SeekBarArt(style);
        SeekBarArt art = s.art;
        float dp = parent.getResources().getDisplayMetrics().density;
        float open = pull * distance;              // how far the list is pulled down right now
        float w = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
        if (w <= 0f) return false;
        float u = Math.min(dp * 1.15f, distance / 44f);
        float below = art.below() * u, above = 30f * u;
        // The design stretches with the pull: a short track that grows, and taller characters past the refresh point.
        float grow = Math.min(pull, 1f);
        float half = w * (0.18f + 0.24f * grow);
        float mid = parent.getPaddingLeft() + w / 2f;
        float sy = Math.max(0.55f, Math.min(1.45f, open / distance));
        float cy = Math.min((open + above - below) / 2f, open - below * sy);
        long now = SystemClock.uptimeMillis();
        float prog = s.refreshing ? ((now - s.since) % LAP_MS) / (float) LAP_MS : grow;
        int n = c.save();
        boolean drawn;
        try {
            c.translate(0f, list.getTop() + list.getPaddingTop());
            c.clipRect(0f, 0f, parent.getWidth(), open + 1f);
            c.scale(1f, sy, mid, cy);
            art.tint(null);
            drawn = art.draw(c, mid - half, mid + half, cy, prog, s.refreshing, u, now);
        } finally {
            c.restoreToCount(n);
        }
        if (!drawn) return false;
        if (!loggedDraw) {
            loggedDraw = true;
            ModuleLog.line(TAG + "first draw: style " + style + ", distance " + distance + ", pull " + pull + ", width " + parent.getWidth());
        }
        parent.postInvalidateOnAnimation();
        return true;
    }
}
