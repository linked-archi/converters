package archi.linked.converter.svg

import archi.linked.converter.core.DeclaredIdentity
import archi.linked.converter.core.DiagramsIndex
import archi.linked.converter.core.IdentityAgreement
import archi.linked.converter.core.LifecycleState
import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.UriUtil
import archi.linked.converter.core.cli.CliRunner
import org.slf4j.LoggerFactory
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import java.io.File
import kotlin.system.exitProcess

/**
 * Base Picocli command for SVG rendering, shared across converters that support
 * diagram rendering.
 *
 * Everything except the actual rendering is handled here, so every converter's
 * `render` behaves the same way: which files the diagram index selects, how model
 * IDs and element IRIs are derived, where the SVG is written, what is logged, and
 * which exit code comes out. A subclass supplies the [notation] slug and
 * [renderOne]; anything notation-specific (shape configs, layout engines) goes in
 * as extra options on the subclass.
 */
abstract class BaseRenderCommand : Runnable {

    private val log = LoggerFactory.getLogger(this::class.java)

    @Parameters(
        index = "0..*",
        description = ["Input file(s) to render."],
        arity = "1..*"
    )
    lateinit var inputFiles: List<File>

    @Option(names = ["-o", "--output-dir"], description = ["Output directory for SVG files."], required = true)
    lateinit var outputDir: File

    @Option(names = ["--base-iri"], description = ["Base IRI for embedding hyperlinks in SVG."])
    var baseIri: String? = null

    @Option(names = ["--diagrams-root"], description = ["Root directory for resolving relative file paths."])
    var diagramsRoot: File? = null

    @Option(names = ["--diagrams-index"], description = ["YAML index file for batch rendering."])
    var diagramsIndex: File? = null

    @Option(
        names = ["--exclude-states"],
        split = ",",
        description = [
            "Leave index entries in these lifecycle states out of the run. Every state is " +
                "rendered by default, so this is the only option that withholds one, and it " +
                "cannot name all of them. Accepted: draft, in-review, publish, deprecated, " +
                "archived."
        ]
    )
    var excludeStates: List<String> = emptyList()

    @Deprecated("Every state is rendered by default, so there is nothing left to include.")
    @Option(
        names = ["--include-states"],
        split = ",",
        hidden = true,
        description = ["Deprecated and ignored: every state is rendered by default."],
    )
    var includeStates: List<String> = emptyList()

    @Deprecated("Every state is rendered by default, so there is nothing left to include.")
    @Option(names = ["--include-drafts"], hidden = true, defaultValue = "false",
        description = ["Deprecated and ignored: drafts are rendered by default."])
    var includeDrafts: Boolean = false

    // fallbackValue is required on a negatable option defaulting to true: without it picocli
    // treats the positive form as a toggle, so --render-archived would *disable* rendering.
    @Option(
        names = ["--render-archived"],
        defaultValue = "true",
        negatable = true,
        fallbackValue = "true",
        description = [
            "Draw entries with status 'archived'. --no-render-archived stops drawing them, for an " +
                "output directory that should hold only the diagrams still in use. `convert` is " +
                "unaffected, so an archived diagram keeps its IRIs; only the image stops being " +
                "written, and any URL already published for it will stop resolving."
        ]
    )
    var renderArchived: Boolean = true

    @Option(
        names = ["--require-id"],
        defaultValue = "false",
        description = [
            "Fail instead of deriving a model id from the input filename, so a diagram is only " +
                "rendered under a declared id."
        ]
    )
    var requireId: Boolean = false

    /**
     * Notation slug used in minted IRIs — must match the `notation` the converter's
     * `IriMinting` uses, or the hyperlinks in the SVG will not resolve in the graph.
     */
    protected abstract val notation: String

    /**
     * Renders one file. [elementBaseIri] is `{base}{notation}/{modelId}/element/` when
     * `--base-iri` was given, otherwise null. [metadata] is the diagram-index entry, if
     * the file came from an index. Throw to have the file reported as skipped.
     */
    protected abstract fun renderOne(
        input: File,
        output: File,
        elementBaseIri: String?,
        metadata: ModelMetadata?
    )

    /** Hook for one-off setup (loading a config file, say). Failure here aborts the run. */
    protected open fun prepare() {}

    /**
     * Identity declared inside [input], for notations whose sources can carry one.
     *
     * `render` has to read the same declarations as `convert`, or the two commands would disagree
     * about which model an element belongs to and which view an SVG depicts. The default is no
     * declaration, which is correct for notations with nowhere to put one.
     */
    protected open fun identityDeclaredIn(input: File): Pair<String?, String?> = null to null

