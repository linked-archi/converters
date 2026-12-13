package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * The identifier a file gives, kept as the file gives it, so that a file written from the graph identifies each
 * thing as the source did without reading it out of an IRI. Each is a `dcterms:identifier`, and nothing else:
 *
 * - the model's, where `--model-id` names its IRI and is its notation;
 * - a folder's, the `identifier` of its `<item>`: its notation is its path;
 * - an element's, a relationship's and a view's;
 * - a node's and a connection's.
 */
class ArchiMateIdentifiersTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "identifiers-test"
    private val ns = "${baseIri}model/$modelId/"

    private fun file(modelAttributes: String) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"$modelAttributes>
          <name xml:lang="en">Bicycle rental</name>
          <elements>
            <element identifier="e-desk" xsi:type="BusinessActor"><name xml:lang="en">Front desk</name></element>
            <element identifier="e-shed" xsi:type="Facility"><name xml:lang="en">Shed</name></element>
          </elements>
          <relationships>
            <relationship identifier="r-uses" xsi:type="Association" source="e-desk" target="e-shed"/>
          </relationships>
          <organizations>
            <item identifier="f-business">
              <label xml:lang="en">Business</label>
              <item identifier="f-people">
                <label xml:lang="en">People</label>
                <item identifierRef="e-desk"/>
              </item>
            </item>
            <item>
              <label xml:lang="en">Sites</label>
              <item identifierRef="e-shed"/>
            </item>
            <item>
              <label xml:lang="en">Views</label>
              <item identifierRef="v-office"/>
            </item>
            <item identifier="f-views-again">
              <label xml:lang="en">Views</label>
            </item>
            <item identifier="f-views-third">
              <label xml:lang="en">Views</label>
            </item>
          </organizations>
          <views>
            <diagrams>
              <view identifier="v-office" xsi:type="Diagram">
                <name xml:lang="en">Front office</name>
                <node identifier="n-desk" elementRef="e-desk" xsi:type="Element" x="20" y="40" w="120" h="55"/>
                <node identifier="n-shed" elementRef="e-shed" xsi:type="Element" x="220" y="40" w="120" h="55"/>
                <connection identifier="c-uses" relationshipRef="r-uses" xsi:type="Relationship" source="n-desk" target="n-shed"/>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    private fun convert(modelAttributes: String = " identifier=\"id-rental\""): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(file(modelAttributes).toByteArray()), includeViews = true)
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = "https://meta.linked.archi/core#",
            nsArchimate = "https://meta.linked.archi/archimate3/onto#",
            nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            skipVisualTriples = false,
            emitLineEnds = true,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun iri(local: String) = vf.createIRI(ns + local)

    /** What a subject says under a predicate, as text. */
    private fun said(model: Model, s: Resource, p: IRI): Set<String> = model.filter(s, p, null).objects().map { it.stringValue() }.toSet()

    @Test
    fun `the model keeps the identifier its file gives it, and --model-id names its IRI and is its notation`() {
        val model = convert()
        val modelIri = model.filter(null, RDF.TYPE, vf.createIRI("https://meta.linked.archi/core#Model")).subjects().single()
        assertEquals("${baseIri}model/$modelId/model", modelIri.stringValue())
        assertEquals(setOf("id-rental"), said(model, modelIri, DCTERMS.IDENTIFIER))
        assertEquals(setOf(modelId), said(model, modelIri, SKOS.NOTATION))
    }

    @Test
    fun `a model whose file gives it no identifier has none`() {
        for (attributes in listOf("", " identifier=\"  \"")) {
            val model = convert(attributes)
            assertEquals(emptySet<String>(), said(model, iri("model"), DCTERMS.IDENTIFIER))
            assertEquals(setOf(modelId), said(model, iri("model"), SKOS.NOTATION))
        }
    }

    @Test
    fun `a folder keeps its item's identifier, beside its path`() {
        val model = convert()
        assertEquals(setOf("f-business"), said(model, iri("folder/business"), DCTERMS.IDENTIFIER))
        assertEquals(setOf("business"), said(model, iri("folder/business"), SKOS.NOTATION))
        assertEquals(setOf("f-people"), said(model, iri("folder/business--people"), DCTERMS.IDENTIFIER))
        assertEquals(setOf("business--people"), said(model, iri("folder/business--people"), SKOS.NOTATION))
    }

    @Test
    fun `a folder whose item has no identifier has none`() {
        assertEquals(emptySet<String>(), said(convert(), iri("folder/sites"), DCTERMS.IDENTIFIER))
    }

    @Test
    fun `folders of one name side by side are one folder, with the first identifier given`() {
        // The first *Views* has no identifier; the second gives the folder its own, and the third's is not kept.
        assertEquals(setOf("f-views-again"), said(convert(), iri("folder/views"), DCTERMS.IDENTIFIER))
    }

    @Test
    fun `an element, a relationship and a view keep the identifier the file gives them`() {
        val model = convert()
        assertEquals(setOf("e-desk"), said(model, iri("element/e-desk"), DCTERMS.IDENTIFIER))
        assertEquals(setOf("r-uses"), said(model, iri("relationship/r-uses"), DCTERMS.IDENTIFIER))
        assertEquals(setOf("v-office"), said(model, iri("view/v-office"), DCTERMS.IDENTIFIER))
    }

    @Test
    fun `a node and a connection keep the identifier the file gives them`() {
        val model = convert()
        assertEquals(setOf("n-desk"), said(model, iri("view/v-office#node-n-desk"), DCTERMS.IDENTIFIER))
        assertEquals(setOf("n-shed"), said(model, iri("view/v-office#node-n-shed"), DCTERMS.IDENTIFIER))
        assertEquals(setOf("c-uses"), said(model, iri("view/v-office#link-c-uses"), DCTERMS.IDENTIFIER))
    }

    @Test
    fun `an identifier is said once, as dcterms identifier - a notation is the model's id and a folder's path alone`() {
        val model = convert()
        val noted = model.filter(null, SKOS.NOTATION, null).map { it.subject.stringValue().removePrefix(ns) to it.`object`.stringValue() }.toSet()
        assertEquals(
            setOf(
                "model" to modelId,
                "folder/business" to "business",
                "folder/business--people" to "business--people",
                "folder/sites" to "sites",
                "folder/views" to "views",
            ),
            noted,
        )
    }
}
