package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every term a conversion writes is one `bpmn/onto`, `bpmn/di-core` or `bpmn/infra` declares, and
 * every relationship it publishes has the one source and one target core requires of it.
 *
 * Each case here once came out under a name no ontology declared, or as a relationship with an end
 * missing: `infra#id` on `definitions`, because its superclass reference went unresolved;
 * `IoSpecification`, the element's name rather than its class; `bpmn/di#planeElement`, minted in the
 * plane's package rather than the one declaring it; a relationship's `<source>` read as an element of
 * type `Source`; and a flow whose `sourceRef` named nothing, published with only a target.
 */
class RelationshipEndsTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val fixture = File(javaClass.classLoader.getResource("relationship-ends.bpmn")!!.toURI())
    private val metaModel = MetaModel.loadDefault()

    private val warnings = mutableListOf<String>()
    private val cmof: Model = BpmnXmlToRdfConverter(metaModel, warn = { warnings += it }).convert(
        xmlPath = fixture.toPath(), baseIri = base, includeDi = true, emitOntologyImports = false,
    )
    private val emitted: Model = LinkedArchiEmitter(metaModel).emit(
        cmof, ConversionOptions(inputFile = fixture, baseIri = base, modelId = "ends", includeDi = true),
    )

    private fun raw(id: String) = vf.createIRI("$base#$id")
    private fun bpmn(local: String) = vf.createIRI(MetaModel.BPMN_BASE, local)
    private fun di(local: String) = vf.createIRI(MetaModel.DI_BASE, local)
    private fun core(local: String) = vf.createIRI("https://meta.linked.archi/core#", local)
    private fun element(id: String) = vf.createIRI("${base}bpmn/ends/element/$id")
    private fun relationship(id: String) = vf.createIRI("${base}bpmn/ends/relationship/$id")

    private fun mentions(model: Model, iri: IRI) = model.contains(iri, null, null) || model.contains(null, null, iri)

    // ── Names ────────────────────────────────────────────────────────────────

    @Test
    fun `definitions is a BaseElement, so its id is bpmn id`() {
        assertTrue(cmof.contains(raw("Definitions_1"), bpmn("id"), vf.createLiteral("Definitions_1")))
        assertFalse(cmof.predicates().any { it.stringValue() == MetaModel.INFRA_BASE + "id" })
    }

    @Test
    fun `an element named for its property is typed with the property's class`() {
        assertTrue(cmof.contains(raw("IoSpec_1"), RDF.TYPE, bpmn("InputOutputSpecification")))
        assertTrue(cmof.contains(raw("Process_1"), bpmn("ioSpecification"), raw("IoSpec_1")))
    }

    @Test
    fun `xsi type names the class`() {
        assertTrue(cmof.contains(raw("Flow_1/conditionExpression"), RDF.TYPE, bpmn("FormalExpression")))
        assertFalse(cmof.predicates().any { it == bpmn("type") && cmof.contains(raw("Flow_1/conditionExpression"), it, null) })
    }

    @Test
    fun `DI ids and plane elements are in the package that declares them`() {
        assertTrue(cmof.contains(raw("BPMNPlane_1"), di("id"), vf.createLiteral("BPMNPlane_1")))
        assertTrue(cmof.contains(raw("BPMNPlane_1"), di("planeElement"), raw("Shape_Start")))
        assertFalse(cmof.predicates().any { it.namespace == MetaModel.BPMNDI_BASE && it.localName in setOf("id", "planeElement") })
    }

    // ── A relationship with one end each ─────────────────────────────────────

    @Test
    fun `a QName bound to the targetNamespace names this file`() {
        assertTrue(cmof.contains(raw("Rel_Resolved"), bpmn("sources"), raw("Process_1")))
        assertEquals(emptyList(), warnings.filter { it.contains("tns:") })
    }

    @Test
    fun `a relationship's source and target are references, not elements`() {
        assertFalse(cmof.objects().contains(bpmn("Source")))
        assertFalse(cmof.objects().contains(bpmn("Target")))
    }

    @Test
    fun `a BPMN relationship with one source and one target is published as a qualified relationship`() {
        val rel = relationship("Rel_Resolved")
        assertTrue(emitted.contains(rel, RDF.TYPE, core("QualifiedRelationship")))
        assertTrue(emitted.contains(rel, core("source"), element("Process_1")))
        assertTrue(emitted.contains(rel, core("target"), element("Process_2")))
    }

    // ── Relationships that cannot be published as one ────────────────────────

    @Test
    fun `a flow whose source is not in the file is dropped, with its condition and its edge`() {
        assertFalse(mentions(cmof, raw("Flow_Dangling")))
        assertFalse(mentions(cmof, raw("Flow_Dangling/conditionExpression")))
        assertFalse(mentions(cmof, raw("Edge_Dangling")))
        assertEquals(setOf(raw("Flow_1")), cmof.filter(raw("Task_1"), bpmn("incoming"), null).objects())

        val dropped = warnings.filter { it.startsWith("<Flow_Dangling> is a") }
        assertEquals(1, dropped.size, "warnings were: $warnings")
        assertTrue(dropped.single().contains("no sourceRef"), dropped.single())
    }

    @Test
    fun `a relationship with two targets is dropped and reported`() {
        assertFalse(mentions(cmof, raw("Rel_Fanout")))
        val dropped = warnings.filter { it.startsWith("<Rel_Fanout> is a") }
        assertEquals(1, dropped.size, "warnings were: $warnings")
        assertTrue(dropped.single().contains("2 targets"), dropped.single())
    }

    @Test
    fun `the complete flow is kept`() {
        assertTrue(emitted.contains(relationship("Flow_1"), core("source"), element("Start_1")))
        assertTrue(emitted.contains(relationship("Flow_1"), core("target"), element("Task_1")))
    }

    @Test
    fun `every published relationship has exactly one source and one target`() {
        val relationships: Set<Resource> = emitted.filter(null, RDF.TYPE, core("QualifiedRelationship")).subjects()
        assertTrue(relationships.isNotEmpty())
        for (rel in relationships) {
            assertEquals(1, emitted.filter(rel, core("source"), null).objects().size, "$rel sources")
            assertEquals(1, emitted.filter(rel, core("target"), null).objects().size, "$rel targets")
        }
    }
}
