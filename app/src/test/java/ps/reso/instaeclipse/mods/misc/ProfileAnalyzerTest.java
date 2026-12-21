package ps.reso.instaeclipse.mods.misc;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ProfileAnalyzerTest {

    @Test
    public void listResultValidationHandlesZeroCountAccounts() {
        assertTrue(ProfileAnalyzer.isListResultValid(true, 10, 10));
        assertTrue(ProfileAnalyzer.isListResultValid(true, 10, -1));
        assertTrue(ProfileAnalyzer.isListResultValid(true, 0, 0));
        assertFalse(ProfileAnalyzer.isListResultValid(true, 0, 5));
        assertFalse(ProfileAnalyzer.isListResultValid(true, 0, -1));
        assertFalse(ProfileAnalyzer.isListResultValid(false, 10, 10));
        assertFalse(ProfileAnalyzer.isListResultValid(false, 0, 0));
    }

    @Test
    public void openFollowersPrefersScopedAndTopMostProfileInStack() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        activity.setContentView(root);

        // Two stacked profile containers sharing the same metrics row / followers structure.
        int metricsId = View.generateViewId();
        boolean[] bgClicked = {false};
        boolean[] fgClicked = {false};

        LinearLayout bgProfile = new LinearLayout(activity);
        LinearLayout bgMetrics = new LinearLayout(activity);
        bgMetrics.setId(metricsId);
        View bgPosts = new View(activity);
        View bgFollowers = new View(activity);
        bgFollowers.setOnClickListener(v -> bgClicked[0] = true);
        View bgFollowing = new View(activity);
        bgMetrics.addView(bgPosts);
        bgMetrics.addView(bgFollowers);
        bgMetrics.addView(bgFollowing);
        bgProfile.addView(bgMetrics);

        LinearLayout fgProfile = new LinearLayout(activity);
        View fgAnchor = new View(activity);
        LinearLayout fgMetrics = new LinearLayout(activity);
        fgMetrics.setId(metricsId);
        View fgPosts = new View(activity);
        View fgFollowers = new View(activity);
        fgFollowers.setOnClickListener(v -> fgClicked[0] = true);
        View fgFollowing = new View(activity);
        fgMetrics.addView(fgPosts);
        fgMetrics.addView(fgFollowers);
        fgMetrics.addView(fgFollowing);
        fgProfile.addView(fgAnchor);
        fgProfile.addView(fgMetrics);

        root.addView(bgProfile);
        root.addView(fgProfile);

        // Scoped to foreground profile: never clicks background profile.
        assertTrue(ProfileAnalyzer.tryOpenInSubtree(fgProfile, activity.getResources(),
                activity.getPackageName(), new int[0], metricsId));
        assertFalse(bgClicked[0]);
        assertTrue(fgClicked[0]);

        // Unscoped across whole root: picks top-most (last) metrics row, not background.
        fgClicked[0] = false;
        assertTrue(ProfileAnalyzer.tryOpenInSubtree(root, activity.getResources(),
                activity.getPackageName(), new int[0], metricsId));
        assertFalse(bgClicked[0]);
        assertTrue(fgClicked[0]);
    }
}
