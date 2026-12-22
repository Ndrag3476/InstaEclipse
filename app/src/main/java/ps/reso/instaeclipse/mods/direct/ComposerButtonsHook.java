package ps.reso.instaeclipse.mods.direct;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Takes the camera, gallery, sticker and voice buttons out of the message box, and the call buttons
 * out of a chat's top bar. Both follow Instagram's own models: every message box button says itself
 * whether it is shown, and the top bar is drawn from a list of named actions. A running call keeps
 * its button, so it can still be joined.
 */
public final class ComposerButtonsHook {
    private static final String TAG = "(InstaEclipse | ChatButtons): ";
    private static final String CACHE_BUTTONS = "ChatButtons_composer_v1", CACHE_HEADER = "ChatButtons_header_v1";
    /** A message box button's visibility check takes the chat's state and at least this many switches. */
    private static final int MIN_SWITCHES = 3;

    /** Whether the message box button Instagram calls {@code name} is switched off. */
    static boolean hidesButton(String name) {
        if (name == null) return false;
        return switch (name) {
            case "CAMERA" -> FeatureCatalog.on("composer_hide_camera");
            case "GALLERY" -> FeatureCatalog.on("composer_hide_gallery");
            case "STICKER", "STICKER_SEARCH", "GIF" -> FeatureCatalog.on("composer_hide_sticker");
            case "VOICE_MESSAGE" -> FeatureCatalog.on("composer_hide_voice");
            default -> false;
        };
    }

    /** Whether {@code name} is a button that starts a call (not one that joins a running call). */
    static boolean startsCall(String name) {
        return name != null && (name.equals("AUDIO_CALL") || name.equals("VIDEO_CALL") || name.equals("COLLAPSED_CALL")
                || name.startsWith("COMBINED_CALL") || name.equals("WHATSAPP_VIDEO_CALL") || name.equals("WHATSAPP_AUDIO_CALL"));
    }

    public void install(DexKitBridge bridge, ClassLoader cl) {
        try { composer(bridge, cl); } catch (Throwable t) {
            FeatureStatusTracker.setMissing("ComposerButtons");
            ModuleLog.line(TAG + "message box: " + t);
        }
        try { header(bridge, cl); } catch (Throwable t) {
            FeatureStatusTracker.setMissing("ChatCallButtons");
            ModuleLog.line(TAG + "top bar: " + t);
        }
    }

    private static Class<?> enumWith(DexKitBridge bridge, ClassLoader cl, String... names) throws Exception {
        for (ClassData found : DexKitQueryCache.findClass(bridge, FindClass.create().matcher(
                ClassMatcher.create().superClass("java.lang.Enum").usingStrings(names)))) return found.getInstance(cl);
        return null;
    }

