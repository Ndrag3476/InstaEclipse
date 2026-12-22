package ps.reso.instaeclipse.utils.toast;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.ui.Contrast;

/** Compact startup feedback; full per-feature health is shown in one unified 1.0 sheet. */
public final class CustomToast {
    public static boolean toastShown = false;

    private CustomToast() {}

    public static void showCustomToast(Context context, String message) {
        if (context == null) {
            ModuleLog.line("❌ CustomToast: Context is null!");
            return;
        }
        IeToast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    public static void showFeatureSummary(Activity activity, String title,
                                          Map<String, FeatureStatusTracker.HealthState> status) {
        if (!isUsable(activity) || status == null || status.isEmpty()) return;
        try {
            activity.runOnUiThread(() -> showFeatureSummaryOnUi(activity, title, status));
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Toast) health summary dispatch failed: " + t);
            showFallback(activity, title);
        }
    }

    private static void showFeatureSummaryOnUi(Activity activity, String title,
                                               Map<String, FeatureStatusTracker.HealthState> status) {
        if (!isUsable(activity)) return;
        try {
            int observed = count(status, FeatureStatusTracker.HealthState.RUNTIME_OBSERVED);
            int installed = count(status, FeatureStatusTracker.HealthState.INSTALLED);
            int pending = count(status, FeatureStatusTracker.HealthState.NOT_EXERCISED);
            int failed = count(status, FeatureStatusTracker.HealthState.FAILED);
            String summary = I18n.t(activity, R.string.menu_health_short_runtime) + " " + observed
                    + " · " + I18n.t(activity, R.string.menu_health_short_installed) + " " + installed
                    + " · " + I18n.t(activity, R.string.menu_health_short_unverified) + " " + pending
                    + " · " + I18n.t(activity, R.string.menu_health_short_failed) + " " + failed;
            String text = title + " · " + summary;
            String detailsLabel = I18n.t(activity, R.string.ig_toast_feature_details);
            WeakReference<Activity> host = new WeakReference<>(activity);
            IeToast.withAction(activity, text, detailsLabel, () -> {
                Activity current = host.get();
                if (isUsable(current)) showFeatureDetails(current, status);
            }, null, bannerTimeout(activity)).show();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Toast) compact health summary failed: " + t);
            showFallback(activity, title);
        }
    }

    private static long bannerTimeout(Context context) {
        int timeout = 6000;
        try {
            AccessibilityManager manager = (AccessibilityManager)
                    context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (manager != null) {
                if (manager.isTouchExplorationEnabled()) timeout = 12000;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    timeout = Math.max(timeout, manager.getRecommendedTimeoutMillis(timeout,
                            AccessibilityManager.FLAG_CONTENT_TEXT | AccessibilityManager.FLAG_CONTENT_CONTROLS));
                }
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Toast) accessibility timeout unavailable: " + t);
        }
        return timeout;
    }

    private static Activity activityOf(Context ctx) {
        Context c = ctx;
        while (c instanceof ContextWrapper w) {
            if (c instanceof Activity a) return a;
            if (w.getBaseContext() == c) break;
            c = w.getBaseContext();
        }
        return null;
    }

    private static boolean isUsable(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static void showFallback(Activity activity, String text) {
        if (!isUsable(activity)) return;
        try {
            IeToast.makeText(activity, text, Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Toast) health summary fallback failed: " + t);
        }
    }

    private static int count(Map<String, FeatureStatusTracker.HealthState> status,
                             FeatureStatusTracker.HealthState target) {
        int count = 0;
        for (FeatureStatusTracker.HealthState state : status.values()) {
            if (state == target) count++;
        }
        return count;
    }

    /** Unified 1.0 feature-health sheet used by both the startup toast and the in-Instagram menu. */
    public static boolean showFeatureDetails(Context context,
                                             Map<String, FeatureStatusTracker.HealthState> status) {
        Activity activity = activityOf(context);
        if (!isUsable(activity) || status == null) return false;
        final Dialog[] dialog = {null};
        try {
            ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors ui =
                    ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.of(activity);
            ps.reso.instaeclipse.mods.ui.theme.IgThemePalette pal =
                    ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.fullPalette();
            boolean dark = ui.dark;
            int sheetBg = pal != null ? ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.blend(ui.bg, 0xFF000000 | pal.background, 0.5f)
                    : (dark ? 0xFF12171C : 0xFFFFF8F8);
            int cardBg = pal != null ? ui.field : (dark ? 0xFF1C2126 : 0xFFF6E4E6);
            int border = (ui.text & 0x00FFFFFF) | (dark ? 0x26000000 : 0x1A000000);
            int dividerCol = (ui.text & 0x00FFFFFF) | (dark ? 0x1F000000 : 0x14000000);
            int textPrimary = ui.text;
            int textSecondary = ui.sub;
            int handleCol = pal != null ? ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.blend(sheetBg, ui.sub, 0.5f)
                    : (dark ? 0xFF5A626B : 0xFFC5B4B7);
            int accent = ui.accent;
            int onAccent = Contrast.on(accent);

            List<String> keys = new ArrayList<>(status.keySet());
            Collections.sort(keys, String.CASE_INSENSITIVE_ORDER);
            int observed = count(status, FeatureStatusTracker.HealthState.RUNTIME_OBSERVED);
            int installed = count(status, FeatureStatusTracker.HealthState.INSTALLED);
            int pending = count(status, FeatureStatusTracker.HealthState.NOT_EXERCISED);
            int failed = count(status, FeatureStatusTracker.HealthState.FAILED);

            LinearLayout sheet = new LinearLayout(activity);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(sheet);
            sheet.setTag("ps.reso.instaeclipse.feature_health_sheet");
            sheet.setOrientation(LinearLayout.VERTICAL);
            sheet.setPadding(dp(activity, 20), dp(activity, 12), dp(activity, 20), dp(activity, 18));
            final int baseBottom = dp(activity, 18);
            sheet.setOnApplyWindowInsetsListener((v, insets) -> {
                int nav;
                if (Build.VERSION.SDK_INT >= 30) {
                    nav = insets.getInsets(WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout()).bottom;
                } else {
                    nav = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), baseBottom + nav);
                return insets;
            });
            GradientDrawable sheetShape = ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                GradientDrawable s = new GradientDrawable();
                s.setColor(sheetBg);
                float r28 = dp(activity, 28);
                s.setCornerRadii(new float[]{r28, r28, r28, r28, 0, 0, 0, 0});
                s.setStroke(Math.max(1, dp(activity, 1)), border);
                return s;
            });
            sheet.setBackground(sheetShape);

            View handle = new View(activity);
            handle.setBackground(roundRect(handleCol, dp(activity, 99), Color.TRANSPARENT, 0));
            LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 4));
            handleParams.gravity = Gravity.CENTER_HORIZONTAL;
            handleParams.bottomMargin = dp(activity, 14);
            sheet.addView(handle, handleParams);

            LinearLayout heading = new LinearLayout(activity);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = text(activity, I18n.t(activity, R.string.menu_health_title), 22, textPrimary, true);
            title.setId(android.R.id.title);
            heading.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            View close = closeButton(activity, textSecondary, () -> { if (dialog[0] != null) dialog[0].dismiss(); });
            heading.addView(close);
            sheet.addView(heading);

            sheet.addView(text(activity,
                    I18n.t(activity, R.string.menu_health_sheet_intro, keys.size()),
                    13, textSecondary, false));

            ScrollView scroll = new ScrollView(activity);
            scroll.setFillViewport(false);
            scroll.setClipToPadding(false);
            scroll.setVerticalFadingEdgeEnabled(true);
            scroll.setFadingEdgeLength(dp(activity, 16));
            LinearLayout body = new LinearLayout(activity);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(0, dp(activity, 14), 0, dp(activity, 8));
            scroll.addView(body, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout counts = new LinearLayout(activity);
            counts.setOrientation(LinearLayout.VERTICAL);
            counts.addView(summaryRow(activity,
                    new String[]{I18n.t(activity, R.string.menu_health_short_runtime), Integer.toString(observed),
                            I18n.t(activity, R.string.menu_health_short_installed), Integer.toString(installed)},
                    new int[]{stateColor(FeatureStatusTracker.HealthState.RUNTIME_OBSERVED, dark),
                            stateColor(FeatureStatusTracker.HealthState.INSTALLED, dark)},
                    cardBg, border, textSecondary));
            LinearLayout.LayoutParams secondRow = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            secondRow.topMargin = dp(activity, 8);
            counts.addView(summaryRow(activity,
                    new String[]{I18n.t(activity, R.string.menu_health_short_unverified), Integer.toString(pending),
                            I18n.t(activity, R.string.menu_health_short_failed), Integer.toString(failed)},
                    new int[]{stateColor(FeatureStatusTracker.HealthState.NOT_EXERCISED, dark),
                            stateColor(FeatureStatusTracker.HealthState.FAILED, dark)},
                    cardBg, border, textSecondary), secondRow);
            body.addView(counts);

            TextView explanation = text(activity, I18n.t(activity, R.string.menu_health_note),
                    13, textSecondary, false);
            explanation.setPadding(dp(activity, 2), dp(activity, 14), dp(activity, 2), dp(activity, 14));
            body.addView(explanation);

            LinearLayout rows = new LinearLayout(activity);
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.setBackground(roundRect(cardBg, dp(activity, 24), border, Math.max(1, dp(activity, 1))));
            int index = 0;
            for (String key : keys) {
                FeatureStatusTracker.HealthState state = status.get(key);
                if (index++ > 0) {
                    View divider = new View(activity);
                    ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                            () -> divider.setBackgroundColor(dividerCol));
                    LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 1)));
                    dividerParams.setMarginStart(dp(activity, 34));
                    dividerParams.setMarginEnd(dp(activity, 14));
                    rows.addView(divider, dividerParams);
                }
                rows.addView(healthRow(activity, key, state, dark, textPrimary, textSecondary));
            }
            body.addView(rows);
            sheet.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            TextView done = text(activity, I18n.t(activity, R.string.menu_health_sheet_done), 15, onAccent, true);
            done.setGravity(Gravity.CENTER);
            done.setMinHeight(dp(activity, 50));
            done.setBackground(roundRect(accent, dp(activity, 25), Color.TRANSPARENT, 0));
            done.setOnClickListener(v -> { if (dialog[0] != null) dialog[0].dismiss(); });
            LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            doneParams.topMargin = dp(activity, 14);
            sheet.addView(done, doneParams);

            dialog[0] = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
            dialog[0].setContentView(sheet);
            dialog[0].setCancelable(true);
            dialog[0].setCanceledOnTouchOutside(true);
            Window window = dialog[0].getWindow();
            if (window != null) {
                window.setBackgroundDrawableResource(android.R.color.transparent);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                WindowManager.LayoutParams params = window.getAttributes();
                params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                params.height = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.84f);
                params.gravity = Gravity.BOTTOM;
                params.dimAmount = 0.58f;
                window.setAttributes(params);
                ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                        () -> window.setNavigationBarColor(sheetBg));
                if (!dark) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        android.view.WindowInsetsController ctrl = window.getInsetsController();
                        if (ctrl != null) ctrl.setSystemBarsAppearance(
                                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                    } else if (Build.VERSION.SDK_INT >= 26) {
                        View dec = window.getDecorView();
                        dec.setSystemUiVisibility(dec.getSystemUiVisibility()
                                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                    }
                }
            }
            dialog[0].show();
            if (window != null) window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.84f));
            return true;
        } catch (Throwable t) {
            if (dialog[0] != null && dialog[0].isShowing()) dialog[0].dismiss();
            ModuleLog.line("(InstaEclipse | Toast) health details failed: " + t);
            return false;
        }
    }

    private static View closeButton(Context ctx, int tint, Runnable onClick) {
        String label = I18n.t(ctx, R.string.menu_health_sheet_close);
        int target = dp(ctx, 48);
        Drawable ic = I18n.drawable(ctx, R.drawable.m3_close);
        if (ic != null) {
            ImageView iv = new ImageView(ctx);
            iv.setLayoutParams(new LinearLayout.LayoutParams(target, target));
            iv.setImageDrawable(ic);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                    () -> iv.setImageTintList(ColorStateList.valueOf(tint)));
            iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int p = dp(ctx, 12);
            iv.setPadding(p, p, p, p);
            iv.setContentDescription(label);
            iv.setClickable(true);
            iv.setFocusable(true);
            iv.setOnClickListener(v -> onClick.run());
            return iv;
        }
        TextView close = text(ctx, "✕", 20, tint, false);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription(label);
        close.setMinWidth(target);
        close.setMinHeight(target);
        close.setFocusable(true);
        close.setOnClickListener(v -> onClick.run());
        return close;
    }

    private static LinearLayout summaryRow(Context context, String[] items, int[] colors,
                                           int cardBg, int border, int labelColor) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(summaryTile(context, items[0], items[1], colors[0], cardBg, border, labelColor),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        right.setMarginStart(dp(context, 8));
        row.addView(summaryTile(context, items[2], items[3], colors[1], cardBg, border, labelColor), right);
        return row;
    }

    private static View summaryTile(Context context, String label, String count, int accent,
                                    int cardBg, int border, int labelColor) {
        LinearLayout tile = new LinearLayout(context);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        tile.setBackground(roundRect(cardBg, dp(context, 18), border, Math.max(1, dp(context, 1))));
        View dot = new View(context);
        dot.setBackground(roundRect(accent, dp(context, 99), Color.TRANSPARENT, 0));
        tile.addView(dot, new LinearLayout.LayoutParams(dp(context, 8), dp(context, 8)));
        TextView text = text(context, label, 12, labelColor, true);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textParams.setMarginStart(dp(context, 8));
        tile.addView(text, textParams);
        TextView value = text(context, count, 16, accent, true);
        tile.addView(value);
        return tile;
    }

    private static View healthRow(Context context, String key, FeatureStatusTracker.HealthState state,
                                  boolean dark, int textPrimary, int textSecondary) {
        int color = stateColor(state, dark);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        View dot = new View(context);
        dot.setBackground(roundRect(color, dp(context, 99), Color.TRANSPARENT, 0));
        row.addView(dot, new LinearLayout.LayoutParams(dp(context, 8), dp(context, 8)));
        LinearLayout textColumn = new LinearLayout(context);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textParams.setMarginStart(dp(context, 12));
        row.addView(textColumn, textParams);
        TextView name = text(context, FeatureStatusTracker.getLabel(context, key), 14, textPrimary, true);
        textColumn.addView(name);
        TextView stateText = text(context, stateLabel(context, state), 12, color, false);
        LinearLayout.LayoutParams stateParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stateParams.topMargin = dp(context, 2);
        textColumn.addView(stateText, stateParams);
        if (state == FeatureStatusTracker.HealthState.FAILED) {
            TextView reason = text(context, FeatureStatusTracker.getFailureReason(key), 12, textSecondary, false);
            reason.setMaxLines(3);
            reason.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams reasonParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            reasonParams.topMargin = dp(context, 3);
            textColumn.addView(reason, reasonParams);
        }
        return row;
    }

    private static int stateColor(FeatureStatusTracker.HealthState state, boolean dark) {
        if (state == FeatureStatusTracker.HealthState.RUNTIME_OBSERVED) return dark ? 0xFF4CC38A : 0xFF1F7A4D;
        if (state == FeatureStatusTracker.HealthState.INSTALLED) return dark ? 0xFFB4BAC0 : 0xFF524345;
        if (state == FeatureStatusTracker.HealthState.FAILED) return dark ? 0xFFFF6B60 : 0xFFBA1A1A;
        return dark ? 0xFFE5A84B : 0xFF9A6200;
    }

    private static String stateLabel(Context context, FeatureStatusTracker.HealthState state) {
        int res = state == FeatureStatusTracker.HealthState.RUNTIME_OBSERVED
                ? R.string.menu_health_short_runtime
                : state == FeatureStatusTracker.HealthState.INSTALLED
                ? R.string.menu_health_short_installed
                : state == FeatureStatusTracker.HealthState.FAILED
                ? R.string.menu_health_short_failed : R.string.menu_health_short_unverified;
        return I18n.t(context, res);
    }

    private static TextView text(Context context, String value, int sp, int color, boolean medium) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            TextView view = new TextView(context);
            view.setText(value);
            view.setTextColor(color);
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            view.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            return view;
        });
    }

    private static GradientDrawable roundRect(int color, float radius, int strokeColor, int strokeWidth) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            GradientDrawable drawable = new GradientDrawable();
            drawable.setColor(color);
            drawable.setCornerRadius(radius);
            if (strokeWidth > 0) drawable.setStroke(strokeWidth, strokeColor);
            return drawable;
        });
    }
}
