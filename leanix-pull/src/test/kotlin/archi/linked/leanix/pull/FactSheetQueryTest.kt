package archi.linked.leanix.pull

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FactSheetQueryTest {

    private val application = PullConfig.TypeSelection(
        name = "Application",
        fields = listOf("functionalSuitability"),
        lifecycle = true,
        relations = listOf("relApplicationToITComponent"),
    )

    @Test
    fun `the query filters on the type and pages with a cursor`() {
        val query = FactSheetQuery.of(PullConfig.DEFAULTS, application)

        assertTrue(query.contains("""facetKey: "FactSheetTypes""""))
        assertTrue(query.contains("""keys: ["Application"]"""))
        // Relay cursor connections, never an offset: an offset walk skips a record when the workspace
        // is edited mid-pull.
        assertTrue(query.contains("\$first: Int!"))
        assertTrue(query.contains("\$after: String"))
        assertTrue(query.contains("hasNextPage"))
        assertTrue(query.contains("endCursor"))
        assertTrue(query.contains("totalCount"))
    }

    @Test
    fun `type-specific fields go inside the inline fragment, not the base selection`() {
        val query = FactSheetQuery.of(PullConfig.DEFAULTS, application)

        val fragmentStart = query.indexOf("... on Application {")
        assertTrue(fragmentStart > 0, "there should be an inline fragment")
        // GraphQL rejects a field the interface does not declare, so a type-specific field at the base
        // level would fail the query for every other type too.
        assertTrue(query.indexOf("functionalSuitability") > fragmentStart)
        assertTrue(query.indexOf("lifecycle {") > fragmentStart)
        assertTrue(query.indexOf("relApplicationToITComponent") > fragmentStart)
        assertTrue(query.indexOf("displayName") < fragmentStart)
    }

    @Test
    fun `a relation pulls the edge and the far end's identity only`() {
        val query = FactSheetQuery.of(PullConfig.DEFAULTS, application)
        assertTrue(query.contains("factSheet { id type }"))
        assertTrue(query.contains("id activeFrom activeUntil description"))
    }

    @Test
    fun `braces balance and the indentation is readable`() {
        // print-query exists to be pasted into a workspace's GraphiQL, so the output has to be legible
        // and not merely valid.
        val query = FactSheetQuery.of(PullConfig.DEFAULTS, application)

        assertEquals(
            query.count { it == '{' },
            query.count { it == '}' },
            "unbalanced braces would be rejected by the API",
        )
        assertTrue(query.startsWith("query pullFactSheets("))
        assertTrue(query.endsWith("}"))
        assertTrue(
            query.lines().any { it == "        ... on Application {" },
            "the fragment keeps its indentation rather than being flattened",
        )
    }

    @Test
    fun `optional blocks are left out when they are switched off`() {
        val query = FactSheetQuery.of(
            PullConfig.DEFAULTS.copy(tags = false, subscriptions = false, completion = false),
            application,
        )
        assertFalse(query.contains("tags {"))
        assertFalse(query.contains("subscriptions {"))
        assertFalse(query.contains("completion {"))
    }

    @Test
    fun `the subtype field is requested inside the fragment, never at base level`() {
        val query = FactSheetQuery.of(
            PullConfig.DEFAULTS,
            application.copy(subTypeField = PullConfig.DEFAULT_SUBTYPE_FIELD),
        )

        val fragmentStart = query.indexOf("... on Application {")
        // `category` is not on BaseFactSheet, so a base-level request for it fails the whole query for
        // every type that does not declare it — the same trap `level` sets.
        assertTrue(query.indexOf("category") > fragmentStart)
        assertTrue(query.indexOf("displayName") < fragmentStart)
    }

    @Test
    fun `a type whose only extra is a subtype still gets a fragment`() {
        // Otherwise a type selected purely to learn its subtypes would silently ask for nothing.
        val query = FactSheetQuery.of(
            PullConfig.DEFAULTS,
            PullConfig.TypeSelection(name = "Organization", subTypeField = "category"),
        )
        assertTrue(query.contains("... on Organization {"))
        assertTrue(query.contains("category"))
    }

    @Test
    fun `a subtype field also listed under fields is asked for once`() {
        // Listing it in both places is a reasonable thing to do — the second is a refinement of the first —
        // and print-query exists to be read, so the document should not repeat itself.
        val query = FactSheetQuery.of(
            PullConfig.DEFAULTS,
            PullConfig.TypeSelection(
                name = "ITComponent",
                fields = listOf("category"),
                subTypeField = "category",
            ),
        )
        assertEquals(
            1,
            query.lines().count { it.trim() == "category" },
            "one selection, not two",
        )
    }

    @Test
    fun `a type with nothing type-specific gets no fragment at all`() {
        val query = FactSheetQuery.of(
            PullConfig.DEFAULTS,
            PullConfig.TypeSelection(name = "CustomType"),
        )
        assertFalse(query.contains("... on CustomType"))
        assertTrue(query.contains("""keys: ["CustomType"]"""))
    }

    @Test
    fun `one query per type, so one bad field name costs one type`() {
        val config = PullConfig.DEFAULTS.onlyTypes(listOf("Application", "Interface"))
        val queries = config.types.map { FactSheetQuery.of(config, it) }

        assertEquals(2, queries.size)
        assertTrue(queries[0].contains("""keys: ["Application"]"""))
        assertTrue(queries[1].contains("""keys: ["Interface"]"""))
        // No query carries another type's fragment, which is what keeps a field name this workspace
        // does not have from failing the pull for every type at once. (The Application query does
        // mention Interface — relApplicationToInterface is one of its relations — so the assertion is
        // about fragments, not about the word.)
        assertFalse(queries[0].contains("... on Interface"))
        assertFalse(queries[1].contains("... on Application"))
    }
}
