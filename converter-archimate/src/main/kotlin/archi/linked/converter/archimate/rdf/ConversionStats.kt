package archi.linked.converter.archimate.rdf

data class ConversionStats(
    val elementsInput: Int,
    val elementsEmitted: Int,
    val relationshipsInput: Int,
    val relationshipsEmitted: Int,
    val propertiesEmitted: Int,
    val viewsEmitted: Int,
    val viewNodesEmitted: Int,
    val viewConnectionsEmitted: Int,
    val totalTriples: Int,
    // Performance metrics
    val parseTimeMs: Long = 0,
    val indexingTimeMs: Long = 0,
    val elementsTimeMs: Long = 0,
    val relationshipsTimeMs: Long = 0,
    val viewsTimeMs: Long = 0,
    val serializationTimeMs: Long = 0,
    val totalTimeMs: Long = 0,
    // Property tracking
    /**
     * Property keys that reached the graph as `schema:additionalProperty` pairs rather than as
     * predicates: a prefixed key whose prefix nothing declares, or a plain key with no `:` prefix to
     * promote it. Their values survive; they are not queryable by predicate.
     */
    val undefinedProperties: Set<String> = emptySet(),
    /**
     * `@type` values that resolved to no class IRI, so no extra `rdf:type` was emitted.
     *
     * Separate from [undefinedProperties] because the remedy is different: those need a namespace or a
     * rename of the *key*, while these need the *value* written as an absolute IRI, a declared prefixed
     * name, or a bare local name with `--ns-vocab` set.
     */
    val unresolvedTypes: Set<String> = emptySet(),
    /**
     * Keys declared under `object-properties:` whose value resolved to no IRI, as `key = value`.
     *
     * The value is the half that needs fixing, so it travels with the key. Distinct from
     * [unresolvedTypes] only in which predicate was involved; the remedy is the same shape.
     */
    val unresolvedObjectValues: Set<String> = emptySet()
)
