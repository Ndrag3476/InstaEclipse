package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import ps.reso.instaeclipse.utils.ipc.ModuleReplies;

/**
 * Keeps the settings of several Instagrams apart in the companion. Each one has its own settings,
 * but the companion shows one set ({@code instaeclipse_cache}). That set follows the Instagram picked
 * on Home; what the others report is only remembered here, so it is there when one of them is picked.
 * A change made in the companion still goes to all of them.
 *
 * <p>Also remembers what the companion last sent for each setting. The value in the shown set can
 * since have been changed in the picked Instagram, and another one must not get that instead.
 *
 * <p>Companion process only. Not part of backups: every Instagram reports again when it starts.
 */
public final class InstagramCopies {
    static final String FILE = "instagram_copies";
    private static final String SENT = "sent|";
    private static final String FOLLOWING = "following";

    /** Held for every read-decide-write on the shown set. */
    static final Object LOCK = new Object();

    private InstagramCopies() { }

    /** {@code pkg} reported its settings. Returns how many of the shown ones changed. */
    public static int received(@NonNull Context ctx, @NonNull String pkg, @Nullable Bundle message) {
        if (message == null) return 0;
        Map<String, Object> settings = new HashMap<>();
        boolean real = false;
        for (String key : message.keySet()) {
            Object v = message.get(key);
            if (!PrefsMerge.isSharedSetting(key, v) && !PrefsMerge.isSharedStamp(key, v)) continue;
            settings.put(key, v);
            real |= ModuleReplies.isPreferenceValue(key, v);
        }
        // An error, or an answer without settings (framework too old), says nothing about them.
        return real ? received(ctx, pkg, settings) : 0;
    }

    static int received(Context ctx, String pkg, Map<String, Object> settings) {
        synchronized (LOCK) {
            SharedPreferences store = store(ctx);
            SharedPreferences.Editor e = store.edit();
            for (String old : store.getAll().keySet())
                if (old.startsWith(pkg + "|") && !settings.containsKey(old.substring(pkg.length() + 1))) e.remove(old);
            for (Map.Entry<String, Object> s : settings.entrySet()) put(e, pkg + "|" + s.getKey(), s.getValue());
            e.commit();

            String picked = CommonUtils.activeInstagramPackage(ctx);
            // When the picked one never reported, InstaEclipse may only be in the other: show that one.
            if (!pkg.equals(picked) && !part(store, picked + "|").isEmpty()) return showPicked(ctx);
            return show(ctx, pkg);
        }
    }

    /** After another Instagram was picked (or the picked one is gone): shows its settings if they are known. */
    public static int showPicked(@NonNull Context ctx) {
        synchronized (LOCK) {
            String picked = CommonUtils.activeInstagramPackage(ctx);
            SharedPreferences store = store(ctx);
            if (picked.equals(store.getString(FOLLOWING, null)) || part(store, picked + "|").isEmpty()) return 0;
            return show(ctx, picked);
        }
    }

    private static int show(Context ctx, String pkg) {
        SharedPreferences store = store(ctx);
        Set<String> others = new HashSet<>();
        for (String other : CommonUtils.SUPPORTED_PACKAGES)
            if (!other.equals(pkg)) others.addAll(part(store, other + "|").keySet());
        String before = store.getString(FOLLOWING, null);
        SharedPreferences cache = CommonUtils.companionCache(ctx);
        Map<String, Object> changes = PrefsMerge.follow(part(store, pkg + "|"), cache.getAll(),
                pkg.equals(before) ? Collections.emptyMap() : part(store, SENT), others);
        if (!changes.isEmpty()) {
            SharedPreferences.Editor e = cache.edit();
            for (Map.Entry<String, Object> c : changes.entrySet()) put(e, c.getKey(), c.getValue());
            e.commit();
        }
        if (!pkg.equals(before)) store.edit().putString(FOLLOWING, pkg).commit();
        if (!pkg.equals(cache.getString(PrefsMerge.SHOWN, null))) {
            SharedPreferences.Editor e = cache.edit().putString(PrefsMerge.SHOWN, pkg);
            for (Map.Entry<String, Object> s : part(store, SENT).entrySet()) put(e, PrefsMerge.SENT + s.getKey(), s.getValue());
            e.commit();
        }
        return changes.size();
    }

    /** What {@code pkg} may take over from the companion. */
    static Map<String, Object> exportFor(@NonNull Context ctx, @NonNull String pkg) {
        synchronized (LOCK) {
            SharedPreferences store = store(ctx);
            Map<String, Object> all = new HashMap<>(CommonUtils.companionCache(ctx).getAll());
            String shown = store.getString(FOLLOWING, null);
            if (shown != null && !shown.equals(pkg)) all.putAll(part(store, SENT));
            return PrefsMerge.exportForInstagram(all);
        }
    }

    /** The companion sent {@code value} to every Instagram. Call with {@link #LOCK} held. */
    static void sent(Context ctx, String key, Object value) {
        SharedPreferences.Editor e = store(ctx).edit();
        put(e, SENT + key, value);
        e.commit();
        // Also in the shown set: an Instagram that can't ask the companion reads that file itself.
        SharedPreferences.Editor shown = CommonUtils.companionCache(ctx).edit();
        put(shown, PrefsMerge.SENT + key, value);
        shown.commit();
    }

    private static Map<String, Object> part(SharedPreferences store, String prefix) {
        Map<String, Object> out = new HashMap<>();
        for (Map.Entry<String, ?> e : store.getAll().entrySet())
            if (e.getKey().startsWith(prefix)) out.put(e.getKey().substring(prefix.length()), e.getValue());
        return out;
    }

    private static void put(SharedPreferences.Editor e, String key, @Nullable Object v) {
        if (v == null) e.remove(key);
        else if (v instanceof Boolean) e.putBoolean(key, (Boolean) v);
        else if (v instanceof Integer) e.putInt(key, (Integer) v);
        else if (v instanceof Long) e.putLong(key, (Long) v);
        else if (v instanceof String) e.putString(key, (String) v);
    }

    private static SharedPreferences store(Context ctx) {
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }
}
