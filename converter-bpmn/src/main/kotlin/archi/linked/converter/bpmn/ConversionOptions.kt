package archi.linked.converter.bpmn

import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.TypeMapping
import java.io.File

data class ConversionOptions(
    val inputFile: File,
    val baseIri: String,
    val modelId: String,
    val nsCore: String = "https://meta.linked.archi/core#",
    val nsCoreVis: String = "https://meta.linked.archi/core-vis#",
    /**
     * The BPMN viewpoint namespace, whose individuals are the objects of
     * `arch:viewConformsToViewpoint` — `bpmnvp:ProcessFlow` and the rest. See ADR 0006.
     */
    val nsBpmnViewpoints: String = archi.linked.converter.core.Conformance.ViewpointNamespaces.BPMN,
    val typeMapping: TypeMapping = TypeMapping.EMPTY,
    val includeDi: Boolean = true,
    val emitDirectRelationshipTriples: Boolean = true,
    /**
     * Whether the operator named `--emit-direct-rel-triples`, rather than taking it by default.
     *
     * The notice that a flow type reached no direct predicate is for an operator who asked for
     * direct triples and got none. The BPMN ontology publishes no unqualified form, so a default
     * run without a type mapping writes none, and saying so on every run would be noise.
     */
    val directRelTriplesRequested: Boolean = false,
    val emitOntologyImports: Boolean = false,
    /**
     * Mirror `bpmn:name` to a language-tagged `skos:prefLabel`, which is the canonical
     * Linked.Archi label and the only one `bpmnsh:RequiredNameShape` accepts.
     *
     * On by default, matching the shared core default: without it the output is valid BPMN but
     * not canonical form, and every named Activity, Process, Participant and Lane fails
     * validation. Additive — `bpmn:name` is kept either way — so switching it off only withholds
     * the label, it does not restore anything.
     */
    val emitSkosLabels: Boolean = true,
    val emitSkosNotation: Boolean = false,
    /**
     * BCP-47 language tag applied to `skos:prefLabel` literals. `bpmnsh:RequiredNameShape`
     * asserts `sh:datatype rdf:langString`, so an untagged literal does not satisfy it.
     */
    val labelLanguage: String = archi.linked.converter.core.ConversionOptions.LABEL_LANGUAGE_DEFAULT,
    val emitBpmnSourceTarget: Boolean = false,
    val emitRawDiGeometry: Boolean = false,
    val dualTyping: Boolean = true,
    /**
     * Map foreign children of `bpmn:extensionElements` onto the elements they annotate.
     *
     * Off by default, and deliberately a gate of its own rather than something the namespace
     * options imply. A file authored in a modelling tool carries that tool's extension elements
     * — Camunda form data, execution listeners — and mapping them unasked would add triples to
     * every existing model on upgrade.
     */
    val emitExtensionData: Boolean = false,
    /**
     * Base for `rdf:resource` values written without a prefix, so `CAP-MasterDataManagement`
     * resolves into the cross-model graph. The ArchiMate converter resolves `@id` property values
     * against the same option.
     *
     * Predicates need no equivalent: an extension element's own qualified name is the predicate, so
     * the document already carries the namespace.
     */
    val nsGlobalId: String? = null,
    val diagramsRoot: File? = null,
    val metadata: ModelMetadata? = null,
    /**
     * How this run describes itself in PROV, or null to describe nothing.
     *
     * Resolved once per run by the command, so every model attributes itself to the same activity,
     * image and commit. See ADR 0008.
     */
    val runProvenance: archi.linked.converter.core.ConversionProvenance.Run? = null,
)
