package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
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

import java.time.Duration;

import ps.reso.instaeclipse.MainActivity;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/** The "Which Instagram" row on Home: shown only with several Instagrams, and the pick is used everywhere. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class WhichInstagramTest {
    private static final String OFFICIAL = "com.instagram.android";
    private static final String CLONE = "com.instaflow.android";

    private final Application app = ApplicationProvider.getApplicationContext();
    private ActivityController<MainActivity> controller;

    @Before public void setup() {
        MainActivity.prewarmTabs = false;
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16));
    }

    @After public void teardown() {
        if (controller != null) controller.pause().stop().destroy();
        MainActivity.prewarmTabs = true;
    }

    @Test public void oneInstagramHidesTheRow() throws Exception {
        install(OFFICIAL, "459.0.0.39.68");
        assertNull(visibleRow(openHome()));
        assertEquals(OFFICIAL, CommonUtils.activeInstagramPackage(app));
    }

    @Test public void aPickedCloneIsSavedAndAddressed() throws Exception {
        install(OFFICIAL, "459.0.0.39.68");
        install(CLONE, "452.0.0.33.64");
        MainActivity home = openHome();
        View row = visibleRow(home);
        assertNotNull("two Instagrams must show the row", row);
        assertEquals(OFFICIAL, CommonUtils.activeInstagramPackage(app));
        assertTrue(hasText(row, home.getString(R.string.home_which_now, CommonUtils.getVariantLabel(OFFICIAL), 2)));

        row.performClick();
        settle();
        AlertDialog picker = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals(2, picker.getListView().getCount());
        picker.getListView().performItemClick(null, 1, 1);
        settle();

        assertEquals(CLONE, CommonUtils.activeInstagramPackage(app));
        assertTrue(hasText(visibleRow(home), home.getString(R.string.home_which_now, CommonUtils.getVariantLabel(CLONE), 2)));

        // The pick is ignored, not kept as a dead target, once that Instagram is gone.
        shadowOf(app.getPackageManager()).deletePackage(CLONE);
        assertEquals(OFFICIAL, CommonUtils.activeInstagramPackage(app));
    }

    private void install(String pkg, String version) {
        PackageInfo pi = new PackageInfo();
        pi.packageName = pkg;
        pi.versionName = version;
        pi.applicationInfo = new ApplicationInfo();
        pi.applicationInfo.packageName = pkg;
        pi.applicationInfo.name = "Instagram";
        shadowOf(app.getPackageManager()).installPackage(pi);
    }

    private MainActivity openHome() throws Exception {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        settle();
        return controller.get();
    }

    /** Home reads the installed apps on a background thread and posts the result. */
    private static void settle() throws Exception {
        for (int i = 0; i < 20; i++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
            Thread.sleep(20);
        }
    }

    /** The clickable row titled "Which Instagram", or null when it is not shown. */
    private static View visibleRow(MainActivity a) {
        TextView title = text(a.getWindow().getDecorView(), a.getString(R.string.home_which));
        if (title == null) return null;
        View v = title;
        while (v != null && !v.isClickable()) v = v.getParent() instanceof View ? (View) v.getParent() : null;
        return v;
    }

    private static boolean hasText(View root, String wanted) { return text(root, wanted) != null; }

    /** The first visible text view showing {@code wanted} (hidden parents are skipped). */
    private static TextView text(View v, String wanted) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView && wanted.contentEquals(((TextView) v).getText())) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView found = text(g.getChildAt(i), wanted);
                if (found != null) return found;
            }
        }
        return null;
    }
}
