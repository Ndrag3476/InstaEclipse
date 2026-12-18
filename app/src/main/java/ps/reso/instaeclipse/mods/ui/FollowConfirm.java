package ps.reso.instaeclipse.mods.ui;

/**
 * Pure decision logic for the follow / unfollow confirmation. Instagram's follow button
 * exposes its state through {@code getCurrentTextType()}, an enum whose constant names
 * (FOLLOW, FOLLOW_BACK, FOLLOWING, UNFOLLOW, REQUESTED, ...) are not obfuscated, so the
 * decision is locale-independent. Unknown types never prompt.
 */
public final class FollowConfirm {
    public enum Action { NONE, FOLLOW, UNFOLLOW, CANCEL_REQUEST }

    private FollowConfirm() {}

    /** Maps the button's current text type to the action a tap would perform. */
    public static Action actionFor(String textType) {
        if (textType == null) return Action.NONE;
        switch (textType) {
            case "FOLLOW":
            case "FOLLOW_BACK":
                return Action.FOLLOW;
            case "FOLLOWING":
            case "UNFOLLOW":
                return Action.UNFOLLOW;
            case "REQUESTED":
                return Action.CANCEL_REQUEST;
            default:
                return Action.NONE;
        }
    }

    /** Whether the tap should be held for confirmation given the two user switches. */
    public static boolean shouldConfirm(Action a, boolean confirmFollow, boolean confirmUnfollow) {
        switch (a) {
            case FOLLOW: return confirmFollow;
            case UNFOLLOW:
            case CANCEL_REQUEST: return confirmUnfollow;
            default: return false;
        }
    }
}
