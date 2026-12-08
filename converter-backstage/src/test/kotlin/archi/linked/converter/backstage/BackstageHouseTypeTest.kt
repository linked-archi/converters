package archi.linked.converter.backstage

import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * A `spec.type` or `spec.lifecycle` value the Backstage ontology does not name.
 *
 * Each of these vocabularies is open, so `type: aws-account` is legitimate — but it is the
 * organisation's term. It used to be minted in `bs:` as `bs:AwsAccountResourceType`, an IRI the
 * published ontology does not define. Like every other term this converter does not own, it now goes
 * under `--ns-vocab`, or is left out and reported.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageHouseTypeTest {

    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val VOCAB = "https://vocab.example.org/arch#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "house-types"

    private fun bs(local: String) = vf.createIRI(BS_NS, local)
    private fun element(kind: String, name: String) =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/default/$name")

    private data class Run(val graph: Model, val messages: List<String>)

    private lateinit var withVocab: Run
    private lateinit var noVocab: Run

    private fun convert(nsVocab: String?): Run {
        val file = File(javaClass.classLoader.getResource("house-types-catalog.yaml")!!.toURI())
        val reported = mutableListOf<String>()
        val graph = LinkedArchiEmitter(report = { reported += it }).emit(
            BackstageParser().parse(file, modelId),
            ConversionOptions(inputFile = file, baseIri = baseIri, modelId = modelId, nsVocab = nsVocab),
        )
        return Run(graph, reported)
    }

    @BeforeAll
    fun setUp() {
        withVocab = convert(VOCAB)
        noVocab = convert(null)
    }

    @Test
    fun `a documented value resolves to the ontology's individual either way`() {
        for (run in listOf(withVocab, noVocab)) {
            assertTrue(run.graph.contains(element("resource", "orders-db"), bs("resourceType"), bs("DatabaseResourceType")))
            assertTrue(run.graph.contains(element("component", "order-service"), bs("componentType"), bs("ServiceType")))
        }
    }

    @Test
    fun `nothing is invented in bs`() {
        for (run in listOf(withVocab, noVocab)) {
            val minted = run.graph.objects().filterIsInstance<org.eclipse.rdf4j.model.IRI>()
                .filter { it.namespace == BS_NS && it.localName in setOf("AwsAccountResourceType", "Beta") }
            assertEquals(emptyList<Any>(), minted)
        }
    }

    @Test
    fun `under --ns-vocab the value is minted there, typed and carrying its token`() {
        val individual = vf.createIRI(VOCAB, "AwsAccountResourceType")
        assertTrue(withVocab.graph.contains(element("resource", "shared-account"), bs("resourceType"), individual))
        assertTrue(withVocab.graph.contains(individual, RDF.TYPE, bs("ResourceType")))
        assertTrue(withVocab.graph.contains(individual, SKOS.NOTATION, vf.createLiteral("aws-account")))

        val beta = vf.createIRI(VOCAB, "Beta")
        assertTrue(withVocab.graph.contains(element("component", "order-service"), bs("lifecycleState"), beta))
        assertTrue(withVocab.graph.contains(beta, RDF.TYPE, bs("LifecycleState")))
        assertEquals(emptyList<String>(), withVocab.messages.filter { it.contains("not ones the Backstage ontology names") })
    }

    @Test
    fun `without --ns-vocab the value is left out and reported once`() {
        assertTrue(noVocab.graph.filter(element("resource", "shared-account"), bs("resourceType"), null).isEmpty())
        assertTrue(noVocab.graph.filter(element("component", "order-service"), bs("lifecycleState"), null).isEmpty())
        assertFalse(noVocab.graph.isEmpty(), "the entities themselves are still emitted")

        val reported = noVocab.messages.filter { it.contains("not ones the Backstage ontology names") }
        assertEquals(1, reported.size, "messages were: ${noVocab.messages}")
        assertTrue(reported.single().contains("ResourceType 'aws-account'"), reported.single())
        assertTrue(reported.single().contains("LifecycleState 'beta'"), reported.single())
        assertTrue(reported.single().contains("--ns-vocab"), reported.single())
    }
}
