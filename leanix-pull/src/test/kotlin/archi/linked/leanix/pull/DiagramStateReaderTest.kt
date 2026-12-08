package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Finding fact sheets in a layout blob nobody has documented.
 *
 * These tests are the specification for a *heuristic*, which makes them more load-bearing than usual:
 * upstream publishes no schema for a diagram's `state`, so the rule this encodes — a key that names a
 * fact sheet **and** a value shaped like a LeanIX id — is the whole of what stands between a useful view
 * and one full of nodes pointing at nothing.
 *
 * The negative cases matter more than the positive ones. A layout is dense with UUIDs that are not fact
 * sheets, and promoting one would mint a view node for an element that does not exist.
 */
class DiagramStateReaderTest {

    private val gson = Gson()

    private fun state(json: String): JsonObject = gson.fromJson(json, JsonObject::class.java)

    private val appId = "a1000000-0000-4000-8000-000000000001"
    private val itcId = "c1000000-0000-4000-8000-000000000002"

    // ── Finding them ────────────────────────────────────────────────────────────

    @Test
    fun `a factSheetId on a node is found`() {
        val result = DiagramStateReader.read(
            state(
                """
                { "graph": { "nodes": [
                    { "id": "n1", "factSheetId": "$appId", "x": 10, "y": 20 },
                    { "id": "n2", "factSheetId": "$itcId", "x": 90, "y": 20 }
                ] } }
                """.trimIndent(),
            ),
        )

        assertEquals(listOf(appId, itcId).sorted(), result.factSheetIds)
        assertEquals(listOf("factSheetId"), result.recognisedKeys)
        assertTrue(result.unrecognisedTopLevelKeys.isEmpty(), "graph did contribute, so it is not barren")
    }

    @Test
    fun `an array under factSheetIds attributes every entry to that key`() {
        val result = DiagramStateReader.read(
            state("""{ "filter": { "factSheetIds": ["$appId", "$itcId"] } }"""),
        )

        assertEquals(listOf(appId, itcId).sorted(), result.factSheetIds)
        assertEquals(listOf("factSheetIds"), result.recognisedKeys)
    }

    @Test
    fun `a suffixed key counts, since an editor may qualify it`() {
        val result = DiagramStateReader.read(
            state("""{ "edges": [ { "sourceFactSheetId": "$appId", "targetFactSheetId": "$itcId" } ] }"""),
        )

        assertEquals(listOf(appId, itcId).sorted(), result.factSheetIds)
        assertEquals(listOf("sourceFactSheetId", "targetFactSheetId"), result.recognisedKeys)
    }

    @Test
    fun `the key is matched whatever its case`() {
        val result = DiagramStateReader.read(state("""{ "nodes": [ { "FactSheetID": "$appId" } ] }"""))
        assertEquals(listOf(appId), result.factSheetIds)
    }

    @Test
    fun `one fact sheet on the canvas twice is one reference`() {
        val result = DiagramStateReader.read(
            state(
                """
                { "nodes": [ { "factSheetId": "$appId" }, { "factSheetId": "${appId.uppercase()}" } ] }
                """.trimIndent(),
            ),
        )

        // Lower-cased, so a blob that upper-cases an id does not produce two members for one element.
        assertEquals(listOf(appId), result.factSheetIds)
    }

    // ── Not finding things that are not fact sheets ──────────────────────────────

    @Test
    fun `a UUID under a key that names something else is left alone`() {
        val result = DiagramStateReader.read(
            state(
                """
                { "graph": {
                    "id": "e5000000-0000-4000-8000-00000000000f",
                    "nodes": [ { "id": "b7000000-0000-4000-8000-000000000009",
                                 "styleId": "d3000000-0000-4000-8000-00000000000a" } ]
                } }
                """.trimIndent(),
            ),
        )

        assertTrue(
            result.factSheetIds.isEmpty(),
            "a layout is dense with node, edge and style ids; promoting one would mint a view node " +
                "pointing at an element that does not exist. Got ${result.factSheetIds}",
        )
        assertEquals(listOf("graph"), result.unrecognisedTopLevelKeys)
    }

    @Test
    fun `a factSheetId whose value is not an id is not accepted`() {
        val result = DiagramStateReader.read(
            state("""{ "nodes": [ { "factSheetId": "Payments Gateway" }, { "factSheetId": "" } ] }"""),
        )

        assertTrue(
            result.factSheetIds.isEmpty(),
            "the key alone is not enough — a placeholder or a name would become a broken IRI",
        )
    }

    @Test
    fun `a numeric or boolean value under the key is ignored rather than stringified`() {
        val result = DiagramStateReader.read(
            state("""{ "nodes": [ { "factSheetId": 42 }, { "factSheetId": true }, { "factSheetId": null } ] }"""),
        )
        assertTrue(result.factSheetIds.isEmpty())
    }

    // ── Saying what it could not read ───────────────────────────────────────────

    @Test
    fun `top-level keys that contributed nothing are named, so a real tenant can be compared`() {
        val result = DiagramStateReader.read(
            state(
                """
                {
                  "nodes": [ { "factSheetId": "$appId" } ],
                  "viewport": { "zoom": 1.5 },
                  "filters": { "factSheetTypes": ["Application"] }
                }
                """.trimIndent(),
            ),
        )

        assertEquals(listOf(appId), result.factSheetIds)
        // Neither is a fault — a viewport and a type filter should contribute nothing — but the list is
        // what tells somebody looking at a real workspace which key a layout is hiding under.
        assertEquals(listOf("filters", "viewport"), result.unrecognisedTopLevelKeys)
    }

    @Test
    fun `an absent state is empty rather than a failure`() {
        val result = DiagramStateReader.read(null)

        assertTrue(result.factSheetIds.isEmpty())
        assertTrue(result.recognisedKeys.isEmpty())
        assertTrue(
            result.unrecognisedTopLevelKeys.isEmpty(),
            "nothing to report about a blob that is not there — which is how the caller tells " +
                "'no state' from 'state this tool could not read'",
        )
    }

    @Test
    fun `an empty state reports no keys at all`() {
        val result = DiagramStateReader.read(state("{}"))
        assertTrue(result.factSheetIds.isEmpty())
        assertTrue(result.unrecognisedTopLevelKeys.isEmpty())
    }

    @Test
    fun `deep nesting is walked, and a pathological depth does not blow the stack`() {
        // A real layout nests a handful deep. This is the guard against a blob whose serialiser produced
        // something absurd, which should stop rather than overflow.
        val deep = buildString {
            repeat(200) { append("""{"a":""") }
            append(""""x"""")
            repeat(200) { append("}") }
        }
        val result = DiagramStateReader.read(state("""{ "root": $deep }"""))
        assertTrue(result.factSheetIds.isEmpty())

        val reachable = state("""{ "a": { "b": { "c": { "d": { "factSheetId": "$appId" } } } } }""")
        assertEquals(listOf(appId), DiagramStateReader.read(reachable).factSheetIds)
    }
}
