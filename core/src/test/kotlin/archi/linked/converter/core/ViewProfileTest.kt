package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What each output profile keeps and what it drops.
 *
 * The fixture is a two-graph model shaped like real converter output: an element and a diagram in the
 * semantic graph, and the diagram's node with bounds, a style and a bendpoint list in the views graph.
 * Folder membership is stated from both ends, since that pairing is what the profiles have to keep
 * intact — removing a diagram without the folder entry that lists it would leave the graph half
 * asserting a containment, the exact fault the named-graph alignment work removed.
 */
class ViewProfileTest {

    private val vf = SimpleValueFactory.getInstance()
    private val core = "https://meta.linked.archi/core#"
    private val vis = "https://meta.linked.archi/core-vis#"

    private val gSem = vf.createIRI("https://example.org/la/plantuml/shop/graph/semantic")
    private val gViews = vf.createIRI("https://example.org/la/plantuml/shop/graph/views")
    private val gProv = vf.createIRI("https://example.org/la/plantuml/shop/graph/provenance")

    private val model = vf.createIRI("https://example.org/la/plantuml/shop")
    private val element = vf.createIRI("https://example.org/la/plantuml/shop/element/Warehouse")
    private val view = vf.createIRI("https://example.org/la/plantuml/shop/view/inventory")
    private val viewsFolder = vf.createIRI("https://example.org/la/plantuml/shop/folder/Views")
    private val node = vf.createIRI("https://example.org/la/plantuml/shop/view/inventory#node-Warehouse")
    private val link = vf.createIRI("https://example.org/la/plantuml/shop/view/inventory#link-L1")

    private fun c(local: String) = vf.createIRI(core, local)
    private fun v(local: String) = vf.createIRI(vis, local)

    private fun fixture(): Model {
        val m = LinkedHashModel()
        // ── semantic ──
        m.add(model, RDF.TYPE, c("Model"), gSem)
        m.add(element, RDF.TYPE, c("Element"), gSem)
        m.add(element, SKOS.PREF_LABEL, vf.createLiteral("Warehouse"), gSem)
        m.add(view, RDF.TYPE, c("View"), gSem)
        m.add(view, RDF.TYPE, c("Diagram"), gSem)
        m.add(view, SKOS.NOTATION, vf.createLiteral("inventory"), gSem)
        m.add(view, DCTERMS.IS_PART_OF, viewsFolder, gSem)
        m.add(viewsFolder, RDF.TYPE, c("Folder"), gSem)
        // folder membership, stated from the folder's end as an ordered list item
        val li = vf.createBNode()
        m.add(viewsFolder, vf.createIRI("https://schema.org/itemListElement"), li, gSem)
        m.add(li, RDF.TYPE, vf.createIRI("https://schema.org/ListItem"), gSem)
        m.add(li, vf.createIRI("https://schema.org/position"), vf.createLiteral(1), gSem)
        m.add(li, vf.createIRI("https://schema.org/item"), view, gSem)
        // ── views ──
        m.add(node, RDF.TYPE, v("ArchNode"), gViews)
        m.add(node, v("view"), view, gViews)
        m.add(node, v("archElement"), element, gViews)
        m.add(node, v("bounds-x"), vf.createLiteral(10.0), gViews)
        m.add(node, v("bounds-y"), vf.createLiteral(20.0), gViews)
        val style = vf.createBNode()
        m.add(node, v("style"), style, gViews)
        m.add(style, RDF.TYPE, v("Style"), gViews)
        m.add(style, v("fillColor"), vf.createLiteral("#fff"), gViews)
        m.add(link, RDF.TYPE, v("Link"), gViews)
        m.add(link, v("view"), view, gViews)
        m.add(link, v("source"), node, gViews)
        // a bendpoint list: Link -points-> cell -first-> Point, -rest-> nil
        val cell = vf.createBNode()
        val point = vf.createIRI("https://example.org/la/plantuml/shop/view/inventory#link-L1-point-0")
        m.add(link, v("points"), cell, gViews)
        m.add(cell, RDF.FIRST, point, gViews)
        m.add(cell, RDF.REST, RDF.NIL, gViews)
        m.add(point, RDF.TYPE, v("Point"), gViews)
        m.add(point, v("point-x"), vf.createLiteral(1.0), gViews)
        // ── provenance ──
        m.add(model, DCTERMS.SOURCE, vf.createLiteral("shop.puml"), gProv)
        return m
    }

