package archi.linked.converter.leanix

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.DeclaredIdentity
import archi.linked.converter.core.DiagramsIndex
import archi.linked.converter.core.LifecycleState
import archi.linked.converter.core.ModelIdOption
import archi.linked.converter.core.OutputSpec
import archi.linked.converter.core.RdfIo
import archi.linked.converter.core.TypeMapping
import archi.linked.converter.core.UriUtil
import archi.linked.converter.core.cli.ProvenanceOptions
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.slf4j.LoggerFactory
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import java.io.File

@Command(
    name = "convert",
    mixinStandardHelpOptions = true,
    description = [
        "Convert a LeanIX export to Linked.Archi RDF.",
        "",
        "The input is the canonical export 'leanix-pull' writes, not a live workspace. Fetching is a",
        "separate step so that a conversion reads a file: the same export gives the same graph today",
        "and in six months, and the export itself can be reviewed as a diff before it becomes triples.",
        "",
        "  leanix-pull pull --subdomain acme --type BusinessCapability,Application,Interface \\",
        "    -o models/leanix/factsheets.json --write-index",
        "",
        "  leanix2linkedarchi convert models/leanix/factsheets.json \\",
        "    --diagrams-index models/leanix/factsheet-index.yaml \\",
        "    --diagrams-root models/leanix/ \\",
        "    --base-iri https://example.org/la/ --format TRIG -o out.trig",
    ],
)
class ConvertCommand : Runnable {

    private val log = LoggerFactory.getLogger(ConvertCommand::class.java)

    @Parameters(arity = "1..*", description = ["LeanIX export JSON file(s) or directory."])
    lateinit var inputs: List<File>

    @Option(names = ["-o", "--output"], required = true, description = [OutputSpec.OUTPUT_HELP])
    lateinit var outputs: List<String>

    // No longer required: the file extension answers this in nearly every invocation.
    //
    // The view profiles have something to drop here only when `--diagrams-export` was given, since a
    // fact sheet export on its own yields no `arch:View` — an inventory says what is in the workspace,
    // not what anyone chose to draw.
    @Option(names = ["--format"], description = [OutputSpec.FORMAT_HELP])
    var format: String? = null

    @Option(names = ["--base-iri"], required = true, description = ["Base IRI for minting resource IRIs."])
    lateinit var baseIri: String

    @Option(
        names = ["--require-id"],
        defaultValue = "false",
        description = ["Fail instead of deriving a model id from the input filename."],
    )
    var requireId: Boolean = false

    @Option(names = ["--model-id"], description = ["Model identifier. Derived from filename if omitted."])
    var modelId: String? = null

    @Option(
        names = ["--meta-model"],
        defaultValue = "v4",
        description = [
            "Which published SAP LeanIX meta model the workspace is shaped by: v4 | v3 " +
                "(default: \${DEFAULT-VALUE}).",
            "v4 types fact sheets in lmm: and conforms the model to lmmmm:LeanIXv4. v3 types them in " +
                "lmm3: and conforms to lmm3mm:LeanIXv3 — the right answer for a workspace that still has " +
                "UserGroup, Project, Process and TechPlatform fact sheets.",
            "v3 publishes fact sheet classes only, so a v3 run emits no LeanIX relationship classes. " +
                "The v4 ones are not borrowed: their endpoint shapes name v4 classes at both ends.",
        ],
    )
    var metaModel: String = LeanIxMetaModel.DEFAULT.token

    @Option(names = ["--type-mapping"], description = [
        "YAML type-mapping override. More useful here than for the other converters: a LeanIX " +
            "metamodel is configured per workspace, so this is how a workspace's own fact sheet " +
            "types are pointed at a published vocabulary.",
    ])
    var typeMappingFile: File? = null

    @Option(
        names = ["--diagrams-export"],
        description = [
            "LeanIX diagram export from 'leanix-pull pull-diagrams'. This is the only route to an " +
                "arch:View: a LeanIX diagram is a view, and a fact sheet export is not — it says what " +
                "is in the workspace, not what anyone chose to show. Converted alongside the inventory " +
                "so each view's nodes point at the elements it shows.",
        ],
    )
    var diagramsExport: File? = null

    @Option(
        names = ["--diagram-index"],
        description = [
            "Per-diagram YAML declaring each diagram's 'viewpoint:' and 'status:', keyed by LeanIX " +
                "diagram id. A viewpoint cannot be inferred — two published LeanIX viewpoints cover " +
                "identical concept sets — so this is where one is declared. Scaffolded by " +
                "'pull-diagrams --write-index'.",
        ],
    )
    var diagramIndexFile: File? = null

    @Option(
        names = ["--ns-viewpoints"],
        description = [
            "Namespace for a viewpoint written as a bare name in the diagram index (default: the " +
                "published LeanIX catalogue). An absolute IRI in the index bypasses this.",
        ],
    )
    var nsViewpoints: String = LeanIxVocabulary.NS_VIEWPOINTS

