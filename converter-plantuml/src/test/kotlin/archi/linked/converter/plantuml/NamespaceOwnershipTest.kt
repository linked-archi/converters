package archi.linked.converter.plantuml

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a package (or namespace, node, frame…) a PlantUML element is drawn inside becomes.
 *
 * It was `uml:namespace "Backend"`, a string under a predicate the UML ontology did not declare. The
 * package is emitted as an element of its own, so the link is now UML's `NamedElement::namespace`, which
 * `uml/onto` declares as `uml:namespace`: from the element to the package resource, not to its name.
 */
class NamespaceOwnershipTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/g/"
    private val namespace = vf.createIRI(UmlTypeDefaults.UML_NS, "namespace")

    private fun convert(body: String): Model {
        val parsed = PlantUmlParser().parseSource("@startuml\n$body\n@enduml", modelId = "m", sourceFile = "d.puml")
        return LinkedArchiEmitter().emit(
            parsed,
            ConversionOptions(inputFile = File("d.puml"), baseIri = base, modelId = "m"),
        )
    }

    private fun element(id: String) = vf.createIRI("${base}plantuml/m/element/$id")

    private fun ownerOf(graph: Model, id: String): IRI? =
        graph.filter(element(id), namespace, null).objects().filterIsInstance<IRI>().singleOrNull()

    @Test
    fun `an element in a package is owned by the package element`() {
        val graph = convert("package Backend {\n  [OrderService]\n}\n[WebUI]")
        assertEquals(element("Backend"), ownerOf(graph, "OrderService"))
        assertTrue(graph.contains(element("Backend"), null, null), "the owner is a resource of the model")
    }

    @Test
    fun `a nested package is owned by the package around it`() {
        val graph = convert("package Shop {\n  package Billing {\n    class Invoice\n  }\n}")
        assertEquals(element("Billing"), ownerOf(graph, "Invoice"))
        assertEquals(element("Shop"), ownerOf(graph, "Billing"))
    }

    @Test
    fun `a top-level element has no owner`() {
        val graph = convert("package Backend {\n  [OrderService]\n}\n[WebUI]")
        assertEquals(null, ownerOf(graph, "WebUI"))
        assertEquals(null, ownerOf(graph, "Backend"))
    }

    @Test
    fun `the package is never written as a name`() {
        val graph = convert("package Backend {\n  [OrderService]\n}")
        assertTrue(graph.filter(null, namespace, null).objects().none { it is Literal })
    }
}
