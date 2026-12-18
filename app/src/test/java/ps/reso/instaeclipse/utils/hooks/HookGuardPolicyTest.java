package ps.reso.instaeclipse.utils.hooks;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class HookGuardPolicyTest {

    private static List<String> stack(String... classes) { return Arrays.asList(classes); }

    private static final String GESTURE = "ps.reso.instaeclipse.mods.catalog.GestureHooks$3";

    @Test public void blamesFirstModsFrameAsOuterSimpleName() {
        assertEquals("GestureHooks", HookGuardPolicy.blame(stack("android.view.View", GESTURE, "ps.reso.instaeclipse.mods.ui.Other")));
        assertNull(HookGuardPolicy.blame(stack("android.view.View", "ps.reso.instaeclipse.utils.Foo")));
        assertNull(HookGuardPolicy.blame(null));
    }

    @Test public void partsShareTheirHooksQuarantine() {
        assertEquals("GestureHooks", HookGuardPolicy.baseName("GestureHooks.refresh"));
        assertEquals("X", HookGuardPolicy.baseName("X"));
        assertEquals("", HookGuardPolicy.baseName(null));
    }

    @Test public void twoStrikesQuarantineOnlyThatHook() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("457|1");
        assertEquals("GestureHooks", p.onCrash(stack(GESTURE), 120_000));
        assertFalse(p.shouldSkip("GestureHooks.pinch", false));
        p.onCrash(stack(GESTURE), 120_000);
        assertTrue(p.shouldSkip("GestureHooks.pinch", false));
        assertTrue(p.shouldSkip("GestureHooks.refresh", false));
        assertFalse(p.shouldSkip("ProfileTabsHook", false));
        assertFalse("core hooks always install", p.shouldSkip("GestureHooks", true));
        assertTrue(p.skipReason("GestureHooks").startsWith("quarantined"));
    }

    @Test public void dyingDuringInstallIsAStrike() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("b");
        p.beginInstall("ProfileTabsHook");
        // process dies; next start
        HookGuardPolicy next = HookGuardPolicy.parse(p.serialize());
        assertTrue(next.onProcessStart("b"));
        assertEquals(1, next.strikes("ProfileTabsHook"));
        next.beginInstall("ProfileTabsHook");
        HookGuardPolicy third = HookGuardPolicy.parse(next.serialize());
        third.onProcessStart("b");
        assertTrue(third.shouldSkip("ProfileTabsHook", false));
    }

    @Test public void finishedInstallClearsMarker() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("b");
        p.beginInstall("A");
        p.endInstall("A");
        HookGuardPolicy next = HookGuardPolicy.parse(p.serialize());
        assertFalse(next.onProcessStart("b"));
        assertEquals(0, next.strikes("A"));
    }

    @Test public void threeEarlyCrashesInARowEnterSafeMode() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("b");
        p.onCrash(Collections.emptyList(), 5_000);
        p.onCrash(Collections.emptyList(), 5_000);
        assertFalse(p.isSafeMode());
        p.onCrash(Collections.emptyList(), 5_000);
        assertTrue(p.isSafeMode());
        assertTrue(p.shouldSkip("Anything", false));
        assertFalse(p.shouldSkip("SettingsBridge", true));
        p.exitSafeMode();
        assertFalse(p.isSafeMode());
    }

    @Test public void lateCrashOrSurvivalResetsTheEarlyCount() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("b");
        p.onCrash(Collections.emptyList(), 5_000);
        p.onCrash(Collections.emptyList(), 5_000);
        p.onCrash(Collections.emptyList(), 90_000);
        p.onCrash(Collections.emptyList(), 5_000);
        assertFalse(p.isSafeMode());
        p.onCrash(stack(GESTURE), 90_000);
        p.onSurvivedEarlyWindow();
        assertEquals("unquarantined strikes are forgiven", 0, p.strikes("GestureHooks"));
    }

    @Test public void newBuildStartsClean() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("457|1");
        p.onCrash(stack(GESTURE), 90_000);
        p.onCrash(stack(GESTURE), 90_000);
        assertTrue(p.shouldSkip("GestureHooks", false));
        assertTrue(p.onProcessStart("458|1"));
        assertFalse(p.shouldSkip("GestureHooks", false));
    }

    @Test public void roundTripsAndToleratesDamage() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("4\t5\n7=x");
        p.onCrash(stack(GESTURE), 90_000);
        p.onCrash(stack(GESTURE), 90_000);
        HookGuardPolicy q = HookGuardPolicy.parse(p.serialize() + "strike=Bad\tnotanumber\ngarbage\n");
        assertEquals(p.serialize(), q.serialize());
        assertFalse(q.onProcessStart("4\t5\n7=x"));
        assertNotNull(HookGuardPolicy.parse(null));
    }

    @Test public void resetClearsQuarantine() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("b");
        p.onCrash(stack(GESTURE), 90_000);
        p.onCrash(stack(GESTURE), 90_000);
        p.resetQuarantine();
        assertTrue(p.quarantined().isEmpty());
        assertFalse(p.shouldSkip("GestureHooks", false));
    }

    // ── Startup segments (DexKit init + sweep): the marker covers the whole segment,
    // because a native abort inside it leaves no Java stack to blame. ──

    private static final String SEGMENT = "DexKitInit";

    /** Simulates one process that begins the segment and never ends it (native death). */
    private static HookGuardPolicy processDyingDuringSegment(HookGuardPolicy p, String buildKey) {
        p.onProcessStart(buildKey);
        p.beginInstall(SEGMENT);
        return HookGuardPolicy.parse(p.serialize()); // fake storage: only persisted text survives
    }

    @Test public void segmentDeathStrikesAndTwoStrikesPauseTheSegment() {
        HookGuardPolicy first = processDyingDuringSegment(new HookGuardPolicy(), "457|27|abc");
        HookGuardPolicy second = HookGuardPolicy.parse(first.serialize());
        second.onProcessStart("457|27|abc");
        assertEquals(1, second.strikes(SEGMENT));
        assertFalse(second.shouldSkip(SEGMENT, false));
        HookGuardPolicy third = processDyingDuringSegment(second, "457|27|abc");
        third.onProcessStart("457|27|abc");
        assertEquals(2, third.strikes(SEGMENT));
        assertTrue("segment paused after 2 deaths", third.shouldSkip(SEGMENT, false));
        assertTrue(third.skipReason(SEGMENT).startsWith("quarantined"));
        assertTrue(third.describe().toString().contains(SEGMENT));
    }

    @Test public void cleanSegmentCompletionLeavesNoMarker() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("457|27|abc");
        p.beginInstall(SEGMENT);
        p.endInstall(SEGMENT);
        HookGuardPolicy next = HookGuardPolicy.parse(p.serialize());
        assertFalse(next.onProcessStart("457|27|abc"));
        assertEquals(0, next.strikes(SEGMENT));
        assertFalse(next.shouldSkip(SEGMENT, false));
    }

    @Test public void threeConsecutiveSegmentDeathsOpenSafeMode() {
        HookGuardPolicy p = processDyingDuringSegment(new HookGuardPolicy(), "b");
        p = processDyingDuringSegment(p, "b");
        assertFalse(p.isSafeMode());
        p = processDyingDuringSegment(p, "b");
        // third death is resolved at this start:
        p.onProcessStart("b");
        assertTrue(p.isSafeMode());
        assertTrue(p.shouldSkip(SEGMENT, false));
        assertTrue(p.shouldSkip("AnyHookAtAll", false));
    }

    @Test public void survivingEarlyWindowForgivesStrikesButNotQuarantine() {
        HookGuardPolicy p = processDyingDuringSegment(new HookGuardPolicy(), "b");
        p.onProcessStart("b");
        assertEquals(1, p.strikes(SEGMENT));
        p.onSurvivedEarlyWindow();
        assertEquals(0, p.strikes(SEGMENT));
        // quarantined stays quarantined until a build change:
        HookGuardPolicy q = processDyingDuringSegment(p, "b");
        q.onProcessStart("b");
        q = processDyingDuringSegment(q, "b");
        q.onProcessStart("b");
        assertTrue(q.shouldSkip(SEGMENT, false));
        q.onSurvivedEarlyWindow();
        assertTrue(q.shouldSkip(SEGMENT, false));
    }

    @Test public void newIgOrModuleBuildRetriesQuarantinedSegment() {
        HookGuardPolicy p = processDyingDuringSegment(new HookGuardPolicy(), "457|27|abc");
        p = processDyingDuringSegment(p, "457|27|abc");
        p.onProcessStart("457|27|abc");
        assertTrue(p.shouldSkip(SEGMENT, false));
        // Instagram update: auto-retry on the new build.
        assertTrue(p.onProcessStart("458|27|abc"));
        assertFalse(p.shouldSkip(SEGMENT, false));
        assertEquals(0, p.strikes(SEGMENT));
        // Module update: also a fresh start.
        HookGuardPolicy q = processDyingDuringSegment(new HookGuardPolicy(), "458|27|abc");
        q = processDyingDuringSegment(q, "458|27|abc");
        q.onProcessStart("458|27|abc");
        assertTrue(q.shouldSkip(SEGMENT, false));
        q.onProcessStart("458|28|def");
        assertFalse(q.shouldSkip(SEGMENT, false));
    }

    @Test public void javaCrashDuringSegmentBlamesTheSegmentNotTheStack() {
        HookGuardPolicy p = new HookGuardPolicy();
        p.onProcessStart("b");
        assertEquals(SEGMENT, p.onCrashInSegment(SEGMENT, 5_000));
        assertEquals(1, p.strikes(SEGMENT));
        assertEquals(0, p.strikes("GestureHooks"));
        p.onCrashInSegment(SEGMENT, 5_000);
        assertTrue(p.shouldSkip(SEGMENT, false));
        assertNull(p.onCrashInSegment("", 5_000));
        assertNull(p.onCrashInSegment(null, 5_000));
    }

    @Test public void manualResetUnpausesSegmentAndExitsSafeModeForSameBuild() {
        HookGuardPolicy p = processDyingDuringSegment(new HookGuardPolicy(), "457|27|abc");
        p = processDyingDuringSegment(p, "457|27|abc");
        p = processDyingDuringSegment(p, "457|27|abc");
        p.onProcessStart("457|27|abc");
        assertTrue(p.isSafeMode());
        assertTrue(p.shouldSkip(SEGMENT, false));
        p.resetAll();
        assertFalse(p.isSafeMode());
        assertFalse(p.shouldSkip(SEGMENT, false));
        assertEquals(0, p.strikes(SEGMENT));
        assertTrue(p.quarantined().isEmpty());
        // Same build, next process: nothing resurrects, the segment just retries.
        HookGuardPolicy next = HookGuardPolicy.parse(p.serialize());
        assertFalse(next.onProcessStart("457|27|abc"));
        assertFalse(next.shouldSkip(SEGMENT, false));
    }

    @Test public void killsAreNotCrashesButCrashesAndUnknownReasonsAre() {
        org.junit.Assert.assertFalse(HookGuardPolicy.isCrashExit(HookGuardPolicy.exitName(10))); // user swipe / force stop
        org.junit.Assert.assertFalse(HookGuardPolicy.isCrashExit(HookGuardPolicy.exitName(2)));  // kill -9 (root restart)
        org.junit.Assert.assertFalse(HookGuardPolicy.isCrashExit(HookGuardPolicy.exitName(3)));  // low memory
        org.junit.Assert.assertTrue(HookGuardPolicy.isCrashExit(HookGuardPolicy.exitName(5)));   // native crash
        org.junit.Assert.assertTrue(HookGuardPolicy.isCrashExit(HookGuardPolicy.exitName(6)));   // ANR
        org.junit.Assert.assertTrue(HookGuardPolicy.isCrashExit(HookGuardPolicy.exitName(99)));  // unknown: stay safe
    }
}
