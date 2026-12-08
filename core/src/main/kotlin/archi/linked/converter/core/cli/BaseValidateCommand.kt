package archi.linked.converter.core.cli

import archi.linked.converter.core.validation.AssetStore
import archi.linked.converter.core.validation.PublishedAssets
import archi.linked.converter.core.validation.RdfResources
import archi.linked.converter.core.validation.RdfInput
import archi.linked.converter.core.validation.ShaclValidator
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SHACL
import org.slf4j.LoggerFactory
import picocli.CommandLine.Option
import java.io.File
import java.util.concurrent.Callable

/**
 * Shared base for every converter's `validate` subcommand.
 *
 * Ontologies and SHACL shapes are always fetched from `meta.linked.archi` at runtime (see
 * [PublishedAssets]); nothing is bundled in the JARs. Fetched documents are held in a
 * per-converter directory managed by [AssetStore].
 *
 * A subclass declares only *which* published documents it uses, by overriding
 * [defaultShapeAssets] / [defaultOntologyAssets], and identifies itself with
 * [converterId] so its fetched files stay separate from other converters'.
 *
 * Exit codes: `0` conforms, `1` SHACL violations reported, `2` execution error.
 */
abstract class BaseValidateCommand : Callable<Int> {

    protected companion object {
        /** Namespace of the published Linked.Archi core SHACL shapes. */
        const val CORE_SHAPES_NS = "https://meta.linked.archi/core-shapes#"

        /** Default parent directory for fetched assets: transient, outside the project tree. */
        val DEFAULT_ASSET_ROOT: File =
            File(System.getProperty("java.io.tmpdir"), "linked-archi-assets")

        private val VF = SimpleValueFactory.getInstance()
    }

    protected val log = LoggerFactory.getLogger(javaClass)

    @Option(names = ["-i", "--input"], description = ["Input RDF file to validate (required unless --list-assets)."])
    var input: File? = null

    @Option(names = ["-s", "--shapes"], description = [
        "Shape source: a published asset name, or a path to a local shapes file. Repeatable.",
        "Overrides this converter's default shape set, so any subset can be selected.",
        "Use --list-assets to see the published names."
    ])
    var shapes: List<String> = emptyList()

    @Option(names = ["-o", "--ontology"], description = [
        "Ontology source used for reasoning: published asset name or local file. Repeatable.",
        "Overrides this converter's default ontologies."
    ])
    var ontologies: List<String> = emptyList()

    @Option(names = ["-e", "--extra-ontology"], description = [
        "Additional ontology to load on top of the defaults. Repeatable."
    ])
    var extraOntologies: List<String> = emptyList()

    @Option(names = ["--data-format"], description = ["Override input RDF format (TURTLE, TRIG, JSONLD, RDFXML, NTRIPLES, NQUADS)."])
    var dataFormat: String? = null

    @Option(names = ["-r", "--report"], description = ["Write the SHACL report to this file instead of stdout."])
    var reportFile: File? = null

    @Option(names = ["--asset-dir", "--cache-dir"], description = [
        "Parent directory for fetched ontologies/shapes.",
        "Default: <java.io.tmpdir>/linked-archi-assets",
        "A per-converter subdirectory is always appended, so converters never share files."
    ])
    var assetDir: File? = null

    @Option(names = ["--no-store"], description = [
        "Delete fetched documents when the run finishes instead of keeping them for reuse."
    ])
    var noStore: Boolean = false

    @Option(names = ["--offline", "--no-download"], description = [
        "Never fetch over the network; every required document must already be present",
        "in the asset directory. Fails with the expected path when one is missing."
    ])
    var offline: Boolean = false

    @Option(names = ["--no-rdfs-reasoning"], description = ["Disable rdfs:subClassOf reasoning during validation."])
    var noRdfsReasoning: Boolean = false

    @Option(names = ["--without-shape"], description = [
        "Do not enforce a specific shape. Accepts a full shape IRI, or a short alias where",
        "this converter defines one. Repeatable. Pass an unknown value to list the aliases.",
        "Use this when a rule does not apply to the model at hand; the rest stay enforced."
    ])
    var withoutShapes: List<String> = emptyList()

    @Option(names = ["--list-assets"], description = ["List the published ontologies/shapes and exit."])
    var listAssets: Boolean = false