    @Option(names = ["--diagrams-index"], description = [
        "YAML index mapping export filenames to model IDs and publish status. When provided, only " +
            "indexed files are processed — every lifecycle state, unless --exclude-states says " +
            "otherwise. It is also the only route for extension data, since an export has no " +
            "extension point of its own.",
    ])
    var diagramsIndex: File? = null

    @Option(names = ["--diagrams-root"], description = [
        "Root directory for resolving relative file paths in the index.",
    ])
    var diagramsRoot: File? = null

    @Option(
        names = ["--exclude-states"],
        split = ",",
        description = [
            "Leave index entries in these lifecycle states out of the run. Every state is processed " +
                "by default. Accepted: draft, in-review, publish, deprecated, archived.",
        ],
    )
    var excludeStates: List<String> = emptyList()

    @Option(
        names = ["--emit-direct-rel-triples"],
        defaultValue = "true",
        negatable = true,
        fallbackValue = "true",
        description = [
            "Also emit the published unqualified predicate as a direct triple, e.g. " +
                "{src} lmm:uses {tgt}, bridged to the relationship resource with rdf:reifies (default). " +
                "--no-emit-direct-rel-triples leaves it out.",
        ],
    )
    var emitDirectRelTriples: Boolean = true

    @Option(
        names = ["--emit-extension-data"],
        defaultValue = "false",
        description = [
            "Map the index's 'elements:', 'links:' and 'data:' entries onto the fact sheets and the " +
                "model they annotate. Refer to a fact sheet by its id, its displayName or its name.",
        ],
    )
    var emitExtensionData: Boolean = false

    @Option(
        names = ["--ns-global-id"],
        description = [
            "Base IRI for link targets written without a prefix, so a bare id resolves into the " +
                "cross-model graph. Requires --emit-extension-data.",
        ],
    )
    var nsGlobalId: String? = null

    @Option(
        names = ["--ns-vocab"],
        description = [
            "Base IRI for everything the published LeanIX v4 ontology has no term for: completion, " +
                "lifecycle phases, subscriptions, tag groups, status, and workspace-defined fields. " +
                "The ontology declares no datatype properties, so without this those values are " +
                "dropped rather than minted into a namespace this converter does not own.",
        ],
    )
    var nsVocab: String? = null

    @Option(
        names = ["--factsheet-url-base"],
        description = [
            "Base URL for each fact sheet's schema:url, e.g. https://acme.leanix.net/acme/ — include the path " +
                "if the workspace sits on one. Defaults to what the export recorded. Pass an empty " +
                "value to emit no links.",
        ],
    )
    var factSheetUrlBase: String? = null

    @Option(
        names = ["--emit-stakeholders"],
        defaultValue = "false",
        description = [
            "Mint an arch:Stakeholder per subscriber and arch:conceptOwner from the accountable one, so " +
                "\"who owns this\" is answerable without knowing the graph came from LeanIX. Opt-in: it " +
                "creates resources for people, and the only identity an export offers is an email address, " +
                "which then appears in an IRI as well as in the lmm:subscriberEmail literal.",
        ],
    )
    var emitStakeholders: Boolean = false

