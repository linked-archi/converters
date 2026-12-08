package archi.linked.converter.core

import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What each serialization does with a statement's **named graph**.
 *
 * Asserted rather than assumed, because it is the property the graph layout depends on. A conversion
 * puts its facts in several named graphs, and where the semantic graph is partitioned by input the graph
 * *is* the record of which input asserted a fact. A format that flattens keeps every triple and loses
 * that, so "does this format carry the context" is a behavioural claim about published output, not a
 * detail of the writer.
 *
 * These go through [RdfIo], not `Rio` directly, so they also cover the writer being registered at all —
 * the shaded JARs resolve writers through service files, and a missing entry fails only at write time.
 */
class RdfIoFormatTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val graphA = vf.createIRI("${base}bpmn/demo/graph/semantic/group-models/a-bpmn")
    private val graphB = vf.createIRI("${base}bpmn/demo/graph/semantic/group-models/b-bpmn")
    private val element = vf.createIRI("${base}bpmn/demo/element/Task_1")
    private val type = vf.createIRI("https://meta.linked.archi/core#Element")

    /** Two graphs, so a format that flattens is distinguishable from one that merely reorders. */
    private fun model() = LinkedHashModel().apply {
        add(element, RDF.TYPE, type, graphA)
        add(vf.createIRI("${base}bpmn/demo/element/Task_2"), RDF.TYPE, type, graphB)
    }

    private fun roundTrip(format: OutputFormat, dir: File): Set<String> {
        val file = File(dir, "out.${format.fileExtensions.first()}")
        RdfIo.write(model(), file, format)
        assertTrue(file.length() > 0, "$format wrote nothing")
        val parsed = file.inputStream().use { Rio.parse(it, base, format.rdfFormat) }
        return parsed.contexts().filterNotNull().map { it.stringValue() }.toSet()
    }

    @Test
    fun `every format declared to keep named graphs actually round-trips them`(@TempDir dir: File) {
        for (format in OutputFormat.entries.filter { it.keepsNamedGraphs }) {
            assertEquals(
                setOf(graphA.stringValue(), graphB.stringValue()),
                roundTrip(format, dir),
                "$format claims to keep named graphs but did not round-trip them",
            )
        }
    }

    @Test
    fun `every format declared to flatten does flatten, so the claim is not merely optimistic`(
        @TempDir dir: File,
    ) {
        for (format in OutputFormat.entries.filterNot { it.keepsNamedGraphs }) {
            assertEquals(
                emptySet(),
                roundTrip(format, dir),
                "$format claims to flatten but preserved a context",
            )
        }
    }

    @Test
    fun `each named graph is one TriG block, however the emitter interleaved them`(@TempDir dir: File) {
        // An emitter writes a concept's facts to the semantic graph and its folder membership to the
        // model graph, concept by concept, so the statements arrive interleaved. TriG opens a new block
        // on every context change, so written in arrival order a 500-concept model produced ~500 blocks
        // per graph — each repeating the full graph IRI, and reading like thousands of graphs.
        val interleaved = LinkedHashModel().apply {
            for (i in 1..20) {
                add(vf.createIRI("${base}e$i"), RDF.TYPE, type, graphA)
                add(vf.createIRI("${base}e$i"), RDF.TYPE, type, graphB)
            }
        }
        val file = File(dir, "interleaved.trig")
        RdfIo.write(interleaved, file, OutputFormat.TRIG)

        val blocks = Regex("""^<[^>]*>\s*\{""", RegexOption.MULTILINE)
            .findAll(file.readText()).count()
        assertEquals(2, blocks, "expected one block per graph, got $blocks:\n${file.readText()}")

        // Grouping must not move a statement between graphs.
        val reparsed = file.inputStream().use { Rio.parse(it, base, OutputFormat.TRIG.rdfFormat) }
        assertEquals(20, reparsed.filter(null, null, null, graphA).size)
        assertEquals(20, reparsed.filter(null, null, null, graphB).size)
    }

    @Test
    fun `N-Quads keeps the graph its line-based twin drops`(@TempDir dir: File) {
        // The pairing that justifies N-Quads existing at all: same one-statement-per-line shape, same
        // absence of prefixes, and the graph term is the whole difference.
        assertEquals(2, roundTrip(OutputFormat.NQUADS, dir).size)
        assertEquals(0, roundTrip(OutputFormat.NTRIPLES, dir).size)

        // Both keep every statement — flattening loses the attribution, never the facts.
        val nq = File(dir, "out.nq").readLines().filter { it.isNotBlank() }
        val nt = File(dir, "out.nt").readLines().filter { it.isNotBlank() }
        assertEquals(nt.size, nq.size, "the two should differ by the graph term, not by statement count")
        assertTrue(
            nq.all { it.contains("/graph/semantic/") },
            "every N-Quads line should carry its graph: $nq",
        )
    }
}
