package ps.reso.instaeclipse.ota;

import android.app.ActivityManager;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;

import java.util.List;

/** Asks Android how earlier processes of Instagram ended. */
final class OtaExits {
    private OtaExits() {}

    static OtaStore.Exits of(String pkg) {
        return (pid, started) -> Build.VERSION.SDK_INT < Build.VERSION_CODES.R ? OtaStore.End.UNTOLD : find(pkg, pid, started);
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private static OtaStore.End find(String pkg, int pid, long started) {
        try {
            // Instagram has no Context yet this early; the process itself does.
            Object thread = Class.forName("android.app.ActivityThread").getMethod("currentActivityThread").invoke(null);
            Context system = (Context) thread.getClass().getMethod("getSystemContext").invoke(thread);
            List<ApplicationExitInfo> all = system.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(pkg, 0, 0);
            for (ApplicationExitInfo e : all)
                if (e.getPid() == pid && e.getTimestamp() >= started)
                    return crashed(e.getReason(), e.getStatus(), e.getImportance()) ? OtaStore.End.CRASH : OtaStore.End.OTHER;
            return OtaStore.End.UNKNOWN;
        } catch (Throwable t) {
            Ota.log("can't tell how Instagram ended: " + t);
            return OtaStore.End.UNTOLD;
        }
    }

    /**
     * Android names most crashes as such. A process that killed itself or got a plain kill is only one
     * when it was on screen: crash handlers do that, and in the background so does Android.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    static boolean crashed(int reason, int status, int importance) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH:
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
            case ApplicationExitInfo.REASON_ANR:
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE:
                return true;
            case ApplicationExitInfo.REASON_SIGNALED:
                return status != 9 || importance <= RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            case ApplicationExitInfo.REASON_EXIT_SELF:
                return importance <= RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            default:
                return false;
        }
    }
}
