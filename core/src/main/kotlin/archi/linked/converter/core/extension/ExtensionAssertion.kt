package archi.linked.converter.core.extension

/**
 * One statement an author wants added about a model element, before anything has been resolved.
 *
 * Deliberately a flat record of *raw* strings rather than resolved IRIs. Extension data reaches a
 * converter by more than one route — a comment in the source file, an entry in the diagram index —
 * and each route only has to produce these; prefix resolution, direction handling and the
 * literal-versus-resource decision all happen once, in [ExtensionAssertionEmitter]. A route that
 * resolved its own IRIs would be a second place for the precedence rules to drift.
 *
 * @property subject the element as the author referred to it. Not necessarily the element's id:
 *   what counts as a usable reference is the converter's business, since only it knows what its
 *   ids are derived from.
 * @property predicate a CURIE or an absolute IRI
 * @property target a CURIE, an absolute IRI, or — when [objectIsLiteral] — the literal itself
 * @property objectIsLiteral true when the author asked for a literal, so [target] is used as
 *   written and never resolved. This is stated rather than inferred, because a bare value is
 *   genuinely ambiguous: `CC-4711` is a cost centre, and `CAP-1` is probably an element id.
 * @property rawDirection the `direction` token exactly as authored, or null when none was given.
 *   Kept beside the parsed [direction] so a token this converter does not recognise can be
 *   reported with the text the author wrote rather than with the Forward it was read as.
 * @property origin where this came from, quoted in diagnostics so the author knows which line or
 *   file to edit — e.g. `order-flow.puml:12` or `diagram-index.yaml`
 */
data class ExtensionAssertion(
    val subject: String,
    val predicate: String,
    val target: String,
    val direction: LinkDirection = LinkDirection.FORWARD,
    val objectIsLiteral: Boolean = false,
    val rawDirection: String? = null,
    val origin: String,
) {
    companion object {
        /**
         * An assertion whose direction token is parsed here, so an unrecognised one is carried
         * rather than rejected: the statement itself is still well formed.
         */
        fun of(
            subject: String,
            predicate: String,
            target: String,
            rawDirection: String? = null,
            objectIsLiteral: Boolean = false,
            origin: String,
        ) = ExtensionAssertion(
            subject = subject,
            predicate = predicate,
            target = target,
            direction = LinkDirection.parseOrNull(rawDirection) ?: LinkDirection.FORWARD,
            objectIsLiteral = objectIsLiteral,
            rawDirection = rawDirection?.takeIf { LinkDirection.parseOrNull(it) == null },
            origin = origin,
        )
    }
}
