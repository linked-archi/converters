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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime

/**
 * The qualified predicate — from a relationship's source to its resource — is the type's own, as
 * the published ArchiMate ontology declares it (`am:qualifiedRealization` for a Realization), not
 * core's `arch:hasQualifiedRelationship`, which is the fallback for a type that has none. A
 * predicate the mapping declares still wins.
 */
class ArchiMateQualifiedPredicateTest {

    private val vf = SimpleValueFactory.getInstance()
    private val core = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val archSource = vf.createIRI(core, "source")
    private val fallback = vf.createIRI(core, "hasQualifiedRelationship")

    /**
     * The qualified predicates published in
     * `linked-archi-meta/modelingLanguages/archimate/3.2/archimate3.2-onto.ttl` — each declares the
     * class as its `rdfs:range` — for the six kinds the fixture uses. Extracted, not authored.
     */
    private val publishedQualifiedForm = mapOf(
        "Serving" to "qualifiedServing",
        "Flow" to "qualifiedFlow",
        "Composition" to "qualifiedComposition",
        "Realization" to "qualifiedRealization",
        "Assignment" to "qualifiedAssignment",
        "Triggering" to "qualifiedTriggering",
    )

    private val sampleFile: File = File(javaClass.classLoader.getResource("payment-platform.xml")!!.toURI())

    private fun convert(typeMapping: TypeMapping = TypeMapping.EMPTY): Model {
        val exchange = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it, includeViews = false) }
        return LinkedArchiEmitter.build(
            exchange,
            ConverterConfig(
                base = "https://test.linked.archi/",
                modelId = "payment-platform",
                nsCore = core,
                nsArchimate = am,
                nsCoreVis = "https://meta.linked.archi/core-vis#",
                includeViews = false,
                emitDirectRelationshipTriples = false,
                strictTypeMapping = false,
                skipUnmapped = false,
                validateRefs = true,
                typeMapping = typeMapping,
                runTimestamp = OffsetDateTime.now(),
            ),
        ).model
    }

    private fun relationships(graph: Model): List<Resource> = graph.filter(null, archSource, null).subjects().toList()

    private fun sourceOf(graph: Model, rel: Resource): IRI =
        graph.filter(rel, archSource, null).objects().filterIsInstance<IRI>().single()

    private fun kindOf(graph: Model, rel: Resource): String =
        graph.filter(rel, RDF.TYPE, null).objects().filterIsInstance<IRI>().single { it.namespace == am }.localName

    /** The predicates leading from the relationship's source to it. */
    private fun pointersTo(graph: Model, rel: Resource): Set<IRI> =
        graph.filter(sourceOf(graph, rel), null, rel).predicates()

    @Test
    fun `every relationship is reached from its source by its type's own qualified predicate`() {
        val graph = convert()
        val rels = relationships(graph)
        assertEquals(10, rels.size, "payment-platform.xml declares ten relationships")
        assertEquals(publishedQualifiedForm.keys, rels.map { kindOf(graph, it) }.toSet(), "fixture kinds vs the pairs asserted here")
        rels.forEach { rel ->
            val expected = vf.createIRI(am, publishedQualifiedForm.getValue(kindOf(graph, rel)))
            assertEquals(setOf(expected), pointersTo(graph, rel), "${kindOf(graph, rel)}: one pointer, the type's own")
        }
        assertTrue(graph.filter(null, fallback, null).isEmpty(), "no fallback where the ontology publishes the predicate")
    }

    @Test
    fun `a relationship retyped by the mapping, with no qualified predicate for it, takes the fallback`() {
        // am:qualifiedServing has rdfs:range am:Serving: on a resource retyped away from Serving it
        // would entail the class back.
        val house = "https://vocab.example.org/ont#Support"
        val graph = convert(TypeMapping(relationships = mapOf("Serving" to house)))
        relationships(graph).forEach { rel ->
            val retyped = graph.contains(rel, RDF.TYPE, vf.createIRI(house))
            val expected =
                if (retyped) fallback else vf.createIRI(am, publishedQualifiedForm.getValue(kindOf(graph, rel)))
            assertEquals(setOf(expected), pointersTo(graph, rel))
        }
        assertTrue(graph.filter(null, fallback, null).isNotEmpty(), "the fixture has Serving relationships")
    }

    @Test
    fun `a qualified predicate the mapping declares wins over the published one, for its type only`() {
        val house = vf.createIRI("https://vocab.example.org/ont#hasServing")
        val graph = convert(TypeMapping(qualifiedPredicates = mapOf("Serving" to house.stringValue())))
        relationships(graph).forEach { rel ->
            val kind = kindOf(graph, rel)
            val expected = if (kind == "Serving") house else vf.createIRI(am, publishedQualifiedForm.getValue(kind))
            assertEquals(setOf(expected), pointersTo(graph, rel), kind)
        }
    }
}
