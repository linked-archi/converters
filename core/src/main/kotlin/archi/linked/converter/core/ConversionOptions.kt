package archi.linked.converter.core

import java.io.File

/**
 * Base conversion options shared across all Linked.Archi converters.
 *
 * Notation-specific converters extend or compose this with additional options.
 */
open class ConversionOptions(
    /** Input source file */
    open val inputFile: File,
    /** Base IRI for minting all resource IRIs */
    open val baseIri: String,
    /** Stable model identifier used in minted IRIs */
    open val modelId: String,
    /** Linked.Archi core namespace */
    open val nsCore: String = NS_CORE_DEFAULT,
    /** Linked.Archi core-vis namespace */
    open val nsCoreVis: String = NS_CORE_VIS_DEFAULT,
    /** Type-mapping configuration */
    open val typeMapping: TypeMapping = TypeMapping.EMPTY,
    /** Emit skos:prefLabel for names */
    open val emitSkosLabels: Boolean = true,
    /**
     * BCP-47 language tag applied to `skos:prefLabel` literals.
     *
     * The Linked.Archi core SHACL shapes require `skos:prefLabel` to be an
     * `rdf:langString`, so labels are always language-tagged.
     */
    open val labelLanguage: String = LABEL_LANGUAGE_DEFAULT,
    /**
     * Write the identifier a source gives a thing as `dcterms:identifier`, and the name composed for a thing it
     * gives none as `skos:notation` (ADR 0012).
     */
    open val emitIdentifiers: Boolean = true,
    /** Emit shortcut {src} {pred} {tgt} triples when predicates are mapped */
    open val emitDirectRelTriples: Boolean = true,
    /** Include views/diagrams in output */
    open val includeViews: Boolean = true,
    /** Model metadata from diagrams-index (for batch conversion) */
    open val metadata: ModelMetadata? = null,
    /**
     * How this run describes itself in PROV, or null to describe nothing.
     *
     * Resolved once per run rather than per file, so every model a run produces attributes itself
     * to the same activity, the same image and the same commit.
     *
     * A `convert` command always supplies one. The activity and its agent replace the conversion
     * timestamp and the converter name that used to be emitted as `dct:created` and `dct:creator`,
     * so leaving them out would drop, rather than relocate, what the graph says about its own
     * making. What *is* opted into is the git description inside it — `--git-provenance`. Null
     * remains meaningful for a caller driving an emitter directly. See ADR 0008.
     */
    open val runProvenance: ConversionProvenance.Run? = null,
) {
    companion object {
        const val NS_CORE_DEFAULT = "https://meta.linked.archi/core#"
        const val NS_CORE_VIS_DEFAULT = "https://meta.linked.archi/core-vis#"
        const val LABEL_LANGUAGE_DEFAULT = "en"
    }
}
