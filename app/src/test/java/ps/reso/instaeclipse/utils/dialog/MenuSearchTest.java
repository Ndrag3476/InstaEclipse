package ps.reso.instaeclipse.utils.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class MenuSearchTest {
    @Test public void caseAndAccentInsensitive() {
        assertTrue(MenuSearch.matches("GHOST", "Hide DM seen", "Ghost mode"));
        assertTrue(MenuSearch.matches("telecharger", "Télécharger les stories", "Média"));
    }

    @Test public void wordPrefixesInAnyOrder() {
        assertTrue(MenuSearch.matches("seen hide", "Hide DM Seen", "Ghost"));
        assertTrue(MenuSearch.matches("down", "Download Reels", "Downloader"));
        assertFalse(MenuSearch.matches("own", "Download Reels", "Downloader"));
    }

    @Test public void emptyQueryMatchesNothing() {
        assertFalse(MenuSearch.matches("  ", "Anything", "Any"));
    }

    @Test public void punctuationIgnored() {
        assertTrue(MenuSearch.matches("follows you", "Show \"Follows You\" on Profiles", "Profiles"));
    }

    @Test public void labelMatchesRankAboveSectionMatches() {
        List<String> labels = List.of("Keep disappearing messages", "Messages lock", "Hide typing");
        List<String> sections = List.of("Messages", "Lock", "Messages");
        assertEquals(List.of(1, 0, 2), MenuSearch.search("messages", labels, sections));
    }

    @Test public void englishNamesAlsoMatch() {
        List<String> labels = List.of("Barra de navegação de vidro", "De ponta a ponta");
        List<String> sections = List.of("Tema", "Tema");
        List<String> english = List.of("Glass navigation bar", "Edge to edge");
        assertEquals(List.of(1), MenuSearch.search("edge", labels, sections, english));
        assertEquals(List.of(1), MenuSearch.search("ponta", labels, sections, english));
        assertEquals(List.of(), MenuSearch.search("edge", labels, sections));
    }

    @Test public void pausedOnlySectionsFollowThePausedState() {
        assertFalse(MenuSearch.sectionVisible("showSafetyPauseSection", false));
        assertTrue(MenuSearch.sectionVisible("showSafetyPauseSection", true));
        assertTrue(MenuSearch.sectionVisible("showGhostOptions", false));
    }

    @Test public void focusScrollYCentersAndClampsCleanly() {
        // Non-scrollable content stays at 0.
        assertEquals(0, MenuSearch.computeFocusScrollY(100, 120, 1000, 900, 48));
        // Near top clamps to 0.
        assertEquals(0, MenuSearch.computeFocusScrollY(20, 120, 1000, 3000, 48));
        // Mid-list row lands around the upper third: lead = (1000 - 100) / 3 = 300 -> 1500 - 300 = 1200.
        assertEquals(1200, MenuSearch.computeFocusScrollY(1500, 100, 1000, 3000, 48));
        // Near bottom clamps to maxScroll = 3000 - 1000 = 2000.
        assertEquals(2000, MenuSearch.computeFocusScrollY(2850, 100, 1000, 3000, 48));
    }

    @Test public void rowLabelMatchingHandlesAnnotationsWithoutFalsePrefixes() {
        assertTrue(MenuSearch.matchesRowLabel("Hide DM seen", "Hide DM seen", "New"));
        assertTrue(MenuSearch.matchesRowLabel("Glass tab bar (Restart Instagram to apply)", "Glass tab bar", "New"));
        assertTrue(MenuSearch.matchesRowLabel("Open Home on Following · Restart", "Open Home on Following", "New"));
        assertTrue(MenuSearch.matchesRowLabel("Download button in View Once New", "Download button in View Once", "New"));
        assertTrue(MenuSearch.matchesRowLabel("Call block\nUnsupported on this version", "Call block", "New"));
        assertFalse(MenuSearch.matchesRowLabel("Mark as read eye button", "Mark as read", "New"));
        assertFalse(MenuSearch.matchesRowLabel("Hide DM seen", "Hide DM", "New"));
    }
}
