package archi.linked.converter.backstage

import archi.linked.converter.core.ConversionVerifier
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageConverterTest {

    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "catalog"

    private lateinit var parsedModel: BackstageModel
    private lateinit var rdfModel: org.eclipse.rdf4j.model.Model

    @BeforeAll
    fun convert() {
        val sampleFile = File(javaClass.classLoader.getResource("sample-catalog.yaml")!!.toURI())
        val parser = BackstageParser()
        parsedModel = parser.parse(sampleFile, modelId)
        val emitter = LinkedArchiEmitter()
        val opts = ConversionOptions(inputFile = sampleFile, baseIri = baseIri, modelId = modelId)
        rdfModel = emitter.emit(parsedModel, opts)
    }

    @Test
    fun `parser extracts all entity kinds`() {
        assertEquals(1, parsedModel.entities.count { it.kind == "Domain" })
        assertEquals(1, parsedModel.entities.count { it.kind == "System" })
        assertEquals(2, parsedModel.entities.count { it.kind == "Component" })
        assertEquals(1, parsedModel.entities.count { it.kind == "API" })
        assertEquals(1, parsedModel.entities.count { it.kind == "Resource" })
        assertEquals(2, parsedModel.entities.count { it.kind == "Group" })
    }

    @Test
    fun `parser extracts relationships from spec fields`() {
        assertTrue(parsedModel.relationships.any { it.type == "ownedBy" })
        assertTrue(parsedModel.relationships.any { it.type == "partOfSystem" })
        assertTrue(parsedModel.relationships.any { it.type == "providesAPI" })
        assertTrue(parsedModel.relationships.any { it.type == "consumesAPI" })
        // spec.dependsOn now lifts to bs:dependsOn (0.3.0); usesResource is derived on emission
        // for a Resource-targeted edge, not produced by the parser.
        assertTrue(parsedModel.relationships.any { it.type == "dependsOn" })
        assertTrue(parsedModel.relationships.any { it.type == "belongsToDomain" })
    }

    @Test
    fun `emits bs Component type`() {
        val bsComponent = vf.createIRI(BS_NS, "Component")
        assertTrue(rdfModel.contains(null, RDF.TYPE, bsComponent), "Should emit bs:Component")
    }

    @Test
    fun `emits bs System type`() {
        val bsSystem = vf.createIRI(BS_NS, "System")
        assertTrue(rdfModel.contains(null, RDF.TYPE, bsSystem), "Should emit bs:System")
    }

    @Test
    fun `emits bs API type`() {
        val bsAPI = vf.createIRI(BS_NS, "API")
        assertTrue(rdfModel.contains(null, RDF.TYPE, bsAPI), "Should emit bs:API")
    }

    @Test
    fun `emits bs Group type`() {
        val bsGroup = vf.createIRI(BS_NS, "Group")
        assertTrue(rdfModel.contains(null, RDF.TYPE, bsGroup), "Should emit bs:Group")
    }

    @Test
    fun `emits arch Element dual-typing`() {
        val archElement = vf.createIRI(ARCH_NS, "Element")
        val elements = rdfModel.filter(null, RDF.TYPE, archElement).subjects()
        assertEquals(8, elements.size, "All 8 entities should have arch:Element")
    }

    @Test
    fun `emits lifecycleState as a named individual, not the deprecated string property`() {
        // 0.3.0: bs:lifecycle (plain string) is deprecated in favour of bs:lifecycleState, which
        // points at a named LifecycleState individual — bssh:DeprecatedLifecyclePropertyShape flags
        // the old property if a lift still emits it.
        val lifecycleState = vf.createIRI(BS_NS, "lifecycleState")
        val production = vf.createIRI(BS_NS, "Production")
        assertTrue(
            rdfModel.contains(null, lifecycleState, production),
            "Should emit bs:lifecycleState pointing at bs:Production"
        )
        val deprecatedLifecycle = vf.createIRI(BS_NS, "lifecycle")
        assertTrue(
            rdfModel.filter(null, deprecatedLifecycle, null).isEmpty(),
            "Should not emit the deprecated bs:lifecycle string property"
        )
    }

    @Test
    fun `emits usesResource as an additional type on a Resource-targeted dependsOn edge`() {
        // payment-api declares dependsOn: [resource:default/payment-db]. It should be bs:Dependency
        // (via bs:dependsOn) and additionally bs:ResourceUsage, since the target is a Resource.
        val resourceUsage = vf.createIRI(BS_NS, "ResourceUsage")
        assertTrue(rdfModel.contains(null, RDF.TYPE, resourceUsage), "Should emit bs:ResourceUsage")
        val dependency = vf.createIRI(BS_NS, "Dependency")
        assertTrue(rdfModel.contains(null, RDF.TYPE, dependency), "Should emit bs:Dependency")
    }

    @Test
    fun `relationships have endpoints`() {
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(rdfModel, ARCH_NS)
        assertTrue(issues.isEmpty(), "Missing endpoints: ${issues.joinToString("; ")}")
    }

    @Test
    fun `no generated IRIs`() {
        val issues = ConversionVerifier.checkNoGeneratedIris(rdfModel)
        assertTrue(issues.isEmpty(), "Found _gen_ IRIs: $issues")
    }

    @Test
    fun `an element IRI is the entity reference as a path`() {
        // The reference identifies the entity, so the whole of it is the address: kind, namespace,
        // name — lowercased, because the specification compares references case-insensitively.
        val paymentDb = vf.createIRI("${baseIri}backstage/$modelId/element/resource/default/payment-db")
        assertTrue(
            rdfModel.contains(paymentDb, RDF.TYPE, vf.createIRI(BS_NS, "Resource")),
            "the payment-db Resource should be at element/resource/default/payment-db",
        )
    }

    @Test
    fun `a kind-prefixed entity ref resolves to the entity it names`() {
        // sample-catalog.yaml has `dependsOn: [resource:default/payment-db]` on payment-api, and a
        // Resource entity named payment-db. The lowercase kind in the ref and the capitalised `kind:`
        // on the entity are the same reference, so both must reach the one element.
        val paymentDb = vf.createIRI("${baseIri}backstage/$modelId/element/resource/default/payment-db")
        val target = vf.createIRI(ARCH_NS, "target")

        assertTrue(
            rdfModel.contains(null, target, paymentDb),
            "dependsOn should point at the payment-db entity",
        )
        // Whatever casing the reference was written in, only one node exists for the entity.
        val nodes = rdfModel.subjects().filter {
            it.stringValue().lowercase().endsWith("/element/resource/default/payment-db")
        }
        assertEquals(1, nodes.size, "a reference should not mint a second node: $nodes")
    }

    @Test
    fun `every relationship endpoint is an element the catalog declares`() {
        val archElement = vf.createIRI(ARCH_NS, "Element")
        val declared = rdfModel.filter(null, RDF.TYPE, archElement).subjects()
        val endpoints = listOf("source", "target").flatMap { p ->
            rdfModel.filter(null, vf.createIRI(ARCH_NS, p), null).objects()
        }
        val dangling = endpoints.filterNot { it in declared }
        assertTrue(dangling.isEmpty(), "Endpoints nothing describes: $dangling")
    }

    @Test
    fun `relationship types are correct`() {
        val bsOwnership = vf.createIRI(BS_NS, "Ownership")
        val bsSystemMembership = vf.createIRI(BS_NS, "SystemMembership")
        val bsAPIProvision = vf.createIRI(BS_NS, "APIProvision")
        assertTrue(rdfModel.contains(null, RDF.TYPE, bsOwnership), "Should have bs:Ownership")
        assertTrue(rdfModel.contains(null, RDF.TYPE, bsSystemMembership), "Should have bs:SystemMembership")
        assertTrue(rdfModel.contains(null, RDF.TYPE, bsAPIProvision), "Should have bs:APIProvision")
    }
}
