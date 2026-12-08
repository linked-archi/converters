package archi.linked.converter.plantuml

import archi.linked.converter.core.ArchitectureState
import archi.linked.converter.core.extension.ExtensionAssertion
import java.io.File

/**
 * Extension data declared inside a `.puml` source file, in comment lines.
 *
 * PlantUML has no extension point of its own — nothing like BPMN's `extensionElements` — so there
 * is nowhere in the language to hang a statement about an element. What it does have is comments,
 * which every renderer ignores and no tool rewrites, and which this repository already uses for
 * identity (`'!la-model:`, see [InFileIdentity]). Extension data follows that precedent rather
 * than inventing a second convention.
 *
 * ```plantuml
 * '!la-prefix am: https://meta.linked.archi/archimate3/onto#
 * '!la-prefix kg: https://example.org/graph/
 * '!la-prefix x:  https://example.org/vocab#
 * '!la-view-link arch:architectureState arch:Target
 * '!la-view-data x:reviewedBy Jane Doe
 * @startuml
 * class OrderService
 * '!la-link OrderService am:realizes kg:CAP-OrderManagement
 * '!la-link OrderService am:serves lx:APP-order-api Backward
 * '!la-data OrderService x:costCentre CC-4711
 * @enduml
 * ```
 *
 * `-link` and `-data` are separate directives because the difference is not inferable from the
 * value: `CC-4711` is a literal and `CAP-1` is an element id, and both are bare words. One word
 * from the author removes a guess from the converter.
 *
 * ### Statements about the diagram itself
 *
 * `-view-link` and `-view-data` take no subject, because there is only one thing they could be
 * about: a `.puml` file is one view, so the view is implied. They are how an author says something
 * true of the diagram as a whole rather than of something drawn in it — which architecture state it
 * depicts, which viewpoint it conforms to, which decision option it articulates.
 *
 * There is deliberately no in-file equivalent for the *model*. A model spans several files, so a
 * model-wide claim written in one of them would have no evident owner and would need a rule for
 * two files disagreeing. The index names a model exactly once, so that is where model-level
 * statements go.
 *
 * A predicate whose direction runs the other way is written with the same `Backward` token the
 * element route uses. `arch:inView` points from a concept to the view, so articulating a
 * decision option reads:
 *
 * ```plantuml
 * '!la-view-link arch:inView kg:ReadReplicas Backward
 * ```
 *
 * Unlike [InFileIdentity] the whole file is read, not just the header. An identity belongs to the
 * file as a whole and is declared once at the top; a statement about an element belongs next to
 * that element, which is the only reason to prefer this route over the diagram index.
 *
 * The subject is named rather than positional. PlantUML's parser does expose a source line per
 * entity, so an annotation could in principle attach to whatever it precedes — but the line number
 * it reports is offset from the physical line by an undocumented amount, and elements declared
 * only inside a relationship (`[A] --> [B]`) have no declaration line to attach to. Naming the
 * subject costs a repetition and depends on nothing.
 */
