package archi.linked.converter.structurizr

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.DeclaredIdentity
import archi.linked.converter.core.ModelIdOption
import archi.linked.converter.core.OutputSpec
import archi.linked.converter.core.RdfIo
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
    description = ["Convert Structurizr workspace JSON to Linked.Archi RDF (C4 ontology)."]
)
class ConvertCommand : Runnable {

    private val log = LoggerFactory.getLogger(ConvertCommand::class.java)

    @Parameters(arity = "1..*", description = ["Input Structurizr workspace JSON file(s)."])
    lateinit var inputs: List<File>

    @Option(names = ["-o", "--output"], required = true, description = [OutputSpec.OUTPUT_HELP])
    lateinit var outputs: List<String>

    // No longer required: the file extension answers this in nearly every invocation, and
    // `OutputFormat.fromFileName` had been doing so for three of the six converters already.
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

    @Option(names = ["--include-views"], defaultValue = "true", negatable = true, fallbackValue = "true", description = ["Emit views graph."])
    var includeViews: Boolean = true

    @Option(names = ["--emit-direct-rel-triples"], defaultValue = "true", negatable = true, fallbackValue = "true",
        description = ["Emit {src} c4:uses {tgt} shortcut triples (default). --no-emit-direct-rel-triples leaves them out."])
    var emitDirectRelTriples: Boolean = true

    @Option(names = ["--emit-skos-labels"], defaultValue = "true", negatable = true, fallbackValue = "true", description = ["Emit skos:prefLabel."])
    var emitSkosLabels: Boolean = true

    @Option(names = ["--label-language"], defaultValue = "en",
        description = ["BCP-47 language tag for skos:prefLabel literals (default: \${DEFAULT-VALUE})."])
    var labelLanguage: String = "en"

    @Option(names = ["--emit-identifiers", "--emit-skos-notation"], defaultValue = "true", negatable = true, fallbackValue = "true",
        description = ["Write the identifier a source gives a thing as dcterms:identifier, and the name composed for a thing it gives none as skos:notation. --emit-skos-notation, this option's name up to 1.3.0, is still accepted."])
    var emitIdentifiers: Boolean = true

    @Option(
        names = ["--ns-vocab"],
        description = [
            "Base IRI for workspace 'properties' keys with no published term — architect, " +
                "leanIXUrl, runwayUrl and the rest, which are chosen per organisation so no " +
                "ontology can declare them. Without this they are still emitted, as " +
                "schema:additionalProperty pairs rather than as predicates you can query.",
        ],
    )
    var nsVocab: String? = null

    @Option(
        names = ["--ns-global-id"],
        description = [
            "Base IRI for the cross-model graph. A property keyed '@id' becomes owl:sameAs " +
                "<base><value>, joining this element to the same thing described in LeanIX, " +
                "ArchiMate or Backstage.",
        ],
    )
    var nsGlobalId: String? = null

    @Option(
        names = ["--iri-from-dsl-identifier"],
        defaultValue = "false",
        description = [
            "Mint element IRIs from structurizr.dsl.identifier where the workspace supplies one, " +
                "instead of the numeric export id. Stable across re-exports, but it MOVES every " +
                "affected IRI — an identity change, so re-convert rather than flipping this on a " +
                "published graph.",
        ],
    )
    var iriFromDslIdentifier: Boolean = false

    /** `--git-provenance`, `--image-ref` and `--run-timestamp`, shared with the other converters. */
    @Mixin
    var provenanceOptions: ProvenanceOptions = ProvenanceOptions()

    override fun run() {
        // Both the parser and the emitter have something to say that a log alone does not deliver:
        // constructs the published vocabulary cannot express, and property values that reached the
        // graph only as reified pairs. A run that logs those has told nobody.
        val report: (String) -> Unit = { msg ->
            log.info(msg)
            System.err.println("[INFO] $msg")
        }
        val parser = StructurizrParser(report)
        val emitter = LinkedArchiEmitter(report)
        val typeMapping = TypeMapping.loadOrEmpty(typeMappingFile)
        // Resolved before any parsing, so a malformed --output fails the run in the first moment
        // rather than after the work is done.
        val outputSpecs = OutputSpec.fromOptions(outputs, format) { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }
        val merged = LinkedHashModel()
        // Once for the run, not once per file, so every model attributes itself to the same
        // activity, image and commit.
        val runProvenance = inputs.firstOrNull()?.let {
            provenanceOptions.resolve(it, "structurizr2linkedarchi")
        }
        // No diagram index here, so --model-id is the only way to name a model explicitly —
        // and it can only name one.
        val explicitId = ModelIdOption.resolve(modelId, inputs.size, isIndexed = false, indexSupported = false)

        for (input in inputs) {
            require(input.exists()) { "Input file not found: ${input.absolutePath}" }
            val mid = DeclaredIdentity.modelId(
                declared = explicitId,
                inputFile = input,
                requireDeclared = requireId,
                indexSupported = false,
            )
            val model = parser.parse(input, mid)
            val opts = ConversionOptions(
                inputFile = input, baseIri = baseIri, modelId = mid,
                typeMapping = typeMapping, includeViews = includeViews,
                emitDirectRelTriples = emitDirectRelTriples,
                emitSkosLabels = emitSkosLabels, emitIdentifiers = emitIdentifiers,
                labelLanguage = labelLanguage,
                nsVocab = nsVocab?.let { UriUtil.ensureNamespaceTerminator(it) },
                nsGlobalId = nsGlobalId?.let { UriUtil.ensureNamespaceTerminator(it) },
                iriFromDslIdentifier = iriFromDslIdentifier,
                runProvenance = runProvenance,
            )
            val rdf = emitter.emit(model, opts)
            rdf.namespaces.forEach { merged.setNamespace(it) }
            merged.addAll(rdf)
            log.info("Converted: {} ({} elements, {} relationships, {} views)",
                input.name, model.elements.size, model.relationships.size, model.views.size)
        }

        // Last act before writing: check the contract this converter is answerable for, while the
        // inputs that produced the graph are still nameable.
        ConversionVerifier.reportOwnContract(merged, inputs.joinToString(", ") { it.name }) { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }

        RdfIo.writeAll(merged, outputSpecs) { spec, triples ->
            log.info("Done. {} triples → {}", triples, spec.file.absolutePath)
            System.err.println("Converted OK — $triples triples → ${spec.file.absolutePath}" +
                if (spec.profile.isFiltering) " [${spec.profile.id}]" else "")
        }
    }
}
