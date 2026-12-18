// SPDX-FileCopyrightText: 2026 InstaEclipse contributors
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.instaeclipse.patches.instagram

import app.reseam.patch.PatchLogger
import app.reseam.patch.patch
import java.io.File
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.zip.ZipFile
import org.lsposed.patch.ApkPatcher
import org.lsposed.patch.KeystoreSpec
import org.lsposed.patch.PatchSpec
import org.lsposed.patch.util.Logger

/**
 * Embeds InstaEclipse Xposed module into Instagram with LSPatch, so its hooks load at runtime.
 *
 * This replaces static per-feature ports: the module's DexKit queries resolve targets against
 * whatever Instagram build is installed, so one patch covers every setting the module implements
 * and an Instagram update does not need each feature re-anchored in this bundle.
 *
 * LSPatch only takes one APK, so the module goes into the component that carries `classes.dex`
 * (the base APK); resource-only splits are left alone.
 */
val embeddedInstaEclipse = patch(InstagramStrings.embeddedInstaEclipse) {
    description(InstagramStrings.embeddedInstaEclipseDescription)
    compatibleWith(INSTAGRAM)
    enabledByDefault(false)

    val module =
        stringOption(
            "module",
            title = InstagramStrings.module,
            description = InstagramStrings.moduleDescription,
            default = "InstaEclipse-v0.9.1.apk",
            required = true,
        )

    afterWrite {
        val moduleApk = File(options[module].trim()).absoluteFile
        check(moduleApk.isFile) { "The InstaEclipse module APK is missing: $moduleApk" }

        val base =
            output
                .components()
                .map(output::component)
                .firstOrNull { it.file.isFile && carriesDex(it.file) }
                ?: error("None of the written components carries classes.dex")

        val lspatchLog = LspatchLog(log)
        val outputDir = tempFile("lspatch").apply { mkdirs() }
        val patched =
            ApkPatcher(
                    lspatchLog,
                    PatchSpec.builder()
                        .apk(base.file)
                        .module(moduleApk)
                        .keystore(lspatchKeystore(tempFile("lspatch.p12")))
                        .outputDir(outputDir)
                        .build(),
                )
                .patch()
                .single()

        check(lspatchLog.errors.isEmpty()) { "LSPatch: ${lspatchLog.errors.joinToString("; ")}" }
        base.replace(patched)
        log.info("Embedded ${moduleApk.name} into ${base.file.name}")
    }
}

private fun carriesDex(apk: File): Boolean =
    ZipFile(apk).use { it.getEntry("classes.dex") != null }

/**
 * LSPatch always signs its output, and its bundled keystore is JKS, which ART cannot load. The
 * signature is replaced when the engine signs the patched app at the end, so any key works; it is
 * kept in the platform's own keystore type.
 */
private fun lspatchKeystore(file: File): KeystoreSpec {
    val key =
        KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(resource("/lspatch/signing.pk8")))
    val certificate =
        CertificateFactory.getInstance("X.509")
            .generateCertificate(resource("/lspatch/signing.der").inputStream())
    KeyStore.getInstance(KeyStore.getDefaultType()).run {
        load(null, null)
        setKeyEntry(KEY_ALIAS, key, KEY_PASSWORD.toCharArray(), arrayOf(certificate))
        file.parentFile.mkdirs()
        file.outputStream().use { store(it, KEY_PASSWORD.toCharArray()) }
    }
    return KeystoreSpec.of(file, KEY_PASSWORD, KEY_ALIAS, KEY_PASSWORD)
}

private object PatchResources

private fun resource(path: String): ByteArray =
    PatchResources::class.java.getResourceAsStream(path)?.use { it.readBytes() }
        ?: error("$path is missing from the patch jar")

/** Keeps LSPatch's errors: it reports some, such as an unreadable module, and goes on. */
private class LspatchLog(private val log: PatchLogger) : Logger() {
    val errors = mutableListOf<String>()

    override fun d(message: String) = log.debug(message)

    override fun i(message: String) = log.info(message)

    override fun e(message: String) {
        errors += message
        log.warn(message)
    }
}

private const val KEY_ALIAS = "lspatch"
private const val KEY_PASSWORD = "lspatch"
