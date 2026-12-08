package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * Tests that foreign data under `bpmn:extensionElements` reaches the graph.
 *
 * The predicate is the extension element's own qualified name, which is why nothing here passes a
 * vocabulary namespace: XML resolves prefixes in element names, so the document already says what
 * each predicate is. Only *objects* need resolving, because those live in attribute values.
 *
 * Link names in the fixture are terms from published ontologies — `arch:`, `am:`, `owl:`, `skos:`.
 * Nothing in the converter requires that; a consumer can point at their own ontology and the rules
 * are identical. The fixtures model the standard vocabulary because that is what documentation
 * should teach.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BpmnExtensionDataTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "geo-mapping"

    // Published ontologies the fixture links with.
    private val arch = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val skos = "http://www.w3.org/2004/02/skos/core#"
    private val owlSameAs = "http://www.w3.org/2002/07/owl#sameAs"

    // Example graphs the fixture points into.
    private val kg = "https://example.org/graph/"
    private val archi = "https://example.org/archimate/"
    private val leanix = "https://leanix.example.com/factsheet/"

    // The consumer's own namespace, declared in the document, for facts with no standard term.
    private val vocab = "https://example.org/vocab#"
    private val globalBase = "https://example.org/graph/"

    private lateinit var mapped: Model
    private lateinit var warnings: List<String>

    /** Output with extension mapping on, and the warnings the run produced. */
    @BeforeAll
    fun convert() {
        val collected = mutableListOf<String>()
        mapped = convert(emitExtensionData = true, nsGlobalId = globalBase, warn = { collected += it })
        warnings = collected
    }

    private fun convert(
        emitExtensionData: Boolean,
        nsGlobalId: String? = null,
        warn: (String) -> Unit = {},
    ): Model {
        val sample = File(javaClass.classLoader.getResource("extension-data.bpmn")!!.toURI())
        val metaModel = MetaModel.loadDefault()
        val cmof = BpmnXmlToRdfConverter(metaModel).convert(
            xmlPath = sample.toPath(), baseIri = baseIri, includeDi = true, emitOntologyImports = false,
        )
        return LinkedArchiEmitter(metaModel, warn).emit(
            cmof,
            ConversionOptions(
                inputFile = sample, baseIri = baseIri, modelId = modelId, includeDi = true,
                emitExtensionData = emitExtensionData, nsGlobalId = nsGlobalId,
            ),
        )
    }

    private fun element(id: String): IRI = vf.createIRI("${baseIri}bpmn/$modelId/element/$id")

    private fun objectsOf(subject: IRI, predicate: String): Set<Value> =
        mapped.filter(subject, vf.createIRI(predicate), null).objects()

    private fun warnedAbout(vararg fragments: String): Boolean =
        warnings.any { warning -> fragments.all { warning.contains(it) } }

    // ─── The element name is the predicate ────────────────────────────────────

    @Test
    fun `the element's own qualified name becomes the predicate`() {
        // <am:realizes rdf:resource="kg:CAP-MasterDataManagement"/> — XML resolved am: for us.
        assertTrue(
            mapped.contains(element("Process_1"), vf.createIRI(am, "realizes"), vf.createIRI(kg, "CAP-MasterDataManagement")),
            "am:realizes should come from the element name, kg: from the rdf:resource value",
        )
    }

    @Test
    fun `a core term works like any other published vocabulary`() {
        assertTrue(
            mapped.contains(
                element("ServiceTask_1"),
                vf.createIRI(arch, "masterDataSource"),
                vf.createIRI(leanix, "APP-refdata-importer"),
            ),
            "arch:masterDataSource should resolve to the core namespace",
        )
    }

    @Test
    fun `identity needs no special case because owl sameAs is just a predicate`() {
        assertTrue(
            mapped.contains(element("Activity_MapGeo"), vf.createIRI(owlSameAs), vf.createIRI(archi, "id-abc123-GeoMapping")),
            "an element named owl:sameAs should produce an owl:sameAs triple",
        )
    }

    @Test
    fun `text that names a resource is a link, not a literal`() {
        // <arch:refines>archi:BusinessProcess-GeoMapping</arch:refines> — archi: is declared, so
        // the author plainly meant a reference and letting it become a string is the old defect.
        val objects = objectsOf(element("Activity_MapGeo"), arch + "refines")
        assertTrue(
            objects.contains(vf.createIRI(archi, "BusinessProcess-GeoMapping")),
            "declared-prefix text content should be read as a reference, was $objects",
        )
    }

    @Test
    fun `every authored external reference reaches the graph as an IRI`() {
        // The request's evidence was that grepping the output for these returned nothing.
        // Subjects as well as objects: a Backward link puts its target on the left.
        val referenced = (mapped.subjects() + mapped.objects())
            .filterIsInstance<IRI>()
            .map { it.stringValue() }
            .toSet()
        listOf(
            "${kg}CAP-MasterDataManagement",
            "${leanix}APP-refdata-importer",
            "${archi}id-abc123-GeoMapping",
            "${archi}BusinessProcess-GeoMapping",
            "${kg}CAP-DataQuality",
        ).forEach { assertTrue(it in referenced, "$it should appear in the output as an IRI") }
    }

    // ─── Direction ────────────────────────────────────────────────────────────

    @Test
    fun `direction Both writes the inverse triple as well`() {
        val related = vf.createIRI(skos, "related")
        val target = vf.createIRI(kg, "CAP-DataQuality")
        assertTrue(mapped.contains(element("UserTask_1"), related, target), "forward triple")
        assertTrue(mapped.contains(target, related, element("UserTask_1")), "inverse triple")
    }

    @Test
    fun `direction Backward writes only the inverse triple`() {
        // am:serves runs from the application, so a task naming its application needs the inverse
        // rather than a newly invented inverse term.
        val serves = vf.createIRI(am, "serves")
        val app = vf.createIRI(leanix, "APP-refdata-importer")
        assertTrue(mapped.contains(app, serves, element("Activity_MapGeo")), "inverse triple")
        assertFalse(mapped.contains(element("Activity_MapGeo"), serves, app), "forward triple should be absent")
    }

    @Test
    fun `an unrecognised direction is reported and read as Forward`() {
        assertTrue(
            mapped.contains(element("UserTask_1"), vf.createIRI(skos, "closeMatch"), vf.createIRI(kg, "CAP-Sideways")),
            "the link is still emitted forward",
        )
        assertTrue(warnedAbout("Sideways", "Read as Forward"), "should name the value it did not recognise, was $warnings")
    }

    @Test
    fun `a control attribute is not emitted as data`() {
        // direction and rdf:resource say how to map, they are not facts about the element.
        assertTrue(
            mapped.filter(null, vf.createIRI(skos, "direction"), null).isEmpty(),
            "direction is not a predicate",
        )
        assertTrue(
            mapped.predicates().none { it.localName == "resource" },
            "rdf:resource is not a predicate",
        )
    }

    // ─── Values that cannot be resolved ───────────────────────────────────────

    @Test
    fun `an undeclared prefix is reported rather than silently emitted as a link`() {
        val objects = objectsOf(element("ManualTask_1"), skos + "exactMatch")
        assertTrue(objects.none { it is IRI }, "must not invent an IRI from an undeclared prefix, was $objects")
        assertTrue(objects.any { it.stringValue() == "nowhere:CAP-Unknown" }, "the authored value is kept, was $objects")
        assertTrue(
            warnedAbout("nowhere:", "not declared"),
            "should name the undeclared prefix and how to fix it, was $warnings",
        )
    }

    @Test
    fun `a bare rdf resource resolves against the global id base`() {
        assertTrue(
            mapped.contains(element("ManualTask_1"), vf.createIRI(arch, "partOf"), vf.createIRI(globalBase, "CAP-BareName")),
            "a prefix-less rdf:resource should resolve against --ns-global-id",
        )
    }

    @Test
    fun `without a global id base a bare rdf resource is reported and kept as a literal`() {
        val collected = mutableListOf<String>()
        val model = convert(emitExtensionData = true, nsGlobalId = null, warn = { collected += it })
        val objects = model.filter(element("ManualTask_1"), vf.createIRI(arch, "partOf"), null).objects()
        assertTrue(objects.none { it is IRI }, "nothing to resolve against, so no IRI, was $objects")
        assertTrue(
            collected.any { it.contains("--ns-global-id") },
            "the warning should name the option that would fix it, was $collected",
        )
    }

    @Test
    fun `a namespace that would run into the local name is refused`() {
        // xmlns:undelimited="https://example.org/no-delimiter" would mint '…no-delimitertag'.
        assertTrue(
            mapped.predicates().none { it.stringValue().contains("no-delimiter") },
            "a mangled predicate should not be emitted",
        )
        assertTrue(
            warnedAbout("no-delimiter", "does not end in"),
            "should name the namespace and the fix, was $warnings",
        )
    }

    // ─── Literal-valued data ──────────────────────────────────────────────────

    @Test
    fun `a leaf becomes one literal-valued predicate in its own namespace`() {
        assertTrue(
            mapped.contains(element("ServiceTask_1"), vf.createIRI(vocab, "costCentre"), vf.createLiteral("CC-4711")),
            "the predicate namespace comes from the document, so no option is needed",
        )
    }

    @Test
    fun `a group keeps its parts together on a node of its own`() {
        val group = objectsOf(element("ServiceTask_1"), vocab + "serviceLevel").singleOrNull()
        assertTrue(group is IRI, "serviceLevel should link to a node with an IRI, was $group")
        val node = group as IRI
        // Named under the element, so a merge or a second run recognises it: no blank node.
        assertTrue(
            node.stringValue().startsWith("${element("ServiceTask_1").stringValue()}/extension/"),
            "the group should be named under its element, was $node",
        )
        assertTrue(
            mapped.contains(node, vf.createIRI(vocab, "tier"), vf.createLiteral("gold")),
            "the group should carry its own tier",
        )
        assertTrue(
            mapped.contains(node, vf.createIRI(vocab, "responseTime"), vf.createLiteral("PT4H")),
            "the group should carry its own response time",
        )
    }

    @Test
    fun `an unprefixed attribute is read against its own element's namespace`() {
        val group = objectsOf(element("ServiceTask_1"), vocab + "criticality").single()
        assertTrue(
            mapped.contains(group as org.eclipse.rdf4j.model.Resource, vf.createIRI(vocab, "level"), vf.createLiteral("high")),
            "level has no namespace in XML, so it takes the namespace of the element it qualifies",
        )
    }

    @Test
    fun `an empty element with nothing to record is left out`() {
        assertTrue(objectsOf(element("ServiceTask_1"), vocab + "unused").isEmpty(), "no value means no triple")
    }

    // ─── The superseded wrapper ───────────────────────────────────────────────

    @Test
    fun `the superseded type and target wrapper is reported, not mapped as junk`() {
        // Mapping it would emit a 'link' predicate with literals called type and target, which
        // looks like data. The warning says what to write instead.
        assertTrue(
            mapped.filter(element("Task_Legacy"), vf.createIRI(vocab, "link"), null).isEmpty(),
            "the carrier element must not become a predicate",
        )
        assertTrue(
            warnedAbout("the predicate is the element name", "am:realizes"),
            "should show the direct form to write instead, was $warnings",
        )
    }

    // ─── What is left alone ───────────────────────────────────────────────────

    @Test
    fun `the extensionElements container is not a resource of its own`() {
        // The CMOF has no class for it, so as a resource it could only be typed with one no ontology
        // declares. What it holds is on the element it hangs off, which is all a consumer needs.
        val container = element("ServiceTask_1/extensionElements")
        assertFalse(mapped.contains(container, null, null), "the container is not in the graph")
        assertFalse(mapped.contains(null, null, container), "and nothing points at it")
        assertFalse(
            mapped.objects().any { it.stringValue() == "https://meta.linked.archi/bpmn/onto#ExtensionElements" },
            "no resource is typed with the undeclared class",
        )
    }

    @Test
    fun `the file's own dc metadata is not mapped a second time as extension data`() {
        listOf("title", "creator", "version").forEach { field ->
            assertTrue(
                mapped.filter(null, vf.createIRI(vocab, field), null).isEmpty(),
                "dc:$field belongs to provenance, not to the consumer's namespace",
            )
        }
        assertTrue(
            mapped.contains(null, vf.createIRI("http://purl.org/dc/terms/title"), vf.createLiteral("Geo Mapping")),
            "and it should still reach provenance",
        )
    }

    // ─── The gate ─────────────────────────────────────────────────────────────

    @Test
    fun `nothing is mapped unless asked for`() {
        val model = convert(emitExtensionData = false, nsGlobalId = globalBase)
        // Not arch:, which the converter always emits (arch:source, arch:Element) — only the
        // namespaces that could have come from extension data.
        assertTrue(
            model.predicates().none { it.namespace == vocab || it.namespace == am },
            "extension mapping is opt-in, so the default output must be unchanged",
        )
        assertTrue(
            model.filter(null, vf.createIRI(arch, "refines"), null).isEmpty(),
            "arch:refines only ever comes from extension data",
        )
        assertEquals(
            0,
            model.objects().filterIsInstance<IRI>().count { it.namespace == kg || it.namespace == leanix },
            "no external reference should appear without --emit-extension-data",
        )
    }

    @Test
    fun `mapping reports exactly the defects the fixture contains`() {
        // Four deliberate ones: an unrecognised direction, an undeclared prefix, an undelimited
        // namespace, and the superseded wrapper. Anything more is noise an author would have to
        // read past to find a real problem.
        assertEquals(4, warnings.size, "unexpected warnings, was $warnings")
        assertTrue(warnedAbout("Sideways"), "the unrecognised direction")
        assertTrue(warnedAbout("nowhere:"), "the undeclared prefix")
        assertTrue(warnedAbout("no-delimiter"), "the undelimited namespace")
        assertTrue(warnedAbout("the predicate is the element name"), "the superseded wrapper")
    }
}
