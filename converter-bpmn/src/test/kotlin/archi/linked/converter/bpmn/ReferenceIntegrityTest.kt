package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What happens to a cross-reference the file gets wrong.
 *
 * The CMOF declares the type of every reference — `Lane::flowNodeRefs` is a `FlowNode` — and nothing
 * in the XML schema enforces it, so a file can name the wrong kind of thing, or nothing at all.
 * Neither was noticed: the wrong kind reached the graph and was reported far downstream by the shapes
 * as "not a FlowNode", and a reference to nothing reached it as `{base}#{id}` — an IRI in a namespace
 * the model does not own, because the emitter re-mints from a table of the document's subjects and a
 * target that is never a subject is not in it.
 */
class ReferenceIntegrityTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val fixture = File(javaClass.classLoader.getResource("lane-refs.bpmn")!!.toURI())

    private fun convert(warn: (String) -> Unit = {}): Model {
        val metaModel = MetaModel.loadDefault()
        return BpmnXmlToRdfConverter(metaModel, warn = warn).convert(
            xmlPath = fixture.toPath(),
            baseIri = base,
            includeDi = true,
            emitOntologyImports = false,
        )
    }

    private fun emitted(warn: (String) -> Unit = {}): Model {
        val metaModel = MetaModel.loadDefault()
        val cmof = BpmnXmlToRdfConverter(metaModel, warn = warn).convert(
            xmlPath = fixture.toPath(),
            baseIri = base,
            includeDi = true,
            emitOntologyImports = false,
        )
        return LinkedArchiEmitter(metaModel).emit(
            cmof,
            ConversionOptions(inputFile = fixture, baseIri = base, modelId = "review", includeDi = true),
        )
    }

    private val flowNodeRefs: IRI get() = vf.createIRI(MetaModel.BPMN_BASE, "flowNodeRefs")

    private fun warnings(): List<String> {
        val collected = mutableListOf<String>()
        convert { collected += it }
        return collected
    }

    // ── A reference to something that is not there ───────────────────────────

    @Test
    fun `a reference to an absent element is reported`() {
        val absent = warnings().filter { it.contains("Task_Absent") }
        assertEquals(1, absent.size, "warnings were: ${warnings()}")
        assertTrue(absent.single().contains("not in this file"), absent.single())
        assertTrue(absent.single().contains("dropped"), absent.single())
    }

    @Test
    fun `a reference to an absent element is dropped rather than published`() {
        val refs = convert().filter(null, flowNodeRefs, null).objects().map { it.stringValue() }
        assertFalse(
            refs.any { it.contains("Task_Absent") },
            "The dangling reference should be gone, found: $refs",
        )
        assertEquals(2, refs.size, "the two that resolve remain: $refs")
    }

    @Test
    fun `no IRI outside the model namespace reaches the output`() {
        // The specific shape of the leak: a fragment IRI on the base, which the emitter's re-minting
        // exists to prevent and which a target that is never a subject slipped past.
        val leaked = emitted().objects()
            .filterIsInstance<IRI>()
            .map { it.stringValue() }
            .filter { it.startsWith("$base#") }
        assertEquals(emptyList(), leaked)
    }

    // ── A reference to the wrong kind of thing ───────────────────────────────

    @Test
    fun `a lane member that cannot be in a lane is reported`() {
        val wrongKind = warnings().filter { it.contains("DataObjectReference_1") }
        assertEquals(1, wrongKind.size, "warnings were: ${warnings()}")
        val message = wrongKind.single()
        assertTrue(message.contains("flowNodeRefs"), message)
        assertTrue(message.contains("DataObjectReference"), message)
        assertTrue(message.contains("rather than a FlowNode"), message)
    }

    @Test
    fun `a lane member that cannot be in a lane is kept`() {
        // It resolves, and the author may have meant something by it. Reporting is enough; deleting
        // would lose a statement the file genuinely makes.
        val refs = convert().filter(null, flowNodeRefs, null).objects().map { it.stringValue() }
        assertTrue(refs.any { it.endsWith("#DataObjectReference_1") }, "$refs")
    }

    // ── A reference that is right ────────────────────────────────────────────

    @Test
    fun `a well-formed reference is kept and says nothing`() {
        val refs = convert().filter(null, flowNodeRefs, null).objects().map { it.stringValue() }
        assertTrue(refs.any { it.endsWith("#Task_1") }, "$refs")
        assertEquals(emptyList(), warnings().filter { it.contains("Task_1>") })
    }

    @Test
    fun `the inferred data-association endpoint is not reported as the file's mistake`() {
        val metaModel = MetaModel.loadDefault()

        // The premise, asserted rather than assumed: the endpoint the converter infers for a data
        // association points at the enclosing activity, and the CMOF declares that reference to be
        // an ItemAwareElement, which a UserTask is not. So if the inference were collected as a
        // reference the file stated, every data association in every file would warn.
        assertFalse(
            metaModel.isSubclassOf("UserTask", "ItemAwareElement"),
            "If this ever becomes true, the exclusion below is unnecessary",
        )
        assertEquals(
            "ItemAwareElement",
            metaModel.findProperty("bpmn", "DataOutputAssociation", "sourceRef")?.typeName,
        )

        val dataFixture = File(javaClass.classLoader.getResource("data-associations.bpmn")!!.toURI())
        val collected = mutableListOf<String>()
        BpmnXmlToRdfConverter(metaModel, warn = { collected += it }).convert(
            xmlPath = dataFixture.toPath(),
            baseIri = base,
            includeDi = true,
            emitOntologyImports = false,
        )
        assertEquals(emptyList(), collected, "the inference is ours, not the author's")
    }
}
