package ps.reso.instaeclipse.utils.update;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import ps.reso.instaeclipse.utils.core.RepoLinks;
import ps.reso.instaeclipse.utils.log.LogRedact;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.version.VersionCheck;

/**
 * Release metadata with an ETag cache (A11 §1). Order: the {@link UpdateSource}'s list (304 -> cache),
 * then the cached copy when offline / rate-limited, then, for GitHub only, the legacy version.json (it only knows a version and a page link, so no in-app install).
 * Blocking: call from a background thread.
 */
public final class UpdateRepository {
    public enum Source { NETWORK, CACHE_FRESH, CACHE_NOT_MODIFIED, CACHE_OFFLINE, CACHE_RATE_LIMITED, LEGACY_VERSION_JSON, NONE }

    public static final class Result {
        public final List<ReleaseInfo> releases; public final Source source; public final long rateLimitResetSec; public final long fetchedAt;
        Result(List<ReleaseInfo> r, Source s, long reset, long fetchedAt) {
            releases = Collections.unmodifiableList(r); source = s; rateLimitResetSec = reset; this.fetchedAt = fetchedAt;
        }
        public boolean fromCache() { return source != Source.NETWORK; }
    }

    static final String PREFS = "ie_update_manager";
    static final int MAX_METADATA_BYTES = 512 * 1024;
    /** After a rate-limited reply, stay quiet this long at most - the same 6h as the
     *  startup auto-check cache ({@code UpdateChecker.STARTUP_MAX_AGE_MS}), so opening the
     *  app during a quota window does not retry on every foreground. */
    static final long RATE_LIMIT_BACKOFF_MS = 6L * 60 * 60 * 1000;
    private static final String KEY_SOURCE = "source";
    private static final String KEY_RL_ATTEMPTED_AT = "rateLimitAttemptedAt";
    private static final String KEY_RL_RESET_SEC = "rateLimitResetSec";
    private static final String TAG = "(InstaEclipse | Update) ";

    private UpdateRepository() {}

    public static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /**
     * @param maxAgeMs reuse the cached list without any request when younger than this
     *                 (0 = always ask, unless a rate-limit backoff from the last
     *                 rate-limited reply is still active).
     */
    public static Result load(Context ctx, long maxAgeMs) {
        // No update source: nothing to ask, and nothing an earlier one answered counts.
        if (!UpdateSource.available()) return new Result(new ArrayList<>(), Source.NONE, 0, 0);
        SharedPreferences p = prefs(ctx);
        forgetOtherSource(p);
        String cached = p.getString("body", null);
        String etag = cached != null ? p.getString("etag", null) : null;
        long cachedAt = p.getLong("fetchedAt", 0);
        long age = System.currentTimeMillis() - cachedAt;
        if (cached != null && maxAgeMs > 0 && age >= 0 && age < maxAgeMs)
            return new Result(ReleaseParser.parse(cached), Source.CACHE_FRESH, 0, cachedAt);
        long rlReset = p.getLong(KEY_RL_RESET_SEC, 0);
        if (rateLimitBackoffActive(System.currentTimeMillis(), p.getLong(KEY_RL_ATTEMPTED_AT, 0), rlReset)) {
            ModuleLog.line(TAG + "rate-limit backoff active (reset=" + rlReset + "), serving cache without a request");
            if (cached != null) return new Result(ReleaseParser.parse(cached), Source.CACHE_RATE_LIMITED, rlReset, cachedAt);
            return new Result(new ArrayList<>(), Source.CACHE_RATE_LIMITED, rlReset, 0);
        }
        try {
            UpdateHttp.Response r = UpdateHttp.get(UpdateSource.listUrl(), UpdateSource.hosted() ? "application/json" : "application/vnd.github+json", etag, MAX_METADATA_BYTES);
            if (r.code == 304 && cached != null) {
                long now = System.currentTimeMillis();
                p.edit().putLong("fetchedAt", now).remove(KEY_RL_ATTEMPTED_AT).remove(KEY_RL_RESET_SEC).apply();
                return new Result(ReleaseParser.parse(cached), Source.CACHE_NOT_MODIFIED, 0, now);
            }
            if (r.code == 200 && ReleaseParser.isList(r.body)) {
                List<ReleaseInfo> list = ReleaseParser.parse(r.body);
                long now = System.currentTimeMillis();
                p.edit().putString("body", r.body).putString("etag", r.etag).putLong("fetchedAt", now)
                        .remove(KEY_RL_ATTEMPTED_AT).remove(KEY_RL_RESET_SEC).apply();
                return new Result(list, Source.NETWORK, 0, now);
            }
            if (r.rateLimited) {
                // Stamp the attempt so the next opens serve the cache quietly instead of
                // retrying on every foreground until the quota window resets.
                p.edit().putLong(KEY_RL_ATTEMPTED_AT, System.currentTimeMillis())
                        .putLong(KEY_RL_RESET_SEC, r.rateLimitResetSec).apply();
            }
            ModuleLog.line(TAG + "releases list returned " + r.code + (r.rateLimited ? " (rate limited)" : ""));
            if (cached != null) return new Result(ReleaseParser.parse(cached), r.rateLimited ? Source.CACHE_RATE_LIMITED : Source.CACHE_OFFLINE, r.rateLimitResetSec, cachedAt);
            Result legacy = legacy();
            if (legacy != null) return legacy;
            return new Result(new ArrayList<>(), r.rateLimited ? Source.CACHE_RATE_LIMITED : Source.NONE, r.rateLimitResetSec, 0);
        } catch (IOException | RuntimeException e) {
            ModuleLog.line(TAG + "releases check failed: " + LogRedact.text(String.valueOf(e.getMessage())));
            if (cached != null) return new Result(ReleaseParser.parse(cached), Source.CACHE_OFFLINE, 0, cachedAt);
            Result legacy = legacy();
            return legacy != null ? legacy : new Result(new ArrayList<>(), Source.NONE, 0, 0);
        }
    }

