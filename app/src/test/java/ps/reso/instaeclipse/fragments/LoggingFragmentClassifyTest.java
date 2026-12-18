package ps.reso.instaeclipse.fragments;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LoggingFragmentClassifyTest {

    @Test public void shieldInstalledLineIsOkNotError() {
        assertEquals(LoggingFragment.KIND_OK, LoggingFragment.classify(
                "(InstaEclipse | Shield) installed: linkage problems on loopers and worker threads are contained"));
        // Pre-rename wording read from existing logs: the generic word
        // "errors" must not outweigh the unambiguous "installed" success.
        assertEquals(LoggingFragment.KIND_OK, LoggingFragment.classify(
                "(InstaEclipse | Shield) installed: linkage errors on loopers and worker threads are contained"));
    }

    @Test public void verifySuccessLineIsOk() {
        assertEquals(LoggingFragment.KIND_OK, LoggingFragment.classify(
                "[ApkPatchWorker.verifyResult:321] [patcher] verify entries=22805 missing=[]"));
        assertEquals(LoggingFragment.KIND_OK, LoggingFragment.classify(
                "[patcher] patch ok output=/data/app/patched.apk bytes=12345"));
    }

    @Test public void checkmarkSuccessBeatsIncidentalErrorWord() {
        assertEquals(LoggingFragment.KIND_OK, LoggingFragment.classify(
                "(InstaEclipse | Font) ✅ installed"));
    }

    @Test public void realErrorsStayErrors() {
        assertEquals(LoggingFragment.KIND_ERROR, LoggingFragment.classify(
                "❌ failed to hook: something broke"));
        assertEquals(LoggingFragment.KIND_ERROR, LoggingFragment.classify(
                "[patcher] verify failed: missing [assets/lspatch/metaloader.dex] entries=9155"));
        assertEquals(LoggingFragment.KIND_ERROR, LoggingFragment.classify(
                "[patcher] patch failed"));
        assertEquals(LoggingFragment.KIND_ERROR, LoggingFragment.classify(
                "(InstaEclipse | Shield) message install failed: java.lang.RuntimeException: boom"));
        assertEquals(LoggingFragment.KIND_ERROR, LoggingFragment.classify(
                "java.lang.IllegalStateException: unexpected error"));
    }

    @Test public void hardErrorSignalsBeatSuccessWords() {
        assertEquals(LoggingFragment.KIND_ERROR, LoggingFragment.classify(
                "❌ hook installed failed"));
        assertEquals(LoggingFragment.KIND_ERROR, LoggingFragment.classify(
                "installed handler threw an exception"));
    }

    @Test public void warningsAndPlainInfoUnchanged() {
        assertEquals(LoggingFragment.KIND_WARN, LoggingFragment.classify(
                "⚠ viewer load timed out, using fallback"));
        assertEquals(LoggingFragment.KIND_INFO, LoggingFragment.classify(
                "starting module sweep"));
        assertEquals(LoggingFragment.KIND_OK, LoggingFragment.classify(
                "feature hooked successfully"));
    }
}
