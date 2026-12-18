package ps.reso.instaeclipse.utils.patcher;

import com.android.apksig.ApkVerifier;
import com.android.apksig.SigningCertificateLineage;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Who made the files that are about to be patched. Patching replaces their signature, so this is
 * the last moment a changed Instagram can be told from a real one. Every part is checked in full:
 * after patching they all carry our key and Android can no longer see that one was swapped.
 */
final class PatchSource {

    /** The signer of one file, as SHA-256 in lower-case hex, and the keys it took over from. */
    static final class Signer {
        final List<String> current;
        final List<String> history;

        Signer(List<String> current, List<String> history) {
            this.current = current;
            this.history = history;
        }
    }

    enum Answer {
        /** Instagram from Meta. */
        META,
        /** A mod with one signer: the user decides, see {@link Result#signer}. */
        ASK,
        /** Called Instagram, but not all of it is from Meta. */
        NOT_META,
        /** Parts from different makers. */
        MIXED
    }

    static final class Result {
        final Answer answer;
        final String signer;

        Result(Answer answer, String signer) {
            this.answer = answer;
            this.signer = signer;
        }
    }

    private PatchSource() { }

    /** @param parts the base first */
    static Result judge(String pkg, List<Signer> parts) {
        if (parts.isEmpty()) return new Result(Answer.MIXED, null);
        if (InstagramSignature.PACKAGE.equals(pkg)) {
            for (Signer s : parts) {
                if (!InstagramSignature.isInstagram(s.current, s.history)) {
                    return new Result(Answer.NOT_META, null);
                }
            }
            return new Result(Answer.META, null);
        }
        List<String> first = parts.get(0).current;
        if (first.size() != 1) return new Result(Answer.MIXED, null);
        for (Signer s : parts) if (!first.equals(s.current)) return new Result(Answer.MIXED, null);
        return new Result(Answer.ASK, first.get(0));
    }

    /** Checks the whole file against its signature, the way Android 9 and later do. */
    static Signer read(File apk) throws IOException {
        try {
            ApkVerifier.Result r = new ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(28).build().verify();
            if (!r.isVerified()) throw new IOException("signature does not match: " + r.getAllErrors());
            List<String> history = new ArrayList<>();
            SigningCertificateLineage lineage = r.getSigningCertificateLineage();
            if (lineage != null) {
                for (X509Certificate c : lineage.getCertificatesInLineage()) history.add(sha256(c));
            }
            List<String> current = new ArrayList<>();
            for (X509Certificate c : r.getSignerCertificates()) current.add(sha256(c));
            return new Signer(current, history);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("could not check " + apk.getName(), e);
        }
    }

    private static String sha256(X509Certificate certificate) throws GeneralSecurityException {
        StringBuilder sb = new StringBuilder(64);
        for (byte b : MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }
}
