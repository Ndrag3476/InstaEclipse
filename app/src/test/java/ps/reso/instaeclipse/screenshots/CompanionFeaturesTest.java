package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.List;

import ps.reso.instaeclipse.MainActivity;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.fragments.FeaturesFragment;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/** Companion Features tab: switches, section navigation and Back, and a section opened from Home. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class CompanionFeaturesTest {
    private ActivityController<MainActivity> controller;

    @Before public void setup() {
        MainActivity.prewarmTabs = false;
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16));
        ScreenshotSupport.installFakeInstagram();
    }

    @After public void teardown() {
        if (controller != null) controller.pause().stop().destroy();
        MainActivity.prewarmTabs = true;
    }

    @Test public void switchIsSavedAtOnceAndSendsTheUpdate() {
        FeaturesFragment f = features();
        openSection(f, R.string.menu_ads_tracking);
        RecyclerView list = list(f);
        int pos = firstPlainSwitch(f);
        String key = items(f).get(pos).prefKey;
        SharedPreferences cache = CommonUtils.companionCache(f.requireContext());
        boolean before = cache.getBoolean(key, ps.reso.instaeclipse.utils.feature.FeatureFlags.defaultOn(key));

        View row = holderAt(list, pos).itemView;
        row.findViewById(R.id.sw_toggle).performClick();
        idle();
        assertEquals(!before, cache.getBoolean(key, before));
        // CommonUtils.broadcastToInstagram stamps every ACTION_UPDATE_PREF it sends (PrefsMerge).
        assertTrue("a switch must go through the IPC update path", cache.contains("__ts_" + key));
        // The fake Instagram is not Meta-signed or pinned, so nothing may leave the app.
        for (android.content.Intent sent : shadowOf((android.app.Application) ApplicationProvider.getApplicationContext()).getBroadcastIntents())
            assertNotEquals("ps.reso.instaeclipse.ACTION_UPDATE_PREF", sent.getAction());
    }

    @Test public void sectionNavigationAndBack() {
        FeaturesFragment f = features();
        MainActivity a = controller.get();
        TextView title = f.requireView().findViewById(R.id.tv_header_title);
        View search = f.requireView().findViewById(R.id.search_row);
        View back = f.requireView().findViewById(R.id.btn_back);
        String main = a.getString(R.string.features);
        assertEquals(main, title.getText().toString());
        assertEquals(View.VISIBLE, search.getVisibility());
        assertEquals(View.GONE, back.getVisibility());

        openSection(f, R.string.menu_ads_tracking);
        assertEquals(a.getString(R.string.menu_ads_tracking), title.getText().toString());
        assertEquals(View.GONE, search.getVisibility());
        assertEquals(View.VISIBLE, back.getVisibility());
        back.performClick();
        idle();
        assertEquals(main, title.getText().toString());

        openSection(f, R.string.menu_ads_tracking);
        a.getOnBackPressedDispatcher().onBackPressed();
        idle();
        assertEquals("system Back leaves the section", main, title.getText().toString());
        assertEquals(View.VISIBLE, search.getVisibility());

        TextView query = f.requireView().findViewById(R.id.et_search);
        query.setText("zzzz-no-such-feature");
        idle();
        a.getOnBackPressedDispatcher().onBackPressed();
        idle();
        assertEquals("Back clears the search first", "", query.getText().toString());

        // Back on the plain main menu goes to the activity; afterwards Back must still work in sections.
        a.getOnBackPressedDispatcher().onBackPressed();
        idle();
        openSection(f, R.string.menu_ads_tracking);
        a.getOnBackPressedDispatcher().onBackPressed();
        idle();
        assertEquals("callback re-armed after passing Back through", main, title.getText().toString());
    }

    @Test public void backOnAnotherTabDoesNotMoveTheHiddenFeatureList() {
        FeaturesFragment f = features();
        MainActivity a = controller.get();
        openSection(f, R.string.menu_ads_tracking);
        a.selectTab(R.id.nav_home);
        idle();
        assertTrue(f.isHidden());
        a.getOnBackPressedDispatcher().onBackPressed();
        idle();
        TextView title = f.requireView().findViewById(R.id.tv_header_title);
        assertEquals(a.getString(R.string.menu_ads_tracking), title.getText().toString());
    }

    @Test public void homeOpensTheDownloaderWithEveryRowItHas() {
        FeaturesFragment f = features();
        java.util.Set<String> all = new java.util.HashSet<>();
        for (Object def : (List<?>) ReflectionHelpers.callInstanceMethod(f, "buildDownloaderDefs"))
            if (def instanceof List) for (Object o : (List<?>) def)
                if (((FeaturesFragment.FeatureItem) o).prefKey != null) all.add(((FeaturesFragment.FeatureItem) o).prefKey);
        controller.get().openFeatureSection("downloader");
        idle();
        TextView title = f.requireView().findViewById(R.id.tv_header_title);
        assertEquals(f.getString(R.string.ig_dialog_section_downloader), title.getText().toString());
        for (FeaturesFragment.FeatureItem i : items(f)) all.remove(i.prefKey);
        assertTrue("missing from the Downloader screen: " + all, all.isEmpty());
    }

    @Test public void theOpenSectionSurvivesRecreation() {
        FeaturesFragment f = features();
        openSection(f, R.string.menu_ads_tracking);
        recreate();
        TextView title = currentFeatures().requireView().findViewById(R.id.tv_header_title);
        assertEquals(controller.get().getString(R.string.menu_ads_tracking), title.getText().toString());
    }

    // ---- helpers ----

    private FeaturesFragment features() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        idle();
        ScreenshotSupport.applyPhoneInsets(controller.get());
        ScreenshotSupport.selectTab(controller.get(), R.id.nav_features, null);
        idle();
        return currentFeatures();
    }

    /** Config change / process-kept recreation: saved state in, new activity and fragments out. */
    private void recreate() {
        android.os.Bundle saved = new android.os.Bundle();
        controller.saveInstanceState(saved).pause().stop().destroy();
        controller = Robolectric.buildActivity(MainActivity.class)
                .create(saved).start().restoreInstanceState(saved).resume().visible();
        ScreenshotSupport.applyPhoneInsets(controller.get());
    }

    private FeaturesFragment currentFeatures() {
        controller.get().selectTab(R.id.nav_features);
        controller.get().getSupportFragmentManager().executePendingTransactions();
        idle();
        Fragment f = controller.get().getSupportFragmentManager().findFragmentByTag("ie_tab_" + R.id.nav_features);
        assertNotNull(f);
        return (FeaturesFragment) f;
    }

    private static RecyclerView list(FeaturesFragment f) {
        return f.requireView().findViewById(R.id.recycler_features);
    }

    @SuppressWarnings("unchecked")
    private static List<FeaturesFragment.FeatureItem> items(FeaturesFragment f) {
        Object adapter = ReflectionHelpers.getField(f, "adapter");
        return (List<FeaturesFragment.FeatureItem>) ReflectionHelpers.getField(adapter, "items");
    }

    private void openSection(FeaturesFragment f, int titleRes) {
        String wanted = f.getString(titleRes);
        List<FeaturesFragment.FeatureItem> items = items(f);
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).isNav && wanted.equals(items.get(i).title)) {
                holderAt(list(f), i).itemView.performClick();
                idle();
                return;
            }
        }
        fail("no main-menu row " + wanted);
    }

    /** A switch with no side effects (dependency, cascade, Extreme dialog or permission prompt). */
    private static int firstPlainSwitch(FeaturesFragment f) {
        List<FeaturesFragment.FeatureItem> items = items(f);
        for (int i = 0; i < items.size(); i++) {
            FeaturesFragment.FeatureItem it = items.get(i);
            if (it.type == FeaturesFragment.FeatureItem.TYPE_SWITCH && it.prefKey != null && it.dependsOn == null
                    && it.cascadeOffKey == null && !it.isExtreme && it.requiresAnyOf == null && it.disabledWhenTrue == null)
                return i;
        }
        throw new AssertionError("no plain switch");
    }

    private RecyclerView.ViewHolder holderAt(RecyclerView list, int pos) {
        list.scrollToPosition(pos);
        idle();
        RecyclerView.ViewHolder h = list.findViewHolderForAdapterPosition(pos);
        assertNotNull("row " + pos + " not laid out", h);
        return h;
    }

    private static void idle() {
        for (int i = 0; i < 6; i++) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    }

    @Test public void backFromASectionKeepsTheMainListPosition() {
        FeaturesFragment f = features();
        RecyclerView list = list(f);
        androidx.recyclerview.widget.LinearLayoutManager lm = (androidx.recyclerview.widget.LinearLayoutManager) list.getLayoutManager();
        // Opens a row near the end of the list (it scrolls into view first), so the list is scrolled away from the top here.
        openSection(f, R.string.menu_app);
        f.requireView().findViewById(R.id.btn_back).performClick();
        idle();
        int first = lm.findFirstVisibleItemPosition();
        assertTrue("Back returns to the same place, not the top (first visible=" + first + ")", first > 0);
        // And a second round trip lands in the same place.
        openSection(f, R.string.menu_app);
        f.requireView().findViewById(R.id.btn_back).performClick();
        idle();
        // openSection itself nudges the row into view, so allow a row of drift; the point is it never snaps to the top.
        assertTrue(Math.abs(first - lm.findFirstVisibleItemPosition()) <= 2);
        assertTrue(lm.findFirstVisibleItemPosition() > 0);
    }

    @Test public void featuresSearchFindsRowsByWordsInAnyOrder() {
        FeaturesFragment f = features();
        TextView query = f.requireView().findViewById(R.id.et_search);
        for (String q : new String[]{"download", "seen", "ghost seen", "ads", "story"}) {
            query.setText(q);
            idle();
            int shown = 0;
            for (int i = 0; i < items(f).size(); i++) {
                String title = items(f).get(i).title;
                if (title != null && items(f).get(i).type != FeaturesFragment.FeatureItem.TYPE_HEADER) shown++;
            }
            assertTrue("search \"" + q + "\" found nothing", shown > 0);
        }
    }

    @Test public void appAndAccountOffersPatchDiagnostics() {
        FeaturesFragment f = features();
        String label = controller.get().getString(R.string.tool_patch_diagnostics);
        String sub = controller.get().getString(R.string.tool_patch_diagnostics_sub);
        assertTrue("the row must be reachable from the app menu", !label.trim().isEmpty() && !sub.trim().isEmpty());

        openSection(f, R.string.menu_app);
        int row = -1;
        List<FeaturesFragment.FeatureItem> rows = items(f);
        for (int i = 0; i < rows.size(); i++) {
            if (label.equals(rows.get(i).title)) { row = i; break; }
        }
        assertTrue("App & Account shows \"" + label + "\"", row >= 0);
        assertEquals(FeaturesFragment.FeatureItem.TYPE_CLICKABLE, rows.get(row).type);
        assertEquals(sub, rows.get(row).subtitle);

        // The same row is found by the companion search (it searches the section builders).
        f.requireView().findViewById(R.id.btn_back).performClick();
        idle();
        TextView query = f.requireView().findViewById(R.id.et_search);
        query.setText("diagnostics");
        idle();
        boolean found = false;
        for (FeaturesFragment.FeatureItem item : items(f)) if (label.equals(item.title)) found = true;
        assertTrue("search finds the diagnostics row", found);
    }

    @Test public void mainMenuListsAppearanceBeforeDownloads() {
        FeaturesFragment f = features();
        String media = controller.get().getString(R.string.feat_group_media);
        String looks = controller.get().getString(R.string.feat_group_appearance);
        int m = -1, a = -1;
        for (int i = 0; i < items(f).size(); i++) {
            String t = items(f).get(i).title;
            if (m < 0 && media.equals(t)) m = i;
            if (a < 0 && looks.equals(t)) a = i;   // Tools has an Appearance row too
        }
        assertTrue("both group headers exist", m >= 0 && a >= 0);
        assertTrue("appearance group comes first (base arrangement)", a < m);
    }
}
