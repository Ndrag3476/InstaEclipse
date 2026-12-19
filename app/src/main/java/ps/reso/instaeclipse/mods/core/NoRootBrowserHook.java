package ps.reso.instaeclipse.mods.core;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * No root (LSPatch): keeps Instagram's in-app browser on the system WebView.
 *
 * Instagram ships its own Chromium ("Helium") whose renderers run in isolated
 * {@code :sandboxed_process*} services (one through an app zygote). LSPatch skips isolated
 * processes and a patched apk carries only its stub dex, Instagram's code being nested in
 * {@code assets/lspatch/origin.apk}, so those processes cannot load
 * {@code com.instagram.app.InstagramAppShell} and crash on every start. Refusing the Helium
 * install takes Instagram's own "failed to install Helium" path (an IllegalStateException it
 * catches), which leaves the system WebView in place: its renderers belong to the WebView
 * package, so no sandboxed process of the patched app is ever started.
 */
public final class NoRootBrowserHook {

    private static final String INSTALLER =
            "com.meta.webview.chromium.membrane.AppHostedWebViewProviderInstaller";

    private NoRootBrowserHook() {}

    /** True when the module runs under LSPatch (the no root patch). */
    public static boolean isNoRoot() {
        try {
            String name = ps.reso.instaeclipse.xposedcompat.XposedBridge.backend().name();
            return name != null && name.contains("LSPatch");
        } catch (Throwable t) {
            return false;
        }
    }

    public static void install(ClassLoader cl) {
        if (!isNoRoot()) return;
        try {
            Class<?> installer = XposedHelpers.findClassIfExists(INSTALLER, cl);
            if (installer == null) {
                ModuleLog.line("(InstaEclipse | NoRootBrowser): Helium installer not found, nothing to do");
                return;
            }
            int n = XposedBridge.hookAllMethods(installer, "installLazy", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setThrowable(new IllegalStateException(
                            "InstaEclipse: Helium is not used without root"));
                    ModuleLog.line("(InstaEclipse | NoRootBrowser): kept the system WebView for the in-app browser");
                }
            }).size();
            ModuleLog.line("(InstaEclipse | NoRootBrowser): ✅ Hooked Helium installer (" + n + ")");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | NoRootBrowser): ⚠️ " + t);
        }
    }
}
