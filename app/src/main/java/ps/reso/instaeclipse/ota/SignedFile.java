package ps.reso.instaeclipse.ota;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import ps.reso.instaeclipse.BuildConfig;

/**
 * A file signed with the update key: {"manifest": base64, "sig": base64}. The signature (ECDSA P-256,
 * SHA-256) covers the exact manifest bytes, and nothing inside is read before it has been checked.
 * P-256 and not Ed25519, which Android only has from version 13.
 */
public final class SignedFile {
    private SignedFile() { }

    /**
     * The content. Throws unless {@code file} carries a valid signature by one of {@code keys}: base64
     * X.509, two of them separated by a comma (the everyday key and the offline spare). One unreadable key
     * spoils them all, so a mistyped spare shows up in the first test and not when it is needed.
     */
    public static byte[] open(byte[] file, String keys) throws GeneralSecurityException, JSONException {
        if (keys.isEmpty()) throw new GeneralSecurityException("no update key in this build");
        JSONObject box = new JSONObject(new String(file, StandardCharsets.UTF_8));
        byte[] manifest, sig;
        List<PublicKey> trusted = new ArrayList<>();
        try {
            manifest = Base64.getDecoder().decode(box.getString("manifest"));
            sig = Base64.getDecoder().decode(box.getString("sig"));
            for (String key : keys.split(",", -1)) trusted.add(KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key.trim()))));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("unreadable signature", e);
        }
        if (!signedByOne(trusted, manifest, sig)) throw new GeneralSecurityException("wrong signature");
        return manifest;
    }

    private static boolean signedByOne(List<PublicKey> trusted, byte[] manifest, byte[] sig) throws GeneralSecurityException {
        for (PublicKey key : trusted) {
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initVerify(key);
            s.update(manifest);
            if (s.verify(sig)) return true;
        }
        return false;
    }

    /** Plain https from the one folder; a redirect is an error. */
    public static InputStream download(String name) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BuildConfig.OTA_URL + "/" + name).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(15_000);
        c.setReadTimeout(30_000);
        c.setRequestProperty("User-Agent", "InstaEclipse");
        int code = c.getResponseCode();
        if (code != HttpURLConnection.HTTP_OK) {
            c.disconnect();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) throw new FileNotFoundException(name);
            throw new IOException("server answered " + code);
        }
        return c.getInputStream();
    }

    public static byte[] read(InputStream in, int max) throws IOException {
        try (InputStream is = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = is.read(buf)) != -1; ) {
                out.write(buf, 0, n);
                if (out.size() > max) throw new IOException("list too large");
            }
            return out.toByteArray();
        }
    }
}
