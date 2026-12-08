package archi.linked.converter.structurizr

import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import kotlin.test.assertTrue

/**
 * A node is named in its view after the element it shows, and a link after its relationship (DD-41):
 * `{view}#node-{elementId}`, `{view}#link-{relationshipId}`. So a view may draw each once, and a workspace
 * whose view lists one twice fails the conversion rather than keeping one of the two.
 */
class StructurizrShapeIriTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://test.linked.archi/"
    private val modelId = "bigbank"

    private fun workspace(viewElements: String): File = File.createTempFile("workspace", ".json").apply {
        writeText(
            """
            {
              "id": 1, "name": "Big Bank",
              "model": {
                "people": [ { "id": "1", "name": "Customer", "tags": "Element,Person",
                              "relationships": [ { "id": "3", "sourceId": "1", "destinationId": "2", "description": "Uses" } ] } ],
                "softwareSystems": [ { "id": "2", "name": "Internet Banking System", "tags": "Element,Software System" } ]
              },
              "views": {
                "systemContextViews": [ { "key": "System Context", "softwareSystemId": "2",
                  "elements": [ $viewElements ],
                  "relationships": [ { "id": "3" } ] } ]
              }
            }
            """.trimIndent(),
        )
        deleteOnExit()
    }

    private fun convert(file: File) = LinkedArchiEmitter().emit(
        StructurizrParser().parse(file, modelId),
        ConversionOptions(inputFile = file, baseIri = base, modelId = modelId),
    )

    @Test
    fun `a node and a link are named in their view, the view key encoded`() {
        val model = convert(workspace("""{ "id": "1" }, { "id": "2" }"""))
        val view = "${base}c4/$modelId/view/System%20Context"
        assertTrue(model.contains(vf.createIRI("$view#node-1"), null, null), "node of element 1")
        assertTrue(model.contains(vf.createIRI("$view#node-2"), null, null), "node of element 2")
        assertTrue(model.contains(vf.createIRI("$view#link-3"), null, null), "link of relationship 3")
        assertTrue(model.subjects().none { it.stringValue().contains("/node/") || it.stringValue().contains("/link/") })
    }

    @Test
    fun `a view that draws one element twice fails the conversion`() {
        val e = assertThrows<IllegalArgumentException> {
            convert(workspace("""{ "id": "1" }, { "id": "2" }, { "id": "1" }"""))
        }
        assertTrue("one IRI" in e.message!! && "element '1'" in e.message!!, e.message)
    }
}
