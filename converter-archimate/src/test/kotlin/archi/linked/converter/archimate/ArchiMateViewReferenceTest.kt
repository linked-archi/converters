package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import archi.linked.converter.core.ViewProfile
import org.eclipse.rdf4j.model.IRI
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
 * A view's reference to another view, which the exchange format writes as a `Label` node with a `<viewRef ref>`,
 * as core-vis 0.9 has it: an arch-vis:ViewReferenceNode, the appearance of the
 * view it opens as an ArchNode is an element's, and not a LabelNode. Its arch-vis:referencesView is that view, and it
 * is drawn where it was drawn: on the view, in an element's box, in a group. The view it opens is presented in the
 * view holding it, so it gets that view in its arch:inView, in the semantic graph. A note opens nothing, a viewRef
 * naming no view of the file leaves a note, and a viewRef on an element's box is not read.
 */
class ArchiMateViewReferenceTest {

    private val vf = SimpleValueFactory.getInstance()
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val CORE_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "view-reference-test"

    // The views it references come after the index view, so a reference resolves whatever the order.
    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-view-references">
          <name xml:lang="en">View references</name>
          <elements>
            <element identifier="e-a" xsi:type="ApplicationComponent"><name xml:lang="en">Payments</name></element>
            <element identifier="e-b" xsi:type="ApplicationComponent"><name xml:lang="en">Orders</name></element>
          </elements>
          <views>
            <diagrams>
              <view identifier="v-index" xsi:type="Diagram">
                <name xml:lang="en">Index</name>
                <node identifier="n-top" xsi:type="Label" x="10" y="10" w="120" h="55">
                  <label xml:lang="en">Payments in detail</label>
                  <style><fillColor r="220" g="235" b="235"/></style>
                  <viewRef ref="v-detail"/>
                </node>
                <node identifier="n-a" elementRef="e-a" xsi:type="Element" x="200" y="10" w="240" h="160">
                  <node identifier="n-in-element" xsi:type="Label" x="220" y="80" w="120" h="55">
                    <label xml:lang="en">Payments in detail</label>
                    <viewRef ref="v-detail"/>
                  </node>
                </node>
                <node identifier="n-group" xsi:type="Container" x="500" y="10" w="300" h="200">
                  <label xml:lang="en">More</label>
                  <node identifier="n-in-group" xsi:type="Label" x="520" y="60" w="120" h="55">
                    <label xml:lang="en">Overview</label>
                    <viewRef ref="v-overview"/>
                  </node>
                </node>
                <node identifier="n-note" xsi:type="Label" x="10" y="300" w="185" h="80">
                  <label xml:lang="en">Start here</label>
                </node>
                <node identifier="n-dangling" xsi:type="Label" x="10" y="400" w="120" h="55">
                  <label xml:lang="en">Retired</label>
                  <viewRef ref="v-gone"/>
                </node>
                <node identifier="n-self" xsi:type="Label" x="10" y="500" w="120" h="55">
                  <label xml:lang="en">Index</label>
                  <viewRef ref="v-index"/>
                </node>
                <node identifier="n-drill" elementRef="e-b" xsi:type="Element" x="200" y="300" w="120" h="55">
                  <viewRef ref="v-orders"/>
                </node>
              </view>
              <view identifier="v-detail" xsi:type="Diagram">
                <name xml:lang="en">Payments in detail</name>
                <node identifier="n-d" elementRef="e-a" xsi:type="Element" x="10" y="10" w="120" h="55"/>
              </view>
              <view identifier="v-overview" xsi:type="Diagram">
                <name xml:lang="en">Overview</name>
                <node identifier="n-o" elementRef="e-a" xsi:type="Element" x="10" y="10" w="120" h="55"/>
              </view>
              <view identifier="v-orders" xsi:type="Diagram">
                <name xml:lang="en">Orders in detail</name>
                <node identifier="n-b" elementRef="e-b" xsi:type="Element" x="10" y="10" w="120" h="55"/>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    private fun convert(skipVisualTriples: Boolean = false, emitCoreTriples: Boolean = true): Model {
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
            emitCoreTriples = emitCoreTriples,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun view(id: String) = vf.createIRI("${baseIri}model/$modelId/view/$id")
    private fun node(id: String, inView: String = "v-index") = vf.createIRI("${view(inView)}#node-$id")
    private fun vis(local: String) = vf.createIRI(VIS_NS, local)
    private val inView = vf.createIRI(CORE_NS, "inView")
    private val semanticGraph get() = vf.createIRI("${baseIri}model/$modelId/graph/semantic")
    private val viewsGraph get() = vf.createIRI("${baseIri}model/$modelId/graph/views")
    private fun objects(model: Model, s: Resource, p: IRI, vararg contexts: Resource) =
        model.filter(s, p, null, *contexts).objects().map { it.stringValue() }.toSet()

    /** The views presented in [holder], as arch:inView says in the semantic graph. */
    private fun viewsPresentedIn(model: Model, holder: String) =
        model.filter(null, inView, view(holder), semanticGraph).subjects()
            .map { it.stringValue() }
            .filter { it.startsWith(view("").stringValue()) && !it.contains('#') }
            .toSet()

    private val viewReference = setOf("${VIS_NS}ViewReferenceNode")

    @Test
    fun `the parser keeps the view a node opens, nested or not`() {
        val index = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)
            .views.single { it.id == "v-index" }
        assertEquals(
            mapOf(
                "n-top" to "v-detail", "n-a" to null, "n-in-element" to "v-detail", "n-group" to null,
                "n-in-group" to "v-overview", "n-note" to null, "n-dangling" to "v-gone", "n-self" to "v-index",
                "n-drill" to "v-orders",
            ),
            index.nodes.associate { it.id to it.viewRef },
        )
    }