    /**
     * Short identifier for this converter, used as the fetched-asset subdirectory name.
     * Keeping it distinct per converter is what stops two converters sharing state.
     */
    protected abstract val converterId: String

    /** Published shape documents used when the caller passes no `--shapes`. */
    protected abstract fun defaultShapeAssets(): List<PublishedAssets.Asset>

    /** Published ontologies loaded for reasoning when the caller passes no `--ontology`. */
    protected open fun defaultOntologyAssets(): List<PublishedAssets.Asset> = emptyList()

    /**
     * Short aliases accepted by `--without-shape`, mapped to the shape IRIs they disable.
     *
     * Empty here, because the core shapes no longer carry a naming rule to switch off. They used
     * to: `core-shapes#ElementLabelShape` and `#ViewLabelShape` required a `skos:prefLabel` on
     * every `arch:Element` and `arch:View`, and this map offered `element-labels` / `view-labels` /
     * `labels` to disable them. Both shapes have been withdrawn upstream — requiring a label on
     * every element is not a sound cross-notation rule, since routing and connector constructs are
     * genuine elements that notations permit to be unnamed — and naming is now owned by each
     * metamodel's own shapes graph.
     *
     * Keeping the old aliases pointing at the withdrawn IRIs would be worse than dropping them:
     * `sh:deactivated` on a shape that is not in the graph succeeds silently, so
     * `--without-shape labels` would report that it had disabled a rule while changing nothing.
     * Subclasses therefore declare aliases for their *own* notation's shapes — see the BPMN
     * converter, which maps them onto `bpmn/onto-shapes#RequiredNameShape`.
     */
    protected open fun shapeAliases(): Map<String, List<String>> = emptyMap()

    /** Shapes disabled by default for this converter, unless `--without-shape` is given. */
    protected open fun defaultWithoutShapes(): List<String> = emptyList()

    /**
     * Expands aliases in user-supplied `--shapes` tokens before they are resolved.
     * The default is identity; subclasses can expand collective names such as `all`.
     */
    protected open fun expandShapeAliases(tokens: List<String>): List<String> = tokens

    final override fun call(): Int {
        if (listAssets) {
            printAssets()
            return 0
        }
        try {
            val input = requireNotNull(input) { "Missing required option: --input" }
            require(input.exists() && input.isFile) { "Input file does not exist: ${input.absolutePath}" }

            val store = AssetStore(
                root = assetDir ?: DEFAULT_ASSET_ROOT,
                converterId = converterId,
                offline = offline,
                persist = !noStore
            )

            val dataFmt = dataFormat?.let {
                RdfResources.formatFromString(it) ?: error("Unknown --data-format: $it")
            }
            val data = RdfResources.fromFile(input, dataFmt)

            val shapeInputs = if (shapes.isEmpty()) {
                defaultShapeAssets().map { store.resolve(it) }
            } else {
                expandShapeAliases(shapes).map { resolveSource(it, store) }
            }
            require(shapeInputs.isNotEmpty()) {
                "No SHACL shapes selected. Pass --shapes, or see --list-assets."
            }

            val baseOntologies = if (ontologies.isEmpty()) {
                defaultOntologyAssets().map { store.resolve(it) }
            } else {
                ontologies.map { resolveSource(it, store) }
            }
            val ontologyInputs = baseOntologies + extraOntologies.map { resolveSource(it, store) }

            val disabled = resolveWithoutShapes()
            if (disabled.isNotEmpty()) {
                log.info("Not enforcing {} shape(s): {}", disabled.size,
                    disabled.joinToString(", ") { it.localName })
            }

            log.info("Assets directory: {}{}", store.directory.absolutePath,
                if (noStore) " (discarded on exit)" else "")
            log.info("Validating {} against {} shape source(s): {}", input.name, shapeInputs.size,
                shapeInputs.joinToString(", ") { it.label })

            val outcome = ShaclValidator.validate(
                data = data,
                shapes = shapeInputs,
                ontologies = ontologyInputs,
                rdfsReasoning = !noRdfsReasoning,
                deactivatedShapes = disabled
            )

            reportCoverage(outcome.coverage)

            reportFile?.let { destination ->
                val report = outcome.report ?: LinkedHashModel().apply {
                    val subject = VF.createBNode()
                    add(subject, RDF.TYPE, SHACL.VALIDATION_REPORT)
                    add(subject, SHACL.CONFORMS, VF.createLiteral(outcome.conforms))
                }
                destination.parentFile?.mkdirs()
                destination.outputStream().use { RdfResources.writeReport(report, it) }
            }

            return if (outcome.conforms) {
                if (outcome.coverage.vacuous) {
                    log.warn("Validation reported no violations, but the result is VACUOUS (see coverage above).")
                } else {
                    log.info("Validation passed — data conforms to shapes.")
                }
                0
            } else {
                val report = outcome.report!!
                val rf = reportFile
                if (rf != null) {
                    log.warn("Validation failed — report written to {}", rf.absolutePath)
                } else {
                    log.warn("Validation failed — SHACL report follows:")
                    RdfResources.writeReport(report, System.out)
                }
                1
            }
        } catch (ex: Exception) {
            log.error("Validation error: {}", ex.message, ex)
            System.err.println("Validation error: ${ex.message}")
            return 2
        }
    }

