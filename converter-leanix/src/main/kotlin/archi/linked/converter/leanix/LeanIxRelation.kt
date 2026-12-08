package archi.linked.converter.leanix

/**
 * Decides which way a LeanIX relation points, and collapses the two sides of one edge into one.
 *
 * ## The problem
 *
 * A relation in LeanIX is a field on each of the two fact sheets it joins, and the two fields have
 * different names. An application's link to a component is `relApplicationToITComponent`; the same link,
 * read from the component, is `relITComponentToApplication`. An export scoped to both types therefore
 * contains the edge twice, and a converter that emitted what it read would produce two
 * `arch:QualifiedRelationship` resources for one relationship — pointing opposite ways, so no query would
 * match both, and every count of relationships would be doubled.
 *
 * Deduplicating on the LeanIX relation id does not work: the two sides are two records, so the ids
 * differ. What is equal is the *edge* — the pair of fact sheets and the relation between them.
 *
 * ## Two routes, in order
 *
 * **1. The published ontology.** `lmm:` declares the relationships of SAP's meta model diagram, each pointing
 * the way the diagram draws it. When [LeanIxVocabulary.relationshipFor] recognises a field name — its table
 * lists, per relationship, the fields written from each end — that direction wins and both sides collapse
 * onto the published class:
 *
 * | Read on | Field | Published as | Direction |
 * |---|---|---|---|
 * | Application A | `relApplicationToITComponent` → C | `lmm:Uses` | A → C |
 * | ITComponent C | `relITComponentToApplication` → A | `lmm:Uses` | A → C |
 * | Capability P | `relToChild` → Q | `lmm:FactSheetHierarchy` | P → Q |
 * | Capability Q | `relToParent` → P | `lmm:FactSheetHierarchy` | P → Q |
 *
 * The direction is a modelling decision made upstream rather than a tie-break, and because the mapping is
 * semantic it also collapses pairs whose names are *not* each other's mirror —
 * `relApplicationToInterface` and `relInterfaceToProviderApplication` are one ownership edge.
 *
 * **2. The mirror rule**, for a field name the ontology has no relationship for — which now means only a
 * relation a *workspace invented*, since every relationship the documented metamodel has is published. A
 * name of the form `rel<A>To<B>` has a derivable mirror `rel<B>To<A>`, and the lexicographically
 * smaller of the two is canonical. The tie-break is arbitrary, and deliberately so: without an ontology to
 * consult there is no *right* direction, and what a graph needs is the *same* direction every time, from
 * either side, in every run.
 *
 * The rule reads one field name and never what else the export contains. Choosing among the names
 * actually observed would be worse: a pull scoped to `Interface` alone observes one name, a later pull
 * adding `Application` observes two, and the canonical name could change — so widening a pull's scope
 * would silently move every published relationship IRI.
 *
 * Whichever route applies, the field names the workspace actually used are kept in
 * [LeanIxModel.Relation.declaredTypes], so the graph stays true about where it came from.
 */
object LeanIxRelation {

    /** `rel` + a type name + `To` + a type name. */
    private val PAIRED = Regex("^rel([A-Z][A-Za-z0-9]*)To([A-Z][A-Za-z0-9]*)$")

    /** One edge in canonical form, before its two sides are merged. */
    private data class Directed(
        val canonicalType: String,
        val sourceId: String,
        val targetId: String,
    )

    /**
     * The mirror of [field], or null when none can be derived.
     *
     * Only used by route 3. Visible for testing, since the mirror rule is the whole of the fallback.
     */
    fun mirrorOf(field: String): String? = when {
        LeanIxVocabulary.isHierarchy(field) ->
            if (field == LeanIxVocabulary.HIERARCHY_TO_PARENT) LeanIxVocabulary.HIERARCHY_TO_CHILD
            else LeanIxVocabulary.HIERARCHY_TO_PARENT
        else -> PAIRED.matchEntire(field)?.let { match ->
            val (from, to) = match.destructured
            // A self-relation is its own mirror, which would make every edge look like a duplicate of
            // itself. Reported as no mirror, so its direction is kept as written.
            if (from == to) null else "rel${to}To$from"
        }
    }

