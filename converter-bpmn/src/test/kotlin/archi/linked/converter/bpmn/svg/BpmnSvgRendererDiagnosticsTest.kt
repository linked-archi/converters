package archi.linked.converter.bpmn.svg

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/**
 * What a failed render tells the person who has to fix the file.
 *
 * `BaseRenderCommand` reports only `ex.message` on the `[WARN] Skipped …` line, so whatever the
 * renderer does not put in that message is invisible in practice.
 */
class BpmnSvgRendererDiagnosticsTest {

    private fun fixture(name: String) = File(javaClass.classLoader.getResource(name)!!.toURI())

    @Test
    fun `a parse failure names the prefix and the line, not just that SAX failed`(@TempDir dir: Path) {
        val output = File(dir.toFile(), "out.svg")

        val failure = assertThrows<IllegalArgumentException> {
            BpmnSvgRenderer().render(fixture("undeclared-qname.bpmn"), output)
        }

        val message = failure.message ?: ""
        // Camunda's own message is "SAXException while parsing input stream", which says nothing
        // about what is wrong. The detail lives in the cause chain.
        assertTrue(message.contains("tns"), "should name the undeclared prefix, was: $message")
        assertTrue(message.contains("Line="), "should locate it, was: $message")
    }

    @Test
    fun `a failed render leaves nothing that looks like a diagram behind`(@TempDir dir: Path) {
        val output = File(dir.toFile(), "out.svg")

        runCatching { BpmnSvgRenderer().render(fixture("undeclared-qname.bpmn"), output) }

        assertFalse(output.exists(), "a half-written SVG would look rendered to whatever reads the directory")
    }

    @Test
    fun `a file that parses still renders`(@TempDir dir: Path) {
        val output = File(dir.toFile(), "out.svg")

        BpmnSvgRenderer().render(fixture("minimal-process.bpmn"), output)

        assertTrue(output.exists(), "the happy path must be unaffected")
        assertTrue(output.readText().startsWith("<?xml"), "should be an SVG document")
    }
}
