package ps.reso.instaeclipse.analyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Bundle;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AnalyzerStoreTest {

    private static final String ME = "77";
    private AnalyzerStore store;

    @Before public void setUp() {
        Context ctx = ApplicationProvider.getApplicationContext();
        ctx.deleteDatabase("an_test.db");
        store = AnalyzerStore.open(ctx, "an_test.db");
    }

    @After public void tearDown() { store.close(); }

    private void list(String list, boolean complete, String session, String[] ids, boolean last) {
        Bundle b = new Bundle();
        b.putString("account", ME);
        b.putString("list", list);
        b.putString("session", session);
        String[] names = new String[ids.length];
        for (int i = 0; i < ids.length; i++) names[i] = "user" + ids[i];
        b.putStringArray("ids", ids);
        b.putStringArray("usernames", names);
        b.putBoolean("last", last);
        b.putBoolean("complete", complete);
        store.receive("an_list", b);
    }

    private void whole(String list, String session, String... ids) { list(list, true, session, ids, true); }

    private int count(String type) {
        return AnalyzerLogic.count(store.events(ME), type);
    }

    @Test public void listsArriveInPartsAndOnlyCountWhenComplete() {
        list("followers", false, "s1", new String[]{"1", "2"}, false);
        assertEquals(0, store.state(ME, "followers").people.size()); // not the last part yet
        list("followers", false, "s1", new String[]{"3"}, true);
        assertEquals(3, store.state(ME, "followers").people.size());
        assertEquals(0, store.events(ME).size()); // the first look is the starting point
    }

    @Test public void lostIsUnconfirmedUntilTheNextWholeList() {
        whole("followers", "a", "1", "2", "3");
        whole("followers", "b", "1", "2");
        List<AnalyzerLogic.Event> ev = store.events(ME);
        assertEquals(1, count(AnalyzerLogic.LOST_FOLLOWER));
        assertTrue(AnalyzerLogic.unconfirmed(ev.get(0)));
        whole("followers", "c", "1", "2");
        ev = store.events(ME);
        assertEquals(1, ev.size());
        assertFalse(AnalyzerLogic.unconfirmed(ev.get(0)));
        assertNull(ev.get(0).detail);
    }

    @Test public void aWrongLossIsTakenBack() {
        whole("followers", "a", "1", "2", "3");
        whole("followers", "b", "1", "2"); // 3 missing once (a row Instagram left out)
        assertEquals(1, count(AnalyzerLogic.LOST_FOLLOWER));
        list("followers", false, "c", new String[]{"1", "2", "3"}, true);
        assertEquals(0, store.events(ME).size());
        assertTrue(store.state(ME, "followers").people.get("3").present);
    }

    @Test public void newFollowersAtTheTopAreNoted() {
        whole("followers", "a", "1", "2");
        list("followers", false, "b", new String[]{"9", "1", "2"}, true);
        assertEquals(1, count(AnalyzerLogic.NEW_FOLLOWER));
    }

    @Test public void ownActionsHaveExactTimesAndCountOnce() {
        Bundle b = new Bundle();
        b.putString("account", ME);
        b.putString("uid", "5");
        b.putString("username", "five");
        b.putBoolean("follow", true);
        b.putLong("ts", System.currentTimeMillis());
        store.receive("an_action", b);
        store.receive("an_action", b); // the same tap through a second path
        List<AnalyzerLogic.Event> ev = store.events(ME);
        assertEquals(1, ev.size());
        assertTrue(ev.get(0).exact);
        assertTrue(store.state(ME, "following").people.get("5").present);
    }

    @Test public void countsAndAccount() {
        Bundle b = new Bundle();
        b.putString("account", ME);
        b.putString("accountName", "me.here");
        b.putInt("followers", 10);
        b.putInt("following", 3);
        store.receive("an_counts", b);
        store.receive("an_counts", b); // unchanged and recent: no second sample
        assertEquals(1, store.counts(ME).size());
        assertEquals(10, store.counts(ME).get(0)[1]);
        assertEquals("me.here", store.accounts().get(ME)[0]);
    }

    @Test public void badInputIsIgnored() {
        Bundle b = new Bundle();
        b.putString("account", "not a number");
        b.putInt("followers", 1);
        b.putInt("following", 1);
        store.receive("an_counts", b);
        assertTrue(store.accounts().isEmpty());
        whole("followers", "a", "1");
        list("followers", true, "bad session!", new String[]{"2"}, true);
        assertEquals(1, store.state(ME, "followers").people.size());
    }

    @Test public void forgettingAnAccountRemovesEverything() {
        whole("followers", "a", "1");
        store.clear(ME);
        assertTrue(store.state(ME, "followers").people.isEmpty());
        assertTrue(store.events(ME).isEmpty());
    }

    @Test public void keepListAddsAndRemoves() {
        store.setKeep(ME, "5", "five", true);
        store.setKeep(ME, "6", "six", true);
        store.setKeep(ME, "x", "bad", true); // not a user id
        assertEquals(2, store.keep(ME).size());
        store.setKeep(ME, "5", null, false);
        assertEquals(1, store.keep(ME).size());
        assertTrue(store.keep(ME).containsKey("6"));
    }

    @Test public void updateLogRecordsAndCountsQuickChecks() {
        Bundle b = new Bundle();
        b.putString("account", ME);
        b.putString("kind", "full");
        b.putString("list", "both");
        b.putInt("pages", 12);
        b.putInt("people", 300);
        b.putString("result", "complete");
        store.receive("an_log", b);
        Bundle q = new Bundle();
        q.putString("account", ME);
        q.putString("kind", "quick");
        q.putString("result", "complete");
        store.receive("an_log", q);
        Bundle bad = new Bundle();
        bad.putString("account", ME);
        bad.putString("kind", "rm -rf");
        bad.putString("result", "complete");
        store.receive("an_log", bad);
        List<AnalyzerStore.LogEntry> log = store.log(ME);
        assertEquals(2, log.size());
        assertTrue(store.lastFullUpdate(ME) > 0);
        assertEquals(1, store.quickChecks(ME, 0));
    }

    @Test public void captureSwitchesDropWhatIsOff() {
        AnalyzerSettings.Capture none = new AnalyzerSettings.Capture(false, false, true, 0);
        Bundle b = new Bundle();
        b.putString("account", ME);
        b.putString("list", "followers");
        b.putString("session", "s9");
        b.putStringArray("ids", new String[]{"1"});
        b.putBoolean("last", true);
        b.putBoolean("complete", true);
        store.receive("an_list", b, none);
        assertEquals(0, store.state(ME, "followers").people.size());
        Bundle a = new Bundle();
        a.putString("account", ME);
        a.putString("uid", "9");
        a.putBoolean("follow", true);
        store.receive("an_action", a, none);
        assertEquals(0, store.events(ME).size());
    }

    @Test public void pruneDropsOldChangesOnly() {
        long now = System.currentTimeMillis();
        store.action(ME, true, new AnalyzerLogic.Person("1", "one", null, null), now - 400 * AnalyzerLogic.DAY);
        store.action(ME, true, new AnalyzerLogic.Person("2", "two", null, null), now);
        assertEquals(0, store.prune(ME, 0));
        assertEquals(1, store.prune(ME, now - 365 * AnalyzerLogic.DAY));
        assertEquals(1, store.events(ME).size());
    }

    @Test public void reminderAndFullAvailability() {
        long now = 100 * AnalyzerLogic.DAY;
        assertFalse(AnalyzerSettings.reminderDue(0, 0, now));
        assertTrue(AnalyzerSettings.reminderDue(7, 0, now));
        assertFalse(AnalyzerSettings.reminderDue(7, now - 2 * AnalyzerLogic.DAY, now));
        assertTrue(AnalyzerSettings.reminderDue(7, now - 8 * AnalyzerLogic.DAY, now));
        assertTrue(AnalyzerSettings.fullAvailable(0, now));
        assertFalse(AnalyzerSettings.fullAvailable(now - 3_600_000L, now));
    }
}
