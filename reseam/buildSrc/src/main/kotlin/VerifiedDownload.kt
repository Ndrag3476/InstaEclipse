import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/**
 * Downloads [url] to [output], and fails the build unless the bytes hash to [sha256].
 *
 * Build dependencies are pinned by content, not by URL: a release asset that is replaced or
 * tampered with fails here instead of silently becoming part of a shipped bundle.
 */
abstract class VerifiedDownload : DefaultTask() {
    @get:Input abstract val url: Property<String>

    @get:Input abstract val sha256: Property<String>

    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction
    fun download() {
        val target = output.get().asFile
        target.parentFile.mkdirs()

        val digest = MessageDigest.getInstance("SHA-256")
        URI(url.get()).toURL().openStream().use { raw ->
            DigestInputStream(raw, digest).use { stream ->
                target.outputStream().use { stream.copyTo(it) }
            }
        }

        val actual = HexFormat.of().formatHex(digest.digest())
        if (!actual.equals(sha256.get(), ignoreCase = true)) {
            target.delete()
            throw GradleException("${url.get()} has SHA-256 $actual, expected ${sha256.get()}")
        }
    }
}
