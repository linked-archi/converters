package archi.linked.converter.core

import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * Where each input file came from, when it did not come from the repository doing the converting.
 *
 * ## Why this exists
 *
 * `--git-provenance auto` asks git about the working tree, which is the right answer for five of the
 * six converters: their input is committed beside the model, so the repository being converted *is*
 * the repository the file came from. It is never the right answer for a **pulled** input. A pipeline
 * that fetches `catalog-info.yaml` from forty-four repositories into an ignored working tree and
 * converts them there has forty-four source repositories and forty-four commits, and the commit of
 * the pipeline's own repository describes none of them. Composing a forge URL from it produces a link
 * to a path that repository has never held at any commit.
 *
 * Only the puller knows the answer, because only the puller made the request. So it writes it down,
 * and the converter reads it: `--source-map`.
 *
 * ## The format
 *
 * ```yaml
 * backstageCatalogSources: "1"
 * pulledAt: 2026-08-21T09:12:33Z
 * catalogs:
 *   - file: catalogs/orders/order-service.yaml
 *     repo: https://git.example.org/group/order-service
 *     ref: main
 *     commit: 4f2c1ab8e0d1c2b3a4958677889900aabbccddee
 *     path: catalog-info.yaml
 *     blobUrl: https://git.example.org/group/order-service/-/blob/4f2c1ab8e0/catalog-info.yaml
 *     contentSha256: 4c294617b60715c1d218e61164a3abd4808a4284cbc30e6728a01ad9aada4481
 * ```
 *
 * `file` is where the puller wrote it, relative to the map, and is what a converter matches its input
 * against. Everything else describes where it was read from: `path` is the path inside `repo`, not
 * inside the working tree, and it is what `dct:source` and the blob URL are built from.
 *
 * ## Why this is a second file, and not the diagram index
 *
 * The diagram index holds editorial decisions — model id, lifecycle state, extension statements — and
 * is written once and then owned by whoever maintains it. A commit changes on every pull, so it cannot
 * live in a file a pull must not overwrite. The two artifacts have opposite ownership, so they are two
 * files: this one is machine-owned and rewritten, the index is hand-owned and left alone.
 *
 * See [ConversionProvenance.SourceRef], which is what an entry becomes, and
 * [ADR 0008](../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md).
 */
