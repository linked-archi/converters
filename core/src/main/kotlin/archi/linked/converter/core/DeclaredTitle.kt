package archi.linked.converter.core

import java.io.File

/**
 * Resolution of the human-readable label for a view, with the option to require that one was
 * declared rather than derived from the id.
 *
 * A `skos:prefLabel` is what every consumer shows: a catalogue listing, a search result, a
 * generated documentation page. An id is not a substitute — `order-flow-v2` is an address, chosen
 * to be stable and URL-safe, not to be read. So a view with no declared title publishes a label
 * nobody wrote, and the graph looks finished while reading badly.
 *
 * Two places can declare one, and this is the sibling of [DeclaredIdentity] for the same reason:
 * the index is a declaration, the notation is a fallback.
 *
 * | Source | Kind |
 * |---|---|
 * | `title:` on the diagram-index entry | declaration — reviewed, and already the view's `dct:title` |
 * | the notation's own title (`title` in a `.puml`) | declaration — what the rendered picture shows |
 * | the view id | derivation — nobody chose it as a label |
 *
 * The index wins over the notation, which is the rule identity already follows: *the index wins and
 * the notation fills the gap* (see `ModelMetadata.effectiveViewId`). It also keeps `skos:prefLabel`
 * and `dct:title` saying the same thing, since the index title becomes the latter.
 *
 * `--require-title` removes the third row, for a publishing pipeline that should not ship a diagram
 * labelled with its own address.
 */
object DeclaredTitle {

    /**
     * The label to publish for a view.
     *
     * @param indexTitle `title:` from the diagram-index entry, or null
     * @param notationTitle the title the source file declares, or null
     * @param fallbackId the view id, used only when neither declared one
     * @param inputFile the file being converted, named in the diagnostic
     * @param requireDeclared when true, no declared title is an error instead of a fallback
     * @param onWarn called once when the label falls back to [fallbackId]
     * @throws IllegalArgumentException when [requireDeclared] is set and nothing was declared
     */
    fun forView(
        indexTitle: String?,
        notationTitle: String?,
        fallbackId: String,
        inputFile: File,
        requireDeclared: Boolean = false,
        onWarn: (String) -> Unit = {},
    ): String {
        declared(indexTitle)?.let { return it }
        declared(notationTitle)?.let { return it }

        require(!requireDeclared) {
            "--require-title is set and no title was declared for '${inputFile.name}'. Without one " +
                "the view id '$fallbackId' becomes its label, which is an address rather than " +
                "something written to be read. Add 'title:' to the diagram index entry, or a " +
                "'title' line to the diagram."
        }
        onWarn(
            "'${inputFile.name}' declares no title, so the view id '$fallbackId' is published as " +
                "its skos:prefLabel. Add 'title:' to the diagram index entry, or a 'title' line to " +
                "the diagram — or pass --require-title to make this an error."
        )
        return fallbackId
    }

    private fun declared(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }
}
