package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.BNode
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.TripleTerm
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.RDFFormat
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every node the converter writes has an IRI: the folder entries, a placement's style, a line's route
 * and the property pairs — each named under what it belongs to (`PartIri`).
 *
 * They were blank nodes, which a parser relabels on every read. A merge of two versions of a model could
 * not match a triple about one, so both copies were kept, and two conversions of one file differed on
 * every one of them — 9,640 lines of an ArchiSurance conversion, run twice.
 */
class ArchiMatePartIriTest {

    private val vf = SimpleValueFactory.getInstance()
    private val vis = "https://meta.linked.archi/core-vis#"
    private val schema = "https://schema.org/"
    private val base = "https://example.org/g/"
    private val model = "${base}model/parts"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-parts">
          <name xml:lang="en">Parts</name>
          <elements>
            <element identifier="e-a" xsi:type="ApplicationComponent">
              <name xml:lang="en">A</name>
              <properties>
                <property propertyDefinitionRef="pd-owner"><value xml:lang="en">Payments</value></property>
                <property propertyDefinitionRef="pd-tier"><value xml:lang="en">Gold</value></property>
              </properties>
            </element>
            <element identifier="e-b" xsi:type="ApplicationComponent"><name xml:lang="en">B</name></element>
          </elements>
          <relationships>
            <relationship identifier="r" xsi:type="Serving" source="e-a" target="e-b"/>
          </relationships>
          <organizations>
            <item>
              <label xml:lang="en">Application</label>
              <item><label xml:lang="en">Core</label><item identifierRef="e-b"/></item>
              <item identifierRef="e-a"/>
              <item identifierRef="e-a"/>
            </item>
          </organizations>
          <propertyDefinitions>
            <propertyDefinition identifier="pd-owner" type="string"><name xml:lang="en">owner</name></propertyDefinition>
            <propertyDefinition identifier="pd-tier" type="string"><name xml:lang="en">tier</name></propertyDefinition>
          </propertyDefinitions>
          <views>
            <diagrams>
              <view identifier="v-1" xsi:type="Diagram">
                <name xml:lang="en">Routed</name>
                <node identifier="n-a" elementRef="e-a" xsi:type="Element" x="0" y="0" w="120" h="55">
                  <style><fillColor r="255" g="214" b="224"/></style>
                </node>
                <node identifier="n-b" elementRef="e-b" xsi:type="Element" x="300" y="200" w="120" h="55"/>
                <connection identifier="c" relationshipRef="r" xsi:type="Relationship" source="n-a" target="n-b">
                  <style lineWidth="2"><lineColor r="26" g="115" b="232"/></style>
                  <bendpoint x="180" y="20"/>
                  <bendpoint x="180" y="220"/>
                  <bendpoint x="250" y="220"/>
                </connection>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    /** The same instant for every run, so only the converter could make two runs differ. */
    private val runTimestamp = OffsetDateTime.parse("2026-11-13T10:00:00Z")

    private fun config() = ConverterConfig(
        base = base,
        modelId = "parts",
        nsCore = "https://meta.linked.archi/core#",
        nsArchimate = "https://meta.linked.archi/archimate3/onto#",
        nsCoreVis = vis,
        includeViews = true,
        emitDirectRelationshipTriples = true,
        strictTypeMapping = false,
        skipUnmapped = false,
        validateRefs = true,
        skipVisualTriples = false,
        typeMapping = TypeMapping.EMPTY,
        runTimestamp = runTimestamp,
    )

    private fun parsed() = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)

    private fun convert(): Model = LinkedArchiEmitter.build(parsed(), config()).model

    private fun nquads(): String =
        ByteArrayOutputStream().also { LinkedArchiEmitter.write(parsed(), config(), it, RDFFormat.NQUADS) }.toString(Charsets.UTF_8)

    private fun iri(value: String) = vf.createIRI(value)
    private fun v(local: String) = vf.createIRI(vis, local)
    private fun s(local: String) = vf.createIRI(schema, local)

    private fun Value.hasBlank(): Boolean = when (this) {
        is BNode -> true
        is TripleTerm -> subject.hasBlank() || `object`.hasBlank()
        else -> false
    }

    @Test
    fun `nothing in the output is a blank node`() {
        val blanks = convert().filter { it.subject.hasBlank() || it.`object`.hasBlank() || it.context?.hasBlank() == true }
        assertTrue(blanks.isEmpty(), "statements with a blank node: ${blanks.take(5)}")
    }

    @Test
    fun `two conversions of one file write the same bytes`() {
        assertEquals(nquads(), nquads())
    }

    @Test
    fun `a placement's style is named after it`() {
        val graph = convert()
        for (placement in listOf("$model/view/v-1#node-n-a", "$model/view/v-1#link-c")) {
            assertEquals(setOf<Value>(iri("$placement-style")), graph.filter(iri(placement), v("style"), null).objects())
            assertTrue(graph.contains(iri("$placement-style"), RDF.TYPE, v("Style")))
        }
    }

    @Test
    fun `a route's cells and points are named after the connection and their position, in order`() {
        val graph = convert()
        val connection = "$model/view/v-1#link-c"
        assertEquals(setOf<Value>(iri("$connection-points-0")), graph.filter(iri(connection), v("points"), null).objects())
        val xs = mutableListOf<String>()
        var cell: Value = iri("$connection-points-0")
        var i = 0
        while (cell != RDF.NIL) {
            assertEquals(iri("$connection-points-$i"), cell, "cell $i")
            val point = graph.filter(cell as Resource, RDF.FIRST, null).objects().single()
            assertEquals(iri("$connection-point-$i"), point, "point $i")
            xs += graph.filter(point as Resource, v("point-x"), null).objects().single().stringValue()
            cell = graph.filter(cell, RDF.REST, null).objects().single()
            i++
        }
        // The three bendpoints between the line's two ends (LineEnds): out of n-a's right side level with the
        // first bend, into n-b's left side level with the last.
        assertEquals(listOf("120.0", "180.0", "180.0", "250.0", "300.0"), xs)
    }

    @Test
    fun `a folder entry is named after the member it lists, and a member named twice is listed once`() {
        val graph = convert()
        // Named in the language its label is in.
        val folder = graph.filter(null, s("name"), vf.createLiteral("Application", "en")).subjects().single() as IRI
        val entries = graph.filter(folder, s("itemListElement"), null).objects().map { it as IRI }
        assertTrue(entries.all { it.stringValue().startsWith("${folder.stringValue()}/item/") }, "entries: $entries")
        val listed = entries.associate { entry ->
            graph.filter(entry, s("item"), null).objects().single().stringValue() to
                graph.filter(entry, s("position"), null).objects().map { it.stringValue() }
        }
        // The subfolder, then e-a — once, at one position, though the organization names it twice.
        assertEquals(2, listed.size, "entries: $listed")
        assertEquals(listOf("2"), listed["$model/element/e-a"])
        assertTrue(listed.values.all { it.size == 1 }, "one position per entry: $listed")
    }

    @Test
    fun `a property pair is named under its element, by what it says`() {
        val graph = convert()
        val element = iri("$model/element/e-a")
        val pairs = graph.filter(element, s("additionalProperty"), null).objects().map { it as IRI }
        assertEquals(2, pairs.size, "pairs: $pairs")
        assertTrue(pairs.all { it.stringValue().startsWith("${element.stringValue()}/property/") }, "pairs: $pairs")
        val values = pairs.map { graph.filter(it, s("value"), null).objects().single().stringValue() }.toSet()
        assertEquals(setOf("Payments", "Gold"), values)
    }
}
