package archi.linked.converter.plantuml

import archi.linked.converter.core.ArchitectureState
import archi.linked.converter.core.extension.LinkDirection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

/** The `'!la-` comment grammar: what it reads, and what it says when it cannot. */
class InFileAnnotationsTest {

    private fun parse(vararg lines: String, warn: (String) -> Unit = {}) =
        InFileAnnotations.parse(lines.toList(), "flow.puml", warn)

    @Test
    fun `a prefix declaration builds the table CURIEs resolve against`() {
        val a = parse("'!la-prefix am: https://meta.linked.archi/archimate3/onto#")
        assertEquals(mapOf("am" to "https://meta.linked.archi/archimate3/onto#"), a.prefixes)
    }

    @Test
    fun `the colon after a prefix is optional, because both spellings are natural`() {
        val withColon = parse("'!la-prefix kg: https://example.org/graph/").prefixes
        val without = parse("'!la-prefix kg https://example.org/graph/").prefixes
        assertEquals(withColon, without)
    }

    @Test
    fun `a link carries subject, predicate and target`() {
        val link = parse("'!la-link OrderService am:realizes kg:CAP-Orders").assertions.single()
        assertEquals("OrderService", link.subject)
        assertEquals("am:realizes", link.predicate)
        assertEquals("kg:CAP-Orders", link.target)
        assertEquals(LinkDirection.FORWARD, link.direction)
        assertTrue(!link.objectIsLiteral, "a link's object is a reference")
    }

    @Test
    fun `a link may declare a direction`() {
        val link = parse("'!la-link OrderService am:serves lx:APP-api Backward").assertions.single()
        assertEquals(LinkDirection.BACKWARD, link.direction)
        assertEquals(null, link.rawDirection, "a recognised token needs no reporting")
    }

    @Test
    fun `an unrecognised direction is carried for reporting, not rejected`() {
        // The statement is still well formed, so it is emitted Forward and the token reported.
        val link = parse("'!la-link OrderService am:serves lx:APP-api Sideways").assertions.single()
        assertEquals(LinkDirection.FORWARD, link.direction)
        assertEquals("Sideways", link.rawDirection)
    }

    @Test
    fun `data takes the rest of the line, so a literal may contain spaces`() {
        val data = parse("'!la-data OrderService x:owner Reference Data Team").assertions.single()
        assertEquals("x:owner", data.predicate)
        assertEquals("Reference Data Team", data.target)
        assertTrue(data.objectIsLiteral, "data is a literal, never resolved")
    }

    @Test
    fun `the origin names the file and line, so a warning points at what to edit`() {
        val a = parse("@startuml", "class A", "'!la-link A am:realizes kg:CAP-1")
        assertEquals("flow.puml:3", a.assertions.single().origin)
    }

    @Test
    fun `annotations are read from the whole file, not only the header`() {
        // Unlike an identity declaration, a statement about an element belongs beside the element.
        val a = parse("@startuml", "class A", "'!la-link A am:realizes kg:CAP-1", "@enduml")
        assertEquals(1, a.assertions.size)
    }

    @Test
    fun `ordinary comments and diagram content are left alone`() {
        val a = parse("' just a comment", "class A", "note right of A : text")
        assertTrue(a.isEmpty, "nothing here is a directive")
    }

    @Test
    fun `identity directives are not mistaken for unknown ones`() {
        val warnings = mutableListOf<String>()
        parse("'!la-model: orders", "'!la-view: flow", warn = { warnings += it })
        assertTrue(warnings.isEmpty(), "InFileIdentity owns those, was $warnings")
    }

    @Test
    fun `a misspelled directive is reported rather than ignored`() {
        val warnings = mutableListOf<String>()
        parse("'!la-lnik A am:realizes kg:CAP-1", warn = { warnings += it })
        assertTrue(
            warnings.single().contains("unknown directive '!la-lnik'"),
            "a typo that silently did nothing is the failure this avoids, was $warnings",
        )
    }

    @Test
    fun `a malformed link is reported with the shape it should have`() {
        val warnings = mutableListOf<String>()
        val a = parse("'!la-link OrderService", warn = { warnings += it })
        assertTrue(a.assertions.isEmpty(), "half a statement is not emitted")
        assertTrue(warnings.single().contains("Expected"), "should show the form, was $warnings")
    }

    // ── Statements about the view itself ─────────────────────────────────────

    @Test
    fun `a view-level link takes no subject, because the file is the view`() {
        val a = parse("'!la-view-link arch:architectureState arch:Target")
        assertTrue(a.assertions.isEmpty(), "this is not about an element")
        val link = a.viewAssertions.single()
        assertEquals("arch:architectureState", link.predicate)
        assertEquals("arch:Target", link.target)
        assertEquals(LinkDirection.FORWARD, link.direction)
        assertTrue(!link.objectIsLiteral)
    }

