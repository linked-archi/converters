package archi.linked.converter.plantuml.svg

import archi.linked.converter.plantuml.PlantUmlParser
import archi.linked.converter.plantuml.PumlElement
import net.sourceforge.plantuml.FileFormat
import net.sourceforge.plantuml.FileFormatOption
import net.sourceforge.plantuml.FileSystem
import net.sourceforge.plantuml.SourceStringReader
import net.sourceforge.plantuml.core.InstallationRequirement
import net.sourceforge.plantuml.dot.GraphvizRuntimeEnvironment
import net.sourceforge.plantuml.security.SFile
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Renders PlantUML diagrams to SVG using the plantuml-mit library.
 *
 * Unlike the BPMN SVG renderer (which builds SVG from scratch using BPMNDI
 * coordinates), this renderer delegates to PlantUML's built-in layout engine.
 *
 * When [elementBaseIri] is given, each element declaration in the source gets a
 * PlantUML link (`[[iri]]`) pointing at its knowledge-graph IRI, which PlantUML
 * turns into an `<a href>` around the shape. Links are added to a copy of the
 * source; the file on disk is never modified. If the annotated source no longer
 * parses, the diagram is rendered without links rather than emitting something
 * broken.
 */
class PumlSvgRenderer {

    private val log = LoggerFactory.getLogger(PumlSvgRenderer::class.java)

    fun render(
        input: File,
        output: File,
        elementBaseIri: String? = null,
        layout: LayoutEngine = LayoutEngine.AUTO
    ) {
        require(input.exists()) { "Input file not found: ${input.absolutePath}" }
        output.parentFile?.mkdirs()

        val source = input.readText()
        val effective =
            if (elementBaseIri.isNullOrBlank()) source
            else linkify(input, source, elementBaseIri)

        writeSvg(input, effective, output, layout)
    }

    fun renderToString(source: String): String {
        val reader = SourceStringReader(source)
        val os = ByteArrayOutputStream()
        reader.outputImage(os, FileFormatOption(FileFormat.SVG))
        return os.toString(Charsets.UTF_8)
    }

    // ── Rendering ─────────────────────────────────────────────────

    private fun writeSvg(input: File, source: String, output: File, layout: LayoutEngine) {
        withSourceDir(input) {
            var effective = if (layout == LayoutEngine.SMETANA) withSmetana(source) else source
            var diagram = parseFirst(input, effective)

            // Left unchecked, PlantUML writes an SVG whose only content is
            // "Cannot find Graphviz" and the render is reported as a success.
            if (diagram.installationRequirement == InstallationRequirement.GRAPHVIZ_ENGINE_REQUIRED &&
                !graphvizAvailable()
            ) {
                if (layout == LayoutEngine.DOT) {
                    error(
                        "--layout dot was requested but Graphviz (dot) was not found. Install it " +
                            "('brew install graphviz' / 'apt-get install graphviz'), point GRAPHVIZ_DOT at " +
                            "the executable, or use --layout smetana / auto for PlantUML's bundled layout."
                    )
                }
                log.warn(
                    "Graphviz (dot) not found — laying {} out with PlantUML's bundled Smetana engine. " +
                        "Install Graphviz for reference layout, or pass --layout smetana to make this explicit.",
                    input.name
                )
                effective = withSmetana(effective)
                diagram = parseFirst(input, effective)
            }

            // Write straight to the requested path: SourceFileReader would name the
            // file itself and leave us renaming afterwards.
            SourceStringReader(effective).let { reader ->
                output.outputStream().use { os ->
                    reader.outputImage(os, FileFormatOption(FileFormat.SVG))
                }
            }
        }
        check(output.isFile && output.length() > 0) { "PlantUML produced no output for ${input.name}" }
    }

    /** Parses [source] and returns the first diagram, failing on an empty or errored parse. */
    private fun parseFirst(input: File, source: String): net.sourceforge.plantuml.core.Diagram {
        val blocks = SourceStringReader(source).blocks
        check(blocks.isNotEmpty()) { "No PlantUML diagram found in ${input.name}" }
        val diagram = blocks.first().diagram
        diagram.warningOrError?.let { problem ->
            error("PlantUML reported: ${problem.replace('\n', ' ').trim()}")
        }
        return diagram
    }

