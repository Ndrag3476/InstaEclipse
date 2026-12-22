package ps.reso.instaeclipse.mods.ui.theme;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Keeps the DM inbox Notes tray (note bubbles, avatars, names) in Instagram's own colors: notes
 * are other people's content, like media and stickers. The inbox is one Compose view whose colors
 * are themed at Paint.setColor while it draws (IgThemeColorSourceHooks), so the tray can only be
 * told apart by which layout node is drawing. Compose draws every node through
 * NodeCoordinator.drawContainedDrawModifiers (static (Canvas, GraphicsLayer, coordinator) on IG 460,
 * found by its "LayoutNode should be attached to an owner" check); while that runs for the tray's
 * LazyRow node or anything inside it, {@link #inNotes()} is true and the remap is skipped. The tray
 * node comes from the tray's LazyListState (its remeasurement is the LazyRow's LayoutNode), taken
 * from the composable lambda tagged "DirectInboxNotesTray".
 *
 * Opened notes (the note viewer and the composer) are classic views that read their colors inside
 * their own methods, so every method of the bubble view classes runs with the remap bypassed.
 */
public final class NotesThemeGuard {

    private static final String TAG = "(InstaEclipse | Theme): notes ";

    private static Method drawMethod;
    private static Method trayMethod;
    private static volatile boolean hooked;

    // Tray LazyListStates seen (weak), and the LazyRow nodes resolved from them.
    private static final Map<Object, Boolean> TRAY_STATES = Collections.synchronizedMap(new WeakHashMap<>());
    private static Object[] trayRoots = new Object[0];
    private static Field stateNodeField;
    private static Field coordinatorNodeField;
    private static Field[] nodeAncestorFields;
    private static Class<?> layoutNodeClass;
    private static ClassLoader hostLoader;

    // Note bubble views outside the tray (viewer, composer); every method runs unthemed.
    private static final String[] BUBBLE_VIEWS = {
            "com.instagram.direct.inbox.notes.ui.NoteBubbleView",
            "instagram.features.direct.inbox.notes.creation.presentation.view.NotesCreationBubbleView",
    };
    // Drawing and layout read no colors and run every frame: left unhooked.
    private static final java.util.Set<String> HOT = new java.util.HashSet<>(List.of(
            "draw", "onDraw", "dispatchDraw", "onMeasure", "onLayout", "computeScroll"));

    // Draw stack (UI thread only, like the Compose draw it follows).
    private static boolean[] stack = new boolean[64];
    private static int depth;
    private static int notesDepth;

    private NotesThemeGuard() {}

    /** True while Compose draws inside the Notes tray: leave colors as Instagram drew them. */
    static boolean inNotes() {
        return notesDepth > 0;
    }

