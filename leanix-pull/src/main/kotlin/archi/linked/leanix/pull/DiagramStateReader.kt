package archi.linked.leanix.pull

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * Finds the fact sheets a diagram shows, inside a `state` blob nobody has documented.
 *
 * ## Why this is a search and not a parser
 *
 * Upstream documents the bookmark *envelope* — id, name, `bookmarkType`, timestamps, `state` — and then
 * says only that `state` holds "the diagram layout and filters" and that its content **varies by
 * bookmark type**. There is no published schema for the diagram case, and three editors write it
 * (Free Draw, Data Flow, and the Lucidchart integration), so there is probably not one shape even
 * within it.
 *
 * A parser written against a guessed schema would fail in the worst available way: silently, and
 * indistinguishably from a diagram that happens to be empty. So this walks the whole tree instead, and
 * recognises a fact sheet reference by **two independent signals agreeing**:
 *
 *  1. a key whose name is or ends in `factSheetId` / `factSheetIds`, and
 *  2. a value that is a LeanIX id — a UUID.
 *
 * Requiring both is what keeps it honest in both directions. Key alone would accept a renamed or
 * placeholder value; shape alone would sweep up every other UUID in the blob, and a diagram state is
 * full of them — node ids, edge ids, style ids, the bookmark's own id. A node id promoted to a fact
 * sheet id would mint a view node pointing at an element that does not exist, which is worse than
 * finding nothing.
 *
 * ## What it deliberately does not do
 *
 * **It does not read edges.** A connector between two boxes is only meaningful as a *relationship*, and
 * mapping one needs the relation's identity — which of the several edges that may join two fact sheets
 * this line is. Nothing recognisable in the blob supplies that, and inferring it from the inventory
 * would draw arrows nobody drew: an application and an interface joined by both `Provides` and `Consumes` give no way
 * to choose. So a diagram becomes a view with members and no links, and the converter says so.
 *
 * **It does not read geometry.** Coordinates are the part of a layout that moves whenever somebody
 * nudges a box, so guessing at them would buy churn in exchange for a position that might be wrong.
 *
 * Both are recorded as absent rather than approximated. [LeanIxDiagramExport.DiagramRecord.state] keeps
 * the blob under `--retain-state` so a release that can read them has the material to work from.
 */
object DiagramStateReader {

    /**
     * A LeanIX id: the canonical 8-4-4-4-12 hex form.
     *
     * Case-insensitive because a blob written by a browser may well upper-case them, and lenient about
     * the version nibble because that is upstream's business rather than a validity rule worth
     * enforcing on data we are only reading.
     */
    private val UUID = Regex(
        "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
        RegexOption.IGNORE_CASE,
    )

    /** Keys that name a fact sheet reference. Matched case-insensitively, and as a suffix. */
    private val FACT_SHEET_KEYS = listOf("factsheetid", "factsheetids")

    /**
     * How deep to walk before giving up.
     *
     * A layout is nested but not unboundedly so. The limit is a guard against a blob with a cycle
     * introduced by whatever serialised it, not a judgement about how deep a real diagram goes — 32 is
     * far past anything an editor would produce.
     */
    private const val MAX_DEPTH = 32

    /** What one walk found. */
    data class Result(
        /** Distinct fact sheet ids, sorted, so the export is stable when the editor is not. */
        val factSheetIds: List<String>,
        /** The keys the ids were found under, sorted — the *how*, for a reader checking the search. */
        val recognisedKeys: List<String>,
        /** Top-level keys of `state` that yielded nothing. */
        val unrecognisedTopLevelKeys: List<String>,
    )

    /** Walks [state] and reports what it found. A null or empty blob gives an empty result. */
    fun read(state: JsonObject?): Result {
        if (state == null) {
            return Result(emptyList(), emptyList(), emptyList())
        }

        val ids = sortedSetOf<String>()
        val keys = sortedSetOf<String>()
        val barren = mutableListOf<String>()

        for ((key, value) in state.entrySet()) {
            val before = ids.size
            collect(value, key, ids, keys, depth = 0)
            // Reported per top-level key rather than per leaf, because that is the granularity somebody
            // comparing this against a real workspace can act on: "look under `graph`" is useful,
            // "look under graph.nodes[3].style.border" is not.
            if (ids.size == before) barren += key
        }

        return Result(
            factSheetIds = ids.toList(),
            recognisedKeys = keys.toList(),
            unrecognisedTopLevelKeys = barren.sorted(),
        )
    }

    private fun collect(
        element: JsonElement?,
        key: String?,
        ids: MutableSet<String>,
        keys: MutableSet<String>,
        depth: Int,
    ) {
        if (element == null || element.isJsonNull || depth > MAX_DEPTH) return

        when {
            element.isJsonPrimitive -> {
                val primitive = element as JsonPrimitive
                if (!primitive.isString) return
                // Both signals, or nothing: a UUID under a key that does not name a fact sheet is one
                // of the many other ids a layout carries.
                if (key != null && namesFactSheet(key) && UUID.matches(primitive.asString)) {
                    ids += primitive.asString.lowercase()
                    keys += key
                }
            }

            element.isJsonArray -> {
                // The key is carried through an array rather than reset, so `factSheetIds: [a, b]`
                // still attributes each entry to the key that named them.
                (element as JsonArray).forEach { collect(it, key, ids, keys, depth + 1) }
            }

            element.isJsonObject -> {
                for ((childKey, child) in (element as JsonObject).entrySet()) {
                    collect(child, childKey, ids, keys, depth + 1)
                }
            }
        }
    }

    /** Whether [key] names a fact sheet reference: `factSheetId`, `factSheetIds`, or a suffix of one. */
    private fun namesFactSheet(key: String): Boolean {
        val lower = key.lowercase()
        return FACT_SHEET_KEYS.any { lower == it || lower.endsWith(it) }
    }
}
