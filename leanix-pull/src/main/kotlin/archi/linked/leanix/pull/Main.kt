package archi.linked.leanix.pull

import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.cli.ManifestVersionProvider
import picocli.CommandLine.Command
import kotlin.system.exitProcess

/**
 * Reads a LeanIX workspace and writes a canonical export. Converts nothing.
 *
 * Fetching is a separate tool from converting on purpose, and the separation is the design rather than
 * a packaging detail:
 *
 *  - **Different failure modes.** A pull fails on credentials, rate limits and a workspace someone
 *    reshaped. A conversion fails on the data. Bundled together, a token that expired at 03:00 looks
 *    like a broken graph.
 *  - **Different cadence.** The workspace is authoritative and changes continuously; the graph is
 *    published on a schedule. A file between them is where that difference is allowed to exist.
 *  - **Reproducibility.** `leanix2linkedarchi` reads a file, so the same input gives the same graph
 *    today and in six months. A converter that called the API could never say that.
 *  - **Reviewability.** The export is committed, so a change to the inventory arrives as a diff
 *    somebody can read, before it becomes triples.
 *
 * The same seam is what makes webhooks a later addition rather than a rewrite: a push tells this tool
 * that a pull is due (`ingest-webhook`, `pull --if-pending`), and nothing downstream changes.
 */
@Command(
    name = "leanix-pull",
    mixinStandardHelpOptions = true,
    versionProvider = ManifestVersionProvider::class,
    description = [
        "Pulls LeanIX fact sheets over the GraphQL API into a canonical export, for " +
            "leanix2linkedarchi to convert. 'pull-diagrams' does the same for diagrams, which come " +
            "from the REST API and become arch:View resources.",
    ],
    subcommands = [
        IntrospectCommand::class,
        PullCommand::class,
        PullDiagramsCommand::class,
        PrintQueryCommand::class,
        WriteIndexCommand::class,
        IngestWebhookCommand::class,
    ],
)
class App

fun main(args: Array<String>) {
    exitProcess(CliRunner.run(App(), args))
}
