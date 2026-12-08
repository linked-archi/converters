package archi.linked.converter.bpmn

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * Tests that the BPMN converter emits correct TTL aligned to the published
 * Linked.Archi BPMN 2.0.2 ontology at https://meta.linked.archi/bpmn/onto#.
 *
 * Validates specific triples, IRIs, types, and structural patterns in the output.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BpmnTtlOutputTest {

    private val vf = SimpleValueFactory.getInstance()
    private lateinit var model: Model
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "minimal"

    // Ontology namespaces (must match published meta.linked.archi)
    private val BPMN_NS = "https://meta.linked.archi/bpmn/onto#"
    private val BPMNDI_NS = "https://meta.linked.archi/bpmn/di#"
    private val INFRA_NS = "https://meta.linked.archi/bpmn/infra#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val ARCHVIS_NS = "https://meta.linked.archi/core-vis#"

    @BeforeAll
    fun convertSample() {
        val sampleFile = File(javaClass.classLoader.getResource("minimal-process.bpmn")!!.toURI())
        val metaModel = MetaModel.loadDefault()
        val converter = BpmnXmlToRdfConverter(metaModel)
        val emitter = LinkedArchiEmitter(metaModel)

        val cmofModel = converter.convert(
            xmlPath = sampleFile.toPath(),
            baseIri = baseIri,
            includeDi = true,
            emitOntologyImports = false
        )

        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = baseIri,
            modelId = modelId,
            includeDi = true
        )

        model = emitter.emit(cmofModel, opts)
    }

    // ─── Namespace alignment ──────────────────────────────────────────────────

    @Test
    fun `emits types in published bpmn onto namespace`() {
        val bpmnProcess = vf.createIRI(BPMN_NS, "Process")
        val hasProcess = model.contains(null, RDF.TYPE, bpmnProcess)
        assertTrue(hasProcess, "Should emit bpmn:Process from https://meta.linked.archi/bpmn/onto#")
    }

    @Test
    fun `emits types in published bpmn infra namespace`() {
        val infraDefs = vf.createIRI(INFRA_NS, "Definitions")
        val hasDefs = model.contains(null, RDF.TYPE, infraDefs)
        assertTrue(hasDefs, "Should emit infra:Definitions from https://meta.linked.archi/bpmn/infra#")
    }

    @Test
    fun `does not emit types in old 0_2 namespace`() {
        val oldNs = "https://meta.linked.archi/bpmn/0.2#"
        val hasOld = model.subjects().filterIsInstance<IRI>().none { it.namespace == oldNs } &&
            model.objects().filterIsInstance<IRI>().none { it.namespace == oldNs }
        assertTrue(hasOld, "Should NOT emit any IRIs in the old /bpmn/0.2# namespace")
    }

    // ─── Element typing ──────────────────────────────────────────────────────

    @Test
    fun `UserTask is typed as bpmn UserTask and arch Element`() {
        val userTaskIri = vf.createIRI("${baseIri}bpmn/$modelId/element/UserTask_1")
        val bpmnUserTask = vf.createIRI(BPMN_NS, "UserTask")
        val archElement = vf.createIRI(ARCH_NS, "Element")

        assertTrue(model.contains(userTaskIri, RDF.TYPE, bpmnUserTask),
            "UserTask_1 should be a bpmn:UserTask")
        assertTrue(model.contains(userTaskIri, RDF.TYPE, archElement),
            "UserTask_1 should be an arch:Element")
    }

    @Test
    fun `StartEvent is typed as bpmn StartEvent`() {
        val startIri = vf.createIRI("${baseIri}bpmn/$modelId/element/StartEvent_1")
        val bpmnStart = vf.createIRI(BPMN_NS, "StartEvent")
        assertTrue(model.contains(startIri, RDF.TYPE, bpmnStart),
            "StartEvent_1 should be a bpmn:StartEvent")
    }

    @Test
    fun `EndEvent is typed as bpmn EndEvent`() {
        val endIri = vf.createIRI("${baseIri}bpmn/$modelId/element/EndEvent_1")
        val bpmnEnd = vf.createIRI(BPMN_NS, "EndEvent")
        assertTrue(model.contains(endIri, RDF.TYPE, bpmnEnd),
            "EndEvent_1 should be a bpmn:EndEvent")
    }

    @Test
    fun `Process is typed as bpmn Process and arch Element`() {
        val processIri = vf.createIRI("${baseIri}bpmn/$modelId/element/Process_1")
        val bpmnProcess = vf.createIRI(BPMN_NS, "Process")
        val archElement = vf.createIRI(ARCH_NS, "Element")

        assertTrue(model.contains(processIri, RDF.TYPE, bpmnProcess),
            "Process_1 should be a bpmn:Process")
        assertTrue(model.contains(processIri, RDF.TYPE, archElement),
            "Process_1 should be an arch:Element")
    }

    // ─── Relationship typing ──────────────────────────────────────────────────

    @Test
    fun `SequenceFlow is typed as bpmn SequenceFlow and arch QualifiedRelationship`() {
        val flowIri = vf.createIRI("${baseIri}bpmn/$modelId/relationship/Flow_1")
        val bpmnSeqFlow = vf.createIRI(BPMN_NS, "SequenceFlow")
        val archQualRel = vf.createIRI(ARCH_NS, "QualifiedRelationship")

        assertTrue(model.contains(flowIri, RDF.TYPE, bpmnSeqFlow),
            "Flow_1 should be a bpmn:SequenceFlow")
        assertTrue(model.contains(flowIri, RDF.TYPE, archQualRel),
            "Flow_1 should be an arch:QualifiedRelationship")
    }

    @Test
    fun `SequenceFlow has arch source and target`() {
        val flowIri = vf.createIRI("${baseIri}bpmn/$modelId/relationship/Flow_1")
        val source = vf.createIRI(ARCH_NS, "source")
        val target = vf.createIRI(ARCH_NS, "target")
        val startIri = vf.createIRI("${baseIri}bpmn/$modelId/element/StartEvent_1")
        val userTaskIri = vf.createIRI("${baseIri}bpmn/$modelId/element/UserTask_1")

        assertTrue(model.contains(flowIri, source, startIri),
            "Flow_1 arch:source should be StartEvent_1")
        assertTrue(model.contains(flowIri, target, userTaskIri),
            "Flow_1 arch:target should be UserTask_1")
    }

    @Test
    fun `Flow_2 connects UserTask to EndEvent`() {
        val flowIri = vf.createIRI("${baseIri}bpmn/$modelId/relationship/Flow_2")
        val source = vf.createIRI(ARCH_NS, "source")
        val target = vf.createIRI(ARCH_NS, "target")
        val userTaskIri = vf.createIRI("${baseIri}bpmn/$modelId/element/UserTask_1")
        val endIri = vf.createIRI("${baseIri}bpmn/$modelId/element/EndEvent_1")

        assertTrue(model.contains(flowIri, source, userTaskIri),
            "Flow_2 arch:source should be UserTask_1")
        assertTrue(model.contains(flowIri, target, endIri),
            "Flow_2 arch:target should be EndEvent_1")
    }

    @Test
    fun `superseded arch relSource and relTarget are no longer emitted`() {
        val relSource = vf.createIRI(ARCH_NS, "relSource")
        val relTarget = vf.createIRI(ARCH_NS, "relTarget")

        assertTrue(model.filter(null, relSource, null).isEmpty(),
            "arch:relSource is superseded by arch:source and must not be emitted")
        assertTrue(model.filter(null, relTarget, null).isEmpty(),
            "arch:relTarget is superseded by arch:target and must not be emitted")
    }

    // ─── IRI minting ──────────────────────────────────────────────────────────

    @Test
    fun `element IRIs follow the correct pattern`() {
        val expected = "${baseIri}bpmn/$modelId/element/UserTask_1"
        val iri = vf.createIRI(expected)
        assertTrue(model.contains(iri, null, null),
            "Should mint element IRI as {base}bpmn/{modelId}/element/{id}")
    }

    @Test
    fun `relationship IRIs follow the correct pattern`() {
        val expected = "${baseIri}bpmn/$modelId/relationship/Flow_1"
        val iri = vf.createIRI(expected)
        assertTrue(model.contains(iri, null, null),
            "Should mint relationship IRI as {base}bpmn/{modelId}/relationship/{id}")
    }

    // ─── BPMN properties ──────────────────────────────────────────────────────

    @Test
    fun `bpmn name property is emitted`() {
        val processIri = vf.createIRI("${baseIri}bpmn/$modelId/element/Process_1")
        val bpmnName = vf.createIRI(BPMN_NS, "name")
        val names = model.filter(processIri, bpmnName, null).objects()
        assertTrue(names.any { it.stringValue() == "Demo Process" },
            "Process_1 should have bpmn:name 'Demo Process'")
    }

    @Test
    fun `bpmn id property is emitted`() {
        val userTaskIri = vf.createIRI("${baseIri}bpmn/$modelId/element/UserTask_1")
        val bpmnId = vf.createIRI(BPMN_NS, "id")
        val ids = model.filter(userTaskIri, bpmnId, null).objects()
        assertTrue(ids.any { it.stringValue() == "UserTask_1" },
            "UserTask_1 should have bpmn:id 'UserTask_1'")
    }

    // ─── Folder structure ─────────────────────────────────────────────────────

    @Test
    fun `elements are assigned to the Elements folder`() {
        val userTaskIri = vf.createIRI("${baseIri}bpmn/$modelId/element/UserTask_1")
        val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
        val folders = model.filter(userTaskIri, dctIsPartOf, null).objects()
            .filterIsInstance<IRI>()
            .map { it.stringValue() }

        assertTrue(folders.any { it == "${baseIri}bpmn/$modelId/folder/Elements" },
            "UserTask should be in the Elements folder, was $folders")
    }

    @Test
    fun `only the model, Elements, Relationships and Views folders are emitted`() {
        val archFolder = vf.createIRI(ARCH_NS, "Folder")
        val schemaName = vf.createIRI("https://schema.org/name")
        val names = model.filter(null, RDF.TYPE, archFolder)
            .subjects()
            .flatMap { model.filter(it, schemaName, null).objects() }
            .map { it.stringValue() }
            .toSet()

        assertEquals(setOf(modelId, "Elements", "Relationships", "Views"), names)
    }

    @Test
    fun `relationships are assigned to Relationships folder`() {
        val flowIri = vf.createIRI("${baseIri}bpmn/$modelId/relationship/Flow_1")
        val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
        val folders = model.filter(flowIri, dctIsPartOf, null).objects()
            .filterIsInstance<IRI>()
            .map { it.stringValue() }

        assertTrue(folders.any { it.contains("/Relationships") },
            "SequenceFlow should be in the Relationships folder")
    }

    // ─── Provenance ───────────────────────────────────────────────────────────

    @Test
    fun `provenance graph says which file the model came from`() {
        val modelIri = vf.createIRI("${baseIri}bpmn/$modelId/model")
        val dctSource = vf.createIRI("http://purl.org/dc/terms/source")

        assertTrue(model.contains(modelIri, dctSource, null),
            "Model should have dct:source")
    }

    @Test
    fun `dct created is the date the file declares, and only that`() {
        // The fixture declares <dcterms:created>2024-01-15</dcterms:created>, and the conversion
        // also used to add a wall-clock reading under the same predicate on the same subject — two
        // values, in one graph, with nothing to tell them apart. The conversion time describes the
        // run, so it moved to the PROV activity. See ADR 0008.
        val modelIri = vf.createIRI("${baseIri}bpmn/$modelId/model")
        val dctCreated = vf.createIRI("http://purl.org/dc/terms/created")

        val values = model.filter(modelIri, dctCreated, null).objects().map { it.stringValue() }
        assertEquals(listOf("2024-01-15"), values,
            "dct:created must carry the author's date alone, not also a conversion timestamp")
    }

    @Test
    fun `dct creator is the author the file declares, and only that`() {
        // "bpmn2linkedarchi" used to land here too, colliding with <dce:creator>Jane Doe</dce:creator>
        // in exactly the same way — and it names a wrapper script rather than anything releasable.
        // The software is the PROV agent now.
        val modelIri = vf.createIRI("${baseIri}bpmn/$modelId/model")
        val dctCreator = vf.createIRI("http://purl.org/dc/terms/creator")

        val values = model.filter(modelIri, dctCreator, null).objects().map { it.stringValue() }
        assertEquals(listOf("Jane Doe"), values,
            "dct:creator must carry the declared author alone, not also the converter")
    }

    // ─── View/DI graph ────────────────────────────────────────────────────────

    @Test
    fun `BPMNDiagram emits arch Diagram type`() {
        val archDiagram = vf.createIRI(ARCH_NS, "Diagram")
        val diagrams = model.filter(null, RDF.TYPE, archDiagram).subjects()
        assertTrue(diagrams.isNotEmpty(), "Should have at least one arch:Diagram")
    }

    @Test
    fun `BPMNShape emits archvis ArchNode`() {
        val archNode = vf.createIRI(ARCHVIS_NS, "ArchNode")
        val nodes = model.filter(null, RDF.TYPE, archNode).subjects()
        assertTrue(nodes.isNotEmpty(), "Should have archvis:ArchNode elements from BPMNDI shapes")
    }

    // ─── Verification checks ──────────────────────────────────────────────────

    @Test
    fun `all relationships have endpoints`() {
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(model, ARCH_NS)
        assertTrue(issues.isEmpty(), "Missing endpoints: ${issues.joinToString("; ")}")
    }

    @Test
    fun `no generated IRIs in output`() {
        val issues = ConversionVerifier.checkNoGeneratedIris(model)
        assertTrue(issues.isEmpty(), "Generated IRIs found: ${issues.joinToString("; ")}")
    }

    // ─── Every node named ─────────────────────────────────────────────────────

    @Test
    fun `no blank nodes in output`() {
        // A blank node is relabelled on every parse: a merge cannot match a triple about one, and two
        // runs of one conversion differed on every one of them. Each node is named instead (PartIri).
        val issues = ConversionVerifier.checkNoBlankNodes(model)
        assertTrue(issues.isEmpty(), issues.joinToString("; "))
    }

    @Test
    fun `a route's cells and points are named after the edge and their position`() {
        val routes = model.filter(null, vf.createIRI(ARCHVIS_NS, "points"), null)
        assertTrue(routes.isNotEmpty(), "the fixture's edges have waypoints")
        for (route in routes) {
            val edge = route.subject.stringValue()
            var cell: org.eclipse.rdf4j.model.Value = route.`object`
            var i = 0
            while (cell != RDF.NIL) {
                assertEquals("$edge-points-$i", cell.stringValue(), "cell $i of $edge")
                val point = model.filter(cell as org.eclipse.rdf4j.model.Resource, RDF.FIRST, null).objects().single()
                assertEquals("$edge-point-$i", point.stringValue(), "point $i of $edge")
                cell = model.filter(cell, RDF.REST, null).objects().single()
                i++
            }
            assertTrue(i > 0, "a route has at least one point")
        }
    }

    @Test
    fun `a folder entry is named under its folder`() {
        val entries = model.filter(null, vf.createIRI("https://schema.org/itemListElement"), null)
        assertTrue(entries.isNotEmpty(), "the folders list their members")
        for (entry in entries) {
            assertTrue(
                entry.`object`.stringValue().startsWith("${entry.subject.stringValue()}/item/"),
                "entry ${entry.`object`} of ${entry.subject}",
            )
        }
    }

    @Test
    fun `entity counts are correct`() {
        val counts = ConversionVerifier.countEntities(model, ARCH_NS, ARCHVIS_NS)
        // minimal-process.bpmn: 1 Process, 1 StartEvent, 1 UserTask, 1 EndEvent + supporting
        assertTrue(counts.elements >= 4, "Should have at least 4 elements, got ${counts.elements}")
        assertEquals(2, counts.relationships, "Should have exactly 2 SequenceFlows")
        assertTrue(counts.diagrams >= 1, "Should have at least 1 diagram")
        assertTrue(counts.folders >= 4, "Should have folder structure")
    }
}