data class InFileAnnotations(
    val prefixes: Map<String, String>,
    val assertions: List<ExtensionAssertion>,
    /**
     * The temporal reality this diagram describes, from `'!la-architecture-state`.
     *
     * A first-class field rather than one more [viewAssertions] entry, because its values are a
     * closed set and so a typo is always an error — see [ArchitectureState]. Written the same way
     * through the generic route it would emit a link to whatever the author typed.
     *
     * Unlike everything else here it is **not** gated behind `--emit-extension-data`: it is a
     * property of the diagram in the same sense `status:` is, not data borrowed from a modelling
     * tool's extension point.
     */
    val architectureState: ArchitectureState? = null,
    /**
     * Statements about the view, from `'!la-view-link` / `'!la-view-data`.
     *
     * Kept apart from [assertions] because the subject is a different resource rather than a
     * different element: the converter resolves these against the view IRI instead of looking for
     * an element of that name. Their [ExtensionAssertion.subject] is filled in by the converter,
     * which is the only layer that knows the view's id.
     */
    val viewAssertions: List<ExtensionAssertion> = emptyList(),
) {
    val isEmpty: Boolean
        get() = prefixes.isEmpty() && assertions.isEmpty() && viewAssertions.isEmpty() &&
            architectureState == null

    /** These annotations with [viewId] filled in as the subject of every view-level statement. */
    fun withViewSubject(viewId: String): InFileAnnotations =
        if (viewAssertions.isEmpty()) this
        else copy(viewAssertions = viewAssertions.map { it.copy(subject = viewId) })

    companion object {

        val NONE = InFileAnnotations(emptyMap(), emptyList())

        /**
         * Placeholder subject for a view-level statement, replaced by [withViewSubject].
         *
         * The parser cannot know the view id: it comes from the index or from the notation, both
         * resolved later. It is a token no element could be called, so it cannot collide with a
         * real subject if it ever escapes.
         */
        internal const val VIEW_SUBJECT = "<this view>"

        private val PREFIX = Regex("""^\s*'\s*!la-prefix\s+(\S+?):?\s+(\S+)\s*$""")
        private val LINK = Regex("""^\s*'\s*!la-link\s+($SUBJECT)\s+(\S+)\s+(\S+)(?:\s+(\S+))?\s*$""")
        private val DATA = Regex("""^\s*'\s*!la-data\s+($SUBJECT)\s+(\S+)\s+(.+?)\s*$""")
        // Same shape as LINK/DATA with the subject removed: a .puml is one view, so there is
        // nothing to name.
        private val VIEW_LINK = Regex("""^\s*'\s*!la-view-link\s+(\S+)\s+(\S+)(?:\s+(\S+))?\s*$""")
        private val VIEW_DATA = Regex("""^\s*'\s*!la-view-data\s+(\S+)\s+(.+?)\s*$""")
        // One token, and a closed set of them, so no predicate is written and none can be mistyped.
        // The rest of the line rather than one word: the accepted spellings include "As Is" and
        // "To Be", which ArchitectureState normalises, and rejecting them here for containing a
        // space would refuse a value the vocabulary accepts.
        private val ARCH_STATE = Regex("""^\s*'\s*!la-architecture-state\s+(.+?)\s*$""")

        /**
         * The subject: one bare token, or anything inside double quotes.
         *
         * Quoting exists because an element's display name may contain spaces — `class "Payment
         * Gateway" as PayGw` can be annotated as `PayGw` or as `"Payment Gateway"`, and without
         * quotes the second would be read as a subject of `Payment` and a predicate of `Gateway`.
         */
        private const val SUBJECT = """"[^"]+"|\S+"""

        /** Anything starting `'!la-` that is not recognised, so a typo is not silent. */
        private val UNKNOWN = Regex("""^\s*'\s*!la-([A-Za-z-]+)""")
        private val KNOWN = setOf(
            "prefix", "link", "data", "model", "view", "view-link", "view-data",
            "architecture-state",
        )

        /** The directives that carry a statement, for the "could not be read" diagnostic. */
        private val STATEMENT_DIRECTIVES =
            setOf("link", "data", "view-link", "view-data", "architecture-state")

        fun read(file: File, warn: (String) -> Unit = {}): InFileAnnotations =
            if (file.isFile) parse(file.readLines(), file.name, warn) else NONE

        /**
         * Reads the directives from [lines].
         *
         * @param sourceName quoted with the line number in diagnostics, so a message points at
         *   the line to edit
         */
        fun parse(lines: List<String>, sourceName: String, warn: (String) -> Unit = {}): InFileAnnotations {
            val prefixes = mutableMapOf<String, String>()
            val assertions = mutableListOf<ExtensionAssertion>()
            val viewAssertions = mutableListOf<ExtensionAssertion>()
            var architectureState: ArchitectureState? = null

            lines.forEachIndexed { index, line ->
                val origin = "$sourceName:${index + 1}"
                PREFIX.matchEntire(line)?.let { m ->
                    prefixes[m.groupValues[1]] = m.groupValues[2]
                    return@forEachIndexed
                }
                ARCH_STATE.matchEntire(line)?.let { m ->
                    // Throws on an unrecognised token rather than warning: the whole reason this is
                    // a field and not a generic link is that its values are checkable.
                    architectureState = ArchitectureState
                        .parse(m.groupValues[1]) { origin }
                    return@forEachIndexed
                }
                // Before LINK/DATA: '!la-view-link is not '!la-link, but reading the more specific
                // directive first keeps that independent of how the patterns are anchored.
                VIEW_LINK.matchEntire(line)?.let { m ->
                    viewAssertions += ExtensionAssertion.of(
                        subject = VIEW_SUBJECT,
                        predicate = m.groupValues[1],
                        target = m.groupValues[2],
                        rawDirection = m.groupValues[3].takeIf { it.isNotEmpty() },
                        objectIsLiteral = false,
                        origin = origin,
                    )
                    return@forEachIndexed
                }
                VIEW_DATA.matchEntire(line)?.let { m ->
                    viewAssertions += ExtensionAssertion.of(
                        subject = VIEW_SUBJECT,
                        predicate = m.groupValues[1],
                        target = m.groupValues[2],
                        objectIsLiteral = true,
                        origin = origin,
                    )
                    return@forEachIndexed
                }
                LINK.matchEntire(line)?.let { m ->
                    assertions += ExtensionAssertion.of(
                        subject = unquote(m.groupValues[1]),
                        predicate = m.groupValues[2],
                        target = m.groupValues[3],
                        rawDirection = m.groupValues[4].takeIf { it.isNotEmpty() },
                        objectIsLiteral = false,
                        origin = origin,
                    )
                    return@forEachIndexed
                }
                DATA.matchEntire(line)?.let { m ->
                    // The value is the rest of the line: a literal may contain spaces, and
                    // quoting it would be a second thing to get wrong.
                    assertions += ExtensionAssertion.of(
                        subject = unquote(m.groupValues[1]),
                        predicate = m.groupValues[2],
                        target = m.groupValues[3],
                        objectIsLiteral = true,
                        origin = origin,
                    )
                    return@forEachIndexed
                }
                UNKNOWN.find(line)?.let { m ->
                    val directive = m.groupValues[1]
                    if (directive !in KNOWN) warn(
                        "$origin: unknown directive '!la-$directive'. Accepted: !la-prefix, " +
                            "!la-link, !la-data, !la-view-link, !la-view-data (and !la-model, " +
                            "!la-view for identity)."
                    ) else if (directive in STATEMENT_DIRECTIVES) warn(
                        "$origin: '!la-$directive' could not be read. Expected " +
                            expectedShape(directive) + "."
                    )
                }
            }

            return InFileAnnotations(prefixes, assertions, architectureState, viewAssertions)
        }

        /** The form a statement directive should have been written in, for the diagnostic. */
        private fun expectedShape(directive: String): String = when (directive) {
            "link" -> "'!la-link <element> <predicate> <target> [Forward|Backward|Both]'"
            "data" -> "'!la-data <element> <predicate> <value>'"
            "view-link" -> "'!la-view-link <predicate> <target> [Forward|Backward|Both]' " +
                "(no subject — the view is implied)"
            "architecture-state" ->
                "'!la-architecture-state <${ArchitectureState.accepted.replace(", ", "|")}>'"
            else -> "'!la-view-data <predicate> <value>' (no subject — the view is implied)"
        }

        /** A subject with its optional surrounding quotes removed. */
        private fun unquote(raw: String): String =
            raw.removeSurrounding("\"").trim()
    }
}
