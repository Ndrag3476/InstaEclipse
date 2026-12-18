package ps.reso.instaeclipse.mods.core;

import android.content.res.Resources;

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
                        protected void afterHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                            if (param.getThrowable() != null || !(param.getResult() instanceof Integer)) return;
                            if (!askAgain((Integer) param.getResult(), param.args[2], packageName)) return;
                            int id = ((Resources) param.thisObject).getIdentifier(
                                    (String) param.args[0], (String) param.args[1], CommonUtils.IG_PACKAGE_NAME);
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
}
