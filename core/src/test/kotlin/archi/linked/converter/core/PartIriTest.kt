package archi.linked.converter.core

import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The IRIs of the nodes a converter writes as parts of another resource.
 *
 * What they replace is a blank node, whose label is new on every parse: a merge could not match a
 * triple about one, and two runs of one conversion differed on every one of them. So what is pinned
 * here is the opposite — the same part gets the same IRI in every run, a different part a different
 * one, and every part sits under the resource it belongs to.
 */
class PartIriTest {

    private val vf = SimpleValueFactory.getInstance()
    private val node = vf.createIRI("https://example.org/la/archimate/m/view/v1#node-n1")
    private val link = vf.createIRI("https://example.org/la/archimate/m/view/v1#link-c1")
    private val folder = vf.createIRI("https://example.org/la/archimate/m/folder/f1")
    private val element = vf.createIRI("https://example.org/la/archimate/m/element/e1")
    private val other = vf.createIRI("https://example.org/la/archimate/m/element/e2")

    // ── The shapes ───────────────────────────────────────────────────────────

    @Test
    fun `a style, a route's cells and its points are named after what they belong to`() {
        assertEquals("${node.stringValue()}-style", PartIri.style(node).stringValue())
        assertEquals("${link.stringValue()}-points-0", PartIri.routeCell(link, 0).stringValue())
        assertEquals("${link.stringValue()}-points-2", PartIri.routeCell(link, 2).stringValue())
        assertEquals("${link.stringValue()}-point-2", PartIri.routePoint(link, 2).stringValue())
    }

    @Test
    fun `a folder entry and a pair sit under their owner, keyed by a digest`() {
        val entry = PartIri.listItem(folder, element).stringValue()
        assertTrue(
            Regex("""${Regex.escape(folder.stringValue())}/item/[0-9a-f]{${IriSegment.DIGEST_CHARS}}""").matches(entry),
            "was $entry",
        )
        val pair = PartIri.propertyValue(element, null, "owner", "Payments").stringValue()
        assertTrue(pair.startsWith("${element.stringValue()}/property/"), "was $pair")
    }

    // ── The same part, the same IRI ──────────────────────────────────────────

    @Test
    fun `the same part gets the same IRI every time`() {
        assertEquals(PartIri.listItem(folder, element), PartIri.listItem(folder, element))
        assertEquals(
            PartIri.propertyValue(element, "pd-1", "owner", "Payments"),
            PartIri.propertyValue(element, "pd-1", "owner", "Payments"),
        )
        assertEquals(PartIri.part(element, "tag", "t-1"), PartIri.part(element, "tag", "t-1"))
    }

    @Test
    fun `a folder entry is keyed by its member, not its position`() {
        // Two branches each adding a member must not both write one entry.
        assertNotEquals(PartIri.listItem(folder, element), PartIri.listItem(folder, other))
    }

    // ── A different part, a different IRI ────────────────────────────────────

    @Test
    fun `pairs that say different things get different IRIs`() {
        val owner = PartIri.propertyValue(element, null, "owner", "Payments")
        assertNotEquals(owner, PartIri.propertyValue(element, null, "owner", "Billing"))
        assertNotEquals(owner, PartIri.propertyValue(element, null, "team", "Payments"))
        assertNotEquals(owner, PartIri.propertyValue(element, "pd-1", "owner", "Payments"))
    }

    @Test
    fun `a pair's value in a language is keyed with it, in lower case, and one in none as before`() {
        val owner = vf.createIRI("https://example.org/m/c3")
        // The key `24:https://example.org/m/c3;8:property;-;6:Colour;3:Red;-;`, and the same with `2:en;` after it.
        val plain = PartIri.propertyValue(owner, null, "Colour", "Red")
        val english = PartIri.propertyValue(owner, null, "Colour", "Red", language = "en")
        assertEquals("https://example.org/m/c3/property/89c29bbb38221f42b53c", plain.stringValue())
        assertEquals("https://example.org/m/c3/property/6e04cf8caae4501f1887", english.stringValue())
        assertEquals(english, PartIri.propertyValue(owner, null, "Colour", "Red", language = " EN "))
        assertNotEquals(english, PartIri.propertyValue(owner, null, "Colour", "Red", language = "nl"))
        assertEquals(plain, PartIri.propertyValue(owner, null, "Colour", "Red", language = " "))
        // A pair with no value has no language.
        assertEquals(PartIri.propertyValue(owner, null, "Colour", null), PartIri.propertyValue(owner, null, "Colour", null, language = "en"))
    }

    @Test
    fun `an amount in a currency is a part of its pair, keyed by both`() {
        val owner = vf.createIRI("https://example.org/m/c3")
        // The pair is named as one that says the amount as text.
        val pair = PartIri.propertyValue(owner, null, "Budget", "450.50")
        assertEquals("https://example.org/m/c3/property/4c8e89d7f6467583e51e", pair.stringValue())
        // The key `54:https://example.org/m/c3/property/4c8e89d7f6467583e51e;5:value;6:450.50;3:EUR;`.
        assertEquals("${pair.stringValue()}/value/855edcdc1fb9312c297b", PartIri.propertyAmount(pair, "450.50", "EUR").stringValue())
        assertNotEquals(PartIri.propertyAmount(pair, "450.50", "EUR"), PartIri.propertyAmount(pair, "450.50", "USD"))
        assertNotEquals(PartIri.propertyAmount(pair, "450.50", "EUR"), PartIri.propertyAmount(pair, "450.5", "EUR"))
    }

    @Test
    fun `the key's parts cannot run into each other`() {
        assertNotEquals(PartIri.part(element, "tag", "ab", "c"), PartIri.part(element, "tag", "a", "bc"))
        assertNotEquals(PartIri.part(element, "tag", null, "x"), PartIri.part(element, "tag", "", "x"))
        assertNotEquals(PartIri.part(element, "tag", "x"), PartIri.part(element, "tag", "x", null))
    }

    @Test
    fun `one value on two owners does not share a segment`() {
        // A person's subscriptions on two fact sheets should not carry one recognisable segment.
        val a = PartIri.part(element, "subscription", "a@example.org").stringValue().substringAfterLast('/')
        val b = PartIri.part(other, "subscription", "a@example.org").stringValue().substringAfterLast('/')
        assertNotEquals(a, b)
    }

    @Test
    fun `the same key under two kinds names two parts`() {
        assertNotEquals(PartIri.part(element, "tag", "x"), PartIri.part(element, "link", "x"))
    }

    // ── What is refused ──────────────────────────────────────────────────────

    @Test
    fun `a kind is one plain path segment`() {
        assertFailsWith<IllegalArgumentException> { PartIri.part(element, "a/b", "x") }
        assertFailsWith<IllegalArgumentException> { PartIri.part(element, "", "x") }
    }
}
