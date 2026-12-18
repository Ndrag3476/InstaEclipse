package ps.reso.instaeclipse.utils.feature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Process-local evidence for the one-click diagnostic request. */
public final class DiagnosticTracker {
    public enum State { PENDING, PASS, FAIL, SKIPPED }

    public static final class Entry {
        public final String name;
        public final State state;
        public final String detail;
        public final long timestamp;

        Entry(String name, State state, String detail, long timestamp) {
            this.name = name;
            this.state = state;
            this.detail = detail == null ? "" : detail;
            this.timestamp = timestamp;
        }
    }

    private static final Map<String, Entry> entries = new LinkedHashMap<>();

    private DiagnosticTracker() { }

    public static synchronized void pending(String name) {
        put(name, State.PENDING, "");
    }

    public static synchronized void pass(String name) {
        put(name, State.PASS, "install returned normally");
    }

    public static synchronized void pass(String name, String detail) {
        put(name, State.PASS, detail);
    }

    public static synchronized void fail(String name, Throwable error) {
        String detail = error == null ? "unknown failure" : error.getClass().getSimpleName()
                + ": " + String.valueOf(error.getMessage());
        put(name, State.FAIL, detail);
    }

    public static synchronized void skipped(String name, String reason) {
        put(name, State.SKIPPED, reason == null ? "debug skip" : reason);
    }

    private static void put(String name, State state, String detail) {
        if (name == null || name.trim().isEmpty()) return;
        entries.put(name, new Entry(name, state, detail, System.currentTimeMillis()));
    }

    public static synchronized List<Entry> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(entries.values()));
    }

    public static synchronized String format() {
        StringBuilder out = new StringBuilder();
        for (Entry entry : entries.values()) {
            out.append(entry.state).append(" | ").append(entry.name);
            if (!entry.detail.isEmpty()) out.append(" | ").append(entry.detail);
            out.append('\n');
        }
        return out.toString();
    }
}
