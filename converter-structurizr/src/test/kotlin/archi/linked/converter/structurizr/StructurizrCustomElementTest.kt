package archi.linked.converter.structurizr

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A custom element reaches the graph, and says what it is without claiming a class nobody published.
 *
 * `model.customElements[]` — the DSL's `element` keyword — was not read at all: the key did not appear
 * anywhere in the module, so an author who modelled an S3 bucket or a compliance obligation as a custom
 * element contributed nothing for it and got no warning. Custom views were unread for the same reason,
 * which meant the one place those elements can be drawn was missing too.
 *
 * The typing is the whole design question. Structurizr documents a custom element as one that "sits
 * outside of the C4 model", so no `c4:` class is right and the deployment extension does not reach it.
 * Nothing is invented: `c4:` and `structurizr:` are published documents this converter reads and does
 * not own, and unlike LeanIX — which can fall back to the published `lmm:FactSheet` root — C4 declares
 * no root class to fall back to. So the element keeps the core classes, its own token goes on
 * `dct:type`, and the run says so. See issue 8 in `todo/UPSTREAM-ISSUES-meta.md`. Its relationships are
 * the core's Association, because C4's Using relates C4's elements only.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StructurizrCustomElementTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val c4 = StructurizrVocabulary.NS_C4
    private val structurizr = StructurizrVocabulary.NS_STRUCTURIZR
    private val dct = "http://purl.org/dc/terms/"
    private val base = "https://test.linked.archi/"
    private val modelId = "sundeals"

    private lateinit var fixture: File
    private lateinit var model: Model
    private lateinit var parsed: StructurizrModel
    private val reports = mutableListOf<String>()

    @BeforeAll
    fun convert() {
        fixture = File(javaClass.classLoader.getResource("workspace-custom-elements.json")!!.toURI())
        parsed = StructurizrParser { reports.add(it) }.parse(fixture, modelId)
        model = LinkedArchiEmitter { reports.add(it) }.emit(
            parsed,
            ConversionOptions(
                inputFile = fixture, baseIri = base, modelId = modelId,
                emitDirectRelTriples = true,
            ),
        )
    }

    private fun element(id: String) = vf.createIRI("${base}c4/$modelId/element/$id")
    private fun relationship(id: String) = vf.createIRI("${base}c4/$modelId/relationship/$id")
    private val association = vf.createIRI(arch, "Association")
    private val associatedWith = vf.createIRI(arch, "associatedWith")
    private val using = vf.createIRI(c4, "Using")
    private fun typesOf(id: String) =
        model.filter(element(id), RDF.TYPE, null).map { it.`object`.stringValue() }.sorted()

    /** They are read at all — the regression this class is named for. */
    @Test
    fun `custom elements are parsed`() {
        assertEquals(
            listOf("30", "31", "32"),
            parsed.elements.filter { it.type == C4ElementType.CUSTOM }.map { it.id }.sorted(),
            "the two with a metadata token and the one without",
        )
        assertEquals(
            listOf("Compliance", "Infrastructure"),
            parsed.elements.mapNotNull { it.metadata }.sorted(),
        )
    }

    /**
     * `metadata` is read only for a custom element.
     *
     * It is the type token here, so reading it off every element would let an unrelated `metadata` key
     * on some other kind silently become one.
     */
    @Test
    fun `metadata is not read from other element kinds`() {
        assertTrue(
            parsed.elements.filter { it.type != C4ElementType.CUSTOM }.all { it.metadata == null },
            "was ${parsed.elements.filter { it.metadata != null }.map { it.id to it.type }}",
        )
    }

    /**
     * The core classes and nothing borrowed from C4.
     *
     * The failure mode being guarded against is the one the deployment half already had: a class picked
     * because it was nearby rather than because it was true. `c4:SoftwareSystem` is the obvious wrong
     * answer for a custom element and it would validate, which is what makes it worth asserting against.
     */
    @Test
    fun `a custom element carries the core classes and no C4 class`() {
        assertEquals(
            listOf("${arch}Element", "${arch}ModelConcept"),
            typesOf("30"),
            "no notation class, because none is published for a custom element",
        )
        for (local in listOf("Person", "SoftwareSystem", "Container", "Component")) {
            assertTrue(
                model.filter(element("30"), RDF.TYPE, vf.createIRI(c4, local)).isEmpty(),
                "a custom element is not a c4:$local",
            )
        }
        assertTrue(
            model.filter(element("30"), RDF.TYPE, vf.createIRI(structurizr, "DeploymentNode")).isEmpty(),
            "nor a deployment node",
        )
    }

    /** Nothing is minted into either published namespace. */
    @Test
    fun `no CustomElement class is invented`() {
        for (ns in listOf(c4, structurizr)) {
            assertTrue(
                model.filter(null, RDF.TYPE, vf.createIRI(ns, "CustomElement")).isEmpty(),
                "$ns is a published document this converter reads and does not own",
            )
        }
    }

    /** The author's own token survives, which is what makes the missing class recoverable. */
    @Test
    fun `the metadata token is kept on dct type`() {
        assertTrue(
            model.contains(element("30"), vf.createIRI(dct, "type"), vf.createLiteral("Infrastructure")),
            "was ${model.filter(element("30"), vf.createIRI(dct, "type"), null).objects()}",
        )
        assertTrue(
            model.contains(element("31"), vf.createIRI(dct, "type"), vf.createLiteral("Compliance")),
        )
        assertTrue(
            model.filter(element("32"), vf.createIRI(dct, "type"), null).isEmpty(),
            "a custom element with no metadata has no token to keep",
        )
    }

    /** The ordinary element facts still apply — it is an element, not a special case. */
    @Test
    fun `a custom element carries its label, description and authored tags`() {
        assertTrue(
            model.contains(
                element("30"),
                vf.createIRI("http://www.w3.org/2004/02/skos/core#prefLabel"),
                vf.createLiteral("Amazon S3", "en"),
            ),
        )
        assertTrue(
            model.contains(
                element("30"),
                vf.createIRI("http://www.w3.org/2004/02/skos/core#definition"),
                vf.createLiteral("Object storage for rendered offer documents."),
            ),
        )
        assertTrue(
            model.contains(
                element("30"),
                vf.createIRI("https://schema.org/keywords"),
                vf.createLiteral("Revenue Critical"),
            ),
            "the author's tag, with Structurizr's automatic 'Element' dropped",
        )
        assertTrue(
            model.contains(element("30"), vf.createIRI(dct, "identifier"), vf.createLiteral("objectStore")),
            "and its properties route exactly as any other element's do",
        )
    }

    /**
     * A relationship to or from a custom element is the core's Association, in either direction.
     *
     * C4's Using relates C4's elements, and `c4sh:UsingShape` lists the pairs it accepts, so a Using with
     * a custom end would fail it. The core's Association claims no more than that the two have to do
     * with each other (meta's DD-40), and the relationship keeps what the workspace says about it.
     */
    @Test
    fun `relationships to and from a custom element are core Associations`() {
        val fromCustom = relationship("40")
        assertTrue(model.contains(fromCustom, RDF.TYPE, association))
        assertTrue(model.filter(fromCustom, RDF.TYPE, using).isEmpty(), "and not a c4:Using")
        assertTrue(model.contains(fromCustom, vf.createIRI(arch, "source"), element("30")))
        assertTrue(model.contains(fromCustom, vf.createIRI(arch, "target"), element("31")))
        assertTrue(
            model.contains(element("30"), vf.createIRI(arch, "qualifiedAssociation"), fromCustom),
            "the qualified predicate is the Association's",
        )

        val toCustom = relationship("41")
        assertTrue(model.contains(toCustom, RDF.TYPE, association), "a container pointing at a custom element")
        assertTrue(model.contains(toCustom, vf.createIRI(arch, "source"), element("3")))
        assertTrue(model.contains(toCustom, vf.createIRI(arch, "target"), element("30")))
        assertTrue(
            model.contains(element("3"), associatedWith, element("30")),
            "and so is the direct triple",
        )
        assertTrue(
            model.contains(
                toCustom,
                vf.createIRI(RDF.NAMESPACE, "reifies"),
                vf.createTripleTerm(element("3"), associatedWith, element("30")),
            ),
            "which the resource reifies",
        )
        assertTrue(model.filter(element("3"), vf.createIRI(c4, "uses"), null).isEmpty(), "no c4:uses")
        assertTrue(
            model.contains(toCustom, vf.createIRI(c4, "technology"), vf.createLiteral("HTTPS")),
            "and the relationship keeps its technology",
        )
    }

    /** Every endpoint resolves to an element, which is the contract the core shapes check. */
    @Test
    fun `relationship endpoints all resolve`() {
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(model, arch)
        assertTrue(issues.isEmpty(), "Missing endpoints: ${issues.joinToString("; ")}")
    }

    /**
     * A custom view is read, and claims no viewpoint.
     *
     * Read because it is the only place a custom element can be drawn — supporting the elements without
     * it would put them in the graph with no diagram to appear on. It claims nothing because the
     * published C4 catalogue declares seven viewpoints and none of them is this: a custom view is by
     * definition not a C4 level.
     */
    @Test
    fun `a custom view is a view with no viewpoint`() {
        val view = vf.createIRI("${base}c4/$modelId/view/Landscape")
        assertTrue(model.contains(view, RDF.TYPE, vf.createIRI(arch, "View")))
        assertTrue(model.contains(view, RDF.TYPE, vf.createIRI(arch, "Diagram")))
        assertTrue(
            model.filter(view, vf.createIRI(arch, "viewConformsToViewpoint"), null).isEmpty(),
            "was ${model.filter(view, vf.createIRI(arch, "viewConformsToViewpoint"), null).objects()}",
        )

        val archvis = "https://meta.linked.archi/core-vis#"
        val onThisView = model.filter(null, vf.createIRI(archvis, "view"), view).subjects()
        val nodes = onThisView.filter { model.contains(it, RDF.TYPE, vf.createIRI(archvis, "ArchNode")) }
        assertEquals(3, nodes.size, "all three custom elements are on it, was $onThisView")

        val links = onThisView.filter { model.contains(it, RDF.TYPE, vf.createIRI(archvis, "Link")) }
        assertEquals(1, links.size, "and the edge between two of them is drawn")
    }

    /** The omission is named once, with the option that fixes it and both tokens. */
    @Test
    fun `unmapped custom element kinds are reported once`() {
        val message = reports.singleOrNull { it.contains("arch:Element with no C4 class") }
        assertTrue(message != null, "expected exactly one report, was $reports")
        assertTrue(message!!.contains("'Compliance'") && message.contains("'Infrastructure'"))
        assertTrue(
            message.contains("no 'metadata' token"),
            "the one without a token is a different fix, so it is called out separately",
        )
        assertTrue(message.contains("--type-mapping"), "and the message names the remedy")
        assertTrue(message.contains("'custom'"), "including the blanket key")
    }

    /** The Associations are named once, with the mappings that keep Using. */
    @Test
    fun `relationships written as Association are reported once`() {
        val message = reports.singleOrNull { it.contains("arch:Association") }
        assertTrue(message != null, "expected exactly one report, was $reports")
        for (id in listOf("40", "41")) {
            assertTrue(Regex("\\b$id\\b").containsMatchIn(message!!), "relationship $id is named, was $message")
        }
        assertTrue(message!!.contains("--type-mapping"), "and the message names the remedy")
        assertTrue(message.contains("'using'"), "including the relationship key")
    }

    /** No `_gen_` IRIs crept in with the new subjects. */
    @Test
    fun `no generated IRIs`() {
        val issues = ConversionVerifier.checkNoGeneratedIris(model)
        assertTrue(issues.isEmpty(), "Found _gen_ IRIs: $issues")
    }

    // ── --type-mapping, the route to giving a custom element a real class ──────────────────

    private fun emitWith(mapping: TypeMapping): Pair<Model, List<String>> {
        val out = mutableListOf<String>()
        val m = LinkedArchiEmitter { out.add(it) }.emit(
            parsed,
            ConversionOptions(
                inputFile = fixture, baseIri = base, modelId = modelId, typeMapping = mapping,
            ),
        )
        return m to out
    }

    /** A mapping keyed on the author's own token wins, and the token is still kept. */
    @Test
    fun `type mapping keyed on the metadata token gives a custom element a class`() {
        val (mapped, out) = emitWith(
            TypeMapping(elements = mapOf("Infrastructure" to "https://vocab.example.org/arch#Infrastructure")),
        )

        assertTrue(
            mapped.contains(
                element("30"), RDF.TYPE, vf.createIRI("https://vocab.example.org/arch#Infrastructure"),
            ),
            "was ${mapped.filter(element("30"), RDF.TYPE, null).objects()}",
        )
        assertTrue(
            mapped.contains(element("30"), vf.createIRI(dct, "type"), vf.createLiteral("Infrastructure")),
            "a mapped class is the consumer's reading; the token is what the workspace says",
        )
        assertTrue(
            out.none { it.contains("'Infrastructure'") },
            "and it is no longer reported, was $out",
        )
        assertTrue(
            out.any { it.contains("'Compliance'") },
            "while the kind that is still unmapped is",
        )
    }

    /** The blanket key covers every custom element, including one with no token at all. */
    @Test
    fun `type mapping keyed custom covers all of them`() {
        val (mapped, out) = emitWith(
            TypeMapping(elements = mapOf("custom" to "https://vocab.example.org/arch#External")),
        )

        val external = vf.createIRI("https://vocab.example.org/arch#External")
        for (id in listOf("30", "31", "32")) {
            assertTrue(mapped.contains(element(id), RDF.TYPE, external), "element $id was not mapped")
        }
        assertTrue(
            mapped.filter(element("2"), RDF.TYPE, external).isEmpty(),
            "and it does not leak onto a software system",
        )
        assertTrue(out.none { it.contains("arch:Element with no C4 class") }, "nothing left to report, was $out")
    }

    /** A custom element mapped to a C4 class is a C4 element, so its relationships stay Using. */
    @Test
    fun `a custom element mapped to a C4 class keeps Using`() {
        val (mapped, out) = emitWith(TypeMapping(elements = mapOf("custom" to "${c4}SoftwareSystem")))

        for (id in listOf("40", "41")) {
            assertTrue(mapped.contains(relationship(id), RDF.TYPE, using), "relationship $id")
            assertTrue(mapped.filter(relationship(id), RDF.TYPE, association).isEmpty(), "relationship $id")
        }
        assertTrue(mapped.contains(element("3"), vf.createIRI(c4, "qualifiedUsing"), relationship("41")))
        assertTrue(mapped.contains(element("3"), vf.createIRI(c4, "uses"), element("30")))
        assertTrue(out.none { it.contains("arch:Association") }, "nothing to report, was $out")
    }

    /**
     * An element mapped to another language's class is no C4 element either.
     *
     * The container is given ArchiMate's Application Component and the custom elements C4's Software
     * System, so the container's relationship is between two languages and the custom elements' is not.
     */
    @Test
    fun `an element mapped outside C4 makes its relationships Associations`() {
        val (mapped, out) = emitWith(
            TypeMapping(
                elements = mapOf(
                    "container" to "https://meta.linked.archi/archimate4/onto#ApplicationComponent",
                    "custom" to "${c4}SoftwareSystem",
                ),
            ),
        )

        assertTrue(mapped.contains(relationship("41"), RDF.TYPE, association))
        assertTrue(mapped.contains(element("3"), associatedWith, element("30")))
        assertTrue(mapped.contains(relationship("40"), RDF.TYPE, using))
        val message = out.singleOrNull { it.contains("arch:Association") }
        assertTrue(message != null && Regex("\\b41\\b").containsMatchIn(message), "was $out")
        assertTrue(!Regex("\\b40\\b").containsMatchIn(message!!), "only the one, was $message")
    }

    /** A class named for `using` decides for every relationship, between two languages too. */
    @Test
    fun `a relationships mapping for using still decides`() {
        val flow = vf.createIRI("https://vocab.example.org/arch#Flow")
        val (mapped, out) = emitWith(TypeMapping(relationships = mapOf("using" to flow.stringValue())))

        for (id in listOf("40", "41")) {
            assertTrue(mapped.contains(relationship(id), RDF.TYPE, flow), "relationship $id")
            assertTrue(mapped.filter(relationship(id), RDF.TYPE, association).isEmpty(), "relationship $id")
        }
        assertTrue(out.none { it.contains("arch:Association") }, "nothing to report, was $out")
    }

    /** A per-token mapping beats the blanket one, so a mixed workspace can be precise. */
    @Test
    fun `a token mapping wins over the blanket custom key`() {
        val (mapped, _) = emitWith(
            TypeMapping(
                elements = mapOf(
                    "Infrastructure" to "https://vocab.example.org/arch#Infrastructure",
                    "custom" to "https://vocab.example.org/arch#External",
                ),
            ),
        )

        assertEquals(
            listOf("${arch}Element", "${arch}ModelConcept", "https://vocab.example.org/arch#Infrastructure"),
            mapped.filter(element("30"), RDF.TYPE, null).map { it.`object`.stringValue() }.sorted(),
        )
        assertTrue(
            mapped.contains(element("31"), RDF.TYPE, vf.createIRI("https://vocab.example.org/arch#External")),
            "the unmapped token still falls to the blanket key",
        )
    }
}
