package archi.linked.converter.leanix

import archi.linked.converter.core.TypeMapping
import java.io.File

/**
 * Options for a LeanIX export → RDF conversion run.
 *
 * Types come from the published LeanIX Meta Model v4 ontology at
 * https://meta.linked.archi/leanix/onto# (`lmm:`), transcribed in [LeanIxVocabulary]. `--type-mapping`
 * repoints them for a workspace whose types are renamed or its own.
 */
data class ConversionOptions(
    val inputFile: File,
    val baseIri: String,
    val modelId: String,
    val nsCore: String = "https://meta.linked.archi/core#",
    val nsCoreVis: String = "https://meta.linked.archi/core-vis#",
    val typeMapping: TypeMapping = TypeMapping.EMPTY,
    /**
     * Which published LeanIX meta model this workspace is shaped by, from `--meta-model`.
     *
     * Decides the namespace fact sheet classes come from and the `arch:Metamodel` the model declares
     * conformance to. Defaults to v4; see [LeanIxMetaModel] for what a v3 run does differently and why the
     * v4 relationship classes are not reused for it.
     */
    val metaModel: LeanIxMetaModel = LeanIxMetaModel.DEFAULT,
    val emitSkosLabels: Boolean = true,
    /**
     * BCP-47 language tag applied to `skos:prefLabel` literals, which the core SHACL shapes require to
     * be an `rdf:langString`.
     */
    val labelLanguage: String = archi.linked.converter.core.ConversionOptions.LABEL_LANGUAGE_DEFAULT,
    val emitSkosNotation: Boolean = true,
    val emitDirectRelTriples: Boolean = true,
    /**
     * Base IRI for everything the published ontology has no term for, from `--ns-vocab`.
     *
     * The v4 ontology models fact sheet types and relationships and declares **no datatype property**, so
     * a completion ratio, a lifecycle phase, a subscription, a tag group, a workspace status and a
     * workspace-defined field have no published home. With this set they are emitted in a namespace the
     * author owns; without it they are dropped, and the run says how many values that was.
     *
     * The alternative — minting `lmm:completion` — was rejected: `lmm:` is a published namespace this
     * converter reads rather than owns, so an undeclared term in it is one a reader cannot dereference and
     * one a future upstream release could redefine. See `todo/UPSTREAM-REQUEST-leanix-attributes.md`.
     */
    val nsVocab: String? = null,
    /**
     * Base URL for the fact sheet's `schema:url`, or null to emit none.
     *
     * Defaults to what the export recorded about its workspace. A link to the fact sheet is what makes
     * a converted element traceable to the record someone maintains, which is the difference between a
     * graph that can be corrected and one that can only be regenerated.
     */
    val factSheetUrlBase: String? = null,
    val metadata: archi.linked.converter.core.ModelMetadata? = null,
    /**
     * Map the index's `elements:` / `links:` / `data:` entries into the graph.
     *
     * The index is the only route here, as it is for Backstage: a LeanIX export is a snapshot of
     * someone else's system, with no extension point to write into and nothing that would survive the
     * next pull.
     */
    val emitExtensionData: Boolean = false,
    /** Base for a link target written as a bare name, from `--ns-global-id`. */
    val nsGlobalId: String? = null,
    /**
     * Mint an `arch:Stakeholder` per subscriber, and `arch:conceptOwner` from the accountable one.
     *
     * The published ontology invites exactly this: `lmm:subscriber` ranges over `arch:Stakeholder`, so a
     * subscriber becomes the same kind of thing as a stakeholder named by any other notation, and
     * `lmm:Accountable` is documented as *"the natural source for arch:conceptOwner where the subscriber is
     * modelled as a stakeholder"*. That turns "who answers for this application" into a notation-agnostic
     * query.
     *
     * Opt-in, because it creates resources for **people** out of an inventory export, and the only identity
     * an export offers is an email address — so the address ends up in an IRI as well as in the
     * `lmm:subscriberEmail` literal it already appears in. That is a disclosure decision rather than a
     * modelling one, and it belongs to whoever publishes the graph.
     */
    val emitStakeholders: Boolean = false,
    /**
     * The workspace's diagrams, from `--diagrams-export`, or null when none were supplied.
     *
     * **This is the only route to an `arch:View`.** A LeanIX diagram is a view; a fact sheet export is
     * not — it answers "what is in the workspace", with no statement about what anyone chose to show. So
     * a conversion given only an inventory emits no view, and one given a diagram export emits one per
     * diagram, with the fact sheets on its canvas as its members.
     *
     * The two exports are converted together rather than separately because a view is only worth having
     * if its nodes point at real elements, and the element IRIs are minted from the same fact sheet ids
     * the diagrams reference.
     */
    val diagrams: LeanIxDiagrams? = null,
    /**
     * Per-diagram viewpoint and lifecycle state, from `--diagram-index`.
     *
     * Separate from [metadata] because that is per *file* and this is per *diagram*: one diagram export
     * holds every diagram in the workspace. See [DiagramIndex] for why a viewpoint has to be declared
     * rather than derived from what a diagram contains.
     */
    val diagramIndex: DiagramIndex = DiagramIndex.EMPTY,
    /**
     * Namespace for a viewpoint named by its bare local name, from `--ns-viewpoints`.
     *
     * Defaults to the published LeanIX catalogue. Overridable for a team that maintains its own
     * viewpoints, which is a legitimate thing to do — a bare name is then resolved against theirs, and an
     * absolute IRI in the index bypasses this entirely.
     */
    val nsViewpoints: String = LeanIxVocabulary.NS_VIEWPOINTS,
    /** How this run describes itself in PROV, or null to describe nothing. See ADR 0008. */
    val runProvenance: archi.linked.converter.core.ConversionProvenance.Run? = null,
)
