package ps.reso.instaeclipse.utils.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * The reset ("Reset Paused Features") screen only has a row in the main menu while
 * {@link ps.reso.instaeclipse.utils.crash.StartupGuard#hasPausedWork()} is true.
 * Search must follow the same rule, or the screen leaks into results while nothing is paused.
 */
public class MenuSearchIndexVisibilityTest {

    /** Title of {@code ig_dialog_section_safety_pause}; stands in for the localized label. */
    private static final String RESET_TITLE = "Reset Paused Features";

    private static List<String> sectionNames() {
        List<String> names = new ArrayList<>();
        for (Object[] sec : MenuSearchIndex.SECTIONS) names.add((String) sec[0]);
        return names;
    }

    /** Labels as the search cache builds them, section name standing in for each localized title. */
    private static List<String> searchableLabels(boolean pausedWork) {
        List<String> labels = new ArrayList<>();
        for (String name : sectionNames()) {
            if (!MenuSearch.sectionVisible(name, pausedWork)) continue;
            labels.add("showSafetyPauseSection".equals(name) ? RESET_TITLE : name);
        }
        return labels;
    }

    @Test public void resetScreenHidesWhileNothingIsPaused() {
        List<String> visible = searchableLabels(false);
        assertTrue("index still knows the reset screen", sectionNames().contains("showSafetyPauseSection"));
        assertFalse(visible.contains(RESET_TITLE));
        assertEquals(sectionNames().size() - 1, visible.size());
    }

    @Test public void resetScreenShowsWhileSomethingIsPaused() {
        List<String> visible = searchableLabels(true);
        assertTrue(visible.contains(RESET_TITLE));
        assertEquals(sectionNames().size(), visible.size());
    }

    @Test public void onlyTheResetScreenDependsOnPausedState() {
        for (String name : sectionNames()) {
            boolean staysVisible = MenuSearch.sectionVisible(name, false) && MenuSearch.sectionVisible(name, true);
            if ("showSafetyPauseSection".equals(name)) {
                assertFalse("reset screen follows the paused state", staysVisible);
            } else {
                assertTrue(name + " must stay searchable", staysVisible);
            }
        }
    }

    @Test public void searchFindsNoResetScreenWhileNothingIsPaused() {
        List<String> quiet = searchableLabels(false);
        assertTrue(MenuSearch.matches("paused", RESET_TITLE, ""));
        assertEquals(0, MenuSearch.search("paused", quiet, emptySections(quiet.size())).size());
        assertEquals(0, MenuSearch.search("reset", quiet, emptySections(quiet.size())).size());

        List<String> paused = searchableLabels(true);
        assertEquals(1, MenuSearch.search("paused", paused, emptySections(paused.size())).size());
    }

    private static List<String> emptySections(int size) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < size; i++) out.add("");
        return out;
    }
}
