package archi.linked.converter.backstage

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.DeclaredIdentity
import archi.linked.converter.core.DiagramsIndex
import archi.linked.converter.core.LifecycleState
import archi.linked.converter.core.ModelIdOption
import archi.linked.converter.core.OutputSpec
import archi.linked.converter.core.RdfIo
import archi.linked.converter.core.SourceMap
import archi.linked.converter.core.TypeMapping
import archi.linked.converter.core.UriUtil
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.slf4j.LoggerFactory
import archi.linked.converter.core.cli.ProvenanceOptions
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import java.io.File

@Command(
    name = "convert",
    mixinStandardHelpOptions = true,
    description = [
        "Convert Backstage catalog YAML to Linked.Archi RDF (Backstage ontology).",
        "",
        "Supports three input modes:",
        "  1. Explicit file list:    convert file1.yaml file2.yaml ...",
        "  2. Directory walk:         convert catalog/  (recursively finds all .yaml/.yml)",
        "  3. Index-driven:           convert *.yaml --diagrams-index index.yaml --diagrams-root ./",
        "",
        "The index-driven mode is recommended for multi-repo setups where catalog",
        "files are collected from multiple sources into a single directory."
    ]
)
class ConvertCommand : Runnable {

    private val log = LoggerFactory.getLogger(ConvertCommand::class.java)

    @Parameters(arity = "1..*", description = ["Input Backstage catalog YAML file(s) or directory."])
    lateinit var inputs: List<File>

    @Option(names = ["-o", "--output"], required = true, description = [OutputSpec.OUTPUT_HELP])
    lateinit var outputs: List<String>

    // No longer required: the file extension answers this in nearly every invocation.
    //
    // The view profiles are accepted here as everywhere, though a Backstage catalog has no diagrams
    // to drop — it emits no views graph and no arch:View — so `no-diagrams` produces the same file as
    // `full`. Refusing them would make the flag mean different things per converter for no gain.
    @Option(names = ["--format"], description = [OutputSpec.FORMAT_HELP])
    var format: String? = null

    @Option(names = ["--base-iri"], required = true, description = ["Base IRI for minting resource IRIs."])
    lateinit var baseIri: String

    @Option(
        names = ["--require-id"],
        defaultValue = "false",
        description = ["Fail instead of deriving a model id from the input filename."]
    )
    var requireId: Boolean = false

    @Option(names = ["--model-id"], description = ["Model identifier. Derived from filename if omitted."])
    var modelId: String? = null

    @Option(names = ["--type-mapping"], description = ["Optional YAML type-mapping override."])
    var typeMappingFile: File? = null

    @Option(names = ["--diagrams-index"], description = [
        "YAML index file mapping catalog filenames to model IDs and publish status.",
        "When provided, only indexed files are processed — every lifecycle state,",
        "unless --exclude-states says otherwise."
    ])
    var diagramsIndex: File? = null

    @Option(names = ["--diagrams-root"], description = [
        "Root directory for resolving relative file paths in the diagrams index."
    ])
    var diagramsRoot: File? = null

    @Option(
        names = ["--exclude-states"],
        split = ",",
        description = [
            "Leave index entries in these lifecycle states out of the run. Every state is " +
                "processed by default, so this is the only option that withholds one, and it " +
                "cannot name all of them. Accepted: draft, in-review, publish, deprecated, " +
                "archived."
        ]
    )
    var excludeStates: List<String> = emptyList()

    @Deprecated("Every state is processed by default, so there is nothing left to include.")
    @Option(
        names = ["--include-states"],
        split = ",",
        hidden = true,
        description = ["Deprecated and ignored: every state is processed by default."],
    )
    var includeStates: List<String> = emptyList()

    @Deprecated("Every state is processed by default, so there is nothing left to include.")
    @Option(names = ["--include-drafts"], hidden = true, defaultValue = "false",
        description = ["Deprecated and ignored: drafts are processed by default."])
    var includeDrafts: Boolean = false

    @Option(names = ["--emit-direct-rel-triples"], defaultValue = "true", negatable = true, fallbackValue = "true",
        description = ["Emit {src} bs:ownedBy {tgt} shortcut triples (default). --no-emit-direct-rel-triples leaves them out."])
    var emitDirectRelTriples: Boolean = true

