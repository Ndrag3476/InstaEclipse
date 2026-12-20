package ps.reso.instaeclipse.utils.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Instagram -> companion half of the settings sync: decides which of Instagram's settings
 * ({@code instaeclipse_prefs}) go into the companion's copy ({@code instaeclipse_cache}).
 *
 * <p>Mirror image of {@link CompanionSync#pull}: a companion value is still "pending" (newer than
 * anything Instagram has) when its {@code __ts_<key>} stamp is newer than both Instagram's last
 * in-app change ({@code __igts_<key>}) and the last companion value Instagram applied
 * ({@code __applied_<key>}). Pending companion values are kept; for every other key Instagram's
 * value is the effective one and replaces the companion's. So an older value never overwrites a
 * newer one in either direction.
 *
 * <p>Pure Java (no Android) so it can be unit tested.
 */
public final class PrefsMerge {

    static final String TS = "__ts_";
    static final String IG_TS = "__igts_";
    static final String APPLIED = "__applied_";

    /** Keys that are never copied to the companion (secrets and IPC/bookkeeping extras). */
    static final Set<String> EXCLUDED = new HashSet<>(Arrays.asList(
            "lockDirectPasscode", "lockDirectSalt", IpcSecurity.EXTRA_NONCE, "pathJustSetLocally",
            CommonUtils.EXTRA_FRAMEWORK, CommonUtils.EXTRA_OTA,
            SupportMemory.EXTRA_BUILD, SupportMemory.EXTRA_UNSUPPORTED));

    private PrefsMerge() {}

    /** In the companion's settings: what it last sent for a key, and whose settings it shows. */
    static final String SENT = "__sent_", SHOWN = "__shown";

    /**
     * The companion's settings as {@code pkg} may read them straight from its file: where they show
     * another Instagram, what that one changed is replaced by what the companion sent.
     */
    public static Map<String, Object> readableBy(String pkg, Map<String, ?> companion) {
        Map<String, Object> out = stampsFor(pkg, companion, java.util.Collections.emptyMap(), new java.util.HashMap<>());
        Object shown = companion.get(SHOWN);
        if (!(shown instanceof String) || shown.equals(pkg)) return out;
        for (Map.Entry<String, ?> e : companion.entrySet()) {
            String key = e.getKey();
            // Sent to one Instagram: the file has no record of what, and the value shown may be the
            // other one's by now. Better not taken than taken wrong.
            if (key.startsWith(TO)) out.remove(TS + key.substring(TO.length()));
            else if (key.startsWith(SENT) && !companion.containsKey(TO + key.substring(SENT.length())))
                out.put(key.substring(SENT.length()), e.getValue());
        }
        return out;
    }

    /**
     * In the companion's settings: the Instagram the last change of a key was sent to, when several
     * are on the phone. Without it the change went to all of them.
     */
    static final String TO = "__to_";

    /**
     * The companion's settings with the {@code __ts_} stamps as {@code pkg} should see them: a change
     * the companion sent to another Instagram is not one for {@code pkg} (it would apply it, and with
     * a theme restart), while one sent to {@code pkg} itself ({@code own}: values and their stamps)
     * is, even after the companion went on to show another Instagram. Values are left as they are;
     * those of {@code pkg}'s own changes that now carry the stamp are put in {@code ownSent}.
     */
    public static Map<String, Object> stampsFor(String pkg, Map<String, ?> companion, Map<String, ?> own,
                                                Map<String, Object> ownSent) {
        Map<String, Object> out = new java.util.HashMap<>(companion);
        for (Map.Entry<String, ?> e : companion.entrySet())
            if (e.getKey().startsWith(TO) && !pkg.equals(e.getValue())) out.remove(TS + e.getKey().substring(TO.length()));
        for (Map.Entry<String, ?> e : own.entrySet()) {
            String key = e.getKey();
            if (key.startsWith(TS) || !isSharedSetting(key, e.getValue())) continue;
            long ts = stamp(own, TS + key), now = stamp(out, TS + key);
            // Equal: the last change of the key, sent to pkg. The companion may show another
            // Instagram's value for it by now, so what was sent is kept too.
            if (ts <= 0 || ts < now || ts == now && !pkg.equals(companion.get(TO + key))) continue;
            out.put(TS + key, ts);
            ownSent.put(key, e.getValue());
        }
        return out;
    }

    /** True for a setting Instagram may share with the companion. */
    public static boolean isSharedSetting(String key, Object value) {
        if (key == null || key.startsWith("__") || EXCLUDED.contains(key)) return false;
        return value instanceof Boolean || value instanceof Integer || value instanceof String;
    }

    /** Cap on entries in one companion -> Instagram pull (payload size limit). */
    public static final int MAX_PULL_ENTRIES = 2000;
    /** Longest string value sent in a pull; longer values are dropped, not truncated. */
    public static final int MAX_PULL_STRING_CHARS = 8192;

