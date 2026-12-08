package archi.linked.leanix.pull

import org.slf4j.LoggerFactory
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Option
import java.io.File
import java.time.Instant

@Command(
    name = "pull-diagrams",
    mixinStandardHelpOptions = true,
    description = [
        // The first line is what the parent command's subcommand list shows, so it has to stand alone.
        "Read LeanIX diagrams into a canonical export, which becomes arch:View resources.",
        "",
        "A separate command from 'pull', and a separate file, because a diagram is a different kind of",
        "thing from an inventory. The inventory answers \"what is in the workspace\"; a diagram answers",
        "\"what did somebody choose to show\". They come from different halves of the API — fact sheets",
        "over GraphQL, diagrams over REST — and they change on different clocks, since a diagram moves",
        "when a person drags a box.",
        "",
        "  leanix-pull pull-diagrams --subdomain acme \\",
        "    -o models/leanix/diagrams.json --write-index",
        "",
        "Then convert both together, so the views land on the elements they show:",
        "",
        "  leanix2linkedarchi convert models/leanix/factsheets.json \\",
        "    --diagrams-export models/leanix/diagrams.json ...",
        "",
        "What a diagram's layout looks like inside is not documented by SAP — upstream says only that",
        "the 'state' attribute holds the layout and filters, and that its content varies by bookmark",
        "type. So the fact sheets a diagram shows are *discovered* rather than parsed, and this command",
        "reports per diagram how that went instead of quietly writing an empty one. Geometry and",
        "connectors are not read at all; see the docs for why guessing them would be worse than",
        "omitting them.",
    ],
)
class PullDiagramsCommand : Runnable {

    private val log = LoggerFactory.getLogger(PullDiagramsCommand::class.java)

    @Mixin
    var connection: ConnectionOptions = ConnectionOptions()

    @Option(
        names = ["-o", "--output"],
        required = true,
        description = ["Diagram export file to write, e.g. models/leanix/diagrams.json."],
    )
    lateinit var output: File

    @Option(
        names = ["--bookmark-type"],
        description = [
            "Which bookmark type to fetch (default: \${DEFAULT-VALUE}). VISUALIZER is what LeanIX " +
                "calls a diagram; the same endpoint also serves saved searches, reports and " +
                "dashboards, which are not views and are not converted.",
        ],
    )
    var bookmarkType: String = LeanIxDiagramExport.BOOKMARK_TYPE_DIAGRAM

    @Option(
        names = ["--page-size"],
        description = ["Bookmarks per request (default: \${DEFAULT-VALUE})."],
    )
    var pageSize: Int = DiagramPull.DEFAULT_PAGE_SIZE

    @Option(
        names = ["--retain-state"],
        description = [
            "Keep each diagram's raw 'state' blob in the export. Off by default: it is a layout, so " +
                "it changes whenever somebody nudges a box, and a committed export full of " +
                "coordinates stops being reviewable as a diff. Switch it on to investigate a diagram " +
                "whose contents were not recognised, or to keep the material for a later release that " +
                "can read layouts.",
        ],
    )
    var retainState: Boolean = false

    @Option(
        names = ["--write-index"],
        description = [
            "Also write the diagram index leanix2linkedarchi reads, beside the export, if it is not " +
                "already there. That is where each diagram's viewpoint is declared — it cannot be " +
                "inferred, since two published LeanIX viewpoints cover identical concept sets. An " +
                "existing index is never overwritten.",
        ],
    )
    var writeIndex: Boolean = false

    @Option(
        names = ["--index-file"],
        description = ["Where --write-index writes. Default: diagram-index.yaml beside the export."],
    )
    var indexFile: File? = null

    @Option(
        names = ["--fail-on-empty"],
        description = [
            "Exit 1 when no diagram yielded a single fact sheet reference. For a pipeline that should " +
                "notice the layout format having moved, rather than publishing a set of empty views.",
        ],
    )
    var failOnEmpty: Boolean = false

    override fun run() {
        val endpoints = connection.endpoints()
        val token = connection.token()

        log.info("Pulling {} bookmarks from {}", bookmarkType, endpoints.bookmarksUrl)

        val report: (String) -> Unit = { System.err.println("[WARN] $it") }
        val client = PathfinderRestClient(
            accessToken = LeanIxAuth.accessToken(endpoints, token),
            onRetry = report,
        )

        val diagrams = DiagramPull(
            client = client,
            endpoints = endpoints,
            pageSize = pageSize,
            retainState = retainState,
            report = report,
        ).pull(bookmarkType)

        val export = LeanIxDiagramExport(
            exportedAt = Instant.now().toString(),
            workspace = LeanIxExport.Workspace(
                name = connection.subdomain.trim(),
                url = endpoints.workspaceUrl,
            ),
            bookmarkType = bookmarkType,
            diagrams = diagrams,
        )
        export.writeTo(output)

        val withMembers = diagrams.count { it.factSheetIds.isNotEmpty() }
        val references = diagrams.sumOf { it.factSheetIds.size }
        println(
            "Wrote ${diagrams.size} diagram(s) to ${output.path} " +
                "($withMembers with fact sheet references, $references reference(s) in total)"
        )
        log.info(
            "Wrote {} diagram(s) to {} ({} with references, {} references)",
            diagrams.size, output.path, withMembers, references,
        )

        if (writeIndex) {
            val target = indexFile ?: File(output.absoluteFile.parentFile, "diagram-index.yaml")
            val written = DiagramIndexWriter.writeIfAbsent(target, output, diagrams)
            println(
                if (written) {
                    "Wrote ${target.path} — fill in 'viewpoint:' for each diagram you want typed."
                } else {
                    "${target.path} already exists and was left alone."
                }
            )
        }

        // Nothing found anywhere is the case worth failing on, and it is distinguishable from a
        // workspace with no diagrams: that one produces no records at all.
        if (diagrams.isNotEmpty() && withMembers == 0) {
            val message = "None of the ${diagrams.size} diagram(s) yielded a fact sheet reference. " +
                "Either every diagram is empty, or the layout format has moved and none of them will " +
                "become a view with members. Re-run with --retain-state and check what the state " +
                "actually holds."
            log.warn(message)
            report(message)
            require(!failOnEmpty) { message }
        }
    }
}
