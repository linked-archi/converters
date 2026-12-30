package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * What a view of a file in ArchiMate 2.1's form (`archimate_v2p1.xsd`) draws besides its elements.
 *
 * A 2.1 node has no `xsi:type`: it says what it is by what it names and holds. One with an `elementref`
 * is that element's. Of the others, a visual group is marked one (`type="group"`, a plain attribute) or
 * holds nodes, and any other is a note. Read by its `xsi:type` alone, every such group and note reached
 * the graph as a plain `arch-vis:Node`, which no reader draws: a 2.1 diagram came out without its
 * groups and its notes, and without a word, a missing `xsi:type` being no error.
 *
 * Some tools write a node's fill colour straight in the node, a `<fillColor>` with no `<style>` around
 * it. The 2.1 schema has no place for one there, and it was passed by: such a file's elements were all
 * drawn in their type's own colour.
 */
class ArchiMate21ViewsTest {

    private val vf = SimpleValueFactory.getInstance()
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val CORE_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://example.org/la/"
    private val modelId = "views-2-1-test"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model">
          <name xml:lang="en">Acme lending</name>
          <elements>
            <element identifier="e-desk" xsi:type="BusinessActor"><label xml:lang="en">Front desk</label></element>
            <element identifier="e-app" xsi:type="ApplicationComponent"><label xml:lang="en">Lending app</label></element>
            <element identifier="e-db" xsi:type="DataObject"><label xml:lang="en">Loans</label></element>
          </elements>
          <views>
            <view identifier="v-1">
              <label xml:lang="en">Lending</label>
              <node identifier="n-marked" x="10" y="10" w="300" h="120" type="group">
                <label xml:lang="en">Front office</label>
                <node identifier="n-desk" elementref="e-desk" x="30" y="50" w="120" h="55">
                  <fillColor r="255" g="255" b="181"/>
                </node>
              </node>
              <node identifier="n-holding" x="10" y="160" w="300" h="200">
                <label xml:lang="en">Systems</label>
                <node identifier="n-app" elementref="e-app" x="30" y="200" w="260" h="140">
                  <fillColor r="181" g="255" b="255"/>
                  <style>
                    <lineColor r="92" g="92" b="92"/>
                  </style>
                  <node identifier="n-db" elementref="e-db" x="50" y="260" w="120" h="55">
                    <fillColor r="1" g="2" b="3"/>
                    <style>
                      <fillColor r="201" g="231" b="183" a="50"/>
                    </style>
                  </node>
                </node>
              </node>
              <node identifier="n-note" x="340" y="10" w="160" h="60">
                <label xml:lang="en">Only in season</label>
                <fillColor r="255" g="247" b="179"/>
                <fillColor r="0" g="0" b="0"/>
              </node>
              <node identifier="n-empty-group" x="340" y="100" w="160" h="60" type="group"/>
              <node identifier="n-other" x="340" y="200" w="160" h="60" type="legend"/>
              <connection identifier="c-note" source="n-note" target="n-desk"/>
            </view>
          </views>
        </model>
    """.trimIndent()

    private fun convert(document: String = xml): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(document.toByteArray()), includeViews = true)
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
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun node(id: String) = vf.createIRI("${baseIri}model/$modelId/view/v-1#node-$id")
    private fun vis(local: String) = vf.createIRI(VIS_NS, local)
    private fun objects(model: Model, s: Resource, p: org.eclipse.rdf4j.model.IRI) =
        model.filter(s, p, null).objects().map { it.stringValue() }.toSet()
    private fun kind(model: Model, id: String) = objects(model, node(id), RDF.TYPE).single().removePrefix(VIS_NS)
    private fun look(model: Model, id: String): Map<String, String> {
        val style = model.filter(node(id), vis("style"), null).objects().singleOrNull() as Resource? ?: return emptyMap()
        return model.filter(style, null, null)
            .filter { it.predicate != RDF.TYPE }
            .associate { it.predicate.stringValue().removePrefix(VIS_NS) to it.`object`.stringValue() }
    }

    @Test
    fun `the parser says what each node is, which the file says by what the node names and holds`() {
        val view = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true).views.single()
        assertEquals(
            mapOf(
                "n-marked" to "Container",
                "n-desk" to "Element",
                // No mark: it holds nodes, as only a group or an element's node does.
                "n-holding" to "Container",
                "n-app" to "Element",
                "n-db" to "Element",
                "n-note" to "Label",
                "n-empty-group" to "Container",
                // A plain type that is not the mark of a group stays what the file says.
                "n-other" to "legend",
            ),
            view.nodes.associate { it.id to it.type },
        )
    }

    @Test
    fun `a node that says what it is in its xsi type is that, whatever else it says`() {
        fun kindOf(said: String?, marked: String?, namesElement: Boolean = false, holdsNodes: Boolean = false) =
            ExchangeParser.nodeKind(said, marked, namesElement, holdsNodes)
        assertEquals("Label", kindOf("Label", "group", holdsNodes = true))
        assertEquals("Container", kindOf("Container", null, namesElement = true))
        // The mark is ArchiMate 2.1's, written exactly so.
        assertEquals("Group", kindOf(null, "Group"))
        assertEquals("Element", kindOf(null, "group", namesElement = true))
        assertEquals("Element", kindOf(null, null, namesElement = true, holdsNodes = true))
        assertEquals("Label", kindOf(null, null))
    }

    @Test
    fun `a group is a ContainerNode and a note a LabelNode, as a 3 x file's are`() {
        val model = convert()
        assertEquals("ContainerNode", kind(model, "n-marked"))
        assertEquals("ContainerNode", kind(model, "n-holding"))
        assertEquals("ContainerNode", kind(model, "n-empty-group"))
        assertEquals("LabelNode", kind(model, "n-note"))
        for (element in listOf("n-desk", "n-app", "n-db")) assertEquals("ArchNode", kind(model, element))
        // Nothing says what a node of another plain type is: a plain Node, as before.
        assertEquals("Node", kind(model, "n-other"))
        // Their label is their text, and what is in a group says so.
        assertEquals(setOf("Front office"), objects(model, node("n-marked"), SKOS.PREF_LABEL))
        assertEquals(setOf("Systems"), objects(model, node("n-holding"), SKOS.PREF_LABEL))
        assertEquals(setOf("Only in season"), objects(model, node("n-note"), SKOS.PREF_LABEL))
        assertEquals(setOf(node("n-marked").stringValue()), objects(model, node("n-desk"), vis("inNode")))
        assertEquals(setOf(node("n-holding").stringValue()), objects(model, node("n-app"), vis("inNode")))
        assertEquals(setOf(node("n-app").stringValue()), objects(model, node("n-db"), vis("inNode")))
        // Drawing only: none names a concept, and only the elements are presented in the view.
        for (figure in listOf("n-marked", "n-holding", "n-empty-group", "n-note", "n-other")) {
            assertTrue(objects(model, node(figure), vis("archElement")).isEmpty(), figure)
        }
        val inView = model.filter(null, vf.createIRI(CORE_NS, "inView"), null).subjects().map { it.stringValue() }.toSet()
        assertEquals(
            listOf("e-desk", "e-app", "e-db").map { "${baseIri}model/$modelId/element/$it" }.toSet(),
            inView,
        )
    }

    @Test
    fun `a fill colour written straight in a node is the node's fill`() {
        val model = convert()
        assertEquals(mapOf("fillColor" to "#ffffb5"), look(model, "n-desk"))
        // Beside a style that gives no fill, it joins what the style says.
        assertEquals(mapOf("fillColor" to "#b5ffff", "lineColor" to "#5c5c5c"), look(model, "n-app"))
        // A style's own fill is the node's: the format's place for one.
        assertEquals(mapOf("fillColor" to "#c9e7b780"), look(model, "n-db"))
        // The first, where a node has several.
        assertEquals(mapOf("fillColor" to "#fff7b3"), look(model, "n-note"))
        assertTrue(look(model, "n-marked").isEmpty())
    }

    @Test
    fun `a 3 x file's nodes are read as before`() {
        val threeX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
                   xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                   identifier="id-model">
              <name xml:lang="en">Acme lending</name>
              <elements>
                <element identifier="e-app" xsi:type="ApplicationComponent"><name xml:lang="en">Lending app</name></element>
              </elements>
              <views>
                <diagrams>
                  <view identifier="v-1" xsi:type="Diagram">
                    <name xml:lang="en">Lending</name>
                    <node identifier="n-group" xsi:type="Container" x="10" y="10" w="300" h="200">
                      <label xml:lang="en">Systems</label>
                      <node identifier="n-app" elementRef="e-app" xsi:type="Element" x="30" y="50" w="120" h="55"/>
                    </node>
                    <node identifier="n-note" xsi:type="Label" x="340" y="10" w="160" h="60">
                      <label xml:lang="en">Only in season</label>
                    </node>
                  </view>
                </diagrams>
              </views>
            </model>
        """.trimIndent()
        val view = ExchangeParser.parse(ByteArrayInputStream(threeX.toByteArray()), includeViews = true).views.single()
        assertEquals(
            mapOf("n-group" to "Container", "n-app" to "Element", "n-note" to "Label"),
            view.nodes.associate { it.id to it.type },
        )
        assertNull(view.nodes.single { it.id == "n-app" }.style)
        val model = convert(threeX)
        assertEquals("ContainerNode", kind(model, "n-group"))
        assertEquals("LabelNode", kind(model, "n-note"))
        assertEquals("ArchNode", kind(model, "n-app"))
    }
}