    @Test
    fun `a view-level link may run backward, for a predicate that points at the view`() {
        // arch:inView goes concept → view, so articulating a decision option needs the
        // inverse triple rather than a second predicate.
        val link = parse("'!la-view-link arch:inView kg:ReadReplicas Backward")
            .viewAssertions.single()
        assertEquals(LinkDirection.BACKWARD, link.direction)
        assertEquals("kg:ReadReplicas", link.target)
    }

    @Test
    fun `view-level data takes the rest of the line, like element data`() {
        val data = parse("'!la-view-data x:reviewedBy Jane Doe").viewAssertions.single()
        assertEquals("x:reviewedBy", data.predicate)
        assertEquals("Jane Doe", data.target)
        assertTrue(data.objectIsLiteral)
    }

    @Test
    fun `the view subject is filled in later, since the parser cannot know the view id`() {
        val parsed = parse("'!la-view-link arch:architectureState arch:Target")
        assertEquals(InFileAnnotations.VIEW_SUBJECT, parsed.viewAssertions.single().subject)

        val resolved = parsed.withViewSubject("target-payments")
        assertEquals("target-payments", resolved.viewAssertions.single().subject)
        assertEquals(
            "arch:architectureState", resolved.viewAssertions.single().predicate,
            "filling in the subject changes nothing else",
        )
    }

    @Test
    fun `view directives are not read as element ones, nor reported as unknown`() {
        val warnings = mutableListOf<String>()
        val a = parse(
            "'!la-view-link arch:architectureState arch:Baseline",
            "'!la-view-data x:note kept for the record",
            warn = { warnings += it },
        )
        assertTrue(warnings.isEmpty(), "both are known directives, was $warnings")
        assertEquals(2, a.viewAssertions.size)
        assertTrue(a.assertions.isEmpty())
    }

    @Test
    fun `a malformed view directive names the subjectless shape`() {
        val warnings = mutableListOf<String>()
        val a = parse("'!la-view-link arch:architectureState", warn = { warnings += it })
        assertTrue(a.viewAssertions.isEmpty(), "half a statement is not emitted")
        assertTrue(
            warnings.single().contains("no subject"),
            "the shape must say the subject is implied, was $warnings",
        )
    }

    @Test
    fun `isEmpty accounts for view-level statements too`() {
        assertTrue(!parse("'!la-view-link arch:architectureState arch:Target").isEmpty)
    }

    // ── Architecture state, a checked vocabulary rather than a free link ─────

    @Test
    fun `the architecture state directive reads a token, not a predicate and an IRI`() {
        val a = parse("'!la-architecture-state target")
        assertEquals(ArchitectureState.TARGET, a.architectureState)
        assertTrue(a.viewAssertions.isEmpty(), "it is a field, not a generic statement")
        assertTrue(a.assertions.isEmpty())
    }

    @Test
    fun `a spelling variant the ontology itself records is accepted`() {
        assertEquals(ArchitectureState.TARGET, parse("'!la-architecture-state To-Be").architectureState)
        assertEquals(ArchitectureState.BASELINE, parse("'!la-architecture-state as_is").architectureState)
    }

    @Test
    fun `a two-word spelling is accepted, since the vocabulary normalises the space`() {
        // Reading one token would refuse "As Is", which ArchitectureState itself maps to baseline.
        assertEquals(ArchitectureState.BASELINE, parse("'!la-architecture-state As Is").architectureState)
        assertEquals(ArchitectureState.TARGET, parse("'!la-architecture-state To Be").architectureState)
    }

    @Test
    fun `a typo fails the run instead of emitting a link to a term nothing defines`() {
        // The whole reason this is a field: written as '!la-view-link arch:architectureState
        // arch:Targt, the same mistake is emitted silently.
        val error = assertFailsWith<IllegalArgumentException> {
            parse("'!la-architecture-state Targt")
        }
        assertTrue(error.message!!.contains("Targt"), error.message)
        assertTrue(error.message!!.contains("baseline, target, transitional"), error.message)
    }

    @Test
    fun `a publication status is refused, since it is the other vocabulary`() {
        val error = assertFailsWith<IllegalArgumentException> {
            parse("'!la-architecture-state draft")
        }
        assertTrue(error.message!!.contains("status:"), error.message)
    }

    @Test
    fun `the directive is not reported as unknown, and a malformed one names the tokens`() {
        val warnings = mutableListOf<String>()
        parse("'!la-architecture-state target", warn = { warnings += it })
        assertTrue(warnings.isEmpty(), "it is a known directive, was $warnings")

        val malformed = mutableListOf<String>()
        val a = parse("'!la-architecture-state", warn = { malformed += it })
        assertNull(a.architectureState, "half a directive sets nothing")
        assertTrue(
            malformed.single().contains("baseline|target|transitional"),
            "the shape must list the accepted tokens, was $malformed",
        )
    }

    @Test
    fun `isEmpty accounts for the architecture state too`() {
        assertTrue(!parse("'!la-architecture-state baseline").isEmpty)
    }
}
