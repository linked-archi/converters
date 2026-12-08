package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import picocli.CommandLine.Command
import picocli.CommandLine.Option
import java.io.File

@Command(
    name = "write-index",
    mixinStandardHelpOptions = true,
    description = [
        "Write the fact sheet index leanix2linkedarchi reads, for an export that already exists.",
        "",
        "The same file 'pull --write-index' produces. An existing index is left alone: it holds the",
        "model id, the lifecycle state and any extension data someone decided on, none of which can",
        "be regenerated from an export.",
    ],
)
class WriteIndexCommand : Runnable {

    @Option(
        names = ["-e", "--export"],
        required = true,
        description = ["The export the index should point at."],
    )
    lateinit var export: File

    @Option(
        names = ["-o", "--output"],
        description = ["Index file to write. Default: factsheet-index.yaml beside the export."],
    )
    var output: File? = null

    @Option(
        names = ["--model-id"],
        required = true,
        description = [
            "Model id: the IRI namespace and the named graphs every fact sheet in the export " +
                "lands in. Lowercase letters and digits, optionally with '-', '_' or '.'."
        ],
    )
    lateinit var modelId: String

    @Option(names = ["--view-id"], description = ["View id inside the model (default: \${DEFAULT-VALUE})."])
    var viewId: String = IndexWriter.DEFAULT_VIEW_ID

    @Option(names = ["--title"], description = ["Model title."])
    var title: String? = null

    override fun run() {
        require(export.exists()) { "Export not found: ${export.absolutePath}" }
        val target = output ?: File(export.absoluteFile.parentFile, "factsheet-index.yaml")

        // Read straight back out of the export rather than asking for them again: the scope is
        // recorded there, and a description that disagreed with the file would be worse than none.
        val root = runCatching {
            Gson().fromJson(export.readText(), JsonObject::class.java)
        }.getOrNull()
        val types = root?.getAsJsonArray("factSheetTypes")
            ?.mapNotNull { it.takeIf { element -> element.isJsonPrimitive }?.asString }
            .orEmpty()
        val workspace = root?.getAsJsonObject("workspace")?.get("name")
            ?.takeIf { it.isJsonPrimitive }?.asString

        val written = IndexWriter.writeIfAbsent(
            file = target,
            exportFile = export,
            modelId = modelId,
            viewId = viewId,
            title = title ?: workspace?.let { "LeanIX — $it" },
            factSheetTypes = types,
        )
        println(
            if (written) "Wrote ${target.path} (model id '$modelId')"
            else "${target.path} already exists and was left alone."
        )
    }
}
