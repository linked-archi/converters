package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Which named graph each part of a diagram belongs to.
 *
 * The converters emit three graphs per model and the boundary between two of them was drawn
 * inconsistently. The rule the six converters now share:
 *
 * - **semantic** — the `arch:View` resource itself, with its identifier, label, viewpoint and folder.
 *   A diagram is a model concept: it is a thing the model contains, not a decoration on one.
 * - **views** — geometry only. `archvis:ArchNode`, `archvis:Link`, `archvis:LabelNode`, their bounds
 *   and waypoints. Everything here answers "where is it drawn", nothing answers "what is it".
 * - **provenance** — how the file came to be.
 *
 * BPMN broke the rule in a way no existing test could see. The `isBpmnDiagram` branch put
 * `arch:View` and the viewpoint in the semantic graph, while the generic DI attribute loop that ran
 * just before it put the *same subject's* identifier, `skos:prefLabel` and `dct:isPartOf` in the
 * views graph. So the diagram was half in each: a semantic-only query returned a typed view with no
 * name, and dropping the views graph to shed geometry — the one operational reason the split exists,
 * worth ~80% of an ArchiMate artifact — took the diagram's label with it.
 *
 * Every test here would have passed before the fix except by asserting on the graph, which is the
 * point: the triples were all present and correct, just filed in the wrong place.
 */
class BpmnViewGraphBoundaryTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val modelId = "labels"
    private val fixture = File(javaClass.classLoader.getResource("di-labels.bpmn")!!.toURI())

    private val arch = "https://meta.linked.archi/core#"
    private val vis = "https://meta.linked.archi/core-vis#"

    private val archView = vf.createIRI(arch, "View")
    private val archDiagram = vf.createIRI(arch, "Diagram")
    private val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
    private val schemaItemListElement = vf.createIRI("https://schema.org/itemListElement")
    private val schemaItem = vf.createIRI("https://schema.org/item")

    private val gSemantic = vf.createIRI("${base}bpmn/$modelId/graph/semantic")
    private val gViews = vf.createIRI("${base}bpmn/$modelId/graph/views")
    private val gModel = vf.createIRI("${base}bpmn/$modelId/graph/model")
    private val view = vf.createIRI("${base}bpmn/$modelId/view/BPMNDiagram_1")
    private val viewsFolder = vf.createIRI("${base}bpmn/$modelId/folder/Views")

    private val emitted: Model by lazy {
        val metaModel = MetaModel.loadDefault()
        val cmof = BpmnXmlToRdfConverter(metaModel).convert(
            xmlPath = fixture.toPath(),
            baseIri = base,
            includeDi = true,
            emitOntologyImports = false,
        )
        LinkedArchiEmitter(metaModel).emit(
            cmof,
            ConversionOptions(
                inputFile = fixture,
                baseIri = base,
                modelId = modelId,
                includeDi = true,
                // Both on, so the view's identifier and its label are exercised. These are exactly
                // the two statements the generic DI loop used to file in the views graph, leaving
                // the semantic graph with a typed but nameless diagram.
                emitIdentifiers = true,
                emitSkosLabels = true,
            ),
        )
    }

    // ── The view resource is a model concept ──────────────────────────────────

    @Test
    fun `the view is typed in the semantic graph`() {
        assertTrue(
            emitted.contains(view, RDF.TYPE, archView, gSemantic),
            "arch:View belongs in the semantic graph"
        )
        assertTrue(
            emitted.contains(view, RDF.TYPE, archDiagram, gSemantic),
            "arch:Diagram belongs in the semantic graph"
        )
    }

    @Test
    fun `the view carries no statements in the views graph`() {
        val strays = emitted.filter(view, null, null, gViews)
        assertTrue(
            strays.isEmpty(),
            "The views graph should describe geometry, never the diagram itself. Found: " +
                strays.joinToString(", ") { "${it.predicate.localName}=${it.`object`}" }
        )
    }

    @Test
    fun `the view's label and identifier are in the semantic graph`() {
        // These came through the generic DI attribute loop and were the half that landed in the
        // views graph, leaving the semantic graph with a typed but nameless diagram.
        // With the option on, a `bpmn:id` is written as `dcterms:identifier` (ADR 0012).
        val identifier = vf.createIRI("http://purl.org/dc/terms/identifier")
        val skosNotation = vf.createIRI("http://www.w3.org/2004/02/skos/core#notation")
        val skosPrefLabel = vf.createIRI("http://www.w3.org/2004/02/skos/core#prefLabel")

        assertTrue(
            emitted.filter(view, identifier, null, gSemantic).isNotEmpty(),
            "dcterms:identifier for the view should be in the semantic graph; predicates found there: " +
                emitted.filter(view, null, null, gSemantic).map { it.predicate.stringValue() }.toSet()
        )
        assertTrue(
            emitted.filter(view, identifier, null, gViews).isEmpty(),
            "dcterms:identifier for the view should not be in the views graph"
        )
        assertTrue(
            emitted.filter(view, skosNotation, null, null).isEmpty(),
            "the view's id is an identifier, and not a notation in either graph"
        )
        assertTrue(
            emitted.filter(view, skosPrefLabel, null, gViews).isEmpty(),
            "The view's label should not be in the views graph — a consumer dropping geometry " +
                "would lose the diagram's name with it"
        )
    }

    // ── Geometry stays presentational ─────────────────────────────────────────

    /**
     * An element's `bpmn:id` under the option (ADR 0012): written as `dcterms:identifier` in place of
     * `bpmn:id` with it on, and as `bpmn:id` with it off, which is the default. Never as a notation.
     */
    @Test
    fun `an element's id is its identifier with the option on, and its bpmn id with it off`() {
        val identifier = vf.createIRI("http://purl.org/dc/terms/identifier")
        val skosNotation = vf.createIRI("http://www.w3.org/2004/02/skos/core#notation")
        val bpmnId = vf.createIRI("https://meta.linked.archi/bpmn/onto#id")
        val id = vf.createLiteral("StartEvent_1")

        val start = emitted.filter(null, identifier, id, gSemantic).subjects().single()
        assertTrue(emitted.filter(start, bpmnId, null).isEmpty(), "the identifier stands in place of bpmn:id")
        assertTrue(emitted.filter(null, skosNotation, null).isEmpty(), "no id is a notation")

        val metaModel = MetaModel.loadDefault()
        val asWritten = LinkedArchiEmitter(metaModel).emit(
            BpmnXmlToRdfConverter(metaModel).convert(
                xmlPath = fixture.toPath(), baseIri = base, includeDi = true, emitOntologyImports = false,
            ),
            ConversionOptions(inputFile = fixture, baseIri = base, modelId = modelId, includeDi = true),
        )
        assertTrue(asWritten.contains(start, bpmnId, id), "was ${asWritten.filter(start, null, id).predicates()}")
        assertTrue(asWritten.filter(null, identifier, id).isEmpty())
        assertTrue(asWritten.filter(null, skosNotation, null).isEmpty())
    }

    @Test
    fun `all archvis subjects live in the views graph only`() {
        val visSubjectsInSemantic = emitted.filter(null, RDF.TYPE, null, gSemantic)
            .filter { it.`object`.stringValue().startsWith(vis) }
        assertTrue(
            visSubjectsInSemantic.isEmpty(),
            "No archvis: type should be asserted in the semantic graph. Found: " +
                visSubjectsInSemantic.joinToString(", ") { "${it.subject} a ${it.`object`}" }
        )

        val visTypesInViews = emitted.filter(null, RDF.TYPE, null, gViews)
            .filter { it.`object`.stringValue().startsWith(vis) }
        assertTrue(visTypesInViews.isNotEmpty(), "The fixture should produce archvis: geometry")
    }

    // ── The folder tree stays whole, and stays curated ───────────────────────

    @Test
    fun `the Views folder lists the views and nothing else`() {
        val members = folderMembers(viewsFolder)
        assertEquals(
            listOf(view as org.eclipse.rdf4j.model.Value),
            members,
            "The Views folder should contain the diagram, not its shapes and edges. " +
                "Every DI subject used to be filed here, so a two-diagram file listed 26 members."
        )
    }

    @Test
    fun `each view is filed under the Views folder exactly once`() {
        // A BPMNDiagram and the BPMNPlane beneath it remap onto the same view IRI. Both used to be
        // filed, so one view appeared twice under two different schema:position values — two
        // answers to one question, which is the fault ADR 0008 removes elsewhere.
        val members = folderMembers(viewsFolder)
        assertEquals(
            members.distinct().size,
            members.size,
            "No view should be filed twice. Members: $members"
        )
    }

    @Test
    fun `folder containment is whole within the curated model graph`() {
        // Both directions of the containment must sit in one graph, or neither graph can answer
        // "what is in the Views folder" alone. Folder placement is a curation decision — no input file
        // asks for a Views folder — so it belongs with the model resource and the folder tree, not with
        // the facts lifted from a source.
        assertTrue(
            emitted.contains(view, dctIsPartOf, viewsFolder, gModel),
            "The view should point at its folder from the curated model graph"
        )
        assertTrue(
            folderMembers(viewsFolder).contains(view),
            "The folder should list the view from the curated model graph"
        )
        for (other in listOf(gSemantic, gViews)) {
            assertTrue(
                emitted.filter(null, dctIsPartOf, viewsFolder, other).isEmpty(),
                "No folder containment should be asserted from <$other>"
            )
        }
    }

    /** Ordered members of [folder], read from the curated model graph only. */
    private fun folderMembers(folder: IRI): List<org.eclipse.rdf4j.model.Value> =
        emitted.filter(folder, schemaItemListElement, null, gModel)
            .objects()
            .flatMap { li -> emitted.filter(li as Resource, schemaItem, null, gModel).objects() }
}
