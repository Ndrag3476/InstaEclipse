package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.UsingFieldData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashSet;
import java.util.Set;

import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Recognizes messages that disappear by themselves (vanish mode, timed messages), the way Instagram's own
 * two clean-up methods of a chat do: one removes messages with a boolean field set, the other asks a
 * boolean method of the message first.
 */
final class DisappearingMark {
    private static final String EXPIRY = "Unexpected null timestamp for disappearing message, removed message";
    private static final String KEY = "KeepUnsent_disappearing";

    private final Field vanish;
    private final Method timed;

    DisappearingMark(Field vanish, Method timed) {
        this.vanish = vanish; this.timed = timed;
        vanish.setAccessible(true); timed.setAccessible(true);
    }

    /** True when in doubt: a message is only called unsent when it is known not to disappear by itself. */
    boolean test(Object message) {
        try { return vanish.getBoolean(message) || Boolean.TRUE.equals(timed.invoke(message)); }
        catch (Throwable unreadable) { return true; }
    }

    static DisappearingMark resolve(DexKitBridge bridge, ClassLoader loader, Class<?> entry, Class<?> message) {
        try {
            if (DexKitCache.isCacheValid()) {
                String saved = DexKitCache.loadString(KEY + "Field");
                Field field = saved == null ? null : DexKitCache.decodeField(saved, loader);
                Method method = DexKitCache.loadMethod(KEY + "Method", loader);
                if (field != null && method != null) return new DisappearingMark(field, method);
            }
            Set<Field> fields = new LinkedHashSet<>();
            for (MethodData purge : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(entry.getName()).paramCount(0).returnType("boolean").addInvoke("Ljava/util/Iterator;->remove()V"))))
                for (UsingFieldData used : purge.getUsingFields()) {
                    Field f = used.getField().getFieldInstance(loader);
                    if (f.getType() == boolean.class && !Modifier.isStatic(f.getModifiers())
                            && f.getDeclaringClass().isAssignableFrom(message)) fields.add(f);
                }
            Set<Method> methods = new LinkedHashSet<>();
            for (MethodData expiry : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(entry.getName()).usingStrings(EXPIRY).paramTypes("boolean").returnType("boolean"))))
                for (MethodData called : expiry.getInvokes()) {
                    if (called.getName().startsWith("<")) continue;
                    Method m = called.getMethodInstance(loader);
                    if (m.getReturnType() == boolean.class && m.getParameterCount() == 0 && !Modifier.isStatic(m.getModifiers())
                            && m.getDeclaringClass().isAssignableFrom(message) && m.getDeclaringClass() != Object.class) methods.add(m);
                }
            ModuleLog.line("(InstaEclipse | KeepUnsent) disappearing messages: fields=" + fields.size() + " checks=" + methods.size());
            if (fields.size() != 1 || methods.size() != 1) return null;
            Field field = fields.iterator().next();
            Method method = methods.iterator().next();
            DexKitCache.saveString(KEY + "Field", DexKitCache.encodeField(field));
            DexKitCache.saveMethod(KEY + "Method", method);
            return new DisappearingMark(field, method);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) disappearing messages: " + t);
            return null;
        }
    }
}
