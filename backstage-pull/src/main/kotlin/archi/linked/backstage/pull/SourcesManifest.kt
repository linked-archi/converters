package archi.linked.backstage.pull

import archi.linked.converter.core.DiagramsIndex
import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * The hand-authored list of repositories a catalog is collected from.
 *
 * This is the input to a pull and the only file a person maintains:
 *
 * ```yaml
 * defaults:
 *   ref: HEAD
 *   path: catalog-info.yaml
 * sources:
 *   - id: order-service
 *     group: orders
 *     repo: https://git.example.org/group/order-service
 *   - id: payment-service
 *     group: payments
 *     repo: https://git.example.org/group/payment-service
 *     ref: release-2026-08
 *     path: catalog/catalog-info.yaml
 * ```
 *
 * `id` names the file the pull writes and is the join key between the three artifacts — the working
 * tree, the source map and the catalog index. `group` is an output directory only; it does not reach
 * the graph. Everything else says where to read.
 *
 * ## Why the ref defaults to `HEAD`
 *
 * GitLab reads `HEAD` as "the default branch", so an entry does not have to name one. Naming a branch
 * per entry is possible and occasionally right — a service publishing its catalog from a release branch
 * — but `main` as a default would be wrong for every repository that calls it something else, and
 * guessing per repository would mean an extra request.
 *
 * ## Why the id is held to the index id pattern
 *
 * The id becomes a filename and, when `--write-index` generates one, a view id in a diagram index —
 * which becomes an unescaped IRI path segment. Validating here means a bad id fails the pull, naming
 * the manifest line, rather than failing the converter two steps later with the generated file as the
 * only evidence.
 */
data class SourcesManifest(val sources: List<Source>) {

    /**
     * One repository to read a descriptor from.
     *
     * @property id names the written file and joins the three artifacts
     * @property repo the repository, as a browsable URL — `https://git.example.org/group/project`
     * @property ref branch, tag or commit; `HEAD` means the default branch
     * @property path the descriptor's path inside [repo]
     * @property group an output subdirectory, or null to write flat
     */
    data class Source(
        val id: String,
        val repo: String,
        val ref: String,
        val path: String,
        val group: String? = null,
    ) {
        /** Where the pull writes this descriptor, relative to the output root. */
        val outputPath: String get() = if (group == null) "$id.yaml" else "$group/$id.yaml"
    }

    companion object {

        /** GitLab's own name for "the default branch", so a manifest need not know it. */
        const val DEFAULT_REF = "HEAD"

        /** Where Backstage documents a descriptor lives, and where it does in practice. */
        const val DEFAULT_PATH = "catalog-info.yaml"

        @Suppress("UNCHECKED_CAST")
        fun load(file: File): SourcesManifest {
            require(file.exists()) { "Sources manifest not found: ${file.absolutePath}" }
            val root = Yaml().load<Map<String, Any?>>(file.readText())
                ?: throw IllegalArgumentException("Sources manifest ${file.absolutePath} is empty.")

            val defaults = root["defaults"] as? Map<String, Any?> ?: emptyMap()
            val defaultRef = defaults["ref"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_REF
            val defaultPath = defaults["path"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_PATH

            val entries = root["sources"] as? List<Map<String, Any?>>
            require(entries != null) {
                "Sources manifest ${file.absolutePath} has no 'sources:' list."
            }
            require(entries.isNotEmpty()) {
                "Sources manifest ${file.absolutePath} lists no sources, so a pull would write " +
                    "nothing. Remove the file or add an entry rather than running a pull that " +
                    "silently produces an empty catalog."
            }

            val sources = entries.map { entry ->
                val id = entry["id"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException(
                        "An entry in ${file.absolutePath} has no 'id:'. The id names the file the " +
                            "pull writes, so it cannot be inferred from a repository URL — two " +
                            "repositories can publish descriptors with the same last path segment."
                    )
                require(DiagramsIndex.ID_PATTERN.matches(id)) {
                    "'$id' in ${file.absolutePath} cannot be an id: it becomes a filename and a view " +
                        "id in the generated index, which becomes an IRI path segment, so it must " +
                        "match ${DiagramsIndex.ID_PATTERN.pattern} — lowercase letters and digits, " +
                        "optionally with '-', '_' or '.'."
                }
                val repo = entry["repo"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException(
                        "Source '$id' in ${file.absolutePath} has no 'repo:'."
                    )
                val group = entry["group"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                require(group == null || DiagramsIndex.ID_PATTERN.matches(group)) {
                    "Group '$group' on source '$id' in ${file.absolutePath} becomes a directory " +
                        "name, so it is held to the same shape as an id: " +
                        "${DiagramsIndex.ID_PATTERN.pattern}."
                }
                Source(
                    id = id,
                    repo = repo,
                    ref = entry["ref"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: defaultRef,
                    path = entry["path"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: defaultPath,
                    group = group,
                )
            }

            val duplicateIds = sources.groupBy { it.id }.filterValues { it.size > 1 }
            require(duplicateIds.isEmpty()) {
                "Duplicate id(s) in ${file.absolutePath}: ${duplicateIds.keys.joinToString(", ")}. " +
                    "An id names the written file, so a repeat means one descriptor overwrites another."
            }
            // Two sources may legitimately share a repository — a monorepo publishing several
            // descriptors — so what must not repeat is the pair, not the repository.
            val duplicateTargets = sources
                .groupBy { Triple(it.repo, it.ref, it.path) }
                .filterValues { it.size > 1 }
            require(duplicateTargets.isEmpty()) {
                "Two sources in ${file.absolutePath} read the same file: " +
                    duplicateTargets.entries.joinToString(", ") { (target, dupes) ->
                        "${target.first} ${target.third} (ids: ${dupes.joinToString(", ") { it.id }})"
                    } +
                    ". That writes one descriptor twice under two ids, so the catalog holds every " +
                    "entity in it twice."
            }
            return SourcesManifest(sources)
        }
    }
}
