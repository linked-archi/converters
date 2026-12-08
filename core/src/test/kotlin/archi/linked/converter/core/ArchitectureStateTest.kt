package archi.linked.converter.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The closed vocabulary behind `architectureState:`.
 *
 * The point of the type is that a typo cannot reach the graph. Written as a generic link,
 * `arch:architectureState arch:Targt` emits a reference to a term nothing defines and nothing
 * complains, because a generic predicate has no set of values to check against.
 */
class ArchitectureStateTest {

    @Test
    fun `the three states map to the individuals the core ontology defines`() {
        val ns = "https://meta.linked.archi/core#"
        assertEquals("${ns}Baseline", ArchitectureState.BASELINE.iri(ns))
        assertEquals("${ns}Target", ArchitectureState.TARGET.iri(ns))
        assertEquals("${ns}Transitional", ArchitectureState.TRANSITIONAL.iri(ns))
    }

    @Test
    fun `the namespace is not baked in, so an overridden core namespace still resolves`() {
        assertEquals(
            "https://example.org/core#Target",
            ArchitectureState.TARGET.iri("https://example.org/core#"),
        )
    }

    @ParameterizedTest
    @CsvSource(
        // canonical
        "baseline, BASELINE", "target, TARGET", "transitional, TRANSITIONAL",
        // the ontology's own skos:altLabels
        "as-is, BASELINE", "current, BASELINE", "current-state, BASELINE",
        "to-be, TARGET", "future, TARGET", "future-state, TARGET",
        "transition, TRANSITIONAL", "intermediate, TRANSITIONAL",
        // case and separator noise
        "Baseline, BASELINE", "TARGET, TARGET", "As Is, BASELINE", "as_is, BASELINE",
        "'  to-be  ', TARGET", "To Be, TARGET",
    )
    fun `a token is read whatever its spelling`(raw: String, expected: ArchitectureState) {
        assertEquals(expected, ArchitectureState.parseOrNull(raw))
    }

    @Test
    fun `an unknown token is refused, naming the accepted ones`() {
        val error = assertFailsWith<IllegalArgumentException> {
            ArchitectureState.parse("Targt") { "'flow.puml'" }
        }
        assertTrue(error.message!!.contains("Targt"), error.message)
        assertTrue(error.message!!.contains("baseline, target, transitional"), error.message)
        assertTrue(error.message!!.contains("'flow.puml'"), error.message)
    }

    @Test
    fun `a lifecycle status is refused here, and the message says where it belongs`() {
        // The confusion this vocabulary is most exposed to: 'draft' is a publication state, not a
        // description of which reality the diagram shows.
        val error = assertFailsWith<IllegalArgumentException> {
            ArchitectureState.parse("draft") { "'flow.puml'" }
        }
        assertTrue(error.message!!.contains("status:"), error.message)
    }

    @Test
    fun `parseOrNull returns null rather than throwing, for a caller that has a fallback`() {
        assertNull(ArchitectureState.parseOrNull("nonsense"))
    }

    // ── Two routes declaring the same thing ──────────────────────────────────

    @Test
    fun `one route declaring it is the value`() {
        assertEquals(
            ArchitectureState.TARGET,
            ArchitectureState.reconcile(ArchitectureState.TARGET, null) { "flow.puml" },
        )
        assertEquals(
            ArchitectureState.BASELINE,
            ArchitectureState.reconcile(null, ArchitectureState.BASELINE) { "flow.puml" },
        )
    }

    @Test
    fun `neither declaring it emits nothing, since silence is not an assertion`() {
        assertNull(ArchitectureState.reconcile(null, null) { "flow.puml" })
    }

    @Test
    fun `both agreeing is fine`() {
        assertEquals(
            ArchitectureState.TARGET,
            ArchitectureState.reconcile(
                ArchitectureState.TARGET, ArchitectureState.TARGET,
            ) { "flow.puml" },
        )
    }

    @Test
    fun `both disagreeing fails rather than one winning`() {
        // Baseline and target are opposite claims about one diagram. Preferring either silently
        // would publish a future architecture as current, or the reverse.
        val error = assertFailsWith<IllegalArgumentException> {
            ArchitectureState.reconcile(
                ArchitectureState.TARGET, ArchitectureState.BASELINE,
            ) { "flow.puml" }
        }
        assertTrue(error.message!!.contains("Conflicting architectureState"), error.message)
        assertTrue(error.message!!.contains("'target'"), error.message)
        assertTrue(error.message!!.contains("'baseline'"), error.message)
        assertTrue(error.message!!.contains("flow.puml"), error.message)
    }
}
