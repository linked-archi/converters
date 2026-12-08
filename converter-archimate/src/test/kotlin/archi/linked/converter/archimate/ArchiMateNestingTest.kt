package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * A node nested in another on an exchange view — a child `<node>` of its container — is emitted
 * with arch-vis:inNode naming the container, its bounds left in the view's coordinates; a
 * container that is not emitted passes its children to its own.
 */
class ArchiMateNestingTest {

    private val vf = SimpleValueFactory.getInstance()
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "nesting-test"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-nesting">
          <name xml:lang="en">Nesting</name>
          <elements>
            <element identifier="e-a" xsi:type="ApplicationComponent"><name xml:lang="en">A</name></element>
            <element identifier="e-b" xsi:type="ApplicationComponent"><name xml:lang="en">B</name></element>
            <element identifier="e-c" xsi:type="ApplicationComponent"><name xml:lang="en">C</name></element>
          </elements>
          <views>
            <diagrams>
              <view identifier="v-1" xsi:type="Diagram">
                <name xml:lang="en">Nested</name>
                <node identifier="n-group" xsi:type="Container" x="10" y="10" w="500" h="300">
                  <label xml:lang="en">Group</label>
                  <node identifier="n-a" elementRef="e-a" xsi:type="Element" x="40" y="60" w="300" h="200">
                    <node identifier="n-b" elementRef="e-b" xsi:type="Element" x="60" y="100" w="120" h="55"/>
                  </node>
                </node>
                <node identifier="n-c" elementRef="e-c" xsi:type="Element" x="600" y="60" w="120" h="55"/>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    private fun convert(skipNoElementRef: Boolean = false): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = "https://meta.linked.archi/core#",
            nsArchimate = "https://meta.linked.archi/archimate3/onto#",
            nsCoreVis = VIS_NS,
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            skipNoElementRef = skipNoElementRef,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun node(id: String) = vf.createIRI("${baseIri}model/$modelId/view/v-1#node-$id")
    private fun containerOf(model: Model, id: String) =
        model.filter(node(id), vf.createIRI(VIS_NS, "inNode"), null).objects().map { it.stringValue() }

    @Test
    fun `the parser keeps which node each nested node is in`() {
        val view = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true).views.single()
        assertEquals(
            mapOf("n-group" to null, "n-a" to "n-group", "n-b" to "n-a", "n-c" to null),
            view.nodes.associate { it.id to it.parentId },
        )
    }

    @Test
    fun `a nested node names its container, and keeps the view's coordinates`() {
        val model = convert()
        assertEquals(listOf(node("n-group").stringValue()), containerOf(model, "n-a"))
        assertEquals(listOf(node("n-a").stringValue()), containerOf(model, "n-b"))
        assertTrue(containerOf(model, "n-group").isEmpty())
        assertTrue(containerOf(model, "n-c").isEmpty())
        val x = model.filter(node("n-b"), vf.createIRI(VIS_NS, "bounds-x"), null).objects().single().stringValue()
        assertEquals(60.0, x.toDouble())
    }

    @Test
    fun `a container not emitted passes its children to its own`() {
        val model = convert(skipNoElementRef = true)
        assertTrue(containerOf(model, "n-a").isEmpty(), "the group is skipped, and n-a was in nothing else")
        assertEquals(listOf(node("n-a").stringValue()), containerOf(model, "n-b"))
    }
}
