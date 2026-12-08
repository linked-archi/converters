package archi.linked.converter.core.extension

/** The outcome of turning an authored extension value into an RDF term. */
sealed interface Resolution {

    /** The value named a resource, and [iri] is it. */
    data class AsIri(val iri: String) : Resolution

    /**
     * The value could not be turned into an IRI. [reason] says why and what would fix it, and is
     * reported to the author rather than swallowed — an extension link that silently became a
     * string is the defect this whole mapping exists to remove.
     */
    data class Unresolvable(val raw: String, val reason: String) : Resolution
}

/**
 * Turns an authored [ExtensionValue] into an IRI.
 *
 * Four forms are accepted, in this order of precedence:
 *
 * 1. **A CURIE against the document's own prefixes** — `am:realizes` with
 *    `xmlns:am="https://meta.linked.archi/archimate3/onto#"` on `bpmn:definitions` becomes
 *    `https://meta.linked.archi/archimate3/onto#realizes`. This comes first so the document
 *    always wins: a prefix the author declared means what they declared it to mean.
 * 2. **An absolute IRI** — `https://leanix.example.com/factsheet/APP-x`. Passed through untouched.
 * 3. **A bare name against a configured base** — `CAP-MasterDataManagement` with
 *    `--ns-global-id https://example.org/graph/`. The ArchiMate converter resolves `@id` property
 *    values the same way.
 * 4. **Anything else** is [Resolution.Unresolvable].
 *
 * The distinction between 1 and 2 is the awkward one, because a CURIE and an absolute IRI have
 * the same shape: `lx:APP-x` and `doi:10.1000/x` are both `prefix:rest`. Resolution 1 settles most
 * cases, and what reaches 2 is accepted as an IRI only when it looks unambiguously like one —
 * it contains `://`, or its scheme is one of a few in [ABSOLUTE_SCHEMES] that are common enough
 * to be worth recognising. A prefixed value that satisfies neither is a CURIE with an undeclared
 * prefix, which is reported rather than emitted as a bare `lx:APP-x` IRI that resolves nowhere.
 */
object ValueResolver {

    /**
     * Schemes accepted as absolute without a `://`.
     *
     * Accepted, not recommended: an `http`/`https` IRI dereferences and one of these does not, so
     * the documentation and fixtures use the former throughout. Refusing them would be wrong all
     * the same — they are valid absolute IRIs and an author may have one to reference.
     *
     * Kept short on purpose. Every entry is a scheme that no one would plausibly declare as an
     * XML prefix, so admitting it cannot shadow a CURIE; anything more exotic is better written
     * with an explicit prefix declaration than guessed at here.
     */
    private val ABSOLUTE_SCHEMES = setOf("urn", "mailto", "tag", "doi", "data")

    /**
     * Whether [value] names a resource on its own, without a base to resolve it against.
     *
     * This is how text content is told apart from a link target: `<am:realizes>kg:CAP-1</am:realizes>`
     * names a resource because `kg:` is declared, while `<x:tier>gold</x:tier>` does not and is a
     * literal. A bare name is deliberately *not* a resource here — `CC-4711` is a cost centre, not
     * an IRI, and only an explicit `rdf:resource` says otherwise.
     */
    fun namesResource(value: ExtensionValue): Boolean {
        if (value.prefix == null) return false
        return value.prefixNamespace != null ||
            value.raw.contains("://") ||
            value.prefix.lowercase() in ABSOLUTE_SCHEMES
    }

    /**
     * [value] as an IRI.
     *
     * @param bareNameBase base for a value carrying no prefix, or null when none is configured
     * @param bareNameOption the CLI option that supplies [bareNameBase], named in the reason so
     *   the message says what to set rather than only what went wrong
     */
    fun resolve(value: ExtensionValue, bareNameBase: String?, bareNameOption: String): Resolution {
        val raw = value.raw
        if (raw.isEmpty()) return Resolution.Unresolvable(raw, "the value is empty")

        if (value.prefix == null) {
            return when {
                bareNameBase != null -> Resolution.AsIri(bareNameBase + raw)
                else -> Resolution.Unresolvable(
                    raw,
                    "'$raw' has no prefix and no absolute IRI scheme, so there is nothing to " +
                        "resolve it against. Set $bareNameOption to give bare names a base, " +
                        "declare a prefix for them, or write the IRI in full"
                )
            }
        }

        value.prefixNamespace?.let { return Resolution.AsIri(it + raw.substring(value.prefix.length + 1)) }

        if (raw.contains("://") || value.prefix.lowercase() in ABSOLUTE_SCHEMES) {
            return Resolution.AsIri(raw)
        }

        return Resolution.Unresolvable(
            raw,
            "prefix '${value.prefix}:' in '$raw' is not declared in the BPMN document. Add " +
                "xmlns:${value.prefix}=\"…\" to bpmn:definitions, or write the IRI in full"
        )
    }
}
