package archi.linked.converter.plantuml

import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.extension.ExtensionAssertion
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * Extension data on PlantUML elements, by both routes.
 *
 * PlantUML has no extension point of its own, so there are two ways in and they are additive: the
 * source file's `'!la-` comments, for whoever owns the diagram, and the diagram index, for whoever
 * owns the pipeline.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PumlExtensionDataTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "orders"

    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val arch = "https://meta.linked.archi/core#"
    private val owlSameAs = "http://www.w3.org/2002/07/owl#sameAs"
    private val kg = "https://example.org/graph/"
    private val archi = "https://example.org/archimate/"
    private val leanix = "https://leanix.example.com/factsheet/"
    private val vocab = "https://example.org/vocab#"

    private fun element(id: String): IRI = vf.createIRI("${baseIri}plantuml/$modelId/element/$id")

    private fun convert(
        emitExtensionData: Boolean = true,
        metadata: ModelMetadata? = null,
        nsGlobalId: String? = null,
        warn: (String) -> Unit = {},
    ): Model {
        val source = File(javaClass.classLoader.getResource("annotated-flow.puml")!!.toURI())
        val puml = PlantUmlParser().parse(source, modelId, modelId)
        val annotations =
            if (emitExtensionData) InFileAnnotations.read(source, warn) else InFileAnnotations.NONE
        return LinkedArchiEmitter(warn).emit(
            puml,
            ConversionOptions(
                inputFile = source, baseIri = baseIri, modelId = modelId,
                emitExtensionData = emitExtensionData, annotations = annotations,
                metadata = metadata, nsGlobalId = nsGlobalId,
            ),
        )
    }

    private lateinit var mapped: Model
    private lateinit var warnings: List<String>

    /** Output from the in-file route alone, and the warnings that run produced. */
    @BeforeAll
    fun convertOnce() {
        val collected = mutableListOf<String>()
        mapped = convert(warn = { collected += it })
        warnings = collected
    }

    private fun warnedAbout(vararg fragments: String) =
        warnings.any { w -> fragments.all { w.contains(it) } }

    // ─── The in-file comment route ────────────────────────────────────────────

    @Test
    fun `a comment declares a link, with prefixes from the same file`() {
        assertTrue(
            mapped.contains(element("OrderService"), vf.createIRI(am, "realizes"), vf.createIRI(kg, "CAP-OrderManagement")),
            "'!la-link should resolve am: and kg: from the '!la-prefix declarations",
        )
    }

    @Test
    fun `identity is an ordinary predicate here too`() {
        assertTrue(
            mapped.contains(element("OrderService"), vf.createIRI(owlSameAs), vf.createIRI(archi, "id-abc123-OrderService")),
            "owl:sameAs needs no special mechanism",
        )
    }

    @Test
    fun `data becomes a literal, and may contain spaces`() {
        assertTrue(
            mapped.contains(element("OrderService"), vf.createIRI(vocab, "costCentre"), vf.createLiteral("CC-4711")),
            "a cost centre has no published term, which is what '!la-data is for",
        )
        assertTrue(
            mapped.contains(element("OrderService"), vf.createIRI(vocab, "owner"), vf.createLiteral("Reference Data Team")),
            "the value is the rest of the line, so spaces need no quoting",
        )
    }

    @Test
    fun `direction Backward writes only the inverse triple`() {
        // am:serves runs from the application, so the triple reads from the application.
        val serves = vf.createIRI(am, "serves")
        val app = vf.createIRI(leanix, "APP-payments")
        assertTrue(mapped.contains(app, serves, element("PayGw")), "inverse triple")
        assertFalse(mapped.contains(element("PayGw"), serves, app), "forward triple absent")
    }

    // ─── Naming an element two ways ───────────────────────────────────────────
    //
    // `class "Payment Gateway" as PayGw` is referred to as PayGw and minted as PayGw, so the
    // identifier an author writes in the source is the one that appears in the IRI. The display
    // name resolves too, because it is what a reader of the diagram sees.

    @Test
    fun `an element resolves by its source identifier`() {
        assertTrue(
            mapped.contains(null, vf.createIRI(am, "serves"), element("PayGw")),
            "PayGw should resolve to the element minted from it",
        )
    }

    @Test
    fun `an element resolves by its quoted display name`() {
        assertTrue(
            mapped.contains(element("PayGw"), vf.createIRI(arch, "refines"), vf.createIRI(kg, "CAP-Payments")),
            "\"Payment Gateway\" should resolve to the same element as PayGw",
        )
    }

    // ─── Defects the fixture contains on purpose ──────────────────────────────

    @Test
    fun `an undeclared prefix on a predicate skips the statement and reports it`() {
        assertTrue(
            mapped.filter(element("Ledger"), null, null).none { it.predicate.localName == "related" },
            "a predicate must be an IRI, so an unresolvable one has no fallback",
        )
        assertTrue(warnedAbout("skos", "not declared"), "should name the prefix, was $warnings")
    }

    @Test
    fun `an annotation naming no element is reported with the name it used`() {
        assertTrue(
            warnedAbout("Nowhere", "no element"),
            "the failure mode of any route that refers rather than contains, was $warnings",
        )
    }

    @Test
    fun `the origin in a warning names the file and line to edit`() {
        assertTrue(warnedAbout("annotated-flow.puml:"), "was $warnings")
    }

    // ─── The index route ──────────────────────────────────────────────────────

    @Test
    fun `the index can annotate an element without touching the source file`() {
        val model = convert(
            metadata = ModelMetadata(
                modelId = modelId, fileName = "annotated-flow.puml",
                prefixes = mapOf("am" to am, "kg" to kg),
                assertions = listOf(
                    ExtensionAssertion.of(
                        subject = "Ledger", predicate = "am:realizes",
                        target = "kg:CAP-Accounting", origin = "diagram-index.yaml",
                    ),
                ),
            ),
        )
        assertTrue(
            model.contains(element("Ledger"), vf.createIRI(am, "realizes"), vf.createIRI(kg, "CAP-Accounting")),
            "an index assertion should reach the graph like an in-file one",
        )
    }

    @Test
    fun `both routes apply at once, because different people own them`() {
        val model = convert(
            metadata = ModelMetadata(
                modelId = modelId, fileName = "annotated-flow.puml",
                prefixes = mapOf("arch" to arch, "kg" to kg),
                assertions = listOf(
                    ExtensionAssertion.of(
                        subject = "OrderService", predicate = "arch:partOf",
                        target = "kg:CAP-Commerce", origin = "diagram-index.yaml",
                    ),
                ),
            ),
        )
        assertTrue(
            model.contains(element("OrderService"), vf.createIRI(arch, "partOf"), vf.createIRI(kg, "CAP-Commerce")),
            "the index statement",
        )
        assertTrue(
            model.contains(element("OrderService"), vf.createIRI(am, "realizes"), vf.createIRI(kg, "CAP-OrderManagement")),
            "and the in-file statement, unaffected",
        )
    }

    @Test
    fun `the source file wins when both declare the same prefix`() {
        // The file is the more specific statement, and its author can see it.
        val model = convert(
            metadata = ModelMetadata(
                modelId = modelId, fileName = "annotated-flow.puml",
                prefixes = mapOf("kg" to "https://elsewhere.example.org/"),
            ),
        )
        assertTrue(
            model.contains(element("OrderService"), vf.createIRI(am, "realizes"), vf.createIRI(kg, "CAP-OrderManagement")),
            "the in-file kg: declaration should win over the index's",
        )
    }

    // ─── The gate ─────────────────────────────────────────────────────────────

    @Test
    fun `nothing is mapped unless asked for`() {
        val model = convert(emitExtensionData = false)
        assertTrue(
            model.predicates().none { it.namespace == am || it.namespace == vocab },
            "extension mapping is opt-in, so the default output must be unchanged",
        )
        assertEquals(
            0,
            model.objects().filterIsInstance<IRI>().count { it.namespace == kg || it.namespace == leanix },
            "no external reference should appear without --emit-extension-data",
        )
    }

    @Test
    fun `mapping reports exactly the defects the fixture contains`() {
        assertEquals(2, warnings.size, "unexpected warnings, was $warnings")
        assertTrue(warnedAbout("skos"), "the undeclared prefix")
        assertTrue(warnedAbout("Nowhere"), "the unmatched subject")
    }
}
