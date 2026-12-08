package archi.linked.leanix.pull

import archi.linked.converter.core.DiagramsIndex
import java.io.File

/**
 * Writes the fact sheet index the converter reads.
 *
 * The index is the same format every other Linked.Archi converter uses — `model:` with `views:`, one
 * view per file — so nothing new has to be learned to publish a LeanIX export, and `status:`,
 * `architectureState:`, `links:` and `data:` all work as documented for the other notations.
 *
 * It is generated rather than hand-written because the pull already knows the two things the index
 * needs: which file was written, and what was in it. What the pull does **not** know is the editorial
 * part — the model id, the lifecycle state, the extension links — so an existing file is never
 * overwritten. A regenerated index would silently discard whatever a team had added to it, which is
 * the one thing the index exists to hold.
 *
 * @see <a href="../../../../../../../docs/architecture/diagram-index.md">Diagram index files</a>
 */
object IndexWriter {

    /**
     * Writes an index at [file] for an export at [exportFile], unless [file] already exists.
     *
     * @param modelId the `arch:Model` the export becomes. Validated here rather than at use, because
     *   an invalid id written into an index fails later, in the converter, with the index as the
     *   thing to go and fix.
     * @param viewId the view id inside the model
     * @param title model title, normally the workspace name
     * @return true when a file was written, false when one was already there
     */
    fun writeIfAbsent(
        file: File,
        exportFile: File,
        modelId: String,
        viewId: String = DEFAULT_VIEW_ID,
        title: String? = null,
        factSheetTypes: List<String> = emptyList(),
    ): Boolean {
        require(DiagramsIndex.ID_PATTERN.matches(modelId)) {
            "'$modelId' cannot be a model id: it becomes an IRI path segment, so it must match " +
                "${DiagramsIndex.ID_PATTERN.pattern} — lowercase letters and digits, optionally " +
                "with '-', '_' or '.'."
        }
        require(DiagramsIndex.ID_PATTERN.matches(viewId)) {
            "'$viewId' cannot be a view id: it must match ${DiagramsIndex.ID_PATTERN.pattern}."
        }
        if (file.exists()) return false

        val relativePath = relativise(exportFile, file.parentFile)
        val scope = factSheetTypes.takeIf { it.isNotEmpty() }?.joinToString(", ")

        file.parentFile?.mkdirs()
        file.writeText(
            buildString {
                appendLine("# Fact sheet index for the LeanIX export, read by leanix2linkedarchi.")
                appendLine("#")
                appendLine("# Generated once by 'leanix-pull', then yours to edit: a later pull will not")
                appendLine("# overwrite it. Add status:, architectureState:, links: and data: here — the")
                appendLine("# index is the only route for statements a LeanIX export has no field for.")
                appendLine("model:")
                appendLine("  id: $modelId")
                title?.let { appendLine("  title: \"${escape(it)}\"") }
                scope?.let { appendLine("  description: \"Fact sheet types in scope: ${escape(it)}\"") }
                appendLine("views:")
                appendLine("  - id: $viewId")
                appendLine("    file: $relativePath")
                appendLine("    status: publish")
            },
            Charsets.UTF_8,
        )
        return true
    }

    /** The default view id: an export is one snapshot of the inventory, not a diagram. */
    const val DEFAULT_VIEW_ID = "factsheets"

    /**
     * A model id derived from [subdomain], for the common case of one workspace.
     *
     * Lowercased and stripped of anything the id pattern refuses, because a subdomain is nearly a
     * slug already and the remaining difference is not worth asking a user about. An empty result is
     * refused rather than substituted: an id nobody can recognise is worse than a question.
     */
    fun modelIdFor(subdomain: String): String {
        val host = subdomain.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
        val workspace = host.substringBefore('.')
        val slug = workspace.lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-')
        require(slug.isNotEmpty() && DiagramsIndex.ID_PATTERN.matches(slug)) {
            "No usable model id could be derived from '$subdomain'. Pass --model-id."
        }
        return "leanix-$slug"
    }

    /** [target] relative to [base] when it sits under it, its name otherwise. */
    private fun relativise(target: File, base: File?): String {
        val basePath = base?.absoluteFile?.toPath() ?: return target.name
        val targetPath = target.absoluteFile.toPath()
        return runCatching { basePath.relativize(targetPath).toString() }
            .getOrDefault(target.name)
            .replace(File.separatorChar, '/')
            .ifEmpty { target.name }
    }

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")
}
