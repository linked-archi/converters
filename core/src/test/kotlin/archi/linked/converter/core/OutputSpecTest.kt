package archi.linked.converter.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Parsing of one `--output` value, `path[:FORMAT[:PROFILE]]`.
 *
 * The awkward case, and the reason the tail is validated rather than simply split on `:`, is that a
 * path may contain a colon of its own — a Windows drive letter, or a directory someone named with
 * one. Splitting unconditionally would quietly truncate those paths.
 */
class OutputSpecTest {

    // ── Format resolution: inline → --format → extension ──────────────────────

    @Test
    fun `format is inferred from the file extension`() {
        assertEquals(OutputFormat.TRIG, OutputSpec.parse("out/model.trig").format)
        assertEquals(OutputFormat.TURTLE, OutputSpec.parse("out/model.ttl").format)
        assertEquals(OutputFormat.JSONLD, OutputSpec.parse("out/model.jsonld").format)
        assertEquals(OutputFormat.NTRIPLES, OutputSpec.parse("out/model.nt").format)
        assertEquals(OutputFormat.NQUADS, OutputSpec.parse("out/model.nq").format)
    }

    @Test
    fun `N-Quads is reachable by name, by token and inline, like every other format`() {
        // `.nq` collides with no other extension, so all three resolution routes should land on it.
        assertEquals(OutputFormat.NQUADS, OutputFormat.fromString("NQUADS"))
        assertEquals(OutputFormat.NQUADS, OutputFormat.fromString("nquads"))
        assertEquals(OutputFormat.NQUADS, OutputFormat.fromToken("nq"))
        assertEquals(OutputFormat.NQUADS, OutputSpec.parse("out/model.dat:nq").format)
    }

    @Test
    fun `the formats that keep named graphs are the ones that can carry a quad`() {
        // Not decoration: where the semantic graph is partitioned by input, the graph is the answer to
        // "which input asserted this", so flattening loses the attribution rather than just the layout.
        assertEquals(
            setOf(OutputFormat.TRIG, OutputFormat.JSONLD, OutputFormat.NQUADS),
            OutputFormat.entries.filter { it.keepsNamedGraphs }.toSet(),
        )
        assertEquals(
            setOf(OutputFormat.TURTLE, OutputFormat.RDFXML, OutputFormat.NTRIPLES),
            OutputFormat.entries.filterNot { it.keepsNamedGraphs }.toSet(),
        )
    }

    @Test
    fun `an inline format token wins over the extension`() {
        val spec = OutputSpec.parse("out/model.txt:TURTLE")
        assertEquals(OutputFormat.TURTLE, spec.format)
        assertEquals("out/model.txt", spec.file.path)
    }

    @Test
    fun `an inline token wins over --format`() {
        val spec = OutputSpec.parse("out/model.ttl:TURTLE", fallbackFormat = OutputFormat.TRIG)
        assertEquals(OutputFormat.TURTLE, spec.format)
    }

    @Test
    fun `--format wins over the extension, keeping existing invocations working`() {
        // `--output x.ttl --format TRIG` has always meant TriG-in-a-.ttl-file. It still does.
        val spec = OutputSpec.parse("out/model.ttl", fallbackFormat = OutputFormat.TRIG)
        assertEquals(OutputFormat.TRIG, spec.format)
    }

    @Test
    fun `a format contradicting the extension is written but reported`() {
        val warnings = mutableListOf<String>()
        val spec = OutputSpec.parse("out/model.ttl:TRIG", warn = { warnings.add(it) })
        assertEquals(OutputFormat.TRIG, spec.format)
        assertEquals(1, warnings.size, "the mismatch should be reported once")
        assertTrue(warnings.single().contains("TRIG"), "the warning should name the format used")
    }

    @Test
    fun `an unresolvable format is refused with the shape spelled out`() {
        val e = assertFailsWith<IllegalArgumentException> { OutputSpec.parse("out/model.dat") }
        assertTrue(e.message!!.contains("TURTLE"), "the message should list the accepted formats")
    }

    @Test
    fun `a file extension is accepted where a format name is expected`() {
        // `--format ttl` used to be tolerated only by accident: it resolved to nothing, and the
        // caller then inferred from the filename, which happened to agree. Reading it properly makes
        // the stated intent authoritative rather than incidental.
        assertEquals(OutputFormat.TURTLE, OutputSpec.fromOptions(listOf("out/m.ttl"), "ttl").single().format)
        assertEquals(OutputFormat.TRIG, OutputSpec.fromOptions(listOf("out/m.dat"), "trig").single().format)
        assertEquals(OutputFormat.TURTLE, OutputSpec.parse("out/m.dat:ttl").format)
    }

