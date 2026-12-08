package archi.linked.backstage.pull

import archi.linked.converter.core.DiagramsIndex
import java.io.File

/**
 * Writes the catalog index `backstage2linkedarchi --diagrams-index` reads.
 *
 * The same format every other Linked.Archi converter uses — `model:` with `views:`, one view per file —
 * so nothing new has to be learned to publish a catalog, and `status:`, `architectureState:`, `links:`
 * and `data:` all work as documented for the other notations.
 *
 * Generated because the pull already knows which files it wrote. **Never overwritten**, because what the
 * pull does not know is the editorial part: the model id it should belong to, which entries are published,
 * which extension statements a team attaches. A regenerated index would discard exactly what the index
 * exists to hold. That is `leanix-pull`'s rule, and the reason it applies more strongly here is that a
 * catalog index has one entry per repository, so a team's edits accumulate across dozens of lines.
 *
 * Why one model with many views rather than one model per file: a Backstage catalog is one estate, and a
 * reference from one descriptor to an entity in another only resolves inside a single model. One view per
 * file keeps each descriptor separately selectable by `status:` while they share the model's namespace.
 *
 * @see <a href="../../../../../../../docs/architecture/diagram-index.md">Diagram index files</a>
 */
object IndexWriter {

    /**
     * Writes an index at [file] for [sources], unless [file] already exists.
     *
     * @param modelId the `arch:Model` every descriptor joins. Validated here rather than at use, because
     *   an invalid id written into an index fails later, in the converter, with the generated file as the
     *   only evidence.
     * @return true when a file was written, false when one was already there
     */
    fun writeIfAbsent(
        file: File,
        sources: List<SourcesManifest.Source>,
        modelId: String,
        title: String? = null,
    ): Boolean {
        require(DiagramsIndex.ID_PATTERN.matches(modelId)) {
            "'$modelId' cannot be a model id: it becomes an IRI path segment, so it must match " +
                "${DiagramsIndex.ID_PATTERN.pattern} — lowercase letters and digits, optionally with " +
                "'-', '_' or '.'."
        }
        if (file.exists()) return false

        file.absoluteFile.parentFile?.mkdirs()
        file.writeText(
            buildString {
                appendLine("# Catalog index for backstage2linkedarchi.")
                appendLine("#")
                appendLine("# Generated once by 'backstage-pull', then yours to edit: a later pull will")
                appendLine("# not overwrite it. Add status:, architectureState:, links: and data: here —")
                appendLine("# a catalog descriptor is Backstage's schema, so the index is the only route")
                appendLine("# for statements it has no field for.")
                appendLine("#")
                appendLine("# Where each descriptor came from is recorded separately, in the source map,")
                appendLine("# because a commit changes on every pull and this file must not.")
                appendLine("model:")
                appendLine("  id: $modelId")
                title?.let { appendLine("  title: \"${escape(it)}\"") }
                appendLine("views:")
                for (source in sources.sortedBy { it.id }) {
                    appendLine("  - id: ${source.id}")
                    appendLine("    file: ${source.outputPath}")
                    appendLine("    status: publish")
                }
            },
            Charsets.UTF_8,
        )
        return true
    }

    /**
     * A model id derived from [name], for the common case of one catalog.
     *
     * Lowercased and stripped of anything the id pattern refuses, because the name a team gives a catalog
     * is nearly a slug already. An empty result is refused rather than substituted: an id nobody can
     * recognise is worse than a question.
     */
    fun modelIdFor(name: String): String {
        val slug = name.trim().lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-')
        require(slug.isNotEmpty() && DiagramsIndex.ID_PATTERN.matches(slug)) {
            "No usable model id could be derived from '$name'. Pass --model-id."
        }
        return slug
    }

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")
}
