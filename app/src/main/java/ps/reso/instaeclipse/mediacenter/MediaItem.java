package ps.reso.instaeclipse.mediacenter;

/** One downloaded file as the Media Center knows it. Plain fields; no Android types. */
public final class MediaItem {

    public static final int SAVED = 0;
    public static final int FAILED = 1;

    public long id;
    /** File name; the index key (InstaEclipse never overwrites, so a name is one file). */
    public String name;
    /** Where the companion can read the file (a SAF document), or null when it can't (yet). */
    public String uri;
    /** Where Instagram saved it itself (a MediaStore item the companion may not be able to read). */
    public String savedUri;
    public String mime;
    public long size;
    /** When the file was saved, ms since 1970. */
    public long savedAt;
    public int status = SAVED;
    public String error;
    public String author, type, mediaId, code, caption;
    /** When the original was posted, ms since 1970; 0 when unknown. */
    public long takenAt;
    /** The Instagram account (user id) that downloaded it, and its username; null for older items. */
    public String account, accountName;
    public int slide, slides;
    public boolean favourite;
    /** In the locked folder: the file was moved into the companion's own storage ({@code lockedPath}). */
    public boolean locked;
    public String lockedPath;
    /** The collections it is in (their ids); empty when none. */
    public java.util.Set<Long> collections = new java.util.HashSet<>();
    /** What a Retry sends again (JSON, companion-only), and until when it may (ms). */
    public String retry;
    public long retryUntil;

    public MediaName.Source source() {
        return MediaName.sourceOf(type);
    }

    public MediaName.Kind kind() {
        MediaName.Kind k = MediaName.kindOfMime(mime);
        if (k == MediaName.Kind.OTHER || (type != null && (type.endsWith("_audio") || type.endsWith("_music"))))
            k = MediaName.kindOf(name == null ? "" : name, type);
        return k;
    }

    /** When the original was posted: what Instagram said, else what its media number says, else 0. */
    public long postedAt(long now) {
        if (takenAt > 0) return takenAt;
        return MediaName.postedAt(mediaId, now);
    }

    public boolean failed() {
        return status == FAILED;
    }

    /** Fills author, type, id and album place from the file name where they are missing. */
    public MediaItem fillFromName() {
        MediaName n = MediaName.parse(name);
        if (author == null) author = n.author;
        if (type == null) type = n.type;
        if (mediaId == null) mediaId = n.mediaId;
        if (slides == 0 && n.slides > 1) { slide = n.slide; slides = n.slides; }
        return this;
    }

    /** Link to the original in Instagram, or null. */
    public String link() {
        return MediaName.link(source(), author, mediaId, code);
    }

    /** Key that ties the slides of one album together; null for a single file. */
    public String albumKey() {
        if (slides < 2) return null;
        String pk = MediaName.pk(mediaId);
        return pk == null ? null : pk + "/" + (author == null ? "" : author);
    }
}
