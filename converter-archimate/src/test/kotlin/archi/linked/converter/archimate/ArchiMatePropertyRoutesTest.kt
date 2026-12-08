package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.ConversionStats
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.OWL
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every element property reaches the graph by one of five routes, and none of them loses the value.
 *
 * `@type` used to be the exception. When its value resolved to no class IRI — a bare local name with no
 * `--ns-vocab`, or a prefixed name whose prefix nothing declares — the property was discarded outright:
 * no `rdf:type`, no `schema:additionalProperty` pair, and nothing in the run output. Every other key
 * falls back to the pair form, so an author writing `@type: ManagedService` and converting without
 * `--ns-vocab` contributed nothing and was told nothing.
 */
class ArchiMatePropertyRoutesTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val vis = "https://meta.linked.archi/core-vis#"
    private val base = "https://example.org/g/"
    private val vocab = "https://vocab.example.org/tam#"
    private val globalNs = "https://example.org/g/global/"

    private val element: IRI get() = vf.createIRI("${base}model/probe/element/id-ac-orders")

    /** An Exchange model whose single element carries [properties] as key/value pairs, in order. */
    private fun exchange(vararg properties: Pair<String, String>): String {
        val refs = properties.indices.joinToString("\n") { i ->
            "      <property propertyDefinitionRef=\"pd-$i\">" +
                "<value xml:lang=\"en\">${properties[i].second}</value></property>"
        }
        val defs = properties.indices.joinToString("\n") { i ->
            "    <propertyDefinition identifier=\"pd-$i\">" +
                "<name xml:lang=\"en\">${properties[i].first}</name></propertyDefinition>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
       identifier="id-model-probe">
  <name xml:lang="en">Probe</name>
  <elements>
    <element identifier="id-ac-orders" xsi:type="ApplicationComponent">
      <name xml:lang="en">Order Service</name>
""" + refs + """
    </element>
  </elements>
  <propertyDefinitions>
""" + defs + """
  </propertyDefinitions>
</model>
"""
    }

    private fun convert(
        xml: String,
        nsVocab: String? = null,
        nsGlobalId: String? = null,
        namespaces: Map<String, String> = emptyMap(),
    ): Pair<Model, ConversionStats> {
        val parsed = ByteArrayInputStream(xml.toByteArray()).use { ExchangeParser.parse(it, includeViews = false) }
        val built = LinkedArchiEmitter.build(
            parsed,
            ConverterConfig(
                base = base,
                modelId = "probe",
                nsCore = arch,
                nsArchimate = am,
                nsCoreVis = vis,
                includeViews = false,
                emitDirectRelationshipTriples = false,
                strictTypeMapping = false,
                skipUnmapped = false,
                validateRefs = false,
                typeMapping = TypeMapping(namespaces = namespaces),
                runTimestamp = OffsetDateTime.now(),
                nsVocab = nsVocab,
                nsGlobalId = nsGlobalId,
            ),
        )
        return built.model to built.stats
    }

    /** The `schema:additionalProperty` pairs on the element, as key to value. */
    private fun Model.pairs(): Map<String, String> {
        val schemaName = vf.createIRI("https://schema.org/name")
        val schemaValue = vf.createIRI("https://schema.org/value")
        return filter(element, vf.createIRI("https://schema.org/additionalProperty"), null)
            .objects()
            .mapNotNull { it as? Resource }
            .mapNotNull { node ->
                val k = filter(node, schemaName, null).objects().firstOrNull()?.stringValue()
                val v = filter(node, schemaValue, null).objects().firstOrNull()?.stringValue()
                if (k != null && v != null) k to v else null
            }
            .toMap()
    }

    private fun Model.types(): List<String> =
        filter(element, RDF.TYPE, null).map { it.`object`.stringValue() }.sorted()

    // ── @type that resolves ─────────────────────────────────────────────────

    @Test
    fun `an absolute IRI becomes an extra type, with no namespace option needed`() {
        val (graph, stats) = convert(exchange("@type" to "https://vocab.example.org/tam#RevenueSystem"))
        assertTrue(graph.types().contains("https://vocab.example.org/tam#RevenueSystem"), "was ${graph.types()}")
        assertTrue(stats.unresolvedTypes.isEmpty())
        assertTrue(graph.pairs().isEmpty(), "a resolved @type does not also travel as a pair")
    }

    @Test
    fun `a bare local name resolves against --ns-vocab`() {
        val (graph, stats) = convert(exchange("@type" to "ManagedService"), nsVocab = vocab)
        assertTrue(graph.types().contains("${vocab}ManagedService"), "was ${graph.types()}")
        assertTrue(stats.unresolvedTypes.isEmpty())
    }

    @Test
    fun `a prefixed name resolves against a declared prefix`() {
        val (graph, stats) = convert(
            exchange("@type" to "tam:RevenueSystem"),
            namespaces = mapOf("tam" to vocab),
        )
        assertTrue(graph.types().contains("${vocab}RevenueSystem"), "was ${graph.types()}")
        assertTrue(stats.unresolvedTypes.isEmpty())
    }

    // ── @type that does not ─────────────────────────────────────────────────

    @Test
    fun `a bare local name with no --ns-vocab keeps its value as a pair`() {
        // The defect: this used to emit nothing at all.
        val (graph, stats) = convert(exchange("@type" to "ManagedService"))

        assertEquals(mapOf("@type" to "ManagedService"), graph.pairs())
        assertEquals(setOf("ManagedService"), stats.unresolvedTypes)
        assertTrue(
            graph.types().none { it.endsWith("ManagedService") },
            "no class was resolved, so none is claimed: ${graph.types()}",
        )
    }

    @Test
    fun `a prefixed name whose prefix nothing declares keeps its value as a pair`() {
        val (graph, stats) = convert(exchange("@type" to "unmapped:Thing"))
        assertEquals(mapOf("@type" to "unmapped:Thing"), graph.pairs())
        assertEquals(setOf("unmapped:Thing"), stats.unresolvedTypes)
    }

    @Test
    fun `the element keeps every class it had, and gains none it did not`() {
        val (graph, _) = convert(exchange("@type" to "ManagedService"))
        assertEquals(
            listOf(
                "${arch}Element",
                "${arch}ModelConcept",
                "${am}ApplicationComponent",
            ).sorted(),
            graph.types(),
        )
    }

    // ── Every route keeps its value ─────────────────────────────────────────

    @Test
    fun `no property is lost, whatever route it takes`() {
        // One of each, converted with no namespace options at all: the case where the fewest routes
        // resolve, so the pair form has to carry the most.
        val (graph, stats) = convert(
            exchange(
                ":gitUrl" to "https://git.example.org/group/a",
                "gitUrl" to "https://git.example.org/group/b",
                "@id" to "APP-0042",
                "@type" to "ManagedService",
                "unmapped:thing" to "dropped prefix",
            )
        )

        assertEquals(
            mapOf(
                ":gitUrl" to "https://git.example.org/group/a",
                "gitUrl" to "https://git.example.org/group/b",
                "@id" to "APP-0042",
                "@type" to "ManagedService",
                "unmapped:thing" to "dropped prefix",
            ),
            graph.pairs(),
            "every value survives, even where no namespace could promote it",
        )
        assertEquals(setOf("ManagedService"), stats.unresolvedTypes)
        assertTrue(
            stats.undefinedProperties.containsAll(setOf("gitUrl", "unmapped:thing")),
            "was ${stats.undefinedProperties}",
        )
    }

    @Test
    fun `with the namespace options set, each route promotes and nothing is left in a pair`() {
        val (graph, stats) = convert(
            exchange(
                ":gitUrl" to "https://git.example.org/group/a",
                "@id" to "APP-0042",
                "@type" to "ManagedService",
                "schema:award" to "Platform of the year",
            ),
            nsVocab = vocab,
            nsGlobalId = globalNs,
            namespaces = mapOf("schema" to "https://schema.org/"),
        )

        assertEquals(
            listOf("https://git.example.org/group/a"),
            graph.filter(element, vf.createIRI("${vocab}gitUrl"), null).map { it.`object`.stringValue() },
        )
        assertEquals(
            listOf("${globalNs}APP-0042"),
            graph.filter(element, OWL.SAMEAS, null).map { it.`object`.stringValue() },
        )
        assertTrue(graph.types().contains("${vocab}ManagedService"), "was ${graph.types()}")
        assertEquals(
            listOf("Platform of the year"),
            graph.filter(element, vf.createIRI("https://schema.org/award"), null)
                .map { it.`object`.stringValue() },
        )
        assertTrue(graph.pairs().isEmpty(), "was ${graph.pairs()}")
        assertTrue(stats.unresolvedTypes.isEmpty())
    }
}