    /** Finds the hook points (DexKit phase); hooks them now if the theme is already installed. */
    public static void install(DexKitBridge bridge, ClassLoader cl) {
        hostLoader = cl;
        try {
            layoutNodeClass = Class.forName("androidx.compose.ui.node.LayoutNode", false, cl);
            Class<?> layer = Class.forName("androidx.compose.ui.graphics.layer.GraphicsLayer", false, cl);
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .usingStrings("LayoutNode should be attached to an owner").paramCount(3).returnType("void")))) {
                if (md.isConstructor() || md.isStaticInitializer()) continue;
                Method m = md.getMethodInstance(cl);
                Class<?>[] p = m.getParameterTypes();
                if (!Modifier.isStatic(m.getModifiers()) || p[1] != layer || p[2] != m.getDeclaringClass()) continue;
                Field f = nodeField(p[2]);
                if (f == null) continue;
                drawMethod = m;
                coordinatorNodeField = f;
                break;
            }
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .usingEqStrings(List.of("DirectInboxNotesTray")).name("invoke").returnType("java.lang.Object")))) {
                Method m = md.getMethodInstance(cl);
                if (m.getParameterCount() < 2) continue;
                trayMethod = m;
                break;
            }
            ModuleLog.line(TAG + "draw=" + (drawMethod != null) + " tray=" + (trayMethod != null));
            if (IgThemeHook.isInstalled()) hookIfReady();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ " + t);
        }
    }

    /** Called once the theme's color hooks are in (at startup or when the theme is turned on). */
    static synchronized void hookIfReady() {
        if (hooked || hostLoader == null) return;
        hooked = true;
        hookBubbleViews();
        if (drawMethod == null || trayMethod == null) return;
        try {
            XposedBridge.hookMethod(trayMethod, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    JitGuard.tick(p.method);
                    rememberState(p.thisObject);
                }
            });
            XposedBridge.hookMethod(drawMethod, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    JitGuard.tick(p.method);
                    enter(p.args[2]);
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    exit();
                }
            });
            ModuleLog.line(TAG + "✅ " + drawMethod.getDeclaringClass().getName() + "." + drawMethod.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ hook: " + t);
        }
    }

    private static void hookBubbleViews() {
        XC_MethodHook bypass = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                JitGuard.tick(p.method);
                IgColorRemapEngine.enterBypass();
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                IgColorRemapEngine.exitBypass();
            }
        };
        for (String name : BUBBLE_VIEWS) {
            int n = 0;
            try {
                Class<?> c = Class.forName(name, false, hostLoader);
                for (java.lang.reflect.Constructor<?> k : c.getDeclaredConstructors()) {
                    XposedBridge.hookMethod(k, bypass);
                    n++;
                }
                for (Method m : c.getDeclaredMethods()) {
                    if (Modifier.isAbstract(m.getModifiers()) || HOT.contains(m.getName())) continue;
                    XposedBridge.hookMethod(m, bypass);
                    n++;
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ " + name + ": " + t);
            }
            ModuleLog.line(TAG + name.substring(name.lastIndexOf('.') + 1) + " methods=" + n);
        }
    }

    private static void rememberState(Object lambda) {
        if (lambda == null) return;
        for (Class<?> c = lambda.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!f.getType().getName().equals("androidx.compose.foundation.lazy.LazyListState")) continue;
                try {
                    f.setAccessible(true);
                    Object s = f.get(lambda);
                    if (s != null && TRAY_STATES.put(s, Boolean.TRUE) == null) resolveRoots();
                } catch (Throwable ignored) {}
            }
        }
    }

    private static void enter(Object coordinator) {
        if (depth == stack.length) stack = java.util.Arrays.copyOf(stack, depth * 2);
        boolean in;
        if (!IgThemeEngine.isActive() || trayRoots.length == 0 && TRAY_STATES.isEmpty()) {
            in = false;
        } else {
            Object node = null;
            try {
                node = coordinatorNodeField.get(coordinator);
            } catch (Throwable ignored) {}
            if (depth > 0 && stack[depth - 1]) {
                in = true;
            } else {
                if (depth == 0) resolveRoots();
                in = depth == 0 ? insideTray(node) : isRoot(node);
            }
        }
        stack[depth++] = in;
        if (in) notesDepth++;
    }

    private static void exit() {
        if (depth == 0) return;
        if (stack[--depth] && notesDepth > 0) notesDepth--;
    }

    private static boolean isRoot(Object node) {
        if (node == null) return false;
        for (Object r : trayRoots) if (r == node) return true;
        return false;
    }

    /** A recording that starts mid-tree (a layer redrawn by itself): walk up to the tray. */
    private static boolean insideTray(Object node) {
        if (node == null || trayRoots.length == 0) return false;
        Field[] up = ancestorFields();
        Object cur = node;
        for (int i = 0; i < 128 && cur != null; i++) {
            if (isRoot(cur)) return true;
            Object next = null;
            for (Field f : up) {
                try {
                    Object v = f.get(cur);
                    if (v != null && v != cur) {
                        if (isRoot(v)) return true;
                        if (next == null) next = v;
                    }
                } catch (Throwable ignored) {}
            }
            cur = next;
        }
        return false;
    }

    private static void resolveRoots() {
        List<Object> out = new ArrayList<>();
        synchronized (TRAY_STATES) {
            for (Object s : TRAY_STATES.keySet()) {
                Object n = stateNode(s);
                if (n != null) out.add(n);
            }
        }
        trayRoots = out.toArray();
    }

    private static Object stateNode(Object state) {
        try {
            if (stateNodeField == null) {
                for (Field f : state.getClass().getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                    f.setAccessible(true);
                    if (layoutNodeClass.isInstance(f.get(state))) {
                        stateNodeField = f;
                        break;
                    }
                }
                if (stateNodeField == null) return null;
            }
            Object n = stateNodeField.get(state);
            return layoutNodeClass.isInstance(n) ? n : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // LayoutNode fields typed LayoutNode: the parent and the lookahead root, both ancestors.
    private static Field[] ancestorFields() {
        if (nodeAncestorFields == null) {
            List<Field> out = new ArrayList<>();
            for (Field f : layoutNodeClass.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != layoutNodeClass) continue;
                f.setAccessible(true);
                out.add(f);
            }
            nodeAncestorFields = out.toArray(new Field[0]);
        }
        return nodeAncestorFields;
    }

    private static Field nodeField(Class<?> cls) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == layoutNodeClass) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }
}
