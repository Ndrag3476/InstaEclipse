package ps.reso.instaeclipse.Xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

public class DexKitAbiTest {

    @Test public void fallsBackWhenThePrimaryAbiIsNotPackaged() {
        String[] supported = {"riscv64", "arm64-v8a", "armeabi-v7a"};
        Set<String> packaged = new LinkedHashSet<>(Arrays.asList("arm64-v8a", "armeabi-v7a"));

        assertEquals(Arrays.asList("arm64-v8a"),
                DexKitAbi.candidates(supported, packaged, true));
    }

    @Test public void keepsSupportedOrderWithinTheProcessBitness() {
        String[] supported = {"x86_64", "arm64-v8a", "x86"};
        Set<String> packaged = new LinkedHashSet<>(Arrays.asList("arm64-v8a", "x86_64", "x86"));

        assertEquals(Arrays.asList("x86_64", "arm64-v8a"),
                DexKitAbi.candidates(supported, packaged, true));
        assertEquals(Arrays.asList("x86"),
                DexKitAbi.candidates(supported, packaged, false));
    }

    @Test public void emptyWhenNothingCompatibleIsPackaged() {
        Set<String> packaged = new LinkedHashSet<>(Arrays.asList("armeabi-v7a", "x86"));
        assertTrue(DexKitAbi.candidates(new String[]{"arm64-v8a", "x86_64"}, packaged, true).isEmpty());
        assertTrue(DexKitAbi.candidates(new String[]{"arm64-v8a"}, packaged, false).isEmpty());
        assertTrue(DexKitAbi.candidates(null, packaged, true).isEmpty());
        assertTrue(DexKitAbi.candidates(new String[]{"arm64-v8a"}, null, true).isEmpty());
    }

    @Test public void classifiesKnownAbis() {
        assertTrue(DexKitAbi.is64Bit("arm64-v8a"));
        assertTrue(DexKitAbi.is64Bit("x86_64"));
        assertFalse(DexKitAbi.is64Bit("armeabi-v7a"));
        assertFalse(DexKitAbi.is64Bit("x86"));
        assertFalse(DexKitAbi.is64Bit(null));
    }
}
