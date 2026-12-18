package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public class PatchInputInspectorTest {

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    // ---- fixtures -------------------------------------------------------

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Writes an ordered zip fixture; entries alternate name, content. */
    private File zipFixture(String fileName, Object... nameThenContent) throws IOException {
        File file = folder.newFile(fileName);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            for (int i = 0; i < nameThenContent.length; i += 2) {
                out.putNextEntry(new ZipEntry((String) nameThenContent[i]));
                Object content = nameThenContent[i + 1];
                if (content instanceof byte[]) {
                    out.write((byte[]) content);
                } else {
                    out.write(bytes(String.valueOf(content)));
                }
                out.closeEntry();
            }
        }
        return file;
    }

    private static byte[] zipBytes(Object... nameThenContent) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(buffer)) {
            for (int i = 0; i < nameThenContent.length; i += 2) {
                out.putNextEntry(new ZipEntry((String) nameThenContent[i]));
                Object content = nameThenContent[i + 1];
                out.write(content instanceof byte[]
                        ? (byte[]) content : bytes(String.valueOf(content)));
                out.closeEntry();
            }
        }
        return buffer.toByteArray();
    }

    private static Map<String, String> readZip(File file) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(file)) {
            java.util.Enumeration<? extends ZipEntry> e = zip.entries();
            while (e.hasMoreElements()) {
                ZipEntry entry = e.nextElement();
                java.io.InputStream in = zip.getInputStream(entry);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int read;
                while ((read = in.read(chunk)) != -1) buffer.write(chunk, 0, read);
                in.close();
                entries.put(entry.getName(), new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    // ---- single apk detection ------------------------------------------

    @Test
    public void cleanSingleApkIsSingleAndNotPatched() throws IOException {
        File apk = zipFixture("instagram.apk",
                "AndroidManifest.xml", "manifest",
                "classes.dex", "dex",
                "assets/Optimistic_VF_App_Lite.ttf", "font");
        PatchInputInspector.Inspection inspection =
                PatchInputInspector.inspect(apk, "instagram.apk");
        assertEquals(PatchInputInspector.InputKind.SINGLE_APK, inspection.kind);
        assertTrue(inspection.markers.isEmpty());
        assertFalse(inspection.alreadyPatched());
        assertTrue(inspection.apkEntries.isEmpty());
    }

    @Test
    public void originApkEntryMarksAlreadyPatched() throws IOException {
        File apk = zipFixture("patched.apk",
                "AndroidManifest.xml", "manifest",
                "classes.dex", "metaloader",
                "assets/lspatch/origin.apk", "nested-original",
                "assets/lspatch/loader.dex", "loader",
                "assets/lspatch/config.json", "{}");
        PatchInputInspector.Inspection inspection =
                PatchInputInspector.inspect(apk, "patched.apk");
        assertEquals(PatchInputInspector.InputKind.SINGLE_APK, inspection.kind);
        assertTrue(inspection.alreadyPatched());
        assertEquals(Arrays.asList(
                "assets/lspatch/origin.apk",
                "assets/lspatch/config.json",
                "assets/lspatch/loader.dex"), inspection.markers);
    }

    @Test
    public void originAloneIsConclusiveButSingleOtherMarkerIsNot() throws IOException {
        File originOnly = zipFixture("origin.apk",
                "AndroidManifest.xml", "m",
                "assets/lspatch/origin.apk", "nested");
        assertTrue(PatchInputInspector.inspect(originOnly, "origin.apk").alreadyPatched());

        File loaderOnly = zipFixture("loader.apk",
                "AndroidManifest.xml", "m",
                "assets/lspatch/loader.dex", "loader");
        PatchInputInspector.Inspection single =
                PatchInputInspector.inspect(loaderOnly, "loader.apk");
        assertEquals(1, single.markers.size());
        assertFalse(single.alreadyPatched());

        File twoMarkers = zipFixture("two.apk",
                "AndroidManifest.xml", "m",
                "assets/lspatch/loader.dex", "loader",
                "assets/lspatch/config.json", "{}");
        assertTrue(PatchInputInspector.inspect(twoMarkers, "two.apk").alreadyPatched());
    }

    @Test
    public void markerRuleUsesCollectedMarkers() {
        assertFalse(PatchInputInspector.isAlreadyPatchedMarkers(null));
        assertFalse(PatchInputInspector.isAlreadyPatchedMarkers(
                Arrays.asList("assets/lspatch/metaloader.dex")));
        assertTrue(PatchInputInspector.isAlreadyPatchedMarkers(
                Arrays.asList("assets/lspatch/origin.apk")));
        assertTrue(PatchInputInspector.isAlreadyPatchedMarkers(Arrays.asList(
                "assets/lspatch/config.json", "assets/lspatch/modules/*")));
    }

    // ---- bundle detection ----------------------------------------------

    @Test
    public void apksBundleDetectedByNameAndContent() throws IOException {
        File bundle = zipFixture("instagram.apks",
                "base.apk", zipBytes("AndroidManifest.xml", "m"),
                "split_config.arm64_v8a.apk", zipBytes("AndroidManifest.xml", "s"),
                "split_config.en.apk", zipBytes("AndroidManifest.xml", "s2"),
                "manifest.json", "{\"package\":\"com.instagram.android\"}");
        PatchInputInspector.Inspection inspection =
                PatchInputInspector.inspect(bundle, "instagram.apks");
        assertEquals(PatchInputInspector.InputKind.BUNDLE, inspection.kind);
        assertEquals("base.apk", inspection.baseEntry);
        assertEquals(Arrays.asList(
                "base.apk", "split_config.arm64_v8a.apk", "split_config.en.apk"),
                inspection.apkEntries);
        assertEquals(4, inspection.entryCount);
    }

    @Test
    public void xapkApkmAndZipNamesAreBundlesAndMisnamedBundleStillDetected() throws IOException {
        byte[] base = zipBytes("AndroidManifest.xml", "m");
        byte[] split = zipBytes("AndroidManifest.xml", "s");
        for (String name : new String[]{"ig.xapk", "ig.apkm", "ig.zip"}) {
            File bundle = zipFixture(name, "base.apk", base, "split_a.apk", split);
            assertEquals(name, PatchInputInspector.InputKind.BUNDLE,
                    PatchInputInspector.inspect(bundle, name).kind);
        }
        // Content beats extension: bundle bytes saved as .apk are still a bundle.
        File misnamed = zipFixture("ig.apk", "base.apk", base, "config.en.apk", split);
        PatchInputInspector.Inspection inspection =
                PatchInputInspector.inspect(misnamed, "ig.apk");
        assertEquals(PatchInputInspector.InputKind.BUNDLE, inspection.kind);
        assertEquals("base.apk", inspection.baseEntry);
    }

    @Test
    public void basePickFallsBackToSingleNonSplitApk() throws IOException {
        File bundle = zipFixture("ig.apks",
                "instagram.apk", zipBytes("AndroidManifest.xml", "m"),
                "split_config.en.apk", zipBytes("AndroidManifest.xml", "s"));
        assertEquals("instagram.apk",
                PatchInputInspector.inspect(bundle, "ig.apks").baseEntry);
        assertEquals("instagram.apk", PatchInputInspector.pickBaseEntry(
                Arrays.asList("instagram.apk", "split_config.en.apk")));
        assertNull(PatchInputInspector.pickBaseEntry(
                Arrays.asList("split_a.apk", "split_b.apk")));
        assertNull(PatchInputInspector.pickBaseEntry(Arrays.asList("split_a.apk")));
    }

    @Test
    public void bundleWithoutIdentifiableBaseIsCorrupt() throws IOException {
        File bundle = zipFixture("ig.apks",
                "split_a.apk", zipBytes("AndroidManifest.xml", "s"),
                "split_b.apk", zipBytes("AndroidManifest.xml", "s2"));
        assertEquals(PatchInputInspector.InputKind.CORRUPT,
                PatchInputInspector.inspect(bundle, "ig.apks").kind);
    }

    @Test
    public void nestedOriginInsideBundleBaseIsDetectedAfterStaging() throws IOException {
        byte[] patchedBase = zipBytes(
                "AndroidManifest.xml", "m",
                "assets/lspatch/origin.apk", "nested",
                "assets/lspatch/config.json", "{}");
        byte[] cleanSplit = zipBytes("AndroidManifest.xml", "s");
        File bundle = zipFixture("ig.apks",
                "base.apk", patchedBase,
                "split_config.en.apk", cleanSplit);
        File dir = folder.newFolder("staged");
        File stagedBase = new File(dir, "base.apk");
        File stagedSplit = new File(dir, "split_config.en.apk");
        PatchInputInspector.extractEntry(bundle, "base.apk", stagedBase);
        PatchInputInspector.extractEntry(bundle, "split_config.en.apk", stagedSplit);
        PatchInputInspector.Inspection bad = PatchInputInspector.firstAlreadyPatched(
                Arrays.asList(stagedBase, stagedSplit));
        assertNotNull(bad);
        assertTrue(bad.alreadyPatched());
        assertTrue(bad.markers.contains("assets/lspatch/origin.apk"));
    }

    // ---- corrupt / not-a-zip -------------------------------------------

    @Test
    public void corruptAndNonZipInputsAreClassified() throws IOException {
        File notZip = folder.newFile("notes.apk");
        try (FileOutputStream out = new FileOutputStream(notZip)) {
            out.write(bytes("this is not a zip at all"));
        }
        assertEquals(PatchInputInspector.InputKind.CORRUPT,
                PatchInputInspector.inspect(notZip, "notes.apk").kind);
        assertEquals(PatchInputInspector.InputKind.NOT_A_ZIP,
                PatchInputInspector.inspect(notZip, "notes.txt").kind);

        File truncated = zipFixture("truncated.apks",
                "base.apk", zipBytes("AndroidManifest.xml", "m"));
        byte[] whole = java.nio.file.Files.readAllBytes(truncated.toPath());
        File cut = folder.newFile("cut.apks");
        try (FileOutputStream out = new FileOutputStream(cut)) {
            out.write(whole, 0, whole.length / 2);
        }
        assertEquals(PatchInputInspector.InputKind.CORRUPT,
                PatchInputInspector.inspect(cut, "cut.apks").kind);
    }

    @Test
    public void duplicateEntryNamesAreCorrupt() {
        assertTrue(PatchInputInspector.hasDuplicateEntries(
                Arrays.asList("a.txt", "b.txt", "a.txt")));
        assertFalse(PatchInputInspector.hasDuplicateEntries(
                Arrays.asList("a.txt", "b.txt")));
    }

    @Test
    public void zipCorruptionMessagesMatchCauseChain() {
        IOException overlap = new IOException("Failed to read zip file",
                new IOException("Cannot read entry 'assets/lspatch/origin.apk'"
                        + " ... overlaps with 'assets/Optimistic_VF_App_Lite.ttf'"));
        assertTrue(PatchInputInspector.isZipCorruption(overlap));
        assertTrue(PatchInputInspector.isZipCorruption(
                new IOException("Provided file is not a valid apk")));
        assertFalse(PatchInputInspector.isZipCorruption(new IOException("No space left on device")));
        assertFalse(PatchInputInspector.isZipCorruption(new IOException((String) null)));
        assertFalse(PatchInputInspector.isZipCorruption(null));
    }

    // ---- staging names (patch library split_ rule) ----------------------

    @Test
    public void stagedNamesShapeSplitsAndBaseForTheLibrary() {
        HashSet<String> used = new HashSet<>();
        assertEquals("base.apk",
                PatchInputInspector.stagedPatcherFileName("base.apk", true, used));
        assertEquals("split_config.en.apk",
                PatchInputInspector.stagedPatcherFileName("split_config.en.apk", false, used));
        // A split that does not start with split_ gets the prefix.
        assertEquals("split_config.arm64_v8a.apk",
                PatchInputInspector.stagedPatcherFileName("config.arm64_v8a.apk", false, used));
        // A base that (wrongly) starts with split_ is kept out of the split path.
        String stagedBase = PatchInputInspector.stagedPatcherFileName(
                "split_base.apk", true, new HashSet<String>());
        assertFalse(stagedBase.toLowerCase(java.util.Locale.ROOT).startsWith("split_"));
        // Directory parts are flattened.
        assertEquals("split_a.apk",
                PatchInputInspector.stagedPatcherFileName("splits/split_a.apk", false,
                        new HashSet<String>()));
    }

    // ---- repackage -------------------------------------------------------

    @Test
    public void repackageReplacesApksAndPreservesEverythingElse() throws IOException {
        File bundle = zipFixture("ig.apks",
                "toc.pb", "bundle-config",
                "base.apk", "ORIGINAL-BASE",
                "split_config.en.apk", "ORIGINAL-SPLIT",
                "manifest.json", "{\"meta\":1}");
        File patchedBase = folder.newFile("base-487-lspatched.apk");
        try (FileOutputStream out = new FileOutputStream(patchedBase)) {
            out.write(bytes("PATCHED-BASE"));
        }
        File patchedSplit = folder.newFile("split_config.en-487-lspatched.apk");
        try (FileOutputStream out = new FileOutputStream(patchedSplit)) {
            out.write(bytes("PATCHED-SPLIT"));
        }
        Map<String, File> replacements = new HashMap<>();
        replacements.put("base.apk", patchedBase);
        replacements.put("split_config.en.apk", patchedSplit);

        File output = folder.newFile("ig-487-patched.apks");
        PatchInputInspector.writeBundle(bundle, replacements, output);

        Map<String, String> entries = readZip(output);
        assertEquals(Arrays.asList("toc.pb", "base.apk", "split_config.en.apk", "manifest.json"),
                Arrays.asList(entries.keySet().toArray(new String[0])));
        assertEquals("bundle-config", entries.get("toc.pb"));
        assertEquals("PATCHED-BASE", entries.get("base.apk"));
        assertEquals("PATCHED-SPLIT", entries.get("split_config.en.apk"));
        assertEquals("{\"meta\":1}", entries.get("manifest.json"));

        // Unreplaced entries stay verbatim.
        File baseOnly = folder.newFile("ig-base-only.apks");
        Map<String, File> onlyBase = new HashMap<>();
        onlyBase.put("base.apk", patchedBase);
        PatchInputInspector.writeBundle(bundle, onlyBase, baseOnly);
        Map<String, String> second = readZip(baseOnly);
        assertEquals("ORIGINAL-SPLIT", second.get("split_config.en.apk"));
        assertEquals("PATCHED-BASE", second.get("base.apk"));
    }

    @Test
    public void refusesABundleThatUnpacksTooLarge() throws IOException {
        File bundle = zipFixture("bomb.apkm", "base.apk", new byte[600], "split_config.en.apk", new byte[600]);
        try (ZipFile zip = new ZipFile(bundle)) {
            PatchInputInspector.checkUnpackedSize(zip, 1200);
            IOException e = org.junit.Assert.assertThrows(IOException.class, () -> PatchInputInspector.checkUnpackedSize(zip, 1199));
            assertTrue(e.getMessage(), e.getMessage().contains("more than 1199"));
        }
    }

    @Test
    public void extractEntryStopsAtTheDeclaredSize() throws IOException {
        File bundle = zipFixture("liar.apkm", "base.apk", new byte[5000]);
        byte[] raw = java.nio.file.Files.readAllBytes(bundle.toPath());
        for (int i = 0; i + 46 < raw.length; i++) // central directory: uncompressed size at +24
            if (raw[i] == 'P' && raw[i + 1] == 'K' && raw[i + 2] == 1 && raw[i + 3] == 2) { raw[i + 24] = 10; raw[i + 25] = 0; }
        java.nio.file.Files.write(bundle.toPath(), raw);
        File dest = new File(folder.getRoot(), "out.apk");
        org.junit.Assert.assertThrows(IOException.class, () -> PatchInputInspector.extractEntry(bundle, "base.apk", dest));
        assertTrue(dest.length() <= 10);
    }

    @Test
    public void extractEntryRoundTripsBytes() throws IOException {
        byte[] payload = zipBytes("AndroidManifest.xml", "m", "classes.dex", "d");
        File bundle = zipFixture("ig.xapk", "base.apk", payload);
        File dest = new File(folder.newFolder("out"), "base.apk");
        PatchInputInspector.extractEntry(bundle, "base.apk", dest);
        assertEquals(2, readZip(dest).size());
        List<String> names = PatchInputInspector.entryNames(dest);
        assertEquals(Arrays.asList("AndroidManifest.xml", "classes.dex"), names);
    }
}
