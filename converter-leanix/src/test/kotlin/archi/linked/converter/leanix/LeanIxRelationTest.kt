package archi.linked.converter.leanix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The three routes by which a relation field name becomes a directed edge.
 *
 * Asserted directly rather than only through a conversion, because the resolution decides both the
 * direction a relationship points and whether two exported copies of one edge become one resource — and a
 * defect in it produces a graph that is plausible and wrong.
 */
class LeanIxRelationTest {

    // ── Route 1: the published ontology ─────────────────────────────────────────

    @Test
    fun `a published relation takes its direction from the ontology, from either side`() {
        val fromApplication = LeanIxRelation.resolve("relApplicationToITComponent")
        val fromComponent = LeanIxRelation.resolve("relITComponentToApplication")

        // SAP's diagram: an Application uses an IT Component.
        assertEquals("Uses", fromApplication.canonicalType)
        assertEquals("Uses", fromComponent.canonicalType)
        assertEquals("uses", fromApplication.published?.unqualified)
        assertEquals("qualifiedUses", fromApplication.published?.qualified)

        // Read from the Application end it already points the published way; from the ITComponent end it
        // has to be turned round, so both collapse onto one edge.
        assertEquals(false, fromApplication.reversed)
        assertEquals(true, fromComponent.reversed)
    }

    @Test
    fun `every published relationship resolves to its own class`() {
        // A guard against the mapping table drifting away from the vocabulary it transcribes. Two relations of
        // the optional Data Product, and an extension powering a business application, are drawn in SAP's
        // diagram but have no out-of-the-box field name to read.
        val drawnOnly = setOf("Produces", "DerivesFrom", "Powers")
        for (relationship in LeanIxVocabulary.RELATIONSHIPS.filter { it.qualifiedClass !in drawnOnly }) {
            val fields = LeanIxVocabulary.FIELD_TO_RELATIONSHIP
                .filterValues { it == relationship.qualifiedClass }
                .keys
            assertTrue(
                fields.isNotEmpty(),
                "no LeanIX field name maps to ${relationship.qualifiedClass}",
            )
            for (field in fields) {
                assertEquals(
                    relationship.qualifiedClass,
                    LeanIxRelation.resolve(field).published?.qualifiedClass,
                    "$field should resolve to ${relationship.qualifiedClass}",
                )
            }
        }
    }

    @Test
    fun `both sides of one edge collapse into one relation pointing the published way`() {
        val application = sheet("app-1", "Application")
        val component = sheet("itc-1", "ITComponent")

        val relations = LeanIxRelation.canonicalise(
            listOf(application, component),
            mapOf(
                application.id to listOf(
                    raw("r-a", "relApplicationToITComponent", component.id, "ITComponent",
                        activeFrom = "2021-04-01"),
                ),
                component.id to listOf(
                    raw("r-b", "relITComponentToApplication", application.id, "Application",
                        description = "runs on"),
                ),
            ),
        )

        assertEquals(1, relations.size, "one edge, described from both ends, is one relationship")
        val relation = relations.single()
        assertEquals("Uses", relation.published?.qualifiedClass)
        assertEquals("app-1", relation.sourceId)
        assertEquals("itc-1", relation.targetId)
        // Attributes are taken from whichever side supplied them, so nothing is lost by merging.
        assertEquals("2021-04-01", relation.activeFrom)
        assertEquals("runs on", relation.description)
        assertEquals(listOf("r-a", "r-b"), relation.leanixIds, "both workspace records stay traceable")
        assertEquals(
            listOf("relApplicationToITComponent", "relITComponentToApplication"),
            relation.declaredTypes,
        )
    }

    // ── Route 2: the hierarchy the ontology does not model ──────────────────────

    @Test
    fun `the hierarchy pair resolves to one published edge running parent to child`() {
        val toChild = LeanIxRelation.resolve("relToChild")
        val toParent = LeanIxRelation.resolve("relToParent")

        assertEquals("FactSheetHierarchy", toChild.published?.qualifiedClass)
        assertEquals("FactSheetHierarchy", toParent.published?.qualifiedClass)
        assertEquals("parentOf", toChild.published?.unqualified)
        assertEquals(toChild.canonicalType, toParent.canonicalType)
        assertEquals(false, toChild.reversed)
        assertEquals(true, toParent.reversed, "relToParent points from the child, so it is turned round")
        // Still flagged, because it is the one relationship that also gets skos:broader.
        assertTrue(toChild.hierarchy)
        assertTrue(toParent.hierarchy)
    }

