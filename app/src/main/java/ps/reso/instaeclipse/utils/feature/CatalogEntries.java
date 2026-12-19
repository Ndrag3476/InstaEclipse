package ps.reso.instaeclipse.utils.feature;

import static ps.reso.instaeclipse.utils.feature.FeatureCatalog.*;

import ps.reso.instaeclipse.R;

/**
 * Every catalog feature, one line each, grouped by menu section. Entries added in
 * {@link FeatureCatalog#CURRENT_RELEASE} show a "New" badge in the menu.
 *
 * <p>Keys are stable pref keys: never rename one without adding a {@link FeatureCatalog#LEGACY} alias.
 *
 * <p>The former glass-dialog entries were removed for 1.0.0: they had no production callers
 * (the in-Instagram sheets always stayed opaque), so the switches only pretended to work.
 */
final class CatalogEntries {
    private CatalogEntries() {}

    static Entry[] build() {
        return flatten(
                // Downloads: saved through the downloader, so they share its status.
                hook("PostDownload",
                        bool("split_media_by_type", S_DOWNLOADS, R.string.dl_split_type, R.string.dl_split_type_sub, R.drawable.ic_folder),
                        bool("keep_post_date", S_DOWNLOADS, R.string.dl_post_date, R.string.dl_post_date_sub, R.drawable.ic_timer),
                        bool("quick_carousel_download", S_DOWNLOADS, R.string.dl_quick_carousel, R.string.dl_quick_carousel_sub, R.drawable.ic_download)),
                hook("HdrBrightness",
                        bool("normal_hdr_brightness", S_DOWNLOADS, R.string.dl_hdr, R.string.dl_hdr_sub, R.drawable.ic_eye)));
    }
}
