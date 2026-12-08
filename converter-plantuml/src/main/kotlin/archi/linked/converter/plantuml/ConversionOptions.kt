package archi.linked.converter.plantuml

import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.TypeMapping
import java.io.File

/**
 * Options for a single PlantUML → RDF conversion run.
 *
 * @param nsPuml The notation ontology namespace. Defaults to the Linked.Archi UML 2.5.1
 *   ontology (`https://meta.linked.archi/uml/onto#`). Element and relationship types
 *   are resolved against this namespace using [UmlTypeDefaults] unless overridden
 *   by [typeMapping].
 */
data class ConversionOptions(
    val inputFile: File,
    val baseIri: String,
    val modelId: String,
    val nsCore: String = "https://meta.linked.archi/core#",
    val nsCoreVis: String = "https://meta.linked.archi/core-vis#",
    val nsPuml: String = "https://meta.linked.archi/uml/onto#",
    /**
     * The UML viewpoint namespace, whose individuals are the objects of
     * `arch:viewConformsToViewpoint` — `umlvp:SequenceDiagram` and the rest.
     *
     * Its own option rather than derived from [nsPuml]: the classes and the viewpoints are two
     * published documents in two namespaces, so deriving one from the other would break as soon as
     * someone repoints [nsPuml]. See [UmlTypeDefaults.viewpointIri].
     */
    val nsUmlViewpoints: String = archi.linked.converter.core.Conformance.ViewpointNamespaces.UML,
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
    val svgBaseIri: String? = null,
    val svgRelativePath: String? = null,
    val metadata: ModelMetadata? = null,
    /**
     * Map extension data onto the elements it annotates.
     *
     * Off by default for the same reason as BPMN's equivalent: turning annotations into triples
     * unasked would change the graph of every existing model.
     */
    val emitExtensionData: Boolean = false,
    /**
     * Extension data declared in the source file's `'!la-` comments.
     *
     * Read by the command rather than the emitter, because `render` reads the same file for its
     * own declarations and neither should parse it twice.
     */
    val annotations: InFileAnnotations = InFileAnnotations.NONE,
    /** Base for a link target written as a bare name, from `--ns-global-id`. */
    val nsGlobalId: String? = null,
    /**
     * How this run describes itself in PROV, or null to describe nothing.
     *
     * Resolved once per run by the command, so every model attributes itself to the same activity,
     * image and commit. See ADR 0008.
     */
    val runProvenance: archi.linked.converter.core.ConversionProvenance.Run? = null,
    /**
     * Fail rather than label a view with its own id, from `--require-title`.
     *
     * The sibling of `--require-id`: one is about the address being declared, this one about the
     * name. See [archi.linked.converter.core.DeclaredTitle].
     */
    val requireTitle: Boolean = false,
) {
    /** Label for the `arch:Model`, from the index `model:` entry when there is one. */
    val modelTitle: String? get() = metadata?.modelTitle

    /**
     * Prefixes for resolving CURIEs in extension data, most local declaration winning.
     *
     * The index is declared by whoever owns the pipeline and the source file by whoever owns the
     * diagram, so the file wins on the same prefix — it is the more specific statement, and the
     * author editing it can see it.
     */
    val extensionPrefixes: Map<String, String>
        get() = metadata?.prefixes.orEmpty() + annotations.prefixes

    /**
     * Every assertion to emit, from both routes.
     *
     * Additive rather than exclusive: the two routes exist because different people own them, so a
     * platform team's index entry and an author's comment on the same element are both wanted.
     */
    val extensionAssertions: List<archi.linked.converter.core.extension.ExtensionAssertion>
        get() = metadata?.assertions.orEmpty() + annotations.assertions

    /**
     * Assertions about the view itself, from both routes, additive for the same reason.
     *
     * The in-file ones arrive with a placeholder subject, since only the converter knows the view
     * id; the emitter resolves every one of these to the view IRI regardless, so the subject
     * string is only ever read back in a diagnostic.
     */
    val viewAssertions: List<archi.linked.converter.core.extension.ExtensionAssertion>
        get() = metadata?.viewAssertions.orEmpty() + annotations.viewAssertions

    /**
     * Assertions about the model, from the index only.
     *
     * A model spans files, so there is no in-file route: see [InFileAnnotations].
     */
    val modelAssertions: List<archi.linked.converter.core.extension.ExtensionAssertion>
        get() = metadata?.modelAssertions.orEmpty()

    /**
     * The view's architecture state, from the source file or the index, which must agree.
     *
     * Not resolved by precedence like [extensionPrefixes]: baseline and target are opposite claims
     * about one diagram, so a disagreement is refused rather than silently decided. See
     * [archi.linked.converter.core.ArchitectureState.reconcile].
     */
    val architectureState: archi.linked.converter.core.ArchitectureState?
        get() = archi.linked.converter.core.ArchitectureState.reconcile(
            inFile = annotations.architectureState,
            inIndex = metadata?.architectureState,
        ) { inputFile.name }
}
