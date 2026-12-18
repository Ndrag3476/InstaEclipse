package ps.reso.instaeclipse.ota;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34, manifest = org.robolectric.annotation.Config.NONE)
public class OtaTest {
    private static final long OWN = 10_000_000;
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private final Map<String, byte[]> server = new HashMap<>();
    private KeyPair keys;
    private String pub;
    private OtaStore store;

    @Before public void setUp() throws Exception {
        keys = pair();
        pub = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
        store = new OtaStore(tmp.getRoot().getPath());
    }

    private static KeyPair pair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static String entry(long build, byte[] apk, String extra) throws Exception {
        return "{\"build\":" + build + ",\"minLoader\":1,\"size\":" + apk.length + ",\"sha256\":\""
                + OtaStore.hex(MessageDigest.getInstance("SHA-256").digest(apk)) + "\"" + extra + "}";
    }

    private static byte[] list(KeyPair by, long serial, String updates, String blocked) throws Exception {
        byte[] m = bytes("{\"schema\":1,\"app\":\"ps.reso.instaeclipse\",\"serial\":" + serial
                + ",\"updates\":[" + updates + "],\"blocked\":[" + blocked + "]}");
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(by.getPrivate());
        s.update(m);
        Base64.Encoder e = Base64.getEncoder();
        return bytes("{\"manifest\":\"" + e.encodeToString(m) + "\",\"sig\":\"" + e.encodeToString(s.sign()) + "\"}");
    }

    private OtaCheck checker() {
        return new OtaCheck(store, n -> {
            if (!server.containsKey(n)) throw new FileNotFoundException(n);
            return new ByteArrayInputStream(server.get(n));
        }, pub, 1);
    }

    private String check(boolean download) throws Exception { return checker().run(1, OWN, 0, 459, () -> download); }

    private OtaManifest.Update saved() throws Exception {
        return OtaManifest.open(store.manifestBytes(), pub).best(OWN, 1, 459, store.bad());
    }

    @Test public void signedUpdateIsFetchedAndLocked() throws Exception {
        byte[] apk = bytes("new code");
        server.put("updates.json", list(keys, 1, entry(10_000_001, apk, ""), ""));
        server.put("ota-1.apk", apk);
        check(true);
        assertTrue(store.holds(saved()));
        assertFalse(store.apk(saved()).canWrite());
    }

    @Test public void anotherKeyOrAChangedListIsRefused() throws Exception {
        String u = entry(10_000_001, bytes("x"), "");
        assertThrows(GeneralSecurityException.class, () -> OtaManifest.open(list(pair(), 1, u, ""), pub));
        String good = new String(list(keys, 1, u, ""), StandardCharsets.UTF_8);
        String other = new String(list(keys, 2, u, ""), StandardCharsets.UTF_8);
        String mixed = good.substring(0, good.indexOf("\"sig\"")) + other.substring(other.indexOf("\"sig\""));
        assertThrows(GeneralSecurityException.class, () -> OtaManifest.open(bytes(mixed), pub));
        assertThrows(GeneralSecurityException.class, () -> OtaManifest.open(bytes(good), ""));
    }

    @Test public void changedFileIsRefusedAndDeleted() throws Exception {
        server.put("updates.json", list(keys, 1, entry(10_000_001, bytes("good code"), ""), ""));
        for (String served : new String[] { "evil code", "good code and more", "good" }) {
            server.put("ota-1.apk", bytes(served));
            assertThrows(IOException.class, () -> check(true));
        }
        assertFalse(store.holds(saved()));
        assertEquals(0, store.dir.listFiles((d, n) -> n.endsWith(".apk") || n.endsWith(".part")).length);
    }

    @Test public void fileChangedOnThePhoneIsNotUsed() throws Exception {
        signedUpdateIsFetchedAndLocked();
        java.io.File f = store.apk(saved());
        f.setWritable(true);
        java.nio.file.Files.write(f.toPath(), bytes("bad code"));
        assertFalse(store.holds(saved()));
    }

    @Test public void olderListIsRefused() throws Exception {
        server.put("updates.json", list(keys, 5, "", "10000001"));
        check(true);
        server.put("updates.json", list(keys, 4, entry(10_000_001, bytes("x"), ""), ""));
        server.put("ota-1.apk", bytes("x"));
        assertThrows(IOException.class, () -> check(true));
        assertNull(saved());
    }

    @Test public void newerAppBlockedAndUnfitUpdatesAreSkipped() throws Exception {
        byte[] x = bytes("x");
        OtaManifest m = OtaManifest.open(list(keys, 1, entry(10_000_001, x, "") + "," + entry(10_000_002, x, ",\"igMin\":460") + ","
                + entry(10_000_003, x, "") + "," + entry(10_000_004, x, "").replace("\"minLoader\":1", "\"minLoader\":2"), "10000003"), pub);
        assertEquals(10_000_001, m.best(OWN, 1, 459, Collections.emptySet()).build);
        assertEquals(10_000_002, m.best(OWN, 1, 460, Collections.emptySet()).build);
        assertEquals(10_000_001, m.best(OWN, 1, 0, Collections.emptySet()).build);
        assertNull(m.best(10_100_000, 1, 459, Collections.emptySet()));
    }