data class SourceMap(
    /** Entries by their `file:` value, normalised the way [DiagramsIndex] normalises a path. */
    private val byPath: Map<String, Entry>,
    /** The directory `file:` values resolve against — where the map itself sits. */
    private val root: File,
) {

    /**
     * One pulled file: where it landed, and where it came from.
     *
     * @property file the path the puller wrote, relative to the map
     * @property repo the repository it was read from, as a browsable URL
     * @property ref the branch, tag or commit that was asked for
     * @property commit the commit the content is from. The commit that last modified the file, not the
     *   head of [ref]: a ref head moves on every unrelated push, which would rewrite this file — and
     *   every provenance IRI derived from it — when nothing about the catalog had changed.
     * @property path the path inside [repo], which is what identifies the file upstream
     * @property blobUrl the file at [commit] on the forge
     * @property contentSha256 the content hash, so a re-pull can tell an unchanged file from a
     *   rewritten one without reading the working tree
     * @property committedAt ISO-8601 timestamp of [commit], when the forge supplied one
     * @property authorName the commit author's display name, for a human to read
     * @property authorEmail the commit author's address, which is what identifies them across renames
     *   and across repositories — see [ConversionProvenance.SourceCommit.authorEmail]. Optional, so a
     *   map written before this field existed still reads.
     */
    data class Entry(
        val file: String,
        val repo: String,
        val ref: String,
        val commit: String,
        val path: String,
        val blobUrl: String? = null,
        val contentSha256: String? = null,
        val committedAt: String? = null,
        val authorName: String? = null,
        val authorEmail: String? = null,
    ) {
        /**
         * This entry as the pair a converter needs: where the file sits, and the commit it is from.
         *
         * [ConversionProvenance.SourceRef.repoRelativePath] is [path] — the path inside the source
         * repository, not inside the working tree the pull wrote. That is the point of the whole
         * mechanism: `dct:source` should name the file where a reader can go and find it.
         *
         * [ConversionProvenance.SourceRef.repoUrl] is [repo], and it is the half that used to be
         * missing. [path] names the file *within* its repository, so for a Backstage catalog it is
         * `catalog-info.yaml` for every entry in the map — true, and on its own it identifies nothing.
         * [repo] was already held here and reached output only as a URL prefix for [commitUrl] and
         * `projectUrl`, never as a statement about the file.
         */
        fun sourceRef(fileName: String): ConversionProvenance.SourceRef =
            ConversionProvenance.SourceRef(
                fileName = fileName,
                repoRelativePath = path,
                blobUrl = blobUrl,
                repoUrl = repo.trimEnd('/'),
                contentSha256 = contentSha256,
                commit = ConversionProvenance.SourceCommit(
                    sha = commit,
                    committedAt = committedAt,
                    authorName = authorName,
                    authorEmail = authorEmail,
                    commitUrl = commitUrl(),
                    // Neither is derivable here, and neither is needed: the path and the blob URL are
                    // recorded rather than composed, so nothing has to locate a working tree.
                    repoRoot = null,
                    projectUrl = repo.trimEnd('/'),
                ),
            )

        /** The commit on the forge, in the shape GitLab uses. Null when [repo] is not a URL. */
        private fun commitUrl(): String? =
            repo.trimEnd('/').takeIf { it.startsWith("http") }?.let { "$it/-/commit/$commit" }
    }

    /** The entry for [inputFile], or null when the map does not mention it. */
    fun entryFor(inputFile: File): Entry? = byPath[key(inputFile)]

    /** Whether this map describes anything at all. */
    val isEmpty: Boolean get() = byPath.isEmpty()

    /** How many files it describes. */
    val size: Int get() = byPath.size

    /**
     * [inputFile] as a lookup key: relative to [root] where it sits under it, else its name.
     *
     * The same reduction [DiagramsIndex] applies, and for the same reason — a command may be handed
     * `./catalogs/a.yaml`, `catalogs/a.yaml` or an absolute path for one file, and all three have to
     * find the same entry.
     */
    private fun key(inputFile: File): String {
        val rootPath = root.absoluteFile.normalize().toPath()
        val filePath = inputFile.absoluteFile.normalize().toPath()
        return if (filePath.startsWith(rootPath)) {
            normalise(rootPath.relativize(filePath).joinToString("/") { it.toString() })
        } else {
            normalise(inputFile.name)
        }
    }

    companion object {

        /** The format marker, so a reader can refuse a file from a future version. */
        const val FORMAT_KEY = "backstageCatalogSources"

        /** The version this release writes and reads. */
        const val FORMAT_VERSION = "1"

        /** A map describing nothing, for a run that was given none. */
        fun empty(): SourceMap = SourceMap(emptyMap(), File("."))

        /**
         * Reads [file], or returns [empty] when [file] is null.
         *
         * Every field of an entry except `blobUrl`, `contentSha256`, `committedAt`, `authorName` and
         * `authorEmail` is
         * required. A half-filled entry is refused rather than defaulted: the point of the file is to
         * say where something came from, and an entry that cannot is worse than an absent one, because
         * a converter would silently fall back to the working tree and produce exactly the wrong
         * attribution this mechanism exists to prevent.
         */
        @Suppress("UNCHECKED_CAST")
        fun load(file: File?): SourceMap {
            if (file == null) return empty()
            require(file.exists()) { "Source map not found: ${file.absolutePath}" }

            val root = Yaml().load<Map<String, Any?>>(file.readText()) ?: return empty()

            val declared = root[FORMAT_KEY]?.toString()?.trim()
            require(declared == null || declared == FORMAT_VERSION) {
                "Source map ${file.absolutePath} declares $FORMAT_KEY '$declared', and this release " +
                    "reads '$FORMAT_VERSION'. Re-run the pull with a matching version rather than " +
                    "converting a file whose meaning may have changed."
            }

            val catalogs = root["catalogs"] as? List<Map<String, Any?>>
            require(catalogs != null) {
                "Source map ${file.absolutePath} has no 'catalogs:' list. An empty map is written as " +
                    "'catalogs: []'."
            }

            val parent = file.absoluteFile.parentFile ?: File(".")
            val entries = catalogs.map { entry -> readEntry(entry, file) }
            val duplicates = entries.groupBy { normalise(it.file) }.filterValues { it.size > 1 }
            require(duplicates.isEmpty()) {
                "Source map ${file.absolutePath} describes the same file more than once: " +
                    duplicates.keys.joinToString(", ") +
                    ". One file has one origin, so a repeat is a pull that wrote two entries for it."
            }
            return SourceMap(entries.associateBy { normalise(it.file) }, parent)
        }

        private fun readEntry(entry: Map<String, Any?>, source: File): Entry {
            fun required(field: String): String =
                entry[field]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException(
                        "An entry in ${source.absolutePath} has no '$field:'" +
                            (entry["file"]?.let { " (file: $it)" } ?: "") +
                            ". Every entry needs file, repo, ref, commit and path — an entry that " +
                            "cannot say where a file came from is worse than no entry, because the " +
                            "converter would fall back to its own repository."
                    )

            fun optional(field: String): String? =
                entry[field]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

            return Entry(
                file = required("file"),
                repo = required("repo"),
                ref = required("ref"),
                commit = required("commit"),
                path = required("path"),
                blobUrl = optional("blobUrl"),
                contentSha256 = optional("contentSha256"),
                committedAt = optional("committedAt"),
                authorName = optional("authorName"),
                authorEmail = optional("authorEmail"),
            )
        }

        /** A path reduced to one spelling: `/` separators, no `./`, no trailing slash. */
        private fun normalise(path: String): String =
            path.replace('\\', '/')
                .removePrefix("./")
                .trim('/')
                .split('/')
                .filter { it.isNotEmpty() && it != "." }
                .joinToString("/")
    }
}
