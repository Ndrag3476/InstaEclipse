package ps.reso.instaeclipse.utils.patcher;

import ps.reso.instaeclipse.utils.patcher.InstalledInstagram.Maker;

/** What the set-up screen recommends for a phone. */
public enum SetupAdvice {
    /** The Xposed framework runs InstaEclipse and Instagram's own app is there: nothing to install. */
    READY,
    /** As above, but there is no Instagram yet. */
    GET_INSTAGRAM,
    /** Root is there; InstaEclipse still has to be switched on in the framework. */
    USE_FRAMEWORK,
    /** No root: build InstaEclipse into Instagram. */
    PATCH,
    /** Patched before and up to date. */
    PATCHED,
    /** Patched before with an older InstaEclipse inside. */
    PATCH_AGAIN,
    /** Patched before 1.0 with the key everybody had: patch once more to get the phone's own. */
    NEW_KEY;

    /**
     * @param framework the Xposed framework has connected to this app
     * @param root      a {@code su} command exists, or the user switched root on
     */
    static SetupAdvice of(boolean framework, boolean root, Maker maker, boolean outdated) {
        // A patched Instagram has InstaEclipse inside; a framework on top would load it twice.
        if (maker == Maker.SHARED_KEY && PatchKey.REQUIRE_OWN_KEY) return NEW_KEY;
        if (maker == Maker.THIS_PHONE || maker == Maker.SHARED_KEY) return outdated ? PATCH_AGAIN : PATCHED;
        if (framework) return maker == Maker.NONE ? GET_INSTAGRAM : READY;
        return root ? USE_FRAMEWORK : PATCH;
    }

    public static SetupAdvice of(boolean framework, boolean root, InstalledInstagram instagram) {
        return of(framework, root, instagram.maker, instagram.outdated);
    }
}
