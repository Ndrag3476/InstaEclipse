package ps.reso.instaeclipse.utils.update;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.utils.version.VersionComparator;

/** Pure parsing/selection of releases in the shape of GitHub's releases API. All input is untrusted. */
public final class ReleaseParser {
    private ReleaseParser() {}

    private static final Pattern SHA256 = Pattern.compile("\\b([0-9a-fA-F]{64})\\b");
    private static final int MAX_BODY_CHARS = 64 * 1024;

    /** Parses {@code GET /repos/{o}/{r}/releases}. Drafts and malformed entries are skipped; never throws. */
    public static List<ReleaseInfo> parse(String json) {
        List<ReleaseInfo> out = new ArrayList<>();
        if (json == null) return out;
        JsonArray arr;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray()) return out;
            arr = root.getAsJsonArray();
        } catch (RuntimeException e) {
            return out;
        }
        for (JsonElement el : arr) {
            try {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (bool(o, "draft")) continue;
                String tag = str(o, "tag_name");
                if (tag == null || tag.isEmpty()) continue;
                String html = str(o, "html_url");
                if (!UrlPolicy.isOwnLink(html)) html = null;
                String apkName = null, apkUrl = null, shaUrl = null;
                long apkSize = 0;
                JsonArray assets = o.has("assets") && o.get("assets").isJsonArray() ? o.getAsJsonArray("assets") : new JsonArray();
                for (JsonElement a : assets) {
                    if (!a.isJsonObject()) continue;
                    JsonObject ao = a.getAsJsonObject();
                    String n = str(ao, "name"), u = str(ao, "browser_download_url");
                    if (n == null || !UrlPolicy.isOwnLink(u)) continue;
                    if (apkUrl == null && n.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                        apkName = n; apkUrl = u;
                        apkSize = ao.has("size") && ao.get("size").isJsonPrimitive() ? ao.get("size").getAsLong() : 0;
                    }
                }
                if (apkName != null) {
                    for (JsonElement a : assets) {
                        if (!a.isJsonObject()) continue;
                        JsonObject ao = a.getAsJsonObject();
                        String n = str(ao, "name"), u = str(ao, "browser_download_url");
                        if ((apkName + ".sha256").equalsIgnoreCase(n) && UrlPolicy.isOwnLink(u)) shaUrl = u;
                    }
                }
                String body = str(o, "body");
                if (body != null && body.length() > MAX_BODY_CHARS) body = body.substring(0, MAX_BODY_CHARS);
                out.add(new ReleaseInfo(tag, str(o, "name"), bool(o, "prerelease"), body, html,
                        str(o, "published_at"), apkName, apkUrl, apkSize, shaUrl, number(o, "version_code")));
            } catch (RuntimeException ignored) {
                // one malformed release must not hide the others
            }
        }
        return out;
    }

    /** False for anything that isn't a list, such as the sign-in page of a public Wi-Fi. An empty list is fine. */
    static boolean isList(String json) {
        try {
            return json != null && JsonParser.parseString(json).isJsonArray();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Newest release for the channel: stable only, or stable + prerelease when opted in. */
    public static ReleaseInfo latest(List<ReleaseInfo> releases, boolean includePrerelease) {
        ReleaseInfo best = null;
        for (ReleaseInfo r : releases) {
            if (r.prerelease && !includePrerelease) continue;
            int c = best == null ? 1 : VersionComparator.compare(r.version, best.version);
            if (c > 0 || c == 0 && r.versionCode > best.versionCode) best = r;
        }
        return best;
    }

    /** Releases for the channel, newest first. */
    public static List<ReleaseInfo> forChannel(List<ReleaseInfo> releases, boolean includePrerelease) {
        List<ReleaseInfo> out = new ArrayList<>();
        for (ReleaseInfo r : releases) if (includePrerelease || !r.prerelease) out.add(r);
        Collections.sort(out, (a, b) -> VersionComparator.compare(b.version, a.version));
        return out;
    }

    /**
     * Goes by the versionCode where the list gives one, like Android itself: a build can be replaced
     * under the same name, and a debug build's name isn't a plain version number.
     */
    public static boolean isNewer(ReleaseInfo r, String installedVersion, long installedCode) {
        if (r != null && r.versionCode > 0 && installedCode > 0) return r.versionCode > installedCode;
        return isNewer(r, installedVersion);
    }

    static boolean isNewer(ReleaseInfo r, String installedVersion) {
        // "1.0.0 Debug" counts as 1.0.0.
        String installed = installedVersion == null ? null : installedVersion.split(" ", 2)[0];
        return r != null && VersionComparator.compare(r.version, installed) > 0;
    }

    /**
     * Extracts the hex digest from a {@code sha256sum}-style file ("<hex>  <name>"). When the file
     * names files, the line for {@code apkName} must be present. Returns lower-case hex or null.
     */
    public static String parseSha256(String content, String apkName) {
        if (content == null) return null;
        String fallback = null;
        for (String line : content.split("\\r?\\n")) {
            Matcher m = SHA256.matcher(line);
            if (!m.find()) continue;
            String rest = line.substring(m.end()).trim();
            if (rest.startsWith("*")) rest = rest.substring(1);
            if (rest.isEmpty()) { if (fallback == null) fallback = m.group(1); continue; }
            if (apkName != null && rest.equals(apkName)) return m.group(1).toLowerCase(Locale.ROOT);
        }
        return fallback == null ? null : fallback.toLowerCase(Locale.ROOT);
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    /** A whole positive number, or 0. */
    private static long number(JsonObject o, String k) {
        JsonElement e = o.get(k);
        if (e == null || !e.isJsonPrimitive() || !e.getAsString().matches("[0-9]{1,18}")) return 0;
        return Long.parseLong(e.getAsString());
    }

    private static boolean bool(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() && e.getAsBoolean();
    }
}
