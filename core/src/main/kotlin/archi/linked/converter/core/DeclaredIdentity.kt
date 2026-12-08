package archi.linked.converter.core

import java.io.File

/**
 * Resolution of the model ID for one input file, with the option to require that it was
 * declared rather than derived.
 *
 * A model ID is a published address: it is the IRI namespace of everything in the model and, by
 * way of the view ID, the name of the rendered SVG. Three sources can supply it — a diagram
 * index entry, `--model-id`, or the input filename — and only the first two are declarations.
 * The filename is a derivation: it is not validated, it changes when the file is renamed, and
 * nobody chose it as an identity.
 *
 * `--require-id` removes that third source. A publishing pipeline sets it so that a model can
 * only be published under a name someone declared; an ad-hoc local run leaves it off and keeps
 * the convenience of converting a file without an index.
 */
object DeclaredIdentity {

    /**
     * Returns the model ID to mint IRIs with.
     *
     * @param declared the ID from the diagram index or `--model-id`, or null if neither supplied one
     * @param inputFile the file being converted, used for the fallback and for error messages
     * @param requireDeclared when true, an absent [declared] value is an error instead of a fallback
     * @param indexSupported whether this converter reads a diagram index, which decides the remedy
     *   the error message suggests
     * @throws IllegalArgumentException if [requireDeclared] is set and nothing was declared
     */
    fun modelId(
        declared: String?,
        inputFile: File,
        requireDeclared: Boolean,
        indexSupported: Boolean = true,
        onWarn: (String) -> Unit = {},
    ): String {
        declared?.trim()?.takeIf { it.isNotEmpty() }?.let { return validated(it, inputFile) }
        require(!requireDeclared) {
            val remedy = if (indexSupported)
                "Declare one in the diagram index, or pass --model-id."
            else
                "Pass --model-id."
            "--require-id is set and no model id was declared for '${inputFile.name}'. Without one " +
                "the filename would become the identity, which is neither validated nor stable. " +
                remedy
        }
        val fromFilename = inputFile.nameWithoutExtension
        if (!DiagramsIndex.ID_PATTERN.matches(fromFilename)) {
            onWarn(
                "'${inputFile.name}' has no declared model id, and its filename is not a valid id " +
                    "(${DiagramsIndex.ID_PATTERN.pattern}), so '$fromFilename' becomes an IRI " +
                    "path segment as it stands. Declare an id, or pass --require-id to make this " +
                    "an error."
            )
        }
        return fromFilename
    }

    /**
     * Holds a declared ID to the same shape wherever it was written.
     *
     * The diagram index validates its own entries, but `--model-id` and an identity declared in a
     * source file reached [IriMinting] unchecked, so `--model-id "My Model"` produced
     * `…/plantuml/My%20Model`. A declaration is a deliberate act in any of those places and is
     * held to one standard; only the filename fallback is treated leniently, since it is a
     * derivation the author did not choose.
     */
    /**
     * Validates a declared view ID, or returns null when none was declared.
     *
     * A view ID becomes an IRI path segment and the rendered SVG filename, so it is held to the
     * same shape as a model ID wherever it was declared.
     */
    fun viewId(declared: String?, inputFile: File): String? =
        declared?.trim()?.takeIf { it.isNotEmpty() }?.let { validated(it, inputFile, "view") }

    private fun validated(id: String, inputFile: File, level: String = "model"): String {
        require(DiagramsIndex.ID_PATTERN.matches(id)) {
            "Invalid $level id '$id' declared for '${inputFile.name}'. A $level id becomes an IRI " +
                "path segment, so it must match ${DiagramsIndex.ID_PATTERN.pattern} — lowercase " +
                "letters and digits, optionally with '-', '_' or '.'."
        }
        return id
    }
}
