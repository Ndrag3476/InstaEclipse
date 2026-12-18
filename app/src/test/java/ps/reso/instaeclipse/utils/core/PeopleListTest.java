package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34)
public class PeopleListTest {
    private static final String NEW = "{\"kind\":\"people\",\"updated\":9000000000,\"contributors\":[{\"name\":\"Nova\",\"github\":\"nova\"}]}";
    private Context ctx;
    private KeyPair keys;
    private String pub;

    @Before public void setUp() throws Exception {
        ctx = ApplicationProvider.getApplicationContext();
        keys = KeyPairGenerator.getInstance("EC").generateKeyPair();
        pub = key(keys);
    }

    private static String key(KeyPair k) { return Base64.getEncoder().encodeToString(k.getPublic().getEncoded()); }

    private PeopleList.Source signed(String json) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(keys.getPrivate());
        byte[] raw = json.getBytes(StandardCharsets.UTF_8);
        s.update(raw);
        byte[] box = new JSONObject().put("manifest", Base64.getEncoder().encodeToString(raw))
                .put("sig", Base64.getEncoder().encodeToString(s.sign())).toString().getBytes(StandardCharsets.UTF_8);
        return () -> new ByteArrayInputStream(box);
    }

    private List<Credits.Person> shown() { return Credits.everyone(PeopleList.load(ctx, pub)); }

    @Test public void aNewerSignedListReplacesTheBuiltInOneOnceForEachUpdate() throws Exception {
        assertTrue(shown().size() > 20);
        assertTrue(PeopleList.due(ctx));
        PeopleList.fetch(ctx, signed(NEW), pub);
        assertEquals(2, shown().size());
        assertEquals("ReSo7200", shown().get(0).name);
        assertEquals("https://github.com/nova", shown().get(1).github);
        assertFalse(PeopleList.due(ctx));
        CompanionPrefs.setOta(ctx, 7, null);
        assertTrue(PeopleList.due(ctx));
        CompanionPrefs.setOta(ctx, 0, null);
        assertFalse(PeopleList.due(ctx));
    }

    @Test public void anOlderListChangesNothing() throws Exception {
        PeopleList.fetch(ctx, signed(NEW.replace("9000000000", "5")), pub);
        assertTrue(shown().size() > 20);
        assertFalse(PeopleList.due(ctx));
    }

    @Test public void aWrongFileIsRefusedAndAskedForAgain() throws Exception {
        String other = key(KeyPairGenerator.getInstance("EC").generateKeyPair());
        assertThrows(Exception.class, () -> PeopleList.fetch(ctx, signed(NEW), other));
        // The list of updates has the same signature.
        assertThrows(Exception.class, () -> PeopleList.fetch(ctx, signed("{\"schema\":1,\"serial\":5,\"updates\":[]}"), pub));
        assertThrows(IOException.class, () -> PeopleList.fetch(ctx, () -> { throw new IOException("offline"); }, pub));
        assertTrue(shown().size() > 20);
        assertTrue(PeopleList.due(ctx));
    }

    @Test public void nothingPublishedIsAnAnswer() throws Exception {
        PeopleList.fetch(ctx, () -> { throw new FileNotFoundException(); }, pub);
        assertFalse(PeopleList.due(ctx));
    }

    @Test public void discordIsThePersonsOwnAccount() throws Exception {
        List<Credits.Person> p = Credits.thanks(new JSONObject("{\"thanks\":[{\"name\":\"a\",\"discord\":\"123456789012345678\"},"
                + "{\"name\":\"b\",\"discord\":\"some.one\"},{\"name\":\"c\",\"discord\":\"https://discord.gg/x\"}]}"));
        assertEquals("https://discord.com/users/123456789012345678", p.get(0).discord);
        assertNull(p.get(1).discord);
        assertEquals("some.one", p.get(1).discordName);
        assertNull(p.get(2).discordName);
        assertTrue(Credits.OWNER.link().startsWith("https://discord.com/users/"));
    }

    @Test public void gitProfilesShowOnceTheServerIsPublic() throws Exception {
        String people = "\"contributors\":[{\"name\":\"a\",\"git\":\"a.b\",\"github\":\"a\"},{\"name\":\"b\",\"git\":\"../x\"}]}";
        List<Credits.Person> before = Credits.everyone(new JSONObject("{" + people));
        assertNull(before.get(0).git);
        assertNull(before.get(1).git);
        List<Credits.Person> after = Credits.everyone(new JSONObject("{\"git\":true," + people));
        assertEquals("https://git.eclipsemods.com/ReSo7200", after.get(0).git);
        assertTrue(after.get(0).isOwner());
        assertEquals("https://git.eclipsemods.com/a.b", after.get(1).git);
        assertNull(after.get(2).git);
    }

    @Test public void ourPictureComesBeforeGitHubs() throws Exception {
        List<Credits.Person> p = Credits.thanks(new JSONObject("{\"thanks\":[{\"name\":\"a\",\"github\":\"a\",\"photo\":\"a.jpg\"},"
                + "{\"name\":\"b\",\"github\":\"b\",\"photo\":\"../b.jpg\"},{\"name\":\"c\"}]}"));
        assertEquals(2, p.get(0).pictures.length);
        assertTrue(p.get(0).pictures[0].endsWith("/instaeclipse/people/a.jpg"));
        assertEquals("https://github.com/b.png?size=144", p.get(1).pictures[0]);
        assertEquals(0, p.get(2).pictures.length);
    }

    /** Every picture that the file names is in the repository. */
    @Test public void theNamedPicturesExist() throws Exception {
        JSONObject file = new JSONObject(new String(Files.readAllBytes(Paths.get("src/main/assets/people.json")), StandardCharsets.UTF_8));
        for (String list : new String[]{"contributors", "thanks"}) {
            JSONArray a = file.getJSONArray(list);
            for (int i = 0; i < a.length(); i++) {
                String photo = a.getJSONObject(i).optString("photo");
                assertTrue(photo, photo.isEmpty() || Files.exists(Paths.get("../people", photo)));
            }
        }
    }

    @Test public void onlyKnownSitesCanBeOpened() throws Exception {
        JSONObject f = new JSONObject("{\"thanks\":[{\"name\":\"a\",\"github\":\"../evil\",\"discord\":\"https://evil.example/x\",\"telegram\":\"x?y=1\"}]}");
        assertNull(Credits.thanks(f).get(0).link());
    }

    /** A typing mistake in the real file would hide a name or a link, so it fails here instead. */
    @Test public void theShippedFileIsCorrect() throws Exception {
        JSONObject file = new JSONObject(new String(Files.readAllBytes(Paths.get("src/main/assets/people.json")), StandardCharsets.UTF_8));
        check(file.getJSONArray("contributors"), Credits.everyone(file).subList(1, Credits.everyone(file).size()));
        check(file.getJSONArray("thanks"), Credits.thanks(file));
        JSONObject s = file.getJSONObject("supporters");
        assertEquals(Supporters.Tier.values().length, s.length());
        for (Supporters.Tier t : Supporters.Tier.values()) assertEquals(t.key, s.getJSONArray(t.key).length(), Supporters.of(file).in(t).size());
    }

    private static void check(JSONArray in, List<Credits.Person> out) throws Exception {
        assertEquals(in.length(), out.size());
        for (int i = 0; i < in.length(); i++) {
            JSONObject o = in.getJSONObject(i);
            Credits.Person p = out.get(i);
            assertEquals(p.name, o.has("github"), p.github != null);
            assertEquals(p.name, o.has("discord"), p.discord != null || p.discordName != null);
            assertEquals(p.name, o.has("telegram"), p.telegram != null);
        }
    }
}
