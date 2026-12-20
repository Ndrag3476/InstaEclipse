package ps.reso.instaeclipse.utils.feature;

public class FeatureManager {

    public static void refreshFeatureStatus() {
        // A status shared by a main switch and catalog switches stays on while any of them is.
        java.util.Set<String> on = new java.util.HashSet<>();
        // Auto-clear cache is a file operation, not a hook: it has no status and isn't listed.
        for (FeatureSupport.Entry e : FeatureSupport.ALL) {
            if (FeatureSupport.isOn(e.setting)) {
                FeatureStatusTracker.setEnabled(e.status, e.label);
                on.add(e.status);
            } else if (!on.contains(e.status)) FeatureStatusTracker.setDisabled(e.status);
        }

        for (ExtrasFeatures.Entry e : ExtrasFeatures.ALL) {
            if (ExtrasFeatures.get(e.flag)) {
                FeatureStatusTracker.setEnabled(e.flag, e.label);
                on.add(e.flag);
            } else if (!on.contains(e.flag)) FeatureStatusTracker.setDisabled(e.flag);
        }

        // Catalog features: one status per hook (FeatureCatalog.Entry.status), on when any of its
        // top-level switches is on, labelled with the first switch that is on.
        java.util.Map<String, Integer> catalogOn = new java.util.LinkedHashMap<>();
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) {
            if (e.status == null || e.type != FeatureCatalog.Type.BOOL || e.parent != null) continue;
            if (!catalogOn.containsKey(e.status)) catalogOn.put(e.status, 0);
            if (catalogOn.get(e.status) == 0 && FeatureCatalog.on(e.key)) catalogOn.put(e.status, e.label);
        }
        for (java.util.Map.Entry<String, Integer> c : catalogOn.entrySet()) {
            if (on.contains(c.getKey())) continue;
            if (c.getValue() != 0) FeatureStatusTracker.setEnabled(c.getKey(), c.getValue());
            else FeatureStatusTracker.setDisabled(c.getKey());
        }
    }
}
