package archi.linked.leanix.pull

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.slf4j.LoggerFactory

/**
 * Fetches diagrams — bookmarks of type `VISUALIZER` — and normalises them into a
 * [LeanIxDiagramExport].
 *
 * ## Paging, and why `total` is the authority
 *
 * The bookmarks collection answers with an envelope carrying `data` and `total`. This pages until it
 * has `total` records, and then **compares the two numbers and says so if they disagree**. That check
 * is the point of the design rather than a nicety: the page parameters are not documented for this
 * collection, so a request that quietly ignored `page` would return the first page forever and a naive
 * loop would either spin or stop early with a plausible-looking partial export. A partial export is the
 * dangerous outcome — the next conversion would publish a graph missing views for no visible reason —
 * so a short read is reported loudly and the record count is always stated.
 *
 * ## What a record keeps
 *
 * The documented envelope fields, lifted into named properties; the fact sheet ids
 * [DiagramStateReader] could find, with a note on how confident that was; and the `state` blob itself
 * only when asked for. See [LeanIxDiagramExport] for why that line is drawn where it is.
 */
class DiagramPull(
    private val client: PathfinderRestClient,
    private val endpoints: LeanIxEndpoints,
    /** How many bookmarks to ask for at a time. */
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    /** Keep each diagram's `state` verbatim in the export. */
    private val retainState: Boolean = false,
    /** Reports what the operator needs to see, beside the log. */
    private val report: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(DiagramPull::class.java)

    /**
     * Every diagram the token can read, as records.
     *
     * @param bookmarkType which bookmark type to fetch. Defaults to diagrams; overridable because the
     *   same endpoint and the same envelope serve reports and dashboards, and somebody wanting those
     *   should not need a second tool.
     */
    fun pull(bookmarkType: String = LeanIxDiagramExport.BOOKMARK_TYPE_DIAGRAM): List<LeanIxDiagramExport.DiagramRecord> {
        val records = mutableListOf<LeanIxDiagramExport.DiagramRecord>()
        val seen = mutableSetOf<String>()
        var declaredTotal: Int? = null
        var page = 0

        while (page < MAX_PAGES) {
            val response = client.get(
                endpoints.bookmarksUrl,
                buildMap {
                    put("bookmarkType", bookmarkType)
                    put("size", pageSize.toString())
                    // Zero-based, which is what Pathfinder's other collections use. If the parameter is
                    // ignored the duplicate-id guard below stops the loop rather than letting it spin.
                    put("page", page.toString())
                },
            )

            response.int("total")?.let { declaredTotal = it }
            val data = response.records()
            if (data.isEmpty) break

            var added = 0
            for (entry in data) {
                val bookmark = entry.objectOrNull() ?: continue
                val id = bookmark.string("id") ?: continue
                // A page parameter the endpoint ignores would return page 0 again. Seeing an id twice is
                // the cheapest reliable signal that happened, and stopping is right either way: there is
                // nothing new in a page we have already read.
                if (!seen.add(id)) continue
                records += record(bookmark, id)
                added++
            }

            log.info(
                "Fetched {} bookmark(s) of type {} (page {}), {} new",
                data.size(), bookmarkType, page, added,
            )

            if (added == 0) break
            val total = declaredTotal
            if (total != null && records.size >= total) break
            if (data.size() < pageSize) break
            page++
        }

        if (page >= MAX_PAGES) {
            val message = "Stopped after $MAX_PAGES pages of bookmarks with ${records.size} " +
                "record(s). Either the workspace holds more diagrams than this tool expects, or the " +
                "endpoint is ignoring the page parameter. Raise --page-size to fetch more per request."
            log.warn(message)
            report(message)
        }

        val total = declaredTotal
        if (total != null && records.size != total) {
            val message = "LeanIX reported $total bookmark(s) of type $bookmarkType but " +
                "${records.size} were read. The export is incomplete, so converting it would publish " +
                "a graph missing views. Re-run, and if it persists override --bookmarks-url or raise " +
                "--page-size — a partial export is worse than a failed pull."
            log.warn(message)
            report(message)
        }

        return records
    }

    /** One bookmark as a record. */
    private fun record(bookmark: JsonObject, id: String): LeanIxDiagramExport.DiagramRecord {
        val state = bookmark.objectOrNull("state")
        val found = DiagramStateReader.read(state)

        if (found.factSheetIds.isEmpty()) {
            // Said per diagram, because it is per diagram that it matters: this is the difference
            // between "nobody put anything on this canvas" and "the layout is in a shape this tool does
            // not recognise", and only the operator looking at the workspace can tell which.
            val message = "diagram '${bookmark.string("name") ?: id}' ($id) yielded no fact sheet " +
                "references. Either it draws none, or its layout keeps them somewhere this tool does " +
                "not look" +
                if (found.unrecognisedTopLevelKeys.isEmpty()) {
                    " — it carries no state at all."
                } else {
                    ". Its state's top-level keys are: ${found.unrecognisedTopLevelKeys.joinToString(", ")}. " +
                        "Re-run with --retain-state to keep the blob for inspection."
                }
            log.warn(message)
            report(message)
        }

        return LeanIxDiagramExport.DiagramRecord(
            id = id,
            name = bookmark.string("name"),
            description = bookmark.string("description"),
            bookmarkType = bookmark.string("type") ?: bookmark.string("bookmarkType"),
            // Which editor drew it, when the bookmark says. Several spellings are tried because this is
            // the one envelope field whose name is not in the documented set, and a value that is
            // present under another name is worth having; absent, it is simply omitted.
            diagramKind = bookmark.string("diagramType")
                ?: bookmark.string("visualizerType")
                ?: bookmark.string("subType"),
            createdAt = bookmark.string("createdAt"),
            updatedAt = bookmark.string("updatedAt"),
            url = diagramUrl(id),
            ownerEmail = bookmark.objectOrNull("user")?.string("email")
                ?: bookmark.objectOrNull("createdByUser")?.string("email"),
            predefined = bookmark.bool("predefined"),
            factSheetIds = found.factSheetIds,
            stateCoverage = state?.let {
                LeanIxDiagramExport.StateCoverage(
                    factSheetIdsFound = found.factSheetIds.size,
                    recognisedKeys = found.recognisedKeys,
                    unrecognisedTopLevelKeys = found.unrecognisedTopLevelKeys,
                )
            },
            state = state.takeIf { retainState },
        )
    }

    /**
     * The workspace address of a diagram.
     *
     * `{workspace}diagrams/{id}` is the path a LeanIX workspace uses. Composed rather than read from the
     * bookmark, which carries no URL — and worth composing, because a view a reader can open is the
     * difference between a graph that can be checked against the source and one that can only be
     * regenerated.
     */
    private fun diagramUrl(id: String): String = "${endpoints.workspaceUrl}diagrams/$id"

    // ── JSON helpers ────────────────────────────────────────────────────────────
    //
    // Same guard-first discipline as FactSheetMapper, and for the same reason: Gson's typed accessors
    // throw on a JSON null or a wrong kind, and both are ordinary in an answer describing a sparse
    // record.

    /**
     * The records in a list response.
     *
     * `data` is what Pathfinder wraps a collection in. The two fallbacks cost a line each and cover the
     * shapes a reader would otherwise have to debug from an empty export: a bare array, and a
     * collection named after itself.
     */
    private fun JsonObject.records(): JsonArray =
        arrayOrNull("data") ?: arrayOrNull("bookmarks") ?: JsonArray()

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { (it as JsonPrimitive).asString }
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive && (it as JsonPrimitive).isNumber }?.asInt

    private fun JsonObject.bool(key: String): Boolean? =
        get(key)?.takeIf { it.isJsonPrimitive && (it as JsonPrimitive).isBoolean }?.asBoolean

    private fun JsonObject.objectOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arrayOrNull(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonElement.objectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    companion object {
        /** Bookmarks are few compared with fact sheets, so one modest page usually covers a workspace. */
        const val DEFAULT_PAGE_SIZE = 100

        /** A stop, so a page parameter that is ignored cannot loop forever. */
        const val MAX_PAGES = 200
    }
}
