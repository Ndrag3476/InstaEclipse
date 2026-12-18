package ps.reso.instaeclipse.utils.links;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.verify.domain.DomainVerificationManager;
import android.content.pm.verify.domain.DomainVerificationUserState;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.root.RootAccess;
import ps.reso.instaeclipse.utils.root.RootCommands;
import ps.reso.instaeclipse.utils.root.RootSession;
import ps.reso.instaeclipse.utils.root.ShellRunner;

/**
 * Makes Instagram open Instagram links. A patched Instagram has another signature, so Android
 * stops trusting it with those addresses and only root or adb rights can turn them back on.
 */
public final class AppLinks {
    /** Shown first, in this order; everything else the app declares follows alphabetically. */
    private static final List<String> MAIN = Arrays.asList(
            "instagram.com", "www.instagram.com", "ig.me", "instagr.am");

    public enum Way { ROOT, ASK_ROOT, SHIZUKU, ASK_SHIZUKU, START_SHIZUKU, GET_SHIZUKU }

    private AppLinks() { }

    /** The installed Instagram, the official package first; null when there is none. */
    @Nullable
    public static String instagram(@NonNull Context ctx) {
        for (String pkg : CommonUtils.SUPPORTED_PACKAGES) {
            try {
                ctx.getPackageManager().getPackageInfo(pkg, 0);
                return pkg;
            } catch (PackageManager.NameNotFoundException ignored) { }
        }
        return null;
    }

    /** What this phone offers. Root only when the user switched it on, or asks first. */
    @NonNull
    public static Way way(@NonNull Context ctx) {
        if (RootAccess.isEnabled(ctx)) return Way.ROOT;
        if (ShizukuShell.allowed()) return Way.SHIZUKU;
        if (hasSu()) return Way.ASK_ROOT;
        if (ShizukuShell.running()) return Way.ASK_SHIZUKU;
        return ShizukuShell.installed(ctx) ? Way.START_SHIZUKU : Way.GET_SHIZUKU;
    }

    public static boolean shizukuInstalled(@NonNull Context ctx) { return ShizukuShell.installed(ctx); }

    public static boolean shizukuRunning() { return ShizukuShell.running(); }

    public static void askShizuku(@NonNull Consumer<Boolean> answer) { ShizukuShell.ask(answer); }

    @Nullable
    public static Intent openShizuku(@NonNull Context ctx) {
        return ctx.getPackageManager().getLaunchIntentForPackage(ShizukuShell.PACKAGE);
    }

    /** A {@code su} command is there; running it is the user's choice. */
    public static boolean hasSu() {
        String path = System.getenv("PATH");
        for (String dir : ((path == null ? "" : path) + ":/system/bin:/system/xbin:/sbin:/product/bin").split(":")) {
            if (!dir.isEmpty() && new File(dir, "su").exists()) return true;
        }
        return false;
    }

    /** Each address and whether it opens in Instagram right now, as Android reports it. */
    @WorkerThread
    @NonNull
    public static Map<String, Boolean> state(@NonNull Context ctx, @NonNull String pkg) {
        Map<String, Boolean> all = new TreeMap<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                DomainVerificationManager dm = ctx.getSystemService(DomainVerificationManager.class);
                DomainVerificationUserState s = dm == null ? null : dm.getDomainVerificationUserState(pkg);
                if (s != null) {
                    for (Map.Entry<String, Integer> e : s.getHostToStateMap().entrySet()) {
                        all.put(e.getKey(), s.isLinkHandlingAllowed()
                                && e.getValue() != DomainVerificationUserState.DOMAIN_STATE_NONE);
                    }
                }
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                ModuleLog.line("[links] could not read the state", e);
            }
        }
        if (all.isEmpty()) {
            for (String host : MAIN) all.put(host, opensIn(ctx, host, pkg));
        }
        Map<String, Boolean> ordered = new LinkedHashMap<>();
        for (String host : MAIN) if (all.containsKey(host)) ordered.put(host, all.get(host));
        for (Map.Entry<String, Boolean> e : all.entrySet()) ordered.putIfAbsent(e.getKey(), e.getValue());
        return ordered;
    }

    private static boolean opensIn(Context ctx, String host, String pkg) {
        ResolveInfo r = ctx.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + host + "/instagram/"))
                        .addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_DEFAULT_ONLY);
        return r != null && r.activityInfo != null && pkg.equals(r.activityInfo.packageName);
    }

    /** Turns every address on. False when the command could not run or failed. */
    @WorkerThread
    public static boolean enable(@NonNull Context ctx, @NonNull String pkg, boolean root) {
        int user = RootAccess.userId();
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                run(ctx, root, LinkCommands.always(pkg, user));
                return true;
            }
            List<String> hosts = LinkCommands.hosts(run(ctx, root, LinkCommands.read(pkg)));
            if (hosts.isEmpty()) throw new IOException("no addresses listed");
            run(ctx, root, LinkCommands.allow(pkg, user));
            run(ctx, root, LinkCommands.select(pkg, user, hosts));
            return true;
        } catch (IOException | RuntimeException e) {
            ModuleLog.line("[links] could not turn the addresses on", e);
            return false;
        }
    }

    private static String run(Context ctx, boolean root, String[] command) throws IOException {
        if (!root) return ShizukuShell.run(command);
        StringBuilder script = new StringBuilder();
        for (String part : command) script.append(script.length() == 0 ? "" : " ").append(RootCommands.quote(part));
        ShellRunner.Result r = RootAccess.session(ctx).run("app links", script.toString(), RootSession.ACTION_TIMEOUT_MS);
        if (r == null || !r.ok()) throw new IOException("root command failed");
        return r.stdout;
    }
}