    /**
     * How [field] resolves: what identifies the edge, and whether it has to be turned round.
     *
     * @param canonicalType the identity of the edge — the published relationship's local name
     *   (`Uses`), the canonical hierarchy name, or the winner of the mirror rule
     * @param published the published relationship, or null for a relation the ontology does not declare
     * @param reversed true when [field] is written from the target end towards the source end
     * @param hierarchy true for the `relToParent` / `relToChild` pair, which is published like any other
     *   relationship but additionally gets `skos:broader`, as the ontology asks
     */
    data class Resolution(
        val canonicalType: String,
        val published: LeanIxVocabulary.Relationship?,
        val reversed: Boolean,
        val hierarchy: Boolean,
    )

    /** How [field] resolves. Visible for testing: the two routes are the whole of the behaviour. */
    fun resolve(field: String): Resolution {
        // 1. The published ontology decides, when it knows the field — the hierarchy included, now that
        //    lmm:FactSheetHierarchy exists.
        LeanIxVocabulary.relationshipFor(field)?.let { (relationship, reversed) ->
            return Resolution(
                canonicalType = relationship.qualifiedClass,
                published = relationship,
                reversed = reversed,
                hierarchy = LeanIxVocabulary.isHierarchy(field),
            )
        }

        // 2. A tenant's own relation, or one involving Platform, BusinessContext or System, for which the
        //    ontology declares no relationship: the mirror rule, so both sides still merge.
        val canonical = mirrorOf(field)?.let { mirror -> minOf(field, mirror) } ?: field
        return Resolution(
            canonicalType = canonical,
            published = null,
            reversed = canonical != field,
            hierarchy = false,
        )
    }

    /**
     * Every relation in [factSheets], canonicalised and merged.
     *
     * Merging keeps the first non-null value for each attribute and accumulates the LeanIX ids, so an
     * edge described on one side and left bare on the other still carries the description. Output order
     * follows first appearance, which keeps a re-conversion of an unchanged export byte-identical.
     *
     * @param relationsBySheet the relations each fact sheet declared, keyed by the fact sheet's id
     */
    fun canonicalise(
        factSheets: List<LeanIxModel.FactSheet>,
        relationsBySheet: Map<String, List<RawRelation>>,
    ): List<LeanIxModel.Relation> {
        val merged = LinkedHashMap<Directed, LeanIxModel.Relation>()

        // Fact sheet order, not map order, so the result does not depend on how the export was read.
        for (sheet in factSheets) {
            for (raw in relationsBySheet[sheet.id].orEmpty()) {
                val resolution = resolve(raw.type)
                val key = Directed(
                    canonicalType = resolution.canonicalType,
                    sourceId = if (resolution.reversed) raw.targetId else sheet.id,
                    targetId = if (resolution.reversed) sheet.id else raw.targetId,
                )

                val existing = merged[key]
                merged[key] = if (existing == null) {
                    LeanIxModel.Relation(
                        canonicalType = key.canonicalType,
                        published = resolution.published,
                        hierarchy = resolution.hierarchy,
                        declaredTypes = listOf(raw.type),
                        sourceId = key.sourceId,
                        targetId = key.targetId,
                        targetType = if (resolution.reversed) sheet.type else raw.targetType,
                        activeFrom = raw.activeFrom,
                        activeUntil = raw.activeUntil,
                        description = raw.description,
                        leanixIds = listOfNotNull(raw.id),
                    )
                } else {
                    existing.copy(
                        declaredTypes = (existing.declaredTypes + raw.type).distinct(),
                        targetType = existing.targetType
                            ?: if (resolution.reversed) sheet.type else raw.targetType,
                        activeFrom = existing.activeFrom ?: raw.activeFrom,
                        activeUntil = existing.activeUntil ?: raw.activeUntil,
                        description = existing.description ?: raw.description,
                        leanixIds = (existing.leanixIds + listOfNotNull(raw.id)).distinct(),
                    )
                }
            }
        }

        return merged.values.toList()
    }

    /**
     * A relation exactly as one fact sheet declared it, before canonicalisation.
     *
     * The parser's output and this object's input. Separate from [LeanIxModel.Relation] because that one
     * has a source, and a raw relation does not — it has an owner, which is the fact sheet it was read
     * from, and which end of the edge that is depends on the rules above.
     */
    data class RawRelation(
        val id: String?,
        val type: String,
        val targetId: String,
        val targetType: String?,
        val activeFrom: String?,
        val activeUntil: String?,
        val description: String?,
    )
}
