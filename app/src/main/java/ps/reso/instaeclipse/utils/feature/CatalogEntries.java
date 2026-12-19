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
                // Playback: the Reels quality hook picks the version Instagram plays.
                hook("ForceReelQuality",
                        bool("data_saver_mobile", S_DOWNLOADS, R.string.dl_data_saver, R.string.dl_data_saver_sub, R.drawable.ic_tune),
                        bool("hold_reels_quality", S_DOWNLOADS, R.string.dl_hold_reels, R.string.dl_hold_reels_sub, R.drawable.ic_movie)),
                hook("HdrBrightness",
                        bool("normal_hdr_brightness", S_DOWNLOADS, R.string.dl_hdr, R.string.dl_hdr_sub, R.drawable.ic_eye)));
    }
}
