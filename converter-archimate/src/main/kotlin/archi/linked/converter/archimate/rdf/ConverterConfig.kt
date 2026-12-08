package archi.linked.converter.archimate.rdf

import archi.linked.converter.core.TypeMapping
import java.time.OffsetDateTime

/**
 * All runtime configuration for a single conversion run.
 *
 * IRI minting, in the Linked.Archi layout (DD-41), {ns} being {base}{pathModel}/{modelId}/:
 *   model       : {ns}model
 *   element     : {ns}element/{e.id}
 *   relationship: {ns}relationship/{r.id}
 *   view        : {ns}view/{v.id}
 *   node, link  : {view}#node-{n.id}, {view}#link-{c.id}
 * An empty pathModel is omitted (no double slashes). The kinds are fixed: pathElement,
 * pathRelationship and pathView are deprecated and not read.
 */
data class ConverterConfig(
    /** Absolute base IRI (trailing slash enforced). */
    val base: String,
    /** Model identifier segment used in minted IRIs. */
    val modelId: String,
    /** Linked.Archi core namespace: `arch:Model`, `arch:Element`, `arch:QualifiedRelationship`, `arch:View`, `arch:source`, `arch:target`. */
    val nsCore: String,
    /** Linked.Archi ArchiMate 3.2 namespace — fallback for xsi:type → IRI when no explicit mapping exists. */
    val nsArchimate: String,
    /**
     * ArchiMate viewpoint namespace, whose individuals are the objects of
     * `arch:viewConformsToViewpoint` — `amvp:ApplicationCooperationViewpoint` and the rest. See ADR 0006.
     */
    val nsArchimateViewpoints: String = archi.linked.converter.core.Conformance.ViewpointNamespaces.ARCHIMATE,
    /** Linked.Archi core-vis namespace — used for view/diagram terms (ViewNode, ViewConnection, inView, refersToElement, refersToRelationship, sourceNode, targetNode, geometry). */
    val nsCoreVis: String,
    val includeViews: Boolean,
    /** When true, omit geometry (bounds, points) and style triples from view nodes and connections. */
    val skipVisualTriples: Boolean = false,
    /** When true, skip view nodes that have no elementRef (pure visual/layout nodes such as Label or group frames). */
    val skipNoElementRef: Boolean = false,
    val emitDirectRelationshipTriples: Boolean,
    val strictTypeMapping: Boolean,
    /** When true, skip elements and relationships with no explicit type mapping instead of using fallback. */
    val skipUnmapped: Boolean,
    /** When true, relationships with unresolvable endpoints are skipped with a warning instead of failing. */
    val validateRefs: Boolean,
    val typeMapping: TypeMapping,
    val runTimestamp: OffsetDateTime,
    /** IRI path segment for the model resource. Empty string omits the segment. */
    val pathModel: String = "model",
    /** Deprecated and not read: an element is `{ns}element/{id}` (DD-41). */
    val pathElement: String = "element",
    /** Deprecated and not read: a relationship is `{ns}relationship/{id}` (DD-41). */
    val pathRelationship: String = "relationship",
    /** Deprecated and not read: a view is `{ns}view/{id}` (DD-41). */
    val pathView: String = "view",
    /** When false, suppresses arch:Element/QualifiedRelationship/View and arch:source/arch:target triples. */
    val emitCoreTriples: Boolean = true,
    /**
     * When true, a connection's route holds its two ends as well as its bendpoints, placed where its neighbouring
     * points put them ([LineEnds]); when false, the bendpoints only.
     */
    val emitLineEnds: Boolean = true,
    /**
     * Base IRI for colon-prefixed property keys (e.g. ":leanixUrl" → vocab:leanixUrl).
     * When set, such properties are emitted as direct predicates instead of blank-node ext:PropertyValue.
     * If this namespace equals a namespace in [typeMapping], the "vocab" prefix takes precedence.
     */
    val nsVocab: String? = null,
    /**
     * Base IRI for the global cross-model graph. When set, a property with key "@id" is emitted
     * as owl:sameAs <nsGlobalId><value> linking this element to its canonical IRI in the global graph
     * (which may aggregate ArchiMate, UML, BPMN, LeanIX, C4, data models, etc.).
     * Additionally, a property with key "@type" is emitted as rdf:type for extra classification.
     */
    val nsGlobalId: String? = null,
    /**
     * Base URL of the Archi HTML report (e.g. "https://archi.example.com/archimate/").
     * When set, vocab:archiUrl triples are emitted for elements, relationships, and views
     * when --archi-base-url is also set.
     * - View:    {archiBaseUrl}index.html?view={id}
     * - Element/Relationship: {archiBaseUrl}{xmlModelId}/elements/{id}.html
     */
    val archiBaseUrl: String? = null,
    /** Enable pretty printing for human-readable output. Default: false for better performance. */
    val prettyPrint: Boolean = false,
    /**
     * The source file, for the PROV entity the conversion derived its output from.
     *
     * Nullable because this converter has never recorded it — it emits no `dct:source` — so there
     * was no field to read. Supplied by the command whenever [runProvenance] is.
     *
     * The `File` rather than its name because the PROV entity is identified by where the file sits in
     * its repository, and only a path can answer that.
     */
    val sourceFile: java.io.File? = null,
    /**
     * How this run describes itself in PROV, or null to describe nothing.
     *
     * When set it also takes over `prov:generatedAtTime`, which this converter has always emitted
     * from [runTimestamp]: emitting both would put two values under one predicate on one subject,
     * which is the fault ADR 0008 exists to remove.
     */
    val runProvenance: archi.linked.converter.core.ConversionProvenance.Run? = null,
    /**
     * BCP-47 language tag applied to `skos:prefLabel` (and `skos:definition`) literals whose
     * source `xml:lang` is absent, so the output always satisfies `sh:datatype rdf:langString`
     * instead of falling back to an untagged `xsd:string`. Every other converter already does
     * this via `--label-language`; the Exchange XML's own `xml:lang` still wins when present.
     */
    val labelLanguage: String = archi.linked.converter.core.ConversionOptions.LABEL_LANGUAGE_DEFAULT,
)
