package archi.linked.converter.backstage

import archi.linked.converter.core.TypeMapping
import java.io.File

/**
 * Options for a Backstage catalog → RDF conversion run.
 *
 * Types default to the published Backstage ontology at https://meta.linked.archi/backstage/onto#.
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
    val metadata: archi.linked.converter.core.ModelMetadata? = null,
    /**
     * Map the index's `elements:` / `links:` / `data:` entries into the graph.
     *
     * Off by default like every other converter's, though the reason is weaker here: a catalog file
     * carries no extension point, so there is no third-party payload to accidentally publish — only
     * what someone wrote in the index. The flag exists so the behaviour matches BPMN and PlantUML
     * rather than being the one converter where index annotations apply unasked.
     */
    val emitExtensionData: Boolean = false,
    /** Base for a link target written as a bare name, from `--ns-global-id`. */
    val nsGlobalId: String? = null,
    /**
     * Base IRI for annotation keys the published ontology has no term for, from `--ns-vocab`.
     *
     * Backstage states outright that the annotation vocabulary is open-ended, so a catalog carries
     * keys no ontology will ever declare — a house CI system, an internal service registry, a forge
     * whose plugin nobody has published a term for. Those used to reach the graph as nothing at all:
     * unrecognised keys were dropped without a log line, which is indistinguishable from a catalog
     * that never set them.
     *
     * Reaching them needs a namespace someone owns, and this is it. What it cannot do on its own is
     * carry a *prefixed* key: `gitlab.com/project-slug` is not a local name, and minting only the
     * tail would put `github.com/project-slug` and `gitlab.com/project-slug` on one predicate — the
     * two-values-one-predicate fault removed from the Structurizr converter in the same change. A
     * prefixed key needs its prefix declared under `namespaces:` in `--type-mapping`.
     */
    val nsVocab: String? = null,
    /**
     * How this run describes itself in PROV, or null to describe nothing.
     *
     * Resolved once per run by the command, so every model attributes itself to the same activity,
     * image and commit. See ADR 0008.
     */
    val runProvenance: archi.linked.converter.core.ConversionProvenance.Run? = null,
    /**
     * Where each input file came from, from `--source-map`.
     *
     * Empty for a catalog committed beside the model, where the converting repository *is* the source
     * and `--git-provenance` describes it correctly. Non-empty when the descriptors were pulled: then
     * each file has its own repository and its own commit, and only the pull could know them.
     */
    val sourceMap: archi.linked.converter.core.SourceMap =
        archi.linked.converter.core.SourceMap.empty(),
    /**
     * Whether this model is built from more than one input file.
     *
     * It decides whether the semantic graph is partitioned by source. An emitter sees one call's worth
     * of input and cannot work this out for itself: in the index-driven and explicit-file-list modes a
     * model is built by several calls of one file each, so a call cannot tell a single-file model from
     * one file of a set. Only a directory input puts several files in one call.
     *
     * Getting it from the command rather than guessing is what keeps the two modes producing the same
     * graph layout for the same catalog. False by default, which is the honest answer for a caller
     * driving the emitter directly with one file — and a single-input conversion keeps the bare
     * `graph/semantic` regardless, because partitioning would name a graph after the only file there is.
     */
    val severalInputs: Boolean = false,
)
