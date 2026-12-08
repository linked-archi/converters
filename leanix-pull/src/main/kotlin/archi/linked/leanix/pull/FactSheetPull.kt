package archi.linked.leanix.pull

import org.slf4j.LoggerFactory

/**
 * Walks the relay cursor connection for each selected type and collects the records.
 *
 * Pagination follows `pageInfo.endCursor`, never an offset. That is not only what the API offers — it
 * is what keeps a long pull correct: a fact sheet created while page seven is being fetched shifts
 * every offset after it, so an offset-based walk would silently skip a record. A cursor is a position
 * in the result, not a count into it.
 *
 * Types are pulled in the order they were selected, and records are kept in the order the API returned
 * them, so two pulls of an unchanged workspace produce the same file.
 */
class FactSheetPull(
    private val client: GraphQlClient,
    private val config: PullConfig,
    /** Progress, so a pull of a large workspace does not look stalled. */
    private val onProgress: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(FactSheetPull::class.java)

    /** What one type's pull produced. */
    data class TypeResult(
        val type: String,
        val records: List<LeanIxExport.FactSheetRecord>,
        /** What the workspace said the total was, for comparison against what arrived. */
        val totalCount: Int?,
        val pages: Int,
    )

    /** Pulls every selected type. */
    fun run(): List<TypeResult> = config.types.map { pullType(it) }

    private fun pullType(type: PullConfig.TypeSelection): TypeResult {
        val query = FactSheetQuery.of(config, type)
        val records = mutableListOf<LeanIxExport.FactSheetRecord>()
        var cursor: String? = null
        var pages = 0
        var totalCount: Int? = null
        val seen = mutableSetOf<String>()

        while (true) {
            val variables = buildMap<String, Any?> {
                put("first", config.pageSize)
                put("after", cursor)
            }
            val data = client.execute(query, variables)
            val connection = data.getAsJsonObject("allFactSheets")
                ?: throw IllegalArgumentException(
                    "The response for ${type.name} carried no allFactSheets object."
                )
            pages++

            if (totalCount == null) {
                totalCount = connection.get("totalCount")
                    ?.takeIf { it.isJsonPrimitive }?.asInt
            }

            val edges = connection.getAsJsonArray("edges")
            edges?.forEach { edge ->
                val node = edge.asJsonObject?.getAsJsonObject("node") ?: return@forEach
                FactSheetMapper.map(node, type)?.let { record ->
                    // A cursor walk should not repeat a fact sheet, but a workspace edited during the
                    // walk can shift one across a page boundary. Keeping the first copy is what makes
                    // the export a set of fact sheets rather than a log of what was seen.
                    if (seen.add(record.id)) records += record
                }
            }

            val pageInfo = connection.getAsJsonObject("pageInfo")
            val hasNext = pageInfo?.get("hasNextPage")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            cursor = pageInfo?.get("endCursor")?.takeIf { it.isJsonPrimitive }?.asString

            onProgress("${type.name}: ${records.size}${totalCount?.let { " of $it" } ?: ""} fact sheets")

            // A `hasNextPage` with no cursor to follow would loop forever on the first page.
            if (!hasNext || cursor == null) break
        }

        log.info("{}: {} fact sheet(s) over {} page(s)", type.name, records.size, pages)

        if (totalCount != null && totalCount != records.size) {
            log.warn(
                "{}: the workspace reported {} fact sheets but {} arrived. A difference here is " +
                    "normally a fact sheet created or deleted during the pull.",
                type.name, totalCount, records.size,
            )
        }

        return TypeResult(type.name, records, totalCount, pages)
    }
}