    @Test
    fun `a genuinely unknown --format is still refused rather than ignored`() {
        // The important half: silently falling back to the extension would write a serialization the
        // command line did not ask for.
        val e = assertFailsWith<IllegalArgumentException> {
            OutputSpec.fromOptions(listOf("out/m.ttl"), "yaml")
        }
        assertTrue(e.message!!.contains("yaml"))
    }

    // ── Profiles ──────────────────────────────────────────────────────────────

    @Test
    fun `profile defaults to full`() {
        assertEquals(ViewProfile.FULL, OutputSpec.parse("out/model.trig").profile)
    }

    @Test
    fun `format and profile are both read`() {
        val spec = OutputSpec.parse("out/model-only.ttl:TURTLE:no-diagrams")
        assertEquals("out/model-only.ttl", spec.file.path)
        assertEquals(OutputFormat.TURTLE, spec.format)
        assertEquals(ViewProfile.NO_DIAGRAMS, spec.profile)
    }

    @Test
    fun `a profile can be given without a format, which then falls back as usual`() {
        val spec = OutputSpec.parse("out/model.ttl:no-geometry")
        assertEquals(OutputFormat.TURTLE, spec.format, "still inferred from the extension")
        assertEquals(ViewProfile.NO_GEOMETRY, spec.profile)
    }

    @Test
    fun `profile tokens tolerate case and underscores`() {
        assertEquals(ViewProfile.NO_DIAGRAMS, OutputSpec.parse("a.ttl:NO_DIAGRAMS").profile)
        assertEquals(ViewProfile.NO_GEOMETRY, OutputSpec.parse("a.ttl:No-Geometry").profile)
    }

    // ── Paths containing colons ───────────────────────────────────────────────

    @Test
    fun `a windows path keeps its drive letter`() {
        val spec = OutputSpec.parse("""C:\out\model.ttl""")
        assertEquals("""C:\out\model.ttl""", spec.file.path)
        assertEquals(OutputFormat.TURTLE, spec.format)
    }

    @Test
    fun `a windows path still accepts explicit tokens`() {
        val spec = OutputSpec.parse("""C:\out\model.txt:TURTLE:no-views""")
        assertEquals("""C:\out\model.txt""", spec.file.path)
        assertEquals(OutputFormat.TURTLE, spec.format)
        assertEquals(ViewProfile.NO_VIEWS, spec.profile)
    }

    @Test
    fun `a directory containing a colon is not mistaken for a token`() {
        val spec = OutputSpec.parse("out/rev:2/model.trig")
        assertEquals("out/rev:2/model.trig", spec.file.path)
        assertEquals(OutputFormat.TRIG, spec.format)
    }

    @Test
    fun `a value that is only tokens is refused`() {
        val e = assertFailsWith<IllegalArgumentException> { OutputSpec.parse(":TURTLE:no-views") }
        assertTrue(e.message!!.contains("path[:FORMAT[:PROFILE]]"))
    }

    @Test
    fun `an empty value is refused`() {
        assertFailsWith<IllegalArgumentException> { OutputSpec.parse("   ") }
    }

    // ── Several outputs at once ───────────────────────────────────────────────

    @Test
    fun `several specs parse independently`() {
        val specs = OutputSpec.parseAll(
            listOf("out/m.trig", "out/m.ttl", "out/m-only.ttl:TURTLE:no-diagrams")
        )
        assertEquals(listOf(OutputFormat.TRIG, OutputFormat.TURTLE, OutputFormat.TURTLE), specs.map { it.format })
        assertEquals(
            listOf(ViewProfile.FULL, ViewProfile.FULL, ViewProfile.NO_DIAGRAMS),
            specs.map { it.profile },
        )
    }

    @Test
    fun `the same path twice is refused rather than silently overwritten`() {
        // Otherwise which artifact survives depends on argument order, and the run publishes
        // whichever spec happened to come last.
        val e = assertFailsWith<IllegalArgumentException> {
            OutputSpec.parseAll(listOf("out/m.ttl", "out/m.ttl:TURTLE:no-diagrams"))
        }
        assertTrue(e.message!!.contains("out/m.ttl"))
    }
}
