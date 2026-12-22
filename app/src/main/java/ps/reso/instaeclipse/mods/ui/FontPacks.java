package ps.reso.instaeclipse.mods.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Text fonts shipped inside the module APK (assets/fonts/<id>.ttf, all SIL OFL 1.1, see
 * assets/fonts/LICENSES.txt). Picking one copies it into Instagram's files folder and points the
 * custom font at it, so it goes through the same path as a user's own font file.
 */
public final class FontPacks {

    /** Font ids, in menu order. The file is assets/fonts/<id>.ttf. */
    public static final String[] IDS = {"inter", "poppins", "dmsans", "manrope", "nunito", "lexend",
            "outfit", "quicksand", "comfortaa", "playfairdisplay", "caveat"};
    /** Display names (font names, the same in every language). */
    public static final String[] NAMES = {"Inter", "Poppins", "DM Sans", "Manrope", "Nunito", "Lexend",
            "Outfit", "Quicksand", "Comfortaa", "Playfair Display", "Caveat"};
    /** Short credit + licence per font. */
    public static final String[] CREDITS = {
            "Rasmus Andersson · SIL OFL 1.1", "Indian Type Foundry · SIL OFL 1.1", "Colophon · SIL OFL 1.1",
            "Mikhail Sharanda · SIL OFL 1.1", "Vernon Adams · SIL OFL 1.1", "Bonnie Shaver-Troup · SIL OFL 1.1",
            "Rodrigo Fuenzalida · SIL OFL 1.1", "Andrew Paglinawan · SIL OFL 1.1", "Johan Aakerlund · SIL OFL 1.1",
            "Claus Eggers Sørensen · SIL OFL 1.1", "Impallari Type · SIL OFL 1.1"};

    private static final String PREFIX = "ie_font_";

    private FontPacks() {}

    /** Index of the active font, -1 for the phone's font, IDS.length for the user's own file. */
    public static int current() {
        if (!FeatureFlags.customFontEnabled) return -1;
        String p = FeatureFlags.customFontPath;
        if (p == null || p.isEmpty()) return -1;
        String name = new File(p).getName();
        for (int i = 0; i < IDS.length; i++) if (name.equals(PREFIX + IDS[i] + ".ttf")) return i;
        return IDS.length;
    }

    /** Copies the font out of the module APK and makes it the custom font. Runs off the main thread. */
    public static void apply(Activity act, int index, Runnable onDone, Runnable onFail) {
        String id = IDS[index];
        new Thread(() -> {
            boolean ok = install(act, id);
            act.runOnUiThread(ok ? onDone : onFail);
        }, "ie-font-pack").start();
    }

    private static boolean install(Context ctx, String id) {
        File dir = ctx.getFilesDir();
        File out = new File(dir, PREFIX + id + ".ttf");
        File tmp = new File(dir, PREFIX + id + ".tmp");
        try {
            try (InputStream in = EmojiPacks.open(ctx, "assets/fonts/" + id + ".ttf");
                 FileOutputStream fo = new FileOutputStream(tmp)) {
                if (in == null) return false;
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            }
            if (Typeface.createFromFile(tmp) == null || !tmp.renameTo(out)) return false;
            File[] old = dir.listFiles((d, n) -> n.startsWith(PREFIX) && !n.equals(out.getName()));
            if (old != null) for (File f : old) f.delete();
            FeatureFlags.customFontPath = out.getAbsolutePath();
            FeatureFlags.customFontEnabled = true;
            SettingsManager.saveAllFlags();
            ModuleLog.line("(InstaEclipse | Font) built-in font set: " + id);
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Font) built-in font " + id + " failed: " + t);
            return false;
        } finally {
            tmp.delete();
        }
    }
}
