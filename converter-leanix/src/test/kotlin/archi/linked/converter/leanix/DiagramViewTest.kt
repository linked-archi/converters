package archi.linked.converter.leanix

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Views, from LeanIX diagrams.
 *
 * The rule these tests hold in place: **a LeanIX diagram is a view, an inventory export is not.** So an
 * inventory alone emits nothing view-shaped, and a diagram export emits one view per diagram with the
 * fact sheets on its canvas as its members.
 *
 * What they also pin down is the set of things the converter refuses to invent — a connector, a
 * coordinate, a viewpoint — because each is a place where a plausible guess would put something in the
 * graph that nobody drew or decided.
 */
class DiagramViewTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val modelId = "acme"
    private val core = "https://meta.linked.archi/core#"
    private val coreVis = "https://meta.linked.archi/core-vis#"
    private val lmmvp = LeanIxVocabulary.NS_VIEWPOINTS

    private val appId = "a1000000-0000-4000-8000-000000000001"
    private val bcId = "b1000000-0000-4000-8000-000000000001"
    private val orgId = "e1000000-0000-4000-8000-000000000009"
    private val diagramId = "d1000000-0000-4000-8000-000000000001"
    private val emptyDiagramId = "d1000000-0000-4000-8000-000000000002"

    private fun inventory(): File = File.createTempFile("leanix-inventory", ".json").apply {
        writeText(
            """
            {
              "leanixExport": "v1",
              "factSheets": [
                { "id": "$appId", "type": "Application", "displayName": "Payments" },
                { "id": "$bcId", "type": "BusinessCapability", "displayName": "Order Management" }
              ]
            }
            """.trimIndent(),
        )
        deleteOnExit()
    }

    /** Two diagrams: one with members, one the pull could not read anything out of. */
    private fun diagramExport(members: String = "\"$appId\", \"$bcId\""): File =
        File.createTempFile("leanix-diagrams", ".json").apply {
            writeText(
                """
                {
                  "leanixDiagramExport": "v1",
                  "exportedAt": "2026-08-16T09:12:00Z",
                  "workspace": { "name": "acme", "url": "https://acme.leanix.net/" },
                  "bookmarkType": "VISUALIZER",
                  "diagrams": [
                    { "id": "$diagramId", "name": "Payments landscape",
                      "description": "How payments hang together.",
                      "diagramKind": "FreeDraw",
                      "createdAt": "2026-01-02T10:00:00Z", "updatedAt": "2026-08-01T12:00:00Z",
                      "url": "https://acme.leanix.net/diagrams/$diagramId",
                      "ownerEmail": "owner@example.org", "predefined": false,
                      "factSheetIds": [$members] },
                    { "id": "$emptyDiagramId", "name": "Scratch", "factSheetIds": [] }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }

    private fun index(body: String): File = File.createTempFile("leanix-diagram-index", ".yaml").apply {
        writeText(body.trimIndent())
        deleteOnExit()
    }

    private fun convert(
        diagrams: File? = null,
        diagramIndex: File? = null,
        nsViewpoints: String = LeanIxVocabulary.NS_VIEWPOINTS,
        report: (String) -> Unit = {},
    ): Model {
        val inventoryFile = inventory()
        return LinkedArchiEmitter(report).emit(
            LeanIxExportParser().parse(inventoryFile, modelId),
            ConversionOptions(
                inputFile = inventoryFile,
                baseIri = base,
                modelId = modelId,
                diagrams = diagrams?.let { LeanIxDiagramParser(report).parse(it) },
                diagramIndex = DiagramIndex.load(diagramIndex, report),
                nsViewpoints = nsViewpoints,
            ),
        )
    }

    private fun element(id: String): IRI = vf.createIRI("${base}leanix/$modelId/element/$id")
    private fun view(id: String): IRI = vf.createIRI("${base}leanix/$modelId/view/$id")
    private fun node(viewId: String, factSheetId: String): IRI =
        vf.createIRI("${base}leanix/$modelId/view/$viewId#node-$factSheetId")
    private fun core(local: String): IRI = vf.createIRI(core, local)
    private fun vis(local: String): IRI = vf.createIRI(coreVis, local)

    // ── An inventory is not a view ──────────────────────────────────────────────

    @Test
    fun `without a diagram export nothing view-shaped is emitted`() {
        val model = convert()

        assertTrue(
            model.filter(null, RDF.TYPE, core("View")).isEmpty(),
            "an inventory answers what is in the workspace, not what anybody chose to show. A view " +
                "minted for it would be a diagram nobody drew, whose membership is 'everything pulled'.",
        )
        assertTrue(model.filter(null, RDF.TYPE, vis("ArchNode")).isEmpty())
        assertTrue(
            model.contexts().none { it?.stringValue()?.endsWith("/graph/views") == true },
            "and no views graph at all, so a consumer can tell 'no diagrams' from 'no diagrams pulled'",
        )
    }

    // ── A diagram is ────────────────────────────────────────────────────────────

    @Test
    fun `each diagram becomes a view carrying what the workspace knows about it`() {
        val model = convert(diagrams = diagramExport())
        val viewIri = view(diagramId)

        assertTrue(model.contains(viewIri, RDF.TYPE, core("View")))
        assertTrue(
            model.contains(viewIri, RDF.TYPE, core("Diagram")),
            "arch:View is what the viewpoint shapes target; arch:Diagram says it is a picture",
        )
        assertTrue(
            model.contains(viewIri, vf.createIRI("http://purl.org/dc/terms/isPartOf"), vf.createIRI("${base}leanix/$modelId/model")),
            "a view belongs to the model whose elements it shows",
        )
        assertTrue(
            model.contains(viewIri, SKOS.PREF_LABEL, vf.createLiteral("Payments landscape", "en")),
        )
        assertTrue(model.contains(viewIri, DCTERMS.IDENTIFIER, vf.createLiteral(diagramId)))
        assertTrue(model.filter(viewIri, SKOS.NOTATION, null).isEmpty(), "a diagram's id is said once")
        assertTrue(
            model.contains(viewIri, SKOS.DEFINITION, vf.createLiteral("How payments hang together.")),
        )
        assertTrue(
            model.contains(
                viewIri,
                vf.createIRI("http://purl.org/dc/terms/type"),
                vf.createLiteral("FreeDraw"),
            ),
            "which editor drew it, verbatim — no published term claims it, same as a fact sheet's type",
        )
        assertTrue(
            model.filter(viewIri, vf.createIRI("https://schema.org/url"), null).objects().isNotEmpty(),
            "a view a reader can open is what makes the graph checkable against its source",
        )
    }

    @Test
    fun `the view id comes from the diagram id, so renaming a diagram does not move it`() {
        val model = convert(diagrams = diagramExport())

        assertEquals(
            setOf(view(diagramId), view(emptyDiagramId)),
            model.filter(null, RDF.TYPE, core("View")).subjects(),
        )
    }

    @Test
    fun `a member becomes a node pointing at the element the inventory describes`() {
        val model = convert(diagrams = diagramExport())

        for (factSheetId in listOf(appId, bcId)) {
            val nodeIri = node(diagramId, factSheetId)
            assertTrue(model.contains(nodeIri, RDF.TYPE, vis("ArchNode")), "missing node for $factSheetId")
            assertTrue(model.contains(nodeIri, vis("view"), view(diagramId)))
            assertTrue(
                model.contains(nodeIri, vis("archElement"), element(factSheetId)),
                "the node points at the element, which is what makes 'which diagrams show this " +
                    "application' one query",
            )
        }

        assertEquals(
            2, model.filter(null, RDF.TYPE, vis("ArchNode")).subjects().size,
            "one node per member, and none for the empty diagram",
        )
    }

    @Test
    fun `nodes go in the views graph and the view itself in the semantic graph`() {
        val model = convert(diagrams = diagramExport())
        val views = vf.createIRI("${base}leanix/$modelId/graph/views")
        val semantic = vf.createIRI("${base}leanix/$modelId/graph/semantic")

        assertTrue(model.contains(node(diagramId, appId), RDF.TYPE, vis("ArchNode"), views))
        assertTrue(model.contains(view(diagramId), RDF.TYPE, core("View"), semantic))
    }

    // ── What is deliberately not invented ───────────────────────────────────────

    @Test
    fun `no connector is emitted, because nothing says which relationship a line stands for`() {
        val model = convert(diagrams = diagramExport())

        assertTrue(
            model.filter(null, RDF.TYPE, vis("Link")).isEmpty(),
            "two fact sheets can be joined by lmm:Uses and lmm:Crud at once, so choosing " +
                "would draw an arrow nobody drew",
        )
        assertTrue(model.filter(null, vis("archRelationship"), null).isEmpty())
    }

    @Test
    fun `no geometry is emitted, because a coordinate moves whenever somebody nudges a box`() {
        val model = convert(diagrams = diagramExport())

        for (local in listOf("bounds-x", "bounds-y", "bounds-w", "bounds-h")) {
            assertTrue(model.filter(null, vis(local), null).isEmpty(), "unexpected $local")
        }
    }

    @Test
    fun `no viewpoint is claimed unless one was declared`() {
        val model = convert(diagrams = diagramExport())

        assertTrue(
            model.filter(null, core("viewConformsToViewpoint"), null).isEmpty(),
            "lmmvp:ApplicationPortfolio and lmmvp:CapabilityMap declare identical concept sets, so no " +
                "examination of a canvas can pick between them. Silence is the honest answer.",
        )
    }

    // ── The declared viewpoint ──────────────────────────────────────────────────

    @Test
    fun `a viewpoint declared in the index reaches the view`() {
        val model = convert(
            diagrams = diagramExport(),
            diagramIndex = index(
                """
                diagrams:
                  - id: $diagramId
                    viewpoint: CapabilityMap
                    status: publish
                """,
            ),
        )

        assertTrue(
            model.contains(
                view(diagramId), core("viewConformsToViewpoint"), vf.createIRI(lmmvp, "CapabilityMap"),
            ),
        )
        assertTrue(
            model.contains(
                view(diagramId),
                vf.createIRI("http://www.w3.org/ns/adms#status"),
                vf.createIRI("http://purl.org/adms/status/Completed"),
            ),
            "the lifecycle state lands beside the other per-diagram editorial facts",
        )
    }

    @Test
    fun `an unpublished viewpoint name is refused rather than minted`() {
        val reported = mutableListOf<String>()
        val model = convert(
            diagrams = diagramExport(),
            diagramIndex = index(
                """
                diagrams:
                  - id: $diagramId
                    viewpoint: PaymentsFlow
                """,
            ),
            report = { reported += it },
        )

        assertTrue(
            model.filter(null, core("viewConformsToViewpoint"), null).isEmpty(),
            "lmmvp: is a published namespace this converter reads and does not own, so an undeclared " +
                "term in it is one a reader cannot dereference",
        )
        val message = reported.single { it.contains("PaymentsFlow") }
        assertTrue(message.contains("CapabilityMap"), "the published set is named: $message")
        assertTrue(message.contains("full IRI"), "and so is the way to use your own: $message")
    }

    @Test
    fun `an absolute IRI is used as written, so a team can name its own viewpoint`() {
        val model = convert(
            diagrams = diagramExport(),
            diagramIndex = index(
                """
                diagrams:
                  - id: $diagramId
                    viewpoint: https://example.org/viewpoints#PaymentsFlow
                """,
            ),
        )

        assertTrue(
            model.contains(
                view(diagramId),
                core("viewConformsToViewpoint"),
                vf.createIRI("https://example.org/viewpoints#PaymentsFlow"),
            ),
        )
    }

    @Test
    fun `a bare name resolves against a custom viewpoint namespace without being checked`() {
        val model = convert(
            diagrams = diagramExport(),
            diagramIndex = index(
                """
                diagrams:
                  - id: $diagramId
                    viewpoint: PaymentsFlow
                """,
            ),
            nsViewpoints = "https://example.org/viewpoints#",
        )

        assertTrue(
            model.contains(
                view(diagramId),
                core("viewConformsToViewpoint"),
                vf.createIRI("https://example.org/viewpoints#PaymentsFlow"),
            ),
            "the published set only governs the published namespace",
        )
    }

    @Test
    fun `the index title wins over the workspace name`() {
        val model = convert(
            diagrams = diagramExport(),
            diagramIndex = index(
                """
                diagrams:
                  - id: $diagramId
                    title: Payment flows, for the board
                """,
            ),
        )

        assertEquals(
            listOf("Payment flows, for the board"),
            model.filter(view(diagramId), SKOS.PREF_LABEL, null).objects().map { it.stringValue() },
            "renaming a diagram for publication should not mean renaming it upstream",
        )
    }

    @Test
    fun `a misspelled status fails the run rather than publishing a draft`() {
        val failure = runCatching {
            convert(
                diagrams = diagramExport(),
                diagramIndex = index(
                    """
                    diagrams:
                      - id: $diagramId
                        status: publsh
                    """,
                ),
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException, "got $failure")
        assertTrue(failure.message!!.contains("publsh"), failure.message)
    }

    // ── What the run says about gaps ─────────────────────────────────────────────

    @Test
    fun `a diagram with no members is reported, since empty and unreadable look identical`() {
        val reported = mutableListOf<String>()
        convert(diagrams = diagramExport(), report = { reported += it })

        val message = reported.single { it.contains("reference no fact sheet") }
        assertTrue(message.contains("1 of 2"), message)
        assertTrue(
            message.contains("--retain-state"),
            "and it says how to tell which of the two it is: $message",
        )
    }

    @Test
    fun `a member outside the pulled scope still gets a node, and is reported`() {
        val reported = mutableListOf<String>()
        val model = convert(
            diagrams = diagramExport(members = "\"$appId\", \"$orgId\""),
            report = { reported += it },
        )

        assertTrue(
            model.contains(node(diagramId, orgId), vis("archElement"), element(orgId)),
            "the IRI that fact sheet would have is minted anyway — the id is stable, so widening the " +
                "pull joins the two sides without any address moving",
        )
        assertTrue(
            model.filter(element(orgId), RDF.TYPE, null).isEmpty(),
            "and until then nothing describes it, which is the honest state of the graph",
        )
        val message = reported.single { it.contains("not in the inventory export") }
        assertTrue(message.contains(orgId), message)
    }

    @Test
    fun `an index entry for a diagram that no longer exists is reported, not applied`() {
        val reported = mutableListOf<String>()
        val model = convert(
            diagrams = diagramExport(),
            diagramIndex = index(
                """
                diagrams:
                  - id: d1000000-0000-4000-8000-00000000dead
                    viewpoint: CapabilityMap
                """,
            ),
            report = { reported += it },
        )

        assertEquals(
            2, model.filter(null, RDF.TYPE, core("View")).subjects().size,
            "no view is conjured for an id the export does not contain",
        )
        assertTrue(reported.any { it.contains("does not contain") }, reported.toString())
    }

    // ── Reading the export ──────────────────────────────────────────────────────

    @Test
    fun `a diagram export from a newer format is refused rather than misread`() {
        val newer = File.createTempFile("leanix-diagrams-v2", ".json").apply {
            writeText("""{ "leanixDiagramExport": "v2", "diagrams": [] }""")
            deleteOnExit()
        }
        val failure = runCatching { LeanIxDiagramParser().parse(newer) }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("v2"), failure.message)
    }

    @Test
    fun `a fact sheet id differing only in case still finds its element`() {
        val model = convert(diagrams = diagramExport(members = "\"${appId.uppercase()}\""))

        assertTrue(
            model.contains(node(diagramId, appId), vis("archElement"), element(appId)),
            "a reference that differs from an element id only in case would otherwise silently miss",
        )
    }

    @Test
    fun `an empty diagram export emits no view and does not fail`() {
        val empty = File.createTempFile("leanix-diagrams-empty", ".json").apply {
            writeText("""{ "leanixDiagramExport": "v1", "diagrams": [] }""")
            deleteOnExit()
        }
        val model = convert(diagrams = empty)

        assertTrue(model.filter(null, RDF.TYPE, core("View")).isEmpty())
        assertNull(LeanIxDiagramParser().parse(empty).exportedAt)
    }
}
