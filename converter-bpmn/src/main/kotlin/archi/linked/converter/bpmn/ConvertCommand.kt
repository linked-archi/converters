package archi.linked.converter.bpmn

import archi.linked.converter.core.ConceptCollisions
import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.DeclaredIdentity
import archi.linked.converter.core.DiagramsIndex
import archi.linked.converter.core.IdentityAliases
import archi.linked.converter.core.IdentityLock
import archi.linked.converter.core.IriMinting
import archi.linked.converter.core.LifecycleState
import archi.linked.converter.core.ModelIdOption
import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.cli.CliRunner
import archi.linked.converter.core.OutputFormat
import archi.linked.converter.core.OutputSpec
import archi.linked.converter.core.RdfIo
import archi.linked.converter.core.TypeMapping
import archi.linked.converter.core.UriUtil
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.slf4j.LoggerFactory
import archi.linked.converter.core.cli.ProvenanceOptions
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import picocli.CommandLine.Spec
import java.io.File
import kotlin.system.exitProcess

@Command(
    name = "convert",
    mixinStandardHelpOptions = true,
    description = ["Convert one or more BPMN 2.0 XML files to a single RDF dataset aligned to Linked.Archi core."]
)
class ConvertCommand : Runnable {

    private val log = LoggerFactory.getLogger(ConvertCommand::class.java)

    @Spec lateinit var spec: CommandSpec

    @Parameters(arity = "1..*", description = ["Input BPMN 2.0 XML file(s) (.bpmn, .xml)."])
    lateinit var inputs: List<File>

