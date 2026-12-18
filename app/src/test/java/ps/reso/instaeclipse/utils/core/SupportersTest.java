package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34)
public class SupportersTest {
    private static Supporters of(String lists) throws Exception { return Supporters.of(new JSONObject("{\"supporters\":" + lists + "}")); }

    @Test public void readsNamesAndTheChosenProject() throws Exception {
        Supporters s = of("{\"picker\":[{\"name\":\"Sam\",\"project\":\"Some app\"}],"
                + "\"gold\":[{\"name\":\" Lee \"},{\"name\":\"\"},5]}");
        assertEquals("Some app", s.in(Supporters.Tier.PICKER).get(0).project);
        List<Supporters.Person> gold = s.in(Supporters.Tier.GOLD);
        assertEquals(1, gold.size());
        assertEquals("Lee", gold.get(0).name);
        assertNull(gold.get(0).project);
        assertTrue(s.in(Supporters.Tier.SUPPORTER).isEmpty());
    }

    @Test public void anUnexpectedFileGivesEmptyLists() throws Exception {
        for (Supporters.Tier t : Supporters.Tier.values()) {
            assertTrue(of("5").in(t).isEmpty());
            assertTrue(Supporters.of(new JSONObject()).in(t).isEmpty());
        }
    }
}
