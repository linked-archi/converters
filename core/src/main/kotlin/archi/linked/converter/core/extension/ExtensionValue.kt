package archi.linked.converter.core.extension

/**
 * A value as authored in an extension annotation, with its prefix resolved.
 *
 * Every route into extension data has the same problem: the author writes `am:realizes` or
 * `lx:APP-1` somewhere that the host format will not resolve for them — an XML attribute value, a
 * PlantUML comment, a YAML scalar — so the prefix has to be looked up against a declared table and
 * carried alongside the raw text. Where a route *does* get resolution for free, it should use it:
 * a BPMN extension element's own qualified name is resolved by the XML parser and never comes
 * through here.
 */
data class ExtensionValue(
    /** Exactly as written, e.g. `lx:APP-1`, `https://example.org/x`, or `CAP-1`. */
    val raw: String,
    /** The part before the first `:`, or null when the value carries no prefix. */
    val prefix: String? = null,
    /** The namespace [prefix] is bound to, or null when it is not declared. */
    val prefixNamespace: String? = null,
) {
    companion object {
        /**
         * [raw] with any plausible prefix split off and resolved by [lookupNamespace].
         *
         * The split is mechanical and says nothing about whether the value *is* a CURIE: the
         * scheme of `https://example.org/x` is a well-formed prefix too, and comes back here as
         * one with no namespace bound to it. Deciding between a CURIE and an absolute IRI is
         * [ValueResolver]'s job, because it needs a precedence rule rather than a split.
         */
        fun of(raw: String, lookupNamespace: (String) -> String?): ExtensionValue {
            val trimmed = raw.trim()
            val colon = trimmed.indexOf(':')
            if (colon <= 0) return ExtensionValue(trimmed)
            val candidate = trimmed.substring(0, colon)
            if (!candidate.matches(PREFIX)) return ExtensionValue(trimmed)
            return ExtensionValue(trimmed, candidate, lookupNamespace(candidate))
        }

        /**
         * The shape of a prefix — an XML NCName, restricted to ASCII.
         *
         * Deliberately narrower than the XML production: a prefix has to survive being compared
         * against a declaration table and read by a human in a warning message, and every prefix
         * in practice is ASCII.
         */
        private val PREFIX = Regex("^[A-Za-z_][A-Za-z0-9_.\\-]*$")
    }
}

/**
 * Which way round the triple is written.
 *
 * Mirrors BPMN's own `RelationshipDirection` enum so the token means here what it means in that
 * spec, and is used by every route for consistency. `None` is folded into [FORWARD]: a triple has
 * a direction whether or not the author expressed a preference, and dropping the annotation
 * instead would lose data over a formality.
 *
 * [BACKWARD] is what lets an author reuse a published term that runs the other way — `am:serves`
 * runs from the application to what it serves, so an element saying which application serves it
 * needs the inverse triple rather than a newly invented inverse term.
 */
enum class LinkDirection {
    /** `subject predicate target` — the default. */
    FORWARD,

    /** `target predicate subject`. */
    BACKWARD,

    /** Both of the above. */
    BOTH,
    ;

    companion object {
        /** [raw] as a direction, or null when it is not one. Absent and `None` are [FORWARD]. */
        fun parseOrNull(raw: String?): LinkDirection? {
            val token = raw?.trim()?.lowercase()
            if (token.isNullOrEmpty() || token == "none") return FORWARD
            return when (token) {
                "forward" -> FORWARD
                "backward" -> BACKWARD
                "both" -> BOTH
                else -> null
            }
        }

        /** The tokens accepted, for diagnostics. */
        const val ACCEPTED = "Forward, Backward, Both, None"
    }
}
