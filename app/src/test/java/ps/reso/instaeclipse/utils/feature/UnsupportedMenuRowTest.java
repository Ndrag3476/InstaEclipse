package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.lang.reflect.Array;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.dialog.DialogUtils;

/** The menu inside Instagram: an unsupported switch is greyed, says why, and no master switch moves it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class UnsupportedMenuRowTest {
    private final Context context = ApplicationProvider.getApplicationContext();

    @Before public void setup() {
        ps.reso.instaeclipse.utils.core.SettingsManager.init(context);
        FeatureStatusTracker.reset();
        FeatureStatusTracker.setMissing("GhostTyping");
        FeatureStatusTracker.setInstallFinished();
    }

    @After public void clean() {
        FeatureStatusTracker.reset();
        FeatureFlags.isGhostTyping = FeatureFlags.isGhostStory = false;
    }

    @Test public void enableAllLeavesTheGreyedRowAlone() {
        FeatureFlags.isGhostTyping = true;
        View typing = row("isGhostTyping"), story = row("isGhostStory");
        assertFalse(typing.isEnabled());
        assertTrue(story.isEnabled());
        assertEquals("the reason is not faded", 1f, typing.getAlpha(), 0f);
        assertTrue("TalkBack reads the reason", typing.getContentDescription().toString()
                .contains(context.getString(R.string.feature_unsupported)));

        for (boolean on : new boolean[]{true, false}) {
            set(typing, on);
            set(story, on);
            assertTrue("saved setting untouched", FeatureFlags.isGhostTyping);
            assertEquals(on, FeatureFlags.isGhostStory);
            assertEquals("the master follows the rows that work", on, allEnabled(typing, story));
        }
        ReflectionHelpers.callInstanceMethod(typing, "setEnabled", ClassParameter.from(boolean.class, true));
        assertFalse("a parent switch can't enable it", typing.isEnabled());
        assertFalse("nothing left to enable", allEnabled(typing));
    }

    private View row(String flag) {
        return ReflectionHelpers.callStaticMethod(DialogUtils.class, "flagSwitch", ClassParameter.from(Context.class, context),
                ClassParameter.from(int.class, R.drawable.ic_chat), ClassParameter.from(String.class, "#5E5CE6"),
                ClassParameter.from(int.class, R.string.ig_dialog_ghost_mark_read_local), ClassParameter.from(String.class, flag));
    }

    private static void set(View row, boolean on) {
        ReflectionHelpers.callInstanceMethod(row, "setChecked", ClassParameter.from(boolean.class, on));
    }

    private static boolean allEnabled(View... rows) {
        Object array = Array.newInstance(rows[0].getClass(), rows.length);
        for (int i = 0; i < rows.length; i++) Array.set(array, i, rows[i]);
        return ReflectionHelpers.callStaticMethod(DialogUtils.class, "areAllEnabled",
                ClassParameter.from((Class<Object>) array.getClass(), array));
    }
}
