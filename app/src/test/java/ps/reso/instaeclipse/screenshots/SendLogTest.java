package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.MainActivity;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.screens.AboutActivity;

/** The log leaves the app as a file, and the texts around it stay whole in other languages and sizes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class SendLogTest {
    private static MainActivity start() {
        MainActivity.prewarmTabs = false;
        return Robolectric.buildActivity(MainActivity.class).setup().get();
    }

    private static boolean shows(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return true;
        if (!(v instanceof ViewGroup)) return false;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (shows(((ViewGroup) v).getChildAt(i), text)) return true;
        return false;
    }

    @Test public void theWholeLogIsSharedAsAFile() throws Exception {
        // FileProvider only knows paths with forward slashes.
        org.junit.Assume.assumeTrue(java.io.File.separatorChar == '/');
        MainActivity a = start();
        ps.reso.instaeclipse.utils.log.Logging.append("a line for the log");
        a.sendLog();
        Intent chooser = null;
        for (int i = 0; i < 100 && chooser == null; i++) {
            Thread.sleep(50);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            chooser = Shadows.shadowOf(a).getNextStartedActivity();
        }
        assertNotNull("no share sheet", chooser);
        assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
        Intent send = chooser.getParcelableExtra(Intent.EXTRA_INTENT);
        assertFalse("a long log as text is too big for another app", send.hasExtra(Intent.EXTRA_TEXT));
        Uri file = send.getParcelableExtra(Intent.EXTRA_STREAM);
        try (InputStream in = a.getContentResolver().openInputStream(file)) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(text, text.contains("App version: " + BuildConfig.VERSION_NAME));
            assertTrue(text, text.contains("a line for the log"));
        }
    }

    /** Only testers get the row on Home. */
    @Test public void homeOffersTheLogInDebugBuildsOnly() {
        MainActivity a = start();
        assertEquals(BuildConfig.VERBOSE_LOG, shows(a.findViewById(R.id.fragment_container), BuildConfig.VERSION_NAME));
    }

    @Test public void aboutKeepsBothLinesWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f);
        AboutActivity a = Robolectric.buildActivity(AboutActivity.class).setup().get();
        View all = a.findViewById(android.R.id.content);
        assertTrue(shows(all, ps.reso.instaeclipse.ota.OtaVersion.build(BuildConfig.VERSION_NAME)));
        assertTrue(shows(all, a.getString(R.string.menu_tested_with, ps.reso.instaeclipse.utils.core.ExportBrand.TARGET_INSTAGRAM)));
    }

    @Test public void logsTitleSharesTheLineWhenItFits() { assertEquals(LinearLayout.HORIZONTAL, logsHeader()); }

    @Test @Config(qualifiers = "de-w360dp-h740dp-xxhdpi")
    public void aLongLogsTitleGetsItsOwnLine() { assertEquals(LinearLayout.VERTICAL, logsHeader()); }

    private static int logsHeader() {
        MainActivity a = start();
        a.selectTab(R.id.nav_logs);
        return ((LinearLayout) a.findViewById(R.id.logs_header)).getOrientation();
    }
}
