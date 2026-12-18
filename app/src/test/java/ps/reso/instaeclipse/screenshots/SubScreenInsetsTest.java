package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.patcher.PatcherActivity;

/** Screens opened from a tab start under the camera cutout and end above the navigation bar. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class SubScreenInsetsTest {

    @Test public void contentIsBetweenTheBars() {
        ActivityController<PatcherActivity> c = Robolectric.buildActivity(PatcherActivity.class).setup();
        PatcherActivity a = c.get();
        float d = a.getResources().getDisplayMetrics().density;
        int top = Math.round(52 * d), bottom = Math.round(48 * d);
        ViewGroup content = a.findViewById(android.R.id.content);
        ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, Math.round(32 * d), 0, 0))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, top, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bottom)).build());
        shadowOf(Looper.getMainLooper()).idle();

        ArrayList<View> back = new ArrayList<>();
        content.findViewsWithText(back, a.getString(R.string.ui_back), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        int[] at = new int[2];
        back.get(0).getLocationInWindow(at);
        assertTrue("back button starts at " + at[1] + ", the cutout ends at " + top, at[1] >= top);
        assertEquals(bottom, content.getChildAt(0).getPaddingBottom());
        c.pause().stop().destroy();
    }
}