    /**
     * Resolves one `--shapes` / `--ontology` token: a registered published asset name is
     * fetched through [store]; anything else is treated as a local file path.
     */
    private fun resolveSource(token: String, store: AssetStore): RdfInput {
        PublishedAssets.byName(token)?.let { return store.resolve(it) }
        if (token.startsWith("http://") || token.startsWith("https://")) {
            return store.resolve(token)
        }
        val file = File(token)
        require(file.exists()) {
            "'$token' is neither a published asset name, a URL, nor an existing file. " +
                "Known asset names: ${PublishedAssets.names().joinToString(", ")}"
        }
        return RdfResources.fromFile(file)
    }

    /** Resolves `--without-shape` tokens (aliases or full IRIs) to shape IRIs. */
    private fun resolveWithoutShapes(): Set<IRI> {
        val tokens = if (withoutShapes.isEmpty()) defaultWithoutShapes() else withoutShapes
        val aliases = shapeAliases()
        return tokens.flatMap { token ->
            aliases[token] ?: listOf(
                token.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("urn:") }
                    ?: error(
                        if (aliases.isEmpty())
                            "Unknown --without-shape value '$token'. This converter defines no " +
                                "aliases, so pass the full IRI of the shape to disable — the " +
                                "SHACL report names it as sh:sourceShape."
                        else
                            "Unknown --without-shape value '$token'. Use a full shape IRI or " +
                                "one of: " + aliases.keys.sorted().joinToString(", ")
                    )
            )
        }.map { VF.createIRI(it) }.toSet()
    }

    private fun reportCoverage(cov: archi.linked.converter.core.validation.ShapeCoverage) {
        when {
            cov.vacuous -> log.warn(
                "Shape coverage: 0 of {} target class(es) matched the data — no constraint was " +
                    "actually checked. The shapes and the data most likely use different namespaces.",
                cov.declaredTargetClasses
            )
            cov.noClassTargets -> log.warn(
                "The shape graph declares no sh:targetClass — class-based coverage cannot be " +
                    "confirmed. Check that --shapes points at a SHACL shapes file and not an ontology."
            )
            cov.known -> log.info("Shape coverage: {}/{} target class(es) matched the data.",
                cov.matchedTargetClasses, cov.declaredTargetClasses)
        }
    }

    /** Prints the published asset registry, marking this converter's defaults. */
    private fun printAssets() {
        val defaultShapes = defaultShapeAssets().map { it.name }.toSet()
        val defaultOntos = defaultOntologyAssets().map { it.name }.toSet()
        val out = System.out
        out.println("Published assets on ${PublishedAssets.BASE} (fetched at runtime):")
        out.println()
        for (asset in PublishedAssets.ALL) {
            val marker = when (asset.name) {
                in defaultShapes -> " [default shapes]"
                in defaultOntos -> " [default ontology]"
                else -> ""
            }
            out.println("  %-22s %s%s".format(asset.name, asset.url, marker))
            out.println("  %-22s %s".format("", asset.description))
        }
        out.println()
        out.println("Select shapes with --shapes <name>[,...] or a local file path.")
        out.println("Fetched files are stored under: ${File(assetDir ?: DEFAULT_ASSET_ROOT, converterId).absolutePath}")
    }
}
