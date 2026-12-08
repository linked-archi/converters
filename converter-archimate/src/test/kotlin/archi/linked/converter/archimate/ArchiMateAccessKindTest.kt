package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An access is typed by its kind — `am:ReadAccess`, `am:WriteAccess`, `am:ReadWriteAccess`, or `am:Access`
 * when no kind is stated — as the published ArchiMate 3.2 vocabulary has it, which deprecates the
 * `am:accessType` literal.
 *
 * Every access was `am:Access` with `am:accessType "Read"` beside it, so a query for what reads an object
 * found nothing, and one that took `am:Access` for "kind not stated" took every read for a possible write.
 */
class ArchiMateAccessKindTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val base = "https://example.org/g/"

    /** Accesses from a component to a data object, one per [accessTypes] value (`null`: no attribute). */
    private fun exchange(vararg accessTypes: String?): String {
        val relationships = accessTypes.withIndex().joinToString("\n") { (i, kind) ->
            val attr = kind?.let { """ accessType="$it"""" } ?: ""
            "<relationship identifier=\"id-access-$i\" xsi:type=\"Access\" source=\"id-app\" target=\"id-data\"$attr/>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
       identifier="id-model-access-test">
  <name xml:lang="en">Access Test</name>
  <elements>
    <element identifier="id-app" xsi:type="ApplicationComponent"><name xml:lang="en">CRM</name></element>
    <element identifier="id-data" xsi:type="DataObject"><name xml:lang="en">Customer Data</name></element>
  </elements>
  <relationships>
""" + relationships + """
  </relationships>
</model>
"""
    }

    private fun convert(xml: String, typeMapping: TypeMapping = TypeMapping.EMPTY): Model {
        val parsed = ByteArrayInputStream(xml.toByteArray()).use { ExchangeParser.parse(it, includeViews = false) }
        val config = ConverterConfig(
            base = base,
            modelId = "access-test",
            nsCore = arch,
            nsArchimate = am,
            nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = false,
            emitDirectRelationshipTriples = true,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            typeMapping = typeMapping,
            runTimestamp = OffsetDateTime.now(),
        )
        val baos = ByteArrayOutputStream()
        LinkedArchiEmitter.write(parsed, config, baos, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(baos.toByteArray()), base, RDFFormat.TRIG)
    }

    /** Each access's ArchiMate class, by the relationship's notation (its exchange identifier). */
    private fun kinds(graph: Model): Map<String, String> =
        graph.filter(null, vf.createIRI("http://www.w3.org/2004/02/skos/core#", "notation"), null)
            .filter { it.`object`.stringValue().startsWith("id-access-") }
            .associate { st ->
                st.`object`.stringValue() to graph.filter(st.subject, RDF.TYPE, null).objects()
                    .map { it.stringValue() }
                    .single { it.startsWith(am) }
                    .removePrefix(am)
            }

    @Test
    fun `an access is typed by its kind, write when the attribute is absent`() {
        val graph = convert(exchange("Read", "Write", "ReadWrite", "Access", null))
        assertEquals(
            mapOf(
                "id-access-0" to "ReadAccess",
                "id-access-1" to "WriteAccess",
                "id-access-2" to "ReadWriteAccess",
                "id-access-3" to "Access",
                "id-access-4" to "WriteAccess",
            ),
            kinds(graph),
        )
    }

    @Test
    fun `the deprecated accessType literal is not written`() {
        val graph = convert(exchange("Read", "Write"))
        assertTrue(graph.filter(null, vf.createIRI(am, "accessType"), null).isEmpty())
    }

    /**
     * The kind is the converter's own class for the type, not a retyping: the access keeps the published
     * qualified predicate and the direct `am:accesses` triple it reifies.
     */
    @Test
    fun `a kind of access keeps the published predicates`() {
        val graph = convert(exchange("Read"))
        val access = graph.filter(null, RDF.TYPE, vf.createIRI(am, "ReadAccess")).subjects().single()
        assertEquals(
            setOf("${am}qualifiedAccess"),
            graph.filter(null, null, access).predicates().map { it.stringValue() }.toSet(),
        )
        assertEquals(1, graph.filter(null, vf.createIRI(am, "accesses"), null).size)
        assertEquals(1, graph.filter(access, vf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#", "reifies"), null).size)
    }

    /** A class the type mapping names for accesses is the operator's choice, and wins. */
    @Test
    fun `a class the type mapping names wins over the kind`() {
        val house = "https://vocab.example.org/ont#DataUse"
        val graph = convert(exchange("Read"), TypeMapping(relationships = mapOf("Access" to house)))
        assertEquals(1, graph.filter(null, RDF.TYPE, vf.createIRI(house)).size)
        assertTrue(graph.filter(null, RDF.TYPE, vf.createIRI(am, "ReadAccess")).isEmpty())
    }

    /** A value the exchange format does not define states no kind: `am:Access`. */
    @Test
    fun `an access type the format does not define is an access of no stated kind`() {
        assertEquals(mapOf("id-access-0" to "Access"), kinds(convert(exchange("Borrow"))))
    }
}
