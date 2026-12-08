package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.DeclaredIdentity
import archi.linked.converter.core.OutputFormat
import archi.linked.converter.core.OutputSpec
import archi.linked.converter.core.RdfIo
import archi.linked.converter.core.TypeMapping
import org.slf4j.LoggerFactory
import archi.linked.converter.core.cli.ProvenanceOptions
import picocli.CommandLine.Command
import picocli.CommandLine.Mixin
import picocli.CommandLine.Option
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime
import kotlin.io.path.absolutePathString

@Command(
    name = "convert",
    description = ["Convert an ArchiMate Exchange XML file to RDF."],
    mixinStandardHelpOptions = true
)
class ConvertCommand : Runnable {

    private val log = LoggerFactory.getLogger(javaClass)

    @Option(names = ["-i", "--input"], required = true) lateinit var input: File

    @Option(names = ["-o", "--output"], required = true, description = [OutputSpec.OUTPUT_HELP])
    lateinit var outputs: List<String>

    @Option(names = ["--format"], description = [OutputSpec.FORMAT_HELP]) var format: String? = null
    @Option(names = ["--base"], required = true) lateinit var base: String
    @Option(names = ["--model-id"]) var modelId: String? = null

    @Option(
        names = ["--require-id"],
        defaultValue = "false",
        description = ["Fail instead of deriving a model id from the input filename."]
    )
    var requireId: Boolean = false
    @Option(names = ["--ns-core"]) var nsCore: String = "https://meta.linked.archi/core#"
    @Option(names = ["--ns-archimate"]) var nsArchimate: String = "https://meta.linked.archi/archimate3/onto#"
    @Option(names = ["--ns-core-vis"]) var nsCoreVis: String = "https://meta.linked.archi/core-vis#"
    @Option(names = ["--type-mapping"]) var typeMappingFile: File? = null
    // Default flipped from false to true, so the same command line produces diagrams for every
    // notation. PlantUML and Structurizr (`--include-views`) and BPMN (`--include-di`) all default
    // to emitting them; ArchiMate alone dropped every view unless asked, which made "convert this
    // model" mean something different here than everywhere else. `--no-include-views` restores the
    // old behaviour.
    //
    // `negatable` needs an explicit `defaultValue` *and* `fallbackValue`, the same shape as
    // `--validate-refs` and `--emit-core-triples` below: without the fallback picocli treats the
    // positive form of a flag whose field is already true as a toggle, so `--include-views` would
    // switch views off. That trap has bitten this file twice; see the comments on both.
    @Option(names = ["--include-views"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var includeViews: Boolean = true

    /**
     * Drops coordinates and styling while keeping the views and their nodes.
     *
     * A narrower cut than `--no-include-views`, which drops the diagrams entirely. Use this when a
     * consumer wants to know what is drawn on which diagram but has no use for where.
     */
    @Option(names = ["--skip-visual-triples"]) var skipVisualTriples: Boolean = false
    @Option(names = ["--skip-no-element-ref"]) var skipNoElementRef: Boolean = false
    @Option(names = ["--emit-direct-rel-triples"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitDirectRelTriples: Boolean = true
    /**
     * Accepted and ignored. The qualified `{source} {qualifiedPred} {relationship}` triple is now
     * emitted unconditionally, as it is by every other converter, so this no longer changes the
     * output. Kept so existing command lines and scripts keep running.
     */
    @Option(
        names = ["--emit-qualified-rel-triples"],
        description = ["Deprecated and ignored: qualified relationship triples are always emitted."],
        hidden = true,
    )
    var emitQualifiedRelTriples: Boolean = false
    @Option(names = ["--strict-type-mapping"]) var strictTypeMapping: Boolean = false
    @Option(names = ["--skip-unmapped"]) var skipUnmapped: Boolean = false
    // `negatable` with an explicit default, like every other converter's boolean options. Without
    // it picocli *toggles* a flag whose field already defaults to true, so passing --validate-refs
    // turned reference validation off — the opposite of what it says.
    @Option(names = ["--validate-refs"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var validateRefs: Boolean = true
    @Option(names = ["--ns-global-id"]) var nsGlobalId: String? = null
    @Option(names = ["--ns-vocab"]) var nsVocab: String? = null
    @Option(names = ["--archi-base-url"]) var archiBaseUrl: String? = null
    // Same toggling trap as --validate-refs above, and worse in effect: passing --emit-core-triples
    // stripped `arch:Element`, `arch:QualifiedRelationship` and `arch:ModelConcept` from the output,
    // leaving a graph with no alignment to the core ontology for every core shape to reject.
    @Option(names = ["--emit-core-triples"], defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitCoreTriples: Boolean = true
    /**
     * Writes each connection's two ends as the first and last points of its route, placed where its
     * neighbouring points put them: straight across or straight up or down where they allow, as the tool
     * that wrote the file drew them (`LineEnds`). `--no-emit-line-ends` writes the bendpoints only, leaving
     * the ends to each reader. Negatable with an explicit fallback, for the toggling trap described above.
     */
    @Option(
        names = ["--emit-line-ends"],
        defaultValue = "true",
        negatable = true,
        fallbackValue = "true",
        description = ["Write each connection's ends as its route's first and last points (default: true)."],
    )
    var emitLineEnds: Boolean = true
    @Option(names = ["--path-model"]) var pathModel: String = "model"
    @Option(names = ["--path-element"]) var pathElement: String = "element"
    @Option(names = ["--path-relationship"]) var pathRelationship: String = "relationship"
    @Option(names = ["--path-view"]) var pathView: String = "view"
    @Option(names = ["--pretty-print"]) var prettyPrint: Boolean = false
    @Option(names = ["--label-language"], defaultValue = "en",
        description = ["BCP-47 language tag applied to skos:prefLabel/skos:definition when the source xml:lang is absent (default: \${DEFAULT-VALUE})."])
    var labelLanguage: String = "en"

    /** `--git-provenance`, `--image-ref` and `--run-timestamp`, shared with the other converters. */
    @Mixin
    var provenanceOptions: ProvenanceOptions = ProvenanceOptions()

    override fun run() {
        require(input.exists() && input.isFile) { "Input file does not exist: ${input.absolutePath}" }

        // The kinds are fixed by the Linked.Archi IRI layout (DD-41): an element is {ns}element/{id}
        // whatever these say. Accepted so a script passing them still runs, and said once.
        for ((flag, value, kind) in listOf(
            Triple("--path-element", pathElement, "element"),
            Triple("--path-relationship", pathRelationship, "relationship"),
            Triple("--path-view", pathView, "view"),
        )) {
            if (value != kind) {
                val message = "$flag is deprecated and ignored: the IRI layout fixes the kind segment as '$kind' (DD-41)"
                log.warn(message)
                System.err.println("[WARN] $message")
            }
        }

        val chosenModelId = DeclaredIdentity.modelId(
            declared = modelId,
            inputFile = input,
            requireDeclared = requireId,
            indexSupported = false,
        )

        val typeMapping: TypeMapping = typeMappingFile?.let {
            log.info("Loading type mapping from {}", it.absolutePath)
            TypeMapping.loadOrEmpty(it)
        } ?: TypeMapping.EMPTY

        val config = ConverterConfig(
            base = base.ensureTrailingSlash(),
            modelId = chosenModelId,
            nsCore = nsCore.ensureHashOrSlash(),
            nsArchimate = nsArchimate.ensureHashOrSlash(),
            nsCoreVis = nsCoreVis.ensureHashOrSlash(),
            includeViews = includeViews,
            skipVisualTriples = skipVisualTriples,
            skipNoElementRef = skipNoElementRef,
            emitDirectRelationshipTriples = emitDirectRelTriples,
            strictTypeMapping = strictTypeMapping,
            skipUnmapped = skipUnmapped,
            validateRefs = validateRefs,
            typeMapping = typeMapping,
            runTimestamp = OffsetDateTime.now(),
            pathModel = pathModel,
            pathElement = pathElement,
            pathRelationship = pathRelationship,
            pathView = pathView,
            emitCoreTriples = emitCoreTriples,
            emitLineEnds = emitLineEnds,
            nsVocab = nsVocab?.ensureHashOrSlash(),
            nsGlobalId = nsGlobalId?.ensureHashOrSlash(),
            archiBaseUrl = archiBaseUrl,
            prettyPrint = prettyPrint,
            sourceFile = input,
            runProvenance = provenanceOptions.resolve(input, "archimate2linkedarchi"),
            labelLanguage = labelLanguage,
        )

        // Resolved before parsing, so a malformed --output fails the run at once rather than after
        // the work is done. TRIG stays the format of last resort, as it has been here.
        val outputSpecs = OutputSpec.fromOptions(outputs, format, OutputFormat.TRIG) { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }

        log.info("Parsing Exchange XML: {}", input.absolutePath)
        val exchangeModel = Files.newInputStream(input.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = includeViews)
        }

        log.info("Parsed: {} elements, {} relationships, {} views",
            exchangeModel.elements.size, exchangeModel.relationships.size, exchangeModel.views.size)

        // Built once, written as many times as the run asked for. The graph is materialised anyway,
        // so the extra artifacts cost a filter and a serialisation rather than another parse — and,
        // more to the point, they all carry the same run description.
        val built = LinkedArchiEmitter.build(exchangeModel, config)
        val stats = built.stats

        RdfIo.writeAll(built.model, outputSpecs, config.nsCore, config.nsCoreVis, config.prettyPrint) { spec, triples ->
            log.info("Wrote {} triples ({}) to {}", triples, spec.format.name, spec.file.absolutePath)
            System.err.println(
                "Converted OK — $triples triples → ${spec.file.absolutePath}" +
                    if (spec.profile.isFiltering) " [${spec.profile.id}]" else ""
            )
        }

        log.info("Elements: {}/{}, Relationships: {}/{}, Triples: {}",
            stats.elementsEmitted, stats.elementsInput,
            stats.relationshipsEmitted, stats.relationshipsInput,
            stats.totalTriples)

        // Both sets were collected into ConversionStats and then read by nothing, so a property that
        // arrived as an unqueryable pair — or a @type that reached no class at all — was as silent as
        // if it had never been written. Reported here, bucketed by remedy, as the Structurizr
        // converter reports the same two situations.
        reportProperties(stats)

        log.info("Done.")
    }

    /**
     * Says what a property key or a `@type` value did not reach, and which option would reach it.
     *
     * To stderr as well as the log, because these are the author's to act on and a run that logs them
     * to a file nobody reads has told no one — the same reasoning the Structurizr and Backstage
     * converters apply to their own reports.
     */
    private fun reportProperties(stats: archi.linked.converter.archimate.rdf.ConversionStats) {
        fun warn(message: String) {
            log.warn(message)
            System.err.println("[WARN] $message")
        }

        // Bucketed by what the key looks like, because that decides the remedy. A leading colon is the
        // "promote me" marker and belongs with the plain keys — its fix is --ns-vocab. Only a key with
        // a prefix *before* the colon is a prefixed name whose prefix has to be declared.
        val needsVocab = stats.undefinedProperties.filter { !it.contains(':') || it.startsWith(':') }.sorted()
        if (needsVocab.isNotEmpty()) {
            warn(
                "${needsVocab.size} property key(s) reached the graph as schema:additionalProperty " +
                    "pairs rather than predicates you can query: ${needsVocab.joinToString(", ")}. " +
                    "Pass --ns-vocab <your namespace>, and write the key with a leading ':' in the " +
                    "model so it is promoted — e.g. ':costCentre'."
            )
        }
        val needsPrefix = stats.undefinedProperties.filter { it.contains(':') && !it.startsWith(':') }.sorted()
        if (needsPrefix.isNotEmpty()) {
            warn(
                "${needsPrefix.size} property key(s) are prefixed names whose prefix nothing declares, " +
                    "so they are emitted as schema:additionalProperty pairs rather than guessed at: " +
                    "${needsPrefix.joinToString(", ")}. Declare the prefix under 'namespaces:' in " +
                    "--type-mapping."
            )
        }
        if (stats.unresolvedTypes.isNotEmpty()) {
            warn(
                "${stats.unresolvedTypes.size} '@type' value(s) resolve to no class IRI, so no extra " +
                    "rdf:type was emitted: ${stats.unresolvedTypes.sorted().joinToString(", ")}. The " +
                    "value is kept as a schema:additionalProperty pair. Write an absolute IRI, a " +
                    "prefixed name whose prefix --type-mapping declares, or a bare local name with " +
                    "--ns-vocab set."
            )
        }
        if (stats.unresolvedObjectValues.isNotEmpty()) {
            warn(
                "${stats.unresolvedObjectValues.size} value(s) of a key declared under " +
                    "'object-properties:' resolve to no IRI, so no link was emitted: " +
                    "${stats.unresolvedObjectValues.sorted().joinToString("; ")}. The value is kept as " +
                    "a schema:additionalProperty pair rather than emitted as a literal, which would " +
                    "contradict the property's range. Write an absolute IRI, a prefixed name whose " +
                    "prefix --type-mapping declares, or a bare local name with --ns-vocab set."
            )
        }
    }
}

private fun String.ensureTrailingSlash(): String =
    if (this.endsWith("/")) this else "$this/"

private fun String.ensureHashOrSlash(): String =
    if (this.endsWith("#") || this.endsWith("/")) this else "$this#"
