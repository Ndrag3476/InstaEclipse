package ps.reso.instaeclipse.utils.i18n;

import android.content.Context;
import android.content.res.Resources;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * One-shot log of how module strings resolve in this process. Answers plan v3 §6.1:
 * which Resources object {@link I18n} ends up using, which APK it was built from, and
 * what a handful of known ids resolve to (entry name + value) so a mismatched table is
 * identifiable by name, not just by the wrong text it renders.
 */
public final class ResourceDiagnostics {

    private static boolean done;

    private ResourceDiagnostics() {}

    public static void runOnce(Context host) {
        if (done) return;
        done = true;
        try {
            run(host);
        } catch (Throwable t) {
            log("diag failed: " + t);
        }
    }

    private static void run(Context host) {
        log("---- resource diagnostics ----");
        String src = ps.reso.instaeclipse.Xposed.Module.moduleSourceDir;
        log("moduleSourceDir = " + src + " isFile=" + (src == null ? "n/a" : String.valueOf(new java.io.File(src).isFile())));
        log("module classloader dex paths:" + dexPaths(ps.reso.instaeclipse.Xposed.Module.class.getClassLoader()));

        Resources viaCtx = null;
        try {
            viaCtx = host.createPackageContext(CommonUtils.MY_PACKAGE_NAME, Context.CONTEXT_IGNORE_SECURITY).getResources();
            log("createPackageContext(" + CommonUtils.MY_PACKAGE_NAME + ") SUCCEEDED -> " + viaCtx);
        } catch (Throwable t) {
            log("createPackageContext(" + CommonUtils.MY_PACKAGE_NAME + ") threw " + shortName(t));
        }

        Resources i18n = null;
        try {
            i18n = I18n.moduleResources(host);
            log("I18n.moduleResources -> " + i18n.getClass().getName()
                    + " nameMode=" + I18n.isNameMode());
        } catch (Throwable t) {
            log("I18n.moduleResources threw " + shortName(t));
        }

        probe("ctx ", viaCtx);
        probe("i18n", i18n);
        log("---- end resource diagnostics ----");
    }

    /** entry name + value for known ids: names identify WHICH table an id landed in. */
    private static void probe(String tag, Resources res) {
        if (res == null) return;
        int[] ids = {
                R.string.ig_dialog_title,        // expect "InstaEclipse 🌘"
                R.string.ig_dialog_subtitle,    // expect "Tap a section to configure"
                R.string.menu_feed,              // expect "Feed"
                R.string.feat_group_appearance,  // expect "Appearance"
                R.string.ig_dialog_close,       // expect "Close"
                R.string.feat_count_off,          // expect "Off" / "0 features"
                R.string.menu_chip_instagram,   // expect "Instagram %1$s"-ish
                R.string.version,                // expect a version string
        };
        for (int id : ids) {
            String entry;
            String value;
            try {
                entry = res.getResourceEntryName(id);
            } catch (Throwable t) {
                entry = "!" + shortName(t);
            }
            try {
                value = res.getString(id);
            } catch (Throwable t) {
                value = "!" + shortName(t);
            }
            log("[" + tag + "] 0x" + Integer.toHexString(id) + " entry=" + entry + " value=\"" + value + "\"");
        }
    }

    private static String dexPaths(ClassLoader cl) {
        StringBuilder sb = new StringBuilder();
        for (ClassLoader c = cl; c != null; c = c.getParent()) {
            sb.append("\n   ").append(c.getClass().getName());
            try {
                Object pathList = ps.reso.instaeclipse.compat.XposedHelpers.getObjectField(c, "pathList");
                Object[] elements = (Object[]) ps.reso.instaeclipse.compat.XposedHelpers.getObjectField(pathList, "dexElements");
                for (Object el : elements) {
                    Object p = ps.reso.instaeclipse.compat.XposedHelpers.getObjectField(el, "path");
                    sb.append("\n     dex: ").append(p);
                }
            } catch (Throwable ignored) {
                // Not a BaseDexClassLoader, or a vendor variant; class name above is all we get.
            }
        }
        return sb.toString();
    }

    private static String shortName(Throwable t) {
        String n = t.getClass().getName();
        return n.substring(n.lastIndexOf('.') + 1) + "(" + t.getMessage() + ")";
    }

    private static void log(String s) {
        android.util.Log.i("InstaEclipse", "(I18n diag) " + s);
    }
}
