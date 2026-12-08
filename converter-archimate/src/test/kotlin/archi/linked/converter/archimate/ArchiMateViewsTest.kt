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
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime

/**
 * Tests that archvis: view output contains all information needed for rendering:
 * - ArchNode with bounds (x, y, w, h)
 * - ArchNode linked to its element via archvis:archElement
 * - ArchNode linked to its view via archvis:view
 * - Link (connection) with source/target node references
 * - Link linked to its relationship via archvis:archRelationship
 * - Style information (fillColor, lineColor, font)
 * - Bendpoints on connections
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ArchiMateViewsTest {

    private val vf = SimpleValueFactory.getInstance()
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val AM_NS = "https://meta.linked.archi/archimate3/onto#"
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "views-test"

    private lateinit var model: Model
    private lateinit var output: String

    @BeforeAll
    fun convert() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-with-views.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(sampleFile.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = true)
        }

        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = ARCH_NS,
            nsArchimate = AM_NS,
            nsCoreVis = VIS_NS,
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now()
        )

        val baos = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchangeModel, config, baos, RDFFormat.TRIG)
        output = baos.toString(Charsets.UTF_8)

        // Parse back for structured assertions
        model = Rio.parse(ByteArrayInputStream(baos.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    // ─── Parser ──────────────────────────────────────────────────────

    @Test
    fun `parser extracts views`() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-with-views.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(sampleFile.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = true)
        }
        assertEquals(1, exchangeModel.views.size)
        assertEquals("id-view-1", exchangeModel.views[0].id)
        assertEquals("Application Overview", exchangeModel.views[0].name?.value)
    }

    @Test
    fun `parser extracts view nodes with bounds`() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-with-views.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(sampleFile.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = true)
        }
        val view = exchangeModel.views[0]
        assertEquals(3, view.nodes.size)

        val node1 = view.nodes.first { it.id == "id-node-1" }
        assertEquals("id-elem-1", node1.elementRef)
        assertEquals(100, node1.x)
        assertEquals(50, node1.y)
        assertEquals(180, node1.w)
        assertEquals(60, node1.h)
    }

    @Test
    fun `parser extracts view node styles`() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-with-views.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(sampleFile.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = true)
        }
        val view = exchangeModel.views[0]
        val styledNode = view.nodes.first { it.id == "id-node-2" }
        assertNotNull(styledNode.style)
        assertNotNull(styledNode.style!!.fillColor)
        assertNotNull(styledNode.style!!.lineColor)
        assertNotNull(styledNode.style!!.fontName)
        assertEquals(12, styledNode.style!!.fontSize)
    }

    @Test
    fun `parser extracts connections with source and target`() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-with-views.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(sampleFile.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = true)
        }
        val view = exchangeModel.views[0]
        assertEquals(2, view.connections.size)

        val conn1 = view.connections.first { it.id == "id-conn-1" }
        assertEquals("id-rel-1", conn1.relationshipRef)
        assertEquals("id-node-2", conn1.sourceNodeRef)
        assertEquals("id-node-1", conn1.targetNodeRef)
    }

    @Test
    fun `parser extracts connection bendpoints`() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-with-views.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(sampleFile.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = true)
        }
        val view = exchangeModel.views[0]
        val conn1 = view.connections.first { it.id == "id-conn-1" }
        assertEquals(1, conn1.bendpoints.size)
        assertEquals(190 to 130, conn1.bendpoints[0])
    }

    // ─── Emitter: View structure ─────────────────────────────────────

    @Test
    fun `emitter creates View resource`() {
        assertTrue(output.contains("arch:View"), "Should emit arch:View type for diagrams")
        assertTrue(output.contains("\"Application Overview\""), "Should emit view label")
    }

    @Test
    fun `emitter creates ArchNode for each view node`() {
        val archNodeType = vf.createIRI(VIS_NS, "ArchNode")
        val archNodes = model.filter(null, RDF.TYPE, archNodeType)
        assertEquals(3, archNodes.count(), "Should emit 3 ArchNode instances")
    }

    // ─── Emitter: ArchNode rendering completeness ────────────────────

    @Test
    fun `ArchNode has bounds-x bounds-y bounds-w bounds-h`() {
        val boundsX = vf.createIRI(VIS_NS, "bounds-x")
        val boundsY = vf.createIRI(VIS_NS, "bounds-y")
        val boundsW = vf.createIRI(VIS_NS, "bounds-w")
        val boundsH = vf.createIRI(VIS_NS, "bounds-h")

        val node1 = vf.createIRI("${baseIri}model/$modelId/view/id-view-1#node-id-node-1")
        val xStatements = model.filter(node1, boundsX, null)
        val yStatements = model.filter(node1, boundsY, null)
        val wStatements = model.filter(node1, boundsW, null)
        val hStatements = model.filter(node1, boundsH, null)

        assertFalse(xStatements.isEmpty(), "ArchNode should have bounds-x")
        assertFalse(yStatements.isEmpty(), "ArchNode should have bounds-y")
        assertFalse(wStatements.isEmpty(), "ArchNode should have bounds-w")
        assertFalse(hStatements.isEmpty(), "ArchNode should have bounds-h")

        assertEquals("100.0", xStatements.first().`object`.stringValue())
        assertEquals("50.0", yStatements.first().`object`.stringValue())
        assertEquals("180.0", wStatements.first().`object`.stringValue())
        assertEquals("60.0", hStatements.first().`object`.stringValue())
    }

    @Test
    fun `ArchNode links to its element via archElement`() {
        val archElement = vf.createIRI(VIS_NS, "archElement")
        val node1 = vf.createIRI("${baseIri}model/$modelId/view/id-view-1#node-id-node-1")
        val elemRef = model.filter(node1, archElement, null)

        assertFalse(elemRef.isEmpty(), "ArchNode should link to its element")
        val targetIri = elemRef.first().`object`.stringValue()
        assertTrue(targetIri.contains("id-elem-1"), "archElement should point to the correct element")
    }

    @Test
    fun `ArchNode links to its view`() {
        val viewPred = vf.createIRI(VIS_NS, "view")
        val node1 = vf.createIRI("${baseIri}model/$modelId/view/id-view-1#node-id-node-1")
        val viewRef = model.filter(node1, viewPred, null)

        assertFalse(viewRef.isEmpty(), "ArchNode should link to its view")
        assertTrue(viewRef.first().`object`.stringValue().contains("id-view-1"))
    }

    @Test
    fun `ArchNode has style with fillColor and font`() {
        val stylePred = vf.createIRI(VIS_NS, "style")
        val node2 = vf.createIRI("${baseIri}model/$modelId/view/id-view-1#node-id-node-2")
        val styleStatements = model.filter(node2, stylePred, null)

        assertFalse(styleStatements.isEmpty(), "Styled ArchNode should have arch-vis:style")

        // Check style properties exist
        assertTrue(output.contains("fillColor"), "Style should have fillColor")
        assertTrue(output.contains("lineColor"), "Style should have lineColor")
        assertTrue(output.contains("fontName"), "Style should have fontName")
        assertTrue(output.contains("fontSize"), "Style should have fontSize")
    }

    // ─── Emitter: Link (connection) rendering completeness ───────────

    @Test
    fun `emitter creates Link for each connection`() {
        val linkType = vf.createIRI(VIS_NS, "Link")
        val links = model.filter(null, RDF.TYPE, linkType)
        assertEquals(2, links.count(), "Should emit 2 Link instances")
    }

    @Test
    fun `Link has source and target node references`() {
        val sourcePred = vf.createIRI(VIS_NS, "source")
        val targetPred = vf.createIRI(VIS_NS, "target")
        val conn1 = vf.createIRI("${baseIri}model/$modelId/view/id-view-1#link-id-conn-1")

        val srcStatements = model.filter(conn1, sourcePred, null)
        val tgtStatements = model.filter(conn1, targetPred, null)

        assertFalse(srcStatements.isEmpty(), "Link should have source node reference")
        assertFalse(tgtStatements.isEmpty(), "Link should have target node reference")

        assertTrue(srcStatements.first().`object`.stringValue().contains("id-node-2"))
        assertTrue(tgtStatements.first().`object`.stringValue().contains("id-node-1"))
    }

    @Test
    fun `Link links to its relationship via archRelationship`() {
        val archRel = vf.createIRI(VIS_NS, "archRelationship")
        val conn1 = vf.createIRI("${baseIri}model/$modelId/view/id-view-1#link-id-conn-1")
        val relRef = model.filter(conn1, archRel, null)

        assertFalse(relRef.isEmpty(), "Link should reference its relationship")
        assertTrue(relRef.first().`object`.stringValue().contains("id-rel-1"))
    }

    @Test
    fun `Link has bendpoints`() {
        val pointsPred = vf.createIRI(VIS_NS, "points")
        val conn1 = vf.createIRI("${baseIri}model/$modelId/view/id-view-1#link-id-conn-1")
        val pointsStatements = model.filter(conn1, pointsPred, null)

        assertFalse(pointsStatements.isEmpty(), "Connection with bendpoints should have arch-vis:points")

        // Verify Point type and coordinates exist in output
        assertTrue(output.contains("arch-vis:Point"), "Should emit Point type")
        assertTrue(output.contains("point-x"), "Should emit point-x coordinate")
        assertTrue(output.contains("point-y"), "Should emit point-y coordinate")
    }

    // ─── Emitter: Views graph ────────────────────────────────────────

    @Test
    fun `views are emitted in the views named graph`() {
        assertTrue(output.contains("graph/views"), "View data should be in the views named graph")
    }

    @Test
    fun `view nodes are not in semantic graph`() {
        // ArchNode should only appear in the views graph, not semantic
        val lines = output.lines()
        val semanticBlock = extractGraphBlock(lines, "graph/semantic")
        assertFalse(semanticBlock.contains("ArchNode"), "ArchNode should not be in semantic graph")
    }

    // ─── Emitter: the semantic/views boundary ────────────────────────
    //
    // The two tests above pin down where *geometry* goes. These pin down where the view
    // *resource* goes, which is the other half of the boundary and the half that was wrong: this
    // converter used to emit the whole view — its type, name, viewpoint and folder — into the
    // views graph, while PlantUML, Structurizr and LeanIX all emitted it into the semantic graph.

    private val semanticGraph get() = vf.createIRI("${baseIri}model/$modelId/graph/semantic")
    private val viewsGraph get() = vf.createIRI("${baseIri}model/$modelId/graph/views")
    private val view1 get() = vf.createIRI("${baseIri}model/$modelId/view/id-view-1")

    @Test
    fun `the view resource is typed in the semantic graph`() {
        val archView = vf.createIRI(ARCH_NS, "View")
        assertTrue(
            model.contains(view1, RDF.TYPE, archView, semanticGraph),
            "arch:View should be asserted in the semantic graph: a diagram is a model concept, " +
                "so a query for the model's views scoped to the semantic graph must find it"
        )
        assertFalse(
            model.contains(view1, RDF.TYPE, archView, viewsGraph),
            "arch:View should not also be in the views graph — one type in two graphs means a " +
                "consumer that drops geometry loses the diagram, and one that keeps both counts it twice"
        )
    }

    @Test
    fun `the view resource carries no statements in the views graph`() {
        val strays = model.filter(view1, null, null, viewsGraph)
        assertTrue(
            strays.isEmpty(),
            "The views graph should hold only geometry, never facts about the view itself. Found: " +
                strays.joinToString(", ") { "${it.predicate.localName}=${it.`object`}" }
        )
    }

    @Test
    fun `view containment is asserted in the semantic graph`() {
        // `dct:isPartOf` places the view in the model, and in its folder when the export has an
        // organisation tree. Both are structural facts belonging with the folder tree, which lives
        // in the semantic graph; the reciprocal `schema:itemListElement` is emitted there too, so
        // routing this side to the views graph left neither graph holding a whole containment.
        // (This fixture declares no <organizations>, so only the model link is present here. The
        // folder half is covered by BpmnViewGraphBoundaryTest, where standard folders always exist.)
        val isPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
        val modelRef = vf.createIRI("${baseIri}model/$modelId/model")

        assertTrue(
            model.contains(view1, isPartOf, modelRef, semanticGraph),
            "The view should be declared part of the model from the semantic graph"
        )
        assertTrue(
            model.filter(view1, isPartOf, null, viewsGraph).isEmpty(),
            "No containment for the view should be asserted from the views graph"
        )
    }

    private fun extractGraphBlock(lines: List<String>, graphFragment: String): String {
        val sb = StringBuilder()
        var inBlock = false
        var braceCount = 0
        for (line in lines) {
            if (line.contains(graphFragment) && line.contains("{")) {
                inBlock = true
                braceCount = 1
                continue
            }
            if (inBlock) {
                if (line.contains("{")) braceCount++
                if (line.contains("}")) braceCount--
                if (braceCount <= 0) break
                sb.appendLine(line)
            }
        }
        return sb.toString()
    }
}
