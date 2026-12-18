package ps.reso.instaeclipse.utils.core;

import androidx.annotation.Nullable;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Version-tolerant access to Instagram's generated model classes (Media, User, ...).
 *
 * <p>Two things changed in Instagram 458:
 * <ol>
 *   <li>{@code com.instagram.user.model.User} and {@code com.instagram.feed.media.Media} were
 *       renamed by the obfuscator. They still report {@code getTypeName()} values
 *       {@code "XDTUserDict"} / {@code "XDTMediaDict"}, so we find them by those strings and keep
 *       {@link #userClassName()} / {@link #mediaClassName()} pointing at the right classes.</li>
 *   <li>The typed per-field getters ({@code Media.A3t() -> has_liked}, ...) were deleted. Every
 *       model still has one generic accessor {@code Object x(int)} that switches on the JSON field
 *       name's {@link String#hashCode()} ({@code "has_liked".hashCode() == 63659464}). It exists in
 *       457 too ({@code C5s}), so {@link #read(Object, String)} works on both.</li>
 * </ol>
 *
 * <p>Hooks keep their existing typed-getter lookups first and fall back to this class, so older
 * Instagram builds behave exactly as before.
 */
public final class IgModels {

    private IgModels() {}

    public static final String LEGACY_USER = "com.instagram.user.model.User";
    public static final String LEGACY_MEDIA = "com.instagram.feed.media.Media";
    public static final String LEGACY_USER_CACHE = "com.instagram.user.model.UserCache";
    public static final String USER_TYPE_NAME = "XDTUserDict";
    public static final String MEDIA_TYPE_NAME = "XDTMediaDict";
    private static final String USER_CACHE_EMPTY_KEY = "UserCache getOrPut called with empty String";

    private static final String CACHE_KEY_USER = "IgModels.userClass";
    private static final String CACHE_KEY_MEDIA = "IgModels.mediaClass";
    private static final String CACHE_KEY_USER_CACHE = "IgModels.userCacheClass";

    private static volatile String userClass;
    private static volatile String mediaClass;
    private static volatile String userCacheClass;
    private static volatile boolean resolved;
    private static volatile boolean userCacheResolved;
    private static final Map<Class<?>, Object> ACCESSORS = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();

    /** Resolved User model class name; the legacy name until {@link #ensure} found something else. */
    public static String userClassName() {
        String u = userClass;
        return u != null ? u : LEGACY_USER;
    }

    /** Resolved Media model class name; the legacy name until {@link #ensure} found something else. */
    public static String mediaClassName() {
        String m = mediaClass;
        return m != null ? m : LEGACY_MEDIA;
    }

    /** Resolved UserCache class name; the legacy name until {@link #ensureUserCache} found something else. */
    public static String userCacheClassName() {
        String u = userCacheClass;
        return u != null ? u : LEGACY_USER_CACHE;
    }

    /** True when {@code o} is an instance of the User model (legacy or renamed). */
    public static boolean isUser(@Nullable Object o) {
        return o != null && o.getClass().getName().equals(userClassName());
    }

    /** True when {@code className} names the User model (legacy or renamed). */
    public static boolean isUserClass(@Nullable String className) {
        return className != null && (className.equals(userClassName()) || className.equals(LEGACY_USER));
    }

    /** Loads the User model class, or null. */
    @Nullable
    public static Class<?> userClass(ClassLoader cl) {
        try {
            return Class.forName(userClassName(), false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    /** True when {@code o} is an instance of the Media model (legacy or renamed). */
    public static boolean isMedia(@Nullable Object o) {
        return o != null && o.getClass().getName().equals(mediaClassName());
    }

    /** True when {@code className} names the Media model (legacy or renamed). */
    public static boolean isMediaClass(@Nullable String className) {
        return className != null && (className.equals(mediaClassName()) || className.equals(LEGACY_MEDIA));
    }

    /** Loads the Media model class (resolved name), or null. */
    @Nullable
    public static Class<?> mediaClass(ClassLoader cl) {
        try {
            return Class.forName(mediaClassName(), false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Loads the UserCache class (resolved name), or null. */
    @Nullable
    public static Class<?> userCacheClass(ClassLoader cl) {
        try {
            return Class.forName(userCacheClassName(), false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Resolves the renamed classes once. Cheap after the first call; safe from any hook's install.
     */
    public static void ensure(@Nullable DexKitBridge bridge, ClassLoader cl) {
        if (resolved) return;
        synchronized (IgModels.class) {
            if (resolved) return;
            if (userClass == null && loads(LEGACY_USER, cl)) userClass = LEGACY_USER;
            if (mediaClass == null && loads(LEGACY_MEDIA, cl)) mediaClass = LEGACY_MEDIA;
            if (userClass != null && mediaClass != null) {
                resolved = true;
                return;
            }
            if (DexKitCache.isCacheValid()) {
                if (userClass == null) {
                    String cached = DexKitCache.loadString(CACHE_KEY_USER);
                    if (cached != null && loads(cached, cl)) userClass = cached;
                }
                if (mediaClass == null) {
                    String cached = DexKitCache.loadString(CACHE_KEY_MEDIA);
                    if (cached != null && loads(cached, cl)) mediaClass = cached;
                }
                if (userClass != null && mediaClass != null) {
                    resolved = true;
                    return;
                }
            }
            if (bridge == null) return;
            if (userClass == null) {
                String found = findByTypeName(bridge, cl, USER_TYPE_NAME);
                if (found != null) {
                    userClass = found;
                    DexKitCache.saveString(CACHE_KEY_USER, found);
                    ModuleLog.line("(InstaEclipse | Models) ✅ User model = " + found);
                } else {
                    ModuleLog.line("(InstaEclipse | Models) ❌ User model not found (XDTUserDict)");
                }
            }
            if (mediaClass == null) {
                String found = findByTypeName(bridge, cl, MEDIA_TYPE_NAME);
                if (found != null) {
                    mediaClass = found;
                    DexKitCache.saveString(CACHE_KEY_MEDIA, found);
                    ModuleLog.line("(InstaEclipse | Models) ✅ Media model = " + found);
                } else {
                    ModuleLog.line("(InstaEclipse | Models) ❌ Media model not found (XDTMediaDict)");
                }
            }
            resolved = true;
        }
    }

    /**
     * Resolves the UserCache class once. Legacy name while it loads; on builds where it was
     * obfuscated away, the class is the one whose code carries the getOrPut empty-key string.
     * Cheap after the first call; safe from any hook's install.
     */
    public static void ensureUserCache(@Nullable DexKitBridge bridge, ClassLoader cl) {
        if (userCacheResolved) return;
        synchronized (IgModels.class) {
            if (userCacheResolved) return;
            if (userCacheClass == null && loads(LEGACY_USER_CACHE, cl)) {
                userCacheClass = LEGACY_USER_CACHE;
                userCacheResolved = true;
                return;
            }
            if (DexKitCache.isCacheValid()) {
                String cached = DexKitCache.loadString(CACHE_KEY_USER_CACHE);
                if (cached != null && loads(cached, cl)) {
                    userCacheClass = cached;
                    userCacheResolved = true;
                    return;
                }
            }
            if (bridge == null) return;
            String found = null;
            try {
                List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .usingStrings(USER_CACHE_EMPTY_KEY)));
                for (MethodData md : hits) {
                    if (!md.isMethod()) continue;
                    String cls = md.getClassName();
                    if (loads(cls, cl)) { found = cls; break; }
                }
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | Models) ⚠️ UserCache lookup: " + t.getMessage());
            }
            if (found != null) {
                userCacheClass = found;
                DexKitCache.saveString(CACHE_KEY_USER_CACHE, found);
                ModuleLog.line("(InstaEclipse | Models) ✅ UserCache = " + found);
            } else {
                ModuleLog.line("(InstaEclipse | Models) ❌ UserCache not found");
            }
            userCacheResolved = true;
        }
    }

    /**
     * The concrete model class whose {@code getTypeName()} returns {@code typeName} and which has the
     * generic {@code Object x(int)} field accessor.
     */
    @Nullable
    static String findByTypeName(DexKitBridge bridge, ClassLoader cl, String typeName) {
        try {
            List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .name("getTypeName")
                    .paramCount(0)
                    .returnType("java.lang.String")
                    .usingEqStrings(java.util.List.of(typeName))));
            // 458 has two XDTUserDict classes: the User model (X.02gr, ~570 methods) and the
            // small backing dict it wraps (X.02fp, ~50). Screens hold the model, so take the
            // biggest candidate rather than whichever DexKit happens to list first.
            String best = null;
            int bestMethods = -1;
            for (MethodData md : hits) {
                String cls = md.getClassName();
                try {
                    Class<?> c = Class.forName(cls, false, cl);
                    if (Modifier.isAbstract(c.getModifiers()) || c.isInterface()) continue;
                    if (accessor(c) == null) continue;
                    int n = c.getDeclaredMethods().length;
                    if (n > bestMethods) {
                        best = cls;
                        bestMethods = n;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (best != null) return best;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Models) ⚠️ findByTypeName " + typeName + ": " + t.getMessage());
        }
        return null;
    }

    private static boolean loads(String cls, ClassLoader cl) {
        try {
            Class.forName(cls, false, cl);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * The generic field accessor on {@code c} (or a superclass): a public, non-static, non-synthetic
     * {@code Object name(int)} method. Null when the class has none or more than one candidate.
     */
    @Nullable
    public static Method accessor(Class<?> c) {
        Object v = ACCESSORS.get(c);
        if (v == null) {
            v = findAccessor(c);
            ACCESSORS.put(c, v == null ? NONE : v);
        }
        return v == NONE ? null : (Method) v;
    }

    @Nullable
    private static Method findAccessor(Class<?> c) {
        Method plain = findAccessor(c, false);
        if (plain != null) return plain;
        // Pando trees (ImmutablePando*, *Impl) declare the same accessor with ACC_SYNTHETIC on 458.
        // A List.get(int) bridge has the same shape, so collections never qualify.
        if (java.util.Collection.class.isAssignableFrom(c) || java.util.Map.class.isAssignableFrom(c)) return null;
        return findAccessor(c, true);
    }

    @Nullable
    private static Method findAccessor(Class<?> c, boolean synthetic) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            Method pick = null;
            int n = 0;
            for (Method m : k.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isStatic(mod) || m.isBridge() || m.isSynthetic() != synthetic) continue;
                if (m.getReturnType() != Object.class) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 1 || p[0] != int.class) continue;
                pick = m;
                n++;
            }
            if (n == 1) {
                pick.setAccessible(true);
                return pick;
            }
            if (n > 1) return null;
        }
        return null;
    }

    /** JSON field value by name, or null when the model has no accessor or the field is unset. */
    @Nullable
    public static Object read(@Nullable Object model, String field) {
        if (model == null) return null;
        Method m = accessor(model.getClass());
        if (m == null) return null;
        try {
            return m.invoke(model, field.hashCode());
        } catch (Throwable t) {
            return null;
        }
    }

    /** True when the model exposes the generic accessor ({@link #read} can work on it). */
    public static boolean readable(@Nullable Object model) {
        return model != null && accessor(model.getClass()) != null;
    }

    @Nullable
    public static Boolean readBoolean(@Nullable Object model, String field) {
        Object v = read(model, field);
        return v instanceof Boolean ? (Boolean) v : null;
    }

    @Nullable
    public static String readString(@Nullable Object model, String field) {
        Object v = read(model, field);
        if (v instanceof String) return (String) v;
        if (v instanceof Enum) return v.toString();
        return null;
    }

    @Nullable
    public static List<?> readList(@Nullable Object model, String field) {
        Object v = read(model, field);
        return v instanceof List ? (List<?>) v : null;
    }

    /** Test hook. */
    static void resetForTest() {
        userClass = null;
        mediaClass = null;
        userCacheClass = null;
        resolved = false;
        userCacheResolved = false;
        ACCESSORS.clear();
    }
}
