package archi.linked.converter.backstage

import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.model.vocabulary.XSD
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * `metadata.labels`, house `metadata` keys, and what happens to a kind the ontology does not model.
 *
 * The three arrived together because they share one principle: a term this converter does not own is
 * never invented in `bs:`. A label key, a house metadata key and an unmapped kind each reach a namespace
 * the reader supplies, or reach nothing and are reported.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageMetadataAndKindTest {

    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val VOCAB = "https://vocab.example.org/arch#"
    private val K8S = "https://vocab.example.org/k8s#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "meta"

    private fun bs(local: String) = vf.createIRI(BS_NS, local)
    private fun arch(local: String) = vf.createIRI(ARCH_NS, local)
    private fun vocab(local: String) = vf.createIRI(VOCAB, local)

    private fun elementIri(kind: String, name: String, namespace: String = "default") =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/$namespace/$name")

    private val typeMapping = TypeMapping(
        namespaces = mapOf("deployments.example.net" to K8S),
        metadataLiterals = setOf("costCentre", "replicas"),
        predicates = mapOf("costCentre" to "${VOCAB}costCentre"),
    )

    private data class Run(val graph: Model, val messages: List<String>)

    private lateinit var file: File

    /** The normal run: a namespace is available for house terms. */
    private lateinit var run: Run

    /** The same catalog with no `--ns-vocab`, which is what leaves a kind unclassified. */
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
                typeMapping = typeMapping,
                nsVocab = nsVocab,
            ),
        )
        return Run(graph, reported)
    }

    private fun literal(subject: org.eclipse.rdf4j.model.IRI, predicate: org.eclipse.rdf4j.model.IRI) =
        run.graph.filter(subject, predicate, null).objects().single() as Literal

    @BeforeAll
    fun setUp() {
        file = File(javaClass.classLoader.getResource("metadata-catalog.yaml")!!.toURI())
        run = convert(nsVocab = VOCAB)
        noVocab = convert(nsVocab = null)
    }

    // ── metadata.labels ──

    @Test
    fun `a bare label key is minted under --ns-vocab`() {
        assertEquals("gold", literal(elementIri("component", "order-service"), vocab("tier")).stringValue())
    }

    @Test
    fun `a prefixed label key resolves through namespaces`() {
        assertEquals(
            "true",
            literal(elementIri("component", "order-service"), vf.createIRI(K8S, "register-srv")).stringValue(),
            "the prefix names whose label it is, so it is not dropped in favour of --ns-vocab",
        )
    }

    @Test
    fun `a label value is always a plain string, even when it reads as a boolean`() {
        // Backstage borrows Kubernetes label semantics: both key and value are strings by definition.
        val registered = literal(elementIri("component", "order-service"), vf.createIRI(K8S, "register-srv"))
        assertEquals(XSD.STRING, registered.datatype, "a label is not datatype-inferred the way a spec field is")
    }

    @Test
    fun `bs label is never emitted, being an abstract super-property`() {
        assertTrue(
            run.graph.filter(null, bs("label"), null).isEmpty(),
            "bs:label describes the vocabulary; a key/value pair cannot live on it",
        )
    }

    @Test
    fun `a label key that cannot become a local name is reported`() {
        assertTrue(
            run.messages.any { it.contains("metadata label") && it.contains("not a local name") },
            "an unusable label key should be reported: ${run.messages}",
        )
    }

    // ── House metadata keys ──

    @Test
    fun `a declared metadata key is emitted with its declared predicate`() {
        assertEquals(
            "CC-4711",
            literal(elementIri("component", "order-service"), vocab("costCentre")).stringValue(),
        )
    }

    @Test
    fun `a declared metadata key with no predicate falls back to --ns-vocab and keeps its datatype`() {
        val replicas = literal(elementIri("component", "order-service"), vocab("replicas"))
        assertEquals(XSD.INTEGER, replicas.datatype, "the YAML type decides, as for a spec literal")
        assertEquals("3", replicas.stringValue())
    }

    @Test
    fun `an undeclared metadata key is reported and not read`() {
        assertTrue(
            run.messages.any { it.contains("metadata field") && it.contains("reviewedBy") },
            "an undeclared metadata key should be reported: ${run.messages}",
        )
        assertTrue(
            run.graph.filter(null, vocab("reviewedBy"), null).isEmpty(),
            "and must not be guessed onto a predicate",
        )
    }

    @Test
    fun `the report points at labels as the usual home for a key value classifier`() {
        assertTrue(
            run.messages.any { it.contains("reviewedBy") && it.contains("metadata.labels") },
            "the remedy should mention labels, which need no declaration: ${run.messages}",
        )
    }

    // ── A kind the ontology does not model ──

    @Test
    fun `an unmodelled kind is never typed in the Backstage namespace`() {
        val pipeline = elementIri("pipeline", "nightly-export")
        assertTrue(
            run.graph.filter(pipeline, RDF.TYPE, null).objects().none { it.stringValue().startsWith(BS_NS) },
            "bs:Pipeline would fabricate a term in a published namespace this converter does not own",
        )
    }

    @Test
    fun `an unmodelled kind takes its class from --ns-vocab when one is given`() {
        assertTrue(
            run.graph.contains(elementIri("pipeline", "nightly-export"), RDF.TYPE, vocab("Pipeline")),
            "a namespace the reader owns is where a house class belongs",
        )
    }

    @Test
    fun `without --ns-vocab the entity carries no notation class and the run says so`() {
        val pipeline = elementIri("pipeline", "nightly-export")
        val types = noVocab.graph.filter(pipeline, RDF.TYPE, null).objects().map { it.stringValue() }
        assertEquals(
            setOf("${ARCH_NS}Element", "${ARCH_NS}ModelConcept"),
            types.toSet(),
            "the core types remain; only the notation class is absent",
        )
        assertTrue(
            noVocab.messages.any { it.contains("no notation class: Pipeline") },
            "and it should be reported: ${noVocab.messages}",
        )
    }

    @Test
    fun `an unclassified entity is still a first-class element`() {
        val pipeline = elementIri("pipeline", "nightly-export")
        assertTrue(noVocab.graph.contains(pipeline, RDF.TYPE, arch("Element")))
        assertTrue(
            noVocab.graph.filter(pipeline, SKOS.PREF_LABEL, null).objects().isNotEmpty(),
            "it keeps its label, so it is findable rather than half-emitted",
        )
        assertTrue(
            noVocab.graph.contains(pipeline, bs("kind"), vf.createLiteral("Pipeline")),
            "and it keeps the kind the descriptor stated, as retained source data",
        )
    }

    @Test
    fun `a modelled kind is unaffected`() {
        assertTrue(
            run.graph.contains(elementIri("component", "order-service"), RDF.TYPE, bs("Component")),
            "the published classes still apply",
        )
    }

    @Test
    fun `metadata-literals is read from a type-mapping file`() {
        val yaml = File.createTempFile("type-mapping", ".yml").apply {
            writeText("metadata-literals:\n  - costCentre\n")
            deleteOnExit()
        }
        val mapping = TypeMapping.loadOrEmpty(yaml)
        assertTrue(mapping.isMetadataLiteral("costCentre"))
        assertFalse(mapping.isSpecLiteral("costCentre"), "the two declarations are separate namespaces")
    }
}
