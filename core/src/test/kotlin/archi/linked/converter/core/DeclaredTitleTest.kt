package archi.linked.converter.core

import archi.linked.converter.core.validation.PublishedAssets
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * How a view gets its label, and what happens when nobody wrote one.
 *
 * An id is an address, chosen to be stable and URL-safe. Publishing it as a `skos:prefLabel` gives
 * every consumer something to show that nobody wrote to be read.
 */
class DeclaredTitleTest {

    private val file = File("order-flow.puml")

    @Test
    fun `the index title wins, because it is also the published dct-title`() {
        // The rule identity already follows: the index wins and the notation fills the gap.
        assertEquals(
            "Order Flow",
            DeclaredTitle.forView("Order Flow", "Drawn Title", "order-flow", file),
        )
    }

    @Test
    fun `the notation's own title fills the gap when the index is silent`() {
        assertEquals("Drawn Title", DeclaredTitle.forView(null, "Drawn Title", "order-flow", file))
    }

    @Test
    fun `blank is not a declaration`() {
        assertEquals("Drawn Title", DeclaredTitle.forView("   ", "Drawn Title", "order-flow", file))
        assertEquals("order-flow", DeclaredTitle.forView("", "  ", "order-flow", file))
    }

    @Test
    fun `a declared title is trimmed, since the surrounding space is not part of the name`() {
        assertEquals("Order Flow", DeclaredTitle.forView("  Order Flow  ", null, "order-flow", file))
    }

    @Test
    fun `with no title anywhere the id is used, and the run says so once`() {
        val warnings = mutableListOf<String>()
        val label = DeclaredTitle.forView(null, null, "order-flow", file, onWarn = { warnings += it })

        assertEquals("order-flow", label, "the id is the fallback, so the label is never empty")
        assertEquals(1, warnings.size, "said once, not per triple")
        assertTrue(warnings.single().contains("order-flow.puml"), warnings.single())
        assertTrue(warnings.single().contains("skos:prefLabel"), warnings.single())
        assertTrue(
            warnings.single().contains("--require-title"),
            "the message must name the way to make it an error, was ${warnings.single()}",
        )
    }

    @Test
    fun `a declared title warns about nothing`() {
        val warnings = mutableListOf<String>()
        DeclaredTitle.forView("Order Flow", null, "order-flow", file, onWarn = { warnings += it })
        assertTrue(warnings.isEmpty(), "nothing fell back, was $warnings")
    }

    @Test
    fun `--require-title turns the fallback into an error naming both remedies`() {
        val error = assertFailsWith<IllegalArgumentException> {
            DeclaredTitle.forView(null, null, "order-flow", file, requireDeclared = true)
        }
        assertTrue(error.message!!.contains("--require-title"), error.message)
        assertTrue(error.message!!.contains("diagram index"), error.message)
        assertTrue(error.message!!.contains("'title' line"), error.message)
    }

    @Test
    fun `--require-title is satisfied by either route`() {
        assertEquals(
            "From Index",
            DeclaredTitle.forView("From Index", null, "order-flow", file, requireDeclared = true),
        )
        assertEquals(
            "From File",
            DeclaredTitle.forView(null, "From File", "order-flow", file, requireDeclared = true),
        )
    }
}

/** The registry of published ontology and shape documents users name with `--shapes`/`--ontology`. */
class PublishedAssetsTest {

    @Test
    fun `the decision extension is resolvable by name, now that it is published`() {
        val onto = PublishedAssets.byName("arch-decision")
        val shapes = PublishedAssets.byName("arch-decision-shapes")

        assertNotNull(onto, "--ontology arch-decision must resolve")
        assertNotNull(shapes, "--shapes arch-decision-shapes must resolve")
        assertEquals("https://meta.linked.archi/arch-decision", onto.url)
        assertEquals("https://meta.linked.archi/arch-decision-shapes", shapes.url)
    }

    @Test
    fun `both appear in the list users are shown`() {
        assertTrue(PublishedAssets.names().containsAll(listOf("arch-decision", "arch-decision-shapes")))
    }

    @Test
    fun `the decision shapes are in no converter's default set`() {
        // A graph converted from diagrams links to decisions but contains none, so shapes targeting
        // ad:Decision would be downloaded to validate nothing.
        assertTrue(PublishedAssets.ARCH_DECISION_SHAPES !in PublishedAssets.BPMN_ALL_SHAPES)
        assertTrue(PublishedAssets.ARCH_DECISION_SHAPES != PublishedAssets.CORE_SHAPES)
    }

    @Test
    fun `every registered asset has a unique name, or a lookup would be ambiguous`() {
        val names = PublishedAssets.ALL.map { it.name }
        assertEquals(names.size, names.toSet().size, "duplicate short name in: $names")
    }
}
