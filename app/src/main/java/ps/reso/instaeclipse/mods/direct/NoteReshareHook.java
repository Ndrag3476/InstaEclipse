package ps.reso.instaeclipse.mods.direct;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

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
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * No "share as a note" on posts and Reels: Instagram asks every post whether notes may be made from
 * it, and the answer becomes no. The question goes through the reader every post field uses, so the
 * hook is only placed when the switch is on at start.
 */
public final class NoteReshareHook {
    private static final String TAG = "(InstaEclipse | NoteReshare): ", CACHE = "NoteReshare_reader_v1";
    /** How Instagram's data layer names the field. */
    private static final int FIELD = "enable_media_notes_production".hashCode();

    public void install(DexKitBridge bridge, ClassLoader cl) {
        List<Method> readers = DexKitCache.isCacheValid() ? DexKitCache.loadMethods(CACHE, cl) : null;
        if (readers == null || readers.isEmpty()) {
            Set<Method> found = new LinkedHashSet<>();
            try {
                Class<?> media = IgModels.mediaClass(cl);
                if (media != null) add(found, media);
                if (found.isEmpty()) for (MethodData data : DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create().usingNumbers(FIELD)))) {
                    Method m = data.isMethod() ? data.getMethodInstance(cl) : null;
                    // The model's own bulk reader names its class twice: (Model, int[]).
                    if (m != null && m.getParameterCount() == 2 && m.getParameterTypes()[0] == m.getDeclaringClass()
                            && m.getParameterTypes()[1] == int[].class) add(found, m.getDeclaringClass());
                }
            } catch (Throwable t) { ModuleLog.line(TAG + t); }
            readers = new ArrayList<>(found);
            DexKitCache.saveMethods(CACHE, readers);
        }
        if (readers.isEmpty()) {
            FeatureStatusTracker.setMissing("NoteReshare");
            ModuleLog.line(TAG + "❌ post reader not found");
            return;
        }
        FeatureStatusTracker.setHooked("NoteReshare");
        if (!FeatureCatalog.on("hide_note_reshare")) return;
        for (Method m : readers) XposedBridge.hookMethod(m, new XC_MethodHook() {
            private boolean logged;
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                JitGuard.tick(p.method);
                if ((int) p.args[0] != FIELD || !FeatureCatalog.on("hide_note_reshare")) return;
                p.setResult(Boolean.FALSE);
                if (!logged) { logged = true; ModuleLog.line(TAG + "✅ answered no"); }
            }
        });
    }

    private static void add(Set<Method> out, Class<?> model) {
        for (Method m : model.getDeclaredMethods())
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == Boolean.class && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == int.class) out.add(m);
    }
}
