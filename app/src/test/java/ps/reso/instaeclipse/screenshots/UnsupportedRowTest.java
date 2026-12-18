package ps.reso.instaeclipse.screenshots;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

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
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.List;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.MainActivity;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.fragments.FeaturesFragment;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.SupportMemory;

/** A feature the installed Instagram lacks: visible, greyed, with the reason, and its saved state untouched. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class UnsupportedRowTest {
    private static final String IG = "com.instagram.android";
    private final Application app = ApplicationProvider.getApplicationContext();
    private ActivityController<MainActivity> controller;

    @Before public void setup() throws Exception {
        MainActivity.prewarmTabs = false;
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16));
        ScreenshotSupport.installFakeInstagram();
        PackageInfo info = shadowOf(app.getPackageManager()).getInternalMutablePackageInfo(IG);
        info.setLongVersionCode(459);
        Bundle b = new Bundle();
        b.putString(SupportMemory.EXTRA_BUILD, "459|" + BuildConfig.VERSION_CODE + ".0|" + BuildConfig.GIT_SHA);
        b.putString(SupportMemory.EXTRA_UNSUPPORTED, "isGhostTyping");
        assertTrue(SupportMemory.remember(app, IG, b));
        assertFalse("not an Instagram", SupportMemory.remember(app, "com.example", b));
    }

    @After public void teardown() {
        if (controller != null) controller.pause().stop().destroy();
        MainActivity.prewarmTabs = true;
    }

    @Test public void rowIsGreyedWithTheReasonAndEnableAllSkipsIt() {
        SharedPreferences cache = CommonUtils.companionCache(app);
        cache.edit().putBoolean("isGhostTyping", true).putBoolean("isGhostStory", false).commit();
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        ScreenshotSupport.applyPhoneInsets(controller.get());
        controller.get().openFeatureSection("ghost");
        idle();
        FeaturesFragment f = (FeaturesFragment) controller.get().getSupportFragmentManager()
                .findFragmentByTag("ie_tab_" + R.id.nav_features);

        View row = row(f, "isGhostTyping");
        assertFalse(row.isEnabled());
        assertFalse(row.findViewById(R.id.sw_toggle).isEnabled());
        assertEquals("the reason is not faded", 1f, row.getAlpha(), 0f);
        assertTrue(hasText(row, app.getString(R.string.feature_unsupported)));
        assertTrue("shown as saved", ((android.widget.Checkable) row.findViewById(R.id.sw_toggle)).isChecked());
        row.performClick();
        idle();
        assertTrue(cache.getBoolean("isGhostTyping", false));

        assertTrue(row(f, "isGhostStory").isEnabled());
        ReflectionHelpers.callInstanceMethod(f, "applySwitches",
                ReflectionHelpers.ClassParameter.from(boolean.class, true),
                ReflectionHelpers.ClassParameter.from(String[].class, new String[]{"isGhostTyping", "isGhostStory"}));
        assertTrue(cache.getBoolean("isGhostStory", false));
        ReflectionHelpers.callInstanceMethod(f, "applySwitches",
                ReflectionHelpers.ClassParameter.from(boolean.class, false),
                ReflectionHelpers.ClassParameter.from(String[].class, new String[]{"isGhostTyping", "isGhostStory"}));
        assertFalse(cache.getBoolean("isGhostStory", true));
        assertTrue("still saved as on", cache.getBoolean("isGhostTyping", false));
    }

    @SuppressWarnings("unchecked")
    private View row(FeaturesFragment f, String key) {
        RecyclerView list = f.requireView().findViewById(R.id.recycler_features);
        List<FeaturesFragment.FeatureItem> items = (List<FeaturesFragment.FeatureItem>)
                ReflectionHelpers.getField(ReflectionHelpers.getField(f, "adapter"), "items");
        for (int i = 0; i < items.size(); i++) {
            if (!key.equals(items.get(i).prefKey)) continue;
            list.scrollToPosition(i);
            idle();
            return list.findViewHolderForAdapterPosition(i).itemView;
        }
        throw new AssertionError("no row for " + key);
    }

    private static boolean hasText(View v, String text) {
        if (v instanceof TextView && v.isShown() && text.contentEquals(((TextView) v).getText())) return true;
        if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++)
                if (hasText(((android.view.ViewGroup) v).getChildAt(i), text)) return true;
        return false;
    }

    private static void idle() {
        for (int i = 0; i < 6; i++) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    }
}
