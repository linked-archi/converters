package archi.linked.converter.plantuml.svg

import archi.linked.converter.plantuml.PlantUmlParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/**
 * Checks that `--base-iri` turns into anchors the browser can actually follow.
 *
 * The link goes in as PlantUML `[[iri]]` syntax, but PlantUML silently ignores a link it
 * cannot place, so asserting on the annotated source would prove nothing. These tests read
 * the rendered SVG instead, which is what a reader clicks.
 */
class PumlSvgLinkTest {

    private val baseIri = "https://example.org/la/plantuml/demo/element/"

    @TempDir
    lateinit var tempDir: Path

    /** The element IRIs the SVG links to, one per anchor. */
    private fun linkedIris(source: String): List<String> {
        val input = File(tempDir.toFile(), "diagram-${source.hashCode()}.puml")
        input.writeText(source)
        val output = File(tempDir.toFile(), "${input.nameWithoutExtension}.svg")
        // Smetana keeps the test independent of a Graphviz install.
        PumlSvgRenderer().render(input, output, baseIri, LayoutEngine.SMETANA)
        return Regex("""<a href="([^"]+)"""")
            .findAll(output.readText())
            .map { it.groupValues[1] }
            .toList()
    }

    /** Element ids as `convert` mints them, so the two commands agree on the IRI. */
    private fun parsedIds(source: String): List<String> {
        val input = File(tempDir.toFile(), "parsed-${source.hashCode()}.puml")
        input.writeText(source)
        return PlantUmlParser().parse(input, "demo").elements.map { it.id }
    }

    @Test
    fun `bracket shorthand components are linked`() {
        val source = """
            @startuml
            package "Frontend" {
              [WebUI]
              [MobileApp] as Mobile
            }
            [OrderService]
            [WebUI] --> [OrderService] : places order
            Mobile --> [OrderService]
            @enduml
        """.trimIndent()

        val iris = linkedIris(source)

        // `[MobileApp] as Mobile` is referred to as Mobile, so that is its id.
        for (id in listOf("Frontend", "WebUI", "Mobile", "OrderService")) {
            assertTrue(iris.contains(baseIri + id), "Expected a link to $id, got: $iris")
        }
    }

    @Test
    fun `use case and actor shorthands are linked`() {
        val source = """
            @startuml
            :Customer: as Cust
            rectangle Shop {
              (Browse Catalog)
              (Place Order) as Order
            }
            Cust --> (Browse Catalog)
            Cust --> Order
            @enduml
        """.trimIndent()

        val iris = linkedIris(source)

        // Aliased shorthands take their alias: `:Customer: as Cust` and `(Place Order) as Order`.
        // `(Browse Catalog)` has none, so it takes its display name.
        for (id in listOf("Cust", "Shop", "Browse_Catalog", "Order")) {
            assertTrue(iris.contains(baseIri + id), "Expected a link to $id, got: $iris")
        }
    }

    @Test
    fun `interface shorthand is linked`() {
        val source = """
            @startuml
            () "PaymentApi" as PApi
            [OrderService] --> PApi
            @enduml
        """.trimIndent()

        val iris = linkedIris(source)

        // `() "PaymentApi" as PApi` displays PaymentApi and is referred to as PApi.
        assertTrue(iris.contains(baseIri + "PApi"), "Expected a link to PApi, got: $iris")
    }

    @Test
    fun `keyword declarations stay linked`() {
        val source = """
            @startuml
            abstract class AbstractRepo
            class "Order Line" as OrderLine {
              +qty: Int
            }
            interface Payable
            enum Currency {
              EUR
            }
            AbstractRepo <|-- OrderLine
            OrderLine ..> Payable
            @enduml
        """.trimIndent()

        val iris = linkedIris(source)

        // `class "Order Line" as OrderLine` takes its alias; the rest are their own identifiers.
        for (id in listOf("AbstractRepo", "OrderLine", "Payable", "Currency")) {
            assertTrue(iris.contains(baseIri + id), "Expected a link to $id, got: $iris")
        }
    }

    @Test
    fun `every parsed element is linked when each has its own declaration`() {
        val source = """
            @startuml
            package "Backend" {
              [OrderService]
              [PaymentService]
            }
            [OrderService] --> [PaymentService]
            @enduml
        """.trimIndent()

        // Deduplicated: PlantUML repeats the anchor per shape part (a sequence lifeline gets two).
        assertEquals(parsedIds(source).sorted(), linkedIris(source).map { it.removePrefix(baseIri) }.distinct().sorted())
    }

    @Test
    fun `relationship lines are never annotated`() {
        // A and B are declared only by the relationship, so there is nothing to link, and the
        // arrow itself must not pick up a link.
        val source = """
            @startuml
            [A] --> [B]
            @enduml
        """.trimIndent()

        assertTrue(linkedIris(source).isEmpty(), "Expected no links, got: ${linkedIris(source)}")
    }

    @Test
    fun `author written links are preserved`() {
        val source = """
            @startuml
            [WebUI] [[https://docs.example.org/webui]]
            [OrderService]
            @enduml
        """.trimIndent()

        val iris = linkedIris(source)

        assertTrue(iris.contains("https://docs.example.org/webui"), "Author link lost: $iris")
        assertTrue(iris.contains(baseIri + "OrderService"), "Expected a link to OrderService, got: $iris")
    }

    @Test
    fun `no base iri means no links`() {
        val input = File(tempDir.toFile(), "plain.puml")
        input.writeText("@startuml\n[WebUI]\n[OrderService]\n@enduml")
        val output = File(tempDir.toFile(), "plain.svg")

        PumlSvgRenderer().render(input, output, null, LayoutEngine.SMETANA)

        assertTrue(!output.readText().contains("<a href="), "Expected no anchors without --base-iri")
    }
}
