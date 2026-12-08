package archi.linked.converter.backstage

import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * Covers the fields and relationship types added by the Backstage ontology/shapes 0.3.0 and 0.4.0
 * revisions — [BackstageWellKnown] vocabularies, entity identity/profile fields, links, well-known
 * annotations, the relationship types added in 0.3.0 ([subcomponentOf], [subdomainOf],
 * [childOf]/[parent], techdocs delegation), and the retained `bs:kind` / `bs:entityRef` of 0.4.0.
 * [BackstageConverterTest] keeps covering the pre-existing behaviour.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageOntology040Test {

    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "rich"

    private lateinit var rdfModel: org.eclipse.rdf4j.model.Model

    private fun bs(local: String) = vf.createIRI(BS_NS, local)

    /**
     * The element IRI for an entity reference, which is the reference itself as a path. Takes the
     * three parts separately so a test names the entity the way the catalog does.
     */
    private fun elementIri(kind: String, name: String, namespace: String = "default") =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/$namespace/$name")

    @BeforeAll
    fun convert() {
        val file = File(javaClass.classLoader.getResource("rich-catalog.yaml")!!.toURI())
        val parser = BackstageParser()
        val model = parser.parse(file, modelId)
        val emitter = LinkedArchiEmitter()
        val opts = ConversionOptions(inputFile = file, baseIri = baseIri, modelId = modelId)
        rdfModel = emitter.emit(model, opts)
    }

    @Test
    fun `spec type mints a named individual of the per-kind vocabulary`() {
        val api = elementIri("api", "payments-rest-api")
        assertTrue(rdfModel.contains(api, bs("apiType"), bs("OpenAPI")), "API type should point at bs:OpenAPI")

        val component = elementIri("component", "payment-api")
        assertTrue(rdfModel.contains(component, bs("componentType"), bs("ServiceType")), "Component type should point at bs:ServiceType")

        val library = elementIri("component", "payment-widget")
        assertTrue(rdfModel.contains(library, bs("componentType"), bs("LibraryType")), "Component type should point at bs:LibraryType")
    }

    @Test
    fun `spec lifecycle mints a named LifecycleState individual`() {
        val api = elementIri("api", "payments-rest-api")
        assertTrue(rdfModel.contains(api, bs("lifecycleState"), bs("Production")))
        val widget = elementIri("component", "payment-widget")
        assertTrue(rdfModel.contains(widget, bs("lifecycleState"), bs("Experimental")))
    }

    @Test
    fun `spec visibility mints a named ApiVisibility individual`() {
        val api = elementIri("api", "payments-rest-api")
        assertTrue(rdfModel.contains(api, bs("apiVisibility"), bs("Public")))
    }

    @Test
    fun `entity identity fields are retained alongside skos prefLabel`() {
        val api = elementIri("api", "payments-rest-api")
        assertTrue(rdfModel.contains(api, bs("name"), vf.createLiteral("payments-rest-api")))
        assertTrue(rdfModel.contains(api, bs("namespace"), vf.createLiteral("default")))
        assertTrue(rdfModel.contains(api, bs("title"), vf.createLiteral("Payments REST API")))
        assertTrue(rdfModel.filter(api, SKOS.PREF_LABEL, null).objects().any { it.stringValue() == "Payments REST API" })
    }

    @Test
    fun `bs kind retains the descriptor token in the case the descriptor wrote it`() {
        // 0.4.0: bs:kind is retained source data, not derived from rdf:type — and the tokens are
        // title-case, unlike every other notation in the ontology. `API` in particular must not be
        // lowercased to match the IRI segment.
        assertTrue(rdfModel.contains(elementIri("api", "payments-rest-api"), bs("kind"), vf.createLiteral("API")))
        assertTrue(rdfModel.contains(elementIri("component", "payment-api"), bs("kind"), vf.createLiteral("Component")))
        assertTrue(rdfModel.contains(elementIri("user", "jdoe"), bs("kind"), vf.createLiteral("User")))
    }

    @Test
    fun `bs entityRef carries the compact reference and agrees with kind, namespace and name`() {
        // The consistency bssh:EntityRefConsistencyShape checks, asserted here so a mismatch fails
        // the build rather than waiting for a validate run.
        val refs = rdfModel.filter(null, bs("entityRef"), null)
        assertTrue(refs.subjects().isNotEmpty(), "every entity should carry bs:entityRef")

        for (statement in refs) {
            val subject = statement.subject
            val ref = statement.`object`.stringValue()
            val kind = rdfModel.filter(subject, bs("kind"), null).objects().single().stringValue()
            val namespace = rdfModel.filter(subject, bs("namespace"), null).objects().single().stringValue()
            val name = rdfModel.filter(subject, bs("name"), null).objects().single().stringValue()
            assertEquals("$kind:$namespace/$name", ref, "bs:entityRef should be kind:namespace/name for $subject")
        }
    }

    @Test
    fun `bs kind matches the skos notation of a Backstage class the entity is typed with`() {
        // bssh:KindTypeAlignmentShape compares bs:kind against the skos:notation the 0.4.0 ontology
        // publishes on each element class. The notation is not in the graph the converter emits, so
        // this checks the equivalent: the local name of the bs: type equals the retained kind.
        for (statement in rdfModel.filter(null, bs("kind"), null)) {
            val kind = statement.`object`.stringValue()
            val bsTypes = rdfModel.filter(statement.subject, RDF.TYPE, null).objects()
                .filterIsInstance<org.eclipse.rdf4j.model.IRI>()
                .filter { it.namespace == BS_NS }
                .map { it.localName }
            assertTrue(
                bsTypes.any { it.equals(kind, ignoreCase = true) },
                "retained bs:kind '$kind' on ${statement.subject} matches none of its bs: types $bsTypes",
            )
        }
    }

    @Test
    fun `spec definition is carried verbatim on an API`() {
        val api = elementIri("api", "payments-rest-api")
        val defs = rdfModel.filter(api, bs("definition"), null).objects()
        assertTrue(defs.any { it.stringValue().contains("openapi") })
    }

    @Test
    fun `spec profile fields are flattened onto User and Group`() {
        val team = elementIri("group", "team-payments")
        assertTrue(rdfModel.contains(team, bs("displayName"), vf.createLiteral("Payments Team")))
        assertTrue(rdfModel.contains(team, bs("email"), vf.createLiteral("payments@example.com")))

        val user = elementIri("user", "jdoe")
        assertTrue(rdfModel.contains(user, bs("displayName"), vf.createLiteral("Jane Doe")))
    }

    @Test
    fun `metadata links become bs Link nodes named under the entity, reached via hasLink`() {
        val api = elementIri("api", "payments-rest-api")
        val linkNodes = rdfModel.filter(api, bs("hasLink"), null).objects()
        assertEquals(1, linkNodes.size)
        val linkNode = linkNodes.first()
        // An IRI under the entity's, not a blank node, so a merge or a second run recognises it.
        assertTrue(
            linkNode is org.eclipse.rdf4j.model.IRI && linkNode.stringValue().startsWith("${api.stringValue()}/link/"),
            "the link should be named under its entity, was $linkNode",
        )
        assertTrue(rdfModel.contains(linkNode as org.eclipse.rdf4j.model.Resource, RDF.TYPE, bs("Link")))
        assertTrue(rdfModel.filter(linkNode, bs("linkUrl"), null).objects().any { it.stringValue() == "https://admin.example.com" })
        assertTrue(rdfModel.filter(linkNode, bs("linkTitle"), null).objects().any { it.stringValue() == "Admin Dashboard" })
    }

    @Test
    fun `well-known annotations lift to named bs properties`() {
        val api = elementIri("api", "payments-rest-api")
        assertTrue(
            rdfModel.filter(api, bs("managedByLocation"), null).objects()
                .any { it.stringValue() == "url:https://github.com/example/catalog/blob/main/api.yaml" }
        )
        assertTrue(
            rdfModel.filter(api, bs("githubProjectSlug"), null).objects()
                .any { it.stringValue() == "example/payments-rest-api" }
        )
    }

    @Test
    fun `orphan annotation lifts to a boolean, never false when absent`() {
        val api = elementIri("api", "payments-rest-api")
        assertTrue(rdfModel.contains(api, bs("orphan"), vf.createLiteral(true)))

        // No entity in the fixture omits the annotation and still gets a `false` — bs:orphan should
        // simply be absent for every other entity.
        val widget = elementIri("component", "payment-widget")
        assertTrue(rdfModel.filter(widget, bs("orphan"), null).isEmpty())
    }

    @Test
    fun `techdocs-entity annotation becomes a TechDocsDelegation relationship carrying the path`() {
        val delegation = bs("TechDocsDelegation")
        assertTrue(rdfModel.contains(null, RDF.TYPE, delegation), "Should emit bs:TechDocsDelegation")

        val api = elementIri("api", "payments-rest-api")
        // The annotation on the API spells the ref `component:default/payment-api`, so the edge
        // reaches the Component — not an `api/default/payment-api` node that nothing describes.
        val paymentApi = elementIri("component", "payment-api")
        val source = vf.createIRI(ARCH_NS, "source")
        val target = vf.createIRI(ARCH_NS, "target")

        val delegationSubjects = rdfModel.filter(null, RDF.TYPE, delegation).subjects()
        val delegationEdge = delegationSubjects.first()
        assertTrue(rdfModel.contains(delegationEdge, source, api))
        assertTrue(rdfModel.contains(delegationEdge, target, paymentApi))
        assertTrue(
            rdfModel.filter(delegationEdge, bs("techdocsEntityPath"), null).objects()
                .any { it.stringValue() == "/apis/payments" }
        )
    }

    @Test
    fun `subcomponentOf becomes a ComponentComposition relationship`() {
        val composition = bs("ComponentComposition")
        assertTrue(rdfModel.contains(null, RDF.TYPE, composition), "Should emit bs:ComponentComposition")
        val widget = elementIri("component", "payment-widget")
        val api = elementIri("component", "payment-api")
        val source = vf.createIRI(ARCH_NS, "source")
        val target = vf.createIRI(ARCH_NS, "target")
        val edge = rdfModel.filter(null, RDF.TYPE, composition).subjects().first()
        assertTrue(rdfModel.contains(edge, source, widget))
        assertTrue(rdfModel.contains(edge, target, api))
    }

    @Test
    fun `subdomainOf becomes a DomainHierarchy relationship`() {
        val hierarchy = bs("DomainHierarchy")
        assertTrue(rdfModel.contains(null, RDF.TYPE, hierarchy), "Should emit bs:DomainHierarchy")
        val audio = elementIri("domain", "audio")
        val payments = elementIri("domain", "payments")
        val source = vf.createIRI(ARCH_NS, "source")
        val target = vf.createIRI(ARCH_NS, "target")
        val edge = rdfModel.filter(null, RDF.TYPE, hierarchy).subjects().first()
        assertTrue(rdfModel.contains(edge, source, audio))
        assertTrue(rdfModel.contains(edge, target, payments))
    }

    @Test
    fun `spec parent and the reverse spec children both produce one canonical childOf edge per pair`() {
        // team-payments declares spec.parent: team-platform; team-platform declares
        // spec.children: [team-payments]. Both describe the same edge, so the graph should have
        // exactly one GroupParentage from team-payments to team-platform, not two.
        val parentage = bs("GroupParentage")
        val teamPayments = elementIri("group", "team-payments")
        val teamPlatform = elementIri("group", "team-platform")
        val source = vf.createIRI(ARCH_NS, "source")
        val target = vf.createIRI(ARCH_NS, "target")

        val edges = rdfModel.filter(null, RDF.TYPE, parentage).subjects()
        val matching = edges.filter {
            rdfModel.contains(it, source, teamPayments) && rdfModel.contains(it, target, teamPlatform)
        }
        // One, which is what this test's name and comment have always said. It asserted 2 while
        // relationship ids came from a positional counter: the two fields produced two ids for one
        // edge, so the graph held it twice. Ids are now derived from type and endpoints (ADR 0005),
        // which is the triple Backstage identifies a relation by, so the two fields converge.
        assertEquals(1, matching.size, "spec.parent and spec.children assert the same edge")
    }

    @Test
    fun `spec memberOf and the reverse spec members both resolve to the same User to Group edge`() {
        val membership = bs("GroupMembership")
        val jdoe = elementIri("user", "jdoe")
        val teamPayments = elementIri("group", "team-payments")
        val source = vf.createIRI(ARCH_NS, "source")
        val target = vf.createIRI(ARCH_NS, "target")

        val edges = rdfModel.filter(null, RDF.TYPE, membership).subjects()
        val matching = edges.filter {
            rdfModel.contains(it, source, jdoe) && rdfModel.contains(it, target, teamPayments)
        }
        assertTrue(matching.isNotEmpty(), "jdoe's memberOf should reach team-payments")
    }
}
