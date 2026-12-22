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
 * Emoji packs shipped inside the module APK (assets/emoji/<id>.ttf, all under free licences, see
 * assets/emoji/LICENSES.txt). Picking one copies it into Instagram's files folder and points the
 * custom emoji font at it, so it renders through the same font-fallback path as a user's own file.
 */
public final class EmojiPacks {

    /** Pack ids, in menu order. The file is assets/emoji/<id>.ttf. */
    public static final String[] IDS = {"noto3d", "fluent3d", "twemoji", "blobmoji", "openmoji"};
    /** Display names (brand names, the same in every language). */
    public static final String[] NAMES = {"Noto 3D", "Fluent 3D", "Twemoji", "Blobmoji", "OpenMoji"};
    /** Short credit + licence per pack. */
    public static final String[] CREDITS = {
            "Google · SIL OFL 1.1", "Microsoft · MIT", "Twitter & contributors · CC BY 4.0",
            "C1710 · Apache 2.0", "HfG Schwäbisch Gmünd · CC BY-SA 4.0"};

    private static final String PREFIX = "ie_emoji_";

    private EmojiPacks() {}

    /** Index of the active pack, -1 when the phone's emoji are used, IDS.length for the user's own file. */
    public static int current() {
        if (!FeatureFlags.customEmojiEnabled) return -1;
        String p = FeatureFlags.customEmojiPath;
        if (p == null || p.isEmpty()) return -1;
        String name = new File(p).getName();
        for (int i = 0; i < IDS.length; i++) if (name.equals(PREFIX + IDS[i] + ".ttf")) return i;
        return IDS.length;
    }

    /** Copies the pack out of the module APK and makes it the emoji font. Runs off the main thread. */
    public static void apply(Activity act, int index, Runnable onDone, Runnable onFail) {
        String id = IDS[index];
        new Thread(() -> {
            boolean ok = install(act, id);
            act.runOnUiThread(ok ? onDone : onFail);
        }, "ie-emoji-pack").start();
    }

    private static boolean install(Context ctx, String id) {
        File dir = ctx.getFilesDir();
        File out = new File(dir, PREFIX + id + ".ttf");
        File tmp = new File(dir, PREFIX + id + ".tmp");
        try {
            try (InputStream in = open(ctx, "assets/emoji/" + id + ".ttf");
                 FileOutputStream fo = new FileOutputStream(tmp)) {
                if (in == null) return false;
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            }
            if (Typeface.createFromFile(tmp) == null || !tmp.renameTo(out)) return false;
            // Only the chosen pack is kept: the others are a few MB each.
            File[] old = dir.listFiles((d, n) -> n.startsWith(PREFIX) && !n.equals(out.getName()));
            if (old != null) for (File f : old) f.delete();
            FeatureFlags.customEmojiPath = out.getAbsolutePath();
            FeatureFlags.customEmojiEnabled = true;
            SettingsManager.saveAllFlags();
            ModuleLog.line("(InstaEclipse | Emoji) pack set: " + id);
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Emoji) pack " + id + " failed: " + t);
            return false;
        } finally {
            tmp.delete();
        }
    }

    /** Opens an asset of the module APK; the host context's assets are Instagram's under LSPatch. */
    private static InputStream open(Context ctx, String entryName) throws Exception {
        String source = ps.reso.instaeclipse.Xposed.Module.moduleSourceDir;
        if (source != null) {
            try {
                java.util.zip.ZipFile zip = new java.util.zip.ZipFile(source);
                java.util.zip.ZipEntry e = zip.getEntry(entryName);
                if (e != null) {
                    InputStream in = zip.getInputStream(e);
                    return new java.io.FilterInputStream(in) {
                        @Override public void close() throws java.io.IOException {
                            try { super.close(); } finally { zip.close(); }
                        }
                    };
                }
                zip.close();
            } catch (Throwable ignored) {
                // Not a zip (directory install); try the installed module below.
            }
        }
        Context mod = ctx.createPackageContext(ps.reso.instaeclipse.utils.core.CommonUtils.MY_PACKAGE_NAME,
                Context.CONTEXT_IGNORE_SECURITY);
        return mod.getAssets().open(entryName.substring("assets/".length()));
    }
}
