package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.XSD
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * A node's or a connection's `<style>`, as core-vis 0.7 has it: colours CSS colour strings — the
 * exchange format's alpha, a percentage, as `#rrggbbaa` — the style's `lineWidth` and the font's
 * `style` as `arch-vis:lineWidth` and `arch-vis:fontStyle`, sizes `xsd:integer`.
 */
class ArchiMateStyleTest {

    private val vf = SimpleValueFactory.getInstance()
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "style-test"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-style">
          <name xml:lang="en">Styles</name>
          <elements>
            <element identifier="e-a" xsi:type="ApplicationComponent"><name xml:lang="en">A</name></element>
            <element identifier="e-b" xsi:type="ApplicationComponent"><name xml:lang="en">B</name></element>
          </elements>
          <relationships>
            <relationship identifier="r" xsi:type="Serving" source="e-a" target="e-b"/>
          </relationships>
          <views>
            <diagrams>
              <view identifier="v-1" xsi:type="Diagram">
                <name xml:lang="en">Styled</name>
                <node identifier="n-a" elementRef="e-a" xsi:type="Element" x="0" y="0" w="120" h="55">
                  <style lineWidth="2">
                    <fillColor r="255" g="214" b="224" a="50"/>
                    <lineColor r="122" g="0" b="25" a="100"/>
                    <font name="Georgia" size="9" style="italic bold"><color r="26" g="115" b="232"/></font>
                  </style>
                </node>
                <node identifier="n-b" elementRef="e-b" xsi:type="Element" x="300" y="0" w="120" h="55">
                  <style><fillColor r="181" g="201" b="255"/><font name="Segoe UI" size="9" style="plain"/></style>
                </node>
                <connection identifier="c" relationshipRef="r" xsi:type="Relationship" source="n-a" target="n-b">
                  <style lineWidth="3"><lineColor r="26" g="115" b="232"/></style>
                </connection>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    private fun convert(): Model {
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
            skipVisualTriples = false,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun vis(local: String) = vf.createIRI(VIS_NS, local)
    private fun styleOf(model: Model, path: String): Resource =
        model.filter(vf.createIRI("${baseIri}model/$modelId/view/v-1#$path"), vis("style"), null).objects().single() as Resource
    private fun value(model: Model, style: Resource, local: String): Literal? =
        model.filter(style, vis(local), null).objects().singleOrNull() as Literal?

    @Test
    fun `colours are CSS colours, the alpha a percentage written as #rrggbbaa`() {
        assertEquals("#ffd6e0", ExchangeParser.cssColour("255", "214", "224", null))
        assertEquals("#ffd6e080", ExchangeParser.cssColour("255", "214", "224", "50"))
        assertEquals("#ffd6e0", ExchangeParser.cssColour("255", "214", "224", "100"))
        assertNull(ExchangeParser.cssColour("256", "0", "0", null))
        val model = convert()
        val a = styleOf(model, "node-n-a")
        assertEquals("#ffd6e080", value(model, a, "fillColor")?.label)
        assertEquals("#7a0019", value(model, a, "lineColor")?.label)
        assertEquals("#1a73e8", value(model, a, "fontColor")?.label)
        assertEquals("#b5c9ff", value(model, styleOf(model, "node-n-b"), "fillColor")?.label)
    }

    @Test
    fun `line width and font style are written, sizes as xsd integers, plain as no style`() {
        val model = convert()
        val a = styleOf(model, "node-n-a")
        assertEquals("bold italic", value(model, a, "fontStyle")?.label)
        assertEquals("2" to XSD.INTEGER, value(model, a, "lineWidth")?.let { it.label to it.datatype })
        assertEquals("9" to XSD.INTEGER, value(model, a, "fontSize")?.let { it.label to it.datatype })
        assertNull(value(model, styleOf(model, "node-n-b"), "fontStyle"))
        assertNull(value(model, styleOf(model, "node-n-b"), "lineWidth"))
        val line = styleOf(model, "link-c")
        assertEquals("3", value(model, line, "lineWidth")?.label)
        assertEquals("#1a73e8", value(model, line, "lineColor")?.label)
    }
}
