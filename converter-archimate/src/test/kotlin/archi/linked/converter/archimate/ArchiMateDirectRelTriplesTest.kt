package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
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
import java.nio.file.Files
import java.time.OffsetDateTime

/**
 * What `--emit-direct-rel-triples` does, and does not do, in this converter.
 *
 * The flag is documented as emitting the `{source} {predicate} {target}` shortcut alongside the
 * qualified relationship resource. Here it emits nothing unless a `--type-mapping` file declares a
 * `predicates:` entry, because the mapping is the only place the predicate is looked up:
 *
 * ```
 * if (config.emitDirectRelationshipTriples) {
 *     val predIriString = mappingFor(config.typeMapping.predicates, r.type, "relationship")
 *     if (!predIriString.isNullOrBlank()) { … }
 * }
 * ```
 *
 * `mappingFor` tries the ontology name then the raw Exchange name and returns null if neither is in
 * the table. `ConvertCommand` defaults `typeMapping` to [TypeMapping.EMPTY], so an ordinary run
 * resolves nothing and the branch that writes both the direct triple and the `rdf:reifies` bridge is
 * skipped. Every existing test in this module pins `emitDirectRelationshipTriples = false`, which is
 * why that has gone unnoticed.
 *
 * The fallback is available and unused. The published ArchiMate vocabulary declares
 * `arch:unqualifiedForm` on eleven relationship classes — `am:Serving arch:unqualifiedForm
 * am:serves`, `am:Flow arch:unqualifiedForm am:flowsTo`, and so on — in the same `archimate3/onto#`
 * namespace this converter already falls back to when minting relationship classes. The predicate
 * the flag needs is a published fact about the type, reachable without a mapping file. LeanIX,
 * Backstage and Structurizr all resolve theirs from such a source, which is why the same flag works
 * there unaided.
 */
class ArchiMateDirectRelTriplesTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://test.linked.archi/"
    private val modelId = "payment-platform"
    private val core = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"

    private val archSource = vf.createIRI(core, "source")
    private val archTarget = vf.createIRI(core, "target")
    private val rdfReifies = vf.createIRI(RDF.NAMESPACE, "reifies")

    /**
     * `arch:unqualifiedForm` as published in
     * `linked-archi-meta/modelingLanguages/archimate/3.2/archimate3.2-onto.ttl`, keyed by the
     * relationship class local name this converter mints. Only the six kinds the fixture uses.
     * Extracted, not authored — the same pairs the APM keeps in `fixtures/unqualified-forms.json`.
     */
    private val publishedUnqualifiedForm = mapOf(
        "Serving" to "serves",
        "Flow" to "flowsTo",
        "Composition" to "composedOf",
        "Realization" to "realizes",
        "Assignment" to "assignedTo",
        "Triggering" to "triggers",
    )

    /** An operator's own predicate, to prove a declared mapping still wins over the published one. */
    private val houseServes: IRI = vf.createIRI("https://vocab.example.org/ont#serves")

    private val sampleFile: File =
        File(javaClass.classLoader.getResource("payment-platform.xml")!!.toURI())

    private fun convert(
        emitDirectRelationshipTriples: Boolean = false,
        typeMapping: TypeMapping = TypeMapping.EMPTY,
    ): Model {
        val exchange = Files.newInputStream(sampleFile.toPath()).use {
            ExchangeParser.parse(it, includeViews = false)
        }
        return LinkedArchiEmitter.build(
            exchange,
            ConverterConfig(
                base = base,
                modelId = modelId,
                nsCore = core,
                nsArchimate = am,
                nsCoreVis = "https://meta.linked.archi/core-vis#",
                includeViews = false,
                emitDirectRelationshipTriples = emitDirectRelationshipTriples,
                strictTypeMapping = false,
                skipUnmapped = false,
                validateRefs = true,
                typeMapping = typeMapping,
                runTimestamp = OffsetDateTime.now(),
            ),
        ).model
    }

    private fun mappingWithPredicate() =
        TypeMapping(predicates = mapOf("Serving" to houseServes.stringValue()))

    private fun relationships(graph: Model): List<Resource> =
        graph.filter(null, archSource, null).subjects().toList()

    private fun endpointsOf(graph: Model, rel: Resource): Pair<IRI, IRI> {
        val source = graph.filter(rel, archSource, null).objects().filterIsInstance<IRI>().single()
        val target = graph.filter(rel, archTarget, null).objects().filterIsInstance<IRI>().single()
        return source to target
    }

    /** The relationship's own ArchiMate class local name, e.g. `Serving`. */
    private fun kindOf(graph: Model, rel: Resource): String =
        graph.filter(rel, RDF.TYPE, null).objects()
            .filterIsInstance<IRI>()
            .single { it.namespace == am }
            .localName

    // ── The fixture, so nothing below passes vacuously ──────────────────────────

    @Test
    fun `every relationship in the fixture has a published unqualified form`() {
        val graph = convert()
        val rels = relationships(graph)

        assertEquals(10, rels.size, "payment-platform.xml declares ten relationships")
        val kinds = rels.map { kindOf(graph, it) }.toSet()
        assertEquals(publishedUnqualifiedForm.keys, kinds, "fixture kinds vs the pairs asserted here")
    }

    // ── Default: qualified only ─────────────────────────────────────────────────

    @Test
    fun `without the flag no predicate joins a relationship's endpoints directly`() {
        val graph = convert(emitDirectRelationshipTriples = false, typeMapping = mappingWithPredicate())

        relationships(graph).forEach { rel ->
            val (source, target) = endpointsOf(graph, rel)
            assertTrue(
                graph.filter(source, null, target).isEmpty(),
                "the flag is off, so the shortcut must not appear even though the mapping declares one",
            )
            assertFalse(graph.contains(rel, rdfReifies, null))
        }
    }

    // ── The flag with a mapping: the documented behaviour, which does work ──────

    @Test
    fun `the flag plus a predicates mapping emits the shortcut and the reifies bridge`() {
        val graph = convert(emitDirectRelationshipTriples = true, typeMapping = mappingWithPredicate())

        val serving = relationships(graph).filter { kindOf(graph, it) == "Serving" }
        assertEquals(2, serving.size, "guard: the fixture has two ServingRelationships")

        serving.forEach { rel ->
            val (source, target) = endpointsOf(graph, rel)
            assertTrue(
                graph.contains(source, houseServes, target),
                "the mapping declares a predicate for 'Serving', so the shortcut is written",
            )
            assertTrue(
                graph.contains(rel, rdfReifies, vf.createTripleTerm(source, houseServes, target)),
                "RDF 1.2 bridge from the relationship resource back to the triple it qualifies",
            )
        }
    }

    // ── The flag alone: currently a no-op ───────────────────────────────────────

    /**
     * RED until the emitter falls back to the published `arch:unqualifiedForm`.
     *
     * The flag is accepted, no predicate is resolved because no mapping was supplied, and the run
     * writes neither the shortcut nor the bridge — even though `archimate3.2-onto.ttl` publishes
     * exactly the predicate that belongs on each of these ten relationships. An operator who passed
     * the flag to make traversal templates work gets an empty result at query time.
     */
    @Test
    fun `the flag alone emits the published unqualified form, with no mapping supplied`() {
        val graph = convert(emitDirectRelationshipTriples = true, typeMapping = TypeMapping.EMPTY)

        val rels = relationships(graph)
        assertTrue(rels.isNotEmpty(), "guard: the fixture has relationships")

        rels.forEach { rel ->
            val kind = kindOf(graph, rel)
            val expected = vf.createIRI(am, publishedUnqualifiedForm.getValue(kind))
            val (source, target) = endpointsOf(graph, rel)
            assertTrue(
                graph.contains(source, expected, target),
                "am:$kind publishes arch:unqualifiedForm am:${expected.localName}, so the flag alone " +
                    "is enough to reach it — no --type-mapping should be needed",
            )
            assertTrue(
                graph.contains(rel, rdfReifies, vf.createTripleTerm(source, expected, target)),
                "the bridge accompanies the shortcut it describes",
            )
        }
    }

    /**
     * A declared predicate is an override for the type it names, and must not silence the rest.
     *
     * Mapping only `Serving` should leave the other nine relationships on their published form. The
     * present all-or-nothing behaviour means an operator mapping one type loses the other nine
     * without being told.
     */
    @Test
    fun `mapping one type overrides that type only, leaving the rest on their published form`() {
        val graph = convert(emitDirectRelationshipTriples = true, typeMapping = mappingWithPredicate())

        relationships(graph).forEach { rel ->
            val kind = kindOf(graph, rel)
            val (source, target) = endpointsOf(graph, rel)
            if (kind == "Serving") {
                assertTrue(graph.contains(source, houseServes, target))
                assertFalse(
                    graph.contains(source, vf.createIRI(am, "serves"), target),
                    "emitting both would state one edge twice under two predicates",
                )
            } else {
                val expected = vf.createIRI(am, publishedUnqualifiedForm.getValue(kind))
                assertTrue(
                    graph.contains(source, expected, target),
                    "am:$kind was not remapped, so it keeps its published unqualified form",
                )
            }
        }
    }
}
