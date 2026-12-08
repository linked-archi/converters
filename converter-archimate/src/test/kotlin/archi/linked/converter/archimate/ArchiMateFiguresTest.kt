package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * What an exchange view draws for the reader only, as core-vis documents it: a visual group (`Container`) is an
 * arch-vis:ContainerNode, a note (`Label`) an arch-vis:LabelNode, their `<label>` their skos:prefLabel;
 * a line from a note (a connection with no relationshipRef) a Link with no arch-vis:archRelationship.
 * None names a model concept or puts anything in the view's arch:inView.
 */
class ArchiMateFiguresTest {

    private val vf = SimpleValueFactory.getInstance()
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val CORE_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "figures-test"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-figures">
          <name xml:lang="en">Figures</name>
          <elements>
            <element identifier="e-a" xsi:type="ApplicationComponent"><name xml:lang="en">A</name></element>
          </elements>
          <views>
            <diagrams>
              <view identifier="v-1" xsi:type="Diagram">
                <name xml:lang="en">Drawn</name>
                <node identifier="n-group" xsi:type="Container" x="10" y="10" w="500" h="300">
                  <label xml:lang="en">Front end</label>
                  <node identifier="n-a" elementRef="e-a" xsi:type="Element" x="40" y="60" w="120" h="55"/>
                </node>
                <node identifier="n-note" xsi:type="Label" x="600" y="10" w="185" h="80">
                  <label xml:lang="en">Ask the CFO</label>
                  <style><fillColor r="255" g="247" b="179"/></style>
                </node>
                <connection identifier="c-line" xsi:type="Line" source="n-note" target="n-a"/>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    private fun convert(skipVisualTriples: Boolean = false): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = CORE_NS,
            nsArchimate = "https://meta.linked.archi/archimate3/onto#",
            nsCoreVis = VIS_NS,
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            skipVisualTriples = skipVisualTriples,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun node(id: String) = vf.createIRI("${baseIri}model/$modelId/view/v-1#node-$id")
    private fun connection(id: String) = vf.createIRI("${baseIri}model/$modelId/view/v-1#link-$id")
    private fun vis(local: String) = vf.createIRI(VIS_NS, local)
    private fun objects(model: Model, s: Resource, p: org.eclipse.rdf4j.model.IRI) =
        model.filter(s, p, null).objects().map { it.stringValue() }.toSet()

    @Test
    fun `the parser keeps each node's type and its label`() {
        val view = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true).views.single()
        assertEquals(
            mapOf("n-group" to ("Container" to "Front end"), "n-a" to ("Element" to null), "n-note" to ("Label" to "Ask the CFO")),
            view.nodes.associate { it.id to (it.type to it.label?.value) },
        )
    }

    @Test
    fun `a group is a ContainerNode and a note a LabelNode, their text their prefLabel`() {
        val model = convert()
        assertEquals(setOf("${VIS_NS}ContainerNode"), objects(model, node("n-group"), RDF.TYPE))
        assertEquals(setOf("${VIS_NS}LabelNode"), objects(model, node("n-note"), RDF.TYPE))
        assertEquals(setOf("${VIS_NS}ArchNode"), objects(model, node("n-a"), RDF.TYPE))
        val text = model.filter(node("n-note"), SKOS.PREF_LABEL, null).objects().single() as Literal
        assertEquals("Ask the CFO" to "en", text.label to text.language.orElse(null))
        assertEquals(setOf("Front end"), objects(model, node("n-group"), SKOS.PREF_LABEL))
        // The element's node takes its name from the element, not a label of its own.
        assertTrue(objects(model, node("n-a"), SKOS.PREF_LABEL).isEmpty())
        // What is drawn inside the group says so.
        assertEquals(setOf(node("n-group").stringValue()), objects(model, node("n-a"), vis("inNode")))
        // The note's colour is its style's, as a CSS colour: opaque, the file giving no alpha.
        val style = model.filter(node("n-note"), vis("style"), null).objects().single() as Resource
        assertEquals(setOf("#fff7b3"), objects(model, style, vis("fillColor")))
    }

    @Test
    fun `a line from the note is a Link with no relationship, and nothing drawn only enters the model`() {
        val model = convert()
        val line = connection("c-line")
        assertEquals(setOf("${VIS_NS}Link"), objects(model, line, RDF.TYPE))
        assertTrue(objects(model, line, vis("archRelationship")).isEmpty())
        assertEquals(setOf(node("n-note").stringValue()), objects(model, line, vis("source")))
        assertEquals(setOf(node("n-a").stringValue()), objects(model, line, vis("target")))
        for (figure in listOf(node("n-group"), node("n-note"))) {
            assertTrue(objects(model, figure, vis("archElement")).isEmpty())
        }
        // Only the element is presented in the view.
        val inView = model.filter(null, vf.createIRI(CORE_NS, "inView"), null).subjects().map { it.stringValue() }.toSet()
        assertEquals(objects(model, node("n-a"), vis("archElement")), inView)
    }

    @Test
    fun `without visual triples, a note keeps its text`() {
        val model = convert(skipVisualTriples = true)
        assertEquals(setOf("Ask the CFO"), objects(model, node("n-note"), SKOS.PREF_LABEL))
        assertTrue(model.filter(node("n-note"), vis("style"), null).isEmpty())
    }
}
