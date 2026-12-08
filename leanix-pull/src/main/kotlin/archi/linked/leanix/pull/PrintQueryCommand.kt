package archi.linked.leanix.pull

import picocli.CommandLine.Command
import picocli.CommandLine.Option
import java.io.File

@Command(
    name = "print-query",
    mixinStandardHelpOptions = true,
    description = [
        "Print the GraphQL queries a pull would send, without sending them.",
        "",
        "Fact sheet types, fields and relation field names are defined per workspace, so the only",
        "authority on whether a query is right is the workspace itself. Paste the output into",
        "GraphiQL (Administration > Developers > Tools) to find out before a pull does.",
    ],
)
class PrintQueryCommand : Runnable {

    @Option(
        names = ["--type"],
        split = ",",
        description = ["Fact sheet type, repeatable or comma-separated. Defaults to the built-in set."],
    )
    var types: List<String> = emptyList()

    @Option(names = ["--config"], description = ["Pull configuration YAML."])
    var configFile: File? = null

    override fun run() {
        val config = PullConfig.loadOrDefaults(configFile).onlyTypes(types).validated()
        config.types.forEachIndexed { position, type ->
            if (position > 0) println()
            println("# ── ${type.name} ─────────────────────────────────────────────")
            println("# variables: { \"first\": ${config.pageSize}, \"after\": null }")
            println(FactSheetQuery.of(config, type))
        }
    }
}
