package archi.linked.converter.backstage

import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * A Template is Backstage's, and a relationship with an end that is not Backstage's is the core's.
 *
 * The ontology published `bs:Template` in 0.5.0 while this converter went on treating the kind as one
 * the ontology does not model, so a template carried no class. And the bs: relationship classes relate
 * the eight kinds the ontology publishes, which their shapes list, so a relationship from or to a kind
 * an organisation invented failed them. Such a relationship is the core's Depends On for a dependency
 * and Association otherwise (meta's DD-40), unless a mapping names its class.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageTemplateAndCoreRelationshipTest {
    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val VOCAB = "https://vocab.example.org/arch#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "bookings"

    private fun bs(local: String) = vf.createIRI(BS_NS, local)
    private fun arch(local: String) = vf.createIRI(ARCH_NS, local)
    private fun element(kind: String, name: String) =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/default/$name")

    private val template = element("template", "booking-service-template")
    private val team = element("group", "team-bookings")
    private val system = element("system", "bookings")
    private val service = element("component", "booking-service")
    private val database = element("resource", "bookings-db")
    private val pipeline = element("pipeline", "nightly-export")

    private data class Run(val graph: Model, val messages: List<String>)

    private lateinit var file: File
    private lateinit var run: Run

    private fun convert(typeMapping: TypeMapping = TypeMapping.EMPTY): Run {
        val reported = mutableListOf<String>()
        val graph = LinkedArchiEmitter(report = { reported += it }).emit(
            BackstageParser().parse(file, modelId),
            ConversionOptions(
                inputFile = file,
                baseIri = baseIri,
                modelId = modelId,
                typeMapping = typeMapping,
                emitDirectRelTriples = true,
            ),
        )
        return Run(graph, reported)
    }

    @BeforeAll
    fun setUp() {
        file = File(javaClass.classLoader.getResource("cross-language-catalog.yaml")!!.toURI())
        run = convert()
    }

    /** The relationship resource from [source] to [target]: this catalog has one per pair. */
    private fun Run.relationship(source: IRI, target: IRI): Resource =
        graph.filter(null, arch("source"), source).subjects().single { graph.contains(it, arch("target"), target) }

    private fun Run.isA(subject: Resource, type: IRI) = graph.contains(subject, RDF.TYPE, type)

    private fun Run.crossLanguageReport() = messages.singleOrNull { it.contains("no Backstage class:") }

    // ── Template ──

    @Test
    fun `a Template is a bs Template`() {
        assertTrue(run.isA(template, bs("Template")), "was ${run.graph.filter(template, RDF.TYPE, null).objects()}")
        val unclassified = run.messages.single { it.contains("carry no notation class: ") }
        assertEquals(
            "Pipeline",
            unclassified.substringAfter("carry no notation class: ").substringBefore("."),
            "only the house kind is reported as one with no class",
        )
    }

    @Test
    fun `a Template has the type of component it creates`() {
        assertTrue(
            run.graph.contains(template, bs("componentType"), bs("ServiceType")),
            "was ${run.graph.filter(template, null, null)}",
        )
    }

    @Test
    fun `the owner of a Template is a Backstage ownership`() {
        val ownership = run.relationship(template, team)
        assertTrue(run.isA(ownership, bs("Ownership")))
        assertTrue(run.graph.contains(template, bs("ownedBy"), team))
    }

    // ── Relationships with an end that has no Backstage class ──

    @Test
    fun `a dependency on an invented kind is a core Depends On`() {
        val dependency = run.relationship(service, pipeline)
        assertTrue(run.isA(dependency, arch("DependsOn")))
        assertFalse(run.isA(dependency, bs("Dependency")), "and not Backstage's")
        assertTrue(run.graph.contains(service, arch("qualifiedDependsOn"), dependency), "the core's qualified predicate")
        assertTrue(run.graph.contains(service, arch("dependsOn"), pipeline), "and its direct triple")
        assertFalse(run.graph.contains(service, bs("dependsOn"), pipeline), "rather than bs:dependsOn")
        assertTrue(
            run.graph.contains(
                dependency,
                vf.createIRI(RDF.NAMESPACE, "reifies"),
                vf.createTripleTerm(service, arch("dependsOn"), pipeline),
            ),
            "which the resource reifies",
        )
    }

    @Test
    fun `the other relations of an invented kind are core Associations`() {
        for ((target, relation) in listOf(team to "ownedBy", system to "partOfSystem")) {
            val edge = run.relationship(pipeline, target)
            assertTrue(run.isA(edge, arch("Association")), "$relation was ${run.graph.filter(edge, RDF.TYPE, null).objects()}")
            assertTrue(run.graph.contains(pipeline, arch("qualifiedAssociation"), edge), relation)
            assertTrue(run.graph.contains(pipeline, arch("associatedWith"), target), relation)
            assertFalse(run.graph.contains(pipeline, bs(relation), target), "no bs:$relation")
        }
        assertFalse(run.isA(run.relationship(pipeline, team), bs("Ownership")))
        assertFalse(run.isA(run.relationship(pipeline, system), bs("SystemMembership")))
    }

    @Test
    fun `a dependency of an invented kind on a resource is no resource usage`() {
        val dependency = run.relationship(pipeline, database)
        assertTrue(run.isA(dependency, arch("DependsOn")))
        assertFalse(run.isA(dependency, bs("ResourceUsage")), "bs:ResourceUsage relates Backstage's kinds too")
        assertFalse(run.isA(dependency, bs("Dependency")))
    }

    @Test
    fun `relationships between Backstage kinds are unchanged`() {
        val dependency = run.relationship(service, database)
        assertTrue(run.isA(dependency, bs("Dependency")))
        assertTrue(run.isA(dependency, bs("ResourceUsage")))
        assertFalse(run.isA(dependency, arch("DependsOn")))
        assertTrue(run.isA(run.relationship(service, team), bs("Ownership")))
        assertTrue(run.isA(run.relationship(service, system), bs("SystemMembership")))
    }

    @Test
    fun `the run names the relation types and the kinds once`() {
        val message = run.crossLanguageReport()
        assertNotNull(message, "expected exactly one report, was ${run.messages}")
        assertTrue(message!!.contains("dependsOn (2)"), message)
        assertTrue(message.contains("ownedBy (1)") && message.contains("partOfSystem (1)"), message)
        assertTrue(message.contains("Pipeline"), "the kind at those ends: $message")
        assertTrue(message.contains("'relationships:'") && message.contains("'elements:'"), "and the remedies: $message")
    }

    // ── Mappings ──

    @Test
    fun `a kind mapped to a Backstage class keeps Backstage relationships`() {
        val mapped = convert(TypeMapping(elements = mapOf("pipeline" to "${BS_NS}Component")))
        assertTrue(mapped.isA(mapped.relationship(pipeline, team), bs("Ownership")))
        assertTrue(mapped.isA(mapped.relationship(service, pipeline), bs("Dependency")))
        assertTrue(mapped.crossLanguageReport() == null, "nothing to report, was ${mapped.messages}")
    }

    @Test
    fun `a published kind mapped outside Backstage puts its relationships outside`() {
        val mapped = convert(TypeMapping(elements = mapOf("resource" to "${VOCAB}Database")))
        val dependency = mapped.relationship(service, database)
        assertTrue(mapped.isA(dependency, arch("DependsOn")))
        assertFalse(mapped.isA(dependency, bs("ResourceUsage")))
        assertTrue(mapped.isA(mapped.relationship(database, team), arch("Association")))
    }

    @Test
    fun `a relationships mapping still decides`() {
        val stewardship = vf.createIRI(VOCAB, "Stewardship")
        val mapped = convert(TypeMapping(relationships = mapOf("ownedBy" to stewardship.stringValue())))
        val ownership = mapped.relationship(pipeline, team)
        assertTrue(mapped.isA(ownership, stewardship))
        assertFalse(mapped.isA(ownership, arch("Association")))
        val message = mapped.crossLanguageReport()
        assertNotNull(message, "the other relations are still reported: ${mapped.messages}")
        assertFalse(message!!.contains("ownedBy"), "but not the mapped one: $message")
    }
}
