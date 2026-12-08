package archi.linked.converter.bpmn

import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * What `--emit-direct-rel-triples` writes in this converter.
 *
 * The `{source} {predicate} {target}` shortcut, with its `rdf:reifies` bridge from the relationship
 * resource, takes the predicate a `--type-mapping` file declares under `predicates:` for the
 * relationship's type key, and otherwise the `arch:unqualifiedForm` `bpmn/onto` publishes for its class
 * ([MetaModel.Companion.PUBLISHED_FORMS]): `bpmn:sequenceFlow` for a sequence flow. The source leads to
 * the resource by the qualified property published beside it, `bpmn:qualifiedSequenceFlow`.
 *
 * A type that reaches neither — a flow the mapping retypes to another vocabulary's class without naming
 * that vocabulary's predicate — gets no shortcut, and a run that asked for one is told, once.
 */
class BpmnDirectRelTriplesTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val modelId = "test-bpmn"
    private val core = "https://meta.linked.archi/core#"

    private val archSource = vf.createIRI(core, "source")
    private val archTarget = vf.createIRI(core, "target")
    private val archHasQualifiedRelationship = vf.createIRI(core, "hasQualifiedRelationship")
    private val rdfReifies = vf.createIRI(RDF.NAMESPACE, "reifies")

    /** The forms `bpmn/onto` publishes for a sequence flow. */
    private val sequenceFlow = vf.createIRI(MetaModel.BPMN_BASE, "sequenceFlow")
    private val qualifiedSequenceFlow = vf.createIRI(MetaModel.BPMN_BASE, "qualifiedSequenceFlow")

    /** The type key the emitter derives for `<bpmn:sequenceFlow>`: local name, first char lowered. */
    private val sequenceFlowKey = "sequenceFlow"

    /** An operator's own predicate, and a class of the operator's own vocabulary. */
    private val flowsTo = vf.createIRI("https://vocab.example.org/ont#sequenceFlowTo")
    private val next = "https://vocab.example.org/ont#Next"

    private val sampleFile: File =
        File(javaClass.classLoader.getResource("minimal-process.bpmn")!!.toURI())

    private class Run(val graph: Model, val reported: List<String>)

    private fun convert(
        emitDirectRelationshipTriples: Boolean = false,
        typeMapping: TypeMapping = TypeMapping.EMPTY,
        requested: Boolean = emitDirectRelationshipTriples,
    ): Run {
        val metaModel = MetaModel.loadDefault()
        val reported = mutableListOf<String>()
        val cmofModel = BpmnXmlToRdfConverter(metaModel).convert(
            xmlPath = sampleFile.toPath(),
            baseIri = base,
            includeDi = true,
            emitOntologyImports = false,
        )
        val graph = LinkedArchiEmitter(metaModel) { reported += it }.emit(
            cmofModel,
            ConversionOptions(
                inputFile = sampleFile,
                baseIri = base,
                modelId = modelId,
                includeDi = true,
                typeMapping = typeMapping,
                emitDirectRelationshipTriples = emitDirectRelationshipTriples,
                directRelTriplesRequested = requested,
            ),
        )
        return Run(graph, reported)
    }

    private fun mappingWithPredicate() =
        TypeMapping(predicates = mapOf(sequenceFlowKey to flowsTo.stringValue()))

    private fun mappingRetypingWithoutPredicate() =
        TypeMapping(relationships = mapOf(sequenceFlowKey to next))

    /** Every relationship resource in [graph], found by the endpoint core always asserts. */
    private fun relationships(graph: Model): List<Resource> =
        graph.filter(null, archSource, null).subjects().toList()

    private fun endpointsOf(graph: Model, rel: Resource): Pair<IRI, IRI> {
        val source = graph.filter(rel, archSource, null).objects().filterIsInstance<IRI>().single()
        val target = graph.filter(rel, archTarget, null).objects().filterIsInstance<IRI>().single()
        return source to target
    }

    // ── The fixture, so nothing below passes vacuously ──────────────────────────

    @Test
    fun `the fixture has two sequence flows with resolvable endpoints`() {
        val rels = relationships(convert().graph)
        assertEquals(2, rels.size, "minimal-process.bpmn declares Flow_1 and Flow_2")
        rels.forEach { endpointsOf(convert().graph, it) }
    }

    // ── Without the flag: qualified only ────────────────────────────────────────

    @Test
    fun `without the flag no predicate joins a flow's endpoints directly`() {
        val run = convert(emitDirectRelationshipTriples = false, typeMapping = mappingWithPredicate())

        relationships(run.graph).forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(
                run.graph.filter(source, null, target).isEmpty(),
                "the flag is off, so the shortcut must not appear even though the mapping declares one",
            )
            assertFalse(run.graph.contains(rel, rdfReifies, null))
        }
    }

    // ── The published form ──────────────────────────────────────────────────────

    @Test
    fun `the flag alone writes the published shortcut and the reifies bridge`() {
        val run = convert(emitDirectRelationshipTriples = true)

        val rels = relationships(run.graph)
        rels.forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(
                run.graph.contains(source, sequenceFlow, target),
                "bpmn/onto publishes bpmn:sequenceFlow as the unqualified form of a sequence flow",
            )
            assertTrue(
                run.graph.contains(rel, rdfReifies, vf.createTripleTerm(source, sequenceFlow, target)),
                "RDF 1.2 bridge from the flow resource back to the triple it qualifies",
            )
        }
        assertEquals(rels.size, run.graph.filter(null, rdfReifies, null).size)
    }

    @Test
    fun `the source leads to the resource by the published qualified property`() {
        val run = convert(emitDirectRelationshipTriples = true)

        relationships(run.graph).forEach { rel ->
            val (source, _) = endpointsOf(run.graph, rel)
            assertTrue(run.graph.contains(source, qualifiedSequenceFlow, rel), "bpmn:qualifiedSequenceFlow")
            assertFalse(
                run.graph.contains(source, archHasQualifiedRelationship, rel),
                "core's fallback is for a type its metamodel gives no qualified property",
            )
        }
    }

    @Test
    fun `a declared predicate takes the place of the published one`() {
        val run = convert(emitDirectRelationshipTriples = true, typeMapping = mappingWithPredicate())

        val rels = relationships(run.graph)
        rels.forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(run.graph.contains(source, flowsTo, target), "the mapping declares a predicate for '$sequenceFlowKey'")
            assertFalse(run.graph.contains(source, sequenceFlow, target), "and the published one is not written beside it")
            assertTrue(run.graph.contains(rel, rdfReifies, vf.createTripleTerm(source, flowsTo, target)))
        }
        assertEquals(rels.size, run.graph.filter(null, rdfReifies, null).size)
    }

    // ── A type that reaches no predicate ────────────────────────────────────────

    @Test
    fun `a flow retyped to another vocabulary without its predicate gets no shortcut`() {
        val run = convert(emitDirectRelationshipTriples = true, typeMapping = mappingRetypingWithoutPredicate())

        relationships(run.graph).forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(
                run.graph.filter(source, null, target).isEmpty(),
                "bpmn/onto's form is not this class's; the mapping names none, so no shortcut is written",
            )
            assertFalse(run.graph.contains(source, qualifiedSequenceFlow, rel), "nor bpmn/onto's qualified property")
        }
        assertTrue(run.graph.filter(null, rdfReifies, null).isEmpty(), "the bridge sits inside the same branch")
    }

    @Test
    fun `a type that reaches no predicate is reported, naming the flag and the mapping that would satisfy it`() {
        val run = convert(emitDirectRelationshipTriples = true, typeMapping = mappingRetypingWithoutPredicate())

        val notice = run.reported.singleOrNull { it.contains("--emit-direct-rel-triples") }
        assertTrue(notice != null, "expected one notice naming the flag, got: ${run.reported}")
        assertTrue(
            notice!!.contains("--type-mapping") && notice.contains("predicates"),
            "the notice must name the remedy, not just the symptom: $notice",
        )
        assertTrue(
            notice.contains(sequenceFlowKey),
            "and the type key that reached no predicate, so the operator knows what to declare: $notice",
        )
    }

    @Test
    fun `the published form leaves nothing to report`() {
        val run = convert(emitDirectRelationshipTriples = true)

        assertTrue(run.reported.none { it.contains("--emit-direct-rel-triples") }, "reported: ${run.reported}")
    }

    /**
     * Direct triples are on by default. A run that did not name the flag asked for nothing, so a type
     * reaching no predicate is not reported.
     */
    @Test
    fun `the default alone is not reported`() {
        val run = convert(
            emitDirectRelationshipTriples = true,
            typeMapping = mappingRetypingWithoutPredicate(),
            requested = false,
        )

        assertTrue(
            run.reported.none { it.contains("--emit-direct-rel-triples") },
            "nothing was asked for; reported: ${run.reported}",
        )
    }

    /** One notice per run, not one per relationship: two flows of one type are one thing to fix. */
    @Test
    fun `a type reaching no predicate is reported once per run, not once per relationship`() {
        val run = convert(emitDirectRelationshipTriples = true, typeMapping = mappingRetypingWithoutPredicate())

        assertEquals(
            1,
            run.reported.count { it.contains("--emit-direct-rel-triples") },
            "two retyped sequence flows are one thing to fix; reported: ${run.reported}",
        )
    }
}
