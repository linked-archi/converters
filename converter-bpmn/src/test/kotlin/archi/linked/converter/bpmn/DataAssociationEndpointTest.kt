package archi.linked.converter.bpmn

import archi.linked.converter.core.ConversionVerifier
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The endpoint BPMN leaves to containment.
 *
 * A data association writes one end as a child element and lets the other be understood from where
 * it sits: a `dataOutputAssociation` nested in an activity names only its target, and the source
 * *is* the activity. Nothing in the metamodel says so, so the generic text-reference path resolved
 * the child and left the other end empty — and because `bpmn/onto` declares `DataAssociation` an
 * `arch:QualifiedRelationship`, that published a relationship with one endpoint missing, which
 * `core-shapes#QualifiedRelationshipShape` then reported.
 */
class DataAssociationEndpointTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val fixture =
        File(javaClass.classLoader.getResource("data-associations.bpmn")!!.toURI())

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
            modelId = "orders",
            includeDi = true,
        )
        return LinkedArchiEmitter(metaModel).emit(cmof, opts)
    }

    private fun Model.objectsOf(subject: String, predicate: IRI): List<String> =
        filter(vf.createIRI(subject), predicate, null).objects().map { it.stringValue() }

    private val archSource get() = vf.createIRI("https://meta.linked.archi/core#", "source")
    private val archTarget get() = vf.createIRI("https://meta.linked.archi/core#", "target")

    private fun rel(local: String) = "${base}bpmn/orders/relationship/$local"
    private fun elem(local: String) = "${base}bpmn/orders/element/$local"

    @Test
    fun `a dataOutputAssociation takes the enclosing activity as its source`() {
        val model = emitted()
        assertEquals(
            listOf(elem("UserTask_1")),
            model.objectsOf(rel("DataOutputAssociation_1"), archSource),
        )
        // The end it did write stays as written.
        assertEquals(
            listOf(elem("DataObjectReference_1")),
            model.objectsOf(rel("DataOutputAssociation_1"), archTarget),
        )
    }

    @Test
    fun `a dataInputAssociation takes the enclosing activity as its target`() {
        val model = emitted()
        assertEquals(
            listOf(elem("UserTask_1")),
            model.objectsOf(rel("DataInputAssociation_1"), archTarget),
        )
        assertEquals(
            listOf(elem("DataObjectReference_1")),
            model.objectsOf(rel("DataInputAssociation_1"), archSource),
        )
    }

    @Test
    fun `an explicit sourceRef is not replaced by the enclosing activity`() {
        // The spec permits sourceRef on a dataOutputAssociation, pointing at one of the activity's
        // DataOutputs — which is more precise than the activity. Only silence is filled, and the
        // endpoint stays single: overwriting or adding would give the relationship two sources and
        // break the shape in the other direction.
        val model = emitted()
        assertEquals(
            listOf(elem("DataOutput_1")),
            model.objectsOf(rel("DataOutputAssociation_2"), archSource),
        )
    }

    @Test
    fun `every relationship in the fixture has both endpoints`() {
        // The check that should have caught this originally. It existed and passed, because the only
        // BPMN fixture in the repo had no data associations in it.
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(
            emitted(),
            "https://meta.linked.archi/core#",
        )
        assertTrue(issues.isEmpty(), "Relationships missing endpoints: ${issues.joinToString("; ")}")
    }
}
