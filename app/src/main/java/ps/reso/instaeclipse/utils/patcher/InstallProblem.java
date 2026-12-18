package ps.reso.instaeclipse.utils.patcher;

import android.content.pm.PackageInstaller;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.R;

/** Why Android didn't install an app, in words a person can act on, and what they can do next. */
public final class InstallProblem {

    /** The button shown next to the message. */
    public enum Next { NONE, TRY_AGAIN, REMOVE_OLD, OTHER_FILE, FREE_SPACE }

    public enum Kind {
        CANCELLED(R.string.install_err_cancelled, Next.TRY_AGAIN),
        OTHER_KEY(R.string.install_err_conflict, Next.REMOVE_OLD),
        NEWER_INSTALLED(R.string.install_err_newer, Next.REMOVE_OLD),
        WRONG_PHONE(R.string.install_err_incompatible, Next.OTHER_FILE),
        MISSING_PART(R.string.install_err_part, Next.OTHER_FILE),
        DAMAGED(R.string.install_err_damaged, Next.OTHER_FILE),
        NO_SPACE(R.string.install_err_storage, Next.FREE_SPACE),
        BLOCKED(R.string.install_err_blocked, Next.TRY_AGAIN),
        CLASH(R.string.install_err_clash, Next.NONE),
        OTHER(R.string.install_err_other, Next.TRY_AGAIN);

        @StringRes public final int text;
        public final Next next;

        Kind(@StringRes int text, Next next) {
            this.text = text;
            this.next = next;
        }
    }

    private static final Pattern CODE = Pattern.compile("INSTALL_[A-Z_]+");

    public final Kind kind;
    /** Android's own words, for the log and for {@link Kind#OTHER}. */
    public final String detail;

    public InstallProblem(@NonNull Kind kind, @Nullable String detail) {
        this.kind = kind;
        this.detail = detail == null ? "" : detail.trim();
    }

    public String text(@NonNull android.content.Context ctx) {
        return ctx.getString(kind.text, detail).trim();
    }

    /** From an install session's result. The code in the message says more than the status. */
    public static InstallProblem of(int status, @Nullable String message) {
        Kind kind = byCode(message);
        if (kind == null) {
            switch (status) {
                case PackageInstaller.STATUS_FAILURE_ABORTED: kind = Kind.CANCELLED; break;
                case PackageInstaller.STATUS_FAILURE_CONFLICT: kind = Kind.OTHER_KEY; break;
                case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: kind = Kind.WRONG_PHONE; break;
                case PackageInstaller.STATUS_FAILURE_STORAGE: kind = Kind.NO_SPACE; break;
                case PackageInstaller.STATUS_FAILURE_BLOCKED: kind = Kind.BLOCKED; break;
                case PackageInstaller.STATUS_FAILURE_INVALID: kind = Kind.DAMAGED; break;
                default: kind = Kind.OTHER;
            }
        }
        return new InstallProblem(kind, message);
    }

    /** From what {@code pm} printed; null when it names no install error. */
    @Nullable
    public static InstallProblem ofPm(@Nullable String output) {
        if (output == null || !CODE.matcher(output).find()) return null;
        Kind kind = byCode(output);
        int from = output.indexOf('['), to = output.lastIndexOf(']');
        return new InstallProblem(kind == null ? Kind.OTHER : kind,
                from >= 0 && to > from ? output.substring(from + 1, to) : output);
    }

    @Nullable
    private static Kind byCode(@Nullable String message) {
        if (message == null) return null;
        Matcher m = CODE.matcher(message);
        if (!m.find()) return null;
        String code = m.group().toUpperCase(Locale.ROOT);
        if (code.startsWith("INSTALL_PARSE_FAILED")) return Kind.DAMAGED;
        switch (code) {
            case "INSTALL_FAILED_ABORTED": return Kind.CANCELLED;
            case "INSTALL_FAILED_UPDATE_INCOMPATIBLE":
            case "INSTALL_FAILED_SHARED_USER_INCOMPATIBLE": return Kind.OTHER_KEY;
            case "INSTALL_FAILED_VERSION_DOWNGRADE":
            case "INSTALL_FAILED_PERMISSION_MODEL_DOWNGRADE": return Kind.NEWER_INSTALLED;
            case "INSTALL_FAILED_NO_MATCHING_ABIS":
            case "INSTALL_FAILED_CPU_ABI_INCOMPATIBLE":
            case "INSTALL_FAILED_OLDER_SDK":
            case "INSTALL_FAILED_MISSING_FEATURE": return Kind.WRONG_PHONE;
            case "INSTALL_FAILED_MISSING_SPLIT": return Kind.MISSING_PART;
            case "INSTALL_FAILED_INVALID_APK": return Kind.DAMAGED;
            case "INSTALL_FAILED_INSUFFICIENT_STORAGE": return Kind.NO_SPACE;
            case "INSTALL_FAILED_VERIFICATION_FAILURE":
            case "INSTALL_FAILED_VERIFICATION_TIMEOUT":
            case "INSTALL_FAILED_USER_RESTRICTED": return Kind.BLOCKED;
            case "INSTALL_FAILED_DUPLICATE_PERMISSION":
            case "INSTALL_FAILED_CONFLICTING_PROVIDER": return Kind.CLASH;
            default: return null;
        }
    }
}
