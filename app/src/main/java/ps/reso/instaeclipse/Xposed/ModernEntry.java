package ps.reso.instaeclipse.Xposed;

import android.content.pm.ApplicationInfo;

import androidx.annotation.NonNull;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BiFunction;

import dalvik.system.PathClassLoader;

import io.github.libxposed.api.XposedModule;
import ps.reso.instaeclipse.ota.HostBridge;
import ps.reso.instaeclipse.ota.Ota;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * Entry for libxposed API 101/102 frameworks (Vector 2.2+), listed in
 * META-INF/xposed/java_init.list. Runs {@link Boot} from a verified over-the-air update when there
 * is one, else from the installed app.
 */
public class ModernEntry extends XposedModule {

    private String processName;
    private boolean started;

    public ModernEntry() {
        super();
    }

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        processName = param.getProcessName();
        BackgroundVerifier.turnOff(this);
    }

    @Override
    public void onPackageReady(@NonNull PackageReadyParam param) {
        String pkg = param.getPackageName();
        // Only Instagram's main process; the helpers never show our features.
        if (started || !CommonUtils.SUPPORTED_PACKAGES.contains(pkg) || (processName != null && !processName.equals(pkg))) return;
        started = true;
        ApplicationInfo self = getModuleApplicationInfo();
        Ota.Picked update = Ota.pick(param.getApplicationInfo());
        if (update != null && !startUpdate(update, self, param)) update = null;
        if (update == null) Boot.start(this, processName, self.sourceDir, self.nativeLibraryDir,
                pkg, param.getClassLoader(), param.getApplicationInfo(), param.isFirstPackage());
        Ota.watch(param.getApplicationInfo(), update);
    }

    /** False when the update never got to run, so the installed code still can. */
    private boolean startUpdate(Ota.Picked update, ApplicationInfo self, PackageReadyParam param) {
        Method start;
        try {
            // Nothing but Android behind it: every class of the module comes from the update.
            start = new PathClassLoader(update.apk.getPath(), Object.class.getClassLoader()).loadClass(Boot.class.getName())
                    .getMethod("startUpdate", BiFunction.class, String.class, String.class, String.class,
                            String.class, ClassLoader.class, ApplicationInfo.class, boolean.class);
        } catch (Throwable t) {
            update.broken(t);
            return false;
        }
        try {
            start.invoke(null, new HostBridge(this), processName, update.apk.getPath(), self.nativeLibraryDir,
                    param.getPackageName(), param.getClassLoader(), param.getApplicationInfo(), param.isFirstPackage());
        } catch (Throwable t) {
            // Some of its hooks may be in already: running the installed code too would double them.
            update.broken(t instanceof InvocationTargetException ? t.getCause() : t);
        }
        return true;
    }
}
