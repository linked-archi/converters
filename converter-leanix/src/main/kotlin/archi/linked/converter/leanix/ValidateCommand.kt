package archi.linked.converter.leanix

import archi.linked.converter.core.cli.BaseValidateCommand
import archi.linked.converter.core.validation.PublishedAssets
import picocli.CommandLine.Command

@Command(
    name = "validate",
    description = ["Validate LeanIX Linked.Archi RDF against the published LeanIX and core SHACL shapes."],
    mixinStandardHelpOptions = true,
)
class ValidateCommand : BaseValidateCommand() {

    override val converterId = "leanix"

    /**
     * The LeanIX shapes plus core.
     *
     * The LeanIX set carries two kinds of rule:
     *
     * - **`lmmsh:LeanIXFactSheetLabelShape`** — the naming rule. A language-tagged `skos:prefLabel` on
     *   every fact sheet, in both the v4 and v3 namespaces, reached through the two `FactSheet` roots.
     *   LeanIX has no unnamed-by-design construct — every fact sheet is addressed by name in the portal —
     *   so unlike BPMN gateways or ArchiMate junctions there is no legitimate exception. It targets the
     *   LeanIX classes rather than `arch:Element`, which is what makes it safe in a merged graph.
     * - **The attribute shapes** — `LeanIXFactSheetAttributeShape`, `LeanIXLifecyclePhaseShape`,
     *   `LeanIXSubscriptionShape` and `LeanIXTagShape`. These carry the value sets for status,
     *   subscription type and lifecycle stage, and the cardinalities the ontology deliberately leaves out
     *   of OWL: nothing is an `owl:FunctionalProperty`, because under the open world assumption that
     *   entails `owl:sameAs` between two conflicting values and silently merges a data error instead of
     *   reporting it. `sh:maxCount` reports it.
     *
     * [PublishedAssets.CORE_SHAPES] carries the endpoint rule. `QualifiedRelationshipShape` requires
     * exactly one `arch:source` and one `arch:target` per relationship, which is what catches a relation
     * pointing at a fact sheet the export does not contain — the most common real defect in a
     * scope-limited pull.
     *
     * - **The endpoint shapes** — one per relationship, listing the pairs of fact sheet types it may run
     *   between. These are what make *this converter's own mapping* checkable: a `--type-mapping` entry
     *   pointing a relation at the wrong class now fails by name — "A lmm:Offers (Offers) runs only between
     *   … Provider → IT Component." — where before it validated clean.
     *
     * One consequence to expect rather than debug: a relation whose far end was not pulled reports **twice**,
     * once from core and once from the endpoint shape. That is deliberate upstream, kept at the same
     * severity, and the endpoint shape's message is the useful one — it names the type that failed to
     * arrive, which is what tells an operator what to add to the pull.
     */
    override fun defaultShapeAssets() = PublishedAssets.LEANIX_DEFAULT_SHAPES

    /**
     * LeanIX v4, LeanIX v3, arch-processes and core.
     *
     * The two easily-forgotten ones are load-bearing, and the shapes document names them itself: v3
     * because the naming shape targets `lmm3:FactSheet` too, and arch-processes because the lifecycle
     * stage values are *its* individuals. A shape whose target class or `sh:in` set the graph cannot
     * resolve validates nothing and reports nothing — indistinguishable from conformance.
     */
    override fun defaultOntologyAssets() = PublishedAssets.LEANIX_DEFAULT_ONTOLOGIES

    /** Expands `all` to the full default set, which is already every shape that applies. */
    override fun expandShapeAliases(tokens: List<String>): List<String> =
        tokens.flatMap {
            if (it == "all") PublishedAssets.LEANIX_DEFAULT_SHAPES.map { asset -> asset.name }
            else listOf(it)
        }.distinct()

    /**
     * Aliases for the shapes worth switching off individually.
     *
     * `element-labels` and `labels` name the naming rule, which is what those words mean for every other
     * converter. `attributes` names the four attribute shapes together: a graph converted before the
     * attribute vocabulary was published carries strings where individuals now belong, and turning the set
     * off is more useful than validating it against rules it predates.
     */
    override fun shapeAliases(): Map<String, List<String>> {
        val labels = listOf(LEANIX_SHAPES_NS + "LeanIXFactSheetLabelShape")
        val attributes = listOf(
            LEANIX_SHAPES_NS + "LeanIXFactSheetAttributeShape",
            LEANIX_SHAPES_NS + "LeanIXLifecyclePhaseShape",
            LEANIX_SHAPES_NS + "LeanIXSubscriptionShape",
            LEANIX_SHAPES_NS + "LeanIXTagShape",
        )
        return mapOf(
            "element-labels" to labels,
            "labels" to labels,
            "attributes" to attributes,
        )
    }

    private companion object {
        const val LEANIX_SHAPES_NS = "https://meta.linked.archi/leanix/shapes#"
    }
}
