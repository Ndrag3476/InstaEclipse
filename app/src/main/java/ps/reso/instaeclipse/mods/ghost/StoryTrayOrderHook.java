package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Story tray order with Hide Story Views on: unseen stories first, seen ones after.
 *
 * <p>The server ranks the tray by what it thinks you have seen. With story views hidden it never
 * hears about them, so stories you already watched (grey ring here) stay at the front, mixed in
 * with new ones. Instagram has its own "unseen first" pass in ReelStore (the private
 * (List) -> ArrayList method that splits by the reel's seen check), but runs it only behind a
 * flag. Here the static tray filter of ReelStore, (UserSession, List) -> ArrayList, which every
 * tray path goes through, gets the same stable split afterwards, using the same seen check.
 */
public final class StoryTrayOrderHook {

    private static final String TAG = "(InstaEclipse | StoryTrayOrder) ";
    private static final String CACHE_KEY = "StoryTrayOrder_v1";
    private static final String USER_SESSION = "com.instagram.common.session.UserSession";

    private StoryTrayOrderHook() {}

    public static void install(DexKitBridge bridge, ClassLoader cl) {
        List<Method> found = DexKitCache.methods(CACHE_KEY, cl, () -> resolve(bridge, cl));
        if (found.size() != 2) {
            ModuleLog.line(TAG + "❌ tray filter / seen check not found");
            return;
        }
        Method filter = found.get(0);
        Method isSeen = found.get(1);
        isSeen.setAccessible(true);
        XposedBridge.hookMethod(filter, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!FeatureFlags.isGhostStory) return;
                Object result = param.getResult();
                if (!(result instanceof ArrayList<?> list) || list.size() < 2) return;
                Object session = param.args[0];
                ArrayList<Object> unseen = new ArrayList<>(list.size());
                ArrayList<Object> seen = new ArrayList<>();
                try {
                    for (Object reel : list) {
                        if (reel != null && isSeen.getDeclaringClass().isInstance(reel)
                                && Boolean.TRUE.equals(isSeen.invoke(reel, session))) {
                            seen.add(reel);
                        } else {
                            unseen.add(reel);
                        }
                    }
                } catch (Throwable t) {
                    return; // leave Instagram's order alone
                }
                if (seen.isEmpty() || unseen.isEmpty()) return;
                unseen.addAll(seen);
                param.setResult(unseen);
            }
        });
        ModuleLog.line(TAG + "✅ " + filter.getDeclaringClass().getName() + "." + filter.getName()
                + " seen=" + isSeen.getDeclaringClass().getName() + "." + isSeen.getName());
    }

    /** [static tray filter, reel seen check], or null to retry next launch. */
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
            for (Method m : storeClass.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && m.getReturnType() == ArrayList.class
                        && p.length == 2 && p[0] == sessionClass && p[1] == List.class) {
                    if (filter != null) return new ArrayList<>(); // ambiguous
                    filter = m;
                }
            }
            if (filter == null) return new ArrayList<>();

            // Instagram's own seen-last split: the instance (List) -> ArrayList method that calls
            // exactly one boolean (UserSession) check on the reel.
            Method isSeen = null;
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
                    if (isSeen != null && !isSeen.equals(candidate)) return new ArrayList<>();
                    isSeen = candidate;
                }
            }
            if (isSeen == null) return new ArrayList<>();
            List<Method> out = new ArrayList<>();
            out.add(filter);
            out.add(isSeen);
            return out;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ resolve: " + t);
            return null;
        }
    }
}
