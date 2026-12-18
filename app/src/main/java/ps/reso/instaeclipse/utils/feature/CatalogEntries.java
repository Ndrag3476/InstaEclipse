package ps.reso.instaeclipse.utils.feature;

import static ps.reso.instaeclipse.utils.feature.FeatureCatalog.*;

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
        return flatten();
    }
}
