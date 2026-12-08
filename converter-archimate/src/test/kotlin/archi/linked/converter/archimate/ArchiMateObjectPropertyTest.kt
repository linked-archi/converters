package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConversionStats
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A property key declared under `object-properties:` emits a **link**, not a literal.
 *
 * Without it every ArchiMate property value is a string, so a published `owl:ObjectProperty` cannot be
 * populated from a model: `arch:architectureState = Target` produced `arch:architectureState "Target"`,
 * which violates that property's `rdfs:range :ArchitectureState` and loses the IRI join to the state
 * vocabulary, so a query cannot follow it. The only alternatives were to fork the term as a local
 * datatype property or to leave the fact out of the graph.
 *
 * Declared in `--type-mapping` rather than read off the ontology, because conversion is offline, an
 * organisation's own vocabulary is usually unpublished, and links versus literals are stated rather than
 * inferred everywhere else in this project.
 */
class ArchiMateObjectPropertyTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val vis = "https://meta.linked.archi/core-vis#"
    private val base = "https://example.org/la/"
    private val vocab = "https://metadata.example.org/tam#"

    private val relationship: IRI get() = vf.createIRI("${base}model/probe/relationship/id-rel")
    private val element: IRI get() = vf.createIRI("${base}model/probe/element/id-a")

    /**
     * A model with one Realization relationship carrying [properties].
     *
     * A relationship rather than an element because that is the request's case, and because core permits
     * it: `arch:architectureState` declares only an `rdfs:range`, and the converted relationship is
     * typed `arch:QualifiedRelationship, arch:ModelConcept`, so it is a legitimate subject.
     */
    private fun exchange(vararg properties: Pair<String, String?>, onElement: Boolean = false): String {
        val refs = properties.indices.joinToString("\n") { i ->
            val v = properties[i].second
            if (v == null) "        <property propertyDefinitionRef=\"pd-$i\"/>"
            else "        <property propertyDefinitionRef=\"pd-$i\">" +
                "<value xml:lang=\"en\">$v</value></property>"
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
    <element identifier="id-a" xsi:type="ApplicationComponent">
      <name xml:lang="en">A</name>
""" + (if (onElement) refs else "") + """
    </element>
    <element identifier="id-b" xsi:type="ApplicationService">
      <name xml:lang="en">B</name>
    </element>
  </elements>
  <relationships>
    <relationship identifier="id-rel" source="id-a" target="id-b" xsi:type="Realization">
""" + (if (onElement) "" else refs) + """
    </relationship>
  </relationships>
  <propertyDefinitions>
""" + defs + """
  </propertyDefinitions>
</model>
"""
    }

    private fun convert(
        xml: String,
        objectProperties: Set<String> = emptySet(),
        namespaces: Map<String, String> = mapOf("arch" to arch),
        nsVocab: String? = vocab,
    ): Pair<Model, ConversionStats> {
        val parsed = ByteArrayInputStream(xml.toByteArray()).use { ExchangeParser.parse(it, includeViews = false) }
        val built = LinkedArchiEmitter.build(
            parsed,
            ConverterConfig(
                base = base, modelId = "probe",
                nsCore = arch, nsArchimate = am, nsCoreVis = vis,
                includeViews = false,
                emitDirectRelationshipTriples = false,
                strictTypeMapping = false, skipUnmapped = false, validateRefs = false,
                typeMapping = TypeMapping(namespaces = namespaces, objectProperties = objectProperties),
                runTimestamp = OffsetDateTime.now(),
                nsVocab = nsVocab,
            ),
        )
        return built.model to built.stats
    }

    private fun Model.objectsOf(subject: IRI, predicate: String): List<String> =
        filter(subject, vf.createIRI(predicate), null).map { it.`object`.stringValue() }.sorted()

    private fun Model.isIri(subject: IRI, predicate: String): Boolean =
        filter(subject, vf.createIRI(predicate), null).objects().all { it is IRI }

    private fun Model.pairs(subject: IRI): Map<String, String> {
        val schemaName = vf.createIRI("https://schema.org/name")
        val schemaValue = vf.createIRI("https://schema.org/value")
        return filter(subject, vf.createIRI("https://schema.org/additionalProperty"), null)
            .objects().mapNotNull { it as? Resource }
            .mapNotNull { node ->
                val k = filter(node, schemaName, null).objects().firstOrNull()?.stringValue()
                val v = filter(node, schemaValue, null).objects().firstOrNull()?.stringValue()
                if (k != null && v != null) k to v else null
            }.toMap()
    }

    // ── The request's case ──────────────────────────────────────────────────

    @Test
    fun `a declared key emits a link into the published state vocabulary`() {
        val (graph, stats) = convert(
            exchange("arch:architectureState" to "arch:Target"),
            objectProperties = setOf("arch:architectureState"),
        )

        assertEquals(listOf("${arch}Target"), graph.objectsOf(relationship, "${arch}architectureState"))
        assertTrue(graph.isIri(relationship, "${arch}architectureState"), "the object must be an IRI")
        assertTrue(stats.unresolvedObjectValues.isEmpty())
        assertTrue(graph.pairs(relationship).isEmpty())
    }

    @Test
    fun `without the declaration the same property is still a literal`() {
        // The behaviour every other key has, and the behaviour anyone not using the option keeps.
        val (graph, _) = convert(exchange("arch:architectureState" to "arch:Target"))
        assertEquals(listOf("arch:Target"), graph.objectsOf(relationship, "${arch}architectureState"))
        assertTrue(!graph.isIri(relationship, "${arch}architectureState"))
    }

    @Test
    fun `it works on an element as well as a relationship`() {
        val (graph, _) = convert(
            exchange("arch:architectureState" to "arch:Baseline", onElement = true),
            objectProperties = setOf("arch:architectureState"),
        )
        assertEquals(listOf("${arch}Baseline"), graph.objectsOf(element, "${arch}architectureState"))
    }

    // ── The three value forms ───────────────────────────────────────────────

    @Test
    fun `an absolute IRI value is used as written`() {
        val (graph, _) = convert(
            exchange(":realizes" to "https://kg.example.org/cap/CAP-1"),
            objectProperties = setOf(":realizes"),
        )
        assertEquals(
            listOf("https://kg.example.org/cap/CAP-1"),
            graph.objectsOf(relationship, "${vocab}realizes"),
        )
    }

    @Test
    fun `a prefixed value resolves through a declared prefix, which beats the vocab fallback`() {
        val (graph, _) = convert(
            exchange(":realizes" to "kg:CAP-1"),
            objectProperties = setOf(":realizes"),
            namespaces = mapOf("arch" to arch, "kg" to "https://kg.example.org/cap/"),
        )
        assertEquals(
            listOf("https://kg.example.org/cap/CAP-1"),
            graph.objectsOf(relationship, "${vocab}realizes"),
        )
    }

    @Test
    fun `a bare value resolves against --ns-vocab`() {
        val (graph, _) = convert(
            exchange(":realizes" to "CAP-1"),
            objectProperties = setOf(":realizes"),
        )
        assertEquals(listOf("${vocab}CAP-1"), graph.objectsOf(relationship, "${vocab}realizes"))
    }

    @Test
    fun `a colon-prefixed key promotes into the vocab namespace, as it does for a literal`() {
        val (graph, _) = convert(
            exchange(":architectureState" to "arch:Target"),
            objectProperties = setOf(":architectureState"),
        )
        assertEquals(listOf("${arch}Target"), graph.objectsOf(relationship, "${vocab}architectureState"))
    }

    // ── What is refused ────────────────────────────────────────────────────

    @Test
    fun `a value that resolves to nothing is kept as a pair, never as a literal on the predicate`() {
        // Emitting the string on the predicate would satisfy the shape of the triple and contradict the
        // property's range, which is the defect the whole option exists to remove.
        val (graph, stats) = convert(
            exchange("arch:architectureState" to "Target"),
            objectProperties = setOf("arch:architectureState"),
            nsVocab = null,
        )

        assertTrue(
            graph.objectsOf(relationship, "${arch}architectureState").isEmpty(),
            "was ${graph.objectsOf(relationship, "${arch}architectureState")}",
        )
        assertEquals(mapOf("arch:architectureState" to "Target"), graph.pairs(relationship))
        assertEquals(setOf("arch:architectureState = Target"), stats.unresolvedObjectValues)
    }

    @Test
    fun `a declared key whose prefix nothing declares falls back like any unpromotable key`() {
        val (graph, stats) = convert(
            exchange("nowhere:realizes" to "arch:Target"),
            objectProperties = setOf("nowhere:realizes"),
        )
        assertEquals(mapOf("nowhere:realizes" to "arch:Target"), graph.pairs(relationship))
        assertTrue(stats.undefinedProperties.contains("nowhere:realizes"), "was ${stats.undefinedProperties}")
        assertTrue(stats.unresolvedObjectValues.isEmpty(), "the value was fine; the key was not")
    }

    @Test
    fun `a declared key with no value emits nothing at all`() {
        // A key with no value says nothing, so it mints no link and no bogus IRI.
        val (graph, stats) = convert(
            exchange("arch:architectureState" to null),
            objectProperties = setOf("arch:architectureState"),
        )
        assertTrue(graph.objectsOf(relationship, "${arch}architectureState").isEmpty())
        assertTrue(stats.unresolvedObjectValues.isEmpty())
    }

    // ── Declaration parsing ─────────────────────────────────────────────────

    @Test
    fun `object-properties accepts a list and a single value`() {
        val list = TypeMapping.loadOrEmpty(
            java.io.File.createTempFile("type-mapping", ".yaml").apply {
                writeText("object-properties:\n  - arch:architectureState\n  - ':realizes'\n")
                deleteOnExit()
            }
        )
        assertEquals(setOf("arch:architectureState", ":realizes"), list.objectProperties)
        assertTrue(list.isObjectProperty("arch:architectureState"))
        assertTrue(!list.isObjectProperty("arch:approvalState"))

        val single = TypeMapping.loadOrEmpty(
            java.io.File.createTempFile("type-mapping", ".yaml").apply {
                writeText("object-properties: arch:architectureState\n")
                deleteOnExit()
            }
        )
        assertEquals(setOf("arch:architectureState"), single.objectProperties)
    }
}
