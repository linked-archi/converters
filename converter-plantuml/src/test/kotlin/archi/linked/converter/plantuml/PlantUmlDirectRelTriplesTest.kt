package archi.linked.converter.plantuml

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
 * What `--emit-direct-rel-triples` does, and does not do, in this converter.
 *
 * The flag is documented as emitting the `{source} {predicate} {target}` shortcut alongside the
 * qualified relationship resource. Here it emits nothing unless a `--type-mapping` file declares a
 * `predicates:` entry, because the mapping is the only place the predicate is looked up:
 *
 * ```
 * val pred = opts.typeMapping.predicateIri(relTypeName)?.let { vf.createIRI(it) }
 * if (pred != null && opts.emitDirectRelTriples) { … }
 * ```
 *
 * With no mapping that is [TypeMapping.EMPTY], `predicateIri` is null, and the branch that writes
 * both the direct triple and the `rdf:reifies` bridge is skipped.
 *
 * That fallback is available and unused, which is what separates this converter from BPMN. The
 * published UML vocabulary declares `arch:unqualifiedForm` on fourteen relationship classes —
 * `uml:Association arch:unqualifiedForm uml:associatedWith`, and so on through `Realization`,
 * `Dependency`, `Usage`, `Composition` — in the same `uml/onto#` namespace this converter already
 * mints its relationship classes into. The predicate the flag needs is therefore a published fact
 * about the type, not an operator preference, and it is reachable without a mapping file. LeanIX,
 * Backstage and Structurizr all resolve their direct predicate from such a built-in source, which is
 * why the same flag works there unaided.
 *
 * Requiring the operator to hand-write `predicates: Association: uml:associatedWith` restates a
 * fact the ontology already publishes, and getting nothing when they do not is the defect.
 */
class PlantUmlDirectRelTriplesTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val modelId = "test-order"
    private val core = "https://meta.linked.archi/core#"
    private val uml = "https://meta.linked.archi/uml/onto#"

    private val archSource = vf.createIRI(core, "source")
    private val archTarget = vf.createIRI(core, "target")
    private val rdfReifies = vf.createIRI(RDF.NAMESPACE, "reifies")

    /**
     * The mapping key the emitter derives from [RelType]: enum name lowered, first char raised. A
     * plain `-->` between components parses to [RelType.ASSOCIATION], so `Association`.
     */
    private val associationKey = "Association"

    /**
     * `uml:Association arch:unqualifiedForm uml:associatedWith`, from
     * `linked-archi-meta/modelingLanguages/uml/uml-onto.ttl`. Published, not invented here.
     */
    private val associatedWith: IRI = vf.createIRI(uml, "associatedWith")

    /** An operator's own predicate, to prove a declared mapping still wins over the published one. */
    private val houseReferences: IRI = vf.createIRI("https://vocab.example.org/ont#references")

    private val sampleFile: File =
        File(javaClass.classLoader.getResource("sample-component.puml")!!.toURI())

    private class Run(val graph: Model, val reported: List<String>)

    private fun convert(
        emitDirectRelTriples: Boolean = false,
        typeMapping: TypeMapping = TypeMapping.EMPTY,
    ): Run {
        val reported = mutableListOf<String>()
        val pumlModel = PlantUmlParser().parse(sampleFile, modelId)
        val graph = LinkedArchiEmitter { reported += it }.emit(
            pumlModel,
            ConversionOptions(
                inputFile = sampleFile,
                baseIri = base,
                modelId = modelId,
                typeMapping = typeMapping,
                emitDirectRelTriples = emitDirectRelTriples,
            ),
        )
        return Run(graph, reported)
    }

    private fun relationships(graph: Model): List<Resource> =
        graph.filter(null, archSource, null).subjects().toList()

    private fun endpointsOf(graph: Model, rel: Resource): Pair<IRI, IRI> {
        val source = graph.filter(rel, archSource, null).objects().filterIsInstance<IRI>().single()
        val target = graph.filter(rel, archTarget, null).objects().filterIsInstance<IRI>().single()
        return source to target
    }

    // ── The fixture, so nothing below passes vacuously ──────────────────────────

    @Test
    fun `the fixture's component links all parse to Association`() {
        val model = PlantUmlParser().parse(sampleFile, modelId)

        assertEquals(5, model.relationships.size, "sample-component.puml draws five arrows")
        assertTrue(
            model.relationships.all { it.relType == RelType.ASSOCIATION },
            "a plain --> carries LinkDecor.ARROW, which the parser resolves to ASSOCIATION; " +
                "got ${model.relationships.map { it.relType }.distinct()}",
        )
    }

    // ── Default: qualified only ─────────────────────────────────────────────────

    @Test
    fun `without the flag no predicate joins a relationship's endpoints directly`() {
        val run = convert(emitDirectRelTriples = false, typeMapping = mappingWithPredicate())

        relationships(run.graph).forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(
                run.graph.filter(source, null, target).isEmpty(),
                "the flag is off, so the shortcut must not appear even though the mapping declares one",
            )
            assertFalse(run.graph.contains(rel, rdfReifies, null))
        }
    }

    // ── The flag with a mapping: the documented behaviour, which does work ──────

    @Test
    fun `the flag plus a predicates mapping emits the shortcut and the reifies bridge`() {
        val run = convert(emitDirectRelTriples = true, typeMapping = mappingWithPredicate())

        val rels = relationships(run.graph)
        rels.forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(
                run.graph.contains(source, houseReferences, target),
                "the mapping declares a predicate for '$associationKey', so the shortcut is written",
            )
            assertTrue(
                run.graph.contains(rel, rdfReifies, vf.createTripleTerm(source, houseReferences, target)),
                "RDF 1.2 bridge from the relationship resource back to the triple it qualifies",
            )
        }
        assertEquals(rels.size, run.graph.filter(null, rdfReifies, null).size)
    }

    // ── The flag alone: currently a no-op ───────────────────────────────────────

    /**
     * RED until the emitter falls back to the published `arch:unqualifiedForm`.
     *
     * The flag is accepted, no predicate is resolved because no mapping was supplied, and the run
     * writes neither the shortcut nor the bridge — even though `uml-onto.ttl` publishes exactly the
     * predicate that belongs here. An operator who passed the flag to make traversal templates work
     * gets an empty result at query time.
     */
    @Test
    fun `the flag alone emits the published unqualified form, with no mapping supplied`() {
        val run = convert(emitDirectRelTriples = true, typeMapping = TypeMapping.EMPTY)

        val rels = relationships(run.graph)
        assertTrue(rels.isNotEmpty(), "guard: the fixture has relationships")

        rels.forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(
                run.graph.contains(source, associatedWith, target),
                "uml:Association publishes arch:unqualifiedForm uml:associatedWith, so the flag " +
                    "alone is enough to reach it — no --type-mapping should be needed",
            )
            assertTrue(
                run.graph.contains(rel, rdfReifies, vf.createTripleTerm(source, associatedWith, target)),
                "the bridge accompanies the shortcut it describes",
            )
        }
    }

    /** A declared predicate is an override, so the published default must not also be written. */
    @Test
    fun `a declared predicate replaces the published one rather than joining it`() {
        val run = convert(emitDirectRelTriples = true, typeMapping = mappingWithPredicate())

        relationships(run.graph).forEach { rel ->
            val (source, target) = endpointsOf(run.graph, rel)
            assertTrue(run.graph.contains(source, houseReferences, target))
            assertFalse(
                run.graph.contains(source, associatedWith, target),
                "emitting both would state one edge twice under two predicates",
            )
        }
    }

    private fun mappingWithPredicate() =
        TypeMapping(predicates = mapOf(associationKey to houseReferences.stringValue()))
}