    @Option(names = ["-o", "--output"], required = true, description = [OutputSpec.OUTPUT_HELP])
    lateinit var outputs: List<String>
    // Required, like every other converter's. It used to default to a urn: placeholder, which meant
    // an unconfigured run published IRIs under an unregistered URN namespace that dereferences
    // nowhere — and did so silently. A namespace is a publishing decision, so it is asked for.
    @Option(names = ["--base-iri"], required = true,
        description = ["Base IRI for minting all resource IRIs, e.g. https://example.org/la/."])
    lateinit var baseIri: String
    @Option(names = ["--model-id"]) var modelId: String? = null
    @Option(names = ["--format"]) var formatName: String? = null
    @Option(names = ["--ns-core"], defaultValue = "https://meta.linked.archi/core#") lateinit var nsCore: String
    @Option(names = ["--ns-core-vis"], defaultValue = "https://meta.linked.archi/core-vis#") lateinit var nsCoreVis: String
    // fallbackValue is required on a negatable option that defaults to true: without it picocli
    // treats the positive form as a toggle, so `--include-di` *disabled* DI and the views graph
    // vanished silently.
    @Option(names = ["--include-di"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var includeDi: Boolean = true
    @Option(names = ["--emit-ontology-imports"], defaultValue = "false") var emitOntologyImports: Boolean = false
    @Option(names = ["--type-mapping"]) var typeMappingFile: File? = null
    // On by default so a plain run produces canonical form. bpmn:name is kept either way — the
    // label is mirrored onto skos:prefLabel, never moved — so this adds triples and removes none.
    // fallbackValue is required on a negatable option defaulting to true; without it picocli
    // treats the positive form as a toggle and `--emit-skos-labels` would switch labels *off*.
    @Option(
        names = ["--emit-skos-labels"], defaultValue = "true", negatable = true, fallbackValue = "true",
        description = [
            "Mirror bpmn:name to a language-tagged skos:prefLabel, the canonical Linked.Archi " +
                "label required by bpmnsh:RequiredNameShape (default: \${DEFAULT-VALUE}). " +
                "bpmn:name is retained either way. --no-emit-skos-labels leaves the output " +
                "without labels, which no longer conforms to the published BPMN shapes."
        ]
    )
    var emitSkosLabels: Boolean = true

    @Option(names = ["--label-language"], defaultValue = "en",
        description = ["BCP-47 language tag for skos:prefLabel literals (default: \${DEFAULT-VALUE})."])
    var labelLanguage: String = "en"
    @Option(names = ["--emit-identifiers", "--emit-skos-notation"], defaultValue = "false",
        description = ["Write an element's bpmn:id as dcterms:identifier in place of bpmn:id. --emit-skos-notation, this option's name up to 1.3.0, is still accepted."])
    var emitIdentifiers: Boolean = false
    @Option(names = ["--emit-bpmn-source-target"], defaultValue = "false") var emitBpmnSourceTarget: Boolean = false
    @Option(names = ["--emit-raw-di-geometry"], defaultValue = "false") var emitRawDiGeometry: Boolean = false
    @Option(names = ["--dual-typing"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var dualTyping: Boolean = true
    @Option(names = ["--emit-direct-rel-triples"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitDirectRelationshipTriples: Boolean = true

    @Option(
        names = ["--emit-extension-data"],
        defaultValue = "false",
        description = [
            "Map foreign children of bpmn:extensionElements onto the elements they annotate, " +
                "taking each child's own qualified name as the predicate. Off by default, because " +
                "a file authored in a modelling tool carries that tool's own extension elements."
        ]
    )
    var emitExtensionData: Boolean = false

    @Option(
        names = ["--ns-global-id"],
        description = [
            "Base IRI for extension rdf:resource values written without a prefix, so a bare id " +
                "resolves into the cross-model graph. Requires --emit-extension-data."
        ]
    )
    var nsGlobalId: String? = null

    @Option(names = ["--diagrams-root"]) var diagramsRoot: File? = null
    @Option(names = ["--diagrams-index"]) var diagramsIndex: File? = null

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

    /** `--git-provenance`, `--image-ref` and `--run-timestamp`, shared with the other converters. */
    @Mixin
    var provenanceOptions: ProvenanceOptions = ProvenanceOptions()

    override fun run() {
        try {
            val totalStart = System.currentTimeMillis()
            // Resolved before any parsing, so a malformed --output fails the run at once rather than
            // after the work is done. TRIG stays the format of last resort, as it has been here.
            val outputSpecs = OutputSpec.fromOptions(outputs, formatName, OutputFormat.TRIG) { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }

            val metaModel = MetaModel.loadDefault()
            // A reference the file gets wrong is the author's to fix, so it is reported the same way
            // extension warnings are: stderr beside the log, never fatal.
            val converter = BpmnXmlToRdfConverter(metaModel) { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            // Extension warnings are the author's to act on, so they go to stderr beside the log.
            val emitter = LinkedArchiEmitter(metaModel) { System.err.println("[WARN] $it") }
            val typeMapping = TypeMapping.loadOrEmpty(typeMappingFile)

            // A namespace with nothing to apply it to is a run that will silently do less than the
            // author expects, which is worth a word rather than a shrug.
            if (!emitExtensionData && nsGlobalId != null) {
                val msg = "--ns-global-id is ignored without --emit-extension-data: nothing else reads it."
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            val merged = LinkedHashModel()
            var stats = ConversionStats()
            // Every file's namespace and ids, so references between files of this run can be joined.
            val convertedFiles = mutableListOf<CrossFileReferences.ConvertedFile>()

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
            if (activeInputs.isEmpty() && selection.isIndexed) {
                log.warn("No input file matched the diagram index. Check --diagrams-root and the file: paths.")
                System.err.println("[WARN] No input file matched the diagram index. Check --diagrams-root and the file: paths.")
            }
            val explicitId = ModelIdOption.resolve(modelId, activeInputs.size, selection.isIndexed) { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            // Once for the run, not once per file, so every model attributes itself to the same
            // activity, image and commit.
            val runProvenance = activeInputs.firstOrNull()?.let {
                provenanceOptions.resolve(it, "bpmn2linkedarchi", indexFile = diagramsIndex)
            }
            // BPMN ids are tool-assigned and only unique per file, so two views of one model can
            // both contain Task_1. Merging by IRI is intended; merging two *different* tasks is
            // not, and this catches it.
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

                val meta = selection.metadataFor(inputFile)
                val mid = DeclaredIdentity.modelId(
                    declared = meta?.modelId ?: explicitId,
                    inputFile = inputFile,
                    requireDeclared = requireId,
                ) { msg ->
                    log.warn(msg)
                    System.err.println("[WARN] $msg")
                }
                lock?.reconcile(
                    sourceKey = selection.pathOf(inputFile),
                    modelId = mid,
                    viewId = meta?.effectiveViewId,
                    formerModelIds = meta?.formerModelIds ?: emptyList(),
                    formerViewIds = meta?.formerViewIds ?: emptyList(),
                    state = meta?.state,
                    allowChange = allowIdentityChange,
                    allowStateChange = allowStateChange,
                )

                val opts = ConversionOptions(
                    inputFile = inputFile, baseIri = baseIri, modelId = mid,
                    nsCore = nsCore, nsCoreVis = nsCoreVis, typeMapping = typeMapping,
                    includeDi = includeDi, emitDirectRelationshipTriples = emitDirectRelationshipTriples,
                    directRelTriplesRequested = spec.commandLine().parseResult
                        .hasMatchedOption("--emit-direct-rel-triples"),
                    emitOntologyImports = emitOntologyImports, emitSkosLabels = emitSkosLabels,
                    labelLanguage = labelLanguage,
                    emitIdentifiers = emitIdentifiers, emitBpmnSourceTarget = emitBpmnSourceTarget,
                    emitRawDiGeometry = emitRawDiGeometry, dualTyping = dualTyping,
                    emitExtensionData = emitExtensionData,
                    nsGlobalId = nsGlobalId?.ensureHashOrSlash(),
                    diagramsRoot = diagramsRoot, metadata = meta,
                    runProvenance = runProvenance,
                )

                log.info("Converting BPMN: {}", inputFile.absolutePath)
                val t0 = System.currentTimeMillis()
                val cmofModel = converter.convert(xmlPath = inputFile.toPath(), baseIri = baseIri, includeDi = includeDi, emitOntologyImports = false)
                val t1 = System.currentTimeMillis()
                val emitted = emitter.emit(cmofModel, opts)
                val t2 = System.currentTimeMillis()
                convertedFiles += CrossFileReferences.ConvertedFile(
                    inputFile.name, CrossFileReferences.targetNamespaceOf(cmofModel), emitter.lastEmittedIds,
                )

                collisionsByModel.getOrPut(mid) { ConceptCollisions() }.inspect(emitted, inputFile.name)
                emitted.namespaces.forEach { merged.setNamespace(it) }
                merged.addAll(emitted)
                merged.addAll(aliasTriples(meta, mid, meta?.effectiveViewId))

                val fileStats = StatsCollector.collect(emitted, inputFile.name, mid, opts)
                stats = stats + fileStats.copy(parseTimeMs = t1 - t0, emitTimeMs = t2 - t1)
            }

            // Two files labelling one id with the same words spelled differently is not a collision:
            // reduce it to one label and report it, so what remains to fail on is a real conflict.
            collisionsByModel.forEach { (_, collisions) ->
                collisions.resolveLabelVariance(merged) { msg ->
                    log.warn(msg)
                    System.err.println("[WARN] $msg")
                }
            }
            collisionsByModel.forEach { (mid, collisions) -> collisions.requireNoCollisions(mid) }

            // A reference into another file of this run becomes that element's IRI; one into a file
            // the run did not convert stays {namespace}#{id} for a later join.
            val joined = CrossFileReferences.resolve(merged, convertedFiles, baseIri) { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            if (joined > 0) log.info("Joined {} reference(s) between the files of this run", joined)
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
                log.info("Done. Triples: {}, output: {}", triples, spec.file.absolutePath)
                System.err.println(
                    "Converted OK — $triples triples (${activeInputs.size} file(s)) → ${spec.file.absolutePath}" +
                        if (spec.profile.isFiltering) " [${spec.profile.id}]" else ""
                )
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
        viewId: String?,
    ): org.eclipse.rdf4j.model.Model {
        val aliases = LinkedHashModel()
        if (meta == null) return aliases
        val vf = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        val mint = IriMinting(vf, baseIri, "bpmn", modelId)
        val graph = mint.provenanceGraphIri()
        meta.formerModelIds.forEach { previousId ->
            val previous = IriMinting(vf, baseIri, "bpmn", previousId)
            aliases.addAll(IdentityAliases.emit(graph, mint.modelIri(), previous.modelIri()))
            // And the former id's IRI from before DD-41, which a consumer may hold as well.
            aliases.addAll(IdentityAliases.emit(graph, mint.modelIri(), previous.legacyModelIri()))
        }
        if (viewId != null) {
            meta.formerViewIds.forEach { previousId ->
                aliases.addAll(IdentityAliases.emit(graph, mint.viewIri(viewId), mint.viewIri(previousId)))
            }
        }
        return aliases
    }
}

/** A namespace IRI a local name can be appended to. See [UriUtil.ensureNamespaceTerminator]. */
private fun String.ensureHashOrSlash(): String = UriUtil.ensureNamespaceTerminator(this)
