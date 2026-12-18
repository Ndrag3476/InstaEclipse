package ps.reso.instaeclipse.mods.media;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;

/**
 * Picture-in-picture for reels. Instagram already has a floating window for reels - as you leave the
 * Reels viewer the reel shrinks into a PiP window and keeps playing - but it only wires it up when a
 * server experiment ({@code isPictureInPictureEnabledPersistentVersion}) and its own session switch
 * ({@code isClipsPipEnabled}) both say yes, and both are off for almost every account. Each of those
 * gates is a {@code boolean}-returning method located by its own "android_purge_…" marker string
 * (the class/method names are obfuscated and change per build, the markers don't). Forcing them to
 * return {@code true} while the switch is on unlocks Instagram's own PiP window, so it takes effect
 * the next time Reels or a reel opens.
 *
 * <p>The window still needs Android's own picture-in-picture support (Android 12+, and in practice
 * Android 15+ for Instagram's clips viewer) with PiP allowed for Instagram; nothing here can create
 * that where the OS/device doesn't offer it.
 */
public class VideoPipHook {

    private static final String TAG = "(InstaEclipse | VideoPiP): ";

    /** IG's own log markers for the two reel-PiP gate checks (stable across obfuscated builds). */
    private static final String[] MARKERS = {
            "android_purge_26_q2_ClipsViewerExperimentUtil_isPictureInPictureEnabledPersistentVersion",
            "android_purge_26_q2_ClipsViewerPipUtil_isClipsPipEnabled",
    };

    public void install(DexKitBridge bridge, ClassLoader cl) {
        int hooked = 0;
        for (Method gate : DexKitCache.methods("VideoPip.gates", cl, () -> findGates(bridge, cl))) {
            try {
                XposedBridge.hookMethod(gate, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        if (FeatureFlags.videoPictureInPicture) param.setResult(true);
                    }
                });
                hooked++;
                ModuleLog.line(TAG + "✅ reel PiP gate " + gate.getDeclaringClass().getName() + "." + gate.getName());
            } catch (Throwable t) {
                ModuleLog.line(TAG + "❌ reel PiP gate " + gate + ": " + t);
                FeatureStatusTracker.setBroken("VideoPictureInPicture", String.valueOf(t));
            }
        }
        if (hooked > 0) {
            FeatureStatusTracker.setHooked("VideoPictureInPicture");
        } else {
            ModuleLog.line(TAG + "❌ no reel PiP gate found in this Instagram version");
            FeatureStatusTracker.setMissing("VideoPictureInPicture", "Instagram's Reels floating window was not found in this version");
        }
    }

    private static List<Method> findGates(DexKitBridge bridge, ClassLoader cl) {
        Map<String, Method> out = new LinkedHashMap<>();
        for (String marker : MARKERS) {
            try {
                for (MethodData md : DexKitQueryCache.findMethod(bridge,
                        FindMethod.create().matcher(MethodMatcher.create().usingStrings(marker)))) {
                    if (md.isConstructor() || !"boolean".equals(md.getReturnTypeName())) continue;
                    out.put(md.getDescriptor(), md.getMethodInstance(cl));
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "gate lookup failed (" + marker + "): " + t);
            }
        }
        if (!out.isEmpty()) return new ArrayList<>(out.values());
        // 457+ stripped the markers. The util class still logs under its own name: its
        // static boolean (UserSession, boolean) is the session switch, and the same-shaped method of
        // another class that its Activity checks call is the server experiment.
        try {
            Set<String> utils = new LinkedHashSet<>();
            for (MethodData md : StringTables.findMethodUsingStrings(bridge, null, "ClipsViewerPipUtil", "Error setting PiP params")) {
                utils.add(md.getClassName());
            }
            for (String util : utils) {
                ClassData cd = bridge.getClassData(util);
                if (cd == null) continue;
                for (MethodData md : cd.getMethods()) {
                    if (isGate(md)) out.put(md.getDescriptor(), md.getMethodInstance(cl));
                    if (!"boolean".equals(md.getReturnTypeName()) || md.getParamCount() != 3
                            || !"android.app.Activity".equals(md.getParamTypeNames().get(0))) continue;
                    for (MethodData called : md.getInvokes()) {
                        if (isGate(called)) out.put(called.getDescriptor(), called.getMethodInstance(cl));
                    }
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "gate lookup failed: " + t);
        }
        return new ArrayList<>(out.values());
    }

    private static boolean isGate(MethodData md) {
        List<String> p = md.getParamTypeNames();
        return md.isMethod() && Modifier.isStatic(md.getModifiers()) && "boolean".equals(md.getReturnTypeName())
                && p.size() == 2 && p.get(0).endsWith(".UserSession") && "boolean".equals(p.get(1));
    }
}