    /** OTA 1 was made for the first 1.0.0 (100). It must never run over the tester build (101) or the final one (102). */
    @Test public void aRebuiltAppLeavesTheOldUpdateAndTakesTheNextOne() throws Exception {
        byte[] x = bytes("x");
        OtaManifest one = OtaManifest.open(list(keys, 1, entry(10_000_001, x, ""), ""), pub);
        assertEquals(10_000_001, one.best(100L * OtaManifest.NUMBERS, 1, 459, Collections.emptySet()).build);
        for (long app : new long[] { 101, 102 })
            assertNull(one.best(app * OtaManifest.NUMBERS, 1, 459, Collections.emptySet()));
        OtaManifest two = OtaManifest.open(list(keys, 2, entry(10_000_001, x, "") + "," + entry(10_200_002, x, ""), ""), pub);
        for (long app : new long[] { 100, 101, 102 })
            assertEquals(10_200_002, two.best(app * OtaManifest.NUMBERS, 1, 459, Collections.emptySet()).build);
    }

    @Test public void meteredNetworkStillBringsTheStopList() throws Exception {
        signedUpdateIsFetchedAndLocked();
        server.put("updates.json", list(keys, 2, entry(10_000_001, bytes("new code"), ""), "10000001"));
        check(false);
        assertNull(saved());
        server.put("updates.json", list(keys, 3, entry(10_000_002, bytes("later"), ""), ""));
        assertTrue(check(false).contains("Wi-Fi"));
        assertFalse(store.holds(saved()));
    }

    @Test public void stopWorksEvenWhenTheNextDownloadFails() throws Exception {
        signedUpdateIsFetchedAndLocked();
        server.put("updates.json", list(keys, 2, entry(10_000_001, bytes("new code"), "") + "," + entry(10_000_002, bytes("y"), ""), "10000001"));
        assertThrows(IOException.class, () -> check(true));
        assertFalse(store.holds(saved()));
        assertEquals(10_000_002, saved().build);
    }

    @Test public void pushNumbers() {
        assertEquals("ota-1.apk", OtaManifest.fileName(10_000_001));
        assertEquals("ota-2.apk", OtaManifest.fileName(10_100_002));
        assertEquals("1.0.0 · OTA 1", OtaVersion.join("1.0.0", 1));
        assertEquals("1.0.0", OtaVersion.join("1.0.0", 0));
    }

    @Test public void eitherOfTwoKeysMaySign() throws Exception {
        KeyPair spare = pair();
        String both = pub + "," + Base64.getEncoder().encodeToString(spare.getPublic().getEncoded());
        assertEquals(1, OtaManifest.open(list(keys, 1, "", ""), both).serial);
        assertEquals(2, OtaManifest.open(list(spare, 2, "", ""), both).serial);
        assertThrows(GeneralSecurityException.class, () -> OtaManifest.open(list(pair(), 3, "", ""), both));
        assertThrows(GeneralSecurityException.class, () -> OtaManifest.open(list(spare, 3, "", ""), pub));
        // A spare that can't be read is found out at once, not on the day it is needed.
        for (String bad : new String[] { pub + ",", pub + ",abcd", "," + pub })
            assertThrows(GeneralSecurityException.class, () -> OtaManifest.open(list(keys, 1, "", ""), bad));
    }

    @Test public void onlyAWorkingCheckWaitsSixHours() throws Exception {
        long now = 1_000_000_000_000L;
        OtaCheck c = checker();
        assertTrue(c.due(now, false));
        assertThrows(IOException.class, () -> c.run(now, OWN, 0, 459, () -> true));
        for (boolean urgent : new boolean[] { false, true }) {
            assertFalse(c.due(now + OtaCheck.RETRY_MS - 1, urgent));
            assertTrue(c.due(now + OtaCheck.RETRY_MS, urgent));
        }
        long later = now + OtaCheck.RETRY_MS;
        server.put("updates.json", list(keys, 1, "", ""));
        c.run(later, OWN, 0, 459, () -> true);
        assertFalse(c.due(later + OtaCheck.EVERY_MS - 1, false));
        assertTrue(c.due(later + OtaCheck.EVERY_MS, false));
        assertFalse(c.due(later + OtaCheck.RETRY_MS - 1, true));
        assertTrue(c.due(later + OtaCheck.RETRY_MS, true));
        assertTrue("a clock set back doesn't stop the checks", c.due(now - 1, false));
    }

