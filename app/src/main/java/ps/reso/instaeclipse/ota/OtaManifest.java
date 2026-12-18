package ps.reso.instaeclipse.ota;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The signed list of over-the-air updates, see {@link SignedFile}.
 */
final class OtaManifest {
    static final int MAX_BYTES = 256 * 1024;
    static final long MAX_UPDATE_BYTES = 64L * 1024 * 1024;

    static final int NUMBERS = 100_000;

    /** "OTA 1": unique on its own, because OTA numbers never start over. */
    static String name(long build) { return OtaVersion.name((int) (build % NUMBERS)); }

    static String fileName(long build) { return "ota-" + build % NUMBERS + ".apk"; }

    static final class Update {
        /** versionCode * {@link #NUMBERS} + OTA number, so a newer app always beats updates for an older one. */
        final long build;
        final int minLoader;
        final long igMin, igMax;
        final long size;
        final String sha256;

        Update(JSONObject o) throws JSONException {
            build = o.getLong("build");
            minLoader = o.getInt("minLoader");
            igMin = o.optLong("igMin", 0);
            igMax = o.optLong("igMax", Long.MAX_VALUE);
            size = o.getLong("size");
            sha256 = o.getString("sha256");
            if (build <= 0 || size <= 0 || size > MAX_UPDATE_BYTES || !sha256.matches("[0-9a-f]{64}"))
                throw new JSONException("bad update entry");
        }

        /** Never taken from the manifest: the name can only be this. */
        String fileName() { return OtaManifest.fileName(build); }

        /** {@code ig} is 0 when Instagram's version couldn't be read; a limited update is then skipped. */
        boolean fits(int loader, long ig) {
            if (minLoader > loader) return false;
            boolean limited = igMin > 0 || igMax != Long.MAX_VALUE;
            return !limited || (ig > 0 && ig >= igMin && ig <= igMax);
        }
    }

    /** Goes up with every publish; an older list is refused. */
    final long serial;
    final List<Update> updates = new ArrayList<>();
    final Set<Long> blocked = new HashSet<>();

    private OtaManifest(JSONObject o) throws JSONException {
        if (o.getInt("schema") != 1) throw new JSONException("unknown schema");
        if (!"ps.reso.instaeclipse".equals(o.getString("app"))) throw new JSONException("another app's list");
        serial = o.getLong("serial");
        if (serial <= 0) throw new JSONException("bad serial");
        JSONArray u = o.getJSONArray("updates");
        for (int i = 0; i < u.length(); i++) updates.add(new Update(u.getJSONObject(i)));
        JSONArray b = o.optJSONArray("blocked");
        for (int i = 0; b != null && i < b.length(); i++) blocked.add(b.getLong(i));
    }

    /** Throws unless one of {@code keys} signed {@code file}, see {@link SignedFile}. */
    static OtaManifest open(byte[] file, String keys) throws GeneralSecurityException, JSONException {
        if (file.length > MAX_BYTES) throw new JSONException("list too large");
        byte[] manifest = SignedFile.open(file, keys);
        return new OtaManifest(new JSONObject(new String(manifest, StandardCharsets.UTF_8)));
    }

    /** The newest update that is newer than {@code own}, fits, and isn't blocked or known bad; or null. */
    Update best(long own, int loader, long ig, Set<Long> bad) {
        Update best = null;
        for (Update u : updates) {
            if (u.build <= own || blocked.contains(u.build) || bad.contains(u.build) || !u.fits(loader, ig)) continue;
            if (best == null || u.build > best.build) best = u;
        }
        return best;
    }
}