    final override fun run() {
        try {
            prepare()
            outputDir.mkdirs()

            @Suppress("DEPRECATION")
            LifecycleState.redundantSelectionNotice(includeStates, includeDrafts)?.let { msg ->
                log.warn(msg)
                System.err.println("[WARN] $msg")
            }
            // With an index, only indexed entries in a selected state are rendered. `render` and
            // `convert` resolve the state set the same way, so a diagram that is converted is
            // also drawn — a published graph with no picture, or the reverse, is a broken page.
            val states = LifecycleState.selection(excludeStates)
                // Subtracted after, so --no-render-archived is honoured whether or not
                // --exclude-states also mentions archived.
                .let { if (renderArchived) it else it - LifecycleState.ARCHIVED }
            // --exclude-states alone cannot empty the set, but together with
            // --no-render-archived it can, and a run that draws nothing is not a success.
            require(states.isNotEmpty()) {
                "--exclude-states and --no-render-archived together leave no state to render. " +
                    "Leave at least one state in."
            }
            val selection = DiagramsIndex.select(diagramsIndex, diagramsRoot, states)
            val activeInputs = inputFiles.filter { selection.includes(it) }
            if (activeInputs.isEmpty() && selection.isIndexed) {
                log.warn("No input file matched the diagram index. Check --diagrams-root and the file: paths.")
                System.err.println("[WARN] No input file matched the diagram index. Check --diagrams-root and the file: paths.")
            }

            var failed = 0
            for (input in activeInputs) {
                val metadata = selection.metadataFor(input)
                val (declaredModelId, declaredViewId) = identityDeclaredIn(input)
                val modelId = DeclaredIdentity.modelId(
                    declared = IdentityAgreement.reconcile(
                        "model", declaredModelId, metadata?.modelId, input, diagramsIndex,
                    ),
                    inputFile = input,
                    requireDeclared = requireId,
                )
                val viewId = DeclaredIdentity.viewId(
                    IdentityAgreement.reconcile(
                        "view", declaredViewId, metadata?.effectiveViewId, input, diagramsIndex,
                    ),
                    input,
                )
                val elementBaseIri = baseIri
                    ?.let { UriUtil.join(UriUtil.normalizeBase(it), "$notation/$modelId/element/") }
                val output = outputFile(metadata, viewId ?: modelId)
                try {
                    // Inside the loop's try: one unreadable file in a batch is a skip,
                    // not a reason to discard the files that did render.
                    require(input.exists()) { "Input file not found: ${input.absolutePath}" }
                    output.parentFile?.mkdirs()
                    renderOne(input, output, elementBaseIri, metadata)
                    log.info("Rendered: {} → {}", input.name, output.absolutePath)
                    System.err.println("Rendered: ${input.name} → ${output.absolutePath}")
                    for (superseded in writeSupersededNames(output, metadata)) {
                        log.info("Also wrote superseded name: {}", superseded.name)
                        System.err.println("Also wrote superseded name: ${superseded.name}")
                    }
                } catch (ex: Exception) {
                    // A skipped file must not leave something behind that looks rendered.
                    output.delete()
                    log.warn("Skipped {}: {}", input.name, ex.message)
                    System.err.println("[WARN] Skipped ${input.name}: ${ex.message}")
                    failed++
                }
            }
            if (failed > 0) exitProcess(1)
        } catch (ex: Exception) {
            // Bad input needs the message, not a stack trace; a defect needs both.
            if (CliRunner.isUserError(ex)) log.error("Render failed: {}", ex.message)
            else log.error("Render failed: {}", ex.message, ex)
            System.err.println("[ERROR] Render failed: ${ex.message}")
            exitProcess(2)
        }
    }

    /**
     * `<viewId>.svg`, falling back to `<modelId>.svg` when the index names no view.
     *
     * An SVG depicts one view, not a whole model, so the view id names it. In the legacy flat
     * schema there is no view id and one file is one model, so the two coincide and existing
     * output paths are unchanged. Index-driven runs mirror the sub-directory of the index
     * `file:` path; ad-hoc runs write flat into the output directory.
     */
    private fun outputFile(metadata: ModelMetadata?, name: String): File {
        val subDir = metadata?.fileName?.let { File(it).parent }
        val dir = if (subDir != null) File(outputDir, subDir) else outputDir
        return File(dir, "$name.svg")
    }

    /**
     * Copies [output] to the SVG names the entry declares as superseded, and returns them.
     *
     * A view id names the rendered file, so renaming a view relocates a published image URL as
     * well as an IRI. `convert` keeps the previous IRI resolving by emitting an alias triple; the
     * equivalent for the image is the file under its previous name. Both are driven by the same
     * `formerIds:` declaration and last as long as it does, so a documentation link written
     * against the previous name keeps working until the author retires the declaration.
     *
     * The copy is written from the rendered output rather than rendered again: it is the same
     * picture, and rendering twice could produce two different files under names that are
     * supposed to be the same resource.
     */
    private fun writeSupersededNames(output: File, metadata: ModelMetadata?): List<File> {
        val names = metadata?.formerOutputNames ?: return emptyList()
        return names
            .map { File(output.parentFile, "$it.svg") }
            .filter { it.absolutePath != output.absolutePath }
            .onEach { output.copyTo(it, overwrite = true) }
    }
}
