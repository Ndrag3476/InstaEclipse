package ps.reso.instaeclipse.utils.patcher;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.Locale;

/**
 * The key that signs a patched Instagram. Each phone makes its own the first time it patches, so
 * nobody else can build an update for that Instagram. Android only updates an app signed with the
 * same key, so losing this file means removing the patched Instagram before the next one: that is
 * why it can be backed up.
 *
 * <p>Before 1.0 every phone used the patch library's public key ({@link #SHARED_SHA256}).
 * {@link ApkResigner} moves those installs over.
 */
public final class PatchKey {

    /** Certificate of the patch library's built-in key, used by 0.8.3 and by LSPatch itself. */
    public static final String SHARED_SHA256 =
            "c081890cf2a1adf13e56d7b50a4f3d8edb35b7c46d6ccc732dd997b7e433be1d";
    /**
     * Owner's switch. True: an Instagram still signed with the shared key gets no settings sync or
     * downloads, and the app asks for one more patch. Nothing happens without a tap, and the login
     * stays, because the old key hands over to the phone's own. False: one the user allowed before
     * keeps working as it is. New ones are never allowed either way.
     */
    public static final boolean REQUIRE_OWN_KEY = true;
    public static final int MIN_PASSWORD = 8;

    private static final String FILE = "patch-key.p12";
    private static final String ALIAS = "instaeclipse";
    /** The file is private to this app; a backup gets the password the user picks. */
    private static final char[] LOCAL_PASSWORD = "instaeclipse".toCharArray();
    private static final long DAY = 24L * 60 * 60 * 1000;
    /** Passed by instance: the name "BC" may mean the platform's own cut-down copy. */
    private static final Provider BC = new BouncyCastleProvider();

    final PrivateKey key;
    final X509Certificate certificate;

    PatchKey(PrivateKey key, X509Certificate certificate) {
        this.key = key;
        this.certificate = certificate;
    }

    public static boolean exists(File dir) {
        return new File(dir, FILE).isFile();
    }

    /** The phone's key, or null before the first patch. A damaged file throws; it is never replaced. */
    public static PatchKey load(File dir) throws IOException {
        File file = new File(dir, FILE);
        if (!file.isFile()) return null;
        try (InputStream in = new FileInputStream(file)) {
            return read(in, LOCAL_PASSWORD);
        }
    }

    public static synchronized PatchKey loadOrCreate(File dir) throws IOException {
        PatchKey have = load(dir);
        if (have != null) return have;
        PatchKey made = create();
        made.save(dir);
        return made;
    }

    static PatchKey create() throws IOException {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            long now = System.currentTimeMillis();
            X500Name name = new X500Name("CN=InstaEclipse patch key");
            byte[] encoded = new JcaX509v3CertificateBuilder(name,
                    new BigInteger(63, new SecureRandom()).add(BigInteger.ONE),
                    new Date(now - DAY), new Date(now + 40L * 365 * DAY), name, pair.getPublic())
                    .build(new JcaContentSignerBuilder("SHA256withRSA").setProvider(BC).build(pair.getPrivate()))
                    .getEncoded();
            return new PatchKey(pair.getPrivate(), (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(encoded)));
        } catch (GeneralSecurityException | org.bouncycastle.operator.OperatorCreationException e) {
            throw new IOException("could not make a signing key", e);
        }
    }

    /** Makes this the phone's key. Written next to the old one first, so a crash can't lose both. */
    public synchronized void save(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no key folder");
        File tmp = new File(dir, FILE + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            write(out, LOCAL_PASSWORD);
            out.getFD().sync();
        }
        java.nio.file.Files.move(tmp.toPath(), new File(dir, FILE).toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** Writes a PKCS12 file, which apksigner and other patchers can read too. */
    public void write(OutputStream out, char[] password) throws IOException {
        try {
            KeyStore store = KeyStore.getInstance("PKCS12", BC);
            store.load(null, null);
            store.setKeyEntry(ALIAS, key, password, new java.security.cert.Certificate[]{certificate});
            store.store(out, password);
        } catch (GeneralSecurityException e) {
            throw new IOException("could not write the key", e);
        }
    }

    /** Reads a PKCS12 backup. Throws when the password is wrong or there is no usable key in it. */
    public static PatchKey read(InputStream in, char[] password) throws IOException {
        try {
            KeyStore store = KeyStore.getInstance("PKCS12", BC);
            store.load(in, password);
            for (Enumeration<String> names = store.aliases(); names.hasMoreElements(); ) {
                String alias = names.nextElement();
                Key key = store.getKey(alias, password);
                java.security.cert.Certificate cert = store.getCertificate(alias);
                if (key instanceof PrivateKey && cert instanceof X509Certificate) {
                    // The platform's own certificate class, so nothing depends on BouncyCastle later.
                    X509Certificate plain = (X509Certificate) CertificateFactory.getInstance("X.509")
                            .generateCertificate(new ByteArrayInputStream(cert.getEncoded()));
                    return new PatchKey((PrivateKey) key, plain);
                }
            }
            throw new IOException("no key in this file");
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IOException("could not read the key", e);
        }
    }

    /** Lower-case hex SHA-256 of the certificate, as Android reports it for an installed app. */
    public String sha256() {
        try {
            StringBuilder sb = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())) {
                sb.append(String.format(Locale.ROOT, "%02x", b));
            }
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    java.util.List<X509Certificate> chain() {
        return Collections.singletonList(certificate);
    }
}