    /**
     * True for an entry the companion may export to Instagram: a shared setting (never a secret
     * such as the lock passcode/salt) or the companion's {@code __ts_} stamp of a shared setting.
     */
    public static boolean isCompanionExport(String key, Object value) {
        if (key != null && key.startsWith(TS)) {
            String k = key.substring(TS.length());
            return value instanceof Long && !k.isEmpty() && !k.startsWith("__") && !EXCLUDED.contains(k);
        }
        if (!isSharedSetting(key, value)) return false;
        return !(value instanceof String) || ((String) value).length() <= ("spoofAvatar".equals(key)
                ? ps.reso.instaeclipse.utils.profile.SpoofAvatar.MAX_CHARS : MAX_PULL_STRING_CHARS);
    }

    /**
     * The companion's export for a pull: {@link #isCompanionExport} entries in key order, at most
     * {@link #MAX_PULL_ENTRIES}. A stamp is only exported together with its value.
     */
    public static java.util.LinkedHashMap<String, Object> exportForInstagram(Map<String, ?> cache) {
        java.util.LinkedHashMap<String, Object> out = new java.util.LinkedHashMap<>();
        if (cache == null) return out;
        java.util.TreeMap<String, Object> sorted = new java.util.TreeMap<>();
        for (Map.Entry<String, ?> e : cache.entrySet()) {
            if (e.getKey() != null) sorted.put(e.getKey(), e.getValue());
        }
        for (Map.Entry<String, Object> e : sorted.entrySet()) {
            String k = e.getKey();
            if (k.startsWith(TS) || !isCompanionExport(k, e.getValue())) continue;
            Object stamp = sorted.get(TS + k);
            int need = isCompanionExport(TS + k, stamp) ? 2 : 1;
            if (out.size() + need > MAX_PULL_ENTRIES) break;
            out.put(k, e.getValue());
            if (need == 2) out.put(TS + k, stamp);
        }
        return out;
    }

    /** True for the stamps Instagram sends along with its settings. */
    public static boolean isSharedStamp(String key, Object value) {
        return key != null && value instanceof Long
                && (key.startsWith(IG_TS) || key.startsWith(APPLIED));
    }

    /**
     * Returns the settings from {@code instagram} (values plus their {@code __igts_} /
     * {@code __applied_} stamps) that should be written into {@code companion}.
     */
    public static Map<String, Object> select(Map<String, ?> instagram, Map<String, ?> companion) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (instagram == null) return out;
        for (Map.Entry<String, ?> entry : instagram.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (!isSharedSetting(key, value)) continue;
            Object current = companion != null ? companion.get(key) : null;
            if (Objects.equals(current, value)) continue;
            long companionTs = stamp(companion, TS + key);
            if (companionTs > stamp(instagram, IG_TS + key)
                    && companionTs > stamp(instagram, APPLIED + key)) {
                continue; // newer companion change Instagram hasn't applied yet
            }
            out.put(key, value);
        }
        return out;
    }

    /**
     * What to change in {@code companion} so that it shows {@code instagram}'s settings: {@link #select},
     * plus what only matters with several Instagrams on the phone. A null value means remove.
     *
     * @param sent   what the companion itself last sent, when {@code companion} showed another Instagram
     *               until now: a change this one hasn't applied yet is shown as it was sent. Else empty
     * @param others settings other Instagrams have; one this Instagram never saved is at its default here
     */
    public static Map<String, Object> follow(Map<String, ?> instagram, Map<String, ?> companion,
                                             Map<String, ?> sent, Set<String> others) {
        Map<String, Object> out = select(instagram, companion);
        for (Map.Entry<String, ?> entry : companion.entrySet()) {
            String key = entry.getKey();
            if (out.containsKey(key) || !isSharedSetting(key, entry.getValue())) continue;
            long ts = stamp(companion, TS + key);
            if (ts > stamp(instagram, IG_TS + key) && ts > stamp(instagram, APPLIED + key)) {
                Object value = sent.get(key);
                if (isSharedSetting(key, value) && !value.equals(entry.getValue())) out.put(key, value);
            } else if (!instagram.containsKey(key) && others.contains(key)) {
                out.put(key, null);
            }
        }
        unionSeen(out, instagram, companion);
        return out;
    }

    /** The seen "New" pills only ever grow: both sides' sets together, whatever the stamps say. */
    static void unionSeen(Map<String, Object> out, Map<String, ?> instagram, Map<String, ?> companion) {
        String key = ps.reso.instaeclipse.utils.feature.NewSeen.KEY;
        out.remove(key);
        Object c = companion == null ? null : companion.get(key);
        Object i = instagram == null ? null : instagram.get(key);
        String have = c instanceof String ? (String) c : "";
        String merged = ps.reso.instaeclipse.utils.feature.NewSeen.merge(have, i instanceof String ? (String) i : "");
        if (!merged.equals(have)) out.put(key, merged);
    }

    static long stamp(Map<String, ?> map, String key) {
        if (map == null) return 0;
        Object v = map.get(key);
        return v instanceof Long ? (Long) v : 0;
    }
}
