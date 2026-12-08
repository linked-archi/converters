package archi.linked.converter.structurizr

import archi.linked.converter.core.Conformance
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A C4 view says which level it sits at, and the model says it is C4 — ADR 0006.
 *
 * `C4ViewType` was read by `StructurizrParser` and then **discarded**: every view came out as a bare
 * `arch:Diagram` with nothing to say whether it was a container diagram or a system landscape, even
 * though the workspace JSON says so and the parser had the value in hand. This was the exact mirror of
 * PlantUML publishing the kind as an undeclared string — one converter over-claimed, the other threw the
 * information away.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class C4ConformanceTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val c4vp = Conformance.ViewpointNamespaces.C4
    private val base = "https://test.linked.archi/"
    private val modelId = "payment"

    private lateinit var model: Model

    @BeforeAll
    fun convert() {
        val sample = File(javaClass.classLoader.getResource("sample-workspace.json")!!.toURI())
        val parsed = StructurizrParser().parse(sample, modelId)
        model = LinkedArchiEmitter().emit(
            parsed,
            ConversionOptions(inputFile = sample, baseIri = base, modelId = modelId),
        )
    }

    private fun objectsOf(localName: String): List<String> =
        model.filter(null, vf.createIRI(arch, localName), null).map { it.`object`.stringValue() }.sorted()

    /** The view kinds reach the graph at all — the regression this class is named for. */
    @Test
    fun `each view conforms to the viewpoint for its C4 level`() {
        assertEquals(
            listOf("${c4vp}ContainerDiagram", "${c4vp}SystemContext"),
            objectsOf("viewConformsToViewpoint"),
        )
    }

    /**
     * Every C4 level maps, and the two kinds that are not levels claim nothing.
     *
     * A **filtered** view is a view *of another view* with tags included or excluded — it has no level
     * of its own, it shows the base view's, so naming a viewpoint for it would assert something
     * Structurizr does not say.
     *
     * A **custom** view is not a C4 level at all: it holds custom elements, which sit outside the C4
     * model by definition. The published catalogue declares seven viewpoints and none of them is this,
     * so there is nothing to claim. Same outcome as a filtered view, reached for a different reason.
     */
    @Test
    fun `every view type maps except the two that are not C4 levels`() {
        val unmapped = C4ViewType.entries.filter { LinkedArchiEmitter.viewpointIri(it, c4vp) == null }
        assertEquals(listOf(C4ViewType.FILTERED, C4ViewType.CUSTOM), unmapped)
        assertNull(LinkedArchiEmitter.viewpointIri(C4ViewType.FILTERED, c4vp))
        assertNull(LinkedArchiEmitter.viewpointIri(C4ViewType.CUSTOM, c4vp))
    }

    /** `c4vp:C4Deployment` breaks the `…Diagram` pattern, so it is pinned rather than assumed. */
    @Test
    fun `the deployment level uses the published local name`() {
        assertEquals("${c4vp}C4Deployment", LinkedArchiEmitter.viewpointIri(C4ViewType.DEPLOYMENT, c4vp))
    }

    /** The model records that it is expressed in C4. */
    @Test
    fun `the model conforms to the C4 metamodel`() {
        assertEquals(listOf(Conformance.Metamodels.C4), objectsOf("modelConformsToMetamodel"))
    }

    // ── Tags ─────────────────────────────────────────────────────────────────────

    /**
     * An author's own tag reaches the graph — it used to be parsed and thrown away.
     *
     * `StructurizrParser` read `tags` into `C4Element.tags` and `C4Relationship.tags`, and the emitter
     * never touched them, so a `Database` tag the author had written existed in the workspace and
     * nowhere in the output. Views can filter on tags, so this was the data a `FILTERED` view is
     * defined by.
     */
    @Test
    fun `an authored tag is published as a keyword`() {
        val keywords = model.filter(null, vf.createIRI("https://schema.org/keywords"), null)
            .map { it.`object`.stringValue() }
        assertEquals(listOf("Database"), keywords)
    }

    /**
     * Structurizr's own structural tags are dropped.
     *
     * The workspace writes `tags: "Element,Container,Database"` — two tags Structurizr adds itself
     * followed by the author's one. Publishing all three would restate `c4:Container` as a weaker
     * string and add `Element`, which is true of every element in the workspace.
     */
    @Test
    fun `structural tags are not published`() {
        assertEquals(
            listOf("Database"),
            LinkedArchiEmitter.authoredTags(listOf("Element", "Container", "Database")),
        )
        assertEquals(emptyList(), LinkedArchiEmitter.authoredTags(listOf("Element", "Person")))
        assertEquals(emptyList(), LinkedArchiEmitter.authoredTags(listOf("Relationship")))
    }

    /** Whitespace around a comma-separated tag is not part of the tag. */
    @Test
    fun `tags are trimmed and empties dropped`() {
        assertEquals(
            listOf("Critical", "PII"),
            LinkedArchiEmitter.authoredTags(listOf(" Critical ", "", "  ", "PII")),
        )
    }

    /**
     * The model is typed, which it was not before.
     *
     * The model IRI was minted for provenance only and never declared as anything, so the container the
     * views belong to had no `rdf:type` and the metamodel link would have hung off an untyped subject.
     */
    @Test
    fun `the model is typed as a Model`() {
        val models = model.filter(null, RDF.TYPE, vf.createIRI(arch, "Model"))
        assertEquals(1, models.size)
    }

    /**
     * Views are `arch:View` as well as `arch:Diagram`.
     *
     * Only `arch:Diagram` was emitted, so a query written against `arch:View` — which is what the
     * viewpoint conformance shapes target — matched no C4 view at all.
     */
    @Test
    fun `views are typed as both View and Diagram`() {
        val views = model.filter(null, RDF.TYPE, vf.createIRI(arch, "View")).subjects()
        val diagrams = model.filter(null, RDF.TYPE, vf.createIRI(arch, "Diagram")).subjects()
        assertEquals(2, views.size)
        assertTrue(diagrams.containsAll(views), "every arch:View should also be an arch:Diagram")
    }
}