    private fun apply(p: ViewProfile) = p.apply(fixture(), core, vis)

    // ── FULL ──────────────────────────────────────────────────────────────────

    @Test
    fun `full changes nothing and does not copy`() {
        val f = fixture()
        val out = ViewProfile.FULL.apply(f, core, vis)
        assertEquals(f.size, out.size)
        assertFalse(ViewProfile.FULL.isFiltering)
    }

    // ── NO_GEOMETRY ───────────────────────────────────────────────────────────

    @Test
    fun `no-geometry keeps the diagram and what is on it`() {
        val out = apply(ViewProfile.NO_GEOMETRY)
        assertTrue(out.contains(view, RDF.TYPE, c("View"), gSem), "the diagram stays")
        assertTrue(out.contains(node, RDF.TYPE, v("ArchNode"), gViews), "its node stays")
        assertTrue(out.contains(node, v("view"), view, gViews), "which view the node is on stays")
        assertTrue(out.contains(node, v("archElement"), element, gViews), "what it depicts stays")
        assertTrue(out.contains(link, v("source"), node, gViews), "link endpoints stay")
    }

    @Test
    fun `no-geometry drops coordinates, styles and bendpoints entirely`() {
        val out = apply(ViewProfile.NO_GEOMETRY)
        for (p in listOf("bounds-x", "bounds-y", "point-x", "points", "style", "fillColor")) {
            assertTrue(out.filter(null, v(p), null).isEmpty(), "archvis:$p should be gone")
        }
        assertTrue(out.filter(null, RDF.TYPE, v("Style")).isEmpty(), "the Style node should be gone")
        assertTrue(out.filter(null, RDF.TYPE, v("Point")).isEmpty(), "the Point should be gone")
        // The rdf:List cell existed only to thread the bendpoints; leaving it would strand a
        // fragment nothing references.
        assertTrue(out.filter(null, RDF.FIRST, null).isEmpty(), "the list cell should be gone")
        assertTrue(out.filter(null, RDF.REST, null).isEmpty(), "the list cell should be gone")
    }

    @Test
    fun `no-geometry drops a route and a style named with IRIs, as the converters write them`() {
        // PartIri's names: `{node}-style`, cells `{link}-points-{i}`, points `{link}-point-{i}` — here
        // untyped, as BPMN's are, so only the walk along the list can find them.
        val m = LinkedHashModel()
        m.add(element, RDF.TYPE, c("Element"), gSem)
        m.add(node, RDF.TYPE, v("ArchNode"), gViews)
        m.add(node, v("archElement"), element, gViews)
        val style = PartIri.style(node)
        m.add(node, v("style"), style, gViews)
        m.add(style, v("fillColor"), vf.createLiteral("#fff"), gViews)
        m.add(link, RDF.TYPE, v("Link"), gViews)
        m.add(link, v("source"), node, gViews)
        m.add(link, v("points"), PartIri.routeCell(link, 0), gViews)
        for (i in 0..2) {
            val point = PartIri.routePoint(link, i)
            m.add(PartIri.routeCell(link, i), RDF.FIRST, point, gViews)
            m.add(PartIri.routeCell(link, i), RDF.REST, if (i < 2) PartIri.routeCell(link, i + 1) else RDF.NIL, gViews)
            m.add(point, v("point-x"), vf.createLiteral(i.toDouble()), gViews)
            m.add(point, v("point-y"), vf.createLiteral(i.toDouble()), gViews)
        }

        val out = ViewProfile.NO_GEOMETRY.apply(m, core, vis)

        assertTrue(out.filter(null, RDF.FIRST, null).isEmpty(), "every cell's rdf:first should be gone")
        assertTrue(out.filter(null, RDF.REST, null).isEmpty(), "every cell's rdf:rest should be gone")
        assertTrue(out.filter(style, null, null).isEmpty(), "the style should be gone")
        val left = out.subjects().map { it.stringValue() }.filter { it.contains("-points-") || it.contains("-point-") }
        assertTrue(left.isEmpty(), "nothing of the route should be left, was $left")
        // The walk stays inside the route: what the drawing shows is still there.
        assertTrue(out.contains(element, RDF.TYPE, c("Element"), gSem), "the element stays")
        assertTrue(out.contains(node, v("archElement"), element, gViews), "the node stays")
        assertTrue(out.contains(link, v("source"), node, gViews), "the link stays")
    }

