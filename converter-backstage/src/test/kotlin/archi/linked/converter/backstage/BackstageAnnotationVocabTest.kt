package archi.linked.converter.backstage

import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * An annotation the published ontology has no term for reaches the graph, or the run says why not.
 *
 * Backstage documents its annotation vocabulary as open-ended, so a real catalog carries keys no
 * ontology will ever declare. Those used to reach the graph as **nothing**: a key absent from
 * [BackstageWellKnown.SIMPLE_ANNOTATION_PROPERTIES] was dropped with no log line, so a catalog that
 * declared its repository and one that declared nothing produced identical triples. That is how three
 * repository slugs were read out of a real catalog, lost, and then diagnosed as a missing entry in the
 * mapping table.
 *
 * Nothing is minted into `bs:`. That namespace is a published document this converter reads and does
 * not own — verified against the live ontology, which declares a GitLab *user id* and no GitLab
 * project slug — so the term is asked for upstream rather than invented here.
 */
class BackstageAnnotationVocabTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "house"
    private val bsNs = "https://meta.linked.archi/backstage/onto#"
    private val vocabNs = "https://vocab.example.org/tam#"
    private val gitlabNs = "https://vocab.example.org/gitlab#"
    private val forgeNs = "https://vocab.example.org/forge#"

    private val fixture =
        File(javaClass.classLoader.getResource("house-annotations-catalog.yaml")!!.toURI())

    private val component =
        vf.createIRI("${baseIri}backstage/$modelId/element/component/default/order-service")

    private fun convert(
        nsVocab: String? = null,
        namespaces: Map<String, String> = emptyMap(),
        reports: MutableList<String> = mutableListOf(),
    ): Model {
        val model = BackstageParser().parse(fixture, modelId)
        return LinkedArchiEmitter { reports.add(it) }.emit(
            model,
            ConversionOptions(
                inputFile = fixture, baseIri = baseIri, modelId = modelId,
                nsVocab = nsVocab,
                typeMapping = TypeMapping(namespaces = namespaces),
            ),
        )
    }

    private fun Model.valuesOf(predicate: String): List<String> =
        filter(component, vf.createIRI(predicate), null).map { it.`object`.stringValue() }.sorted()

    // ── What reaches the graph ───────────────────────────────────────────────

    @Test
    fun `an unprefixed key is minted onto the vocabulary namespace`() {
        val model = convert(nsVocab = vocabNs)
        assertEquals(listOf("CC-4711"), model.valuesOf("${vocabNs}costCentre"))
    }

    @Test
    fun `a prefixed key resolves through a declared namespace, keeping the vendor apart`() {
        val model = convert(
            nsVocab = vocabNs,
            namespaces = mapOf("gitlab.com" to gitlabNs, "forge.example.org" to forgeNs),
        )
        // Two vendors, two namespaces, one local name. This is the arrangement that would have
        // collapsed had the prefix been dropped and the tail minted onto one namespace.
        assertEquals(listOf("group/order-service"), model.valuesOf("${gitlabNs}project-slug"))
        assertEquals(listOf("platform/order-service"), model.valuesOf("${forgeNs}project-slug"))
    }

    @Test
    fun `a declared prefix needs no --ns-vocab`() {
        val model = convert(namespaces = mapOf("gitlab.com" to gitlabNs))
        assertEquals(listOf("group/order-service"), model.valuesOf("${gitlabNs}project-slug"))
    }

    @Test
    fun `a published bs term still wins over any namespace`() {
        val model = convert(nsVocab = vocabNs, namespaces = mapOf("backstage.io" to vocabNs))
        assertEquals(
            listOf("url:https://git.example.org/group/order-service/tree/main/"),
            model.valuesOf("${bsNs}sourceLocation"),
        )
        assertTrue(
            model.valuesOf("${vocabNs}source-location").isEmpty(),
            "a mapped annotation must not also take the generic route",
        )
    }

    // ── What does not, and why ──────────────────────────────────────────────

    @Test
    fun `a prefixed key is never minted by dropping its prefix`() {
        // The whole reason a prefixed key demands a declared namespace. `gitlab.com/project-slug`
        // and `forge.example.org/project-slug` would both become vocab:project-slug — one predicate
        // holding two values that mean different things, on one subject.
        val model = convert(nsVocab = vocabNs)
        assertTrue(
            model.valuesOf("${vocabNs}project-slug").isEmpty(),
            "was ${model.valuesOf("${vocabNs}project-slug")}",
        )
    }

    @Test
    fun `a tail that cannot be a local name reaches nothing, and is named`() {
        val reports = mutableListOf<String>()
        convert(nsVocab = vocabNs, namespaces = mapOf("ci.example.org" to vocabNs), reports = reports)
        val message = reports.singleOrNull { it.contains("cannot be a local name") }
        assertNotNull(message, "was $reports")
        assertTrue(message.contains("ci.example.org/pipeline.name"), message)
    }

    @Test
    fun `an undeclared prefix is reported with the remedy that applies`() {
        val reports = mutableListOf<String>()
        convert(nsVocab = vocabNs, reports = reports)
        val message = reports.singleOrNull { it.contains("nothing declares a namespace for") }
        assertNotNull(message, "was $reports")
        assertTrue(message.contains("gitlab.com/project-slug"), message)
        assertTrue(message.contains("forge.example.org/project-slug"), message)
        assertTrue(message.contains("namespaces:"), message)
        // And it must not send the reader to the option that cannot help.
        assertFalse(
            message.contains("Pass --ns-vocab"),
            "--ns-vocab does not reach a prefixed key, so telling the reader to pass it is wrong: $message",
        )
    }

    @Test
    fun `without any namespace nothing is silently dropped, the run says what it could not reach`() {
        val reports = mutableListOf<String>()
        convert(reports = reports)
        val vocabGap = reports.singleOrNull { it.contains("Pass --ns-vocab") }
        assertNotNull(vocabGap, "was $reports")
        assertTrue(vocabGap.contains("costCentre"), vocabGap)
    }

    @Test
    fun `a key reported once covers every entity carrying it`() {
        // Grouped by key, not by entity: forty components sharing one house annotation is one thing
        // to fix, not forty messages.
        val reports = mutableListOf<String>()
        convert(reports = reports)
        assertEquals(
            reports.size,
            reports.distinct().size,
            "no message should repeat, was $reports",
        )
    }
}
