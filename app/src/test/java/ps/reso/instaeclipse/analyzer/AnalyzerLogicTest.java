package ps.reso.instaeclipse.analyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import ps.reso.instaeclipse.analyzer.AnalyzerLogic.Event;
import ps.reso.instaeclipse.analyzer.AnalyzerLogic.ListState;
import ps.reso.instaeclipse.analyzer.AnalyzerLogic.Person;

public class AnalyzerLogicTest {

    private static final String F = AnalyzerLogic.FOLLOWERS, G = AnalyzerLogic.FOLLOWING;

    private static List<Person> people(String... ids) {
        List<Person> out = new ArrayList<>();
        for (String id : ids) out.add(new Person(id, "u" + id, "Name " + id, "https://x/a/" + id + ".jpg?sig=1"));
        return out;
    }

    private static List<String> ids(List<Event> events, String type) {
        List<String> out = new ArrayList<>();
        for (Event e : events) if (type.equals(e.type)) out.add(e.id);
        return out;
    }

    @Test public void firstLookIsABaselineWithoutEvents() {
        ListState s = new ListState();
        assertTrue(AnalyzerLogic.observe(s, F, people("1", "2", "3"), false, 10).isEmpty());
        assertTrue(s.baselined);
        assertEquals(3, s.presentIds().size());
        assertEquals(0, s.lastFull);
    }

    @Test public void newFollowersAboveTheFirstKnownPerson() {
        ListState s = new ListState();
        AnalyzerLogic.observe(s, F, people("1", "2", "3"), false, 10);
        // 9 and 8 followed since; 7 is an older follower further down that wasn't loaded before
        List<Event> e = AnalyzerLogic.observe(s, F, people("9", "8", "1", "2", "3", "7"), false, 20);
        assertEquals(Arrays.asList("9", "8"), ids(e, AnalyzerLogic.NEW_FOLLOWER));
        assertTrue(s.presentIds().contains("7"));
        assertEquals(2, e.size());
    }

    @Test public void aPartOfAListNeverSaysAnyoneLeft() {
        ListState s = new ListState();
        AnalyzerLogic.observe(s, F, people("1", "2", "3"), false, 10);
        List<Event> e = AnalyzerLogic.observe(s, F, people("1"), false, 20);
        assertTrue(e.isEmpty());
        assertEquals(3, s.presentIds().size());
    }

    @Test public void aFullListFindsWhoLeft() {
        ListState s = new ListState();
        AnalyzerLogic.observe(s, F, people("1", "2", "3"), false, 10);
        List<Event> e = AnalyzerLogic.observe(s, F, people("4", "1", "3"), true, 20);
        assertEquals(Arrays.asList("2"), ids(e, AnalyzerLogic.LOST_FOLLOWER));
        assertEquals(Arrays.asList("4"), ids(e, AnalyzerLogic.NEW_FOLLOWER));
        assertFalse(s.presentIds().contains("2"));
        assertEquals(20, s.lastFull);
        assertTrue(AnalyzerLogic.unconfirmed(e.get(0).type.equals(AnalyzerLogic.LOST_FOLLOWER) ? e.get(0) : e.get(1)));
        // seen again before another whole list: the loss is taken back, nothing new
        List<Event> again = AnalyzerLogic.observe(s, F, people("2", "4", "1"), false, 30);
        assertTrue(again.isEmpty());
        assertEquals(Arrays.asList("2"), s.retracted);
        assertTrue(s.presentIds().contains("2"));
    }

    @Test public void aConfirmedLossThenBackIsNewAgain() {
        ListState s = new ListState();
        AnalyzerLogic.observe(s, F, people("1", "2", "3"), true, 10);
        AnalyzerLogic.observe(s, F, people("1", "3"), true, 20);
        List<Event> second = AnalyzerLogic.observe(s, F, people("1", "3"), true, 30);
        assertTrue(second.isEmpty());
        assertEquals(Arrays.asList("2"), s.confirmed);
        List<Event> back = AnalyzerLogic.observe(s, F, people("2", "1", "3"), false, 40);
        assertEquals(Arrays.asList("2"), ids(back, AnalyzerLogic.NEW_FOLLOWER));
    }

