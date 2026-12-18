package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.xposedcompat.XC_MethodHook;
import ps.reso.instaeclipse.xposedcompat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Story tray (#283): a smaller tray, so more stories fit in a row, and a custom color for the ring
 * around unseen stories.
 *
 * <p>Size: the tray (com.instagram.android:id/reels_tray_container) holds the horizontal list of
 * stories. That list is scaled from its top left and widened by the same factor, so it still spans
 * the screen and shows more items; the container's height shrinks to match, so the feed moves up.
 * Android maps touches through the scale, so taps land on the right story.
 *
 * <p>Ring color: every story ring gradient is built by GradientSpinner's static
 * (GradientSpinner, float[], float[], float[], int[] colors, int, int) -> LinearGradient; the colors
 * are swapped there. Close Friends' green ring is left alone, so it keeps its meaning. On the
 * Compose path the ring is drawn by a Compose node whose brush spec carries the colours; that
 * node's draw is hooked instead (see installComposeNode).
 */
public final class StoryTrayHook {

    private static final String SPINNER = "com.instagram.ui.widget.gradientspinner.GradientSpinner";
    private static final String TAG = "(InstaEclipse | StoryTray) ";
    /** Precompiled colour shape for {@link #parseColors}; {@code String.matches} recompiles per call. */
    private static final Pattern COLOR_VALUE = Pattern.compile("#?[0-9A-Fa-f]{6}");
    /** Tag on the tray list: its height before scaling. */
    private static final int ORIGINAL_HEIGHT_TAG = 0x7e1e0283;

    private static int trayId;
    private static final Set<View> watched = Collections.newSetFromMap(new WeakHashMap<>());
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Set<View> pending = Collections.newSetFromMap(new WeakHashMap<>());

    private StoryTrayHook() {}

    public static void install(ClassLoader cl) {
        try {
            Class<?> spinner = cl.loadClass(SPINNER);
            int hooked = 0;
            Method applyMethod = null;
            int applyMatches = 0;
            int applyArg = -1;
            for (Method m : ps.reso.instaeclipse.utils.core.SafeReflect.methods(spinner)) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getReturnType() == void.class && isTrayApplyShape(p)) {
                    applyMethod = m;
                    applyMatches++;
                    applyArg = intArrayArg(p);
                    continue;
                }
                if (m.getReturnType() != android.graphics.LinearGradient.class) continue;
                int colorsArg = -1;
                for (int i = 0; i < p.length; i++) if (p[i] == int[].class) colorsArg = i;
                if (colorsArg < 0) continue;
                final int arg = colorsArg;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        applyLegacyRingColors(param, arg, "factory");
                    }
                });
                hooked++;
            }
            int applyHooked = 0;
            if (applyMatches == 1 && applyMethod != null) {
                final int arg = applyArg;
                XposedBridge.hookMethod(applyMethod, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        applyLegacyRingColors(param, arg, "apply");
                    }
                });
                applyHooked = 1;
                ModuleLog.line(TAG + "tray ring apply hook=1 (" + applyMethod.getName() + ")");
            } else {
                ModuleLog.line(TAG + "tray ring apply hook=0 inert (candidates=" + applyMatches + ")");
            }
            hooked += applyHooked;
            ModuleLog.line(TAG + "ring gradient hooks=" + hooked);
            if (hooked > 0) FeatureStatusTracker.setHooked("StoryRingColor");
            else ModuleLog.line(TAG + "❌ ring gradient factory not found");
            // NOTE (457 dex xref): the View ring's measured path does not go through the
            // LinearGradient-returning factory above. Its void twin - same parameter shape
            // (float[], float[], float[], int[], int, int), building the gradient itself and
            // storing it - is called from onMeasure and the ring-spec setters on every layout,
            // while the factory is reached only from a rare state setter and one onDraw branch.
            // The twin is matched by that exact shape (exactly one hit, otherwise inert above).
            // The Compose brush factories that build their gradients are hooked in
            // installCompose below; neither the node draw nor the brush factories fired for the
            // home tray on device (0 diag hits across cold starts), which is why this View
            // apply path is the layer that replaces colours there.
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ ring: " + t);
        }
    }

    /** First-hit tray diagnostics, one line per skip reason per process. */
    private static final Set<String> trayDiagSeen = Collections.synchronizedSet(new HashSet<String>());
    private static volatile boolean trayAppliedLogged;
    private static volatile boolean trayRestoreLogged;
    private static volatile boolean trayWasApplied;
    private static volatile int trayAppliedCount;

    private static void logTrayDiag(String reason, String detail) {
        if (trayDiagSeen.add(reason)) {
            ModuleLog.line(TAG + "tray ring diag " + reason + " " + detail);
        }
    }

    /** The measured-path twin shape: (float[], float[], float[], int[], int, int). */
    private static boolean isTrayApplyShape(Class<?>[] p) {
        return p.length == 6
                && p[0] == float[].class && p[1] == float[].class && p[2] == float[].class
                && p[3] == int[].class && p[4] == int.class && p[5] == int.class;
    }

    private static int intArrayArg(Class<?>[] p) {
        for (int i = 0; i < p.length; i++) if (p[i] == int[].class) return i;
        return -1;
    }

    /**
     * Shared colour swap for the View factory and its measured-path twin: replaces the
     * colour array argument with the user's colours spread over its length (the caller's
     * array is never mutated, so clearing the setting restores Instagram's colours on the
     * next call). Close Friends greens and an unset/invalid setting leave the call untouched;
     * every skip logs one first-hit diagnostic.
     */
    private static void applyLegacyRingColors(XC_MethodHook.MethodHookParam param, int arg, String label) {
        int[] custom = parseColors(FeatureFlags.storyRingColor);
        if (custom == null) {
            if (trayWasApplied) {
                trayWasApplied = false;
                if (!trayRestoreLogged) {
                    trayRestoreLogged = true;
                    ModuleLog.line(TAG + "tray ring colours restored count=" + trayAppliedCount);
                }
            }
            return;
        }
        if (arg < 0 || arg >= param.args.length || !(param.args[arg] instanceof int[] colors) || colors.length == 0) {
            logTrayDiag("colors-shape", label + " arg=" + arg + " value=" + shapeOf(arg >= 0 && arg < param.args.length ? param.args[arg] : null));
            return;
        }
        if (isCloseFriends(colors)) {
            logTrayDiag("close-friends", label + " count=" + colors.length);
            return;
        }
        param.args[arg] = spread(custom, colors.length);
        trayWasApplied = true;
        trayAppliedCount = colors.length;
        if (!trayAppliedLogged) {
            trayAppliedLogged = true;
            ModuleLog.line(TAG + "tray ring colours applied via " + label + " count=" + colors.length);
        }
    }

    /**
     * Full install entry: the legacy swap above, then the Compose brush factories, which
     * need a DexKit bridge to be found by shape. {@code Module} calls this overload.
     */
    public static void install(DexKitBridge bridge, ClassLoader cl) {
        install(cl);
        if (bridge != null) installCompose(bridge, cl);
    }

    // ---- ring color on the Compose path ----
    //
    // On 457 the story rings that the legacy View factory never sees are drawn by a Compose
    // node: its draw method passes its brush to a draw lambda, which draws arcs with that
    // brush. The brush builds its shader once per size from its spec's colour list and caches
    // the shader on the brush, so swapping colours only inside the shader factory can miss
    // the tray entirely (the cached shader is reused on every later draw). The node hook
    // below therefore runs on every draw: it rewrites the colour elements of the brush's
    // spec - the spec is the brush field whose class holds exactly two list fields (colours
    // and stops) and two long fields - to the user's colours, keeping each element's low
    // bits, and clears the brush's cached shader/size/holder so the next draw rebuilds the
    // shader from the rewritten spec. Close Friends greens are left alone, and clearing the
    // setting restores the saved original element values.
    //
    // The static Brush factories are still hooked structurally (exactly one static
    // (colors, stops, ...) method per shape) as a second layer for surfaces whose colour
    // elements are immutable boxed values the node layer cannot rewrite in place. Colour
    // elements are boxed Long (packed Compose color, ARGB in the high 32 bits), boxed
    // Integer (ARGB), or a small wrapper value class holding one packed long in an instance
    // field. Factory replacement preserves the colour count and element shape and leaves
    // the stops argument untouched. When a shape is not found exactly once, an element
    // shape is not understood, or the colours are Close Friends greens, the call is left
    // untouched: these paths stay inert and the legacy swap above still runs.

    private static volatile boolean composeFailureLogged;
    private static volatile boolean composeReplacementLogged;
    private static final Set<String> factoryDiagSeen = Collections.synchronizedSet(new HashSet<String>());
    private static volatile String cachedRingValue;
    private static volatile int[] cachedRingColors;

    private static void installCompose(DexKitBridge bridge, ClassLoader cl) {
        try {
            int attached = 0;
            StringBuilder found = new StringBuilder();
            attached += hookComposeFactory(bridge, cl,
                    new String[]{"java.util.List", "java.util.List", "int", "long", "long"},
                    android.graphics.LinearGradient.class, "linear", found);
            attached += hookComposeFactory(bridge, cl,
                    new String[]{"java.util.List", "java.util.List", "long"},
                    android.graphics.SweepGradient.class, "sweep", found);
            if (attached > 0) {
                FeatureStatusTracker.setHooked("StoryRingColor");
                ModuleLog.line(TAG + "compose ring brush hooks=" + attached + " (" + found + ")");
            } else {
                ModuleLog.line(TAG + "compose ring brush factory not found, Compose rings unchanged");
            }
            installComposeNode(cl);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "compose ring: " + t);
        }
    }

    /** Hooks the one static (colors, stops, ...) factory of the given shape; inert unless exactly one matches. */
    private static int hookComposeFactory(DexKitBridge bridge, ClassLoader cl, String[] paramTypes,
                                          Class<?> returnType, String label, StringBuilder found) {
        Method candidate = null;
        int matches = 0;
        for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .paramTypes(paramTypes).returnType(returnType.getName())))) {
            try {
                Method m = md.getMethodInstance(cl);
                if (!Modifier.isStatic(m.getModifiers())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != paramTypes.length || m.getReturnType() != returnType) continue;
                candidate = m;
                matches++;
            } catch (Throwable ignored) {
            }
        }
        if (matches != 1 || candidate == null) return 0;
        XposedBridge.hookMethod(candidate, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                try {
                    applyComposeColors(param, label);
                } catch (Throwable t) {
                    if (!composeFailureLogged) {
                        composeFailureLogged = true;
                        ModuleLog.line(TAG + "compose ring brush skipped: " + t);
                    }
                }
            }
        });
        if (found.length() > 0) found.append(", ");
        found.append(candidate.getDeclaringClass().getSimpleName()).append('.')
                .append(candidate.getName()).append(' ').append(label);
        return 1;
    }

    /**
     * Swaps the colour list of a brush factory call for the user's colours, rebuilt in the
     * same element shape and count Instagram passed in, using the same spread mapping as
     * the legacy swap (custom colours spread over every original colour position). The
     * stops argument is passed through untouched. Calls with no custom colours, an unknown
     * colour-element shape, or Close Friends greens are left as they were.
     */
    private static void applyComposeColors(XC_MethodHook.MethodHookParam param, String label) {
        if (label != null && factoryDiagSeen.add(label)) {
            Object c0 = param.args.length > 0 ? param.args[0] : null;
            Object c1 = param.args.length > 1 ? param.args[1] : null;
            ModuleLog.line(TAG + "compose ring brush factory call " + label
                    + " colors=" + shapeOf(c0) + " stops=" + shapeOf(c1));
        }
        // Every Compose gradient in the app is built here (chat theme headers too), so only
        // calls made while a story ring node draws are recoloured.
        if (!inRingDraw()) return;
        int[] custom = customColors();
        if (custom == null || param.args.length < 2) return;
        if (!(param.args[0] instanceof List<?> colors) || colors.isEmpty()) return;
        // Stops sanity only: a present stops argument must be a non-empty list. Its values
        // and size are not compared - the factory identity already identifies the call, and
        // the replacement preserves the colour count/shape, so the stops stay as passed.
        if (param.args[1] != null
                && !(param.args[1] instanceof List<?> stops && !stops.isEmpty())) return;
        int[] original = toArgbColors(colors);
        if (original == null || isCloseFriends(original)) return;
        List<Object> replaced = recoloredElements(colors.get(0), spread(custom, colors.size()));
        if (replaced == null) return;
        param.args[0] = replaced;
        if (!composeReplacementLogged) {
            composeReplacementLogged = true;
            ModuleLog.line(TAG + "compose ring brush colours replaced count=" + replaced.size());
        }
    }

    /** ARGB per element, or null when an element is not a boxed/wrapped packed color understood here. */
    private static int[] toArgbColors(List<?> colors) {
        int[] out = new int[colors.size()];
        for (int i = 0; i < colors.size(); i++) {
            Integer argb = toArgbColor(colors.get(i));
            if (argb == null) return null;
            out[i] = argb;
        }
        return out;
    }

    private static Integer toArgbColor(Object element) {
        if (element instanceof Integer n) return n;
        Long packed = packedColor(element);
        // Packed Compose colors carry ARGB in the high 32 bits; the low half is a colour
        // space tag, which the hue checks here do not need, so it is not compared.
        if (packed == null) return null;
        return (int) (packed >>> 32);
    }

    /** The packed long of a Long element or a wrapper's instance long field, or null for other shapes. */
    private static Long packedColor(Object element) {
        if (element instanceof Long n) return n;
        if (element == null || element instanceof Number) return null;
        for (Field f : SafeReflect.fields(element.getClass())) {
            // Instance fields only: a wrapper class also declares static long constants,
            // and reading one of those would return the constant instead of this element.
            if (f.getType() != long.class || Modifier.isStatic(f.getModifiers())) continue;
            try {
                f.setAccessible(true);
                return f.getLong(element);
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    /** The user's shades boxed/wrapped exactly like the sample element, or null when that shape cannot be rebuilt. */
    private static List<Object> recoloredElements(Object sample, int[] shades) {
        List<Object> out = new ArrayList<>(shades.length);
        if (sample instanceof Integer) {
            for (int argb : shades) out.add(argb);
            return out;
        }
        if (sample instanceof Long) {
            for (int argb : shades) out.add(((long) argb) << 32);
            return out;
        }
        if (sample == null || sample instanceof Number) return null;
        try {
            Constructor<?> ctor = sample.getClass().getDeclaredConstructor(long.class);
            ctor.setAccessible(true);
            for (int argb : shades) out.add(ctor.newInstance(((long) argb) << 32));
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    // ---- ring color on the Compose node (primary layer) ----
    //
    // Dex evidence on the current build: the ring node class is the one named in NODE_CLASS
    // (its descriptor appears in the app's dex string pools). Its draw method is its only
    // non-static void method with one parameter; it reads the node's brush field - the one
    // field whose type declares a Shader field - and passes that brush to the draw lambda.
    // The brush's spec field is the one whose type holds exactly two list fields and two
    // long fields; of those lists the colours are the one whose elements parse as packed
    // colours (the stops list holds floating point numbers). Node, brush, spec and colour
    // fields are all resolved by these shapes at install/first use, and every shape counts
    // must be a single hit, otherwise this layer stays inert with one log line.
    //
    // The draw passes the brush to the node's draw lambda, which draws each arc through
    // the brush; on a shader-cache miss the brush base calls its Shader(long) create step,
    // which reads the spec's colour list. That create step is hooked as a second entry to
    // the same rewrite (see installComposeShaderHook), so a shader rebuilt for any reason
    // is built from the rewritten spec. Every skip on either entry logs one first-hit
    // diagnostic (compose ring node diag ...) instead of passing silently.

    private static final String NODE_CLASS = "com.instagram.compose.ui.gradientspinner.GradientSpinnerNode";
    /** Packed "unspecified" size the brush caches use between builds; resetting to it forces a rebuild. */
    private static final long SIZE_UNSPECIFIED = 9205357640488583168L;

    private static volatile boolean nodeFailureLogged;
    private static volatile boolean nodeAppliedLogged;
    private static volatile boolean nodeRestoreLogged;
    private static volatile boolean nodeShapeLogged;
    /** One diagnostic line per skip reason per process, so a device retest shows why the node path was skipped instead of passing silently. */
    private static final Set<String> nodeDiagSeen = Collections.synchronizedSet(new HashSet<String>());
    private static volatile Class<?> nodeBrushClass;
    private static volatile Field nodeBrushField;
    private static volatile Field brushSpecField;
    private static volatile Field specColorsField;
    /** Element instance -> packed value it carried before this hook first rewrote it. */
    private static final Map<Object, Long> nodeOriginals =
            Collections.synchronizedMap(new WeakHashMap<Object, Long>());

    /** Parsed user colours, cached by setting value: the node draw hook runs on every draw. */
    private static int[] customColors() {
        String value = FeatureFlags.storyRingColor;
        int[] cached = cachedRingColors;
        if (value != null && cached != null && value.equals(cachedRingValue)) return cached;
        int[] parsed = parseColors(value);
        cachedRingValue = value;
        cachedRingColors = parsed;
        return parsed;
    }

    private static String shapeOf(Object value) {
        if (value == null) return "null";
        if (value instanceof List<?> list) {
            String elem = list.isEmpty() || list.get(0) == null ? "-"
                    : list.get(0).getClass().getSimpleName();
            return "List" + list.size() + "/" + elem;
        }
        return value.getClass().getSimpleName();
    }

    /** Story ring node draws in progress on this thread; the shared Compose gradient hooks only act inside one. */
    private static final ThreadLocal<int[]> RING_DRAW_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private static boolean inRingDraw() {
        return RING_DRAW_DEPTH.get()[0] > 0;
    }

    private static void installComposeNode(ClassLoader cl) {
        try {
            Class<?> nodeClass = cl.loadClass(NODE_CLASS);
            Method draw = null;
            int drawMatches = 0;
            for (Method m : SafeReflect.methods(nodeClass)) {
                if (Modifier.isStatic(m.getModifiers()) || m.isSynthetic()) continue;
                if (m.getReturnType() != void.class || m.getParameterTypes().length != 1) continue;
                draw = m;
                drawMatches++;
            }
            Field brushField = null;
            int brushMatches = 0;
            for (Field f : SafeReflect.fields(nodeClass)) {
                if (Modifier.isStatic(f.getModifiers()) || !hasShaderField(f.getType())) continue;
                brushField = f;
                brushMatches++;
            }
            Field specField = null;
            if (brushMatches == 1) {
                int specMatches = 0;
                for (Field f : SafeReflect.fields(brushField.getType())) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                    if (!isSpecShape(f.getType())) continue;
                    specField = f;
                    specMatches++;
                }
                if (specMatches != 1) specField = null;
            }
            if (drawMatches != 1 || brushMatches != 1 || specField == null) {
                ModuleLog.line(TAG + "compose ring node draw hook=0 inert (draw=" + drawMatches
                        + ", brush=" + brushMatches + ", spec=" + (specField != null ? 1 : 0) + ")");
                return;
            }
            brushField.setAccessible(true);
            specField.setAccessible(true);
            nodeBrushClass = brushField.getType();
            nodeBrushField = brushField;
            brushSpecField = specField;
            final Method drawMethod = draw;
            XposedBridge.hookMethod(drawMethod, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    int[] depth = RING_DRAW_DEPTH.get();
                    depth[0]++;
                    try {
                        applyNodeColors(param.thisObject);
                    } catch (Throwable t) {
                        logNodeFailure(t);
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    int[] depth = RING_DRAW_DEPTH.get();
                    if (depth[0] > 0) depth[0]--;
                }
            });
            FeatureStatusTracker.setHooked("StoryRingColor");
            ModuleLog.line(TAG + "compose ring node draw hook=1 ("
                    + nodeClass.getSimpleName() + "." + drawMethod.getName() + ")");
            installComposeShaderHook(brushField.getType());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "compose ring node: " + t);
        }
    }

    private static void logNodeFailure(Throwable t) {
        if (!nodeFailureLogged) {
            nodeFailureLogged = true;
            ModuleLog.line(TAG + "compose ring node skipped: " + t);
        }
    }

    /** First-hit diagnostic per skip reason: a device retest must show why the node path was passed over, not stay silent. */
    private static void logNodeDiag(String reason, String detail) {
        if (nodeDiagSeen.add(reason)) {
            ModuleLog.line(TAG + "compose ring node diag " + reason + " " + detail);
        }
    }

    /** Shapes of a spec's list-typed fields, for {@code colors-field} diagnostics. */
    private static String listShapesOf(Object spec) {
        StringBuilder sb = new StringBuilder();
        for (Field f : SafeReflect.fields(spec.getClass())) {
            if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) continue;
            Object value;
            try {
                f.setAccessible(true);
                value = f.get(spec);
            } catch (Throwable t) {
                value = null;
            }
            if (sb.length() > 0) sb.append(',');
            sb.append(f.getName()).append('=').append(shapeOf(value));
        }
        return sb.toString();
    }

    private static boolean hasShaderField(Class<?> type) {
        for (Field f : SafeReflect.fields(type)) {
            if (f.getType() == android.graphics.Shader.class) return true;
        }
        return false;
    }

    /** The brush spec shape: exactly two list fields (colours, stops) and two long fields. */
    private static boolean isSpecShape(Class<?> type) {
        int lists = 0, longs = 0;
        for (Field f : SafeReflect.fields(type)) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (List.class.isAssignableFrom(f.getType())) lists++;
            else if (f.getType() == long.class) longs++;
        }
        return lists == 2 && longs == 2;
    }

    /** A wrapper element's instance long field, or null when the element cannot be rewritten in place. */
    private static Field instanceLongField(Object element) {
        if (element == null || element instanceof Number) return null;
        for (Field f : SafeReflect.fields(element.getClass())) {
            if (f.getType() != long.class || Modifier.isStatic(f.getModifiers())) continue;
            try {
                f.setAccessible(true);
                return f;
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    /** The spec's colour list field: the list field whose elements all parse as packed colours. */
    private static Field resolveSpecColorsField(Object spec) {
        for (Field f : SafeReflect.fields(spec.getClass())) {
            if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) continue;
            Object value;
            try {
                f.setAccessible(true);
                value = f.get(spec);
            } catch (Throwable t) {
                continue;
            }
            if (!(value instanceof List<?> list) || list.isEmpty()) continue;
            boolean parses = true;
            for (Object element : list) {
                if (toArgbColor(element) == null) { parses = false; break; }
            }
            if (parses) {
                specColorsField = f;
                return f;
            }
        }
        return null;
    }

    /**
     * Hooks the brush's shader-create method (the {@code Shader(long)} step the brush base
     * runs on a cache miss, which reads the spec's colour list to build the gradient).
     * This is the layer that actually consumes the spec on every rebuild, so rewriting
     * colours there applies even when a shader was already cached before the draw hook
     * above was installed. Resolved by shape on the brush class hierarchy (nearest
     * declaring class); inert with one log line when no such method exists.
     */
    private static void installComposeShaderHook(Class<?> brushClass) {
        try {
            Method create = null;
            for (Class<?> c = brushClass; c != null && c != Object.class && create == null; c = c.getSuperclass()) {
                for (Method m : SafeReflect.methods(c)) {
                    if (Modifier.isStatic(m.getModifiers()) || m.isSynthetic()) continue;
                    if (m.getReturnType() != android.graphics.Shader.class) continue;
                    Class<?>[] p = m.getParameterTypes();
                    if (p.length != 1 || p[0] != long.class) continue;
                    create = m;
                    break;
                }
            }
            if (create == null) {
                ModuleLog.line(TAG + "compose ring node shader hook=0 inert (no Shader(long) create method on brush hierarchy)");
                return;
            }
            create.setAccessible(true);
            XposedBridge.hookMethod(create, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    try {
                        applyBrushFromShaderHook(param.thisObject);
                    } catch (Throwable t) {
                        logNodeFailure(t);
                    }
                }
            });
            ModuleLog.line(TAG + "compose ring node shader hook=1 ("
                    + create.getDeclaringClass().getSimpleName() + "." + create.getName() + ")");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "compose ring node shader hook: " + t);
        }
    }

    /** Shader-create entry: same spec rewriting as the draw hook, but no cache clearing - the create step itself is about to rebuild and store the shader. */
    private static void applyBrushFromShaderHook(Object brush) {
        // The brush class is Compose's shared linear gradient brush, also used by chat theme
        // headers; only shaders built during a story ring node draw are touched.
        if (!inRingDraw()) return;
        logNodeDiag("shader-entry", "brush=" + (brush == null ? "null" : brush.getClass().getSimpleName()));
        Field specField = brushSpecField;
        Class<?> brushClass = nodeBrushClass;
        if (brush == null || specField == null || brushClass == null) {
            logNodeDiag("shader-unresolved", "brush=" + (brush != null)
                    + " specField=" + (specField != null) + " brushClass=" + (brushClass != null));
            return;
        }
        if (brush.getClass() != brushClass) {
            logNodeDiag("shader-other-brush", "brush=" + brush.getClass().getSimpleName()
                    + " want=" + brushClass.getSimpleName());
            return;
        }
        Object spec;
        try {
            spec = specField.get(brush);
        } catch (Throwable t) {
            specColorsField = null;
            logNodeFailure(t);
            return;
        }
        if (spec == null) {
            logNodeDiag("shader-spec-null", "brush=" + brush.getClass().getSimpleName());
            return;
        }
        applyBrushColors(brush, spec, false);
    }

    /**
     * Runs before every node draw: rewrites the spec's colour elements to the user's
     * colours (keeping each element's low bits) and clears the brush's cached shader, so
     * the draw that follows rebuilds its shader from the rewritten spec. Already-applied
     * specs, Close Friends greens and specs already carrying the user colours are left
     * alone; with no user colours, elements rewritten earlier are restored to their saved
     * originals. Any failure leaves the draw untouched. Every skip on this path logs one
     * first-hit {@code compose ring node diag ...} line so a device retest shows the reason.
     */
    private static void applyNodeColors(Object node) {
        logNodeDiag("avb-entry", "node=" + (node == null ? "null" : node.getClass().getSimpleName()));
        Field brushField = nodeBrushField;
        Field specField = brushSpecField;
        if (node == null || brushField == null || specField == null) {
            logNodeDiag("unresolved", "node=" + (node != null)
                    + " brushField=" + (brushField != null) + " specField=" + (specField != null));
            return;
        }
        Object brush;
        Object spec;
        try {
            brush = brushField.get(node);
        } catch (Throwable t) {
            specColorsField = null;
            logNodeFailure(t);
            return;
        }
        if (brush == null) {
            logNodeDiag("brush-null", "node=" + node.getClass().getSimpleName());
            return;
        }
        try {
            spec = specField.get(brush);
        } catch (Throwable t) {
            specColorsField = null;
            logNodeFailure(t);
            return;
        }
        if (spec == null) {
            logNodeDiag("spec-null", "brush=" + brush.getClass().getSimpleName());
            return;
        }
        logNodeDiag("entry", "brush=" + brush.getClass().getSimpleName()
                + " spec=" + spec.getClass().getSimpleName());
        applyBrushColors(brush, spec, true);
    }

    /**
     * Rewrites one brush spec's colour elements in place (shared by the draw hook, which
     * then clears the brush's shader caches, and the shader-create hook, which must not - 
     * the create step rebuilds the shader itself). Close Friends greens are judged on the
     * saved effective originals, never on already-rewritten values.
     */
    private static void applyBrushColors(Object brush, Object spec, boolean invalidateCaches) {
        Field colorsField = specColorsField;
        if (colorsField == null) {
            colorsField = resolveSpecColorsField(spec);
            if (colorsField == null) {
                logNodeDiag("colors-field", "spec=" + spec.getClass().getSimpleName()
                        + " lists=" + listShapesOf(spec));
                return;
            }
        }
        Object colorsValue;
        try {
            colorsValue = colorsField.get(spec);
        } catch (Throwable t) {
            specColorsField = null;
            logNodeFailure(t);
            return;
        }
        if (!(colorsValue instanceof List<?> colors) || colors.isEmpty()) {
            logNodeDiag("colors-value", "value=" + shapeOf(colorsValue));
            return;
        }
        int[] custom = customColors();
        if (custom == null) {
            logNodeDiag("custom-null", "count=" + colors.size());
            restoreNodeColors(brush, colors, invalidateCaches);
            return;
        }
        nodeRestoreLogged = false;
        int count = colors.size();
        int[] spreadCustom = spread(custom, count);
        Field[] longFields = new Field[count];
        long[] originals = new long[count];
        long[] wanted = new long[count];
        int[] originalArgb = new int[count];
        boolean same = true;
        for (int i = 0; i < count; i++) {
            Object element = colors.get(i);
            Field longField = instanceLongField(element);
            if (longField == null) {
                if (!nodeShapeLogged) {
                    nodeShapeLogged = true;
                    ModuleLog.line(TAG + "compose ring node colours not rewritten elem="
                            + (element == null ? "null" : element.getClass().getSimpleName()));
                }
                return;
            }
            longFields[i] = longField;
            long current;
            try {
                current = longField.getLong(element);
            } catch (Throwable t) {
                logNodeFailure(t);
                return;
            }
            Long saved = nodeOriginals.get(element);
            long original = saved != null ? saved : current;
            originals[i] = original;
            originalArgb[i] = (int) (original >>> 32);
            wanted[i] = (((long) spreadCustom[i]) << 32) | (original & 0xFFFF_FFFFL);
            if (current != wanted[i]) same = false;
        }
        if (isCloseFriends(originalArgb)) {
            logNodeDiag("close-friends", "count=" + count);
            return;
        }
        if (same) {
            logNodeDiag("already-custom", "count=" + count);
            return;
        }
        for (int i = 0; i < count; i++) {
            Object element = colors.get(i);
            if (!nodeOriginals.containsKey(element)) nodeOriginals.put(element, originals[i]);
            try {
                longFields[i].setLong(element, wanted[i]);
            } catch (Throwable t) {
                logNodeFailure(t);
                return;
            }
        }
        if (invalidateCaches) invalidateBrushCaches(brush);
        if (!nodeAppliedLogged) {
            nodeAppliedLogged = true;
            ModuleLog.line(TAG + "compose ring node colours applied count=" + count);
        }
    }

    /** Puts elements rewritten by {@link #applyBrushColors} back to their saved originals. */
    private static void restoreNodeColors(Object brush, List<?> colors, boolean invalidateCaches) {
        boolean restored = false;
        int count = 0;
        for (Object element : colors) {
            Long original = nodeOriginals.remove(element);
            if (original == null) continue;
            Field longField = instanceLongField(element);
            if (longField == null) continue;
            try {
                longField.setLong(element, original);
                restored = true;
                count++;
            } catch (Throwable t) {
                logNodeFailure(t);
            }
        }
        if (restored) {
            if (invalidateCaches) invalidateBrushCaches(brush);
            if (!nodeRestoreLogged) {
                nodeRestoreLogged = true;
                ModuleLog.line(TAG + "compose ring node colours restored count=" + count);
            }
        }
    }

    /**
     * Clears a brush's shader caches (walked over its class hierarchy): cached shaders and
     * shader holders are nulled and cached sizes reset to unspecified, so the next draw
     * rebuilds the shader. The spec and matrix fields are left alone.
     */
    private static void invalidateBrushCaches(Object brush) {
        Class<?> specType = brushSpecField.getType();
        Class<?> type = brush.getClass();
        while (type != null && type != Object.class) {
            for (Field f : SafeReflect.fields(type)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    if (f.getType() == long.class) {
                        f.setLong(brush, SIZE_UNSPECIFIED);
                    } else if (f.getType() == android.graphics.Shader.class) {
                        f.set(brush, null);
                    } else if (f.getType() != specType
                            && f.getType() != android.graphics.Matrix.class
                            && hasShaderField(f.getType())) {
                        f.set(brush, null);
                    }
                } catch (Throwable ignored) {
                }
            }
            type = type.getSuperclass();
        }
    }

    // ---- ring color ----

    /** "#RRGGBB", or 2 to 4 of them for a gradient; null for Instagram's own colors or invalid input. */
    public static int[] parseColors(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        String[] parts = value.split(",");
        if (parts.length > 4) return null;
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (!COLOR_VALUE.matcher(p).matches()) return null;
            out[i] = 0xFF000000 | Integer.parseInt(p.startsWith("#") ? p.substring(1) : p, 16);
        }
        return out;
    }

    /** {@code count} colors running through the custom colors in order. */
    static int[] spread(int[] custom, int count) {
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            if (custom.length == 1 || count == 1) { out[i] = custom[0]; continue; }
            float pos = (float) i / (count - 1) * (custom.length - 1);
            int from = Math.min((int) pos, custom.length - 2);
            out[i] = blend(custom[from], custom[from + 1], pos - from);
        }
        return out;
    }

    private static int blend(int a, int b, float f) {
        int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * f);
        int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * f);
        int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** Per-thread HSV scratch for {@link #isCloseFriends}; the hook may run off the main thread. */
    private static final ThreadLocal<float[]> HSV_SCRATCH = ThreadLocal.withInitial(() -> new float[3]);

    /** Close Friends' ring: every color a clear green. */
    private static boolean isCloseFriends(int[] colors) {
        float[] hsv = HSV_SCRATCH.get();
        for (int c : colors) {
            Color.colorToHSV(c, hsv);
            if (hsv[0] < 80 || hsv[0] > 170 || hsv[1] < 0.3f) return false;
        }
        return true;
    }

    // ---- tray size ----

    /** Containers we have scaled (weak): lets the >=100 restore path skip the decor walk. */
    private static final Set<View> scaledContainers = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Called on every main / modal resume (UIHookManager); keeps the tray sized while it lays out.
     * Cheap when inactive: at scale >= 100 with nothing scaled it returns without touching the
     * hierarchy (a full decor walk on thread screens starved their layout and rendered black).
     */
    public static void watchActivity(Activity a) {
        if (a == null) return;
        try {
            if (FeatureFlags.storyTrayScale >= 100 && scaledContainers.isEmpty()) return;
            if (trayId == 0) {
                @SuppressLint("DiscouragedApi")
                int id = a.getResources().getIdentifier("reels_tray_container", "id", a.getPackageName());
                trayId = id;
            }
            if (trayId == 0) return;
            View decor = a.getWindow() != null ? a.getWindow().getDecorView() : null;
            if (decor == null) return;
            apply(decor);
            if (!watched.add(decor)) return;
            decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                if (FeatureFlags.storyTrayScale >= 100 && scaledContainers.isEmpty()) return;
                if (!pending.add(decor)) return;
                MAIN.postDelayed(() -> {
                    pending.remove(decor);
                    try {
                        apply(decor);
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "⚠️ " + t);
                    }
                }, 150);
            });
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ " + t);
        }
    }

    private static void apply(View decor) {
        // Single-id lookup instead of a full-tree walk on every resume/layout.
        View tray = trayId != 0 ? decor.findViewById(trayId) : null;
        if (tray instanceof ViewGroup g) {
            scale(g, FeatureFlags.storyTrayScale);
            return;
        }
        // Tray id changed / not in this window yet: restore anything we scaled before.
        for (View v : new ArrayList<>(scaledContainers)) {
            if (v instanceof ViewGroup g && g.getRootView() == decor) scale(g, FeatureFlags.storyTrayScale);
        }
    }

    /** Scales the tray's list to {@code percent} of its size; 100 puts Instagram's layout back. */
    private static void scale(ViewGroup container, int percent) {
        if (container.getChildCount() == 0) return;
        View list = container.getChildAt(0);
        Object saved = list.getTag(ORIGINAL_HEIGHT_TAG);
        if (percent >= 100 || percent < 30) {
            if (saved == null) return;
            list.setScaleX(1f);
            list.setScaleY(1f);
            ViewGroup.LayoutParams lp = list.getLayoutParams();
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = (int) saved;
            list.setLayoutParams(lp);
            ViewGroup.LayoutParams clp = container.getLayoutParams();
            clp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            container.setLayoutParams(clp);
            list.setTag(ORIGINAL_HEIGHT_TAG, null);
            scaledContainers.remove(container);
            return;
        }
        int height = saved instanceof Integer h ? h : list.getHeight();
        int width = container.getWidth();
        if (height <= 0 || width <= 0) return;
        float s = percent / 100f;
        int wantWidth = Math.round(width / s), wantHeight = Math.round(height * s);
        ViewGroup.LayoutParams lp = list.getLayoutParams();
        ViewGroup.LayoutParams clp = container.getLayoutParams();
        if (saved != null && list.getScaleX() == s && lp.width == wantWidth && clp.height == wantHeight) return;
        list.setTag(ORIGINAL_HEIGHT_TAG, height);
        list.setPivotX(0f);
        list.setPivotY(0f);
        list.setScaleX(s);
        list.setScaleY(s);
        lp.width = wantWidth;
        lp.height = height;
        list.setLayoutParams(lp);
        clp.height = wantHeight;
        container.setLayoutParams(clp);
        container.setClipChildren(true);
        scaledContainers.add(container);
        FeatureStatusTracker.setHooked("StoryTraySize");
    }
}
