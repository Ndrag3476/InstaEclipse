package ps.reso.instaeclipse.mediacenter;

import java.math.BigInteger;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads what a download's file name says about it. InstaEclipse names every download
 * {@code <author>_<type>_<media id>[_<yyyyMMdd_HHmmss>][_<n>of<m>][_original|_custom][_audio].<ext>}
 * (see FeedVideoDownloadHook.buildFilename), so files saved before the Media Center existed, or
 * whose index entry was lost, still show with their author, type, post link and album place.
 * Pure Java, no Android types: tested on the JVM.
 */
public final class MediaName {

    /** The kind of thing that was downloaded, as the Media Center groups it. */
    public enum Source { POST, REEL, STORY, HIGHLIGHT, INSTANT, COMMENT, DM, PROFILE, OTHER }

    /** The file's media kind. */
    public enum Kind { PHOTO, VIDEO, AUDIO, OTHER }

    // Longest first, so "post_music" wins over "post".
    private static final String[] TYPES = {
            "post_music", "post_audio", "reel_audio", "story_audio", "highlight_audio",
            "highlight", "comment", "instant", "profile", "sticker", "story", "voice", "photo", "video",
            "post", "reel", "dm"};
    private static final Pattern TIMESTAMP = Pattern.compile("_(\\d{8}_\\d{6})(?=_|$)");
    private static final Pattern SLIDE = Pattern.compile("_(\\d{1,3})of(\\d{1,3})(?=_|$)");
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    public final String fileName;
    /** Author of the downloaded media, null when the name doesn't say. */
    public final String author;
    /** The raw type word of the name ("post", "reel_audio", ...), null when unknown. */
    public final String type;
    public final Source source;
    public final Kind kind;
    /** Instagram's media id ("<pk>_<owner id>" or "<pk>"), null when unknown. */
    public final String mediaId;
    /** 1-based album place and album size; 0 when the file is not part of an album. */
    public final int slide, slides;
    /** When the file was saved, as written in its name ("yyyyMMdd_HHmmss"), or null. */
    public final String stamp;

    private MediaName(String fileName, String author, String type, String mediaId, int slide, int slides, String stamp) {
        this.fileName = fileName;
        this.author = author(author);
        this.type = type;
        this.source = sourceOf(type);
        this.kind = kindOf(fileName, type);
        this.mediaId = mediaId;
        this.slide = slide;
        this.slides = slides;
        this.stamp = stamp;
    }

    /** Never null: a name InstaEclipse didn't write still gives its kind from the extension. */
    public static MediaName parse(String fileName) {
        if (fileName == null) fileName = "";
        String base = fileName;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        // Instagram and the publishers add "_1", "(1)" or " (1)" to a name that already exists.
        base = base.replaceAll("\\s*\\(\\d+\\)$", "");
        for (int from = 0; from < base.length(); ) {
            int best = -1;
            String bestType = null;
            for (String t : TYPES) {
                int at = base.indexOf("_" + t + "_", from);
                if (at > 0 && (best < 0 || at < best || (at == best && t.length() > bestType.length()))) {
                    best = at;
                    bestType = t;
                }
            }
            if (best < 0) break;
            String rest = base.substring(best + bestType.length() + 2);
            MediaName parsed = rest(fileName, base.substring(0, best), bestType, rest);
            if (parsed != null) return parsed;
            from = best + 1;
        }
        return new MediaName(fileName, null, null, null, 0, 0, null);
    }

    private static MediaName rest(String fileName, String author, String type, String rest) {
        String id;
        String tail;
        if ("comment".equals(type)) {
            // {commenter}_comment_{gif|photo}_{postAuthor}_{commentId}_{date}
            if (!rest.startsWith("gif_") && !rest.startsWith("photo_") && !rest.matches("\\d.*")) return null;
            Matcher stamp = TIMESTAMP.matcher(rest);
            String s = stamp.find() ? stamp.group(1) : null;
            Matcher digits = Pattern.compile("_(\\d{6,})(?=_\\d{8}_\\d{6}|$)").matcher(rest);
            String cid = digits.find() ? digits.group(1) : null;
            return new MediaName(fileName, author, type, cid, 0, 0, s);
        }
        Matcher m = Pattern.compile("^(\\d+)").matcher(rest);
        if (!m.find()) {
            // profile pictures carry no media id: "<user>_profile_<millis>"
            if (!"profile".equals(type)) return null;
            id = null;
            tail = "_" + rest;
        } else {
            id = m.group(1);
            tail = rest.substring(m.end());
            // "<pk>_<owner id>": a second number that is not the start of a timestamp
            Matcher owner = Pattern.compile("^_(\\d+)").matcher(tail);
            if (owner.find() && !tail.matches("^_\\d{8}_\\d{6}.*") && !tail.matches("^_\\d{1,3}of\\d{1,3}.*")) {
                id = id + "_" + owner.group(1);
                tail = tail.substring(owner.end());
            }
            if ("profile".equals(type) && id.length() >= 12 && !id.contains("_")) id = null; // millis fallback
        }
        Matcher st = TIMESTAMP.matcher(tail);
        String stamp = st.find() ? st.group(1) : null;
        Matcher sl = SLIDE.matcher(tail);
        int slide = 0, slides = 0;
        if (sl.find()) {
            slide = Integer.parseInt(sl.group(1));
            slides = Integer.parseInt(sl.group(2));
            if (slide < 1 || slides < 2 || slide > slides) { slide = 0; slides = 0; }
        }
        String t = type;
        if (tail.contains("_audio") && !t.endsWith("_audio") && !t.endsWith("_music")) t = t + "_audio";
        return new MediaName(fileName, author.isEmpty() ? null : author, t, id, slide, slides, stamp);
    }

