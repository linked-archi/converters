package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * A connection on an exchange view whose end is another connection — the relationship it draws has
 * a relationship as its target — is emitted with that end on the other connection's Link
 * (core-vis 0.6), not on a node that does not exist.
 */
class ArchiMateConnectionOnConnectionTest {

    private val vf = SimpleValueFactory.getInstance()
    private val AM_NS = "https://meta.linked.archi/archimate3/onto#"
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "conn-on-conn-test"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-conn-on-conn">
          <name xml:lang="en">Connection on connection</name>
          <elements>
            <element identifier="e-a" xsi:type="ApplicationComponent"><name xml:lang="en">A</name></element>
            <element identifier="e-b" xsi:type="ApplicationComponent"><name xml:lang="en">B</name></element>
            <element identifier="e-c" xsi:type="DataObject"><name xml:lang="en">C</name></element>
          </elements>
          <relationships>
            <relationship identifier="r-flow" source="e-a" target="e-b" xsi:type="Flow"/>
            <relationship identifier="r-assoc" source="e-c" target="r-flow" xsi:type="Association"/>
          </relationships>
          <views>
            <diagrams>
              <view identifier="v-1" xsi:type="Diagram">
                <name xml:lang="en">Flow and what it carries</name>
                <node identifier="n-a" elementRef="e-a" xsi:type="Element" x="40" y="40" w="120" h="55"/>
                <node identifier="n-b" elementRef="e-b" xsi:type="Element" x="400" y="40" w="120" h="55"/>
                <node identifier="n-c" elementRef="e-c" xsi:type="Element" x="220" y="200" w="120" h="55"/>
                <connection identifier="c-assoc" relationshipRef="r-assoc" xsi:type="Relationship" source="n-c" target="c-flow"/>
                <connection identifier="c-flow" relationshipRef="r-flow" xsi:type="Relationship" source="n-a" target="n-b"/>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    private fun convert(skipUnmapped: Boolean = false, mapping: TypeMapping = TypeMapping.EMPTY): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = "https://meta.linked.archi/core#",
            nsArchimate = AM_NS,
            nsCoreVis = VIS_NS,
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = skipUnmapped,
            validateRefs = true,
            typeMapping = mapping,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun connection(id: String) = vf.createIRI("${baseIri}model/$modelId/view/v-1#link-$id")
    private fun node(id: String) = vf.createIRI("${baseIri}model/$modelId/view/v-1#node-$id")
    private fun end(model: Model, id: String, which: String) =
        model.filter(connection(id), vf.createIRI(VIS_NS, which), null).objects().map { it.stringValue() }

    @Test
    fun `an end on a connection is that connection's Link`() {
        val model = convert()
        assertEquals(listOf(connection("c-flow").stringValue()), end(model, "c-assoc", "target"))
        assertTrue(model.contains(connection("c-flow"), RDF.TYPE, vf.createIRI(VIS_NS, "Link")))
        assertEquals(listOf(node("n-c").stringValue()), end(model, "c-assoc", "source"))
    }

    @Test
    fun `an end on a node is still the node`() {
        val model = convert()
        assertEquals(listOf(node("n-a").stringValue()), end(model, "c-flow", "source"))
        assertEquals(listOf(node("n-b").stringValue()), end(model, "c-flow", "target"))
    }

    @Test
    fun `with skipUnmapped, a connection on a connection is kept when that connection is`() {
        val mapping = TypeMapping(
            elements = mapOf("ApplicationComponent" to "${AM_NS}ApplicationComponent", "DataObject" to "${AM_NS}DataObject"),
            relationships = mapOf("Flow" to "${AM_NS}Flow", "Association" to "${AM_NS}Association"),
        )
        val model = convert(skipUnmapped = true, mapping = mapping)
        assertEquals(listOf(connection("c-flow").stringValue()), end(model, "c-assoc", "target"))
    }

    @Test
    fun `with skipUnmapped, a connection on a skipped connection is skipped too`() {
        // DataObject is mapped, ApplicationComponent is not: n-a and n-b are skipped, so c-flow
        // is, and c-assoc — whose target is c-flow — must not point at a Link that is not there.
        val mapping = TypeMapping(
            elements = mapOf("DataObject" to "${AM_NS}DataObject"),
            relationships = mapOf("Flow" to "${AM_NS}Flow", "Association" to "${AM_NS}Association"),
        )
        val model = convert(skipUnmapped = true, mapping = mapping)
        assertTrue(model.filter(connection("c-flow"), null, null).isEmpty())
        assertTrue(model.filter(connection("c-assoc"), null, null).isEmpty())
    }
}