    /** A saved answer only counts for the source it came from. */
    static void forgetOtherSource(SharedPreferences p) {
        if (UpdateSource.id().equals(p.getString(KEY_SOURCE, null))) return;
        p.edit().remove("body").remove("etag").remove("fetchedAt")
                .remove(KEY_RL_ATTEMPTED_AT).remove(KEY_RL_RESET_SEC)
                .putString(KEY_SOURCE, UpdateSource.id()).apply();
    }

    /**
     * True while a rate-limit backoff should suppress a new request: until the server's
     * reset time when one was given, but never longer than {@link #RATE_LIMIT_BACKOFF_MS}
     * after the attempt (one probe per window at most). A backwards clock stays quiet.
     */
    static boolean rateLimitBackoffActive(long nowMs, long attemptedAtMs, long resetSec) {
        if (attemptedAtMs <= 0) return false;
        if (nowMs < attemptedAtMs) return true;
        long until = attemptedAtMs + RATE_LIMIT_BACKOFF_MS;
        if (resetSec > 0) until = Math.min(until, resetSec * 1000L);
        return nowMs < until;
    }

    /** Legacy version.json fallback: version + https page only. */
    private static Result legacy() {
        String url = UpdateSource.fallbackUrl();
        if (url == null) return null;
        try {
            UpdateHttp.Response r = UpdateHttp.get(url, "application/json", null, 16 * 1024);
            if (r.code != 200 || r.body == null) return null;
            VersionCheck v = new Gson().fromJson(r.body, VersionCheck.class);
            if (v == null || v.getLatestVersion() == null) return null;
            String page = UrlPolicy.isOwnLink(v.getUpdateUrl()) ? v.getUpdateUrl() : RepoLinks.latestReleaseUrl();
            List<ReleaseInfo> one = new ArrayList<>();
            one.add(new ReleaseInfo("v" + v.getLatestVersion(), null, false, "", page, null, null, null, 0, null));
            return new Result(one, Source.LEGACY_VERSION_JSON, 0, System.currentTimeMillis());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
