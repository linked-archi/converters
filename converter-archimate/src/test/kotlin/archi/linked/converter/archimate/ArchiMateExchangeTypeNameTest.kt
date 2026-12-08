package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import kotlin.test.assertEquals

/**
 * An Exchange type the published ontology spells differently reaches the ontology's class: the 3.x
 * format's junctions, and the names a 2.1 file still uses for the types ArchiMate 3.0 renamed.
 *
 * Each was emitted as the Exchange name — `am:AndJunction`, `am:UsedBy`, `am:InfrastructureService` —
 * which the ontology does not declare, so the class resolved to nothing and the element shapes, which
 * leave junctions unnamed, required a name of every junction.
 */
class ArchiMateExchangeTypeNameTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val base = "https://example.org/g/"

    private fun exchange(namespace: String, elements: List<Pair<String, String>>, relationships: List<Triple<String, String, String>>): String = """<?xml version="1.0" encoding="UTF-8"?>
<model xmlns="$namespace"
       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
       identifier="id-model">
  <name xml:lang="en">Names</name>
  <elements>
${elements.joinToString("\n") { (id, type) -> "    <element identifier=\"$id\" xsi:type=\"$type\"><name xml:lang=\"en\">$id</name></element>" }}
  </elements>
  <relationships>
${relationships.joinToString("\n") { (id, type, ends) -> "    <relationship identifier=\"$id\" xsi:type=\"$type\" $ends/>" }}
  </relationships>
</model>
"""

    private fun convert(xml: String): Model {
        val parsed = ByteArrayInputStream(xml.toByteArray()).use { ExchangeParser.parse(it, includeViews = false) }
        val config = ConverterConfig(
            base = base,
            modelId = "names",
            nsCore = arch,
            nsArchimate = am,
            nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = false,
            emitDirectRelationshipTriples = true,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(parsed, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), base, RDFFormat.TRIG)
    }

    /** The ArchiMate classes of the concept whose exchange identifier is [id]. */
    private fun classesOf(graph: Model, id: String): Set<String> {
        val subject = graph.filter(null, vf.createIRI("http://www.w3.org/2004/02/skos/core#", "notation"), vf.createLiteral(id))
            .subjects().single()
        return graph.filter(subject, vf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#", "type"), null)
            .objects().map { it.stringValue() }.filter { it.startsWith(am) }.map { it.removePrefix(am) }.toSet()
    }

    @Test
    fun `a 3_x junction is the ontology's Junction_And or Junction_Or`() {
        val graph = convert(
            exchange(
                "http://www.opengroup.org/xsd/archimate/3.0/",
                listOf("id-and" to "AndJunction", "id-or" to "OrJunction"),
                emptyList(),
            ),
        )
        assertEquals(setOf("Junction_And"), classesOf(graph, "id-and"))
        assertEquals(setOf("Junction_Or"), classesOf(graph, "id-or"))
    }

    @Test
    fun `a 2_1 file's names for the types ArchiMate 3 renamed reach the renamed classes`() {
        val graph = convert(
            exchange(
                "http://www.opengroup.org/xsd/archimate",
                listOf(
                    "id-svc" to "InfrastructureService",
                    "id-fn" to "InfrastructureFunction",
                    "id-if" to "InfrastructureInterface",
                    "id-net" to "Network",
                    "id-path" to "CommunicationPath",
                    "id-j" to "Junction",
                    "id-app" to "ApplicationComponent",
                ),
                listOf(
                    Triple("id-used", "UsedByRelationship", "source=\"id-svc\" target=\"id-app\""),
                    Triple("id-real", "RealisationRelationship", "source=\"id-fn\" target=\"id-svc\""),
                    Triple("id-spec", "SpecialisationRelationship", "source=\"id-net\" target=\"id-net\""),
                ),
            ),
        )
        assertEquals(setOf("TechnologyService"), classesOf(graph, "id-svc"))
        assertEquals(setOf("TechnologyFunction"), classesOf(graph, "id-fn"))
        assertEquals(setOf("TechnologyInterface"), classesOf(graph, "id-if"))
        assertEquals(setOf("CommunicationNetwork"), classesOf(graph, "id-net"))
        assertEquals(setOf("Path"), classesOf(graph, "id-path"))
        assertEquals(setOf("Junction_And"), classesOf(graph, "id-j"))
        assertEquals(setOf("Serving"), classesOf(graph, "id-used"))
        assertEquals(setOf("Realization"), classesOf(graph, "id-real"))
        assertEquals(setOf("Specialization"), classesOf(graph, "id-spec"))
        // The published predicates follow the class: a 2.1 used-by is a serving, and says so.
        val serves = vf.createIRI(am, "serves")
        assertEquals(1, graph.filter(null, serves, null).size)
    }
}