    @Test
    fun `a Label that opens a view is a ViewReferenceNode, not a LabelNode, its text its prefLabel`() {
        val model = convert()
        for ((id, target) in listOf("n-top" to "v-detail", "n-in-element" to "v-detail", "n-in-group" to "v-overview")) {
            assertEquals(viewReference, objects(model, node(id), RDF.TYPE), id)
            assertEquals(setOf(view(target).stringValue()), objects(model, node(id), vis("referencesView"), viewsGraph), id)
            assertEquals(setOf(view("v-index").stringValue()), objects(model, node(id), vis("view")), id)
            assertTrue(objects(model, node(id), vis("archElement")).isEmpty(), id)
        }
        assertEquals(setOf("Payments in detail"), objects(model, node("n-top"), SKOS.PREF_LABEL))
        assertEquals(setOf("Overview"), objects(model, node("n-in-group"), SKOS.PREF_LABEL))
        // Its look is its own style's, as a note's is.
        val style = model.filter(node("n-top"), vis("style"), null).objects().single() as Resource
        assertEquals(setOf("#dcebeb"), objects(model, style, vis("fillColor")))
    }

    @Test
    fun `a view reference stays where it was drawn`() {
        val model = convert()
        assertTrue(objects(model, node("n-top"), vis("inNode")).isEmpty())
        assertEquals(setOf(node("n-a").stringValue()), objects(model, node("n-in-element"), vis("inNode")))
        assertEquals(setOf(node("n-group").stringValue()), objects(model, node("n-in-group"), vis("inNode")))
    }

    @Test
    fun `a note opens nothing, and a viewRef naming no view in the file leaves a note`() {
        val model = convert()
        for (id in listOf("n-note", "n-dangling")) {
            assertEquals(setOf("${VIS_NS}LabelNode"), objects(model, node(id), RDF.TYPE), id)
            assertTrue(objects(model, node(id), vis("referencesView")).isEmpty(), id)
        }
        assertEquals(setOf("Retired"), objects(model, node("n-dangling"), SKOS.PREF_LABEL))
        assertTrue(model.filter(null, null, view("v-gone")).isEmpty(), "nothing names a view the file does not have")
    }

    @Test
    fun `the view a reference opens is presented in the view holding it`() {
        val model = convert()
        // Each view referenced once, however many references open it; not the view referencing itself,
        // and not the view an element's box drills down to.
        assertEquals(setOf(view("v-detail").stringValue(), view("v-overview").stringValue()), viewsPresentedIn(model, "v-index"))
        assertTrue(model.filter(null, inView, null, viewsGraph).isEmpty(), "presence is stated in the semantic graph")
        // The reference to itself is still drawn, and still names the view it opens.
        assertEquals(viewReference, objects(model, node("n-self"), RDF.TYPE))
        assertEquals(setOf(view("v-index").stringValue()), objects(model, node("n-self"), vis("referencesView")))
    }

    @Test
    fun `a viewRef on an element's box is not read - the box stays an ArchNode and opens nothing`() {
        val model = convert()
        assertEquals(setOf("${VIS_NS}ArchNode"), objects(model, node("n-drill"), RDF.TYPE))
        assertTrue(objects(model, node("n-drill"), vis("referencesView")).isEmpty())
        assertTrue(model.filter(view("v-orders"), inView, null).isEmpty())
    }

    @Test
    fun `without visual triples, a reference keeps the view it opens`() {
        val model = convert(skipVisualTriples = true)
        assertEquals(viewReference, objects(model, node("n-in-element"), RDF.TYPE))
        assertEquals(setOf(view("v-detail").stringValue()), objects(model, node("n-in-element"), vis("referencesView")))
        assertEquals(setOf("Payments in detail"), objects(model, node("n-in-element"), SKOS.PREF_LABEL))
        assertTrue(model.filter(node("n-in-element"), vis("bounds-x"), null).isEmpty())
    }

    @Test
    fun `without core triples, no view is said to be presented in another`() {
        val model = convert(emitCoreTriples = false)
        assertTrue(viewsPresentedIn(model, "v-index").isEmpty())
        assertEquals(setOf(view("v-detail").stringValue()), objects(model, node("n-top"), vis("referencesView")))
    }

    @Test
    fun `no-views keeps which views an index view presents`() {
        val model = ViewProfile.NO_VIEWS.apply(convert(), CORE_NS, VIS_NS)
        assertEquals(setOf(view("v-detail").stringValue(), view("v-overview").stringValue()), viewsPresentedIn(model, "v-index"))
        assertTrue(model.filter(null, vis("referencesView"), null).isEmpty())
    }
}
