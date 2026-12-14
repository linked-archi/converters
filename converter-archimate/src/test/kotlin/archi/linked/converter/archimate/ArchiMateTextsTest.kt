package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * What a file says in words, and where it says a line ends:
 *
 * - a name and a documentation once for each language, the first in each; a text with no `xml:lang` in
 *   `--label-language`; a text that says nothing none at all;
 * - the model's own documentation and properties, beside its name;
 * - a folder's name in the language its label is in, and each of its other labels a name too;
 * - the text of a line that draws no relationship;
 * - a connection's ends where the file gives them, in place of those worked out;
 * - a `Label` that holds nodes, which is the group it draws.
 */
class ArchiMateTextsTest {

    private val vf = SimpleValueFactory.getInstance()
    private val VIS_NS = "https://meta.linked.archi/core-vis#"
    private val CORE_NS = "https://meta.linked.archi/core#"
    private val SCHEMA_NS = "https://schema.org/"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "texts-test"
    private val ns = "${baseIri}model/$modelId/"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-texts">
          <name xml:lang="en">Bicycle rental</name>
          <name xml:lang="nl">Fietsverhuur</name>
          <documentation xml:lang="en">What the rental shop runs on.</documentation>
          <documentation xml:lang="nl">Waar de verhuur op draait.</documentation>
          <properties>
            <property propertyDefinitionRef="p-owner"><value xml:lang="en">Front office</value></property>
          </properties>
          <elements>
            <element identifier="e-desk" xsi:type="BusinessActor">
              <name xml:lang="en">Front desk</name>
              <name xml:lang="nl">Balie</name>
              <name xml:lang="en">Counter</name>
              <documentation xml:lang="en">Hands out the bicycles.</documentation>
              <documentation xml:lang="nl">Geeft de fietsen uit.</documentation>
            </element>
            <element identifier="e-plain" xsi:type="BusinessRole">
              <name>Mechanic</name>
              <name xml:lang="en">Repairer</name>
            </element>
            <element identifier="e-unnamed" xsi:type="BusinessObject">
              <name xml:lang="en"></name>
            </element>
          </elements>
          <relationships>
            <relationship identifier="r-1" xsi:type="Association" source="e-desk" target="e-plain">
              <name xml:lang="en"></name>
            </relationship>
          </relationships>
          <organizations>
            <item>
              <label xml:lang="nl">Bedrijf</label>
              <label xml:lang="en">Business</label>
              <label xml:lang="nl">Zaken</label>
              <item identifierRef="e-desk"/>
            </item>
            <item>
              <label>Other</label>
              <label>Rest</label>
              <item>
                <label xml:lang="en">Workshop</label>
                <label xml:lang="nl">Werkplaats</label>
                <item identifierRef="e-unnamed"/>
              </item>
              <item identifierRef="e-plain"/>
            </item>
          </organizations>
          <propertyDefinitions>
            <propertyDefinition identifier="p-owner" type="string"><name>owner</name></propertyDefinition>
          </propertyDefinitions>
          <views>
            <diagrams>
              <view identifier="v-1" xsi:type="Diagram">
                <name xml:lang="en">Front office</name>
                <name xml:lang="nl">Balie</name>
                <node identifier="n-box" xsi:type="Label" x="0" y="0" w="400" h="300">
                  <label xml:lang="en">Front office</label>
                  <label xml:lang="nl">Balie</label>
                  <node identifier="n-desk" elementRef="e-desk" xsi:type="Element" x="20" y="40" w="120" h="55"/>
                </node>
                <node identifier="n-plain" elementRef="e-plain" xsi:type="Element" x="500" y="40" w="120" h="55"/>
                <node identifier="n-note" xsi:type="Label" x="500" y="200" w="160" h="60">
                  <label xml:lang="en">Only in season</label>
                </node>
                <connection identifier="c-rel" relationshipRef="r-1" xsi:type="Relationship" source="n-desk" target="n-plain">
                  <label xml:lang="en">helps</label>
                  <sourceAttachment x="140" y="50"/>
                  <bendpoint x="300" y="50"/>
                </connection>
                <connection identifier="c-line" xsi:type="Line" source="n-note" target="n-plain">
                  <label xml:lang="nl">in het seizoen</label>
                  <label xml:lang="en">in season</label>
                  <sourceAttachment x="560" y="200"/>
                  <targetAttachment x="560" y="95"/>
                </connection>
              </view>
            </diagrams>
          </views>
        </model>
    """.trimIndent()

    private fun convert(labelLanguage: String = "en", emitLineEnds: Boolean = true, skipVisualTriples: Boolean = false): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = CORE_NS,
            nsArchimate = "https://meta.linked.archi/archimate3/onto#",
            nsCoreVis = VIS_NS,
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            skipVisualTriples = skipVisualTriples,
            emitLineEnds = emitLineEnds,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
            labelLanguage = labelLanguage,
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun iri(local: String) = vf.createIRI(ns + local)
    private fun node(id: String) = iri("view/v-1#node-$id")
    private fun link(id: String) = iri("view/v-1#link-$id")
    private fun vis(local: String) = vf.createIRI(VIS_NS, local)
    private fun schema(local: String) = vf.createIRI(SCHEMA_NS, local)

    /** A subject's texts under a predicate, each as `text@language`, or `text` where it is in none. */
    private fun texts(model: Model, s: Resource, p: IRI): Set<String> =
        model.filter(s, p, null).objects().map { it as Literal }.map { it.label + it.language.map { lang -> "@$lang" }.orElse("") }.toSet()

    /** A line's route, its points in order, each as `x,y`. */
    private fun route(model: Model, line: IRI): List<String> {
        val points = mutableListOf<String>()
        var cell: Value = model.filter(line, vis("points"), null).objects().singleOrNull() ?: return points
        while (cell != RDF.NIL) {
            val point = model.filter(cell as Resource, RDF.FIRST, null).objects().single() as Resource
            fun at(axis: String) = (model.filter(point, vis("point-$axis"), null).objects().single() as Literal).doubleValue().toInt()
            points += "${at("x")},${at("y")}"
            cell = model.filter(cell, RDF.REST, null).objects().single()
        }
        return points
    }

    @Test
    fun `the parser keeps each name and documentation, the first in each language`() {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)
        val desk = exchange.elements.single { it.id == "e-desk" }
        assertEquals(listOf("Front desk" to "en", "Balie" to "nl"), desk.names.map { it.value to it.lang })
        assertEquals("Front desk", desk.name?.value)
        assertEquals(listOf("en", "nl"), desk.documentations.map { it.lang })
        // A name that says nothing is none.
        assertEquals(emptyList<Any>(), exchange.elements.single { it.id == "e-unnamed" }.names)
        assertEquals(null, exchange.relationships.single().name)
        assertEquals(listOf("Bicycle rental", "Fietsverhuur"), exchange.names.map { it.value })
        assertEquals(listOf("en", "nl"), exchange.documentations.map { it.lang })
        assertEquals(listOf("owner" to "Front office"), exchange.properties.map { it.key to it.value })
    }

    @Test
    fun `a concept has its name and its documentation once for each language`() {
        val model = convert()
        assertEquals(setOf("Front desk@en", "Balie@nl"), texts(model, iri("element/e-desk"), SKOS.PREF_LABEL))
        assertEquals(setOf("Hands out the bicycles.@en", "Geeft de fietsen uit.@nl"), texts(model, iri("element/e-desk"), SKOS.DEFINITION))
        assertEquals(setOf("Front office@en", "Balie@nl"), texts(model, iri("view/v-1"), SKOS.PREF_LABEL))
    }

    @Test
    fun `a text with no language is in the label language, and one after it in that language is left out`() {
        assertEquals(setOf("Mechanic@en"), texts(convert(), iri("element/e-plain"), SKOS.PREF_LABEL))
        assertEquals(setOf("Mechanic@de", "Repairer@en"), texts(convert(labelLanguage = "de"), iri("element/e-plain"), SKOS.PREF_LABEL))
    }

    @Test
    fun `a name that says nothing is no name`() {
        val model = convert()
        assertTrue(model.filter(iri("element/e-unnamed"), SKOS.PREF_LABEL, null).isEmpty())
        assertTrue(model.filter(iri("relationship/r-1"), SKOS.PREF_LABEL, null).isEmpty())
        // The element is there all the same.
        assertTrue(model.contains(iri("element/e-unnamed"), RDF.TYPE, vf.createIRI(CORE_NS, "Element")))
    }

    @Test
    fun `the model has each of its names, its documentation and its properties`() {
        val model = convert()
        assertEquals(setOf("Bicycle rental@en", "Fietsverhuur@nl"), texts(model, iri("model"), SKOS.PREF_LABEL))
        assertEquals(setOf("What the rental shop runs on.@en", "Waar de verhuur op draait.@nl"), texts(model, iri("model"), SKOS.DEFINITION))
        val pair = model.filter(iri("model"), schema("additionalProperty"), null).objects().single() as Resource
        assertEquals(setOf("owner"), texts(model, pair, schema("name")))
        // Its value in the language the file writes it in.
        assertEquals(setOf("Front office@en"), texts(model, pair, schema("value")))
        assertEquals(setOf("p-owner"), texts(model, pair, schema("propertyID")))
        // In the model's graph, with its name.
        val graphs = model.filter(iri("model"), null, null).filter { it.predicate == SKOS.DEFINITION || it.predicate == schema("additionalProperty") }.map { it.context }.toSet()
        assertEquals(setOf<Resource>(iri("graph/model")), graphs)
    }

    @Test
    fun `a folder is named in its label's language, and in none where the file says none`() {
        val model = convert()
        assertTrue(model.contains(iri("folder/bedrijf"), schema("name"), vf.createLiteral("Bedrijf", "nl")))
        assertTrue(model.contains(iri("folder/other"), schema("name"), vf.createLiteral("Other")))
    }

    @Test
    fun `each label of a folder is a name of it, the first in each language, and the first names its IRI`() {
        val model = convert()
        // `Zaken` is a second label in Dutch, and `Rest` a second in no language: the first in each is kept.
        assertEquals(setOf("Bedrijf@nl", "Business@en"), texts(model, iri("folder/bedrijf"), schema("name")))
        assertEquals(setOf("Other"), texts(model, iri("folder/other"), schema("name")))
        // A folder in a folder has its own labels, and its path is named by the first of each.
        assertEquals(setOf("Workshop@en", "Werkplaats@nl"), texts(model, iri("folder/other--workshop"), schema("name")))
        assertEquals(setOf("other--workshop"), texts(model, iri("folder/other--workshop"), SKOS.NOTATION))
        val folders = model.filter(null, RDF.TYPE, vf.createIRI(CORE_NS, "Folder")).subjects()
        assertEquals(setOf<Resource>(iri("folder/bedrijf"), iri("folder/other"), iri("folder/other--workshop")), folders)
    }

    @Test
    fun `a Label that holds nodes is a group, and a note keeps its first label`() {
        val model = convert()
        assertEquals(setOf("${VIS_NS}ContainerNode"), model.filter(node("n-box"), RDF.TYPE, null).objects().map { it.stringValue() }.toSet())
        assertEquals(setOf<Value>(node("n-box")), model.filter(node("n-desk"), vis("inNode"), null).objects())
        assertEquals(setOf("Front office@en"), texts(model, node("n-box"), SKOS.PREF_LABEL))
        // A Label that holds nothing is a note, as before.
        assertEquals(setOf("${VIS_NS}LabelNode"), model.filter(node("n-note"), RDF.TYPE, null).objects().map { it.stringValue() }.toSet())
        // The same without geometry: what a node is does not hang on what is drawn.
        val bare = convert(skipVisualTriples = true)
        assertEquals(setOf("${VIS_NS}ContainerNode"), bare.filter(node("n-box"), RDF.TYPE, null).objects().map { it.stringValue() }.toSet())
    }

    @Test
    fun `a line that draws no relationship says its first label, and a relationship's line says none`() {
        val model = convert()
        assertEquals(setOf("in het seizoen@nl"), texts(model, link("c-line"), SKOS.PREF_LABEL))
        assertTrue(model.filter(link("c-rel"), SKOS.PREF_LABEL, null).isEmpty())
        assertEquals(setOf("in het seizoen@nl"), texts(convert(skipVisualTriples = true), link("c-line"), SKOS.PREF_LABEL))
    }

    @Test
    fun `an end the file gives is the route's end, and the other is worked out`() {
        val model = convert()
        // Its start as given; its end worked out from the bend: level with it, on the node's left side.
        assertEquals(listOf("140,50", "300,50", "500,50"), route(model, link("c-rel")))
        // Both ends as given, with no bend between them.
        assertEquals(listOf("560,200", "560,95"), route(model, link("c-line")))
        // Without the ends, the bendpoints alone, as before.
        val bends = convert(emitLineEnds = false)
        assertEquals(listOf("300,50"), route(bends, link("c-rel")))
        assertEquals(emptyList<String>(), route(bends, link("c-line")))
    }
}
