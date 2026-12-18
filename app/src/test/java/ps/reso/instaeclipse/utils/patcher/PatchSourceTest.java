package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import ps.reso.instaeclipse.utils.patcher.PatchSource.Answer;
import ps.reso.instaeclipse.utils.patcher.PatchSource.Signer;

public class PatchSourceTest {
    private static final String IG = InstagramSignature.PACKAGE, CLONE = "com.instagramclone.android";
    private static final Signer META = signer(InstagramSignature.ORIGINAL);
    private static final Signer ROTATED = new Signer(Collections.singletonList(InstagramSignature.ROTATED),
            Arrays.asList(InstagramSignature.ORIGINAL, InstagramSignature.ROTATED));

    private static Signer signer(String... sha) {
        return new Signer(Arrays.asList(sha), Collections.emptyList());
    }

    private static Answer judge(String pkg, Signer... parts) {
        List<Signer> all = Arrays.asList(parts);
        return PatchSource.judge(pkg, all).answer;
    }

    @Test public void everyPartOfInstagramMustBeMetas() {
        assertEquals(Answer.META, judge(IG, META, ROTATED, META));
        assertEquals(Answer.NOT_META, judge(IG, signer("aa")));
        assertEquals(Answer.NOT_META, judge(IG, META, signer("aa")));
        assertEquals(Answer.NOT_META, judge(IG, META, signer(PatchKey.SHARED_SHA256)));
        assertEquals(Answer.NOT_META, judge(IG, signer(InstagramSignature.ROTATED)));
    }

    @Test public void aCloneNeedsOneSignerAndTheUsersYes() {
        assertEquals(Answer.ASK, judge(CLONE, signer("aa"), signer("aa")));
        assertEquals("aa", PatchSource.judge(CLONE, Arrays.asList(signer("aa"))).signer);
        assertEquals(Answer.MIXED, judge(CLONE, signer("aa"), signer("bb")));
        assertEquals(Answer.MIXED, judge(CLONE, signer("aa", "bb")));
        assertEquals(Answer.MIXED, judge(CLONE));
    }

    @Test public void aFileWithoutASignatureThrows() {
        assertThrows(IOException.class, () -> PatchSource.read(
                new java.io.File("src/main/assets/lspatch/keystore.p12")));
    }
}
