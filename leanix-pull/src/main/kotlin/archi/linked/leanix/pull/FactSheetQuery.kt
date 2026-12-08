package archi.linked.leanix.pull

/**
 * Composes the `allFactSheets` query for one fact sheet type.
 *
 * One query per type rather than one query for all of them, which is a deliberate trade of requests
 * for resilience. A single query would need every type's inline fragment in it, so one field name a
 * workspace does not have — and field names are workspace-configurable — fails the pull for every
 * type at once. Per type, that same mistake costs one type and names it.
 *
 * The shape is fixed by the API: `allFactSheets` is a relay cursor connection, so paging is
 * `first`/`after` against `pageInfo.endCursor` and never an offset.
 *
 * @see <a href="https://docs-eam.leanix.net/reference/pagination-in-graphql">SAP LeanIX — pagination
 *   in GraphQL</a>
 */
object FactSheetQuery {

    /**
     * The GraphQL document for [type], with `$first` and `$after` left as variables.
     *
     * Assembled line by line rather than from a single indented raw string. `print-query` exists to be
     * pasted into a workspace's GraphiQL, and interpolating a multi-line block into a `trimIndent()`
     * template flattens the block's own indentation — valid GraphQL, unreadable to the person checking
     * it.
     */
    fun of(config: PullConfig, type: PullConfig.TypeSelection): String {
        val lines = mutableListOf<String>()
        lines += "query pullFactSheets(\$first: Int!, \$after: String) {"
        lines += "  allFactSheets("
        lines += "    first: \$first"
        lines += "    after: \$after"
        lines += "    filter: { facetFilters: ["
        lines += "      { facetKey: \"FactSheetTypes\", operator: OR, keys: [\"${type.name}\"] }"
        lines += "    ] }"
        lines += "  ) {"
        lines += "    totalCount"
        lines += "    pageInfo { hasNextPage endCursor }"
        lines += "    edges {"
        lines += "      node {"

        config.baseFields.forEach { lines += "        $it" }
        if (config.completion) lines += "        completion { completion percentage }"
        if (config.tags) lines += "        tags { id name tagGroup { name } }"
        if (config.subscriptions) {
            lines += "        subscriptions { edges { node { type roles { name } user { email } } } }"
        }
        lines += fragment(type)

        lines += "      }"
        lines += "    }"
        lines += "  }"
        lines += "}"

        return lines.joinToString("\n")
    }

    /**
     * The `... on <Type>` block: the type's own fields, its subtype field, its lifecycle, and its relation
     * edges.
     *
     * The subtype field goes **here and not beside the base fields**, even though every type that has one
     * spells it `category`. It is not on `BaseFactSheet`, so a base-level request for it fails the whole
     * query for every type that does not declare it — the same reason `level` is per type. See
     * [PullConfig.TypeSelection.subTypeField].
     *
     * Relations pull the edge and the far end's **identity only** — `factSheet { id type }`. A relation
     * is a fact about both fact sheets, so pulling the far end's fields here would put a second, partial
     * description of it in the same export as its own full one, and a reader would have no way to tell
     * which was authoritative.
     */
    private fun fragment(type: PullConfig.TypeSelection): List<String> {
        val fields = type.requestedFields
        val hasBody = fields.isNotEmpty() || type.relations.isNotEmpty() || type.lifecycle
        if (!hasBody) return emptyList()

        val lines = mutableListOf("        ... on ${type.name} {")
        fields.forEach { lines += "          $it" }
        if (type.lifecycle) lines += "          lifecycle { asString phases { phase startDate } }"
        type.relations.forEach { relation ->
            lines += "          $relation {"
            lines += "            edges {"
            lines += "              node {"
            lines += "                id activeFrom activeUntil description"
            lines += "                factSheet { id type }"
            lines += "              }"
            lines += "            }"
            lines += "          }"
        }
        lines += "        }"
        return lines
    }
}
