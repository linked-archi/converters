package archi.linked.converter.bpmn

import archi.linked.converter.core.validation.AssetStore
import archi.linked.converter.core.validation.PublishedAssets
import org.slf4j.LoggerFactory
import picocli.CommandLine.Command
import picocli.CommandLine.Option
import java.io.File
import java.util.concurrent.Callable

@Command(
    name = "ontology",
    description = ["Download the published BPMN ontologies and SHACL shapes to a directory."],
    mixinStandardHelpOptions = true
)
class OntologyCommand : Callable<Int> {

    private val log = LoggerFactory.getLogger(javaClass)

    @Option(names = ["--dir"], description = ["Output directory for the downloaded files."], required = true)
    lateinit var outputDir: File

    @Option(names = ["--only"], description = ["Download a subset: ONTOLOGY, SHACL or ALL (default: \${DEFAULT-VALUE})."])
    var only: Kind = Kind.ALL

    @Option(names = ["--overwrite"], description = ["Overwrite files that already exist."])
    var overwrite: Boolean = false

    @Option(names = ["--asset-dir", "--cache-dir"], description = [
        "Parent directory used to hold fetched documents.",
        "Default: <java.io.tmpdir>/linked-archi-assets"
    ])
    var assetDir: File? = null

    @Option(names = ["--offline", "--no-download"], description = [
        "Never fetch over the network; use documents already present in the asset directory."
    ])
    var offline: Boolean = false

    /** Which category of published document to download. */
    enum class Kind { ALL, ONTOLOGY, SHACL }

    override fun call(): Int {
        val assets = when (only) {
            Kind.ALL -> PublishedAssets.BPMN_ALL_ONTOLOGIES + PublishedAssets.BPMN_ALL_SHAPES
            Kind.ONTOLOGY -> PublishedAssets.BPMN_ALL_ONTOLOGIES
            Kind.SHACL -> PublishedAssets.BPMN_ALL_SHAPES
        }

        try {
            if (!outputDir.exists() && !outputDir.mkdirs()) {
                error("Could not create output directory: ${outputDir.absolutePath}")
            }
            require(outputDir.isDirectory) { "Not a directory: ${outputDir.absolutePath}" }

            val store = AssetStore(
                root = assetDir ?: File(System.getProperty("java.io.tmpdir"), "linked-archi-assets"),
                converterId = "bpmn",
                offline = offline
            )

            var written = 0
            var skipped = 0
            for (asset in assets) {
                val target = File(outputDir, "${asset.name}.ttl")
                if (target.exists() && !overwrite) {
                    log.warn("Skipping existing file (use --overwrite): {}", target.name)
                    skipped++
                    continue
                }
                // Fetching through the store means the document is downloaded once and
                // reused, exactly as `validate` does.
                store.resolve(asset).open().use { input ->
                    target.outputStream().use { out -> input.copyTo(out) }
                }
                log.info("Wrote {} <- {}", target.name, asset.url)
                written++
            }

            log.info("Downloaded {} file(s) to {}{}", written, outputDir.absolutePath,
                if (skipped > 0) " ($skipped skipped)" else "")
            return 0
        } catch (ex: Exception) {
            log.error("Ontology download failed: {}", ex.message, ex)
            System.err.println("Ontology download failed: ${ex.message}")
            return 2
        }
    }
}