    /**
     * Switches the diagram to Smetana, PlantUML's bundled pure-Java port of dot, by
     * inserting `!pragma layout smetana` after `@startuml`. A layout pragma the author
     * already wrote wins.
     */
    private fun withSmetana(source: String): String {
        if (LAYOUT_PRAGMA.containsMatchIn(source)) return source
        val lines = source.lines().toMutableList()
        val start = lines.indexOfFirst { it.trimStart().startsWith("@startuml") }
        if (start < 0) return source
        lines.add(start + 1, "!pragma layout smetana")
        return lines.joinToString("\n")
    }

    // ── Hyperlinks ────────────────────────────────────────────────

    private fun linkify(input: File, source: String, elementBaseIri: String): String {
        val elements = PlantUmlParser().parse(input, "render").elements
        if (elements.isEmpty()) {
            log.warn("No elements found in {} — rendering without hyperlinks", input.name)
            return source
        }

        // Link everything first. Containers (packages, namespaces, states) are the
        // declarations most likely to reject a link, so they are what the retry drops.
        val withAll = inject(source, elements, elementBaseIri)
        if (linksApplied(input, withAll.source)) return report(input, withAll)

        val leaves = elements.filter { it.keyword !in CONTAINER_KEYWORDS }
        if (leaves.size != elements.size) {
            val withLeaves = inject(source, leaves, elementBaseIri)
            if (linksApplied(input, withLeaves.source)) {
                log.warn("Container elements in {} could not be linked — linked the rest", input.name)
                return report(input, withLeaves)
            }
        }

        log.warn("Could not add hyperlinks to {} — rendering without them", input.name)
        return source
    }

    /**
     * Names the elements that got no link, because [linksApplied] cannot: it only asks whether
     * the diagram has *any* URL, so one linked package reads as success for a diagram whose
     * shapes are all unlinked. Debug rather than warn — an element that only ever appears in a
     * relationship has no declaration to annotate, which is normal and not worth a warning.
     */
    private fun report(input: File, annotated: Annotated): String {
        if (annotated.unlinked.isNotEmpty()) {
            log.debug(
                "No declaration to link in {} for: {}",
                input.name, annotated.unlinked.joinToString(", ")
            )
        }
        return annotated.source
    }

    private fun inject(source: String, elements: List<PumlElement>, elementBaseIri: String): Annotated {
        val lines = source.lines().toMutableList()
        val unlinked = mutableListOf<String>()
        for (element in elements) {
            val index = lines.indexOfFirst { declares(it, element.name) }
            if (index < 0) {
                unlinked.add(element.name) // implicit declaration (e.g. `[A] --> [B]`)
                continue
            }
            lines[index] = withLink(lines[index], elementBaseIri + element.id)
        }
        return Annotated(lines.joinToString("\n"), unlinked)
    }

    /** An annotated copy of a source, with the elements no declaration was found for. */
    private data class Annotated(val source: String, val unlinked: List<String>)

    /** True when [line] is a declaration of [name] that carries no link yet. */
    private fun declares(line: String, name: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("'") || trimmed.contains("[[")) return false

        // `[A] --> [B]` declares both ends, but a link has to sit on a declaration of its own:
        // appended to a relationship it would either link the arrow or stop the line parsing.
        // Checked before the shorthands, which would otherwise match the left-hand end.
        if (CONNECTOR.containsMatchIn(trimmed)) return false

