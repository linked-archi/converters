package archi.linked.converter.structurizr

import archi.linked.converter.core.cli.BaseValidateCommand
import archi.linked.converter.core.validation.PublishedAssets
import picocli.CommandLine.Command

@Command(
    name = "validate",
    description = ["Validate Structurizr Linked.Archi RDF against the published C4 and core SHACL shapes."],
    mixinStandardHelpOptions = true
)
class ValidateCommand : BaseValidateCommand() {

    override val converterId = "structurizr"

    /**
     * C4 shapes, Structurizr's deployment extension, plus core. This converter types its output in
     * **C4**: people, software systems, containers and components map to `c4:Person`,
     * `c4:SoftwareSystem`, `c4:Container`, `c4:Component`, and every relationship to `c4:Using`, except
     * one with an end that is no C4 element, which is the core's `arch:Association`.
     *
     * `structurizr-shapes` covers what C4 itself does not define — `structurizr:Deployment` and
     * `structurizr:DeploymentNode`. It is published under `c4/structurizr-shapes`, since the
     * shapes belong to the C4 namespace family; only the short name says Structurizr.
     *
     * Core stays in the set for the relationship-endpoint contract, which is not
     * notation-specific, and for that Association.
     */
    override fun defaultShapeAssets() = PublishedAssets.C4_DEFAULT_SHAPES

    /**
     * C4, its Structurizr extension, and core — so `rdfs:subClassOf` reasoning resolves all three
     * class hierarchies this converter emits into.
     *
     * The extension ontology was missing here while its *shapes* were already in the default set, and
     * that combination validated less than it appeared to: `structsh:StructurizrElementLabelShape`
     * targets `structurizr:DeploymentNode` and reaches `structurizr:InfrastructureNode` only through
     * `structurizr:InfrastructureNode rdfs:subClassOf structurizr:DeploymentNode`, which is declared in
     * the ontology nothing loaded. Now that deployment nodes are emitted as their own classes rather
     * than as `c4:SoftwareSystem`, the gap would be the difference between checking them and not.
     *
     * `arch-decision` joined the set for the same reason, one construct later: a workspace's `!adrs`
     * block holds its decision records inline, so this converter emits `ad:Decision` subjects and needs
     * the document that declares `ad:Decision rdfs:subClassOf arch:Element` and types the five
     * `ad:DecisionState` individuals. Its *shapes* are not in the default set — add them with
     * `--shapes arch-decision-shapes` for a workspace that carries ADRs.
     */
    override fun defaultOntologyAssets() = PublishedAssets.C4_DEFAULT_ONTOLOGIES

    /** Expands `all` to every shape set that applies to this converter's output. */
    override fun expandShapeAliases(tokens: List<String>): List<String> =
        tokens.flatMap {
            if (it == "all") PublishedAssets.C4_DEFAULT_SHAPES.map { a -> a.name } else listOf(it)
        }.distinct()

    /**
     * Aliases for the naming rules over this converter's output: C4's for the model elements and
     * Structurizr's for deployment nodes. Both require a language-tagged `skos:prefLabel`, so one
     * alias switching off both is what "do not enforce labels" means here.
     *
     * `element-labels` and `labels` are kept as the names the withdrawn core aliases used.
     */
    override fun shapeAliases(): Map<String, List<String>> {
        val labels = listOf(
            C4_SHAPES_NS + "C4ElementLabelShape",
            STRUCTURIZR_SHAPES_NS + "StructurizrElementLabelShape",
        )
        return mapOf(
            "element-labels" to labels,
            "labels" to labels,
        )
    }

    private companion object {
        const val C4_SHAPES_NS = "https://meta.linked.archi/c4/shapes#"
        const val STRUCTURIZR_SHAPES_NS = "https://meta.linked.archi/c4/structurizr-shapes#"
    }
}
