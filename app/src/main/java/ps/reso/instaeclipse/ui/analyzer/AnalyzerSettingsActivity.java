package ps.reso.instaeclipse.ui.analyzer;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.NumberFormat;
import java.util.List;
import java.util.Map;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.analyzer.AnalyzerLogic;
import ps.reso.instaeclipse.analyzer.AnalyzerSettings;
import ps.reso.instaeclipse.analyzer.AnalyzerStore;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;

/**
 * The Analyzer's settings: what is remembered, the updates and their limits, the keep list, the
 * button on your profile, how long changes are kept, the lock, and clearing an account.
 */
public final class AnalyzerSettingsActivity extends SubScreenActivity implements AnalyzerRedraw {

    private final Handler main = new Handler(Looper.getMainLooper());
    private String account;
    private Map<String, String[]> accounts;
    private AnalyzerLogic.ListState followers, following;
    private List<AnalyzerStore.LogEntry> log;
    private long lastFull;
    private ActivityResultLauncher<String> askNotify;

    @Override
    protected void onCreate(@Nullable Bundle state) {
        String from = getIntent().getStringExtra(AnalyzerActivity.EXTRA_ACCOUNT);
        if (from != null && from.matches("\\d{1,32}")) account = from;
        askNotify = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            AnalyzerSettings.set(this, AnalyzerSettings.NOTIFY_FULL, granted);
            AnalyzerReminder.reschedule(this);
            rebuild();
        });
        super.onCreate(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (AnalyzerLock.needed(this)) { finish(); return; }
        AnalyzerLock.seen();
        load();
    }

    @Override
    protected void onPause() {
        AnalyzerLock.seen();
        super.onPause();
    }

    @Override public void again() { rebuild(); }

    @NonNull @Override protected CharSequence title() { return getString(R.string.an_settings); }

    @Nullable @Override protected CharSequence note() { return getString(R.string.an_intro); }

    private void load() {
        AnalyzerActivity.IO.execute(() -> {
            AnalyzerStore store = AnalyzerStore.get(this);
            Map<String, String[]> acc = store.accounts();
            String a = account != null && acc.containsKey(account) ? account : acc.isEmpty() ? null : acc.keySet().iterator().next();
            AnalyzerLogic.ListState f = null, g = null;
            List<AnalyzerStore.LogEntry> l = null;
            long last = 0;
            if (a != null) {
                f = store.state(a, AnalyzerLogic.FOLLOWERS);
                g = store.state(a, AnalyzerLogic.FOLLOWING);
                l = store.log(a);
                last = store.lastFullUpdate(a);
            }
            AnalyzerLogic.ListState f2 = f, g2 = g;
            List<AnalyzerStore.LogEntry> l2 = l;
            long last2 = last;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                account = a;
                accounts = acc;
                followers = f2;
                following = g2;
                log = l2;
                lastFull = last2;
                rebuild();
            });
        });
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        if (accounts == null) return;
        NumberFormat nf = NumberFormat.getIntegerInstance();
        if (account != null) {
            String[] who = accounts.get(account);
            RowGroup head = Ui.section(screen, null);
            Row top = new Row(this).title(who != null && who[0] != null ? "@" + who[0] : getString(R.string.an_account, account));
            if (who != null && who[1] != null) top.picture(who[1]); else top.icon(R.drawable.m3_user);
            top.support(getString(R.string.an_last_full) + ": " + (lastFull > 0 ? ago(lastFull) : getString(R.string.an_never))
                    + "\n" + getString(R.string.an_lists_known) + ": " + getString(R.string.an_lists_known_value,
                    nf.format(followers.presentIds().size()), nf.format(following.presentIds().size())));
            head.addView(top, Ui.matchWrap());
        }

        RowGroup capture = Ui.section(screen, getString(R.string.an_sec_capture));
        capture.addView(new Row(this).icon(R.drawable.ic_ui_chart_analyzer).title(R.string.an_enable).support(R.string.an_enable_sub)
                .toggle(CommonUtils.companionCache(this).getBoolean("ownAnalyzer", false), on -> {
                    CompanionPrefs.setFeature(this, "ownAnalyzer", on);
                    if (!on) CompanionPrefs.setFeature(this, "ownAnalyzerFullUpdate", false);
                    rebuild();
                }), Ui.matchWrap());
        toggle(capture, R.drawable.ic_ui_person, R.string.an_set_lists, getString(R.string.an_set_lists_sub), AnalyzerSettings.LISTS);
        toggle(capture, R.drawable.m3_check, R.string.an_set_follows, getString(R.string.an_set_follows_sub), AnalyzerSettings.FOLLOWS);
        toggle(capture, R.drawable.ic_ui_edit, R.string.an_set_changes, getString(R.string.an_set_changes_sub), AnalyzerSettings.PROFILE_CHANGES);

        RowGroup updates = Ui.section(screen, getString(R.string.an_sec_updates));
        toggle(updates, R.drawable.ic_ui_sparkle, R.string.an_set_quick,
                getString(R.string.an_set_quick_sub, AnalyzerSettings.QUICK_PER_DAY), AnalyzerSettings.QUICK);
        boolean fullOn = CommonUtils.companionCache(this).getBoolean("ownAnalyzerFullUpdate", false);
        updates.addView(new Row(this).icon(R.drawable.ic_ui_refresh).title(R.string.an_set_full).support(R.string.an_set_full_sub)
                .toggle(fullOn, on -> {
                    if (on) askFullUpdate(this, this::rebuild);
                    else { CompanionPrefs.setFeature(this, "ownAnalyzerFullUpdate", false); CompanionPrefs.setFeature(this, "ownAnalyzerRerun", false); rebuild(); }
                }), Ui.matchWrap());
        if (fullOn) {
            boolean rerunOn = CommonUtils.companionCache(this).getBoolean("ownAnalyzerRerun", false);
            updates.addView(new Row(this).icon(R.drawable.ic_ui_refresh).title(R.string.an_set_rerun)
                    .support(getString(R.string.an_set_rerun_sub, AnalyzerSettings.RERUN_PER_DAY))
                    .toggle(rerunOn, on -> {
                        if (!on) { CompanionPrefs.setFeature(this, "ownAnalyzerRerun", false); rebuild(); return; }
                        GlassDialogs.builder(this)
                                .setTitle(R.string.an_set_rerun)
                                .setMessage(getString(R.string.an_set_rerun_warning, AnalyzerSettings.RERUN_PER_DAY))
                                .setNegativeButton(android.R.string.cancel, (d, w) -> rebuild())
                                .setPositiveButton(R.string.an_set_full_accept, (d, w) -> {
                                    CompanionPrefs.setFeature(this, "ownAnalyzerRerun", true);
                                    rebuild();
                                })
                                .setOnCancelListener(d -> rebuild())
                                .show();
                    }), Ui.matchWrap());
        }
        updates.addView(new Row(this).icon(R.drawable.ic_ui_notification).title(R.string.an_set_notify).support(R.string.an_set_notify_sub)
                .toggle(AnalyzerSettings.on(this, AnalyzerSettings.NOTIFY_FULL), on -> {
                    if (on && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS);
                        return;
                    }
                    AnalyzerSettings.set(this, AnalyzerSettings.NOTIFY_FULL, on);
                    AnalyzerReminder.reschedule(this);
                }), Ui.matchWrap());
        updates.addView(new Row(this).icon(R.drawable.ic_ui_timer).title(R.string.an_set_reminder)
                .support(reminderLabel(AnalyzerSettings.reminderDays(this))).opens(this::chooseReminder), Ui.matchWrap());
        updates.addView(new Row(this).icon(R.drawable.ic_ui_shield).title(R.string.an_set_safety).support(R.string.an_set_safety_sub), Ui.matchWrap());
        String logSub = log == null || log.isEmpty() ? getString(R.string.an_set_log_none)
                : getString(R.string.an_set_log_sub, log.size(), DateUtils.formatDateTime(this, log.get(0).ts,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL));
        updates.addView(new Row(this).icon(R.drawable.m3_log).title(R.string.an_set_log).support(logSub)
                .opens(() -> openList(AnalyzerListActivity.LOG)), Ui.matchWrap());

        RowGroup lists = Ui.section(screen, getString(R.string.an_sec_lists));
        lists.addView(new Row(this).icon(R.drawable.ic_ui_pin).title(R.string.an_set_keep).support(R.string.an_set_keep_sub)
                .opens(() -> openList(AnalyzerListActivity.KEEP)), Ui.matchWrap());
        lists.addView(new Row(this).icon(R.drawable.ic_ui_chart_analyzer).title(R.string.an_set_profile).support(R.string.an_set_profile_sub)
                .toggle(CommonUtils.companionCache(this).getBoolean("ownAnalyzerProfileButton", true),
                        on -> CompanionPrefs.setFeature(this, "ownAnalyzerProfileButton", on)), Ui.matchWrap());

        RowGroup data = Ui.section(screen, getString(R.string.an_sec_data));
        data.addView(new Row(this).icon(R.drawable.ic_ui_timer).title(R.string.an_set_keep_for)
                .support(keepLabel(AnalyzerSettings.keepDays(this))).opens(this::chooseKeep), Ui.matchWrap());
        boolean lockable = AnalyzerLock.available(this);
        Row protect = new Row(this).icon(R.drawable.m3_lock).title(R.string.an_set_protect)
                .support(lockable ? R.string.an_set_protect_sub : R.string.an_set_protect_none)
                .toggle(lockable && AnalyzerSettings.on(this, AnalyzerSettings.PROTECT), on -> {
                    AnalyzerSettings.set(this, AnalyzerSettings.PROTECT, on);
                    if (on) AnalyzerLock.unlocked();
                });
        protect.setEnabled(lockable);
        data.addView(protect, Ui.matchWrap());
        if (account != null)
            data.addView(new Row(this).icon(R.drawable.ic_ui_delete).title(R.string.an_set_clear).support(R.string.an_set_clear_sub)
                    .opens(this::askClear), Ui.matchWrap());
    }

    private void toggle(RowGroup g, int icon, int title, CharSequence sub, String key) {
        g.addView(new Row(this).icon(icon).title(title).support(sub)
                .toggle(AnalyzerSettings.on(this, key), on -> AnalyzerSettings.set(this, key, on)), Ui.matchWrap());
    }

    private void openList(String kind) {
        if (account == null) return;
        startActivity(new Intent(this, AnalyzerListActivity.class).putExtra(AnalyzerActivity.EXTRA_ACCOUNT, account)
                .putExtra(AnalyzerListActivity.EXTRA_KIND, kind));
    }

    private String ago(long t) {
        return DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString();
    }

    private String reminderLabel(int days) {
        switch (days) {
            case 0: return getString(R.string.an_reminder_off);
            case 1: return getString(R.string.an_every_day);
            case 7: return getString(R.string.an_every_week);
            case 14: return getString(R.string.an_every_2_weeks);
            case 30: return getString(R.string.an_every_month);
            default: return getString(R.string.an_every_days, days);
        }
    }

    private String keepLabel(int days) {
        if (days <= 0) return getString(R.string.an_forever);
        if (days == 365) return getString(R.string.an_one_year);
        return getString(R.string.an_days_n, days);
    }

    private void chooseReminder() {
        int[] values = AnalyzerSettings.REMINDER_CHOICES;
        String[] labels = new String[values.length];
        int at = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = reminderLabel(values[i]);
            if (values[i] == AnalyzerSettings.reminderDays(this)) at = i;
        }
        GlassDialogs.builder(this).setTitle(R.string.an_set_reminder)
                .setSingleChoiceItems(labels, at, (d, w) -> {
                    AnalyzerSettings.setInt(this, AnalyzerSettings.REMINDER_DAYS, values[w]);
                    AnalyzerReminder.reschedule(this);
                    d.dismiss();
                    rebuild();
                }).show();
    }

    private void chooseKeep() {
        int[] values = AnalyzerSettings.KEEP_CHOICES;
        String[] labels = new String[values.length];
        int at = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = keepLabel(values[i]);
            if (values[i] == AnalyzerSettings.keepDays(this)) at = i;
        }
        GlassDialogs.builder(this).setTitle(R.string.an_set_keep_for)
                .setSingleChoiceItems(labels, at, (d, w) -> {
                    AnalyzerSettings.setInt(this, AnalyzerSettings.KEEP_DAYS, values[w]);
                    d.dismiss();
                    if (values[w] > 0 && account != null) {
                        String a = account;
                        long before = System.currentTimeMillis() - values[w] * AnalyzerLogic.DAY;
                        AnalyzerActivity.IO.execute(() -> AnalyzerStore.get(this).prune(a, before));
                    }
                    rebuild();
                }).show();
    }

    private void askClear() {
        String[] who = accounts.get(account);
        String name = who != null && who[0] != null ? who[0] : account;
        String target = account;
        GlassDialogs.builder(this)
                .setTitle(R.string.an_set_clear)
                .setMessage(getString(R.string.an_forget_text, name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.mc_delete, (d, w) -> AnalyzerActivity.IO.execute(() -> {
                    AnalyzerStore.get(this).clear(target);
                    main.post(() -> { account = null; load(); });
                }))
                .show();
    }

    /** The account-risk warning; on Turn on, the Full update switch goes on (and Instagram hears it), then {@code then}. */
    static void askFullUpdate(Activity a, Runnable then) {
        GlassDialogs.builder(a)
                .setTitle(R.string.an_set_full)
                .setMessage(R.string.an_set_full_warning)
                .setNegativeButton(android.R.string.cancel, (d, w) -> { if (a instanceof AnalyzerRedraw r) r.again(); })
                .setPositiveButton(R.string.an_set_full_accept, (d, w) -> {
                    CompanionPrefs.setFeature(a, "ownAnalyzerFullUpdate", true);
                    then.run();
                })
                .setOnCancelListener(d -> { if (a instanceof AnalyzerRedraw r) r.again(); })
                .show();
    }
}
