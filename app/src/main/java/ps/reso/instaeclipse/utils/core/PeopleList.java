package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.ota.SignedFile;

/**
 * Contributors, thanks and supporters. The app carries {@code assets/people.json}; a newer copy of the
 * same file, signed with the update key, is fetched once after each new app version or over-the-air
 * update. Nothing is asked in between, and without a usable copy the built-in one is shown.
 */
public final class PeopleList {
    static final String NAME = "people.json";
    private static final int MAX_BYTES = 128 * 1024;
    private static final String DONE_FOR = "people_for";
    /** One try in each run of the app: without internet the next start tries again. */
    private static final AtomicBoolean tried = new AtomicBoolean();

    interface Source { @NonNull InputStream open() throws IOException; }

    private PeopleList() { }

    /** The newer of the built-in and the fetched list. Never fails: a thank-you must not stop the app. */
    @NonNull
    public static JSONObject load(@NonNull Context ctx) { return load(ctx, BuildConfig.OTA_KEY); }

    @VisibleForTesting
    static JSONObject load(Context ctx, String keys) {
        JSONObject own = null, got = null;
        try (InputStream in = ctx.getAssets().open(NAME)) {
            own = parse(SignedFile.read(in, MAX_BYTES));
        } catch (IOException | JSONException ignored) { }
        try {
            File f = file(ctx);
            if (f.exists()) got = parse(SignedFile.open(Files.readAllBytes(f.toPath()), keys));
        } catch (Exception ignored) { }
        if (own == null) own = new JSONObject();
        return got != null && got.optLong("updated") > own.optLong("updated") ? got : own;
    }

    /** Call when the running update is known. Returns at once; a new list shows the next time a screen is built. */
    public static void refresh(@NonNull Context ctx) {
        Context app = ctx.getApplicationContext();
        if (!BuildConfig.OTA_URL.startsWith("https://") || !due(app) || !tried.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                fetch(app, () -> SignedFile.download(NAME), BuildConfig.OTA_KEY);
            } catch (Exception e) {
                android.util.Log.i("InstaEclipse", "people list: " + e);
            }
        }, "ie-people").start();
    }

    static boolean due(Context ctx) { return prefs(ctx).getLong(DONE_FOR, 0) < CompanionPrefs.build(ctx); }

    @VisibleForTesting
    static void fetch(Context ctx, Source source, String keys) throws Exception {
        long build = CompanionPrefs.build(ctx);
        try {
            byte[] file = SignedFile.read(source.open(), MAX_BYTES);
            JSONObject fresh = parse(SignedFile.open(file, keys));
            if (fresh.optLong("updated") > load(ctx, keys).optLong("updated")) {
                File tmp = new File(ctx.getFilesDir(), NAME + ".tmp");
                Files.write(tmp.toPath(), file);
                Files.move(tmp.toPath(), file(ctx).toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (FileNotFoundException nothingPublished) { }
        prefs(ctx).edit().putLong(DONE_FOR, build).apply();
    }

    /** The same key signs the list of updates, so each file says what it is. */
    private static JSONObject parse(@Nullable byte[] json) throws JSONException {
        JSONObject o = new JSONObject(new String(json, StandardCharsets.UTF_8));
        if (!"people".equals(o.optString("kind")) || o.optLong("updated") <= 0 || o.optJSONArray("contributors") == null)
            throw new JSONException("not a people list");
        return o;
    }

    private static File file(Context ctx) { return new File(ctx.getFilesDir(), NAME); }

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences("ota_seen", Context.MODE_PRIVATE); }
}
