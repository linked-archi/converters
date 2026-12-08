package archi.linked.converter.core

import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The IRIs [IriMinting] mints, in the layout every Linked.Archi tool mints (DD-41,
 * https://meta.linked.archi/docs/guide/iri-minting/), and what the converters refuse or state with them.
 */
class IriLayoutTest {

    private val vf = SimpleValueFactory.getInstance()
    private val mint = IriMinting(vf, "https://example.org/la/", "bpmn", "order-domain")
    private val ns = "https://example.org/la/bpmn/order-domain/"

    @Test
    fun `the model is {ns}model, in the namespace it states`() {
        assertEquals(ns, mint.namespace())
        assertEquals("${ns}model", mint.modelIri().stringValue())
        assertEquals("${ns}graph/model", mint.modelGraphIri().stringValue())
        // Its IRI before DD-41, which every run aliases to it.
        assertEquals("https://example.org/la/bpmn/order-domain", mint.legacyModelIri().stringValue())
    }

    @Test
    fun `a resource is {ns}{kind}{id}, a compound identity keeping its slashes`() {
        assertEquals("${ns}element/Task_1", mint.elementIri("Task_1").stringValue())
        assertEquals("${ns}relationship/Flow_1", mint.relationshipIri("Flow_1").stringValue())
        assertEquals("${ns}view/order-flow", mint.viewIri("order-flow").stringValue())
        assertEquals("${ns}decision/0007", mint.decisionIri("0007").stringValue())
        assertEquals("${ns}stakeholder/owner-example.org", mint.stakeholderIri("owner-example.org").stringValue())
        assertEquals("${ns}element/component/default/payments", mint.elementIri("component/default/payments").stringValue())
    }

    @Test
    fun `an id that is not a plain path segment is percent-encoded, and only then`() {
        assertEquals("${ns}view/System%20Context", mint.viewIri("System Context").stringValue())
        assertEquals("${ns}element/a%23b", mint.elementIri("a#b").stringValue())
        // Plain ones keep their form, so the IRIs converters wrote before do not move.
        assertEquals("${ns}element/id-1a2b_c.d~e", mint.elementIri("id-1a2b_c.d~e").stringValue())
        assertEquals("${ns}element/Größe", mint.elementIri("Größe").stringValue())
    }

    @Test
    fun `a node and a link are named in their view's IRI, whatever its form`() {
        val view = mint.viewIri("order-flow")
        assertEquals("${ns}view/order-flow#node-Shape_1", mint.nodeIri(view, "Shape_1").stringValue())
        assertEquals("${ns}view/order-flow#link-Edge 1".replace(" ", "%20"), mint.linkIri(view, "Edge 1").stringValue())
        // A BPMN collaboration diagram whose view is its process.
        val process = mint.elementIri("Process_1")
        assertEquals("${ns}element/Process_1#node-Shape_1", mint.nodeIri(process, "Shape_1").stringValue())
        // An IRI holds one '#', so a shape cannot be named in an IRI that already has one.
        assertThrows<IllegalArgumentException> { mint.nodeIri(vf.createIRI("${ns}view/v#x"), "n") }
    }

    @Test
    fun `the root folder has a name of its own, below which nothing else is named`() {
        assertEquals("${ns}folder/am-root", mint.folderIri("bpmn", "order-domain").stringValue())
        assertEquals("${ns}folder/Elements", mint.folderIri("bpmn", "order-domain", "Elements").stringValue())
        assertTrue(!mint.folderIri("bpmn", "order-domain", "Elements").stringValue().startsWith(mint.folderIri("bpmn", "order-domain").stringValue()))
    }

    @Test
    fun `a documentation section is named by its file, one without a file by its position`() {
        assertEquals("${ns}documentation/workspace/01-overview.md", mint.documentationIri("workspace", "01-overview.md", 1).stringValue())
        assertEquals("${ns}documentation/2/1", mint.documentationIri("2", null, 1).stringValue())
        assertEquals("${ns}documentation/2/design%20notes.md", mint.documentationIri("2", "design notes.md", 3).stringValue())
    }

    @ParameterizedTest
    @ValueSource(strings = ["urn:example:models", "file:///tmp/models/", "https://example.org/la#", "https://example.org/la/?x=1", "relative/path/"])
    fun `a base under which a shape could not be named, or a page served, is refused`(base: String) {
        assertThrows<IllegalArgumentException> { UriUtil.normalizeBase(base) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["https://example.org/la/", "http://example.org/la", "HTTPS://Example.org/"])
    fun `an https or http base is taken, with its slash`(base: String) {
        assertTrue(UriUtil.normalizeBase(base).endsWith("/"))
    }

    @Test
    fun `two shapes of one view with one IRI fail the conversion, naming both`() {
        val shapes = ShapeRegistry()
        val node = mint.nodeIri(mint.viewIri("v"), "A")
        shapes.claim(node, "element 'A', entry 1")
        shapes.claim(node, "element 'A', entry 1")    // the same shape, read again from another file
        val e = assertThrows<IllegalArgumentException> { shapes.claim(node, "element 'A', entry 2") }
        assertTrue("entry 1" in e.message!! && "entry 2" in e.message!!, e.message)
    }

    @Test
    fun `the model states its namespace, and its IRI before the layout is replaced by it`() {
        val modelGraph = mint.modelGraphIri()
        val provenance = mint.provenanceGraphIri()
        val model = ModelIdentity.statements(mint, modelGraph, provenance)
        val vann = "http://purl.org/vocab/vann/"
        assertTrue(model.contains(mint.modelIri(), vf.createIRI(vann, "preferredNamespaceUri"), vf.createLiteral(ns), modelGraph))
        assertTrue(model.contains(mint.modelIri(), vf.createIRI(vann, "preferredNamespacePrefix"), vf.createLiteral("m"), modelGraph))
        assertTrue(model.contains(mint.legacyModelIri(), vf.createIRI("http://www.w3.org/2002/07/owl#sameAs"), mint.modelIri(), provenance))
        assertTrue(model.contains(mint.modelIri(), vf.createIRI("http://purl.org/dc/terms/replaces"), mint.legacyModelIri(), provenance))
    }
}
