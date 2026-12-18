package ps.reso.instaeclipse.utils.patcher;

import java.util.List;

/**
 * Who signed an Instagram file. Meta's original certificate is always accepted. The newer one it
 * rotated to is accepted only when the file also carries the signed history that leads back to
 * the original; on its own it proves nothing about where the file came from.
 */
public final class InstagramSignature {
    public static final String PACKAGE = "com.instagram.android";
    static final String ORIGINAL = "5f3e50f435583c9ae626302a71f7340044087a7e2c60adacfc254205a993e305";
    static final String ROTATED = "3a10c50c18ba937506c2875e9047be74f8fd8b86fae2ff9feaa50a81fcb4c014";

    private InstagramSignature() { }

    /**
     * @param signers SHA-256 (lower-case hex) of the certificates that sign the file now
     * @param history the certificate history Android verified for the file, oldest first; may be empty
     */
    public static boolean isInstagram(List<String> signers, List<String> history) {
        if (signers == null || signers.size() != 1) return false;
        String current = signers.get(0);
        if (ORIGINAL.equals(current)) return true;
        return ROTATED.equals(current) && history != null && history.size() > 1
                && ORIGINAL.equals(history.get(0))
                && ROTATED.equals(history.get(history.size() - 1));
    }
}