    @Option(
        names = ["--emit-extension-data"],
        defaultValue = "false",
        description = [
            "Map the diagram index's 'elements:', 'links:' and 'data:' entries onto the entities, " +
                "the view and the model they annotate. A catalog file has no extension point of " +
                "its own, so the index is the only route here."
        ]
    )
    var emitExtensionData: Boolean = false

    @Option(
        names = ["--ns-global-id"],
        description = [
            "Base IRI for link targets written without a prefix, so a bare id resolves into the " +
                "cross-model graph. Requires --emit-extension-data."
        ]
    )
    var nsGlobalId: String? = null

    @Option(
        names = ["--ns-vocab"],
        description = [
            "Base IRI for metadata.annotations keys the published Backstage ontology has no term " +
                "for. Backstage states that the annotation vocabulary is open-ended, so a catalog " +
                "carries house keys no ontology will declare; without a namespace someone owns, " +
                "they reach the graph as nothing.",
            "A prefixed key such as 'gitlab.com/project-slug' also needs its prefix declared under " +
                "'namespaces:' in --type-mapping: minting only the tail would put every vendor's " +
                "'project-slug' on one predicate.",
            "Also where a spec.type, spec.lifecycle or API visibility value the ontology does not " +
                "name is minted, typed with its vocabulary's class (bs:ResourceType, …). Without it " +
                "such a value is left out and reported.",
        ]
    )
    var nsVocab: String? = null

