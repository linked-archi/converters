package archi.linked.converter.core.validation

import org.slf4j.LoggerFactory
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.file.Files

/**
 * Fetches published ontology and SHACL shape documents at runtime and holds them in a
 * temporary directory on disk.
 *
 * Nothing is bundled in the converter JARs: every metamodel artefact comes from
 * [PublishedAssets] over HTTP. The downloaded Turtle is written to a **per-converter**
 * directory so that concurrently running converters cannot read each other's files or
 * collide on a shared name:
 *
 * ```
 * <root>/<converterId>/<slug-derived-from-url>.ttl
 * ```
 *
 * `<root>` defaults to `linked-archi-assets` inside the JVM temp directory
 * (`java.io.tmpdir`), so fetched files are transient by nature and never land in the
 * project tree. It can be pointed anywhere with an explicit root — the per-converter
 * subdirectory is always appended, so even a deliberately shared root stays isolated.
 *
 * @property root parent directory for all converters' fetched assets.
 * @property converterId short converter identifier, used as the subdirectory name.
 * @property offline when true, never perform network I/O; required files must already exist.
 * @property persist when false, fetched files are deleted when the JVM exits.
 */
class AssetStore(
    val root: File,
    val converterId: String,
    val offline: Boolean = false,
    val persist: Boolean = true
) {
    private val log = LoggerFactory.getLogger(AssetStore::class.java)

    /** Directory holding this converter's fetched documents. */
    val directory: File = File(root, converterId)

    /**
     * Local file that [url] is stored as. The name is derived from the full URL path, so
     * documents that share a last path segment (for example `/core` and `/core-shapes`,
     * or `/archimate3/onto` and `/archimate3/shapes`) never overwrite one another.
     */
    fun fileFor(url: String): File = File(directory, RdfResources.cacheFileNameFor(url))

    /** Descriptor for a registered [asset], fetched on first use. */
    fun resolve(asset: PublishedAssets.Asset): RdfInput = resolve(asset.url, asset.name)

    /**
     * Descriptor for an arbitrary [url], fetched on first use.
     *
     * @param label human-readable name used in log messages.
     */
    fun resolve(url: String, label: String = url): RdfInput {
        val target = fileFor(url)
        return RdfInput(
            label = label,
            format = RdfResources.formatForName(target.name),
            open = { ensureAvailable(url, target).inputStream() }
        )
    }

    /** Downloads [url] to [target] unless it is already present. */
    private fun ensureAvailable(url: String, target: File): File {
        if (target.exists() && target.length() > 0) return target
        require(!offline) {
            "Offline mode: required asset is not present at ${target.absolutePath}. " +
                "Run once without --offline to fetch it, or point --asset-dir at a populated directory."
        }
        download(url, target)
        return target
    }

    private fun download(url: String, target: File) {
        target.parentFile?.mkdirs()
        log.info("Fetching {} -> {}", url, target.absolutePath)
        val connection = URI(url).toURL().openConnection()
        connection.setRequestProperty("Accept", "text/turtle")
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        try {
            connection.getInputStream().use { input: InputStream ->
                Files.copy(input, target.toPath())
            }
        } catch (ex: java.io.FileNotFoundException) {
            throw IllegalStateException(
                "Published asset not found: $url. It may not be published yet on " +
                    "${PublishedAssets.BASE} — see publish/meta.linked.archi/README.md.",
                ex
            )
        }
        if (!persist) {
            target.deleteOnExit()
            directory.deleteOnExit()
        }
    }
}