    @Option(names = ["--emit-skos-labels"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitSkosLabels: Boolean = true

    @Option(names = ["--label-language"], defaultValue = "en",
        description = ["BCP-47 language tag for skos:prefLabel literals (default: \${DEFAULT-VALUE})."])
    var labelLanguage: String = "en"

    @Option(names = ["--emit-identifiers", "--emit-skos-notation"], defaultValue = "true", negatable = true, fallbackValue = "true",
        description = ["Write the identifier a source gives a thing as dcterms:identifier, and the name composed for a thing it gives none as skos:notation. --emit-skos-notation, this option's name up to 1.3.0, is still accepted."])
    var emitIdentifiers: Boolean = true

    /** `--git-provenance`, `--image-ref` and `--run-timestamp`, shared with the other converters. */
    @Mixin
    var provenanceOptions: ProvenanceOptions = ProvenanceOptions()

    override fun run() {
        // This command's own warnings go to both the log and stderr. The parser's and the emitter's go
        // to stderr only: both already log what they report, and routing their callback through the log
        // as well printed every one of them twice.
        val warn: (String) -> Unit = { message ->
            log.warn(message)
            System.err.println("[WARN] $message")
        }
        val report: (String) -> Unit = { message -> System.err.println("[WARN] $message") }
        val parser = LeanIxExportParser(report)
        val emitter = LinkedArchiEmitter(report)

        if (!emitExtensionData && nsGlobalId != null) {
            warn("--ns-global-id is ignored without --emit-extension-data: nothing else reads it.")
        }

        val typeMapping = TypeMapping.loadOrEmpty(typeMappingFile)
        // requireNotNull rather than error: a typo in an option is bad input, which CliRunner reports as
        // one [ERROR] line with exit code 2 instead of a stack trace with exit code 1.
        val selectedMetaModel = requireNotNull(LeanIxMetaModel.fromToken(metaModel)) {
            "Unknown --meta-model '$metaModel'. Accepted: ${LeanIxMetaModel.TOKENS}"
        }

        if (diagramIndexFile != null && diagramsExport == null) {
            warn(
                "--diagram-index is ignored without --diagrams-export: it annotates diagrams, and " +
                    "without the diagram export there are none to annotate."
            )
        }
        // Read once for the run rather than per input file. The diagrams belong to the workspace, not to
        // any one fact sheet export, and re-reading them per file would emit each view several times over
        // when a directory of exports is converted.
        val diagrams = diagramsExport?.let { LeanIxDiagramParser(report).parse(it) }
        val diagramIndex = DiagramIndex.load(diagramIndexFile.takeIf { diagrams != null }, warn)
        // Resolved before any parsing, so a malformed --output fails the run at once.
        val outputSpecs = OutputSpec.fromOptions(outputs, format, warn = warn)
        val merged = LinkedHashModel()

        val selection = DiagramsIndex.select(
            diagramsIndex, diagramsRoot, LifecycleState.selection(excludeStates),
        )

        // A directory input is expanded, then filtered like any other. Note that with an index each
        // file becomes its own model, so a directory of exports is a set of models — which is right:
        // two exports are two snapshots, and merging them into one model would interleave them.
        val activeInputs = if (selection.isIndexed) {
            inputs.flatMap { input ->
                if (input.isDirectory) {
                    input.walkTopDown()
                        .filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
                        .filter { selection.includes(it) }
                        .toList()
                } else if (selection.includes(input)) listOf(input) else emptyList()
            }
        } else {
            inputs.flatMap { input ->
                if (input.isDirectory) {
                    input.walkTopDown()
                        .filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
                        .toList()
                } else listOf(input)
            }
        }

        val explicitId = ModelIdOption.resolve(modelId, activeInputs.size, selection.isIndexed, onWarn = warn)

        // Once for the run, so every model attributes itself to the same activity, image and commit.
        val runProvenance = activeInputs.firstOrNull()?.let {
            // `--diagrams-index`, which names the models, and not `--diagram-index`, which only
            // annotates diagrams: the curated graph is derived from the one that defines the model.
            provenanceOptions.resolve(it, "leanix2linkedarchi", indexFile = diagramsIndex)
        }

        if (diagrams != null && activeInputs.size > 1) {
            warn(
                "${diagrams.diagrams.size} diagram(s) were read but ${activeInputs.size} fact sheet " +
                    "exports are being converted, which are ${activeInputs.size} separate models. The " +
                    "views are attached to '${activeInputs.first().name}' only, since a view belongs to " +
                    "one model and duplicating it across all of them would claim each model has its own " +
                    "copy of the same diagram."
            )
        }

        for (input in activeInputs) {
            require(input.exists()) { "Input not found: ${input.absolutePath}" }

            val meta = selection.metadataFor(input)
            val mid = DeclaredIdentity.modelId(
                declared = meta?.modelId ?: explicitId,
                inputFile = input,
                requireDeclared = requireId,
                onWarn = warn,
            )

            val model = parser.parse(input, mid)

            val opts = ConversionOptions(
                inputFile = input,
                baseIri = baseIri,
                modelId = mid,
                typeMapping = typeMapping,
                metaModel = selectedMetaModel,
                emitDirectRelTriples = emitDirectRelTriples,
                emitSkosLabels = emitSkosLabels,
                emitIdentifiers = emitIdentifiers,
                labelLanguage = labelLanguage,
                nsVocab = nsVocab?.let { UriUtil.ensureNamespaceTerminator(it) },
                // An explicit empty value means "no links", which is why this is not just an ?: chain:
                // the option has to be able to switch off what the export would otherwise supply.
                factSheetUrlBase = factSheetUrlBase?.takeIf { it.isNotBlank() }
                    ?: if (factSheetUrlBase == null) model.workspace?.url else null,
                metadata = meta,
                emitExtensionData = emitExtensionData,
                nsGlobalId = nsGlobalId?.let { UriUtil.ensureNamespaceTerminator(it) },
                emitStakeholders = emitStakeholders,
                // The first input only: the diagrams belong to the workspace, and a view belongs to one
                // model. See the warning above for the multi-input case.
                diagrams = diagrams.takeIf { input == activeInputs.first() },
                diagramIndex = diagramIndex,
                nsViewpoints = UriUtil.ensureNamespaceTerminator(nsViewpoints),
                runProvenance = runProvenance,
            )

            val rdf = emitter.emit(model, opts)
            rdf.namespaces.forEach { merged.setNamespace(it) }
            merged.addAll(rdf)
            log.info(
                "Converted: {} ({} fact sheets, {} relationships)",
                input.name, model.factSheets.size, model.relations.size,
            )
        }

        if (activeInputs.isEmpty() && selection.isIndexed) {
            warn("No input file matched the index. Check --diagrams-root and the file: paths.")
        }

        ConversionVerifier.reportOwnContract(merged, activeInputs.joinToString(", ") { it.name }, warn = warn)

        RdfIo.writeAll(merged, outputSpecs) { spec, triples ->
            log.info("Wrote {} triples to {}", triples, spec.file.path)
            println(
                "Wrote $triples triples to ${spec.file.path}" +
                    if (spec.profile.isFiltering) " [${spec.profile.id}]" else ""
            )
        }
    }
}
