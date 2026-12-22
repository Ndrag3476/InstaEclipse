package ps.reso.instaeclipse.ota;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.net.ConnectivityManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

import ps.reso.instaeclipse.BuildConfig;

/**
 * Over-the-air updates. An update is this module's own APK without the parts Instagram doesn't
 * need, so it brings its hooks, menu, texts and pictures along. The copy in the installed app picks
 * it, checks it and loads it; whatever goes wrong, the installed app's own code runs instead.
 *
 * <p>Loader side (always the installed app's copy): {@link #pick}, {@link #watch}.
 * Either side: {@link #available}, {@link #setEnabled}, {@link #ownBuild}.
 */
public final class Ota {
    /** What the loader offers an update. Raise it when {@link HostBridge} or {@code Boot.startUpdate} gains something. */
    public static final int LOADER = 1;
    private static final String TAG = "InstaEclipse";
    /**
     * Instagram has to stay up this long for a start to count as good. Longer than the hooks need on
     * the first start after an update (about 40 s), and longer than the check for a newer list.
     */
    private static final long SURVIVE_MS = 75_000;
    /** Before Android 11 only an end before this counts as a crash, see {@link OtaStore#beginTry}. */
    private static final long SETTLE_MS = 10_000;
    private static final long CHECK_AFTER_MS = 20_000;
    /** Debug builds only: `setprop debug.instaeclipse.ota 1` reads updates from here. */
    private static final String DEBUG_DIR = "/data/local/tmp/ie-ota";

    /** An update's last start ended badly: look for a newer list right away. */
    private static volatile boolean urgent;

    private Ota() {}

    /** False while this build has no address or no key: nothing is then asked for or loaded. */
    public static boolean available() {
        return !BuildConfig.OTA_KEY.isEmpty() && (BuildConfig.OTA_URL.startsWith("https://") || BuildConfig.DEBUG);
    }

    /**
     * A tester build (debug or preview, not an update itself). It always carries the newest code of
     * the testing branch, and every one says 1.0.0 (101): an update for the release would replace
     * it in a patched Instagram, so a new test build could never be tried. It runs its own code.
     */
    public static boolean testBuild() {
        return BuildConfig.OTA_NUMBER == 0 && !"release".equals(BuildConfig.BUILD_TYPE);
    }

    /** Updates from a folder on the phone, for testing the updater itself (debug builds only). */
    private static boolean localTest() {
        return BuildConfig.DEBUG && "1".equals(property("debug.instaeclipse.ota"));
    }

    public static long ownBuild() { return BuildConfig.VERSION_CODE * (long) OtaManifest.NUMBERS + BuildConfig.OTA_NUMBER; }

    /** The user's switch, kept as a file because the loader runs before settings can be read. */
    public static void setEnabled(Context ctx, boolean on) {
        if (available()) new OtaStore(ctx.getApplicationInfo().dataDir).setEnabled(on);
    }

    /** Before the module restarts Instagram itself, so that isn't taken for a crash. */
    public static void restarting(Context ctx) {
        if (!available()) return;
        try { new OtaStore(ctx.getApplicationInfo().dataDir).survived(); } catch (IOException ignored) { }
    }

    /** A checked update to run. */
    public static final class Picked {
        public final File apk;
        public final long build;
        private final OtaStore store;

        private Picked(File apk, long build, OtaStore store) { this.apk = apk; this.build = build; this.store = store; }

        /** It couldn't be started: never try this one again. */
        public void broken(Throwable why) {
            log(OtaManifest.name(build) + " couldn't start, using the installed version: " + why);
            try { store.markBad(build); } catch (IOException ignored) { }
        }
    }

