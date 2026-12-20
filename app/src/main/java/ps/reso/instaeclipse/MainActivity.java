package ps.reso.instaeclipse;

import android.content.Context;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;

import com.google.android.material.bottomnavigation.BottomNavigationView;

import ps.reso.instaeclipse.fragments.FeaturesFragment;
import ps.reso.instaeclipse.fragments.HelpFragment;
import ps.reso.instaeclipse.fragments.HomeFragment;
import ps.reso.instaeclipse.fragments.LoggingFragment;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.glass.Motion;
import ps.reso.instaeclipse.ui.kit.PageTurn;

/** Four tabs over a standard navigation bar. Each tab is created once, then shown or hidden. */
public class MainActivity extends AppCompatActivity {

    /** Tests switch this off so screenshots only contain the selected tab. */
    public static boolean prewarmTabs = true;
    private static final long PREWARM_DELAY_MS = 700;
    private static final String STATE_TAB = "ie_current_tab";
    private static final int[] TABS = {R.id.nav_home, R.id.nav_features, R.id.nav_logs, R.id.nav_help};

    private BottomNavigationView nav;
    private int currentTab = R.id.nav_home;
    private String appliedSignature;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Appearance.wrapBase(base));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        setTheme(R.style.Theme_InstaEclipse);
        Appearance.applyTheme(this);
        super.onCreate(savedInstanceState);
        Appearance.apply(this);
        appliedSignature = appearanceSignature();

        // Reading the log history and clearing old frame caches is disk work: keep it off the
        // first frame. Lines logged before this finishes are buffered by Logging.
        Context app = getApplicationContext();
        new Thread(() -> {
            ps.reso.instaeclipse.utils.log.Logging.init(app, "instaeclipse_companion.log");
            ps.reso.instaeclipse.mods.media.FrameSessionCache.cleanupOrphans(app.getCacheDir());
        }, "ie-startup-cleanup").start();

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        nav = findViewById(R.id.bottom_navigation);
        Appearance.applySystemBars(this);
        Appearance.applyStatusBarVisibility(this);
        applyInsets();

        if (savedInstanceState != null) {
            currentTab = savedInstanceState.getInt(STATE_TAB, R.id.nav_home);
        } else {
            showTab(R.id.nav_home, false);
            // Inflate the other tabs once the first frame is up, so the first tap on one is instant.
            if (prewarmTabs) nav.postDelayed(this::prewarmNextTab, PREWARM_DELAY_MS);
        }
        nav.setOnItemSelectedListener(item -> {
            if (getSupportFragmentManager().isStateSaved()) return false;
            showTab(item.getItemId(), true);
            return true;
        });
    }

    private void applyInsets() {
        View root = findViewById(R.id.main);
        View content = findViewById(R.id.fragment_container);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            v.setPadding(bars.left, bars.top, bars.right, 0);
            // The navigation bar pads itself above the gesture area. With the keyboard up it is
            // hidden, so a search keeps its results visible.
            nav.setVisibility(ime > 0 ? View.GONE : View.VISIBLE);
            content.setPadding(0, 0, 0, ime);
            return insets;
        });
    }

    // ------------------------------------------------------------------ tabs

    private static String tagFor(int navId) {
        return "ie_tab_" + navId;
    }

    @Nullable
    private static Fragment newTab(int navId) {
        if (navId == R.id.nav_home) return new HomeFragment();
        if (navId == R.id.nav_features) return new FeaturesFragment();
        if (navId == R.id.nav_logs) return new LoggingFragment();
        if (navId == R.id.nav_help) return new HelpFragment();
        return null;
    }

    /** Hidden tabs are capped at STARTED: onPause stops their polling, onResume refreshes them. */
    private void showTab(int navId, boolean animate) {
        FragmentManager fm = getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        Fragment target = fm.findFragmentByTag(tagFor(navId));
        boolean created = target == null;
        if (created) target = newTab(navId);
        if (target == null) return;
        boolean turn = animate && navId != currentTab && Appearance.screenAnimations(this) && !Motion.reduceMotion();
        currentTab = navId;
        PageTurn pages = turn ? PageTurn.from(findViewById(R.id.fragment_container)) : null;

        FragmentTransaction tx = fm.beginTransaction().setReorderingAllowed(true);
        for (Fragment f : fm.getFragments()) {
            if (f == target || f.getId() != R.id.fragment_container) continue;
            tx.hide(f).setMaxLifecycle(f, Lifecycle.State.STARTED);
        }
        if (created) tx.add(R.id.fragment_container, target, tagFor(navId));
        else tx.show(target);
        tx.setMaxLifecycle(target, Lifecycle.State.RESUMED).commitNow();

        if (pages != null) pages.to(0);
    }

    private void prewarmNextTab() {
        if (isFinishing() || isDestroyed()) return;
        FragmentManager fm = getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        for (int id : TABS) {
            if (id == currentTab || fm.findFragmentByTag(tagFor(id)) != null) continue;
            Fragment f = newTab(id);
            if (f == null) continue;
            fm.beginTransaction().setReorderingAllowed(true)
                    .add(R.id.fragment_container, f, tagFor(id)).hide(f)
                    .setMaxLifecycle(f, Lifecycle.State.STARTED).commit();
            // One tab per pass keeps every main-thread block short.
            nav.postDelayed(this::prewarmNextTab, 250);
            return;
        }
    }

    /** Selects a tab exactly like a tap on it. */
    public void selectTab(int navId) {
        // Selecting the open tab again counts as a second tap, which goes back to its top level.
        if (nav.getSelectedItemId() != navId) nav.setSelectedItemId(navId);
    }

    /** Opens Logs and Android's share sheet with the whole log. */
    public void sendLog() {
        selectTab(R.id.nav_logs);
        Fragment f = getSupportFragmentManager().findFragmentByTag(tagFor(R.id.nav_logs));
        if (f instanceof LoggingFragment) ((LoggingFragment) f).shareLogs();
    }

    /** Selects Features and opens one of its sections. */
    public void openFeatureSection(@NonNull String key) {
        selectTab(R.id.nav_features);
        Fragment f = getSupportFragmentManager().findFragmentByTag(tagFor(R.id.nav_features));
        if (f instanceof FeaturesFragment) ((FeaturesFragment) f).openSection(key);
    }

    /** Selects Features and opens one of its sections at a group, which lights up briefly. */
    public void openFeatureSection(@NonNull String key, @NonNull String header) {
        selectTab(R.id.nav_features);
        Fragment f = getSupportFragmentManager().findFragmentByTag(tagFor(R.id.nav_features));
        if (f instanceof FeaturesFragment) ((FeaturesFragment) f).openSectionAt(key, header);
    }

    // ------------------------------------------------------------------ lifecycle

    /** What this instance was themed with; a difference on return means it must be rebuilt. */
    private String appearanceSignature() {
        return Appearance.themeMode(this).name() + '|' + Appearance.interfaceSize(this) + '|'
                + Appearance.amoled(this) + '|' + Appearance.dynamicColor(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appearanceSignature().equals(appliedSignature)) {
            appliedSignature = appearanceSignature();
            recreate();
            return;
        }
        Appearance.applyStatusBarVisibility(this);
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        // The repository's six-hour cache keeps this quiet; an expired one refreshes in the background.
        ps.reso.instaeclipse.utils.update.UpdateChecker.onAppStart(this);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(STATE_TAB, currentTab);
    }
}
