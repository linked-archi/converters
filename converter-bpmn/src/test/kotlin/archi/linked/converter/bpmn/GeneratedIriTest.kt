package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.util.Models
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An element with no `id` and nothing to sit in is named by a digest of the file and its place in it,
 * so the same file gives it the same IRI in every run (DD-41). It used to get a random UUID, so two
 * conversions of an unchanged file differed on every line that named it.
 */
class GeneratedIriTest {

    private val base = "https://example.org/la/"

    private fun file(name: String): File = File(kotlin.io.path.createTempDirectory("bpmn-gen").toFile(), name).apply {
        writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                              targetNamespace="https://example.org/la/no-ids">
              <bpmn:process id="Process_1" isExecutable="false">
                <bpmn:startEvent id="StartEvent_1" />
              </bpmn:process>
            </bpmn:definitions>
            """.trimIndent(),
        )
        deleteOnExit()
    }

    private fun convert(file: File) = BpmnXmlToRdfConverter(MetaModel.loadDefault()).convert(
        xmlPath = file.toPath(), baseIri = base, includeDi = false, emitOntologyImports = false,
    )

    private fun generated(model: org.eclipse.rdf4j.model.Model): Set<String> =
        model.subjects().filterIsInstance<IRI>().map { it.stringValue() }.filter { "_gen_" in it }.toSet()

    @Test
    fun `the same file gives an element without an id the same IRI in every run`() {
        val f = file("no-ids.bpmn")
        val first = convert(f)
        val second = convert(f)
        assertTrue(generated(first).isNotEmpty(), "the definitions element has no id, so it is generated")
        assertEquals(generated(first), generated(second))
        assertTrue(Models.isomorphic(first, second))
    }

    @Test
    fun `the name is a digest, not a UUID`() {
        val names = generated(convert(file("no-ids.bpmn")))
        assertTrue(names.all { Regex("_gen_[0-9a-f]{20}$").containsMatchIn(it) }, names.toString())
    }

    @Test
    fun `another file gives it another IRI`() {
        assertTrue(generated(convert(file("one.bpmn"))) != generated(convert(file("two.bpmn"))))
    }
}
