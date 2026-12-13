package archi.linked.converter.core.cli

import archi.linked.converter.core.LifecycleState
import archi.linked.converter.core.OutputFormat
import archi.linked.converter.core.TypeMapping
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import java.io.File

/**
 * Base Picocli mixin providing the shared CLI options present in every converter's
 * `convert` subcommand.
 *
 * Notation-specific converters extend this or use it as a mixin and add extra options.
 */
abstract class BaseConvertCommand : Runnable {

    @Parameters(
        index = "0..*",
        description = ["Input file(s) to convert."],
        arity = "1..*"
    )
    lateinit var inputFiles: List<File>

    @Option(names = ["-o", "--output"], description = ["Output file path."], required = true)
    lateinit var output: File

    @Option(names = ["--base-iri"], description = ["Base IRI for minting resource IRIs."],
        defaultValue = "")
    var baseIri: String = ""

    @Option(names = ["--model-id"], description = ["Model identifier for IRI minting. Derived from filename if omitted."])
    var modelId: String? = null

    @Option(names = ["--format"], description = ["Output format: TRIG, TURTLE, JSONLD, RDFXML, NTRIPLES, NQUADS. Inferred from extension if omitted."])
    var formatStr: String? = null

    @Option(names = ["--ns-core"], description = ["Linked.Archi core namespace."],
        defaultValue = "https://meta.linked.archi/core#")
    var nsCore: String = "https://meta.linked.archi/core#"

    @Option(names = ["--ns-core-vis"], description = ["Linked.Archi core-vis namespace."],
        defaultValue = "https://meta.linked.archi/core-vis#")
    var nsCoreVis: String = "https://meta.linked.archi/core-vis#"

    @Option(names = ["--type-mapping"], description = ["YAML type-mapping file for domain type overrides."])
    var typeMappingFile: File? = null

    @Option(names = ["--emit-skos-labels"], description = ["Emit skos:prefLabel for names."],
        defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitSkosLabels: Boolean = true

    @Option(names = ["--emit-identifiers", "--emit-skos-notation"],
        description = ["Write the identifier a source gives a thing as dcterms:identifier, and the name composed for a thing it gives none as skos:notation. --emit-skos-notation, this option's name up to 1.3.0, is still accepted."],
        defaultValue = "true", negatable = true, fallbackValue = "true")
    var emitIdentifiers: Boolean = true

    @Option(names = ["--emit-direct-rel-triples"],
        description = ["Emit {src} {pred} {tgt} shortcut triples (default). --no-emit-direct-rel-triples leaves them out."],
        defaultValue = "true", negatable = true, fallbackValue = "true")
    open var emitDirectRelTriples: Boolean = true

    @Option(names = ["--diagrams-root"], description = ["Root directory for resolving relative file paths in the diagrams index."])
    var diagramsRoot: File? = null

    @Option(names = ["--diagrams-index"], description = ["YAML index file mapping filenames to model IDs and publish status."])
    var diagramsIndex: File? = null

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

    /** The index entry states this run processes: everything, less `--exclude-states`. */
    protected fun selectedStates(): Set<LifecycleState> = LifecycleState.selection(excludeStates)

    /** What to tell the author when they passed a deprecated selection flag, else null. */
    @Suppress("DEPRECATION")
    protected fun deprecatedSelectionNotice(): String? =
        LifecycleState.redundantSelectionNotice(includeStates, includeDrafts)

    /**
     * Resolves the effective output format from explicit --format or file extension.
     */
    protected fun resolveFormat(): OutputFormat {
        formatStr?.let { return OutputFormat.fromString(it) ?: error("Unknown format: $it") }
        return OutputFormat.fromFileName(output.name) ?: OutputFormat.TRIG
    }

    /**
     * Resolves the effective model ID from --model-id or input filename.
     */
    protected fun resolveModelId(inputFile: File): String =
        modelId ?: inputFile.nameWithoutExtension

    /**
     * Loads the type mapping from --type-mapping file or returns empty.
     */
    protected fun loadTypeMapping(): TypeMapping = TypeMapping.loadOrEmpty(typeMappingFile)
}
