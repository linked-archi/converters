package archi.linked.backstage.pull

import archi.linked.converter.core.SourceMap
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
        "Fetch each catalog descriptor a manifest names, and record the commit it came from.",
        "",
        "Writes two things. The descriptors, into --output, which is a working tree meant to be",
        "gitignored: it is a copy of somebody else's files. And a source map beside them, which is",
        "meant to be committed — it is the only record of which repository and commit each",
        "descriptor came from, and nothing downstream can reconstruct it.",
        "",
        "  backstage-pull pull --sources catalogs/sources.yaml -o catalogs \\",
        "    --write-index --model-id service-catalog",
        "",
        "Then convert, passing the map so provenance names the upstream repository rather than",
        "this one:",
        "",
        "  backstage2linkedarchi convert catalogs --base-iri https://example.org/la/ \\",
        "    --source-map catalogs/catalog-sources.yaml -o out/backstage.trig",
    ],
)
class PullCommand : Runnable {

    private val log = LoggerFactory.getLogger(PullCommand::class.java)

    @Option(
        names = ["--sources"],
        required = true,
        description = ["Sources manifest: the repositories to read descriptors from."],
    )
    lateinit var sourcesFile: File

    @Option(
        names = ["-o", "--output"],
        required = true,
        description = [
            "Directory to write the descriptors into. Gitignore it: these are copies of files other " +
                "repositories own, and committing them would make this repository a second, stale " +
                "source of truth for them.",
        ],
    )
    lateinit var output: File

    @Option(
        names = ["--source-map"],
        description = [
            "Where to write the source map. Default: catalog-sources.yaml inside --output. Commit " +
                "this one — it is what backstage2linkedarchi reads to say where an entity came from.",
        ],
    )
    var sourceMapFile: File? = null

    @Option(
        names = ["--write-index"],
        description = [
            "Also write the catalog index backstage2linkedarchi reads, if it is not already there. " +
                "An existing index is never overwritten: it holds editorial decisions a pull knows " +
                "nothing about.",
        ],
    )
    var writeIndex: Boolean = false

    @Option(
        names = ["--index-file"],
        description = ["Where --write-index writes. Default: catalog-index.yaml inside --output."],
    )
    var indexFile: File? = null

    @Option(
        names = ["--model-id"],
        description = [
            "Model id for the generated index. Required with --write-index unless the manifest is " +
                "named after the catalog, in which case the filename is used.",
        ],
    )
    var modelId: String? = null

    @Option(
        names = ["--allow-missing"],
        description = [
            "Treat a repository with no descriptor as expected rather than as a failure. A partial " +
                "Backstage rollout is the ordinary case; without this, the run reports how many were " +
                "missing and exits non-zero so a pipeline notices the first time.",
        ],
    )
    var allowMissing: Boolean = false

    @Mixin
    var connection: ConnectionOptions = ConnectionOptions()

    override fun run() {
        val manifest = SourcesManifest.load(sourcesFile)
        val token = connection.resolveToken()
        val baseUrl = connection.gitlabUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: GitLabFileClient.instanceUrl(manifest.sources.first().repo)

        // Every source must be on the instance being talked to. Checked before any request, because
        // reading project `group/app` from the wrong host either 404s — reported as "no descriptor",
        // which is a lie — or, worse, finds a different project of the same name.
        val foreign = manifest.sources.filterNot {
            GitLabFileClient.instanceUrl(it.repo).equals(baseUrl, ignoreCase = true)
        }
        require(foreign.isEmpty()) {
            "${foreign.size} source(s) are not on $baseUrl: " +
                foreign.take(5).joinToString(", ") { "${it.id} (${it.repo})" } +
                ". One pull reads one instance. Split the manifest, or pass --gitlab-url."
        }

        log.info("Reading {} descriptor(s) from {}", manifest.sources.size, baseUrl)
        val client = GitLabFileClient(baseUrl, token) { System.err.println("[WARN] $it") }

        val entries = mutableListOf<SourceMap.Entry>()
        val missing = mutableListOf<SourcesManifest.Source>()
        val written = mutableListOf<SourcesManifest.Source>()

        for (source in manifest.sources) {
            val fetched = client.fetch(source.repo, source.path, source.ref)
            if (fetched == null) {
                missing += source
                log.info("No {} in {} at {}", source.path, source.repo, source.ref)
                continue
            }
            val target = File(output, source.outputPath)
            target.absoluteFile.parentFile?.mkdirs()
            target.writeText(fetched.content, Charsets.UTF_8)

            entries += SourceMap.Entry(
                file = source.outputPath,
                repo = source.repo.trimEnd('/'),
                ref = source.ref,
                commit = fetched.commit,
                path = fetched.filePath,
                blobUrl = SourceMapWriter.blobUrl(source.repo, fetched.commit, fetched.filePath),
                contentSha256 = fetched.contentSha256,
                committedAt = fetched.committedAt,
                authorName = fetched.authorName,
                authorEmail = fetched.authorEmail,
            )
            written += source
            log.info("Wrote {} from {} at {}", target.path, source.repo, fetched.commit.take(8))
        }

        val mapTarget = sourceMapFile ?: File(output, DEFAULT_SOURCE_MAP)
        SourceMapWriter.write(mapTarget, entries, Instant.now().toString())

        println("Wrote ${written.size} descriptor(s) to ${output.path}")
        println("Wrote ${mapTarget.path} (${entries.size} source(s))")

        if (writeIndex) {
            val target = indexFile ?: File(output, DEFAULT_INDEX)
            val id = modelId ?: IndexWriter.modelIdFor(sourcesFile.nameWithoutExtension)
            // Only the descriptors that arrived: an index entry for a file that is not there selects
            // nothing and makes the converter report a missing input on every run.
            val wrote = IndexWriter.writeIfAbsent(target, written, id, title = null)
            println(
                if (wrote) "Wrote ${target.path} (model id '$id')"
                else "${target.path} already exists and was left alone."
            )
        }

        if (missing.isNotEmpty()) {
            val listed = missing.joinToString(", ") { "${it.id} (${it.repo})" }
            val message = "${missing.size} of ${manifest.sources.size} source(s) have no " +
                "descriptor at the path and ref the manifest names: $listed"
            log.warn(message)
            System.err.println("[WARN] $message")
            // Non-zero unless asked otherwise. A catalog silently missing a quarter of the estate
            // looks exactly like a catalog that is complete, and the graph cannot show the difference.
            require(allowMissing) {
                "$message. Fix the manifest, or pass --allow-missing if a partial rollout is expected."
            }
        }
    }

    companion object {
        /** Written beside the descriptors, and meant to be committed. */
        const val DEFAULT_SOURCE_MAP = "catalog-sources.yaml"

        /** Written beside them too, once, and then owned by whoever edits it. */
        const val DEFAULT_INDEX = "catalog-index.yaml"
    }
}
