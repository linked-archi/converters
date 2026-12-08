package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Mapping a GraphQL node into an export record.
 *
 * The nodes here are shaped as the API returns them — relations wrapped in `edges`/`node`,
 * subscriptions wrapped again, `completion` as an object — because that wrapping is the whole reason a
 * canonical export exists.
 */
class FactSheetMapperTest {

    private val gson = Gson()

    private val application = PullConfig.TypeSelection(
        name = "Application",
        fields = listOf("functionalSuitability", "alternatives"),
        lifecycle = true,
        relations = listOf("relApplicationToITComponent"),
    )

    private fun node(json: String): JsonObject = gson.fromJson(json.trimIndent(), JsonObject::class.java)

    @Test
    fun `a full node maps to a flat record`() {
        val record = FactSheetMapper.map(
            node(
                """
                {
                  "id": "app-1",
                  "type": "Application",
                  "name": "payments-gateway",
                  "displayName": "Payments Gateway",
                  "description": "Card payments.",
                  "status": "ACTIVE",
                  "createdAt": "2020-06-02T09:30:00Z",
                  "updatedAt": "2026-08-01T11:05:00Z",
                  "completion": { "completion": 0.83, "percentage": 83 },
                  "functionalSuitability": "adequate",
                  "alternatives": ["ledger", "cashbox"],
                  "lifecycle": {
                    "asString": "active",
                    "phases": [ { "phase": "active", "startDate": "2021-04-01" } ]
                  },
                  "tags": [ { "id": "t1", "name": "Cloud", "tagGroup": { "name": "Hosting" } } ],
                  "subscriptions": { "edges": [ { "node": {
                    "type": "RESPONSIBLE",
                    "roles": [ { "name": "Owner" } ],
                    "user": { "email": "subscriber@example.org" }
                  } } ] },
                  "relApplicationToITComponent": { "edges": [ { "node": {
                    "id": "r1",
                    "activeFrom": "2021-04-01",
                    "activeUntil": null,
                    "factSheet": { "id": "itc-1", "type": "ITComponent" }
                  } } ] }
                }
                """,
            ),
            application,
        )

        assertNotNull(record)
        assertEquals("app-1", record.id)
        assertEquals("Application", record.type)
        assertEquals("Payments Gateway", record.displayName)
        assertEquals(0.83, record.completion)
        assertEquals("active", record.lifecycle?.current)
        assertEquals(listOf("active"), record.lifecycle?.phases?.map { it.phase })

        assertEquals(1, record.tags.size)
        assertEquals("Hosting", record.tags.single().group)

        assertEquals(1, record.subscriptions.size)
        assertEquals("subscriber@example.org", record.subscriptions.single().email)
        assertEquals(listOf("Owner"), record.subscriptions.single().roles)

        // A multi-select is joined rather than dropped; a scalar is taken as written.
        assertEquals("adequate", record.fields["functionalSuitability"])
        assertEquals("ledger; cashbox", record.fields["alternatives"])

        val relation = record.relations.single()
        assertEquals("relApplicationToITComponent", relation.type)
        assertEquals("itc-1", relation.targetId)
        assertEquals("ITComponent", relation.targetType)
        assertEquals("2021-04-01", relation.activeFrom)
        assertNull(relation.activeUntil)
    }

    @Test
    fun `a node with no id cannot be identified, so it is dropped`() {
        assertNull(FactSheetMapper.map(node("""{ "type": "Application" }"""), application))
    }

    @Test
    fun `only the fields the configuration asked for are carried`() {
        // The API adds fields unasked. Sweeping them into the export would publish data nobody selected.
        val record = FactSheetMapper.map(
            node("""{ "id": "app-1", "functionalSuitability": "adequate", "somethingElse": "x" }"""),
            application,
        )
        assertEquals(setOf("functionalSuitability"), record!!.fields.keys)
    }

    @Test
    fun `a relation edge with no far end is dropped`() {
        val record = FactSheetMapper.map(
            node(
                """
                {
                  "id": "app-1",
                  "relApplicationToITComponent": { "edges": [
                    { "node": { "id": "r1" } },
                    { "node": { "id": "r2", "factSheet": { "id": "itc-2" } } }
                  ] }
                }
                """,
            ),
            application,
        )
        assertEquals(listOf("itc-2"), record!!.relations.map { it.targetId })
    }

    @Test
    fun `nulls and absent keys are the same thing`() {
        // A sparse workspace returns both, and neither says anything.
        val record = FactSheetMapper.map(
            node("""{ "id": "app-1", "displayName": null, "completion": null, "tags": null }"""),
            application,
        )
        assertNull(record!!.displayName)
        assertNull(record.completion)
        assertTrue(record.tags.isEmpty())
    }

    @Test
    fun `a subscription naming neither a person nor a role is not a subscription`() {
        val record = FactSheetMapper.map(
            node(
                """
                {
                  "id": "app-1",
                  "subscriptions": { "edges": [ { "node": { "type": "OBSERVER", "roles": [] } } ] }
                }
                """,
            ),
            application,
        )
        assertTrue(record!!.subscriptions.isEmpty())
    }

    @Test
    fun `the node's own type wins over the selection's name`() {
        val record = FactSheetMapper.map(
            node("""{ "id": "x", "type": "SomeRenamedType" }"""),
            application,
        )
        assertEquals("SomeRenamedType", record!!.type)
    }

    // ── Subtypes ────────────────────────────────────────────────────────────────

    private val withSubType = application.copy(subTypeField = "category")

    @Test
    fun `the subtype is lifted out of the fields map onto its own property`() {
        val record = FactSheetMapper.map(
            node(
                """
                {
                  "id": "app-1",
                  "type": "Application",
                  "category": "businessApplication",
                  "functionalSuitability": "adequate"
                }
                """,
            ),
            withSubType,
        )!!

        // A named property, because the converter resolves it to a class. Everything left in `fields` is a
        // per-tenant attribute with no meaning the converter can act on.
        assertEquals("businessApplication", record.subType)
        assertEquals("Application", record.type, "the type stays the parent LeanIX reported")
        assertEquals(mapOf("functionalSuitability" to "adequate"), record.fields)
    }

    @Test
    fun `the subtype field is not duplicated into fields when it is listed in both`() {
        // One value in the export twice would have the converter emit it as a class *and* as an ordinary
        // opaque field — two statements of the same thing, one of them unqueryable.
        val record = FactSheetMapper.map(
            node("""{ "id": "c-1", "category": "software" }"""),
            PullConfig.TypeSelection(
                name = "ITComponent",
                fields = listOf("category"),
                subTypeField = "category",
            ),
        )!!

        assertEquals("software", record.subType)
        assertTrue(record.fields.isEmpty())
    }

    @Test
    fun `no subtype field configured means no subtype read, even when the node carries one`() {
        // The rule the whole mapper follows: only what was asked for is exported. A `category` nobody
        // selected arrived because the API volunteered it.
        val record = FactSheetMapper.map(
            node("""{ "id": "app-1", "category": "businessApplication" }"""),
            application,
        )!!
        assertNull(record.subType)
        assertTrue(record.fields.isEmpty())
    }

    @Test
    fun `a fact sheet leaving its subtype empty gets none rather than a blank`() {
        assertNull(
            FactSheetMapper.map(node("""{ "id": "app-1", "category": null }"""), withSubType)!!.subType,
        )
        assertNull(
            FactSheetMapper.map(node("""{ "id": "app-1", "category": "  " }"""), withSubType)!!.subType,
        )
        assertNull(FactSheetMapper.map(node("""{ "id": "app-1" }"""), withSubType)!!.subType)
    }
}