    private static Field fieldOf(Class<?> owner, Class<?> type) {
        for (Field f : owner.getDeclaredFields())
            if (f.getType() == type && !Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); return f; }
        return null;
    }

    private static Field enumField(Class<?> owner) {
        for (Field f : owner.getDeclaredFields())
            if (f.getType().isEnum() && !Modifier.isStatic(f.getModifiers()) && hasConstant(f.getType(), "STICKER_SEARCH")) {
                f.setAccessible(true);
                return f;
            }
        return null;
    }

    private static boolean hasConstant(Class<?> type, String name) {
        for (Object o : type.getEnumConstants()) if (((Enum<?>) o).name().equals(name)) return true;
        return false;
    }

    private static void composer(DexKitBridge bridge, ClassLoader cl) throws Exception {
        List<Method> checks = DexKitCache.isCacheValid() ? DexKitCache.loadMethods(CACHE_BUTTONS, cl) : null;
        if (checks == null || checks.isEmpty()) {
            checks = new ArrayList<>();
            Class<?> kind = enumWith(bridge, cl, "STICKER_SEARCH", "VOICE_MESSAGE", "META_AI_DISCOVERY");
            if (kind != null) for (ClassData data : DexKitQueryCache.findClass(bridge, FindClass.create()
                    .matcher(ClassMatcher.create().addFieldForType(kind.getName())))) {
                Class<?> button = data.getInstance(cl);
                if (!Modifier.isAbstract(button.getModifiers()) || fieldOf(button, kind) == null) continue;
                for (Method m : button.getDeclaredMethods()) if (isVisibilityCheck(m)) checks.add(m);
            }
            DexKitCache.saveMethods(CACHE_BUTTONS, checks);
        }
        if (checks.isEmpty()) {
            FeatureStatusTracker.setMissing("ComposerButtons");
            ModuleLog.line(TAG + "❌ message box buttons not found");
            return;
        }
        for (Method m : checks) {
            Field kind = enumField(m.getDeclaringClass());
            if (kind == null) continue;
            // The method that takes the text first also shows or hides the view, so it has to run
            Class<?>[] types = m.getParameterTypes();
            final int shows = types[0] == String.class && types[1] == boolean.class ? 1 : -1;
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    JitGuard.tick(p.method);
                    if (!(kind.get(p.thisObject) instanceof Enum<?> e) || !hidesButton(e.name())) return;
                    if (shows < 0) p.setResult(false);
                    else p.args[shows] = false;
                }
            });
        }
        FeatureStatusTracker.setHooked("ComposerButtons");
        ModuleLog.line(TAG + "✅ message box buttons: " + checks.size());
    }

    private static boolean isVisibilityCheck(Method m) {
        if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != boolean.class) return false;
        int switches = 0;
        for (Class<?> p : m.getParameterTypes()) if (p == boolean.class) switches++;
        return switches >= MIN_SWITCHES;
    }

    private static void header(DexKitBridge bridge, ClassLoader cl) throws Exception {
        Class<?> state = null, action = null;
        String cached = DexKitCache.isCacheValid() ? DexKitCache.loadString(CACHE_HEADER) : null;
        if (cached != null && cached.contains(" ")) {
            state = Class.forName(cached.split(" ")[0], false, cl);
            action = Class.forName(cached.split(" ")[1], false, cl);
        } else {
            Class<?> kind = enumWith(bridge, cl, "COMBINED_CALL_V1", "COLLAPSED_CALL");
            Set<Class<?>> actions = new LinkedHashSet<>(), states = new LinkedHashSet<>();
            if (kind != null) for (ClassData data : DexKitQueryCache.findClass(bridge, FindClass.create()
                    .matcher(ClassMatcher.create().addFieldForType(kind.getName())))) {
                Class<?> c = data.getInstance(cl);
                if (!c.isEnum() && takes(c, kind)) actions.add(c);
            }
            for (Class<?> a : actions) for (ClassData data : DexKitQueryCache.findClass(bridge, FindClass.create()
                    .matcher(ClassMatcher.create().addFieldForType(a.getName())))) {
                Class<?> c = data.getInstance(cl);
                if (takes(c, a) && takes(c, List.class)) { states.add(c); action = a; }
            }
            if (states.size() != 1) {
                FeatureStatusTracker.setMissing("ChatCallButtons");
                ModuleLog.line(TAG + "❌ top bar model: " + states.size() + " candidates");
                return;
            }
            state = states.iterator().next();
            DexKitCache.saveString(CACHE_HEADER, state.getName() + " " + action.getName());
        }
        final Class<?> item = action;
        Field kind = null;
        for (Field f : item.getDeclaredFields())
            if (f.getType().isEnum() && hasConstant(f.getType(), "COLLAPSED_CALL")) { f.setAccessible(true); kind = f; }
        if (kind == null) { FeatureStatusTracker.setMissing("ChatCallButtons"); return; }
        final Field name = kind;
        XposedBridge.hookAllConstructors(state, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                JitGuard.tick(p.method);
                if (!FeatureCatalog.on("chat_hide_calls")) return;
                for (int i = 0; i < p.args.length; i++) if (p.args[i] instanceof List<?> list && !list.isEmpty()) {
                    List<Object> kept = new ArrayList<>(list.size());
                    for (Object o : list)
                        if (!item.isInstance(o) || !(name.get(o) instanceof Enum<?> e) || !startsCall(e.name())) kept.add(o);
                    if (kept.size() != list.size()) p.args[i] = kept;
                }
            }
        });
        FeatureStatusTracker.setHooked("ChatCallButtons");
        ModuleLog.line(TAG + "✅ top bar call buttons");
    }

    private static boolean takes(Class<?> c, Class<?> parameter) {
        for (Constructor<?> k : c.getDeclaredConstructors())
            for (Class<?> p : k.getParameterTypes()) if (p == parameter) return true;
        return false;
    }
}
