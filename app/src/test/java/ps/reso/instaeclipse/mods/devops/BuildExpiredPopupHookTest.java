package ps.reso.instaeclipse.mods.devops;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class BuildExpiredPopupHookTest {

    private static Intent modalIntent(String fragmentName, Bundle args) {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName("com.instagram.android", BuildExpiredPopupHook.MODAL_ACTIVITY));
        if (fragmentName != null) intent.putExtra("fragment_name", fragmentName);
        if (args != null) intent.putExtra("fragment_arguments", args);
        return intent;
    }

    @Test
    public void matchesDogfoodingLockoutFragmentName() {
        Intent intent = modalIntent(BuildExpiredPopupHook.LOCKOUT_FRAGMENT, new Bundle());
        assertTrue(BuildExpiredPopupHook.isLockoutIntent(intent));
    }

    @Test
    public void matchesLockoutExpiredBuildBundleExtra() {
        Bundle args = new Bundle();
        args.putBoolean(BuildExpiredPopupHook.EXTRA_EXPIRED_BUILD, true);
        Intent intent = modalIntent("other_name", args);
        assertTrue(BuildExpiredPopupHook.isLockoutIntent(intent));
    }

    @Test
    public void matchesLockoutDisableBackPressBundleExtra() {
        Bundle args = new Bundle();
        args.putBoolean(BuildExpiredPopupHook.EXTRA_DISABLE_BACK_PRESS, true);
        Intent intent = modalIntent(null, args);
        assertTrue(BuildExpiredPopupHook.isLockoutIntent(intent));
    }

    @Test
    public void ignoresRegularModalIntents() {
        Bundle args = new Bundle();
        args.putString("DirectFragment.DIRECT_FRAGMENT_ARGUMENT_THREAD_ID", "12345");
        Intent intent = modalIntent("direct", args);
        assertFalse(BuildExpiredPopupHook.isLockoutIntent(intent));
    }

    @Test
    public void ignoresNonModalActivityEvenWithExtras() {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName("com.instagram.android", "com.instagram.mainactivity.InstagramMainActivity"));
        intent.putExtra("fragment_name", BuildExpiredPopupHook.LOCKOUT_FRAGMENT);
        assertFalse(BuildExpiredPopupHook.isLockoutIntent(intent));
        assertFalse(BuildExpiredPopupHook.isLockoutIntent(null));
    }

    @Test
    public void acceptsActivityAndSubclasses() {
        assertTrue(BuildExpiredPopupHook.isActivityParam(Activity.class));
        assertTrue(BuildExpiredPopupHook.isActivityParam(androidx.fragment.app.FragmentActivity.class));
        assertFalse(BuildExpiredPopupHook.isActivityParam(boolean.class));
        assertFalse(BuildExpiredPopupHook.isActivityParam(Bundle.class));
        assertFalse(BuildExpiredPopupHook.isActivityParam(null));
    }
}