    /** The update to run in this process, or null for the installed app's own code. */
    public static Picked pick(ApplicationInfo host) {
        if (!available()) return null;
        try {
            OtaStore store = new OtaStore(host.dataDir);
            if (!store.enabled() || !store.manifestFile().isFile()) return null;
            if (testBuild() && !localTest()) {
                log("test build " + BuildConfig.GIT_SHA + ": updates skipped, running its own code");
                return null;
            }
            OtaManifest m = OtaManifest.open(store.manifestBytes(), BuildConfig.OTA_KEY);
            if (m.serial < store.get("serial")) return null;
            // The newest may still be waiting for Wi-Fi; the one before it keeps running meanwhile.
            java.util.Set<Long> skip = store.bad();
            OtaManifest.Update u;
            while ((u = m.best(ownBuild(), LOADER, version(host), skip)) != null && !store.holds(u)) skip.add(u.build);
            if (u == null) return null;
            OtaStore.Try t = store.beginTry(u.build, android.os.Process.myPid(), System.currentTimeMillis(), OtaExits.of(host.packageName));
            urgent = t != OtaStore.Try.GO;
            if (t == OtaStore.Try.GIVE_UP) {
                log(OtaManifest.name(u.build) + " kept crashing Instagram; using the installed version");
                return null;
            }
            return new Picked(store.apk(u), u.build, store);
        } catch (Throwable t) {
            log("updates skipped: " + t);
            return null;
        }
    }

    /** After the start: notes that Instagram survived, then looks for something newer. */
    public static void watch(ApplicationInfo host, Picked running) {
        if (!available()) return;
        OtaStore store = new OtaStore(host.dataDir);
        Handler main = new Handler(Looper.getMainLooper());
        if (running != null) {
            main.postDelayed(() -> {
                try { store.settled(running.build); } catch (IOException ignored) { }
            }, SETTLE_MS);
            main.postDelayed(() -> {
                try { store.survived(); } catch (IOException ignored) { }
            }, SURVIVE_MS);
        }
        Runnable look = () -> {
            Thread t = new Thread(() -> check(store, host, running == null ? 0 : running.build), "ie-ota");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        };
        // It may crash again before 20 s are over, so ask first what to do about it.
        if (urgent) look.run();
        else main.postDelayed(look, CHECK_AFTER_MS);
    }

    private static void check(OtaStore store, ApplicationInfo host, long running) {
        try {
            if (!store.enabled()) return;
            boolean local = localTest();
            if (testBuild() && !local) return;
            if (!local && !BuildConfig.OTA_URL.startsWith("https://")) return;
            OtaCheck.Source source = local ? n -> new FileInputStream(new File(DEBUG_DIR, n)) : SignedFile::download;
            OtaCheck check = new OtaCheck(store, source, BuildConfig.OTA_KEY, LOADER);
            long now = System.currentTimeMillis();
            if (!local && !check.due(now, urgent)) return;
            log("updates: " + check.run(now, ownBuild(), running, version(host), () -> local || !metered()));
        } catch (Throwable t) {
            log("updates: " + t);
        }
    }

    /** Unknown counts as metered. Waits for Instagram's Application, which an urgent check can be ahead of. */
    @android.annotation.SuppressLint("MissingPermission") // runs inside Instagram, which has the permission
    private static boolean metered() {
        try {
            Context ctx = null;
            for (int i = 0; i < 20; i++) {
                ctx = (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                if (ctx != null) break;
                Thread.sleep(250);
            }
            return ctx.getSystemService(ConnectivityManager.class).isActiveNetworkMetered();
        } catch (Throwable t) {
            return true;
        }
    }

    /** Instagram's versionCode without a Context, or 0. */
    private static long version(ApplicationInfo host) {
        for (String f : new String[] { "longVersionCode", "versionCode" }) {
            try { return ((Number) ApplicationInfo.class.getField(f).get(host)).longValue(); } catch (Throwable ignored) { }
        }
        return 0;
    }

    private static String property(String key) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, key);
        } catch (Throwable t) {
            return "";
        }
    }

    static void log(String s) { Log.i(TAG, "(InstaEclipse | OTA) " + s); }
}
