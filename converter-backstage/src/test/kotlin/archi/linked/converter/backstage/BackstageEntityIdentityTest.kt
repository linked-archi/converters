package archi.linked.converter.backstage

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * A Backstage name is unique **per kind** within a namespace, so the kind is part of the identity and
 * has to be part of the IRI.
 *
 * Regression cover for the collision an id of `namespace--name` produced: a `Component` and an `API`
 * both named `payments-service` — the ordinary shape of a service and the interface it publishes —
 * became one node carrying `bs:Component` and `bs:API`, both `spec.type` vocabularies, and every
 * relationship of both entities, with nothing in the output saying so.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageEntityIdentityTest {

    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "same-name"

    private lateinit var rdfModel: org.eclipse.rdf4j.model.Model

    private fun bs(local: String) = vf.createIRI(BS_NS, local)
    private fun element(path: String): IRI = vf.createIRI("${baseIri}backstage/$modelId/element/$path")

    private val component = element("component/default/payments-service")
    private val api = element("api/default/payments-service")

    @BeforeAll
    fun convert() {
        val file = File(javaClass.classLoader.getResource("same-name-catalog.yaml")!!.toURI())
        val model = BackstageParser().parse(file, modelId)
        val opts = ConversionOptions(inputFile = file, baseIri = baseIri, modelId = modelId)
        rdfModel = LinkedArchiEmitter().emit(model, opts)
    }

    @Test
    fun `a Component and an API of the same name are two elements`() {
        assertNotEquals(component, api)
        assertTrue(rdfModel.contains(component, RDF.TYPE, bs("Component")), "expected $component a bs:Component")
        assertTrue(rdfModel.contains(api, RDF.TYPE, bs("API")), "expected $api a bs:API")
    }

    @Test
    fun `neither element carries the other's type`() {
        assertFalse(rdfModel.contains(component, RDF.TYPE, bs("API")), "the Component should not also be an API")
        assertFalse(rdfModel.contains(api, RDF.TYPE, bs("Component")), "the API should not also be a Component")
    }

    @Test
    fun `neither element carries the other's spec type vocabulary`() {
        assertTrue(rdfModel.contains(component, bs("componentType"), bs("ServiceType")))
        assertTrue(rdfModel.filter(component, bs("apiType"), null).isEmpty(), "the Component should have no bs:apiType")

        assertTrue(rdfModel.contains(api, bs("apiType"), bs("OpenAPI")))
        assertTrue(rdfModel.filter(api, bs("componentType"), null).isEmpty(), "the API should have no bs:componentType")
    }

    @Test
    fun `spec definition stays on the API alone`() {
        assertTrue(rdfModel.filter(api, bs("definition"), null).objects().any { it.stringValue().contains("openapi") })
        assertTrue(rdfModel.filter(component, bs("definition"), null).isEmpty())
    }

    @Test
    fun `the retained identity fields tell the two apart`() {
        assertTrue(rdfModel.contains(component, bs("kind"), vf.createLiteral("Component")))
        assertTrue(rdfModel.contains(api, bs("kind"), vf.createLiteral("API")))
        assertTrue(rdfModel.contains(component, bs("entityRef"), vf.createLiteral("Component:default/payments-service")))
        assertTrue(rdfModel.contains(api, bs("entityRef"), vf.createLiteral("API:default/payments-service")))

        // bs:name and bs:namespace cannot: they are identical on both, which is exactly why an id
        // built from them alone collides.
        val name = vf.createLiteral("payments-service")
        assertTrue(rdfModel.contains(component, bs("name"), name) && rdfModel.contains(api, bs("name"), name))
    }

    @Test
    fun `providesApis reaches the API, not the Component that declares it`() {
        // `providesApis: [payments-service]` on the Component omits the kind, and the field's
        // documented default is API — so the edge must cross to the other entity rather than loop
        // back on the declaring one.
        val provision = rdfModel.filter(null, RDF.TYPE, bs("APIProvision")).subjects().single()
        assertTrue(rdfModel.contains(provision, vf.createIRI(ARCH_NS, "source"), component))
        assertTrue(rdfModel.contains(provision, vf.createIRI(ARCH_NS, "target"), api))
    }

    @Test
    fun `both entities are owned by the one Group`() {
        val group = element("group/default/team-payments")
        val ownerships = rdfModel.filter(null, RDF.TYPE, bs("Ownership")).subjects()
        val sources = ownerships
            .filter { rdfModel.contains(it, vf.createIRI(ARCH_NS, "target"), group) }
            .flatMap { rdfModel.filter(it, vf.createIRI(ARCH_NS, "source"), null).objects() }
        assertTrue(sources.contains(component), "the Component should be owned by team-payments")
        assertTrue(sources.contains(api), "the API should be owned by team-payments")
    }

    @Test
    fun `every element in the model is distinctly addressed`() {
        val elements = rdfModel.filter(null, RDF.TYPE, vf.createIRI(ARCH_NS, "Element")).subjects()
        assertEquals(3, elements.size, "Component, API and Group are three elements: $elements")
    }
}