    @Test
    fun `a self-referential relationship is never reversed`() {
        // FactSheetHierarchy has FactSheet at both ends, so the "written from a range end" test would
        // reverse every hierarchy edge if it did not also check the domains.
        val hierarchy = LeanIxVocabulary.relationshipByClass("FactSheetHierarchy")
        assertEquals(setOf(LeanIxVocabulary.FACT_SHEET), hierarchy?.domains)
        assertEquals(setOf(LeanIxVocabulary.FACT_SHEET), hierarchy?.ranges)
        assertEquals(false, LeanIxRelation.resolve("relToChild").reversed)
    }

    @Test
    fun `data is CRUD from an application and transferred by an interface`() {
        // Two relations in SAP's diagram, two relationship types: one per label.
        assertEquals("Crud", LeanIxRelation.resolve("relApplicationToDataObject").published?.qualifiedClass)
        assertEquals("Transfers", LeanIxRelation.resolve("relInterfaceToDataObject").published?.qualifiedClass)
        assertEquals(true, LeanIxRelation.resolve("relDataObjectToInterface").reversed)
    }

    @Test
    fun `one relationship admits several pairs, and each field says which end it is written from`() {
        // supports runs Application → BusinessCapability *and* BusinessCapability → Platform: a
        // BusinessCapability is a target in one pair and a source in the other, so direction is per field.
        val appToCapability = LeanIxRelation.resolve("relApplicationToBusinessCapability")
        val capabilityToApp = LeanIxRelation.resolve("relBusinessCapabilityToApplication")
        val capabilityToPlatform = LeanIxRelation.resolve("relBusinessCapabilityToPlatform")
        val platformToCapability = LeanIxRelation.resolve("relPlatformToBusinessCapability")

        for (resolution in listOf(appToCapability, capabilityToApp, capabilityToPlatform, platformToCapability)) {
            assertEquals("Supports", resolution.published?.qualifiedClass)
        }
        assertEquals(false, appToCapability.reversed)
        assertEquals(true, capabilityToApp.reversed)
        assertEquals(false, capabilityToPlatform.reversed, "a business capability supports a platform")
        assertEquals(true, platformToCapability.reversed)
    }

    @Test
    fun `a provider supports an initiative, and an application is owned by its team`() {
        assertEquals("Supports", LeanIxRelation.resolve("relProviderToInitiative").published?.qualifiedClass)
        assertEquals(false, LeanIxRelation.resolve("relProviderToInitiative").reversed)
        assertEquals(true, LeanIxRelation.resolve("relInitiativeToProvider").reversed)

        // Written from the application end, so turned round: the team owns.
        assertEquals("Owns", LeanIxRelation.resolve("relApplicationToOwningTeam").published?.qualifiedClass)
        assertEquals(true, LeanIxRelation.resolve("relApplicationToOwningTeam").reversed)
    }

    @Test
    fun `relations point the way SAP's diagram draws them, whichever side names them`() {
        // An initiative supports an objective; a provider offers an IT component; a platform runs an
        // application — each the other way round from the relationship this ontology first published.
        assertEquals("Supports", LeanIxRelation.resolve("relObjectiveToInitiative").published?.qualifiedClass)
        assertEquals(true, LeanIxRelation.resolve("relObjectiveToInitiative").reversed)
        assertEquals(false, LeanIxRelation.resolve("relInitiativeToObjective").reversed)

        assertEquals("Offers", LeanIxRelation.resolve("relITComponentToProvider").published?.qualifiedClass)
        assertEquals(true, LeanIxRelation.resolve("relITComponentToProvider").reversed)

        assertEquals("Runs", LeanIxRelation.resolve("relApplicationToPlatform").published?.qualifiedClass)
        assertEquals(true, LeanIxRelation.resolve("relApplicationToPlatform").reversed)
        assertEquals("Implements", LeanIxRelation.resolve("relPlatformToITComponent").published?.qualifiedClass)
        assertEquals(true, LeanIxRelation.resolve("relPlatformToITComponent").reversed)

        // An application runs on a system; a system uses an IT component.
        assertEquals("RunsOn", LeanIxRelation.resolve("relSystemToApplication").published?.qualifiedClass)
        assertEquals(true, LeanIxRelation.resolve("relSystemToApplication").reversed)
        assertEquals("Uses", LeanIxRelation.resolve("relSystemToITComponent").published?.qualifiedClass)
        assertEquals(false, LeanIxRelation.resolve("relSystemToITComponent").reversed)

        // An initiative affects a platform as it affects an application.
        val platformImpact = LeanIxRelation.resolve("relPlatformToInitiative")
        assertEquals("Affects", platformImpact.published?.qualifiedClass)
        assertEquals(true, platformImpact.reversed, "an Initiative affects a Platform, not the reverse")
    }

