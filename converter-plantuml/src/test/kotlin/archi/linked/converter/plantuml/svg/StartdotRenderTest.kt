package archi.linked.converter.plantuml.svg

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/**
 * Checks that `render` writes no SVG for an `@startdot` diagram.
 *
 * Graphviz copies a `javascript:` link from such a diagram into the SVG, where a click runs the
 * script (GHSA-hrvf-g648-rf3m). PlantUML fixed this by no longer writing these diagrams as SVG.
 * The result is the same with and without a Graphviz install.
 */
class StartdotRenderTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `a startdot diagram with a script link gives no SVG`() {
        val input = File(tempDir.toFile(), "graph.puml")
        input.writeText("@startdot\ndigraph G {\n  a [URL=\"javascript:alert(1)\"];\n  a -> b;\n}\n@enddot\n")
        val output = File(tempDir.toFile(), "graph.svg")

        val failure = assertThrows(IllegalStateException::class.java) {
            PumlSvgRenderer().render(input, output)
        }

        assertEquals("PlantUML produced no output for graph.puml", failure.message)
        assertEquals("", output.readText(), "Expected no SVG content")
    }
}
