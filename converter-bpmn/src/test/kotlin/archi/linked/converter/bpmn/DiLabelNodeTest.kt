package archi.linked.converter.bpmn

import archi.linked.converter.core.ConversionVerifier
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The label of a shape or an edge, which the DI walk never reached.
 *
 * `BPMNShape-label` and `BPMNEdge-label` are composite properties of the shape and the edge, so a
 * `BPMNLabel` sits one level *below* the plane's `planeElement` list. The walk enumerated only that
 * list, so a label was never entered into the remap table at all, and three defects followed from the
 * one omission:
 *
 * - it kept its raw parse-time IRI, `{base}#Label_Start`, outside the model namespace entirely — the
 *   only IRIs the converter minted there;
 * - it had no `archvis:view`, which is what the converter's own self-check reported: 447 incomplete
 *   nodes across 20 diagrams, every one of them a label;
 * - it was typed `archvis:ArchNode`, which asserts that it depicts a model element. It depicts
 *   nothing; it is where its owner's text is drawn.
 *
 * It stayed invisible because the *shape's* node was correct, so any test that asserted on shapes
 * passed, and no fixture had a label until this one.
 */
class DiLabelNodeTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val fixture = File(javaClass.classLoader.getResource("di-labels.bpmn")!!.toURI())

    private fun emitted(): Model {
        val metaModel = MetaModel.loadDefault()
        val cmof = BpmnXmlToRdfConverter(metaModel).convert(
            xmlPath = fixture.toPath(),
            baseIri = base,
            includeDi = true,
            emitOntologyImports = false,
        )
        val opts = ConversionOptions(
            inputFile = fixture,
            baseIri = base,
            modelId = "labels",
            includeDi = true,
        )
        return LinkedArchiEmitter(metaModel).emit(cmof, opts)
    }

    private val vis = "https://meta.linked.archi/core-vis#"
    private val labelNode = vf.createIRI(vis, "LabelNode")
    private val archNode = vf.createIRI(vis, "ArchNode")
    private val archvisLabel = vf.createIRI(vis, "label")
    private val archvisView = vf.createIRI(vis, "view")
    private val boundsX = vf.createIRI(vis, "bounds-x")

    private val view = "${base}bpmn/labels/view/BPMNDiagram_1"
    // Shapes are named in their view (DD-41), and a label is a part of the shape or edge it belongs to.
    private fun node(local: String) = "$view#node-$local"
    private fun link(local: String) = "$view#link-$local"
    private val shapeLabel = "${node("Shape_Start")}-label"
    private val edgeLabel = "${link("Edge_Flow1")}-label"

    private fun Model.typesOf(subject: String): List<String> =
        filter(vf.createIRI(subject), RDF.TYPE, null).objects().map { it.stringValue() }

    private fun Model.objectsOf(subject: String, predicate: IRI): List<String> =
        filter(vf.createIRI(subject), predicate, null).objects().map { it.stringValue() }

    // ── Identity: the label is minted into the model namespace ────────────────

    @Test
    fun `a label node is minted into the model namespace, not left as a bare fragment`() {
        val model = emitted()
        val stray = model.subjects()
            .filterIsInstance<IRI>()
            .map { it.stringValue() }
            .filter { it.startsWith("$base#") }
        assertTrue(stray.isEmpty(), "IRIs minted outside the model namespace: $stray")
    }

    @Test
    fun `both a shape label and an edge label are parts of their owner, named under it`() {
        // Both carriers, because BPMNShape-label and BPMNEdge-label are separate properties in the
        // metamodel — a fix that walked only shapes would leave every edge label broken.
        val model = emitted()
        assertTrue(model.typesOf(shapeLabel).isNotEmpty(), "shape label absent")
        assertTrue(model.typesOf(edgeLabel).isNotEmpty(), "edge label absent")
    }

    // ── Typing ────────────────────────────────────────────────────────────────

    @Test
    fun `a label is a LabelNode and not an ArchNode`() {
        val model = emitted()
        for (label in listOf(shapeLabel, edgeLabel)) {
            val types = model.typesOf(label)
            assertTrue(labelNode.stringValue() in types, "$label types: $types")
            assertTrue(
                archNode.stringValue() !in types,
                "$label is still an ArchNode, which claims it depicts a model element: $types",
            )
        }
    }

    @Test
    fun `the notation-native type survives alongside the aligned one`() {
        // The alignment adds a reading, it does not replace the source's own.
        val model = emitted()
        assertTrue(
            "https://meta.linked.archi/bpmn/di#BPMNLabel" in model.typesOf(shapeLabel),
            model.typesOf(shapeLabel).toString(),
        )
    }

    @Test
    fun `the shape's own node is still an ArchNode`() {
        // The reason this defect hid for so long: the shape was always right, so asserting on shapes
        // proved nothing about labels. Kept as a regression guard on the retyping.
        val model = emitted()
        val types = model.typesOf(node("Shape_Start"))
        assertTrue(archNode.stringValue() in types, types.toString())
        assertTrue(labelNode.stringValue() !in types, types.toString())
    }

    // ── The reported symptom ──────────────────────────────────────────────────

    @Test
    fun `every label node carries the view it is drawn in`() {
        val model = emitted()
        for (label in listOf(shapeLabel, edgeLabel)) {
            assertEquals(listOf(view), model.objectsOf(label, archvisView), label)
        }
    }

    @Test
    fun `the conversion reports no structurally incomplete resources`() {
        // The observable form of the defect: this is the check that produced the 447 warnings.
        val model = emitted()
        val problems = mutableListOf<String>()
        ConversionVerifier.reportOwnContract(model, "di-labels.bpmn") { problems += it }
        assertTrue(problems.isEmpty(), problems.joinToString("; "))
    }

    // ── Whose label it is ─────────────────────────────────────────────────────

    @Test
    fun `a shape points at its label with archvis label`() {
        val model = emitted()
        assertEquals(
            listOf(shapeLabel),
            model.objectsOf(node("Shape_Start"), archvisLabel),
        )
    }

    @Test
    fun `an edge points at its label with archvis label too`() {
        // core-vis declares `archvis:label` on `arch-vis:DiagElement`, which a `Link` is as well as a
        // `Node`, so an edge's label is reached the way a shape's is.
        val model = emitted()
        assertEquals(listOf(edgeLabel), model.objectsOf(link("Edge_Flow1"), archvisLabel))
    }

    @Test
    fun `the notation-native link from owner to label survives for both`() {
        // What keeps the edge label reachable at all, and it now points at the minted IRI rather than
        // the out-of-namespace fragment it used to.
        val model = emitted()
        val bpmndiLabel = vf.createIRI("https://meta.linked.archi/bpmn/di#", "label")
        assertEquals(listOf(shapeLabel), model.objectsOf(node("Shape_Start"), bpmndiLabel))
        assertEquals(listOf(edgeLabel), model.objectsOf(link("Edge_Flow1"), bpmndiLabel))
    }

    // ── Geometry ──────────────────────────────────────────────────────────────

    @Test
    fun `a label keeps its own bounds, which are the point of emitting it`() {
        // A label node exists to say where the text sits, which is not derivable from the shape: this
        // one is below and wider than the 36x36 start event it belongs to. Dropping the node entirely
        // was the other candidate fix and would have lost this.
        val model = emitted()
        assertEquals(listOf("82.0"), model.objectsOf(shapeLabel, boundsX))
        assertEquals(listOf("150.0"), model.objectsOf(edgeLabel, boundsX))
    }
}
