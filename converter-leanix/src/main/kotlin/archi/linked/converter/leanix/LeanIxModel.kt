package archi.linked.converter.leanix

/**
 * Intermediate model for a LeanIX export.
 *
 * One export is one model: every fact sheet in it shares an IRI namespace and a set of named graphs.
 * That is the same decision the Backstage converter makes for a catalog, and for the same reason —
 * relations cross fact sheet types, so splitting an export per type would put the two ends of an edge
 * in different namespaces and turn every internal reference into a dangling one.
 */
data class LeanIxModel(
    val modelId: String,
    val sourceFile: String,
    /** The workspace the export came from, for provenance and for linking back. */
    val workspace: Workspace?,
    /** The fact sheet types the export was scoped to, in pull order. */
    val factSheetTypes: List<String>,
    /** When the workspace was read, from the export envelope. */
    val exportedAt: String?,
    val factSheets: List<FactSheet>,
    /**
     * Relations, already canonicalised and de-duplicated.
     *
     * A LeanIX export contains an edge twice when both its endpoint types are in scope — once from
     * each side. These are the edges that survived [LeanIxRelation.canonicalise], each appearing once
     * and pointing the same way whichever side it was read from.
     */
    val relations: List<Relation>,
) {

    data class Workspace(val name: String, val url: String?)

    /**
     * One fact sheet.
     *
     * [id] is the LeanIX UUID, and it is the only thing here treated as identity. Names are labels:
     * LeanIX lets a fact sheet be renamed without changing its id, so minting an IRI from the name
     * would move a published resource on an edit that changed nothing real.
     */
    data class FactSheet(
        val id: String,
        /**
         * The fact sheet type, which LeanIX always reports as the parent: `Application`, not
         * `BusinessApplication`. [subType] is what narrows it.
         */
        val type: String,
        /**
         * The fact sheet's subtype, as the workspace spells it — `businessApplication`, `software` — or
         * null when it has none.
         *
         * LeanIX carries this on a field, conventionally `category`, and not in the type: a Business
         * Application is an `Application` fact sheet with `category = businessApplication`, and the API's
         * own subtype filter is a `category` facet beside the `FactSheetTypes` one. So the pair
         * ([type], [subType]) is what identifies the kind of thing this is, and [type] alone cannot tell a
         * Microservice from an AI Agent.
         *
         * Lower camel as LeanIX writes it, which is not how the published ontology names the matching
         * classes — `businessApplication` against `lmm:BusinessApplication`. The emitter normalises when it
         * resolves one; nothing normalises it here, because the export's job is to record what the
         * workspace said.
         */
        val subType: String?,
        val name: String?,
        val displayName: String?,
        val description: String?,
        val status: String?,
        val createdAt: String?,
        val updatedAt: String?,
        val completion: Double?,
        val lifecycle: Lifecycle?,
        val tags: List<Tag>,
        val subscriptions: List<Subscription>,
        /** Workspace-defined fields, keyed as the workspace names them. Never the subtype field. */
        val fields: Map<String, String>,
    ) {
        /** What a reader should see: the display name, falling back to the name, then the id. */
        val label: String get() = displayName ?: name ?: id
    }

    data class Lifecycle(val current: String?, val phases: List<Phase>)

    data class Phase(val phase: String, val startDate: String?)

    data class Tag(val id: String?, val name: String, val group: String?)

    data class Subscription(val email: String?, val type: String?, val roles: List<String>)

    /**
     * One relation between two fact sheets, in its canonical direction.
     *
     * @param canonicalType what identifies the edge, and so decides the IRI: the published
     *   relationship's local name when [published] is set, otherwise the hierarchy name or the winner
     *   of the mirror rule. Resolved by [LeanIxRelation.resolve], and **not necessarily a name the
     *   workspace uses** — see there for why that is the price of an IRI that does not move when the
     *   pull's scope changes.
     * @param published the published `lmm:` relationship this edge expresses, or null when the v4
     *   ontology has none for it — the fact sheet hierarchy, or a relation a tenant added
     * @param hierarchy true for the `relToParent` / `relToChild` pair, which the v4 ontology does not
     *   model and which the emitter therefore expresses with `skos:broader`
     * @param declaredTypes the field names the export actually used for this edge, in the order they
     *   were read. What the workspace calls it, which [canonicalType] may not be.
     * @param sourceId the fact sheet the canonical direction points from
     * @param targetId the fact sheet it points to
     * @param leanixIds the relation ids LeanIX gave the edge, one per side it was seen from. Plural
     *   because the two sides of one edge are two records in the workspace, and either is a way back
     *   to it.
     */
    data class Relation(
        val canonicalType: String,
        val published: LeanIxVocabulary.Relationship?,
        val hierarchy: Boolean,
        val declaredTypes: List<String>,
        val sourceId: String,
        val targetId: String,
        val targetType: String?,
        val activeFrom: String?,
        val activeUntil: String?,
        val description: String?,
        val leanixIds: List<String>,
    )
}
