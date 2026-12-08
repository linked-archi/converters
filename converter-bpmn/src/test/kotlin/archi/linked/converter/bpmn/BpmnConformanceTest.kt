package archi.linked.converter.bpmn

import archi.linked.converter.core.Conformance
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A BPMN view says which kind of diagram it is, and the model says which BPMN it is — ADR 0006.
 *
 * BPMN never asked either question before: every view was a bare `arch:View, arch:Diagram` and the model
 * a bare `arch:Model`. The diagram's kind is available — a `BPMNPlane` references exactly one top-level
 * element, and BPMN 2.0.2 §12.2 allows a `Process`, a `Collaboration` or a `Choreography`, which are
 * three different kinds of diagram — it was simply never read.
 */
class BpmnConformanceTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val bpmnvp = Conformance.ViewpointNamespaces.BPMN
    private val base = "https://example.org/la/"

    private fun emitted(fixture: String, typeMapping: TypeMapping = TypeMapping.EMPTY): Model {
        val file = File(javaClass.classLoader.getResource(fixture)!!.toURI())
        val metaModel = MetaModel.loadDefault()
        val cmof = BpmnXmlToRdfConverter(metaModel).convert(
            xmlPath = file.toPath(),
            baseIri = base,
            includeDi = true,
            emitOntologyImports = false,
        )
        return LinkedArchiEmitter(metaModel).emit(
            cmof,
            ConversionOptions(
                inputFile = file,
                baseIri = base,
                modelId = "conformance",
                includeDi = true,
                typeMapping = typeMapping,
            ),
        )
    }

    private fun objectsOf(graph: Model, localName: String): List<String> =
        graph.filter(null, vf.createIRI(arch, localName), null).map { it.`object`.stringValue() }.sorted()

    /** A plane over a Process is a process flow. */
    @Test
    fun `a process diagram conforms to the process-flow viewpoint`() {
        assertEquals(
            listOf("${bpmnvp}ProcessFlow"),
            objectsOf(emitted("minimal-process.bpmn"), "viewConformsToViewpoint"),
        )
    }

    /** The model records that it is expressed in BPMN 2.0.2. */
    @Test
    fun `the model conforms to the BPMN metamodel`() {
        assertEquals(
            listOf(Conformance.Metamodels.BPMN2),
            objectsOf(emitted("minimal-process.bpmn"), "modelConformsToMetamodel"),
        )
    }

    /**
     * Converting under the BPMN Lite type mapping conforms the model to BPMN Lite instead.
     *
     * There is no flag for this — Lite is selected by passing a type mapping whose values are
     * `bpmn-lite/onto#` IRIs — so the metamodel is inferred from where the types were pointed. Reading
     * the destination namespace reads the actual decision rather than a proxy for it.
     */
    @Test
    fun `the BPMN Lite mapping conforms the model to BPMN Lite`() {
        val lite = TypeMapping(
            elements = mapOf("process" to "https://meta.linked.archi/bpmn-lite/onto#Process"),
        )
        assertEquals(
            listOf(Conformance.Metamodels.BPMN_LITE),
            objectsOf(emitted("minimal-process.bpmn", lite), "modelConformsToMetamodel"),
        )
    }

    /** An unrelated type mapping leaves the model on full BPMN. */
    @Test
    fun `an unrelated type mapping leaves the model on BPMN 2`() {
        val other = TypeMapping(elements = mapOf("process" to "https://example.org/vocab#Process"))
        assertEquals(Conformance.Metamodels.BPMN2, Conformance.bpmnMetamodel(other))
        assertEquals(Conformance.Metamodels.BPMN2, Conformance.bpmnMetamodel(TypeMapping.EMPTY))
    }

    /**
     * The plane's element type decides the viewpoint, and Collaboration is checked before Process.
     *
     * A collaboration diagram's plane references the Collaboration while the pools inside it reference
     * Processes, so taking the first match the other way round would call every collaboration a process
     * flow. Asserted on the mapping directly because no fixture carries a collaboration.
     */
    @Test
    fun `the plane element type decides the viewpoint`() {
        assertEquals(
            "${bpmnvp}ProcessFlow",
            LinkedArchiEmitter.bpmnViewpointIri(listOf("Process"), bpmnvp),
        )
        assertEquals(
            "${bpmnvp}CollaborationDiagram",
            LinkedArchiEmitter.bpmnViewpointIri(listOf("Collaboration"), bpmnvp),
        )
        assertEquals(
            "${bpmnvp}ChoreographyDiagram",
            LinkedArchiEmitter.bpmnViewpointIri(listOf("Choreography"), bpmnvp),
        )
        assertEquals(
            "${bpmnvp}CollaborationDiagram",
            LinkedArchiEmitter.bpmnViewpointIri(listOf("Collaboration", "Process"), bpmnvp),
            "a Collaboration wins over a Process it contains",
        )
    }

    /** A plane over anything else, or over nothing, claims no viewpoint. */
    @Test
    fun `an unrecognised plane element claims no viewpoint`() {
        assertNull(LinkedArchiEmitter.bpmnViewpointIri(emptyList(), bpmnvp))
        assertNull(LinkedArchiEmitter.bpmnViewpointIri(listOf("Definitions"), bpmnvp))
    }
}
