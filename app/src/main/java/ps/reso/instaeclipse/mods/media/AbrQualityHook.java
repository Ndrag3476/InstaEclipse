package ps.reso.instaeclipse.mods.media;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.result.ClassData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Force Reels quality at the player level. On IG 458+ playback no longer reads the media's
 * video_versions list (the DASH manifest feeds the player directly), so trimming that list does
 * nothing. The player's ABR evaluator ("StitchAbrEvaluator") has its own fixed-track slot: a
 * String field holding a format id. When it is set and matches one of the offered formats, the
 * evaluator plays that track instead of adapting. Instagram's internal quality picker uses it.
 *
 * Every Format is matched through its Media3 toString ("Format(id, label, ..., [w, h, ...]")
 * so no obfuscated field names are needed.
 */
final class AbrQualityHook {

    private static final String TAG = "(InstaEclipse | ForceReelQuality)";
    private static final String MARKER = "Didn't find a video bitrate for this audio selection";
    private static final String CACHE_KEY = "ForceReelQuality_AbrEvaluator";

    /** Evaluators whose fixed track we set, so "Auto" can hand control back to Instagram. */
    private static final Map<Object, Boolean> OURS = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile int loggedFor;

    private AbrQualityHook() { }

    static boolean install(DexKitBridge bridge, ClassLoader cl) {
        try {
            Class<?> evaluator = resolve(bridge, cl);
            if (evaluator == null) {
                ModuleLog.line(TAG + ": ⚠️ ABR evaluator not found");
                return false;
            }
            Field fixed = null;
            Class<?> format = null;
            for (Field f : evaluator.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType() == String.class) {
                    if (fixed != null) { fixed = null; break; } // ambiguous: bail out
                    fixed = f;
                } else if (f.getType().isArray() && !f.getType().getComponentType().isPrimitive()) {
                    format = f.getType().getComponentType();
                }
            }
            if (fixed == null || format == null) {
                ModuleLog.line(TAG + ": ⚠️ ABR evaluator layout changed: " + evaluator.getName());
                return false;
            }
            fixed.setAccessible(true);
            final Field slot = fixed;
            int hooked = 0;
            for (Method m : evaluator.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.isBridge()) continue;
                Class<?>[] p = m.getParameterTypes();
                int arrayIdx = -1;
                boolean hasFloat = false;
                for (int i = 0; i < p.length; i++) {
                    if (arrayIdx < 0 && p[i].isArray() && p[i].getComponentType() == format) arrayIdx = i;
                    if (p[i] == float.class) hasFloat = true;
                }
                if (arrayIdx < 0 || !hasFloat) continue;
                final int idx = arrayIdx;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        apply(param.thisObject, slot, param.args[idx]);
                    }
                });
                hooked++;
            }
            if (hooked == 0) {
                ModuleLog.line(TAG + ": ⚠️ no ABR evaluate method on " + evaluator.getName());
                return false;
            }
            DexKitCache.saveString(CACHE_KEY, evaluator.getName());
            FeatureStatusTracker.setHooked("ForceReelQuality");
            ModuleLog.line(TAG + ": ✅ ABR evaluator " + evaluator.getName() + " x" + hooked);
            return true;
        } catch (Throwable t) {
            ModuleLog.line(TAG + ": ❌ ABR install – " + t);
            return false;
        }
    }

    private static Class<?> resolve(DexKitBridge bridge, ClassLoader cl) {
        if (DexKitCache.isCacheValid()) {
            String cached = DexKitCache.loadString(CACHE_KEY);
            if (cached != null && !cached.isEmpty() && !"missing".equals(cached)) {
                try { return Class.forName(cached, false, cl); } catch (Throwable ignored) { }
            }
        }
        if (bridge == null) return null;
        List<ClassData> found = DexKitQueryCache.findClass(bridge, FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(MARKER)));
        for (ClassData cd : found) {
            try { return cd.getInstance(cl); } catch (Throwable ignored) { }
        }
        return null;
    }

    private static void apply(Object evaluator, Field slot, Object formats) {
        try {
            int desired = ForceReelQualityHook.target();
            if (desired == 0) {
                if (OURS.remove(evaluator) != null) slot.set(evaluator, null);
                return;
            }
            if (!(formats instanceof Object[] list) || list.length < 2) return;
            String id = pick(list, desired);
            if (id == null) return;
            slot.set(evaluator, id);
            OURS.put(evaluator, Boolean.TRUE);
            if (loggedFor != desired) {
                loggedFor = desired;
                StringBuilder sides = new StringBuilder();
                int[] wh = new int[2];
                for (Object f : list) {
                    if (parse(String.valueOf(f), wh) != null) sides.append(' ').append(wh[0]).append('x').append(wh[1]);
                }
                ModuleLog.line(TAG + ": playing fixed track " + id + " (wanted " + desired + ", offered" + sides + ")");
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + ": ❌ ABR apply – " + t);
        }
    }

    /**
     * The format whose short side is the largest at or under {@code desired}; when every
     * format is bigger, the smallest one. {@code Integer.MAX_VALUE} means the best one and
     * {@link ForceReelQualityHook#LOWEST} the smallest one (data saver).
     */
    static String pick(Object[] formats, int desired) {
        String under = null, over = null;
        int underSide = -1, overSide = Integer.MAX_VALUE;
        for (Object f : formats) {
            if (f == null) continue;
            int[] wh = new int[2];
            String id = parse(String.valueOf(f), wh);
            if (id == null) continue;
            int side = Math.min(wh[0], wh[1]);
            if (side <= 0) continue;
            if (side <= desired) {
                if (side > underSide) { underSide = side; under = id; }
            } else if (side < overSide) {
                overSide = side; over = id;
            }
        }
        return under != null ? under : over;
    }

    /** Reads id, width and height from Media3's "Format(id, label, ..., [w, h, fps, color], ...)". */
    static String parse(String s, int[] wh) {
        if (s == null || !s.startsWith("Format(")) return null;
        int comma = s.indexOf(", ", 7);
        if (comma <= 7) return null;
        String id = s.substring(7, comma);
        int open = s.indexOf(", [", comma);
        if (open < 0) return null;
        int close = s.indexOf(']', open);
        if (close < 0) return null;
        String[] parts = s.substring(open + 3, close).split(", ");
        if (parts.length < 2) return null;
        try {
            wh[0] = Integer.parseInt(parts[0].trim());
            wh[1] = Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return id;
    }
}
