package ps.reso.instaeclipse.mods.direct;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.ghost.AlertPeople;
import ps.reso.instaeclipse.utils.ghost.CurrentConversation;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * A short message when someone starts typing to you or comes online, while Instagram is open. It only
 * listens to what Instagram receives anyway; nothing is sent and no chat is opened.
 */
public final class ActivityAlertsHook {
    private static final String TAG = "(InstaEclipse | ActivityAlerts): ";
    private static final String CACHE_TYPING = "ActivityAlerts_typing_v1", CACHE_ONLINE = "ActivityAlerts_online_v1";
    private static final String TYPING_ID = "This class should not be used for comparisons";
    private static final int IS_TYPING = 1;

    private static final AlertPolicy policy = new AlertPolicy();
    private static volatile WeakReference<Object> userCache = new WeakReference<>(null);

    public void install(DexKitBridge bridge, ClassLoader cl) {
        IgModels.ensureUserCache(bridge, cl);
        Class<?> cache = IgModels.userCacheClass(cl);
        if (cache != null) XposedBridge.hookAllConstructors(cache, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { userCache = new WeakReference<>(p.thisObject); }
        });
        try { typing(bridge, cl); } catch (Throwable t) {
            FeatureStatusTracker.setMissing("TypingAlerts");
            ModuleLog.line(TAG + "typing: " + t);
        }
        try { online(bridge, cl); } catch (Throwable t) {
            FeatureStatusTracker.setMissing("OnlineAlerts");
            ModuleLog.line(TAG + "online: " + t);
        }
    }

    private static void typing(DexKitBridge bridge, ClassLoader cl) throws Exception {
        Method found = DexKitCache.isCacheValid() ? DexKitCache.loadMethod(CACHE_TYPING, cl) : null;
        if (found == null) for (MethodData id : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                MethodMatcher.create().name("hashCode").usingStrings(TYPING_ID)))) {
            String type = id.getDeclaredClassName();
            for (MethodData data : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                    MethodMatcher.create().paramTypes(null, type, type, "int").returnType("void")))) {
                Method m = data.getMethodInstance(cl);
                if (Modifier.isStatic(m.getModifiers())) found = m;
            }
            if (found != null) { DexKitCache.saveMethod(CACHE_TYPING, found); break; }
        }
        if (found == null) {
            FeatureStatusTracker.setMissing("TypingAlerts");
            ModuleLog.line(TAG + "❌ typing status not found");
            return;
        }
        XposedBridge.hookMethod(found, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                JitGuard.tick(p.method);
                if ((int) p.args[3] != IS_TYPING || !FeatureCatalog.on("typing_alerts")) return;
                try { typed(ids(p.args[1]), ids(p.args[2])); } catch (Throwable ignored) {}
            }
        });
        FeatureStatusTracker.setHooked("TypingAlerts");
        ModuleLog.line(TAG + "✅ typing");
    }

    private static String[] ids(Object holder) throws Exception {
        if (holder == null) return new String[0];
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Field f : holder.getClass().getDeclaredFields()) {
            if (f.getType() != String.class || Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            if (f.get(holder) instanceof String s && !s.isEmpty()) out.add(s);
        }
        return out.toArray(new String[0]);
    }

    private static void typed(String[] threads, String[] users) {
        Activity a = CurrentConversation.foreground();
        if (a == null || threads.length == 0 || users.length == 0) return;
        String me = CurrentConversation.accountId(a);
        for (String user : users) if (user.equals(me)) return;
        String name = null;
        for (String user : users) if (name == null) name = username(user);
        if (name == null || !AlertPeople.wants(name, threads[0]) || !policy.typing(threads[0], System.currentTimeMillis())) return;
        String who = name;
        new Handler(Looper.getMainLooper()).post(() -> {
            CurrentConversation.Snapshot open = CurrentConversation.resolve(a);
            if (open != null) for (String thread : threads) if (thread.equals(open.threadId)) return; // you see it already
            show(R.string.alert_typing, who);
        });
    }

    private static void online(DexKitBridge bridge, ClassLoader cl) throws Exception {
        if (Presence.resolve(bridge, cl) == null) {
            FeatureStatusTracker.setMissing("OnlineAlerts");
            ModuleLog.line(TAG + "❌ activity status not found");
            return;
        }
        Method found = DexKitCache.isCacheValid() ? DexKitCache.loadMethod(CACHE_ONLINE, cl) : null;
        if (found == null) for (MethodData data : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                MethodMatcher.create().returnType("void").usingStrings("notify new presence state")))) {
            Method m = data.getMethodInstance(cl);
            for (Class<?> p : m.getParameterTypes()) if (p == Map.class) found = m;
            if (found != null) { DexKitCache.saveMethod(CACHE_ONLINE, found); break; }
        }
        if (found == null) {
            FeatureStatusTracker.setMissing("OnlineAlerts");
            ModuleLog.line(TAG + "❌ activity updates not found");
            return;
        }
        XposedBridge.hookMethod(found, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                JitGuard.tick(p.method);
                if (!FeatureCatalog.on("online_alerts")) return;
                for (Object arg : p.args) if (arg instanceof Map<?, ?> states) {
                    try { cameOnline(states); } catch (Throwable ignored) {}
                }
            }
        });
        FeatureStatusTracker.setHooked("OnlineAlerts");
        ModuleLog.line(TAG + "✅ online");
    }

    private static void cameOnline(Map<?, ?> states) throws Exception {
        long now = System.currentTimeMillis();
        for (Map.Entry<?, ?> e : states.entrySet()) {
            if (!(e.getKey() instanceof String user) || !Presence.isState(e.getValue())) continue;
            if (!policy.online(user, Presence.online(e.getValue()))) continue;
            Activity a = CurrentConversation.foreground();
            if (a == null || user.equals(CurrentConversation.accountId(a))) continue;
            String name = username(user);
            if (name == null || !AlertPeople.wants(name, null) || !policy.mayShowOnline(user, now)) continue;
            new Handler(Looper.getMainLooper()).post(() -> show(R.string.alert_online, name));
        }
    }

    private static void show(int text, String name) {
        Activity a = CurrentConversation.foreground();
        if (a != null && !a.isFinishing()) IeToast.makeText(a, I18n.t(a, text, name), Toast.LENGTH_SHORT).show();
    }

    /** The username Instagram knows for an id, or null; never asks the server. */
    private static String username(String id) {
        Object cache = userCache.get();
        if (cache == null) return null;
        try {
            for (Field f : cache.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !Map.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                Object user = f.get(cache) instanceof Map<?, ?> m ? m.get(id) : null;
                if (user instanceof java.lang.ref.Reference<?> r) user = r.get();
                String name = IgModels.readString(user, "username");
                if (name != null && !name.isEmpty()) return name;
            }
        } catch (Throwable ignored) {}
        return null;
    }
}
