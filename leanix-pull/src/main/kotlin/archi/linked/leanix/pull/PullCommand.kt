package archi.linked.leanix.pull

import org.slf4j.LoggerFactory
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Option
import java.io.File
import java.time.Instant

@Command(
    name = "pull",
    mixinStandardHelpOptions = true,
    description = [
        "Read fact sheets from a LeanIX workspace over GraphQL and write a canonical export.",
        "",
        "Nothing is converted here. The export is a plain JSON file, meant to be committed:",
        "reviewing the diff of an inventory is how a change to it becomes visible, and a",
        "conversion that reads a file is reproducible in a way that one calling an API is not.",
        "",
        "Start with a subset. --type takes the fact sheet types the workspace's own data model",
        "declares, so a first run can be capabilities, applications and interfaces alone:",
        "",
        "  leanix-pull pull --subdomain acme \\",
        "    --type BusinessCapability,Application,Interface \\",
        "    -o models/leanix/factsheets.json --write-index",
    ],
)
class PullCommand : Runnable {

    private val log = LoggerFactory.getLogger(PullCommand::class.java)

    @Mixin
    var connection: ConnectionOptions = ConnectionOptions()

    @Option(
        names = ["-o", "--output"],
        required = true,
        description = ["Export file to write, e.g. models/leanix/factsheets.json."],
    )
    lateinit var output: File

    @Option(
        names = ["--type"],
        split = ",",
        description = [
            "Fact sheet type to pull, repeatable or comma-separated: Application, " +
                "BusinessCapability, Interface, ITComponent, or whatever this workspace declares. " +
                "Defaults to the four out-of-the-box types the built-in configuration covers."
        ],
    )
    var types: List<String> = emptyList()

    @Option(
        names = ["--config"],
        description = [
            "Pull configuration YAML: which fields and relation fields to request per type. " +
                "Needed for a workspace with custom types or renamed fields."
        ],
    )
    var configFile: File? = null

    @Option(
        names = ["--page-size"],
        description = [
            "Fact sheets per request (default: \${DEFAULT-VALUE}, maximum " +
                "${PullConfig.MAX_PAGE_SIZE}). The API caps one query at 15,000 edges."
        ],
    )
    var pageSize: Int = PullConfig.DEFAULT_PAGE_SIZE

    @Option(
        names = ["--write-index"],
        description = [
            "Also write the fact sheet index leanix2linkedarchi reads, beside the export, if it " +
                "is not already there. An existing index is never overwritten — it holds editorial " +
                "decisions the pull knows nothing about."
        ],
    )
    var writeIndex: Boolean = false

    @Option(
        names = ["--index-file"],
        description = ["Where --write-index writes. Default: factsheet-index.yaml beside the export."],
    )
    var indexFile: File? = null

    @Option(
        names = ["--model-id"],
        description = [
            "Model id for the generated index. Default: leanix-<workspace>. One export is one " +
                "model, so every fact sheet in it shares this IRI namespace."
        ],
    )
    var modelId: String? = null

    @Option(
        names = ["--if-pending"],
        description = [
            "Pull only when this webhook queue file records a change, and clear it afterwards. " +
                "For a scheduled job that should stay quiet while the workspace is unchanged. " +
                "See 'ingest-webhook'."
        ],
    )
    var pendingFile: File? = null

    override fun run() {
        val pending = pendingFile?.let { WebhookQueue.read(it) }
        if (pendingFile != null && pending!!.isEmpty()) {
            val message = "No change recorded in ${pendingFile!!.name}; nothing to pull."
            log.info(message)
            println(message)
            return
        }
        pending?.let {
            log.info(
                "{} change(s) recorded since the last pull: {}",
                it.size,
                it.mapNotNull { change -> change.event }.distinct().joinToString(", "),
            )
        }

        val config = PullConfig.loadOrDefaults(configFile)
            .let { if (pageSize != PullConfig.DEFAULT_PAGE_SIZE) it.copy(pageSize = pageSize) else it }
            .onlyTypes(types)
            .validated()

        val endpoints = connection.endpoints()
        val token = connection.token()

        log.info(
            "Pulling {} from {}",
            config.types.joinToString(", ") { it.name },
            endpoints.graphQlUrl,
        )

        val client = GraphQlClient(
            endpoints = endpoints,
            accessToken = LeanIxAuth.accessToken(endpoints, token),
            onRetry = { System.err.println("[WARN] $it") },
        )

        val results = FactSheetPull(client, config) { log.info(it) }.run()

        val export = LeanIxExport(
            exportedAt = Instant.now().toString(),
            workspace = LeanIxExport.Workspace(
                name = connection.subdomain.trim(),
                url = endpoints.workspaceUrl,
            ),
            factSheetTypes = results.map { it.type },
            factSheets = results.flatMap { it.records },
        )
        export.writeTo(output)

        val summary = results.joinToString(", ") { "${it.type}=${it.records.size}" }
        println("Wrote ${export.factSheets.size} fact sheet(s) to ${output.path} ($summary)")
        log.info("Wrote {} fact sheet(s) to {} ({})", export.factSheets.size, output.path, summary)

        if (writeIndex) {
            val target = indexFile ?: File(output.absoluteFile.parentFile, "factsheet-index.yaml")
            val id = modelId ?: IndexWriter.modelIdFor(connection.subdomain)
            val written = IndexWriter.writeIfAbsent(
                file = target,
                exportFile = output,
                modelId = id,
                title = "LeanIX — ${connection.subdomain.trim()}",
                factSheetTypes = export.factSheetTypes,
            )
            println(
                if (written) "Wrote ${target.path} (model id '$id')"
                else "${target.path} already exists and was left alone."
            )
        }

        // Only now, with the export on disk: a queue cleared before a successful write would lose
        // the record of why the next pull was due.
        pendingFile?.let { WebhookQueue.clear(it) }
    }
}