    @Test
    fun `a business context subtype resolves through its parent relationship`() {
        // A Process fact sheet is typed lmm:Process, a subclass of lmm:BusinessContext, so the endpoint
        // shape accepts it — which is what lets the subtype field names map at all.
        assertEquals("Supports", LeanIxRelation.resolve("relApplicationToProcess").published?.qualifiedClass)
        assertEquals(
            "IsAssociatedWith",
            LeanIxRelation.resolve("relValueStreamToBusinessCapability").published?.qualifiedClass,
        )
        assertEquals(
            "Improves",
            LeanIxRelation.resolve("relObjectiveToBusinessCapability").published?.qualifiedClass,
        )
    }

    @Test
    fun `a hierarchy described from both ends is one relation`() {
        val parent = sheet("bc-1", "BusinessCapability")
        val child = sheet("bc-2", "BusinessCapability")

        val relations = LeanIxRelation.canonicalise(
            listOf(parent, child),
            mapOf(
                parent.id to listOf(raw("r-1", "relToChild", child.id, "BusinessCapability")),
                child.id to listOf(raw("r-2", "relToParent", parent.id, "BusinessCapability")),
            ),
        )

        val relation = relations.single()
        assertTrue(relation.hierarchy)
        assertEquals("bc-1", relation.sourceId)
        assertEquals("bc-2", relation.targetId)
    }

    // ── Route 3: the mirror rule, for a tenant's own relation ───────────────────

    @Test
    fun `an unpublished paired relation falls back to the mirror rule`() {
        val resolution = LeanIxRelation.resolve("relApplicationToProductFamily")

        assertNull(resolution.published)
        assertEquals(false, resolution.hierarchy)
        // min("relApplicationToProductFamily", "relProductFamilyToApplication")
        assertEquals("relApplicationToProductFamily", resolution.canonicalType)
        assertEquals(
            "relProductFamilyToApplication",
            LeanIxRelation.mirrorOf("relApplicationToProductFamily"),
        )
        assertEquals(
            resolution.canonicalType,
            LeanIxRelation.resolve("relProductFamilyToApplication").canonicalType,
            "both sides still merge, even with no ontology to consult",
        )
        assertEquals(true, LeanIxRelation.resolve("relProductFamilyToApplication").reversed)
    }

    @Test
    fun `a self-relation has no mirror, so its direction is kept as written`() {
        // rel<A>To<A> mirrors to itself. Treating that as a mirror would make every such edge look like a
        // duplicate of itself and collapse A→B with B→A, which are different edges.
        assertNull(LeanIxRelation.mirrorOf("relApplicationToApplication"))
        val resolution = LeanIxRelation.resolve("relApplicationToApplication")
        assertEquals("relApplicationToApplication", resolution.canonicalType)
        assertEquals(false, resolution.reversed)
    }

    @Test
    fun `a name with no derivable mirror keeps itself`() {
        assertNull(LeanIxRelation.mirrorOf("relatesSomehow"))
        assertEquals("relatesSomehow", LeanIxRelation.resolve("relatesSomehow").canonicalType)
    }

    // ── Determinism ─────────────────────────────────────────────────────────────

    @Test
    fun `order of appearance follows the fact sheets, not the map`() {
        // A conversion of an unchanged export has to produce an unchanged file, so relation order must
        // not depend on how the parser happened to fill its map.
        val first = sheet("a", "Application")
        val second = sheet("b", "Application")
        val relationsBySheet = mapOf(
            second.id to listOf(raw("r-2", "relApplicationToITComponent", "itc-2", "ITComponent")),
            first.id to listOf(raw("r-1", "relApplicationToITComponent", "itc-1", "ITComponent")),
        )

        val relations = LeanIxRelation.canonicalise(listOf(first, second), relationsBySheet)

        assertEquals(listOf("a", "b"), relations.map { it.sourceId })
    }

    private fun sheet(id: String, type: String) = LeanIxModel.FactSheet(
        id = id, type = type, subType = null, name = null, displayName = null, description = null,
        status = null, createdAt = null, updatedAt = null, completion = null, lifecycle = null,
        tags = emptyList(), subscriptions = emptyList(), fields = emptyMap(),
    )

    private fun raw(
        id: String,
        type: String,
        targetId: String,
        targetType: String?,
        activeFrom: String? = null,
        description: String? = null,
    ) = LeanIxRelation.RawRelation(
        id = id, type = type, targetId = targetId, targetType = targetType,
        activeFrom = activeFrom, activeUntil = null, description = description,
    )
}
