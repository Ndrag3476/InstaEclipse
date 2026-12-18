package ps.reso.instaeclipse.Xposed;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Picks a bundled DexKit native library for the current process.
 */
final class DexKitAbi {

    private DexKitAbi() {}

    static List<String> candidates(String[] supported, Set<String> packaged, boolean process64Bit) {
        List<String> out = new ArrayList<>();
        if (supported == null || packaged == null) return out;
        for (String abi : supported) {
            if (abi == null || abi.isEmpty()) continue;
            if (is64Bit(abi) != process64Bit) continue;
            if (!packaged.contains(abi)) continue;
            out.add(abi);
        }
        return out;
    }

    /** {@code arm64-v8a}, {@code x86_64}, … versus {@code armeabi-v7a}, {@code x86}. */
    static boolean is64Bit(String abi) {
        return abi != null && abi.contains("64");
    }
}