    // ── NO_VIEWS ──────────────────────────────────────────────────────────────

    @Test
    fun `no-views removes the views graph but keeps the diagram nameable`() {
        val out = apply(ViewProfile.NO_VIEWS)
        assertTrue(out.filter(null, null, null, gViews).isEmpty(), "the views graph should be empty")
        assertTrue(out.contains(view, RDF.TYPE, c("View"), gSem), "the diagram stays")
        assertTrue(out.contains(view, SKOS.NOTATION, vf.createLiteral("inventory"), gSem))
        assertTrue(out.contains(element, RDF.TYPE, c("Element"), gSem), "model content untouched")
        assertTrue(out.contains(model, DCTERMS.SOURCE, vf.createLiteral("shop.puml"), gProv), "provenance stays")
    }

    // ── NO_DIAGRAMS ───────────────────────────────────────────────────────────

    @Test
    fun `no-diagrams removes the views graph and every diagram`() {
        val out = apply(ViewProfile.NO_DIAGRAMS)
        assertTrue(out.filter(null, null, null, gViews).isEmpty(), "the views graph should be empty")
        assertTrue(out.filter(view, null, null).isEmpty(), "nothing should be said about the diagram")
        assertTrue(out.filter(null, null, view).isEmpty(), "and nothing should point at it")
        assertTrue(out.filter(null, RDF.TYPE, c("View")).isEmpty(), "no arch:View should remain")
    }

    @Test
    fun `no-diagrams leaves no folder entry listing a diagram that is gone`() {
        val out = apply(ViewProfile.NO_DIAGRAMS)
        // The folder itself is structurally true and stays; what must not survive is a ListItem
        // pointing at a removed view, which would be a containment asserted from one end only.
        assertTrue(out.contains(viewsFolder, RDF.TYPE, c("Folder"), gSem), "the Views folder stays")
        val items = out.filter(null, vf.createIRI("https://schema.org/item"), null).objects()
        assertFalse(items.contains(view), "no list item should still name the removed diagram")
        assertTrue(
            out.filter(null, RDF.TYPE, vf.createIRI("https://schema.org/ListItem")).isEmpty(),
            "the orphaned ListItem node should be gone, not left dangling",
        )
    }

    @Test
    fun `no-diagrams keeps the architecture intact`() {
        val out = apply(ViewProfile.NO_DIAGRAMS)
        assertTrue(out.contains(element, RDF.TYPE, c("Element"), gSem))
        assertTrue(out.contains(element, SKOS.PREF_LABEL, vf.createLiteral("Warehouse"), gSem))
        assertTrue(out.contains(model, RDF.TYPE, c("Model"), gSem))
        assertTrue(out.contains(model, DCTERMS.SOURCE, vf.createLiteral("shop.puml"), gProv))
    }

    // ── Mechanics ─────────────────────────────────────────────────────────────

    @Test
    fun `filtering does not mutate the model it was given`() {
        // Several artifacts are written from one conversion, so a profile that edited the source
        // would corrupt every artifact after it.
        val f = fixture()
        val before = f.size
        ViewProfile.NO_DIAGRAMS.apply(f, core, vis)
        assertEquals(before, f.size, "the source model must be left alone")
    }

    @Test
    fun `the views graph is found by suffix, so several models in one output all match`() {
        val f = fixture()
        f.add(
            vf.createIRI("https://example.org/la/plantuml/other/view/x/node/y"),
            RDF.TYPE, v("ArchNode"),
            vf.createIRI("https://example.org/la/plantuml/other/graph/views"),
        )
        assertEquals(2, ViewProfile.viewsContextsOf(f).size)
        val out = ViewProfile.NO_VIEWS.apply(f, core, vis)
        assertTrue(out.filter(null, RDF.TYPE, v("ArchNode")).isEmpty(), "both views graphs should go")
    }

    @Test
    fun `profile tokens round-trip`() {
        ViewProfile.entries.forEach { assertEquals(it, ViewProfile.fromString(it.id)) }
        assertEquals(null, ViewProfile.fromString("no-such-profile"))
    }
}
