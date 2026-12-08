package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import kotlin.test.assertEquals

/**
 * A connection's route holds its two ends as well as its bendpoints (`--emit-line-ends`, [archi.linked.converter.archimate.rdf.LineEnds]),
 * one case of each in `line-ends.xml`. la-gram's import of the same file gives the same routes: its
 * `archimate-line-ends` fixture is this file and the converter's output of it.
 */
class ArchiMateLineEndsTest {

    private val vf = SimpleValueFactory.getInstance()
    private val vis = "https://meta.linked.archi/core-vis#"
    private val base = "https://example.org/g/"
    private val view = "${base}model/line-ends/view/v-ends"

    private fun config(emitLineEnds: Boolean = true) = ConverterConfig(
        base = base,
        modelId = "line-ends",
        nsCore = "https://meta.linked.archi/core#",
        nsArchimate = "https://meta.linked.archi/archimate3/onto#",
        nsCoreVis = vis,
        includeViews = true,
        emitDirectRelationshipTriples = true,
        strictTypeMapping = false,
        skipUnmapped = false,
        validateRefs = true,
        typeMapping = TypeMapping.EMPTY,
        runTimestamp = OffsetDateTime.parse("2026-11-30T10:00:00Z"),
        emitLineEnds = emitLineEnds,
    )

    private fun convert(emitLineEnds: Boolean = true): Model {
        val parsed = javaClass.getResourceAsStream("/line-ends.xml")!!.use { ExchangeParser.parse(it, includeViews = true) }
        return LinkedArchiEmitter.build(parsed, config(emitLineEnds)).model
    }

    /** Each connection's route, by its id: its points in order, as whole numbers. */
    private fun routes(graph: Model): Map<String, List<Pair<Int, Int>>> {
        val links = graph.filter(null, RDF.TYPE, vf.createIRI(vis, "Link")).subjects().map { it.stringValue() }
        return links.associate { link ->
            val points = mutableListOf<Pair<Int, Int>>()
            var cell: Value? = graph.filter(vf.createIRI(link), vf.createIRI(vis, "points"), null).objects().singleOrNull()
            while (cell != null && cell != RDF.NIL) {
                val point = graph.filter(cell as Resource, RDF.FIRST, null).objects().single() as Resource
                val coordinate = { axis: String -> graph.filter(point, vf.createIRI(vis, "point-$axis"), null).objects().single().stringValue().toDouble().toInt() }
                points += coordinate("x") to coordinate("y")
                cell = graph.filter(cell, RDF.REST, null).objects().single()
            }
            link.removePrefix("$view#link-") to points.toList()
        }
    }

    @Test
    fun `a connection's route holds its ends, where its neighbouring points put them`() {
        assertEquals(
            mapOf(
                "c-bend" to listOf(816 to 494, 468 to 494, 468 to 475),
                "c-corner" to listOf(960 to 521, 960 to 578, 504 to 575),
                "c-vertical" to listOf(936 to 324, 936 to 241),
                "c-horizontal" to listOf(876 to 105, 504 to 105),
                "c-two-bends" to listOf(912 to 241, 912 to 276, 480 to 276, 480 to 247),
                "c-nested" to emptyList(),
                "c-note" to listOf(250 to 360, 384 to 420),
                "c-on-line" to listOf(690 to 600, 690 to 560),
            ),
            routes(convert()),
        )
    }

    @Test
    fun `--no-emit-line-ends writes the bendpoints only`() {
        assertEquals(
            mapOf(
                "c-bend" to listOf(468 to 494),
                "c-corner" to listOf(960 to 578),
                "c-vertical" to emptyList(),
                "c-horizontal" to emptyList(),
                "c-two-bends" to listOf(912 to 276, 480 to 276),
                "c-nested" to emptyList(),
                "c-note" to emptyList(),
                "c-on-line" to listOf(690 to 560),
            ),
            routes(convert(emitLineEnds = false)),
        )
    }
}
