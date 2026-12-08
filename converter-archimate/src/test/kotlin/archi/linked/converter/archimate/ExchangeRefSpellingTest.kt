package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeModel
import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * The Open Exchange format renamed its cross-reference attributes between versions, and both
 * spellings are in the wild.
 *
 * ArchiMate 2.1 (`archimate_v2p1.xsd`) writes them lowercase — `elementref`, `relationshipref`,
 * `identifierref` — and 3.x writes them camelCase. This matters more than a casing quibble because
 * the canonical ArchiSurance model The Open Group publishes is a 2.1 file, and reading only the 3.x
 * spelling discarded three things from it without a single warning:
 *
 *  - all 237 view nodes lost their element reference, so each was typed `arch-vis:Node` rather than
 *    `ArchNode`, carried no `archvis:archElement`, and got no `arch:inView`;
 *  - all 199 view connections lost their relationship reference;
 *  - all 317 organization items lost their target, so the model produced no `arch:Folder` at all.
 *
 * Every one of those is an *optional* attribute, so its absence was indistinguishable from a
 * document that genuinely had none. That is why these are pinned: the failure mode is silence.
 *
 * Each test asserts the two spellings agree, rather than asserting the lowercase one works in
 * isolation. Agreement is the property that matters — a fix that read 2.1 and broke 3.x would pass
 * a one-sided test.
 */
class ExchangeRefSpellingTest {

    private val vf = SimpleValueFactory.getInstance()
    private val archNs = "https://meta.linked.archi/core#"
    private val visNs = "https://meta.linked.archi/core-vis#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "spelling"

    /**
     * One document in two spellings. [ref] is interpolated into the three reference attributes, so
     * the only difference between the two parses is the casing under test.
     */
    private fun document(ref: (String) -> String) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model">
          <name xml:lang="en">Spelling</name>
          <elements>
            <element identifier="id-e1" xsi:type="ApplicationComponent">
              <name xml:lang="en">Portal</name>
            </element>
            <element identifier="id-e2" xsi:type="ApplicationService">
              <name xml:lang="en">Auth</name>
            </element>
          </elements>
          <relationships>
            <relationship identifier="id-r1" xsi:type="ServingRelationship"
                          source="id-e2" target="id-e1"/>
          </relationships>
          <organizations>
            <item>
              <label xml:lang="en">Application</label>
              <item ${ref("identifierRef")}="id-e1"/>
              <item ${ref("identifierRef")}="id-e2"/>
            </item>
          </organizations>
          <views>
            <view identifier="id-v1" xsi:type="Diagram">
              <name xml:lang="en">Overview</name>
              <node identifier="id-n1" ${ref("elementRef")}="id-e1"
                    x="10" y="20" w="120" h="55"/>
              <node identifier="id-n2" ${ref("elementRef")}="id-e2"
                    x="10" y="120" w="120" h="55"/>
              <connection identifier="id-c1" ${ref("relationshipRef")}="id-r1"
                          source="id-n2" target="id-n1"/>
            </view>
          </views>
        </model>
    """.trimIndent()

    private val camelCase = document { it }

    /**
     * The 2.1 form: lowercase reference attributes, and `<organization>` rather than
     * `<organizations>`. The element was renamed in the same version bump, and missing it had the
     * same silent effect — the folder-tree scan never armed, so every `<item>` was skipped even once
     * the attributes read correctly.
     */
    private val lowercase = document { it.lowercase() }
        .replace("<organizations>", "<organization>")
        .replace("</organizations>", "</organization>")

    private fun parse(xml: String): ExchangeModel =
        ByteArrayInputStream(xml.toByteArray()).use { ExchangeParser.parse(it, includeViews = true) }

    private fun emit(xml: String): org.eclipse.rdf4j.model.Model {
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = archNs,
            nsArchimate = "https://meta.linked.archi/archimate3/onto#",
            nsCoreVis = visNs,
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(parse(xml), config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    // ── The parser ───────────────────────────────────────────────────────────

    @Test
    fun `a view node resolves its element under either spelling`() {
        for ((label, xml) in listOf("camelCase" to camelCase, "lowercase" to lowercase)) {
            val nodes = parse(xml).views.single().nodes
            assertEquals(
                listOf("id-e1", "id-e2"), nodes.mapNotNull { it.elementRef },
                "$label: a node with no elementRef becomes layout-only and loses arch:inView",
            )
        }
    }

    @Test
    fun `a view connection resolves its relationship under either spelling`() {
        for ((label, xml) in listOf("camelCase" to camelCase, "lowercase" to lowercase)) {
            val connection = parse(xml).views.single().connections.single()
            assertEquals("id-r1", connection.relationshipRef, "$label")
        }
    }

    @Test
    fun `the organization tree resolves its members under either spelling`() {
        // The one that produced no diagnostic at all: a 2.1 model simply had no folders.
        for ((label, xml) in listOf("camelCase" to camelCase, "lowercase" to lowercase)) {
            assertEquals(
                mapOf("id-e1" to "Application", "id-e2" to "Application"), parse(xml).folders,
                "$label: without the member refs the whole organization tree is dropped",
            )
        }
    }

    // ── The emitted graph ────────────────────────────────────────────────────

    @Test
    fun `a lowercase document produces the same membership triples as a camelCase one`() {
        val expectedNodeTypes = 2
        for ((label, xml) in listOf("camelCase" to camelCase, "lowercase" to lowercase)) {
            val model = emit(xml)
            val view = vf.createIRI("${baseIri}model/$modelId/view/id-v1")

            val archNodes = model.filter(null, RDF.TYPE, vf.createIRI(visNs, "ArchNode")).subjects()
            assertEquals(
                expectedNodeTypes, archNodes.size,
                "$label: expected ArchNode, not the layout-only arch-vis:Node a null elementRef yields",
            )
            assertTrue(
                model.filter(null, RDF.TYPE, vf.createIRI(visNs, "Node")).subjects().isEmpty(),
                "$label: no node here is layout-only, so none should be typed plain Node",
            )

            val inView = vf.createIRI(archNs, "inView")
            val presented = model.filter(null, inView, view).subjects().map { it.stringValue() }.toSet()
            assertEquals(
                setOf(
                    "${baseIri}model/$modelId/element/id-e1",
                    "${baseIri}model/$modelId/element/id-e2",
                    "${baseIri}model/$modelId/relationship/id-r1",
                ),
                presented,
                "$label: both elements and the relationship should say they are on the view",
            )

            assertTrue(
                model.filter(null, RDF.TYPE, vf.createIRI(archNs, "Folder")).subjects().isNotEmpty(),
                "$label: the organization tree should produce a folder",
            )
        }
    }
}
