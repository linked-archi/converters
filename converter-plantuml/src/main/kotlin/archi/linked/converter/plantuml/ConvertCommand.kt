package archi.linked.converter.plantuml

import archi.linked.converter.core.ConceptCollisions
import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.DeclaredIdentity
import archi.linked.converter.core.DiagramsIndex
import archi.linked.converter.core.IdentityAgreement
import archi.linked.converter.core.IdentityAliases
import archi.linked.converter.core.IdentityLock
import archi.linked.converter.core.IriMinting
import archi.linked.converter.core.LifecycleState
import archi.linked.converter.core.ModelIdOption
import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.OutputFormat
import archi.linked.converter.core.OutputSpec
import archi.linked.converter.core.RdfIo
import archi.linked.converter.core.TypeMapping
import archi.linked.converter.core.UriUtil
import archi.linked.converter.core.cli.CliRunner
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.slf4j.LoggerFactory
import archi.linked.converter.core.cli.ProvenanceOptions
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import java.io.File
import kotlin.system.exitProcess

@Command(
    name = "convert",
    mixinStandardHelpOptions = true,
    description = [
        "Convert one or more PlantUML files to a single RDF dataset aligned to Linked.Archi core.",
        "",
        "Supported diagram types: class, component, sequence, use case.",
        "",
        "Output graphs (per model):",
        "  - .../graph/semantic   — elements + relationships (arch: dual-typed)",
        "  - .../graph/views      — archvis: nodes/links (when --include-views)",
        "  - .../graph/provenance — created timestamp, source file, converter id"
    ]
)
class ConvertCommand : Runnable {

    private val log = LoggerFactory.getLogger(ConvertCommand::class.java)

    @Parameters(arity = "1..*", description = ["Input PlantUML file(s) (.puml, .plantuml, .pu)."])
    lateinit var inputs: List<File>

    @Option(names = ["-o", "--output"], required = true, description = [OutputSpec.OUTPUT_HELP])
    lateinit var outputs: List<String>

    // Required, like every other converter's. It used to default to a urn: placeholder, which meant
    // an unconfigured run published IRIs under an unregistered URN namespace that dereferences
    // nowhere — and did so silently. A namespace is a publishing decision, so it is asked for.
    @Option(names = ["--base-iri"], required = true,
        description = ["Base IRI for minting all resource IRIs, e.g. https://example.org/la/."])
    lateinit var baseIri: String

    @Option(
        names = ["--emit-extension-data"],
        defaultValue = "false",
        description = [
            "Map extension data onto the elements it annotates, from '!la-link / '!la-data comments " +
                "in the source and from elements: entries in the diagram index. Off by default, " +
                "because turning annotations into triples unasked would change every existing model."
        ]
    )
    var emitExtensionData: Boolean = false

    @Option(
        names = ["--ns-global-id"],
        description = [
            "Base IRI for extension link targets written without a prefix, so a bare id resolves " +
                "into the cross-model graph. Requires --emit-extension-data."
        ]
    )
    var nsGlobalId: String? = null

    @Option(names = ["--model-id"], description = ["Model identifier. Ignored when multiple inputs are given."])
    var modelId: String? = null

    @Option(names = ["--format"], description = ["Output RDF format: TURTLE | TRIG | JSONLD | RDFXML | NTRIPLES | NQUADS."])
    var formatName: String? = null

    @Option(names = ["--ns-core"], defaultValue = "https://meta.linked.archi/core#")
    lateinit var nsCore: String

    @Option(names = ["--ns-core-vis"], defaultValue = "https://meta.linked.archi/core-vis#")
    lateinit var nsCoreVis: String

    @Option(names = ["--ns-puml"], defaultValue = "https://meta.linked.archi/uml/onto#")
    lateinit var nsPuml: String

    @Option(
        names = ["--ns-uml-viewpoints"],
        defaultValue = "https://meta.linked.archi/uml/viewpoints#",
        description = [
            "Namespace of the UML viewpoint individuals used as arch:viewConformsToViewpoint values.",
            "Separate from --ns-puml because classes and viewpoints are two published documents.",
        ],
    )
    lateinit var nsUmlViewpoints: String

    @Option(names = ["--type-mapping"], description = ["Optional YAML type-mapping file."])
    var typeMappingFile: File? = null

