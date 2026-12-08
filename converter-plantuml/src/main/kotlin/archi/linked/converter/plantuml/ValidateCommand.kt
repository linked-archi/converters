package archi.linked.converter.plantuml

import archi.linked.converter.core.cli.BaseValidateCommand
import archi.linked.converter.core.validation.PublishedAssets
import picocli.CommandLine.Command

@Command(
    name = "validate",
    description = ["Validate PlantUML Linked.Archi RDF against the published UML and core SHACL shapes."],
    mixinStandardHelpOptions = true
)
class ValidateCommand : BaseValidateCommand() {

    override val converterId = "plantuml"

    /**
     * UML shapes plus core. PlantUML is a syntax rather than a metamodel, and this converter types
     * its output in **UML 2.5.1** — a keyword maps to `uml:Class`, `uml:Interface`,
     * `uml:Association` and the rest, via `UmlTypeDefaults`. So UML is the notation whose shapes
     * apply, and `uml-shapes` carries the naming rule (`umlsh:NamedElementShape`) that the core
     * shapes no longer do.
     *
     * Core stays in the set for the contracts that are not notation-specific: a
     * `QualifiedRelationship` having exactly one `arch:source` and `arch:target`.
     */
    override fun defaultShapeAssets() = PublishedAssets.UML_DEFAULT_SHAPES

    /** UML plus core, so `rdfs:subClassOf` reasoning resolves both class hierarchies. */
    override fun defaultOntologyAssets() =
        listOf(PublishedAssets.UML_ONTOLOGY, PublishedAssets.CORE_ONTOLOGY)

    /** Expands `all` to every shape set that applies to this converter's output. */
    override fun expandShapeAliases(tokens: List<String>): List<String> =
        tokens.flatMap {
            if (it == "all") PublishedAssets.UML_DEFAULT_SHAPES.map { a -> a.name } else listOf(it)
        }.distinct()

    /**
     * Aliases for UML's naming rule, `uml/shapes#NamedElementShape`, which requires a
     * `skos:prefLabel` on every `uml:NamedElement`.
     *
     * `element-labels` and `labels` are kept as the names the withdrawn core aliases used, so a
     * script that passed them keeps working and now names a shape that exists.
     */
    override fun shapeAliases(): Map<String, List<String>> {
        val named = listOf(UML_SHAPES_NS + "NamedElementShape")
        return mapOf(
            "element-labels" to named,
            "labels" to named,
        )
    }

    private companion object {
        /** Namespace of the published UML SHACL shapes. */
        const val UML_SHAPES_NS = "https://meta.linked.archi/uml/shapes#"
    }
}
