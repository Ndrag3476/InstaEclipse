package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import ps.reso.instaeclipse.utils.ipc.ModuleReplies;

/**
 * Keeps the settings of several Instagrams apart in the companion. Each one has its own settings,
 * but the companion shows one set ({@code instaeclipse_cache}). That set follows the Instagram picked
 * on Home; what the others report is only remembered here, so it is there when one of them is picked.
 * A change made in the companion goes to the picked one only, once more than one has reported (with
 * one, to all of them as before): the others neither get it live nor take it over later, so a theme
 * colour picked for one doesn't restart and recolour the other.
 *
 * <p>Also remembers what the companion last sent for each setting, and to which Instagram. The value
 * in the shown set can since have been changed in the picked Instagram, and another one must not get
 * that instead.
 *
 * <p>Companion process only. Not part of backups: every Instagram reports again when it starts.
 */
public final class InstagramCopies {
    static final String FILE = "instagram_copies";
    private static final String SENT = "sent|";
    private static final String FOLLOWING = "following";
    /** {@code to|<pkg>|<key>}: what was sent to that Instagram alone, with its {@code __ts_} stamp. */
    private static final String TO = "to|";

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
        Map<String, ?> all = cache.getAll();
        Map<String, Object> sent = new HashMap<>();
        if (!pkg.equals(before))
            for (Map.Entry<String, Object> s : part(store, SENT).entrySet())
                if (!all.containsKey(PrefsMerge.TO + s.getKey())) sent.put(s.getKey(), s.getValue());
        Map<String, Object> view = PrefsMerge.stampsFor(pkg, all, part(store, TO + pkg + "|"), sent);
        Map<String, Object> changes = PrefsMerge.follow(part(store, pkg + "|"), view, sent, others);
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
            Map<String, ?> cache = CommonUtils.companionCache(ctx).getAll();
            Map<String, Object> own = new HashMap<>();
            Map<String, Object> all = PrefsMerge.stampsFor(pkg, cache, part(store, TO + pkg + "|"), own);
            String shown = store.getString(FOLLOWING, null);
            boolean other = shown != null && !shown.equals(pkg);
            if (other)
                for (Map.Entry<String, Object> s : part(store, SENT).entrySet())
                    if (!cache.containsKey(PrefsMerge.TO + s.getKey())) all.put(s.getKey(), s.getValue());
            for (Map.Entry<String, Object> s : own.entrySet()) {
                String ts = PrefsMerge.TS + s.getKey();
                // The shown one's latest change is in the shown set as it has it now.
                if (other || !java.util.Objects.equals(cache.get(ts), all.get(ts))) all.put(s.getKey(), s.getValue());
            }
            return PrefsMerge.exportForInstagram(all);
        }
    }

    /**
     * Where a setting the companion sends goes: null for every Instagram while at most one has
     * reported (one Instagram, or the others never ran with InstaEclipse), else the picked one.
     */
    @Nullable
    static String target(@NonNull Context ctx) {
        synchronized (LOCK) {
            SharedPreferences store = store(ctx);
            int known = 0;
            for (String pkg : CommonUtils.SUPPORTED_PACKAGES)
                if (!part(store, pkg + "|").isEmpty() && ++known > 1) return CommonUtils.activeInstagramPackage(ctx);
            return null;
        }
    }

    /**
     * The companion sent {@code value} (stamped {@code ts}) to {@code to}, or to every Instagram when
     * null. Call with {@link #LOCK} held.
     */
    static void sent(Context ctx, String key, Object value, long ts, @Nullable String to) {
        SharedPreferences.Editor e = store(ctx).edit();
        // Also in the shown set: an Instagram that can't ask the companion reads that file itself.
        SharedPreferences.Editor shown = CommonUtils.companionCache(ctx).edit();
        if (to == null) {
            put(e, SENT + key, value);
            put(shown, PrefsMerge.SENT + key, value);
            shown.remove(PrefsMerge.TO + key);
        } else {
            put(e, TO + to + "|" + key, value);
            e.putLong(TO + to + "|" + PrefsMerge.TS + key, ts);
            shown.putString(PrefsMerge.TO + key, to);
        }
        e.commit();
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