    @Test public void noOverlapGivesNoEvents() {
        ListState s = new ListState();
        AnalyzerLogic.observe(s, F, people("1"), false, 10);
        assertTrue(AnalyzerLogic.observe(s, F, people("5", "6"), false, 20).isEmpty());
    }

    @Test public void followingListOnlyCountsFullListsAfterAFullList() {
        ListState s = new ListState();
        AnalyzerLogic.observe(s, G, people("1", "2"), false, 10);
        // a partial look at Following: order is not by date, so nothing is proven
        assertTrue(AnalyzerLogic.observe(s, G, people("9", "1", "2"), false, 20).isEmpty());
        // first full list: who isn't there is gone, but unknown people may just be unseen
        List<Event> first = AnalyzerLogic.observe(s, G, people("1", "9", "5"), true, 30);
        assertEquals(Arrays.asList("2"), ids(first, AnalyzerLogic.YOU_UNFOLLOWED));
        assertTrue(ids(first, AnalyzerLogic.YOU_FOLLOWED).isEmpty());
        // after a full list, a full list shows follows made elsewhere (noticed, not exact)
        List<Event> second = AnalyzerLogic.observe(s, G, people("1", "9", "5", "6"), true, 40);
        assertEquals(Arrays.asList("6"), ids(second, AnalyzerLogic.YOU_FOLLOWED));
        assertFalse(second.get(0).exact);
    }

    @Test public void ownActionsAreExactAndNotReportedTwice() {
        ListState g = new ListState();
        AnalyzerLogic.observe(g, G, people("1", "2"), true, 10);
        Event follow = AnalyzerLogic.action(g, true, new Person("7", "u7", null, null), 15);
        assertTrue(follow.exact);
        assertEquals(AnalyzerLogic.YOU_FOLLOWED, follow.type);
        Event unfollow = AnalyzerLogic.action(g, false, new Person("2", "u2", null, null), 16);
        assertEquals(AnalyzerLogic.YOU_UNFOLLOWED, unfollow.type);
        // the next full list agrees with the actions: nothing new
        assertTrue(AnalyzerLogic.observe(g, G, people("1", "7"), true, 20).isEmpty());
    }

    @Test public void profileChanges() {
        ListState s = new ListState();
        AnalyzerLogic.observe(s, F, people("1"), false, 10);
        Person renamed = new Person("1", "newname", "Name 1", "https://x/a/1.jpg?sig=2");
        List<Event> e = AnalyzerLogic.observe(s, F, Arrays.asList(renamed), false, 20);
        assertEquals(1, e.size());
        assertEquals(AnalyzerLogic.PROFILE_CHANGE, e.get(0).type);
        assertEquals("username u1 → newname", e.get(0).detail);
        Person photo = new Person("1", "newname", "Name 1", "https://y/b/other.jpg?sig=3");
        assertEquals("photo", AnalyzerLogic.observe(s, F, Arrays.asList(photo), false, 30).get(0).detail);
        assertEquals("1.jpg", AnalyzerLogic.picKey("https://x/a/1.jpg?sig=2"));
        assertNull(AnalyzerLogic.picKey(""));
    }

    @Test public void relations() {
        ListState f = new ListState(), g = new ListState();
        AnalyzerLogic.observe(f, F, people("1", "2", "3"), true, 10);
        AnalyzerLogic.observe(g, G, people("2", "3", "4"), true, 10);
        assertEquals(1, AnalyzerLogic.notFollowingBack(f, g).size());
        assertEquals("4", AnalyzerLogic.notFollowingBack(f, g).get(0).id);
        assertEquals(0, AnalyzerLogic.notFollowingBack(f, g, java.util.Collections.singleton("4")).size());
        assertEquals("1", AnalyzerLogic.youDontFollowBack(f, g).get(0).id);
        assertEquals(2, AnalyzerLogic.mutual(f, g).size());
    }

