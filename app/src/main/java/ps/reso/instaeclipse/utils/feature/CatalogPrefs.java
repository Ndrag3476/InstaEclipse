package ps.reso.instaeclipse.utils.feature;

import android.content.SharedPreferences;

/** SharedPreferences persistence for {@link FeatureCatalog} values, including legacy keys. */
public final class CatalogPrefs {

    private CatalogPrefs() { }

    public static void save(SharedPreferences.Editor editor) {
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) {
            switch (e.type) {
                case BOOL: editor.putBoolean(e.key, FeatureCatalog.raw(e.key)); break;
                case TEXT: editor.putString(e.key, FeatureCatalog.text(e.key)); break;
                default: editor.putInt(e.key, FeatureCatalog.num(e.key)); break;
            }
        }
    }

    public static void load(SharedPreferences prefs) {
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) {
            String key = prefs.contains(e.key) ? e.key : legacyKey(prefs, e.key);
            try {
                switch (e.type) {
                    case BOOL: FeatureCatalog.set(e.key, prefs.getBoolean(key, e.def == 1)); break;
                    case TEXT: FeatureCatalog.set(e.key, prefs.getString(key, "")); break;
                    default: FeatureCatalog.set(e.key, FeatureCatalog.clamp(e, prefs.getInt(key, e.def))); break;
                }
            } catch (ClassCastException wrongType) {
                // A key that changed type keeps its default instead of crashing settings load.
            }
        }
    }

    /** The old key for {@code key} if prefs has it, else {@code key}. */
    static String legacyKey(SharedPreferences prefs, String key) {
        for (String[] pair : FeatureCatalog.LEGACY) {
            if (pair[1].equals(key) && prefs.contains(pair[0])) return pair[0];
        }
        return key;
    }
}
