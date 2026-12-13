package archi.linked.converter.structurizr

import archi.linked.converter.core.ConversionVerifier
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StructurizrConverterTest {

    private val vf = SimpleValueFactory.getInstance()
    private val C4_NS = "https://meta.linked.archi/c4/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "payment"

    private lateinit var model: org.eclipse.rdf4j.model.Model

    @BeforeAll
    fun convert() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-workspace.json")!!.toURI())
        val parser = StructurizrParser()
        val emitter = LinkedArchiEmitter()
        val parsed = parser.parse(sampleFile, modelId)
        val opts = ConversionOptions(inputFile = sampleFile, baseIri = baseIri, modelId = modelId)
        model = emitter.emit(parsed, opts)
    }

    @Test
    fun `parser extracts people, systems, containers, components`() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-workspace.json")!!.toURI())
        val parsed = StructurizrParser().parse(sampleFile, modelId)

        assertEquals(2, parsed.elements.count { it.type == C4ElementType.PERSON })
        assertEquals(1, parsed.elements.count { it.type == C4ElementType.SOFTWARE_SYSTEM })
        assertEquals(3, parsed.elements.count { it.type == C4ElementType.CONTAINER })
        assertEquals(2, parsed.elements.count { it.type == C4ElementType.COMPONENT })
        assertTrue(parsed.relationships.isNotEmpty())
        assertEquals(2, parsed.views.size)
    }

    @Test
    fun `emits c4 Person type`() {
        val personIri = vf.createIRI("${baseIri}c4/$modelId/element/1")
        val c4Person = vf.createIRI(C4_NS, "Person")
        assertTrue(model.contains(personIri, RDF.TYPE, c4Person), "Merchant should be c4:Person")
    }

    @Test
    fun `emits c4 SoftwareSystem type`() {
        val systemIri = vf.createIRI("${baseIri}c4/$modelId/element/2")
        val c4System = vf.createIRI(C4_NS, "SoftwareSystem")
        assertTrue(model.contains(systemIri, RDF.TYPE, c4System), "Payment Gateway should be c4:SoftwareSystem")
    }

    @Test
    fun `emits c4 Container type`() {
        val containerIri = vf.createIRI("${baseIri}c4/$modelId/element/3")
        val c4Container = vf.createIRI(C4_NS, "Container")
        assertTrue(model.contains(containerIri, RDF.TYPE, c4Container), "API Service should be c4:Container")
    }

    @Test
    fun `emits c4 Component type`() {
        val compIri = vf.createIRI("${baseIri}c4/$modelId/element/7")
        val c4Component = vf.createIRI(C4_NS, "Component")
        assertTrue(model.contains(compIri, RDF.TYPE, c4Component), "Authorisation Controller should be c4:Component")
    }

    @Test
    fun `emits arch Element dual-typing`() {
        val personIri = vf.createIRI("${baseIri}c4/$modelId/element/1")
        val archElement = vf.createIRI(ARCH_NS, "Element")
        assertTrue(model.contains(personIri, RDF.TYPE, archElement), "Should have arch:Element dual-type")
    }

    @Test
    fun `relationships have relSource and relTarget`() {
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(model, ARCH_NS)
        assertTrue(issues.isEmpty(), "Missing endpoints: ${issues.joinToString("; ")}")
    }

    @Test
    fun `emits containment triples`() {
        val systemIri = vf.createIRI("${baseIri}c4/$modelId/element/2")
        val containerIri = vf.createIRI("${baseIri}c4/$modelId/element/3")
        val hasContainer = vf.createIRI(C4_NS, "hasContainer")
        assertTrue(model.contains(systemIri, hasContainer, containerIri),
            "Software System should c4:hasContainer the API Service")
    }

    @Test
    fun `emits technology property`() {
        val apiIri = vf.createIRI("${baseIri}c4/$modelId/element/3")
        val tech = vf.createIRI(C4_NS, "technology")
        val values = model.filter(apiIri, tech, null).objects()
        assertTrue(values.any { it.stringValue() == "Kotlin/Spring Boot" },
            "API Service should have c4:technology 'Kotlin/Spring Boot'")
    }

    /**
     * What identifies a thing, and what numbers it (ADR 0012).
     *
     * A view's key is the identifier its source gives it. An element's and a relationship's number is the
     * workspace's numbering, which stays a notation: the name an author wrote is the identifier where a
     * workspace has one, and this workspace has none.
     */
    @Test
    fun `a view's key is its identifier, and the workspace's numbers stay notations`() {
        val identifier = vf.createIRI("http://purl.org/dc/terms/identifier")
        val notation = vf.createIRI("http://www.w3.org/2004/02/skos/core#notation")
        fun said(subject: org.eclipse.rdf4j.model.Resource, predicate: org.eclipse.rdf4j.model.IRI) =
            model.filter(subject, predicate, null).map { it.`object`.stringValue() }.sorted()

        val views = model.filter(null, RDF.TYPE, vf.createIRI(ARCH_NS, "View")).subjects()
        assertEquals(listOf("Containers", "SystemContext"), views.flatMap { said(it, identifier) }.sorted())
        assertTrue(views.all { said(it, notation).isEmpty() }, "a view's key is said once")

        val person = vf.createIRI("${baseIri}c4/$modelId/element/1")
        assertEquals(listOf("1"), said(person, notation))
        assertTrue(said(person, identifier).isEmpty(), "the workspace gives this element no name of its own")

        val relationships = model.filter(null, RDF.TYPE, vf.createIRI(ARCH_NS, "QualifiedRelationship")).subjects()
        assertTrue(relationships.isNotEmpty())
        assertTrue(relationships.all { said(it, notation).size == 1 && said(it, identifier).isEmpty() })
    }

    @Test
    fun `no generated IRIs`() {
        val issues = ConversionVerifier.checkNoGeneratedIris(model)
        assertTrue(issues.isEmpty(), "Found _gen_ IRIs: $issues")
    }

    @Test
    fun `entity counts are correct`() {
        val counts = ConversionVerifier.countEntities(model, ARCH_NS, "https://meta.linked.archi/core-vis#")
        assertEquals(8, counts.elements, "Should have 8 elements (2 persons + 1 system + 3 containers + 2 components)")
        assertEquals(4, counts.relationships, "Should have 4 relationships")
        assertTrue(counts.diagrams >= 2, "Should have at least 2 views")
    }
}
