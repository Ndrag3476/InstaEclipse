package ps.reso.instaeclipse.utils.feature;

import android.content.Context;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import ps.reso.instaeclipse.utils.i18n.I18n;

public class FeatureStatusTracker {
    private static final Map<String, Boolean> features = Collections.synchronizedMap(new HashMap<>());
    private static final Map<String, Integer> labels = Collections.synchronizedMap(new HashMap<>());

    // These sets persist for the process: companion sync can refresh enabled flags after startup,
    // but Xposed hooks already installed in this process remain installed.
    private static final Set<String> hooked = Collections.synchronizedSet(new HashSet<>());
    private static final Set<String> runtimeObserved = Collections.synchronizedSet(new HashSet<>());
    private static final Set<String> broken = Collections.synchronizedSet(new HashSet<>());
    private static final Map<String, String> failureReasons = Collections.synchronizedMap(new HashMap<>());

    /** Broken because nothing of the feature exists in this Instagram version (see {@link #setMissing}). */
    private static final Set<String> missing = Collections.synchronizedSet(new HashSet<>());
    /** Every feature's hooks were tried; before that nothing may be called unsupported. */
    private static volatile boolean installFinished;
    /** A search threw while the hooks were installed, so "not found" proves nothing in this run. */
    private static volatile boolean lookupFailed;

    private static final String DEFAULT_FAILURE_REASON = "Hook failed; check the module log for details.";

    /** Conservative health state. Runtime observed is only set by explicit successful feature paths. */
    public enum HealthState {
        NOT_EXERCISED,
        INSTALLED,
        RUNTIME_OBSERVED,
        FAILED
    }

    public static void setEnabled(String name, int labelResId) {
        features.put(name, hooked.contains(name) && !broken.contains(name));
        labels.put(name, labelResId);
    }

    /** Mark an enabled feature as broken (its hook could not be resolved/installed). */
    public static void setBroken(String name, int labelResId) {
        setBroken(name, labelResId, DEFAULT_FAILURE_REASON);
    }

    /** Mark broken and retain a short reason for the in-app health detail dialog. */
    public static void setBroken(String name, int labelResId, String reason) {
        labels.put(name, labelResId);
        setBroken(name, reason);
    }

    /** Mark broken reusing whatever label was already registered (label comes from FeatureManager). */
    public static void setBroken(String name) {
        setBroken(name, DEFAULT_FAILURE_REASON);
    }

    public static void setBroken(String name, String reason) {
        missing.remove(name);
        markBroken(name, reason);
    }

    public static void setMissing(String name) {
        setMissing(name, "Not found in this Instagram version.");
    }

    /**
     * The search for this feature ended normally and found nothing at all: this Instagram version
     * does not have what it needs. Call it whether the feature is on or off, and only when no part
     * of the feature was found; an exception or a timeout is {@link #setBroken}. Ignored when
     * another part of the feature is hooked or already failed for another reason.
     */
    public static void setMissing(String name, String reason) {
        if (hooked.contains(name) || (broken.contains(name) && !missing.contains(name))) return;
        missing.add(name);
        markBroken(name, reason);
    }

    /** A search threw instead of answering: until the next start nothing is called unsupported. */
    public static void lookupFailed() {
        if (!installFinished) lookupFailed = true;
    }

    /** Whether "not found" may be remembered for the next start. */
    public static boolean lookupsReliable() {
        return !lookupFailed;
    }

    /** Every install step ran, with a working search. */
    public static void setInstallFinished() {
        installFinished = true;
    }

    public static boolean isInstallFinished() {
        return installFinished;
    }

    /** Nothing of this feature exists in the running Instagram version. False while in doubt. */
    public static boolean isUnsupported(String name) {
        return installFinished && !lookupFailed && missing.contains(name);
    }

    /** Tests only: back to the state of a new process. */
    static void reset() {
        for (Set<String> set : java.util.Arrays.asList(hooked, runtimeObserved, broken, missing)) set.clear();
        features.clear();
        labels.clear();
        failureReasons.clear();
        installFinished = lookupFailed = false;
    }

    private static void markBroken(String name, String reason) {
        broken.add(name);
        failureReasons.put(name, reason == null || reason.trim().isEmpty()
                ? DEFAULT_FAILURE_REASON : reason.trim());
        // Only what the user turned on is counted; setEnabled looks at the set above later.
        if (features.containsKey(name)) features.put(name, false);
    }

    public static boolean isBroken(String name) {
        return broken.contains(name);
    }

    public static void setDisabled(String name) {
        features.remove(name);
        labels.remove(name);
    }

    /** Records that the hook was installed; this alone does not claim the feature ran successfully. */
    public static void setHooked(String name) {
        hooked.add(name);
        broken.remove(name);
        missing.remove(name);
        failureReasons.remove(name);
        if (features.containsKey(name)) {
            features.put(name, true);
        }
    }

    /** Records a successful runtime path (for example, a gate was intercepted or an action completed). */
    public static void setRuntimeObserved(String name) {
        setHooked(name);
        runtimeObserved.add(name);
    }

    public static HealthState getHealthState(String name) {
        if (broken.contains(name)) return HealthState.FAILED;
        if (runtimeObserved.contains(name)) return HealthState.RUNTIME_OBSERVED;
        if (hooked.contains(name)) return HealthState.INSTALLED;
        return HealthState.NOT_EXERCISED;
    }

    /**
     * Snapshot of currently enabled features and their evidence states. Features this Instagram
     * version does not have are left out: they are greyed in the settings, not failures.
     */
    public static Map<String, HealthState> getHealthStatus() {
        Map<String, HealthState> snapshot = new HashMap<>();
        synchronized (features) {
            for (String name : features.keySet()) if (!isUnsupported(name)) snapshot.put(name, getHealthState(name));
        }
        return Collections.unmodifiableMap(snapshot);
    }

    public static String getFailureReason(String name) {
        String reason = failureReasons.get(name);
        return reason == null ? DEFAULT_FAILURE_REASON : reason;
    }

    public static String getLabel(Context ctx, String key) {
        Integer resId = labels.get(key);
        return resId != null ? I18n.t(ctx, resId) : key;
    }

    /** Legacy boolean API used by the existing load toast; true means installed, not necessarily exercised. */
    public static Map<String, Boolean> getStatus() {
        return features;
    }

    public static boolean hasEnabledFeatures() {
        return !features.isEmpty();
    }
}
