package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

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
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Story tray order: your own story first, then unseen stories, then seen ones, each group in
 * Instagram's own order.
 *
 * <p>The server ranks the tray by what it thinks you have seen, so watched stories (grey ring)
 * end up mixed in with new ones, and with story views hidden it never hears about them at all.
 * Instagram has its own "unseen first" pass in ReelStore (the private (List) -> ArrayList method
 * that splits by the reel's seen check) but runs it only behind a flag. The same split is applied
 * here to every way ReelStore hands out the home tray:
 * <ul>
 *   <li>the static tray filter (UserSession, List) -> ArrayList (pagination, partial loads),</li>
 *   <li>the main tray read (boolean, boolean) -> List (first load, pull to refresh, the tray
 *       controller and the story viewer),</li>
 *   <li>the plain tray list () -> ArrayList that the main read refreshes.</li>
 * </ul>
 *
 * <p>Each reel is grouped by whether it was seen when it first showed up in the tray in this run
 * of Instagram, not by its live state. Instagram reloads the tray when the story viewer closes,
 * and grouping by the live state moved the story you just watched to the back, so the tray jumped
 * and its order changed under you. Watched stories now stay where they were and go with the seen
 * ones the next time Instagram starts.
 */
public final class StoryTrayOrderHook {

    private static final String TAG = "(InstaEclipse | StoryTrayOrder) ";
    private static final String CACHE_KEY = "StoryTrayOrder_v2";
    private static final String USER_SESSION = "com.instagram.common.session.UserSession";
    /** The "add to your story" placeholder shown when you have no story. */
    private static final String ADD_TO_STORY = "add_to_story";

    private static Method isSeen;
    private static volatile Field[] reelStringFields;
    private static volatile Field storeSessionField;
    /** Seen state of each reel when it first showed up in the tray in this run. */
    private static final Map<Object, Boolean> SEEN_AT_FIRST =
            Collections.synchronizedMap(new WeakHashMap<>());

    private StoryTrayOrderHook() {}

    public static void install(DexKitBridge bridge, ClassLoader cl) {
        List<Method> found = DexKitCache.methods(CACHE_KEY, cl, () -> resolve(bridge, cl));
        if (found.size() < 2) {
            ModuleLog.line(TAG + "❌ tray filter / seen check not found");
            return;
        }
        Method filter = found.get(0);
        isSeen = found.get(1);
        isSeen.setAccessible(true);

        // Static filter: the session is the first argument.
        XposedBridge.hookMethod(filter, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                List<Object> sorted = sort(param.getResult(), param.args[0]);
                if (sorted != null) param.setResult(sorted);
            }
        });
        int reads = 0;
        // Instance tray reads: the session is a field of the store.
        for (int i = 2; i < found.size(); i++) {
            XposedBridge.hookMethod(found.get(i), new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    List<Object> sorted = sort(param.getResult(), session(param.thisObject));
                    if (sorted != null) param.setResult(sorted);
                }
            });
            reads++;
        }
        ModuleLog.line(TAG + "✅ " + filter.getDeclaringClass().getName() + "." + filter.getName()
                + " seen=" + isSeen.getDeclaringClass().getName() + "." + isSeen.getName()
                + " reads=" + reads);
    }

    private static List<Object> sort(Object result, Object session) {
        if (session == null) return null;
        return order(result, session, isSeen, userId(session), SEEN_AT_FIRST);
    }

    static List<Object> order(Object result, Object session, Method seenCheck, String me) {
        return order(result, session, seenCheck, me, null);
    }

    /**
     * Own story first, then unseen, then seen, each group in the given order; null when nothing
     * needs to move or anything is off (Instagram's order is then left alone). Always a new
     * ArrayList, never the input.
     */
    static List<Object> order(Object result, Object session, Method seenCheck, String me,
                              Map<Object, Boolean> seenAtFirst) {
        if (!(result instanceof List<?> list) || list.size() < 2) return null;
        ArrayList<Object> own = new ArrayList<>(1);
        ArrayList<Object> unseen = new ArrayList<>(list.size());
        ArrayList<Object> seen = new ArrayList<>();
        try {
            Class<?> reelClass = seenCheck.getDeclaringClass();
            for (Object reel : list) {
                if (reel == null || !reelClass.isInstance(reel)) {
                    unseen.add(reel);
                } else if (isOwn(reel, reelClass, me)) {
                    own.add(reel);
                } else if (seen(reel, session, seenCheck, seenAtFirst)) {
                    seen.add(reel);
                } else {
                    unseen.add(reel);
                }
            }
        } catch (Throwable t) {
            return null;
        }
        ArrayList<Object> out = new ArrayList<>(list.size());
        out.addAll(own);
        out.addAll(unseen);
        out.addAll(seen);
        if (out.equals(list)) return null;
        return out;
    }

    /** The reel's seen state, kept from its first check (when a map is given). */
    private static boolean seen(Object reel, Object session, Method seenCheck,
                                Map<Object, Boolean> seenAtFirst) throws Exception {
        if (seenAtFirst != null) {
            Boolean known = seenAtFirst.get(reel);
            if (known != null) return known;
        }
        boolean seen = Boolean.TRUE.equals(seenCheck.invoke(reel, session));
        if (seenAtFirst != null) seenAtFirst.put(reel, seen);
        return seen;
    }

    /** The reel's id is your user id for your own story, or the "add to story" placeholder. */
    private static boolean isOwn(Object reel, Class<?> reelClass, String me)
            throws IllegalAccessException {
        Field[] fields = reelStringFields;
        if (fields == null || fields.length > 0 && fields[0].getDeclaringClass() != reelClass) {
            ArrayList<Field> f = new ArrayList<>();
            for (Field field : reelClass.getDeclaredFields()) {
                if (field.getType() == String.class && !Modifier.isStatic(field.getModifiers())) {
                    field.setAccessible(true);
                    f.add(field);
                }
            }
            reelStringFields = fields = f.toArray(new Field[0]);
        }
        for (Field field : fields) {
            Object v = field.get(reel);
            if (v == null) continue;
            if (ADD_TO_STORY.equals(v) || (me != null && me.equals(v))) return true;
        }
        return false;
    }

    private static String userId(Object session) {
        try {
            Object id = session.getClass().getMethod("getUserId").invoke(session);
            return id instanceof String s ? s : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object session(Object store) {
        if (store == null) return null;
        try {
            Field f = storeSessionField;
            if (f == null) {
                for (Field field : store.getClass().getDeclaredFields()) {
                    if (USER_SESSION.equals(field.getType().getName())
                            && !Modifier.isStatic(field.getModifiers())) {
                        field.setAccessible(true);
                        f = field;
                        break;
                    }
                }
                if (f == null) return null;
                storeSessionField = f;
            }
            return f.get(store);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * [static tray filter, reel seen check, main tray read?, plain tray list?], or null to retry
     * next launch. The two reads are optional (missing on older Instagram builds).
     */
    private static List<Method> resolve(DexKitBridge bridge, ClassLoader cl) {
        List<MethodData> anchor = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                .matcher(MethodMatcher.create()
                        .usingStrings("ReelStore.populateReelsFromReelTrayResponse")));
        if (anchor.isEmpty()) return new ArrayList<>();
        String store = anchor.get(0).getClassName();
        try {
            Class<?> storeClass = Class.forName(store, false, cl);
            Class<?> sessionClass = Class.forName(USER_SESSION, false, cl);

            Method filter = null;
            Method trayRead = null;
            int trayReads = 0;
            Method trayReadSub = null;
            int trayReadSubs = 0;
            for (Method m : storeClass.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && m.getReturnType() == ArrayList.class
                        && p.length == 2 && p[0] == sessionClass && p[1] == List.class) {
                    if (filter != null) return new ArrayList<>(); // ambiguous
                    filter = m;
                }
                if (!Modifier.isStatic(m.getModifiers()) && p.length == 2
                        && p[0] == boolean.class && p[1] == boolean.class) {
                    if (m.getReturnType() == List.class) {
                        trayRead = m;
                        trayReads++;
                    } else if (List.class.isAssignableFrom(m.getReturnType())) {
                        trayReadSub = m;
                        trayReadSubs++;
                    }
                }
            }
            if (filter == null) return new ArrayList<>();
            if (trayReads != 1) trayRead = (trayReads == 0 && trayReadSubs == 1) ? trayReadSub : null;

            // Instagram's own seen-last split: the instance (List) -> ArrayList method that calls
            // exactly one boolean (UserSession) check on the reel.
            Method seenCheck = null;
            List<MethodData> splits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .declaredClass(store)
                            .returnType("java.util.ArrayList")
                            .paramTypes("java.util.List")));
            for (MethodData split : splits) {
                Method candidate = null;
                int hits = 0;
                for (MethodData inv : split.getInvokes()) {
                    if (!"boolean".equals(inv.getReturnTypeName())) continue;
                    if (inv.getParamTypeNames().size() != 1
                            || !USER_SESSION.equals(inv.getParamTypeNames().get(0))) continue;
                    if (inv.getClassName().equals(store)) continue;
                    Method m = inv.getMethodInstance(cl);
                    if (candidate == null || !candidate.equals(m)) hits++;
                    candidate = m;
                }
                if (hits == 1) {
                    if (seenCheck != null && !seenCheck.equals(candidate)) return new ArrayList<>();
                    seenCheck = candidate;
                }
            }
            if (seenCheck == null) return new ArrayList<>();
            List<Method> out = new ArrayList<>();
            out.add(filter);
            out.add(seenCheck);
            if (trayRead != null) {
                out.add(trayRead);
                // The plain tray list: the store's own () -> ArrayList the main read calls.
                List<MethodData> reads = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create()
                                .declaredClass(store)
                                .name(trayRead.getName())
                                .paramTypes("boolean", "boolean")));
                if (reads.size() == 1) {
                    Method plain = null;
                    int plainHits = 0;
                    for (MethodData inv : reads.get(0).getInvokes()) {
                        if (!inv.getClassName().equals(store) || !inv.isMethod()) continue;
                        if (!inv.getParamTypeNames().isEmpty()) continue;
                        if (!"java.util.ArrayList".equals(inv.getReturnTypeName())) continue;
                        Method m = inv.getMethodInstance(cl);
                        if (Modifier.isStatic(m.getModifiers())) continue;
                        if (plain == null || !plain.equals(m)) plainHits++;
                        plain = m;
                    }
                    if (plainHits == 1) out.add(plain);
                }
            }
            return out;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ resolve: " + t);
            return null;
        }
    }
}
