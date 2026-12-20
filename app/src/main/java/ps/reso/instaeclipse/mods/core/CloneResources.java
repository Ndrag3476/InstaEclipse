package ps.reso.instaeclipse.mods.core;

import android.content.res.Resources;

import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * A cloned Instagram usually has a new package name, but its resource table still says
 * {@code com.instagram.android}. Looking up a view or icon with {@code context.getPackageName()}
 * then finds nothing, so the menu, the buttons and the clean-up switches never found their views.
 *
 * <p>In a clone, a lookup under the clone's own name that finds nothing is asked again under the
 * original name. The official package never gets this hook.
 */
public final class CloneResources {

    private static volatile String host = CommonUtils.IG_PACKAGE_NAME;
    private static volatile boolean logged;
    /**
     * Answers already given, per resource table. In a clone every lookup under the clone's name
     * is done twice (miss, then the original name), and screens such as DMs look names up on
     * every layout: without this the lookups alone made scrolling stutter.
     */
    private static final ConcurrentHashMap<String, Integer> ANSWERS = new ConcurrentHashMap<>();

    private CloneResources() {}

    /** Package name of the Instagram this process belongs to. */
    public static String host() {
        return host;
    }

    static boolean askAgain(int found, Object askedPackage, String hostPackage) {
        return found == 0 && hostPackage.equals(askedPackage) && !CommonUtils.IG_PACKAGE_NAME.equals(hostPackage);
    }

    /** Has to run before anything looks up a resource: several hooks remember "not found". */
    public static void install(String packageName) {
        host = packageName;
        if (CommonUtils.IG_PACKAGE_NAME.equals(packageName)) return;
        try {
            XposedHelpers.findAndHookMethod(Resources.class, "getIdentifier",
                    String.class, String.class, String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                            if (!cacheable(param.args, packageName)) return;
                            Integer known = ANSWERS.get(key(param));
                            if (known != null) param.setResult(known);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getThrowable() != null || !(param.getResult() instanceof Integer)) return;
                            String key = cacheable(param.args, packageName) ? key(param) : null;
                            if (key != null && param.getResult().equals(ANSWERS.get(key))) return; // from the cache
                            if (!askAgain((Integer) param.getResult(), param.args[2], packageName)) {
                                if (key != null) ANSWERS.put(key, (Integer) param.getResult());
                                return;
                            }
                            int id = ((Resources) param.thisObject).getIdentifier(
                                    (String) param.args[0], (String) param.args[1], CommonUtils.IG_PACKAGE_NAME);
                            if (key != null) ANSWERS.put(key, id);
                            if (id == 0) return;
                            param.setResult(id);
                            if (!logged) {
                                logged = true;
                                ModuleLog.line("(InstaEclipse | Clone) " + param.args[0] + " is only there under the original name");
                            }
                        }
                    });
            ModuleLog.line("(InstaEclipse | Clone) ✅ views of " + packageName + " are also looked up under the original name");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Clone) ❌ resource lookup not hooked: " + t);
        }
    }

    /** Only Instagram's own names (under either package name); other packages' ids can differ per table. */
    static boolean cacheable(Object[] args, String clonePackage) {
        Object pkg = args[2];
        if (pkg == null && args[0] instanceof String name) {
            int colon = name.indexOf(':');
            pkg = colon > 0 ? name.substring(0, colon) : null;
        }
        return clonePackage.equals(pkg) || CommonUtils.IG_PACKAGE_NAME.equals(pkg);
    }

    /** One resource table (its AssetManager) and the three arguments. */
    private static String key(XC_MethodHook.MethodHookParam param) {
        Object assets = ((Resources) param.thisObject).getAssets();
        return System.identityHashCode(assets) + "|" + param.args[0] + "|" + param.args[1] + "|" + param.args[2];
    }
}