    @Test public void rangesAndPerDay() {
        long day = AnalyzerLogic.DAY, now = 100 * day + 5000;
        assertEquals(now - 7 * day, AnalyzerLogic.rangeStart(now, 7));
        assertEquals(now - 30 * day, AnalyzerLogic.rangeStart(now, 30));
        assertEquals(0, AnalyzerLogic.rangeStart(now, 0));
        List<Event> ev = Arrays.asList(
                new Event(now, AnalyzerLogic.NEW_FOLLOWER, "1", null, null, null, false),
                new Event(now - day, AnalyzerLogic.NEW_FOLLOWER, "2", null, null, null, false),
                new Event(now - day, AnalyzerLogic.LOST_FOLLOWER, "3", null, null, null, false),
                new Event(now - 20 * day, AnalyzerLogic.NEW_FOLLOWER, "4", null, null, null, false));
        assertEquals(3, AnalyzerLogic.inRange(ev, AnalyzerLogic.rangeStart(now, 7), now).size());
        assertEquals(3, AnalyzerLogic.count(AnalyzerLogic.inRange(ev, AnalyzerLogic.rangeStart(now, 30), now), AnalyzerLogic.NEW_FOLLOWER));
        int[] per = AnalyzerLogic.perDay(ev, AnalyzerLogic.NEW_FOLLOWER, 100 * day, 14);
        assertEquals(14, per.length);
        assertEquals(1, per[13]);
        assertEquals(1, per[12]);
        assertEquals(0, per[0]);
    }

    @Test public void samples() {
        assertTrue(AnalyzerLogic.keepSample(0, -1, -1, 5, 10, 10));
        assertFalse(AnalyzerLogic.keepSample(1000, 10, 10, 2000, 10, 10));
        assertTrue(AnalyzerLogic.keepSample(1000, 10, 10, 2000, 11, 10));
        assertTrue(AnalyzerLogic.keepSample(0 + 1, 10, 10, 6 * 3_600_000L + 1, 10, 10));
    }

    @Test public void csv() {
        assertEquals("\"a,b\"", AnalyzerLogic.csvField("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", AnalyzerLogic.csvField("say \"hi\""));
        assertEquals("'=SUM(A1)", AnalyzerLogic.csvField("=SUM(A1)"));
        assertEquals("", AnalyzerLogic.csvField(null));
        String csv = AnalyzerLogic.eventsCsv(Arrays.asList(
                new Event(0, AnalyzerLogic.YOU_FOLLOWED, "7", "u7", "Seven, Jr", null, true)));
        assertEquals("time,change,exact_time,username,full_name,user_id,details\n"
                + "1970-01-01T00:00:00Z,you_followed,yes,u7,\"Seven, Jr\",7,\n", csv);
        assertTrue(AnalyzerLogic.peopleCsv(people("1")).startsWith("username,full_name,user_id\nu1,Name 1,1\n"));
    }

    @Test public void exactCountsFromTabTitles() {
        assertEquals(0, AnalyzerLogic.exactCount("0 followers"));
        assertEquals(3, AnalyzerLogic.exactCount("3 following"));
        assertEquals(1234, AnalyzerLogic.exactCount("1,234 followers"));
        assertEquals(1234, AnalyzerLogic.exactCount("1.234 Follower"));
        assertEquals(-1, AnalyzerLogic.exactCount("1.2K followers"));
        assertEquals(-1, AnalyzerLogic.exactCount("12,5 k abonnés"));
        assertEquals(-1, AnalyzerLogic.exactCount("followers"));
        assertEquals(-1, AnalyzerLogic.exactCount(null));
    }
}
