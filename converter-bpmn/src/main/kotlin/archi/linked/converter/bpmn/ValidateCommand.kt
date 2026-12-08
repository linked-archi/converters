package archi.linked.converter.bpmn

import archi.linked.converter.core.cli.BaseValidateCommand
import archi.linked.converter.core.validation.PublishedAssets
import picocli.CommandLine.Command

@Command(
    name = "validate",
    description = ["Validate BPMN Linked.Archi RDF against the published BPMN SHACL shapes."],
    mixinStandardHelpOptions = true
)
class ValidateCommand : BaseValidateCommand() {

    override val converterId = "bpmn"

    /**
     * Shapes for the normalized output the converter produces by default: the BPMN semantic and
     * infrastructure shapes, plus the core shapes for the relationship-endpoint contract that the
     * BPMN shapes deliberately leave to core.
     *
     * The diagram-interchange shapes are excluded because they constrain raw DI geometry; add them
     * with `--shapes di` (or `--shapes all`) when converting with `--emit-raw-di-geometry`.
     */
    override fun defaultShapeAssets() = PublishedAssets.BPMN_DEFAULT_SHAPES

    /** Expands the `all` and `di` collective shape names. */
    override fun expandShapeAliases(tokens: List<String>): List<String> =
        tokens.flatMap { token ->
            when (token) {
                "all" -> PublishedAssets.BPMN_ALL_SHAPES.map { it.name }
                "di" -> PublishedAssets.BPMN_DEFAULT_SHAPES.map { it.name } +
                    PublishedAssets.BPMN_DI_ALL_SHAPES.map { it.name }
                else -> listOf(token)
            }
        }.distinct()

    /** BPMN ontologies plus core, so alignment and subclass reasoning resolve. */
    override fun defaultOntologyAssets() =
        PublishedAssets.BPMN_ALL_ONTOLOGIES + PublishedAssets.CORE_ONTOLOGY

    /**
     * Aliases for BPMN's own naming rule, `bpmn/onto-shapes#RequiredNameShape`.
     *
     * That shape is the authoritative BPMN label rule: it lists the twelve classes BPMN requires
     * to be named — activities, processes, collaborations, conversations, pools, lanes, data
     * objects and stores, messages — and deliberately leaves out gateways and events, which are
     * elements whose name the spec makes optional. So there is normally no reason to switch it
     * off; unnamed gateways and flows no longer produce violations.
     *
     * `labels` and `element-labels` are kept as synonyms because they are the names the previous
     * core aliases used, and scripts carry them. They now disable a rule that exists, rather than
     * silently disabling nothing.
     */
    override fun shapeAliases(): Map<String, List<String>> {
        val requiredName = listOf(BPMN_SHAPES_NS + "RequiredNameShape")
        return mapOf(
            "required-names" to requiredName,
            "labels" to requiredName,
            "element-labels" to requiredName,
        )
    }

    private companion object {
        /** Namespace of the published BPMN semantic SHACL shapes. */
        const val BPMN_SHAPES_NS = "https://meta.linked.archi/bpmn/onto-shapes#"
    }
}