    // A save time some savers put after the user name: "_2026_12_14_23_14_52", "_20261214_231452".
    private static final Pattern AUTHOR_STAMP = Pattern.compile(
            "(?:_\\d{4}_\\d{2}_\\d{2}_\\d{2}_\\d{2}_\\d{2}|_\\d{8}_\\d{6})$");

    /**
     * A user name without a save time stuck to its end (files from other savers, moved in with
     * "Move old files"), or null when nothing is left.
     */
    public static String author(String author) {
        if (author == null) return null;
        String a = AUTHOR_STAMP.matcher(author).replaceFirst("");
        return a.isEmpty() ? null : a;
    }

    static Source sourceOf(String type) {
        if (type == null) return Source.OTHER;
        String t = type.toLowerCase(Locale.ROOT);
        if (t.startsWith("reel")) return Source.REEL;
        if (t.startsWith("story")) return Source.STORY;
        if (t.startsWith("highlight")) return Source.HIGHLIGHT;
        if (t.startsWith("comment")) return Source.COMMENT;
        if (t.equals("dm") || t.equals("voice") || t.equals("sticker")) return Source.DM;
        if (t.equals("profile")) return Source.PROFILE;
        if (t.startsWith("instant")) return Source.INSTANT;
        if (t.startsWith("post") || t.equals("photo") || t.equals("video")) return Source.POST;
        return Source.OTHER;
    }

    static Kind kindOf(String fileName, String type) {
        String n = fileName.toLowerCase(Locale.ROOT);
        if (n.endsWith(".m4a") || n.endsWith(".mp3") || n.endsWith(".aac") || n.endsWith(".ogg") || n.endsWith(".opus")
                || n.endsWith(".weba") || n.endsWith(".wav")) return Kind.AUDIO;
        if (type != null && (type.endsWith("_audio") || type.endsWith("_music") || type.equals("voice"))) return Kind.AUDIO;
        if (n.endsWith(".mp4") || n.endsWith(".webm") || n.endsWith(".mov") || n.endsWith(".mkv") || n.endsWith(".3gp")) return Kind.VIDEO;
        if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".gif")
                || n.endsWith(".heic") || n.endsWith(".heif") || n.endsWith(".avif")) return Kind.PHOTO;
        return Kind.OTHER;
    }

    /** The kind a MIME type names, or OTHER. */
    public static Kind kindOfMime(String mime) {
        if (mime == null) return Kind.OTHER;
        if (mime.startsWith("image/")) return Kind.PHOTO;
        if (mime.startsWith("video/")) return Kind.VIDEO;
        if (mime.startsWith("audio/")) return Kind.AUDIO;
        return Kind.OTHER;
    }

    /** The media's own number (the part of the id before '_'), or null. */
    public static String pk(String mediaId) {
        if (mediaId == null) return null;
        int u = mediaId.indexOf('_');
        String pk = u > 0 ? mediaId.substring(0, u) : mediaId;
        return pk.matches("\\d{1,40}") ? pk : null;
    }

    /** Instagram's media numbers start counting here (ms since 1970); the time sits above bit 23. */
    private static final long ID_EPOCH = 1314220021721L;

    /**
     * When a media number was made (its post time), ms since 1970, or 0 when the number doesn't
     * carry one (too small, or out of the years Instagram has existed).
     */
    public static long postedAt(String mediaId, long now) {
        String pk = pk(mediaId);
        if (pk == null || pk.length() < 15 || pk.length() > 19) return 0;
        try {
            long t = (Long.parseLong(pk) >> 23) + ID_EPOCH;
            return t > ID_EPOCH && t < now + 86_400_000L ? t : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Instagram's short code for a media number (the part of /p/<code>/ links), or null. */
    public static String shortcode(String pk) {
        if (pk == null || !pk.matches("\\d{1,40}")) return null;
        BigInteger n = new BigInteger(pk);
        if (n.signum() == 0) return null;
        BigInteger b64 = BigInteger.valueOf(64);
        StringBuilder sb = new StringBuilder();
        while (n.signum() > 0) {
            BigInteger[] qr = n.divideAndRemainder(b64);
            sb.append(ALPHABET.charAt(qr[1].intValue()));
            n = qr[0];
        }
        return sb.reverse().toString();
    }

    /**
     * A link that opens the original in Instagram: the post or reel for feed media, the story for
     * stories (Instagram shows it while it is still up), the profile otherwise. Null when nothing
     * is known.
     */
    public static String link(Source source, String author, String mediaId, String code) {
        String pk = pk(mediaId);
        boolean user = author != null && author.matches("[A-Za-z0-9._]{1,30}");
        switch (source) {
            case STORY:
            case HIGHLIGHT:
                if (user && pk != null) return "https://www.instagram.com/stories/" + author + "/" + pk + "/";
                break;
            case REEL:
            case POST:
            case COMMENT: {
                String c = code != null && code.matches("[A-Za-z0-9_-]{1,64}") ? code
                        : source == Source.COMMENT ? null : shortcode(pk);
                if (c != null) return "https://www.instagram.com/" + (source == Source.REEL ? "reel/" : "p/") + c + "/";
                break;
            }
            default:
                break;
        }
        return user && source != Source.DM ? "https://www.instagram.com/" + author + "/" : null;
    }
}
