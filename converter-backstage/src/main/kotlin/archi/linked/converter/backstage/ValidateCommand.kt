package archi.linked.converter.backstage

import archi.linked.converter.core.cli.BaseValidateCommand
import archi.linked.converter.core.validation.PublishedAssets
import picocli.CommandLine.Command

@Command(
    name = "validate",
    description = ["Validate Backstage Linked.Archi RDF against the published Backstage and core SHACL shapes."],
    mixinStandardHelpOptions = true
)
class ValidateCommand : BaseValidateCommand() {

    override val converterId = "backstage"

    /**
     * The Backstage shapes plus core. `bssh:BackstageElementLabelShape` is what gives this
     * converter's output a naming rule at all, since the core label shapes were withdrawn, and the
     * per-kind shapes check the relations a catalog derives from `spec` fields.
     *
     * Two problems kept these shapes out of the default set until now, both resolved:
     *
     *  1. `bssh:SystemMembershipShape` required the source of a `bs:SystemMembership` to be a
     *     `bs:Component`. Backstage allows `spec.system` on `API` and `Resource` entities too, and
     *     the playground catalog uses it on both, so the shape was narrower than the format.
     *     Corrected upstream: the shape now admits all three kinds.
     *  2. A `dependsOn: resource:default/payment-db` reference minted one id while the entity itself
     *     minted another, so the edge pointed at a node nothing described. Fixed by
     *     [BackstageEntityRef], which resolves a reference to the kind/namespace/name triplet it
     *     names whatever form it was written in, and mints from that one resolved value.
     *
     * A single catalog now conforms. **A multi-repo run does not**, and the shapes are right to say
     * so: `spec.owner: team-payments` in one repo mints
     * `{model}/element/group/default/team-payments` inside *that* model's namespace, while the
     * `Group` entity declared in another repo is `{other-model}/element/group/default/team-payments`.
     * Two IRIs for one team, so `bssh:OwnershipShape` reports a target that is not a `bs:Group` — and
     * merging the graphs does not reconcile them, because neither IRI is the other.
     *
     * That is a cross-model identity question rather than a shape or a parsing one: which namespace
     * owns an entity referenced from a repo that does not declare it. ADR 0001 places
     * cross-repository uniqueness with the aggregating repository, so it is deliberately not
     * decided here. Until it is, a multi-repo validate reports one violation per cross-repo
     * reference, which is a dangling endpoint worth seeing rather than one worth hiding by leaving
     * the shapes out of the set.
     */
    override fun defaultShapeAssets() =
        listOf(PublishedAssets.BACKSTAGE_SHAPES, PublishedAssets.CORE_SHAPES)

    /** Backstage plus core, so `rdfs:subClassOf` reasoning resolves both class hierarchies. */
    override fun defaultOntologyAssets() =
        listOf(PublishedAssets.BACKSTAGE_ONTOLOGY, PublishedAssets.CORE_ONTOLOGY)

    /** Expands `all` to the full default set, which is already every shape that applies. */
    override fun expandShapeAliases(tokens: List<String>): List<String> =
        tokens.flatMap {
            if (it == "all") listOf(
                PublishedAssets.BACKSTAGE_SHAPES.name,
                PublishedAssets.CORE_SHAPES.name,
            ) else listOf(it)
        }.distinct()

    /**
     * Aliases for Backstage's naming rule, `backstage/shapes#BackstageElementLabelShape`.
     * `element-labels` and `labels` are the names the withdrawn core aliases used.
     */
    override fun shapeAliases(): Map<String, List<String>> {
        val labels = listOf(BACKSTAGE_SHAPES_NS + "BackstageElementLabelShape")
        return mapOf(
            "element-labels" to labels,
            "labels" to labels,
        )
    }

    private companion object {
        const val BACKSTAGE_SHAPES_NS = "https://meta.linked.archi/backstage/shapes#"
    }
}
