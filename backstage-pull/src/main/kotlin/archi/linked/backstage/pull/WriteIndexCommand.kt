package archi.linked.backstage.pull

import picocli.CommandLine.Command
import picocli.CommandLine.Option
import java.io.File

@Command(
    name = "write-index",
    mixinStandardHelpOptions = true,
    description = [
        "Write the catalog index from a sources manifest, without fetching anything.",
        "",
        "For adopting the index after a catalog is already being pulled, or regenerating one that was",
        "deleted. An existing index is never overwritten — it holds editorial decisions this tool",
        "knows nothing about — so this is safe to run against a directory in use.",
        "",
        "Unlike 'pull --write-index', every manifest entry is listed, because nothing here knows which",
        "repositories actually have a descriptor.",
    ],
)
class WriteIndexCommand : Runnable {

    @Option(
        names = ["--sources"],
        required = true,
        description = ["Sources manifest to list."],
    )
    lateinit var sourcesFile: File

    @Option(
        names = ["-o", "--output"],
        required = true,
        description = ["Index file to write."],
    )
    lateinit var output: File

    @Option(
        names = ["--model-id"],
        description = ["Model id. Derived from the manifest filename if omitted."],
    )
    var modelId: String? = null

    @Option(
        names = ["--title"],
        description = ["Model title, recorded as dct:title on the model."],
    )
    var title: String? = null

    override fun run() {
        val manifest = SourcesManifest.load(sourcesFile)
        val id = modelId ?: IndexWriter.modelIdFor(sourcesFile.nameWithoutExtension)
        val wrote = IndexWriter.writeIfAbsent(output, manifest.sources, id, title)
        println(
            if (wrote) "Wrote ${output.path} (model id '$id', ${manifest.sources.size} view(s))"
            else "${output.path} already exists and was left alone."
        )
    }
}
