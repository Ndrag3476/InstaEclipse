package ps.reso.instaeclipse.ota;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Update files inside Instagram's own data folder, and what is remembered about them. Works from a
 * path alone, because the loader runs before Instagram has a Context. The format is shared by every
 * version of the module: add to it, never change what is there.
 */
final class OtaStore {
    /** Crashes without one good start in between before an update counts as broken. */
    static final int MAX_TRIES = 3;
    /** Android remembers the last 16 exits of an app, so older unexplained starts stay unexplained. */
    private static final int MAX_STARTS = 16;

    /** How an earlier start of Instagram ended. */
    enum End {
        CRASH,
        /** Closed, force-stopped, out of memory, updated: nothing the update did. */
        OTHER,
        /** Android has no record of it (yet). */
        UNKNOWN,
        /** This Android version doesn't tell. */
        UNTOLD
    }

    interface Exits { End of(int pid, long started); }

    enum Try { GO, AFTER_BAD_END, GIVE_UP }

    final File dir;

    OtaStore(String dataDir) { dir = new File(dataDir, "files/eclipse_ota"); }

    private File state() { return new File(dir, "state"); }
    private File off() { return new File(dir, "off"); }
    File manifestFile() { return new File(dir, "updates.json"); }
    File apk(OtaManifest.Update u) { return new File(dir, u.fileName()); }

    boolean enabled() { return !off().exists(); }

    void setEnabled(boolean on) {
        try {
            if (on) off().delete();
            else if (!off().exists() && (dir.isDirectory() || dir.mkdirs())) off().createNewFile();
        } catch (IOException ignored) { }
    }

    private Properties read() {
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(state())) { p.load(in); } catch (IOException | IllegalArgumentException ignored) { }
        return p;
    }

    /** Throws when it can't be saved: without memory there is no crash protection. */
    private void write(Properties p) throws IOException {
        File tmp = new File(dir, "state.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) { p.store(out, null); out.getFD().sync(); }
        Files.move(tmp.toPath(), state().toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static long number(Properties p, String key) {
        try { return Long.parseLong(p.getProperty(key, "0")); } catch (NumberFormatException e) { return 0; }
    }

    synchronized long get(String key) { return number(read(), key); }

    void makeFolder() throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder");
    }

    synchronized void put(String key, long value) throws IOException {
        makeFolder();
        Properties p = read();
        p.setProperty(key, Long.toString(value));
        write(p);
    }

    synchronized Set<Long> bad() {
        Set<Long> out = new HashSet<>();
        for (String s : read().getProperty("bad", "").split(","))
            try { out.add(Long.parseLong(s)); } catch (NumberFormatException ignored) { }
        return out;
    }

    synchronized void markBad(long build) throws IOException {
        Set<Long> all = bad();
        all.add(build);
        StringBuilder s = new StringBuilder();
        for (long b : all) s.append(s.length() == 0 ? "" : ",").append(b);
        Properties p = read();
        p.setProperty("bad", s.toString());
        for (String key : new String[] { "trying", "tries", "starts" }) p.remove(key);
        write(p);
    }

    /**
     * Notes this start ("pid@time") and finds out how the ones before it ended that never became
     * {@link #survived}. Only crashes count against the update. Where Android doesn't tell crashes from
     * other ends (before version 11), one that came before {@link #settled} counts as a crash.
     */
    synchronized Try beginTry(long build, int pid, long now, Exits exits) throws IOException {
        Properties p = read();
        boolean same = number(p, "trying") == build;
        long crashes = same ? number(p, "tries") : 0;
        boolean badEnd = false;
        List<String> open = new ArrayList<>();
        for (String start : (same ? p.getProperty("starts", "") : "").split(",")) {
            int at = start.indexOf('@');
            if (at < 0) continue;
            boolean settled = start.endsWith("+");
            End end;
            try {
                end = exits.of(Integer.parseInt(start.substring(0, at)),
                        Long.parseLong(start.substring(at + 1, start.length() - (settled ? 1 : 0))));
            } catch (NumberFormatException e) {
                continue;
            }
            if (end == End.CRASH || (end == End.UNTOLD && !settled)) crashes++;
            if (end == End.UNKNOWN) open.add(start);
            badEnd |= end != End.OTHER;
        }
        if (crashes >= MAX_TRIES) {
            markBad(build);
            return Try.GIVE_UP;
        }
        open.add(pid + "@" + now);
        while (open.size() > MAX_STARTS) open.remove(0);
        p.setProperty("trying", Long.toString(build));
        p.setProperty("tries", Long.toString(crashes));
        p.setProperty("starts", String.join(",", open));
        write(p);
        return badEnd ? Try.AFTER_BAD_END : Try.GO;
    }

    /** This start got past its first seconds. It can still crash. */
    synchronized void settled(long build) throws IOException {
        Properties p = read();
        String starts = p.getProperty("starts", "");
        if (number(p, "trying") != build || starts.isEmpty() || starts.endsWith("+")) return;
        p.setProperty("starts", starts + "+");
        write(p);
    }

    /** Instagram stayed up, or is about to restart on purpose: counting begins again. */
    synchronized void survived() throws IOException {
        Properties p = read();
        if (p.getProperty("starts", "").isEmpty() && number(p, "tries") == 0) return;
        p.remove("starts");
        p.setProperty("tries", "0");
        write(p);
    }

    byte[] manifestBytes() throws IOException {
        if (manifestFile().length() > OtaManifest.MAX_BYTES) throw new IOException("list too large");
        return Files.readAllBytes(manifestFile().toPath());
    }

    boolean holds(OtaManifest.Update u) {
        File f = apk(u);
        try { return f.length() == u.size && sha256(f).equals(u.sha256); } catch (IOException e) { return false; }
    }

    static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) != -1; ) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    /** Removes update files other than the named ones. */
    void keepOnly(Set<String> names) {
        File[] all = dir.listFiles((d, n) -> n.endsWith(".apk") || n.endsWith(".part"));
        if (all != null) for (File f : all) if (!names.contains(f.getName())) f.delete();
    }
}
