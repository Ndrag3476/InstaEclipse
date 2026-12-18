package ps.reso.instaeclipse.ui.screens;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;
import ps.reso.instaeclipse.utils.links.AppLinks;
import ps.reso.instaeclipse.utils.root.RootAccess;
import ps.reso.instaeclipse.utils.root.RootStatus;

/**
 * Makes Instagram links open in Instagram, with root or Shizuku. There is no manual way here:
 * Android puts choices made by hand back to the browser.
 */
public final class DefaultLinksActivity extends SubScreenActivity {
    private static final String SHIZUKU_SETUP = "https://shizuku.rikka.app/guide/setup/";
    private static final String OUTSIDE = "openLinksExternally";

    private String instagram;
    private Map<String, Boolean> state = new LinkedHashMap<>();
    private boolean working;

    @NonNull @Override protected CharSequence title() { return getString(R.string.links_title); }

    @Override protected CharSequence note() { return getString(R.string.links_note); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle saved) {
        RowGroup top = Ui.section(screen, null);
        boolean allOn = !state.isEmpty() && !state.containsValue(false);
        Row open = new Row(this).title(R.string.links_open)
                .support(instagram == null ? R.string.home_no_instagram
                        : working ? R.string.links_turning_on
                        : allOn ? R.string.links_all_on : R.string.links_open_sub);
        if (!allOn) open.button(getString(R.string.links_turn_on), true, this::turnOn)
                .setEnabled(instagram != null && !working);
        top.addView(open);
        if (!RootAccess.isEnabled(this)) {
            Row shizuku = new Row(this).title(R.string.links_shizuku);
            if (!AppLinks.shizukuInstalled(this)) {
                shizuku.support(R.string.links_shizuku_sub)
                        .button(getString(R.string.links_shizuku_get), false, () -> Ui.openUrl(this, SHIZUKU_SETUP));
            } else if (!AppLinks.shizukuRunning()) {
                shizuku.support(R.string.links_shizuku_stopped)
                        .button(getString(R.string.ui_open), false, this::openShizuku);
            } else {
                shizuku.support(R.string.links_shizuku_running);
            }
            top.addView(shizuku);
        }

        if (!state.isEmpty()) {
            RowGroup hosts = Ui.section(screen, getString(R.string.links_addresses));
            // The ones that still open in the browser first.
            for (boolean inInstagram : new boolean[]{false, true}) {
                for (Map.Entry<String, Boolean> e : state.entrySet()) {
                    if (e.getValue() != inInstagram) continue;
                    hosts.addView(new Row(this).title(e.getKey())
                            .end(getString(inInstagram ? R.string.links_in_instagram : R.string.links_in_browser)));
                }
            }
        }

        SharedPreferences prefs = CompanionPrefs.get(this);
        Ui.section(screen, null).addView(new Row(this).title(R.string.links_outside)
                .support(R.string.links_outside_sub)
                .toggle(prefs.getBoolean(OUTSIDE, false), on -> CompanionPrefs.setFeature(this, OUTSIDE, on)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Coming back from Shizuku or Android's settings: both may have changed what is shown.
        refresh(null);
    }

    /** Reads the state off the main thread, then redraws. */
    private void refresh(@Nullable Runnable then) {
        Context app = getApplicationContext();
        new Thread(() -> {
            String pkg = AppLinks.instagram(app);
            Map<String, Boolean> now = pkg == null ? new LinkedHashMap<>() : AppLinks.state(app, pkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                instagram = pkg;
                state = now;
                rebuild();
                if (then != null) then.run();
            });
        }, "ie-links-state").start();
    }

    private void turnOn() {
        switch (AppLinks.way(this)) {
            case ROOT: checkRootThenRun(); break;
            case SHIZUKU: run(false); break;
            case ASK_ROOT:
                GlassDialogs.builder(this).setTitle(R.string.links_root_title)
                        .setMessage(R.string.links_root_body)
                        .setPositiveButton(R.string.links_root_ok, (d, w) -> {
                            RootAccess.setEnabled(this, true);
                            checkRootThenRun();
                        })
                        .setNegativeButton(R.string.ui_cancel, null).show();
                break;
            case ASK_SHIZUKU: askShizuku(); break;
            case START_SHIZUKU:
                GlassDialogs.builder(this).setTitle(R.string.links_shizuku)
                        .setMessage(R.string.links_shizuku_needed)
                        .setPositiveButton(R.string.ui_open, (d, w) -> openShizuku())
                        .setNegativeButton(R.string.ui_cancel, null).show();
                break;
            default:
                GlassDialogs.builder(this).setTitle(R.string.links_shizuku)
                        .setMessage(R.string.links_shizuku_missing)
                        .setPositiveButton(R.string.links_shizuku_get, (d, w) -> Ui.openUrl(this, SHIZUKU_SETUP))
                        .setNegativeButton(R.string.ui_cancel, null).show();
        }
    }

    private void askShizuku() {
        AppLinks.askShizuku(ok -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (ok) run(false);
            else Ui.toast(this, R.string.links_shizuku_denied);
        }));
    }

    private void checkRootThenRun() {
        setWorking(true);
        RootAccess.checkAsync(this, status -> {
            if (isFinishing() || isDestroyed()) return;
            if (status == RootStatus.GRANTED) {
                run(true);
            } else if (AppLinks.shizukuRunning()) {
                setWorking(false);
                askShizuku();
            } else {
                setWorking(false);
                Ui.toast(this, R.string.links_root_denied);
            }
        });
    }

    private void run(boolean root) {
        setWorking(true);
        Context app = getApplicationContext();
        String pkg = instagram;
        RootAccess.runAsync(() -> AppLinks.enable(app, pkg, root), ok -> {
            if (isFinishing() || isDestroyed()) return;
            working = false;
            // What Android says now decides the message, not the command's own answer.
            refresh(() -> {
                if (!state.containsValue(false)) return;
                Ui.toast(this, state.containsValue(true) ? R.string.links_partly : R.string.links_failed);
            });
        });
    }

    private void setWorking(boolean on) {
        working = on;
        rebuild();
    }

    private void openShizuku() {
        Intent open = AppLinks.openShizuku(this);
        if (open != null) Ui.start(this, open);
    }
}
