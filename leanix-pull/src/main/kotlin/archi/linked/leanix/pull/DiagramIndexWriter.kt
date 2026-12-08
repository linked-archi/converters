package archi.linked.leanix.pull

import java.io.File

/**
 * Writes the diagram index the converter reads — the file where each diagram's **viewpoint** is
 * declared.
 *
 * ## Why there is a second index
 *
 * The ordinary diagram index is keyed by *file*: one entry is one file is one model with at most one
 * view. That fits every other converter, where a `.bpmn` or a `.puml` is one diagram. It does not fit
 * here, because one diagram export holds every diagram in the workspace — so per-diagram editorial
 * facts have nowhere to go in it.
 *
 * This index is keyed by the LeanIX diagram id instead, and holds only what cannot be pulled.
 *
 * ## Why the viewpoint has to be declared rather than inferred
 *
 * A viewpoint is what makes a view answerable — "show me every capability map" — and the published
 * `lmmvp:` catalogue has five. It is tempting to infer one from the fact sheet types a diagram
 * contains, and that fails on the published documents themselves: `lmmvp:ApplicationPortfolio` and
 * `lmmvp:CapabilityMap` declare **identical** `arch:includesConcept` sets — Application,
 * BusinessCapability, Organization — so no set of contents can tell them apart. Nor does the bookmark
 * say: a Free Draw canvas is a blank canvas, whatever somebody drew on it.
 *
 * So the viewpoint is a judgement, and this file is where a person records it. Left blank, the view
 * simply carries no `arch:viewConformsToViewpoint`, which is true.
 *
 * As with [IndexWriter], an existing file is never overwritten — it holds the editorial decisions, and
 * regenerating it would discard them.
 */
object DiagramIndexWriter {

    /**
     * The published viewpoint catalogue, offered as a comment so the file is fillable without the docs.
     *
     * Listed with the `arch:viewType` each declares, because that is the discriminator a person
     * actually uses: two of the five are catalogues rather than diagrams, so a hand-drawn Free Draw
     * canvas is unlikely to be either.
     */
    private val VIEWPOINTS = listOf(
        "ApplicationPortfolio" to "catalog — applications with capability alignment and ownership",
        "TechnologyLandscape" to "catalog — IT components, categories, platforms, providers",
        "InterfaceMap" to "diagram — applications, interfaces and the data they exchange",
        "CapabilityMap" to "diagram — capabilities and their supporting applications",
        "TransformationRoadmap" to "diagram — objectives, initiatives and what they impact",
    )

    /**
     * Writes an index at [file] for the diagrams in an export at [exportFile], unless [file] exists.
     *
     * @return true when a file was written, false when one was already there
     */
    fun writeIfAbsent(
        file: File,
        exportFile: File,
        diagrams: List<LeanIxDiagramExport.DiagramRecord>,
    ): Boolean {
        if (file.exists()) return false

        file.parentFile?.mkdirs()
        file.writeText(
            buildString {
                appendLine("# Diagram index for the LeanIX diagram export, read by leanix2linkedarchi.")
                appendLine("#")
                appendLine("# Generated once by 'leanix-pull pull-diagrams', then yours to edit: a later")
                appendLine("# pull will not overwrite it.")
                appendLine("#")
                appendLine("# 'viewpoint:' is the reason this file exists. It cannot be inferred — two of")
                appendLine("# the published LeanIX viewpoints cover identical concept sets, so a diagram's")
                appendLine("# contents cannot pick between them, and a Free Draw canvas says nothing about")
                appendLine("# what was drawn on it. Left blank, the view carries no viewpoint, which is")
                appendLine("# honest. Filled in, 'show me every capability map' becomes one query.")
                appendLine("#")
                appendLine("# Published viewpoints (lmmvp:):")
                VIEWPOINTS.forEach { (name, note) -> appendLine("#   $name — $note") }
                appendLine("#")
                appendLine("# 'status:' works as it does in every other index: draft, in-review, publish,")
                appendLine("# deprecated, archived. Omit it and the diagram is converted with no")
                appendLine("# adms:status, which is different from claiming it is published.")
                appendLine("#")
                appendLine("# Export: ${relativise(exportFile, file.parentFile)}")
                appendLine("diagrams:")
                if (diagrams.isEmpty()) {
                    appendLine("  # No diagrams were pulled, so there is nothing to annotate yet.")
                    appendLine("  []")
                }
                for (diagram in diagrams) {
                    appendLine("  - id: ${diagram.id}")
                    diagram.name?.let { appendLine("    # name: ${comment(it)}") }
                    appendLine("    # ${diagram.factSheetIds.size} fact sheet reference(s)")
                    appendLine("    viewpoint:")
                    appendLine("    status: publish")
                }
            },
            Charsets.UTF_8,
        )
        return true
    }

    /** [text] on a comment line: newlines collapsed, so a multi-line name cannot break the file. */
    private fun comment(text: String): String =
        text.replace(Regex("\\s+"), " ").trim()

    /** [target] relative to [base] when it sits under it, its name otherwise. */
    private fun relativise(target: File, base: File?): String {
        val basePath = base?.absoluteFile?.toPath() ?: return target.name
        val targetPath = target.absoluteFile.toPath()
        return runCatching { basePath.relativize(targetPath).toString() }
            .getOrDefault(target.name)
            .replace(File.separatorChar, '/')
            .ifEmpty { target.name }
    }
}
