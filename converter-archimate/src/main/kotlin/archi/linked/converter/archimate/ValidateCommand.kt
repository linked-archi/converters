package archi.linked.converter.archimate

import archi.linked.converter.core.cli.BaseValidateCommand
import archi.linked.converter.core.validation.PublishedAssets
import picocli.CommandLine.Command

@Command(
    name = "validate",
    description = ["Validate an RDF file against the published Linked.Archi SHACL shapes."],
    mixinStandardHelpOptions = true
)
class ValidateCommand : BaseValidateCommand() {

    override val converterId = "archimate"

    /**
     * The permitted source/target pairs, the element shapes, and core.
     *
     * `elements` was previously reachable only through `--shapes all`, which left ArchiMate output
     * with its relationship rules enforced and nothing checking the elements themselves. It carries
     * `amelsh:ArchiMateElementShape`, the naming rule for this notation — and since the core label
     * shapes were withdrawn, leaving it out of the default set means no label is required anywhere.
     * Junctions are excluded by that shape, as connectors that are drawn as a dot or a bar and
     * carry no name.
     *
     * Core stays for the contracts that are not notation-specific: a `QualifiedRelationship` having
     * exactly one `arch:source` and `arch:target`, and `arch:conceptOwner` pointing at a
     * `Stakeholder`.
     */
    override fun defaultShapeAssets() = listOf(
        PublishedAssets.ARCHIMATE_RELATIONSHIP_SHAPES,
        PublishedAssets.ARCHIMATE_ELEMENT_SHAPES,
        PublishedAssets.CORE_SHAPES,
    )

    override fun defaultOntologyAssets() = listOf(
        PublishedAssets.ARCHIMATE_ONTOLOGY,
        PublishedAssets.CORE_ONTOLOGY
    )

    /**
     * Aliases for ArchiMate's naming rule, `archimate3/element-shapes#ArchiMateElementShape`.
     * `element-labels` and `labels` are the names the withdrawn core aliases used.
     */
    override fun shapeAliases(): Map<String, List<String>> {
        val labels = listOf(ARCHIMATE_ELEMENT_SHAPES_NS + "ArchiMateElementShape")
        return mapOf(
            "element-labels" to labels,
            "labels" to labels,
        )
    }

    private companion object {
        const val ARCHIMATE_ELEMENT_SHAPES_NS =
            "https://meta.linked.archi/archimate3/element-shapes#"
    }

    /** Expands `all` to every ArchiMate/core shape set. */
    override fun expandShapeAliases(tokens: List<String>): List<String> =
        tokens.flatMap {
            if (it == "all") listOf(
                PublishedAssets.ARCHIMATE_RELATIONSHIP_SHAPES.name,
                PublishedAssets.ARCHIMATE_ELEMENT_SHAPES.name,
                PublishedAssets.CORE_SHAPES.name
            ) else listOf(it)
        }.distinct()
}
