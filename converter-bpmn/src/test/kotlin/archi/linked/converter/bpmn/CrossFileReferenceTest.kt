package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * References from one BPMN file into another (BPMN 2.0.2 §15.3.1–15.3.2).
 *
 * A reference typed `xsd:IDREF` — a sequence flow's `sourceRef` — "can only reference an element within
 * the same file", so one that names nothing here is a defect and is dropped. A reference typed `xsd:QName`
 * can name an element of a file this one imports, through the prefix of that file's namespace. That is a
 * link to another export, not a defect: it is kept, as `{namespace}#{id}`, for a join to connect — and a
 * run converting both files joins it itself.
 */
class CrossFileReferenceTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val fulfilment = "https://example.org/bpmn/order-fulfilment#"
    private val metaModel = MetaModel.loadDefault()

    private fun fixture(name: String) = File(javaClass.classLoader.getResource("cross-file/$name")!!.toURI())
    private fun core(local: String) = vf.createIRI("https://meta.linked.archi/core#", local)
    private fun bpmn(local: String) = vf.createIRI(MetaModel.BPMN_BASE, local)
    private fun element(model: String, id: String) = vf.createIRI("${base}bpmn/$model/element/$id")
    private fun relationship(model: String, id: String) = vf.createIRI("${base}bpmn/$model/relationship/$id")

    private class Converted(val emitted: Model, val warnings: List<String>, val file: CrossFileReferences.ConvertedFile)

    /** One file, the way `convert` does it: the CMOF layer, then the emitter. */
    private fun convert(name: String, modelId: String, emitter: LinkedArchiEmitter = LinkedArchiEmitter(metaModel)): Converted {
        val warnings = mutableListOf<String>()
        val file = fixture(name)
        val cmof = BpmnXmlToRdfConverter(metaModel, warn = { warnings += it })
            .convert(xmlPath = file.toPath(), baseIri = base, includeDi = true, emitOntologyImports = false)
        val emitted = emitter.emit(cmof, ConversionOptions(inputFile = file, baseIri = base, modelId = modelId, includeDi = true))
        return Converted(
            emitted, warnings,
            CrossFileReferences.ConvertedFile(name, CrossFileReferences.targetNamespaceOf(cmof), emitter.lastEmittedIds),
        )
    }

    // ── A file converted on its own ──────────────────────────────────────────

    @Test
    fun `a QName into an imported file is kept as that file's namespace and the id`() {
        val run = convert("customer-order.bpmn", "customer-order")
        assertTrue(
            run.emitted.contains(
                element("customer-order", "Participant_Shop"), bpmn("processRef"),
                vf.createIRI(fulfilment + "Process_Fulfilment"),
            ),
        )
        assertEquals(emptyList(), run.warnings, "a link to an imported file is not a defect")
    }

    @Test
    fun `a message flow into an imported file keeps both its ends`() {
        val flow = relationship("customer-order", "Flow_Order")
        val emitted = convert("customer-order.bpmn", "customer-order").emitted
        assertTrue(emitted.contains(flow, RDF.TYPE, core("QualifiedRelationship")))
        assertTrue(emitted.contains(flow, core("source"), element("customer-order", "Task_PlaceOrder")))
        assertTrue(emitted.contains(flow, core("target"), vf.createIRI(fulfilment + "Task_ReceiveOrder")))
    }

    @Test
    fun `nothing is said about the other file's elements beyond the link`() {
        // They are that file's to describe. A shape drawing one depicts it, and that is all.
        val emitted = convert("customer-order.bpmn", "customer-order").emitted
        val external = emitted.objects().filterIsInstance<IRI>().filter { it.stringValue().startsWith(fulfilment) }.toSet()
        assertEquals(
            setOf(vf.createIRI(fulfilment + "Process_Fulfilment"), vf.createIRI(fulfilment + "Task_ReceiveOrder")),
            external,
        )
        for (iri in external) {
            assertTrue(emitted.filter(iri, RDF.TYPE, null).isEmpty(), "<$iri> is not typed here")
            assertTrue(emitted.filter(iri, core("inView"), null).isEmpty(), "<$iri> is not placed in a view here")
        }
        assertTrue(
            emitted.contains(null, vf.createIRI("https://meta.linked.archi/core-vis#archElement"), vf.createIRI(fulfilment + "Task_ReceiveOrder")),
            "the shape drawing it still says what it depicts",
        )
    }

    // ── References that cannot reach another file ────────────────────────────

    @Test
    fun `an IDREF never names another file, even with an imported prefix`() {
        val run = convert("reference-mistakes.bpmn", "mistakes")
        assertFalse(run.emitted.contains(relationship("mistakes", "Flow_IdrefPrefixed"), null, null))
        val warned = run.warnings.filter { it.contains("'fulfil:Task_Ship'") }
        assertEquals(1, warned.size, "warnings were: ${run.warnings}")
        assertTrue(warned.single().contains("<bpmn:import>"), warned.single())
    }

    @Test
    fun `a prefix no import declares names nothing and is reported`() {
        val run = convert("reference-mistakes.bpmn", "mistakes")
        assertFalse(run.emitted.contains(relationship("mistakes", "Flow_Unimported"), null, null))
        assertEquals(1, run.warnings.count { it.contains("'other:Task_X'") }, "warnings were: ${run.warnings}")
        assertFalse(run.emitted.objects().any { it.stringValue().contains("not-imported") })
    }

    @Test
    fun `where a file imports its own namespace, an id it does not contain is the other file's`() {
        val run = convert("shared-namespace.bpmn", "shared")
        val flow = relationship("shared", "Flow_Out")
        assertTrue(run.emitted.contains(flow, core("source"), element("shared", "Task_Here")))
        assertTrue(run.emitted.contains(flow, core("target"), vf.createIRI("http://bpmn.io/schema/bpmn#Task_Elsewhere")))
        assertEquals(emptyList(), run.warnings)
    }

    // ── A run converting both files ──────────────────────────────────────────

    @Test
    fun `a run converting both files joins them`() {
        val emitter = LinkedArchiEmitter(metaModel)
        val files = listOf(
            convert("customer-order.bpmn", "customer-order", emitter),
            convert("order-fulfilment.bpmn", "order-fulfilment", emitter),
        )
        val merged = LinkedHashModel().apply { files.forEach { addAll(it.emitted) } }
        val warnings = mutableListOf<String>()

        val joined = CrossFileReferences.resolve(merged, files.map { it.file }, base) { warnings += it }

        assertEquals(2, joined)
        assertEquals(emptyList(), warnings)
        assertTrue(
            merged.contains(
                relationship("customer-order", "Flow_Order"), core("target"),
                element("order-fulfilment", "Task_ReceiveOrder"),
            ),
        )
        assertTrue(
            merged.contains(
                element("customer-order", "Participant_Shop"), bpmn("processRef"),
                element("order-fulfilment", "Process_Fulfilment"),
            ),
        )
        assertFalse(merged.objects().any { it.stringValue().startsWith(fulfilment) }, "no link is left unjoined")
    }

    @Test
    fun `a reference two files of the run could answer is left as written and reported`() {
        val target = vf.createIRI("http://bpmn.io/schema/bpmn#Task_Elsewhere")
        val merged = LinkedHashModel().apply { addAll(convert("shared-namespace.bpmn", "shared").emitted) }
        val files = listOf("a.bpmn", "b.bpmn").map { name ->
            CrossFileReferences.ConvertedFile(
                name, "http://bpmn.io/schema/bpmn", mapOf("Task_Elsewhere" to element(name.substringBefore('.'), "Task_Elsewhere")),
            )
        }
        val warnings = mutableListOf<String>()

        assertEquals(0, CrossFileReferences.resolve(merged, files, base) { warnings += it })
        assertTrue(merged.contains(relationship("shared", "Flow_Out"), core("target"), target))
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("a.bpmn, b.bpmn"), warnings.single())
    }

    // ── The IRI a reference into another file is kept as ────────────────────

    @Test
    fun `the namespace and the id make the IRI`() {
        fun iri(ns: String, id: String) = BpmnXmlToRdfConverter.importedElementIri(ns, id, base)?.stringValue()
        assertEquals("https://example.org/bpmn/order-fulfilment#Task_Ship", iri("https://example.org/bpmn/order-fulfilment", "Task_Ship"))
        assertEquals("https://example.org/bpmn/orders/Task_Ship", iri("https://example.org/bpmn/orders/", "Task_Ship"))
        assertEquals("urn:example:orders#Task_Ship", iri("urn:example:orders", "Task_Ship"))
        // The specification's own example (§15.3.1) uses namespaces that are not IRIs.
        assertEquals("https://example.org/la/sample1.semantic1#process1", iri("sample1.semantic1", "process1"))
    }
}