    @Option(names = ["--emit-skos-labels"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitSkosLabels: Boolean = true

    @Option(names = ["--label-language"], defaultValue = "en",
        description = ["BCP-47 language tag for skos:prefLabel literals (default: \${DEFAULT-VALUE})."])
    var labelLanguage: String = "en"

    @Option(names = ["--emit-identifiers", "--emit-skos-notation"], defaultValue = "true", negatable = true, fallbackValue = "true",
        description = ["Write the identifier a source gives a thing as dcterms:identifier, and the name composed for a thing it gives none as skos:notation. --emit-skos-notation, this option's name up to 1.3.0, is still accepted."])
    var emitIdentifiers: Boolean = true

    @Option(
        names = ["--source-map"],
        description = [
            "Where each input file came from, written by 'backstage-pull pull'. Use it whenever the " +
                "descriptors were fetched from other repositories: --git-provenance describes the " +
                "repository doing the converting, which for a pulled catalog is not where any " +
                "descriptor came from, so the paths and forge URLs it records name files this " +
                "repository has never held.",
            "An entry wins over --git-provenance for the file it names. A file the map does not " +
                "mention falls back to it, with a warning.",
        ]
    )
    var sourceMapFile: File? = null

    /** `--git-provenance`, `--image-ref` and `--run-timestamp`, shared with the other converters. */
    @Mixin
    var provenanceOptions: ProvenanceOptions = ProvenanceOptions()

    override fun run() {
        val parser = BackstageParser()
        // Extension warnings are the author's to act on, so they go to stderr beside the log.
        val emitter = LinkedArchiEmitter { System.err.println("[WARN] $it") }

        // A namespace with nothing to apply it to is a run that will silently do less than the
        // author expects, which is worth a word rather than a shrug.
        if (!emitExtensionData && nsGlobalId != null) {
            val msg = "--ns-global-id is ignored without --emit-extension-data: nothing else reads it."
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }
        val typeMapping = TypeMapping.loadOrEmpty(typeMappingFile)
        // Resolved before any parsing, so a malformed --output fails the run at once rather than
        // after the work is done.
        val outputSpecs = OutputSpec.fromOptions(outputs, format) { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }
        val merged = LinkedHashModel()

        @Suppress("DEPRECATION")
        LifecycleState.redundantSelectionNotice(includeStates, includeDrafts)?.let { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }
        // Resolve index if provided; an absent index selects everything.
        val selection = DiagramsIndex.select(
            diagramsIndex, diagramsRoot, LifecycleState.selection(excludeStates),
        )

        // Determine active inputs. A directory input is expanded, then filtered like any other.
        val activeInputs = if (selection.isIndexed) {
            inputs.flatMap { input ->
                if (input.isDirectory) {
                    input.walkTopDown()
                        .filter { it.isFile && (it.extension == "yaml" || it.extension == "yml") }
                        .filter { selection.includes(it) }
                        .toList()
                } else if (selection.includes(input)) {
                    listOf(input)
                } else emptyList()
            }
        } else {
            inputs
        }

        val explicitId = ModelIdOption.resolve(modelId, activeInputs.size, selection.isIndexed) { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }

        // Once for the run, not once per file, so every model attributes itself to the same
        // activity, image and commit.
        val runProvenance = activeInputs.firstOrNull()?.let {
            provenanceOptions.resolve(it, "backstage2linkedarchi", indexFile = diagramsIndex)
        }

        // Where each descriptor came from, when it did not come from this repository. Loaded before
        // any conversion so a malformed map fails the run at once.
        val sourceMap = SourceMap.load(sourceMapFile)
        if (sourceMapFile != null && sourceMap.isEmpty) {
            val msg = "${sourceMapFile!!.name} describes no sources, so every input falls back to " +
                "this repository's git for its provenance. Re-run the pull that writes it."
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }

        // Which model each input belongs to, resolved before any conversion so the count below is
        // known while the first file is being emitted. The emitter partitions its semantic graph by
        // source only for a model built from several files, and it is called once per input — so
        // without this the index-driven mode, where a model is many one-file calls, would look like a
        // set of single-file models and produce one shared graph.
        val modelIdOf = activeInputs.associateWith { input ->
            require(input.exists()) { "Input not found: ${input.absolutePath}" }
            DeclaredIdentity.modelId(
                declared = selection.metadataFor(input)?.modelId ?: explicitId,
                inputFile = input,
                requireDeclared = requireId,
            )
        }
        val inputsPerModel = modelIdOf.values.groupingBy { it }.eachCount()

        for (input in activeInputs) {
            val meta = selection.metadataFor(input)
            val mid = modelIdOf.getValue(input)

            val model = if (input.isDirectory) parser.parseDirectory(input, mid)
                        else parser.parse(input, mid)

            val opts = ConversionOptions(
                inputFile = input, baseIri = baseIri, modelId = mid,
                typeMapping = typeMapping, emitDirectRelTriples = emitDirectRelTriples,
                emitSkosLabels = emitSkosLabels, emitIdentifiers = emitIdentifiers,
                labelLanguage = labelLanguage,
                metadata = meta,
                emitExtensionData = emitExtensionData,
                nsGlobalId = nsGlobalId?.let { UriUtil.ensureNamespaceTerminator(it) },
                nsVocab = nsVocab?.let { UriUtil.ensureNamespaceTerminator(it) },
                runProvenance = runProvenance,
                sourceMap = sourceMap,
                severalInputs = (inputsPerModel[mid] ?: 1) > 1,
            )
            val rdf = emitter.emit(model, opts)
            rdf.namespaces.forEach { merged.setNamespace(it) }
            merged.addAll(rdf)
            log.info("Converted: {} ({} entities, {} relationships)", input.name, model.entities.size, model.relationships.size)
        }

        if (activeInputs.isEmpty() && selection.isIndexed) {
            log.warn("No input file matched the diagram index. Check --diagrams-root and the file: paths.")
            System.err.println("[WARN] No input file matched the diagram index. Check --diagrams-root and the file: paths.")
        }

        // Last act before writing: check the contract this converter is answerable for, while the
        // inputs that produced the graph are still nameable.
        ConversionVerifier.reportOwnContract(merged, activeInputs.joinToString(", ") { it.name }) { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }

        RdfIo.writeAll(merged, outputSpecs) { spec, triples ->
            log.info("Done. {} triples → {}", triples, spec.file.absolutePath)
            System.err.println(
                "Converted OK — $triples triples (${activeInputs.size} file(s)) → ${spec.file.absolutePath}" +
                    if (spec.profile.isFiltering) " [${spec.profile.id}]" else ""
            )
        }
    }

}
