package ps.reso.instaeclipse.utils.patcher;

import ps.reso.instaeclipse.utils.patcher.InstalledInstagram.Maker;

/** What the set-up screen recommends for a phone. */
public enum SetupAdvice {
    /** The Xposed framework runs InstaEclipse and Instagram's own app is there: nothing to install. */
    READY,
    /** As above, but there is no Instagram yet. */
    GET_INSTAGRAM,
    /** No framework: build InstaEclipse into Instagram. */
    PATCH,
    /** Patched before and up to date. */
    PATCHED,
    /** Patched before with an older InstaEclipse inside. */
    PATCH_AGAIN,
    /** Patched before 1.0 with the key everybody had: patch once more to get the phone's own. */
    NEW_KEY;

    /**
     * @param framework the Xposed framework has connected to this app
     */
    static SetupAdvice of(boolean framework, Maker maker, boolean outdated) {
        // A patched Instagram has InstaEclipse inside; a framework on top would load it twice.
        if (maker == Maker.SHARED_KEY && PatchKey.REQUIRE_OWN_KEY) return NEW_KEY;
        if (maker == Maker.THIS_PHONE || maker == Maker.SHARED_KEY) return outdated ? PATCH_AGAIN : PATCHED;
        if (framework) return maker == Maker.NONE ? GET_INSTAGRAM : READY;
        return PATCH;
    }

    public static SetupAdvice of(boolean framework, InstalledInstagram instagram) {
        return of(framework, instagram.maker, instagram.outdated);
    }
}
