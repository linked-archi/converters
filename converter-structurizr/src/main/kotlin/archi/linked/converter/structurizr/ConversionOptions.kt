package archi.linked.converter.structurizr

import archi.linked.converter.core.TypeMapping
import java.io.File

/**
 * Options for a Structurizr workspace → RDF conversion run.
 *
 * Types default to the published C4 ontology at https://meta.linked.archi/c4/onto#.
 * Override with --type-mapping YAML.
 */
data class ConversionOptions(
    val inputFile: File,
    val baseIri: String,
    val modelId: String,
    val nsCore: String = "https://meta.linked.archi/core#",
    val nsCoreVis: String = "https://meta.linked.archi/core-vis#",
    val typeMapping: TypeMapping = TypeMapping.EMPTY,
    val emitSkosLabels: Boolean = true,
    /**
     * BCP-47 language tag applied to `skos:prefLabel` literals. The core SHACL shapes
     * require `skos:prefLabel` to be an `rdf:langString`.
     */
    val labelLanguage: String = archi.linked.converter.core.ConversionOptions.LABEL_LANGUAGE_DEFAULT,
    val emitSkosNotation: Boolean = true,
    val emitDirectRelTriples: Boolean = true,
    val includeViews: Boolean = true,
    /**
     * The C4 viewpoint namespace, whose individuals are the objects of
     * `arch:viewConformsToViewpoint` — `c4vp:ContainerDiagram` and the rest. See ADR 0006.
     */
    val nsC4Viewpoints: String = archi.linked.converter.core.Conformance.ViewpointNamespaces.C4,
    /**
     * The Structurizr deployment extension namespace, whose classes deployment nodes and container
     * instances are typed in — `structurizr:DeploymentNode` and `structurizr:Deployment`.
     *
     * A second namespace because the documents are separate: C4 is the abstract model and says nothing
     * about deployment, and its published description points at this extension for the concepts
     * Structurizr adds on top.
     */
    val nsStructurizr: String = StructurizrVocabulary.NS_STRUCTURIZR,
    /**
     * Base IRI for workspace `properties` keys that have no published term, from `--ns-vocab`.
     *
     * A Structurizr property key is chosen per organisation — `architect`, `leanIXUrl`, `runwayUrl` —
     * so no ontology can declare it and this converter must not mint it into a namespace it does not
     * own. With this set, `architect` becomes `vocab:architect`; without it the value still reaches
     * the graph through `schema:additionalProperty`, as a reified pair rather than a predicate.
     */
    val nsVocab: String? = null,
    /**
     * Base IRI for the cross-model graph, from `--ns-global-id`.
     *
     * When set, a property keyed `@id` becomes `owl:sameAs <nsGlobalId + value>`, which is what makes
     * a container in this workspace and the LeanIX fact sheet or ArchiMate element describing the same
     * thing one subject. Mirrors the ArchiMate converter's option of the same name.
     */
    val nsGlobalId: String? = null,
    /**
     * Whether to mint element IRIs from `structurizr.dsl.identifier` where a workspace supplies one.
     *
     * Off by default because switching it on **moves every IRI** for elements that carry the property,
     * which is an identity change under ADR 0003 and needs a re-conversion rather than a flag flip.
     *
     * Worth switching on for anything published. The `id` used otherwise is a counter Structurizr
     * assigns at export, so adding one element renumbers its neighbours and every IRI derived from
     * them; the DSL identifier is the name the author wrote and is stable across exports. The
     * identifier is published as `dct:identifier` either way, so the fact is queryable without
     * changing addresses.
     */
    val iriFromDslIdentifier: Boolean = false,
    /**
     * How this run describes itself in PROV, or null to describe nothing.
     *
     * Resolved once per run by the command, so every model attributes itself to the same activity,
     * image and commit. See ADR 0008.
     */
    val runProvenance: archi.linked.converter.core.ConversionProvenance.Run? = null,
)