        return declaredByKeyword(trimmed, name) || declaredByShorthand(trimmed, name)
    }

    /** `component Foo`, `class "Foo" as F`, `package "Foo" {` — a declaration keyword first. */
    private fun declaredByKeyword(trimmed: String, name: String): Boolean {
        val keyword = trimmed.substringBefore(' ').lowercase()
        if (keyword !in DECL_KEYWORDS) return false

        // `abstract class Foo` / `abstract entity Foo`: step over the second keyword.
        var rest = trimmed.substringAfter(' ').trim()
        val second = rest.substringBefore(' ').lowercase()
        if (keyword in MODIFIER_KEYWORDS && second in DECL_KEYWORDS) {
            rest = rest.substringAfter(' ').trim()
        }

        if (rest.startsWith("\"$name\"")) return true
        // Bare name, ending at a word boundary so `Order` does not match `OrderItem`.
        return Regex("^" + Regex.escape(name) + "(?![\\w.])").containsMatchIn(rest)
    }

    /**
     * `[Component]`, `(Use case)`, `:Actor:`, `() Interface` — with or without `as Alias`.
     *
     * These carry no keyword, so [declaredByKeyword] never sees them, and they are the usual
     * way component and use case diagrams are written. [PlantUmlParser] reports the name
     * without its brackets, which is why the brackets are put back to find the line.
     */
    private fun declaredByShorthand(trimmed: String, name: String): Boolean {
        val bare = Regex.escape(name)
        val label = "(?:\"$bare\"|$bare)"
        // `() Foo` / `() "Foo"`: the interface shorthand puts the name after the brackets.
        if (Regex("^\\(\\)\\s*$label(?![\\w.])").containsMatchIn(trimmed)) return true
        return SHORTHAND_BRACKETS.any { (open, close) ->
            Regex("^${Regex.escape(open)}\\s*$label\\s*${Regex.escape(close)}").containsMatchIn(trimmed)
        }
    }

    /** Appends `[[iri]]`, keeping it before a trailing `{` that opens a body. */
    private fun withLink(line: String, iri: String): String {
        val link = "[[$iri]]"
        val body = line.trimEnd()
        return if (body.endsWith("{")) {
            body.dropLast(1).trimEnd() + " $link {"
        } else {
            "$body $link"
        }
    }

    /**
     * True when [source] still parses **and** PlantUML sees links in it — so a
     * silently ineffective injection is treated as a failure, not a success.
     */
    private fun linksApplied(input: File, source: String): Boolean = withSourceDir(input) {
        val blocks = SourceStringReader(source).blocks
        if (blocks.isEmpty()) return@withSourceDir false
        val diagram = blocks.first().diagram
        diagram.warningOrError == null && diagram.hasUrl()
    }

    /** Uses PlantUML's own dot resolution (GRAPHVIZ_DOT, then the usual locations). */
    private fun graphvizAvailable(): Boolean =
        try {
            GraphvizRuntimeEnvironment.getInstance().dotExe?.canExecute() == true
        } catch (_: Exception) {
            false
        }

    /** PlantUML resolves `!include` against a global current directory. */
    private fun <T> withSourceDir(input: File, block: () -> T): T {
        FileSystem.getInstance().setCurrentDir(SFile.fromFile(input.absoluteFile.parentFile))
        try {
            return block()
        } finally {
            FileSystem.getInstance().reset()
        }
    }

    private companion object {
        val LAYOUT_PRAGMA = Regex("""(?m)^\s*!pragma\s+layout\b""")

        /** Stereotypes [PlantUmlParser] assigns to grouping constructs. */
        val CONTAINER_KEYWORDS = setOf("package", "state")

        val MODIFIER_KEYWORDS = setOf("abstract", "static")

        /**
         * Relationship connectors: `-->`, `..>`, `<|--`, `*--`, `-up->`, `-[#red]->` and the
         * rest. Used only to tell a declaration from a relationship, so matching a stray `--`
         * inside a name costs that element its link — the behaviour before shorthands were
         * recognised at all — rather than putting a link somewhere it does not belong.
         */
        val CONNECTOR = Regex("""<\||\|>|--|\.\.|==|~~|<-|->|-\[|]-|o-|-o|\*-|-\*""")

        /** Bracket pairs PlantUML accepts as a keyword-free declaration. */
        val SHORTHAND_BRACKETS = listOf("[" to "]", "(" to ")", ":" to ":")

        /** Keywords that start an element declaration in the diagram types we parse. */
        val DECL_KEYWORDS = setOf(
            "abstract", "class", "interface", "enum", "entity", "object", "annotation",
            "struct", "protocol", "exception", "metaclass", "stereotype", "circle",
            "component", "usecase", "actor", "participant", "boundary", "control",
            "database", "collections", "queue", "node", "artifact", "folder", "frame",
            "cloud", "rectangle", "card", "storage", "agent", "person", "package",
            "namespace", "state"
        )
    }
}
