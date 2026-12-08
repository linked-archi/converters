package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Option
import java.io.File

@Command(
    name = "introspect",
    mixinStandardHelpOptions = true,
    description = [
        "Read a workspace's GraphQL schema and report the fact sheet types and relation fields it declares.",
        "",
        "Use this before the first pull. A LeanIX metamodel is configured per tenant, so the field names in",
        "the built-in configuration are the documented ones rather than yours — and a field that does not",
        "exist is a GraphQL error that fails the whole query for its type. Introspection reads what the API",
        "will actually accept.",
        "",
        "  leanix-pull introspect --subdomain acme -o config/leanix-pull.yml",
        "",
        "Then convert an export and run 'leanix2linkedarchi mapping-report' on it to see which of those",
        "relations reach a published LeanIX class and which fall back.",
    ],
)
class IntrospectCommand : Runnable {

    private val log = LoggerFactory.getLogger(IntrospectCommand::class.java)

    @Mixin
    var connection: ConnectionOptions = ConnectionOptions()

    @Option(
        names = ["-o", "--output"],
        description = [
            "Write a pull configuration for the types found. Never overwrites an existing file: a " +
                "configuration is edited after it is generated, and regenerating over the top would " +
                "discard that.",
        ],
    )
    var output: File? = null

    @Option(
        names = ["--type"],
        split = ",",
        description = ["Restrict the written configuration to these types. The report always covers all."],
    )
    var types: List<String> = emptyList()

    @Option(
        names = ["--schema"],
        description = [
            "Read a previously saved introspection response instead of calling the API. For working " +
                "offline, and for reviewing what a workspace looked like at a point in time.",
        ],
    )
    var schemaFile: File? = null

    @Option(
        names = ["--save-schema"],
        description = ["Save the raw introspection response, for offline reuse with --schema."],
    )
    var saveSchema: File? = null

    override fun run() {
        val data = schemaFile?.let { file ->
            require(file.exists()) { "Schema file not found: ${file.absolutePath}" }
            val root = Gson().fromJson(file.readText(), JsonObject::class.java)
                ?: throw IllegalArgumentException("${file.name} is not a JSON object.")
            // Accept either a full GraphQL response or just its data object, since --save-schema writes the
            // latter and a hand-captured response is usually the former.
            root.getAsJsonObject("data") ?: root
        } ?: fetchSchema()

        saveSchema?.let { file ->
            file.parentFile?.mkdirs()
            file.writeText(GsonBuilder().setPrettyPrinting().create().toJson(data) + "\n", Charsets.UTF_8)
            println("Saved the introspection response to ${file.path}")
        }

        val factSheetTypes = SchemaIntrospection.factSheetTypes(data)

        if (factSheetTypes.isEmpty()) {
            // Reported rather than written as an empty configuration: an empty file looks like a workspace
            // with no fact sheets, which is not what happened.
            val message = "No type in this schema implements ${SchemaIntrospection.FACT_SHEET_INTERFACE}, " +
                "so no fact sheet type could be identified. Either introspection is restricted on this " +
                "endpoint, or this schema names that interface differently — run with --save-schema and " +
                "look for the interface the fact sheet types share."
            log.warn(message)
            System.err.println("[WARN] $message")
            return
        }

        report(factSheetTypes)

        output?.let { file ->
            val written = ConfigWriter.writeIfAbsent(
                file = file,
                types = factSheetTypes,
                workspace = connection.subdomain.trim(),
                selected = types,
            )
            println(
                if (written) "Wrote ${file.path} — review the field selections, then pull with --config."
                else "${file.path} already exists and was left alone."
            )
        }
    }

    /** The `data` object of an introspection query against the workspace. */
    private fun fetchSchema(): JsonObject {
        val endpoints = connection.endpoints()
        val token = connection.token()
        log.info("Introspecting {}", endpoints.graphQlUrl)
        val client = GraphQlClient(
            endpoints = endpoints,
            accessToken = LeanIxAuth.accessToken(endpoints, token),
            onRetry = { System.err.println("[WARN] $it") },
        )
        return client.execute(SchemaIntrospection.QUERY)
    }

    /**
     * What the workspace declares, in the order a reader needs it.
     *
     * The relation fields are printed in full and the scalar fields only counted, which matches what the
     * generated configuration does and for the same reason: relations are what a missing name costs an edge,
     * while scalars are a menu to choose from.
     */
    private fun report(types: List<SchemaIntrospection.FactSheetType>) {
        println("${types.size} fact sheet type(s) declared by this workspace:")
        println()
        for (type in types) {
            val lifecycle = if (type.hasLifecycle) ", lifecycle" else ""
            println("  ${type.name}  (${type.scalarFields.size} scalar field(s)$lifecycle)")
            if (type.relationFields.isEmpty()) {
                println("      no relation fields")
            } else {
                type.relationFields.forEach { println("      $it") }
            }
        }
        println()

        val relationTotal = types.sumOf { it.relationFields.size }
        println(
            "${types.size} type(s), $relationTotal relation field(s). Field and relation names are " +
                "per workspace, so these are the authoritative ones — not the built-in defaults."
        )
    }
}
