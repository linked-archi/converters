package archi.linked.converter.backstage

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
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
 * A Location is a `bs:Location`, and its own fields reach the graph.
 *
 * Location is the kind that tells the catalog where to read descriptors. The ontology publishes a class
 * for it, as for every kind the descriptor format documents, with `bs:locationType`, `bs:locationTarget`
 * and `bs:locationPresence` for its fields. A Location's fields are read on a Location only: on another
 * kind a `target` is a house field.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageLocationTest {
    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val VOCAB = "https://vocab.example.org/arch#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "locations"

    private fun bs(local: String) = vf.createIRI(BS_NS, local)
    private fun element(kind: String, name: String) =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/default/$name")

    private val bookingsCatalog = element("location", "bookings-catalog")
    private val localExamples = element("location", "local-examples")
    private val discovered = element("location", "discovered-repositories")
    private val bookingService = element("component", "booking-service")

    private data class Run(val graph: Model, val messages: List<String>)

    private lateinit var file: File
    private lateinit var run: Run
    private lateinit var withVocab: Run

    private fun convert(nsVocab: String?): Run {
        val reported = mutableListOf<String>()
        val graph = LinkedArchiEmitter(report = { reported += it }).emit(
            BackstageParser().parse(file, modelId),
            ConversionOptions(inputFile = file, baseIri = baseIri, modelId = modelId, nsVocab = nsVocab),
        )
        return Run(graph, reported)
    }

    @BeforeAll
    fun setUp() {
        file = File(javaClass.classLoader.getResource("location-catalog.yaml")!!.toURI())
        run = convert(nsVocab = null)
        withVocab = convert(nsVocab = VOCAB)
    }

    private fun Run.objects(subject: IRI, local: String) = graph.filter(subject, bs(local), null).objects()

    @Test
    fun `a Location is a bs Location`() {
        for (location in listOf(bookingsCatalog, localExamples, discovered)) {
            assertTrue(run.graph.contains(location, RDF.TYPE, bs("Location")), "was ${run.graph.filter(location, RDF.TYPE, null).objects()}")
        }
        assertFalse(
            run.messages.any { it.contains("no notation class") },
            "no kind is left without a class: ${run.messages}",
        )
    }

    @Test
    fun `a documented type resolves to the published individual`() {
        assertEquals(setOf(bs("UrlLocationType")), run.objects(bookingsCatalog, "locationType"))
        assertEquals(setOf(bs("FileLocationType")), run.objects(localExamples, "locationType"))
    }

    @Test
    fun `every target is one value, from either field`() {
        assertEquals(
            setOf(
                "https://git.bookings.example.org/bookings/booking-service/blob/main/catalog-info.yaml",
                "./teams/catalog-info.yaml",
            ),
            run.objects(bookingsCatalog, "locationTarget").map { it.stringValue() }.toSet(),
            "spec.targets, one value per item",
        )
        assertEquals(
            setOf("../../examples/all.yaml"),
            run.objects(localExamples, "locationTarget").map { it.stringValue() }.toSet(),
            "spec.target, the same property",
        )
    }

    @Test
    fun `the presence resolves to the published individual, and an absent one stays absent`() {
        assertEquals(setOf(bs("OptionalPresence")), run.objects(bookingsCatalog, "locationPresence"))
        assertTrue(
            run.objects(localExamples, "locationPresence").isEmpty(),
            "absent means required, the schema's default; the descriptor said nothing, so nothing is written",
        )
    }

    @Test
    fun `a type an integration adds is reported without --ns-vocab and minted with it`() {
        assertTrue(run.objects(discovered, "locationType").isEmpty())
        assertTrue(
            run.messages.any { it.contains("LocationType 'bookings-discovery'") },
            "the value is reported, was ${run.messages}",
        )
        val minted = vf.createIRI(VOCAB, "BookingsDiscoveryLocationType")
        assertEquals(setOf(minted), withVocab.objects(discovered, "locationType"))
        assertTrue(withVocab.graph.contains(minted, RDF.TYPE, bs("LocationType")))
    }

    @Test
    fun `a Location field on another kind is a house field there`() {
        assertTrue(run.objects(bookingService, "locationTarget").isEmpty(), "a Component has no location targets")
        val message = run.messages.singleOrNull { it.contains("reached no predicate and were not read") }
        assertNotNull(message, "the Component's target is reported as a house field, was ${run.messages}")
        assertEquals(
            "target",
            message!!.substringAfter("were not read: ").substringBefore(". "),
            "and only it: a Location's own fields are read",
        )
    }

    @Test
    fun `an entity a location brought in records it`() {
        assertEquals(
            setOf("url:https://git.bookings.example.org/bookings/booking-service/blob/main/catalog-info.yaml"),
            run.objects(bookingService, "managedByLocation").map { it.stringValue() }.toSet(),
        )
    }
}