    @Option(names = ["--include-views"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var includeViews: Boolean = true

    @Option(names = ["--emit-direct-rel-triples"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitDirectRelTriples: Boolean = true

    @Option(names = ["--emit-skos-labels"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitSkosLabels: Boolean = true

    @Option(names = ["--label-language"], defaultValue = "en",
        description = ["BCP-47 language tag for skos:prefLabel literals (default: \${DEFAULT-VALUE})."])
    var labelLanguage: String = "en"

    @Option(names = ["--emit-identifiers", "--emit-skos-notation"], defaultValue = "true", negatable = true, fallbackValue = "true",
        description = ["Write the identifier a source gives a thing as dcterms:identifier, and the name composed for a thing it gives none as skos:notation. --emit-skos-notation, this option's name up to 1.3.0, is still accepted."])
    var emitIdentifiers: Boolean = true

    @Option(names = ["--diagrams-root"])
    var diagramsRoot: File? = null

    @Option(names = ["--diagrams-index"])
    var diagramsIndex: File? = null

    @Option(
        names = ["--exclude-states"],
        split = ",",
        description = [
            "Leave index entries in these lifecycle states out of the run. Every state is " +
                "converted by default, so this is the only option that withholds one, and it " +
                "cannot name all of them. Accepted: draft, in-review, publish, deprecated, " +
                "archived."
        ]
    )
    var excludeStates: List<String> = emptyList()

    @Deprecated("Every state is converted by default, so there is nothing left to include.")
    @Option(
        names = ["--include-states"],
        split = ",",
        hidden = true,
        description = ["Deprecated and ignored: every state is converted by default."],
    )
    var includeStates: List<String> = emptyList()

    @Deprecated("Every state is converted by default, so there is nothing left to include.")
    @Option(names = ["--include-drafts"], hidden = true, defaultValue = "false",
        description = ["Deprecated and ignored: drafts are converted by default."])
    var includeDrafts: Boolean = false

    @Option(
        names = ["--require-id"],
        defaultValue = "false",
        description = [
            "Fail instead of deriving a model id from the input filename. Set this in publishing " +
                "pipelines so a model is only published under a declared id."
        ]
    )
    var requireId: Boolean = false

    @Option(
        names = ["--require-title"],
        defaultValue = "false",
        description = [
            "Fail instead of labelling a view with its own id when neither the diagram index nor " +
                "the diagram declares a title. Without it the run warns and falls back. The " +
                "sibling of --require-id: that one is about the address, this one about the name."
        ]
    )
    var requireTitle: Boolean = false

    @Option(
        names = ["--allow-identity-change"],
        defaultValue = "false",
        description = [
            "Accept a model or view id that differs from the one recorded in identity-lock.yaml, " +
                "and update the record. Without this, an undeclared change fails the run."
        ]
    )
    var allowIdentityChange: Boolean = false

    @Option(
        names = ["--allow-state-change"],
        defaultValue = "false",
        description = [
            "Accept a lifecycle state that the recorded one cannot legally move to, and update " +
                "the record. Without this, an illegal transition fails the run."
        ]
    )
    var allowStateChange: Boolean = false

    @Option(names = ["--svg-base-iri"])
    var svgBaseIri: String? = null

    /** `--git-provenance`, `--image-ref` and `--run-timestamp`, shared with the other converters. */
    @Mixin
    var provenanceOptions: ProvenanceOptions = ProvenanceOptions()

    /**
     * How this run describes itself, resolved once for the whole run.
     *
     * Per run and not per file, so every model this command writes attributes itself to the same
     * activity, the same image and the same commit.
     */
    private var runProvenance: archi.linked.converter.core.ConversionProvenance.Run? = null

    override fun run() {
        try {
            // Resolved before any parsing, so a malformed --output fails the run at once rather than
            // after the work is done. TURTLE stays the format of last resort, as it has been here.
            val outputSpecs = OutputSpec.fromOptions(outputs, formatName, OutputFormat.TURTLE) { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            val parser = PlantUmlParser()
            // Extension warnings are the author's to act on, so they go to stderr beside the log.
            val emitter = LinkedArchiEmitter { System.err.println("[WARN] $it") }
            val typeMapping = TypeMapping.loadOrEmpty(typeMappingFile)

            // A namespace with nothing to apply it to is a run that will silently do less than
            // the author expects, which is worth a word rather than a shrug.
            if (!emitExtensionData && nsGlobalId != null) {
                val msg = "--ns-global-id is ignored without --emit-extension-data: nothing else reads it."
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            val merged = LinkedHashModel()

            @Suppress("DEPRECATION")
            val deprecatedFlags =
                LifecycleState.redundantSelectionNotice(includeStates, includeDrafts)
            deprecatedFlags?.let {
                log.warn(it)
                System.err.println("[WARN] $it")
            }
            val selection = DiagramsIndex.select(
                diagramsIndex, diagramsRoot, LifecycleState.selection(excludeStates),
            )
            val activeInputs = inputs.filter { selection.includes(it) }
            // Resolved from a source file, because locating the repository needs one. Any of them
            // will do: they are all in the same checkout.
            runProvenance = activeInputs.firstOrNull()?.let {
                provenanceOptions.resolve(it, "plantuml2linkedarchi", indexFile = diagramsIndex)
            }
            if (activeInputs.isEmpty() && selection.isIndexed) {
                log.warn("No input file matched the diagram index. Check --diagrams-root and the file: paths.")
                System.err.println("[WARN] No input file matched the diagram index. Check --diagrams-root and the file: paths.")
            }
            val explicitId = ModelIdOption.resolve(modelId, activeInputs.size, selection.isIndexed) { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            // Views of one model share one namespace, so the same local id in two files merges.
            // Track it per model to tell a real merge from an accidental one. Relationships need
            // this more than elements here: a PlantUML element id is the slugified display name, so
            // two views agreeing on the id agree on the name, whereas a relationship id is
            // synthesised from its endpoints and its per-file repeat counter, so two views
            // connecting the same pair collide while saying different things.
            val collisionsByModel = mutableMapOf<String, ConceptCollisions>()
            // Record of what has been published, so a renamed id or an illegal state move is a
            // deliberate act.
            val lock = IdentityLock.beside(diagramsIndex)
            lock?.reconcileWithheld(selection.withheld, allowStateChange)?.forEach { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }

            for (inputFile in activeInputs) {
                require(inputFile.exists()) { "Input file does not exist: ${inputFile.absolutePath}" }

                val relPath = selection.pathOf(inputFile)
                val meta = selection.metadataFor(inputFile)
                // A .puml can declare its own identity in header comments. The index may declare
                // the same thing; agreement is required, disagreement fails the run.
                val declared = InFileIdentity.read(inputFile)
                val mid = DeclaredIdentity.modelId(
                    declared = IdentityAgreement.reconcile(
                        "model", declared.modelId, meta?.modelId ?: explicitId, inputFile, diagramsIndex,
                    ),
                    inputFile = inputFile,
                    requireDeclared = requireId,
                ) { msg ->
                    log.warn(msg)
                    System.err.println("[WARN] $msg")
                }
                // Without a declared view id the view falls back to the model id: one file, one
                // model, one view.
                val vid = DeclaredIdentity.viewId(
                    IdentityAgreement.reconcile(
                        "view", declared.viewId, meta?.effectiveViewId, inputFile, diagramsIndex,
                    ),
                    inputFile,
                ) ?: mid
                lock?.reconcile(
                    sourceKey = relPath,
                    modelId = mid,
                    viewId = vid,
                    formerModelIds = meta?.formerModelIds ?: emptyList(),
                    formerViewIds = meta?.formerViewIds ?: emptyList(),
                    state = meta?.state,
                    allowChange = allowIdentityChange,
                    allowStateChange = allowStateChange,
                )
                // The SVG belongs to the view, so it is named after it — and must match what
                // `render` writes for the same entry.
                val svgRelPath = File(relPath).parent?.let { "$it/$vid.svg" } ?: "$vid.svg"

                log.info("Parsing: {}", inputFile.absolutePath)
                // The same file also carries its identity declarations, read above; this is the
                // extension half of the same convention.
                // Read whatever the flag, because '!la-architecture-state is not extension data and
                // is not gated by it. The gate still applies to the assertions, in the emitter — so
                // without --emit-extension-data these are parsed, and only the state is emitted.
                // A misspelled directive is therefore reported either way, which is where it helps.
                val annotations = InFileAnnotations.read(inputFile) { msg ->
                    log.warn(msg)
                    System.err.println("[WARN] $msg")
                }
                    // The parser cannot know the view id — it is resolved here, from the index
                    // or from the filename — so view-level statements get it now, before any
                    // diagnostic about them has to name a subject.
                    .withViewSubject(vid)

                val pumlModel = parser.parse(inputFile, mid, vid)

                val opts = ConversionOptions(
                    inputFile = inputFile,
                    baseIri = baseIri,
                    modelId = mid,
                    nsCore = nsCore,
                    nsCoreVis = nsCoreVis,
                    nsPuml = nsPuml,
                    nsUmlViewpoints = nsUmlViewpoints,
                    typeMapping = typeMapping,
                    emitDirectRelTriples = emitDirectRelTriples,
                    emitSkosLabels = emitSkosLabels,
                    labelLanguage = labelLanguage,
                    emitIdentifiers = emitIdentifiers,
                    includeViews = includeViews,
                    svgBaseIri = svgBaseIri,
                    svgRelativePath = svgRelPath,
                    metadata = meta,
                    emitExtensionData = emitExtensionData,
                    annotations = annotations,
                    nsGlobalId = nsGlobalId?.ensureHashOrSlash(),
                    requireTitle = requireTitle,
                    runProvenance = runProvenance,
                )

                val emitted = emitter.emit(pumlModel, opts)
                collisionsByModel.getOrPut(mid) { ConceptCollisions() }.inspect(emitted, inputFile.name)
                emitted.namespaces.forEach { merged.setNamespace(it) }
                merged.addAll(emitted)
                merged.addAll(aliasTriples(meta, mid, vid))

                log.info("  {} elements, {} relationships, {} views",
                    pumlModel.elements.size, pumlModel.relationships.size, pumlModel.views.size)
            }

            // After every view is in: an id that means two different things is a defect in the
            // grouping, and silently unioning the triples would hide it.
            //
            // One spelling difference is not that, though. A relationship id folds case and
            // punctuation out of the label deliberately, so `Show offers` and `show offers` were
            // always meant to be one resource — but both views emitted a prefLabel for it, and two
            // prefLabels in one language is not a legal SKOS resource. Reduce to one and say so,
            // before deciding what is left to fail on.
            collisionsByModel.forEach { (_, collisions) ->
                collisions.resolveLabelVariance(merged) { msg ->
                    log.warn(msg)
                    System.err.println("[WARN] $msg")
                }
            }
            collisionsByModel.forEach { (mid, collisions) -> collisions.requireNoCollisions(mid) }
            // Only once every file has been accepted: a failed run must not record identities.
            lock?.write()

            // Last act before writing: check the contract this converter is answerable for, while
            // the inputs that produced the graph are still nameable.
            ConversionVerifier.reportOwnContract(
                merged, activeInputs.joinToString(", ") { it.name }, nsCore, nsCoreVis,
            ) { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }

            RdfIo.writeAll(merged, outputSpecs, nsCore, nsCoreVis) { spec, triples ->
                val msg = "Converted OK — $triples triples (${activeInputs.size} file(s)) -> " +
                    spec.file.absolutePath +
                    if (spec.profile.isFiltering) " [${spec.profile.id}]" else ""
                log.info(msg)
                System.err.println(msg)
            }
        } catch (ex: Exception) {
            // Bad input needs the message, not a stack trace; a defect needs both.
            if (CliRunner.isUserError(ex)) log.error("Conversion failed: {}", ex.message)
            else log.error("Conversion failed: {}", ex.message, ex)
            System.err.println("[ERROR] Conversion failed: ${ex.message}")
            exitProcess(2)
        }
    }

    /**
     * Alias triples for the IDs [meta] declares as superseded, in the model's provenance graph.
     *
     * A superseded model ID relocates the whole namespace, so the model IRI is aliased. A
     * superseded view ID relocates that view only. The declaration is the source: the aliases are
     * emitted on every run for as long as `formerIds:` names them, so a re-publish does not drop
     * them from the graph.
     */
    private fun aliasTriples(
        meta: ModelMetadata?,
        modelId: String,
        viewId: String,
    ): org.eclipse.rdf4j.model.Model {
        val aliases = LinkedHashModel()
        if (meta == null) return aliases
        val vf = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        val mint = IriMinting(vf, baseIri, "plantuml", modelId)
        val graph = mint.provenanceGraphIri()
        meta.formerModelIds.forEach { previousId ->
            val previous = IriMinting(vf, baseIri, "plantuml", previousId)
            aliases.addAll(IdentityAliases.emit(graph, mint.modelIri(), previous.modelIri()))
            // And the former id's IRI from before DD-41, which a consumer may hold as well.
            aliases.addAll(IdentityAliases.emit(graph, mint.modelIri(), previous.legacyModelIri()))
        }
        meta.formerViewIds.forEach { previousId ->
            aliases.addAll(IdentityAliases.emit(graph, mint.viewIri(viewId), mint.viewIri(previousId)))
        }
        return aliases
    }
}

/** A namespace IRI a local name can be appended to. See [UriUtil.ensureNamespaceTerminator]. */
private fun String.ensureHashOrSlash(): String = UriUtil.ensureNamespaceTerminator(this)