    @Test public void aFailedDownloadIsTriedAgainSoon() throws Exception {
        long now = 1_000_000_000_000L;
        server.put("updates.json", list(keys, 1, entry(10_000_001, bytes("x"), ""), ""));
        assertThrows(IOException.class, () -> checker().run(now, OWN, 0, 459, () -> true));
        assertTrue(checker().due(now + OtaCheck.RETRY_MS, false));
    }

    /** Starts {@code build} as process {@code pid}; every earlier start ended as {@code end} says. */
    private OtaStore.Try start(long build, int pid, OtaStore.End end) throws Exception {
        return store.beginTry(build, pid, 1000 + pid, (p, at) -> {
            assertEquals(1000 + p, at);
            return end;
        });
    }

    private void folder() { store.setEnabled(false); store.setEnabled(true); }

    @Test public void threeCrashesDropTheUpdateAndAGoodStartResetsTheCount() throws Exception {
        folder();
        assertEquals(OtaStore.Try.GO, start(7, 1, OtaStore.End.CRASH));
        assertEquals(OtaStore.Try.AFTER_BAD_END, start(7, 2, OtaStore.End.CRASH));
        store.settled(7);
        assertEquals(OtaStore.Try.AFTER_BAD_END, start(7, 3, OtaStore.End.CRASH));
        store.survived();
        for (int i = 0; i < OtaStore.MAX_TRIES; i++) assertFalse(start(7, 10 + i, OtaStore.End.CRASH) == OtaStore.Try.GIVE_UP);
        assertEquals(OtaStore.Try.GIVE_UP, start(7, 20, OtaStore.End.CRASH));
        assertTrue(store.bad().contains(7L));
        assertEquals(OtaStore.Try.GO, start(8, 21, OtaStore.End.CRASH));
    }

    @Test public void forceStopsNeverCount() throws Exception {
        folder();
        for (int i = 0; i < 50; i++) assertEquals(OtaStore.Try.GO, start(7, i, OtaStore.End.OTHER));
        assertTrue(store.bad().stream().noneMatch(b -> b == 7));
    }

    @Test public void forceStopsBetweenCrashesDontHideThem() throws Exception {
        folder();
        start(7, 0, OtaStore.End.OTHER);
        for (int i = 1; i <= 4; i++) start(7, i, i % 2 == 0 ? OtaStore.End.CRASH : OtaStore.End.OTHER);
        start(7, 5, OtaStore.End.OTHER);
        assertEquals(OtaStore.Try.GIVE_UP, start(7, 6, OtaStore.End.CRASH));
    }

    @Test public void anEndAndroidHasntWrittenDownYetIsAskedAboutAgain() throws Exception {
        folder();
        start(7, 1, OtaStore.End.UNKNOWN);
        assertEquals(OtaStore.Try.AFTER_BAD_END, start(7, 2, OtaStore.End.UNKNOWN));
        assertEquals(OtaStore.Try.AFTER_BAD_END, start(7, 3, OtaStore.End.UNKNOWN));
        assertEquals(OtaStore.Try.GIVE_UP, start(7, 4, OtaStore.End.CRASH));
        for (int i = 0; i < 100; i++) assertFalse(start(8, i, OtaStore.End.UNKNOWN) == OtaStore.Try.GIVE_UP);
    }

    @Test public void onOldAndroidOnlyVeryEarlyEndsCount() throws Exception {
        folder();
        for (int i = 0; i < 10; i++) {
            assertEquals(i == 0 ? OtaStore.Try.GO : OtaStore.Try.AFTER_BAD_END, start(7, i, OtaStore.End.UNTOLD));
            store.settled(7);
        }
        store.survived();
        for (int i = 0; i < OtaStore.MAX_TRIES; i++) assertFalse(start(7, i, OtaStore.End.UNTOLD) == OtaStore.Try.GIVE_UP);
        assertEquals(OtaStore.Try.GIVE_UP, start(7, 9, OtaStore.End.UNTOLD));
    }

    @Test public void whichEndsAreCrashes() {
        int onScreen = 100, cached = 400;
        // crash, native crash, ANR, failed start
        for (int reason : new int[] { 4, 5, 6, 7 }) assertTrue(OtaExits.crashed(reason, 0, cached));
        // low memory, force stop, user stopped, dependency died, other, freezer, package updated
        for (int reason : new int[] { 0, 3, 8, 9, 10, 11, 12, 13, 14, 15, 16 }) assertFalse(OtaExits.crashed(reason, 0, onScreen));
        assertTrue(OtaExits.crashed(2, 11, cached));
        assertTrue(OtaExits.crashed(2, 9, onScreen));
        assertFalse(OtaExits.crashed(2, 9, cached));
        assertTrue(OtaExits.crashed(1, 10, onScreen));
        assertFalse(OtaExits.crashed(1, 0, cached));
    }

    @Test public void switchIsRemembered() {
        assertTrue(store.enabled());
        store.setEnabled(false);
        assertFalse(new OtaStore(tmp.getRoot().getPath()).enabled());
        store.setEnabled(true);
        assertTrue(store.enabled());
    }
}
