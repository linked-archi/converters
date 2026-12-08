package archi.linked.converter.backstage

import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * The two read-only fields only a catalog API dump carries: `relations` and `status`.
 *
 * `relations` is the interesting one. Backstage materialises both directions of every relation, so the
 * array states one fact twice — once from each end — and states it again alongside the `spec` field it was
 * derived from. All three must converge on a single edge pointing the canonical way.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageApiDumpTest {

    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val VOCAB = "https://vocab.example.org/arch#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "dump"

    private fun bs(local: String) = vf.createIRI(BS_NS, local)
    private fun arch(local: String) = vf.createIRI(ARCH_NS, local)
    private fun vocab(local: String) = vf.createIRI(VOCAB, local)

    private fun elementIri(kind: String, name: String, namespace: String = "default") =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/$namespace/$name")

    private data class Run(val graph: Model, val messages: List<String>)

    private lateinit var file: File
    private lateinit var run: Run
    private lateinit var noVocab: Run

    private fun convert(nsVocab: String?): Run {
        val reported = mutableListOf<String>()
        val emitter = LinkedArchiEmitter(report = { reported += it })
        val graph = emitter.emit(
            BackstageParser().parse(file, modelId),
            ConversionOptions(
                inputFile = file,
                baseIri = baseIri,
                modelId = modelId,
                typeMapping = TypeMapping(
                    // The custom relation type a processor emitted, given a class and a predicate.
                    relationships = mapOf("myCompany-maintainerOf" to "${VOCAB}Maintainership"),
                    predicates = mapOf("myCompany-maintainerOf" to "${VOCAB}maintainerOf"),
                ),
                nsVocab = nsVocab,
            ),
        )
        return Run(graph, reported)
    }

    @BeforeAll
    fun setUp() {
        file = File(javaClass.classLoader.getResource("api-dump-catalog.yaml")!!.toURI())
        run = convert(nsVocab = VOCAB)
        noVocab = convert(nsVocab = null)
    }

    // ── relations ──

    @Test
    fun `one ownership stated three ways becomes one edge`() {
        // spec.owner on the component, ownedBy in its relations array, and ownerOf in the group's array.
        val edges = run.graph.filter(null, RDF.TYPE, bs("Ownership")).subjects().filter {
            run.graph.contains(it, arch("source"), elementIri("component", "order-service"))
        }
        assertEquals(1, edges.size, "three spellings of one fact should merge: $edges")
        assertTrue(run.graph.contains(edges.single(), arch("target"), elementIri("group", "team-orders")))
    }

    @Test
    fun `a reverse-direction relation is swapped rather than emitted as written`() {
        // The Group's array says ownerOf the component. Emitting it as written would run group -> component,
        // against the ontology's single canonical direction.
        assertTrue(
            run.graph.filter(null, arch("source"), elementIri("group", "team-orders")).subjects()
                .none { run.graph.contains(it, RDF.TYPE, bs("Ownership")) },
            "no ownership edge should originate at the group",
        )
    }

    @Test
    fun `partOf resolves to system membership from a Component to a System`() {
        val edge = run.graph.filter(null, RDF.TYPE, bs("SystemMembership")).subjects().single()
        assertTrue(run.graph.contains(edge, arch("source"), elementIri("component", "order-service")))
        assertTrue(run.graph.contains(edge, arch("target"), elementIri("system", "ordering")))
    }

    @Test
    fun `the same partOf name resolves to component composition between two Components`() {
        // One relation type, two classes, told apart by the kinds at the ends — which is why partOf cannot
        // be mapped by name alone.
        val edge = run.graph.filter(null, RDF.TYPE, bs("ComponentComposition")).subjects().single()
        assertTrue(run.graph.contains(edge, arch("source"), elementIri("component", "order-service")))
        assertTrue(run.graph.contains(edge, arch("target"), elementIri("component", "order-platform")))
    }

    @Test
    fun `a custom relation type from a processor is emitted once declared`() {
        val edge = run.graph.filter(null, RDF.TYPE, vocab("Maintainership")).subjects().single()
        assertTrue(run.graph.contains(edge, arch("source"), elementIri("component", "order-service")))
        assertTrue(run.graph.contains(edge, arch("target"), elementIri("group", "team-platform")))
    }

    @Test
    fun `no relation class is invented in the Backstage namespace`() {
        assertTrue(
            run.graph.filter(null, RDF.TYPE, bs("MyCompany-maintainerOf")).isEmpty(),
        )
        assertTrue(
            run.graph.filter(null, RDF.TYPE, null).objects()
                .none { it.stringValue() == "${BS_NS}Maintainership" },
        )
    }

    // ── status ──

    @Test
    fun `status items become nodes under a namespace the reader owns`() {
        val entity = elementIri("component", "order-service")
        val item = run.graph.filter(entity, vocab("hasStatusItem"), null)
            .objects()
            .single()
        // Named under the entity, not a blank node, so a re-conversion or a merge recognises it.
        assertTrue(
            item is org.eclipse.rdf4j.model.IRI && item.stringValue().startsWith("${entity.stringValue()}/status/"),
            "the item should be named under its entity, was $item",
        )
        assertTrue(run.graph.contains(item as org.eclipse.rdf4j.model.Resource, vocab("statusLevel"), vf.createLiteral("error")))
        assertTrue(run.graph.contains(item, vocab("statusType"), vf.createLiteral("backstage.io/catalog-processing")))
        assertTrue(
            run.graph.contains(item, vocab("statusMessage"), vf.createLiteral("NotFoundError: File not found")),
        )
    }

    @Test
    fun `the nested error object is not emitted`() {
        // A serialised exception with a stack is not an architectural fact, and its shape is not fixed.
        assertTrue(
            run.graph.filter(null, null, null).none { it.`object`.stringValue().contains("stack") },
        )
        assertTrue(
            run.graph.filter(null, vocab("statusError"), null).isEmpty(),
        )
    }

    @Test
    fun `without a namespace the status items are reported rather than invented in bs`() {
        assertTrue(
            noVocab.graph.filter(null, bs("hasStatusItem"), null).isEmpty(),
            "nothing is minted in a published namespace this converter does not own",
        )
        assertTrue(
            noVocab.messages.any { it.contains("status item") && it.contains("--ns-vocab") },
            "and the run should say what would carry them: ${noVocab.messages}",
        )
    }

    @Test
    fun `an authored descriptor is unaffected by either field`() {
        // order-platform carries neither, and converts as it always did.
        val platform = elementIri("component", "order-platform")
        assertTrue(run.graph.contains(platform, RDF.TYPE, bs("Component")))
        assertTrue(run.graph.filter(platform, vocab("hasStatusItem"), null).isEmpty())
    }
}
