package archi.linked.converter.leanix

/**
 * The diagrams of a workspace, read from the diagram export `leanix-pull pull-diagrams` writes.
 *
 * ## Why this is a second input rather than part of the inventory
 *
 * A LeanIX **diagram is a view**; an inventory export is not. The distinction is not a technicality —
 * it decides what may be said in the graph. An export of fact sheets answers "what is in the
 * workspace": a set of elements and the edges between them, with no statement about what anyone chose
 * to show, to whom, or in what arrangement. Minting an `arch:View` for it would put a diagram in the
 * graph that nobody drew, and its `arch:viewConformsToViewpoint` would have to be invented.
 *
 * Diagrams are real views, so they come from the diagram editors by way of the bookmarks API, in their
 * own export, and land here.
 *
 * ## What a diagram can and cannot say
 *
 * A view with **members and no connectors**, deliberately. The membership is trustworthy: a fact sheet
 * id in a layout is a fact sheet id. A connector is not, because a line between two boxes is only
 * meaningful as a *relationship*, and nothing recognisable in a LeanIX layout says which of the
 * relationships joining two fact sheets it stands for — two fact sheets can be joined by both
 * `lmm:Uses` and `lmm:Crud` at once. Guessing would draw arrows nobody drew, so the view
 * says who is on it and stops there.
 *
 * Geometry is absent for a related reason and one of its own: nothing documented says where the
 * coordinates are, and coordinates are the part of a layout that changes when somebody nudges a box.
 * Structurizr's views carry none either, so a view without geometry is an established shape rather
 * than a degraded one.
 */
data class LeanIxDiagrams(
    val sourceFile: String,
    /** When the diagrams were read, which is not when they were converted. */
    val exportedAt: String? = null,
    /** The bookmark type the export was scoped to, verbatim — `VISUALIZER` for diagrams. */
    val bookmarkType: String? = null,
    val diagrams: List<Diagram> = emptyList(),
) {

    /**
     * One diagram.
     *
     * @param id the bookmark's own id, which the view IRI is minted from. Stable across renames, as a
     *   fact sheet's id is — so a diagram being retitled does not move its published address
     * @param factSheetIds the fact sheets on the canvas. Discovered by the pull rather than parsed from
     *   a documented schema, so an empty list means "none found", which is not quite "none there"
     * @param predefined true when LeanIX ships the bookmark rather than a person having made it
     */
    data class Diagram(
        val id: String,
        val name: String? = null,
        val description: String? = null,
        val diagramKind: String? = null,
        val createdAt: String? = null,
        val updatedAt: String? = null,
        val url: String? = null,
        val ownerEmail: String? = null,
        val predefined: Boolean? = null,
        val factSheetIds: List<String> = emptyList(),
    ) {
        /** A label for logs and warnings: the name when there is one, the id when there is not. */
        val describedAs: String get() = name?.let { "'$it' ($id)" } ?: id
    }

    /** True when there is nothing to emit. */
    val isEmpty: Boolean get() = diagrams.isEmpty()
}
