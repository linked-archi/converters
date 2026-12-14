package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.exchange.ExchangePropertyValue
import archi.linked.converter.archimate.exchange.ExchangeValue
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.PartIri
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/**
 * What a property says, kept whole: each `<value>` a file gives it, a text in the language the file writes it
 * in, and an amount written with its unit as the amount in that currency.
 *
 * One `<property>` is one pair. A value of it is a `schema:value` of that pair, so a property with a text in two
 * languages, or with three texts, is one pair that says each. The pair is named by the property's last value —
 * the one that was kept when the last was the only one — with its language where it has one, so a pair of a
 * property with one value in no language keeps the IRI it had.
 */
class ArchiMatePropertyValuesTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://example.org/la/"
    private val modelId = "values-test"
    private val ns = "${baseIri}model/$modelId/"

    private val additionalProperty = vf.createIRI("https://schema.org/additionalProperty")
    private val schemaName = vf.createIRI("https://schema.org/name")
    private val schemaValue = vf.createIRI("https://schema.org/value")
    private val schemaCurrency = vf.createIRI("https://schema.org/currency")
    private val monetaryAmount = vf.createIRI("https://schema.org/MonetaryAmount")

    private fun file(properties: String) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" identifier="id-rental">
          <name xml:lang="en">Bicycle rental</name>
          <elements>
            <element identifier="e-bike" xsi:type="Equipment">
              <name xml:lang="en">City bicycle</name>
              <properties>
                $properties
              </properties>
            </element>
          </elements>
          <propertyDefinitions>
            <propertyDefinition identifier="pd-segment" type="string"><name xml:lang="en">Segment</name></propertyDefinition>
            <propertyDefinition identifier="pd-tags" type="string"><name>Tags</name></propertyDefinition>
            <propertyDefinition identifier="pd-price" type="currency"><name xml:lang="en">Purchase price</name></propertyDefinition>
            <propertyDefinition identifier="pd-load" type="number"><name xml:lang="en">Load</name></propertyDefinition>
          </propertyDefinitions>
        </model>
    """.trimIndent()

    private fun parsed(properties: String): List<ExchangePropertyValue> =
        ExchangeParser.parse(ByteArrayInputStream(file(properties).toByteArray())).elements.single().properties

    private fun convert(properties: String): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(file(properties).toByteArray()))
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = "https://meta.linked.archi/core#",
            nsArchimate = "https://meta.linked.archi/archimate3/onto#",
            nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = false,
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

    private val bike = vf.createIRI(ns + "element/e-bike")

    /** The bicycle's pairs. */
    private fun pairs(model: Model): Set<Resource> = model.filter(bike, additionalProperty, null).objects().map { it as Resource }.toSet()

    /** What a subject says under a predicate: a text as `text@language`, anything else as it is. */
    private fun said(model: Model, s: Resource, p: IRI): Set<String> = model.filter(s, p, null).objects().map { value ->
        val language = (value as? Literal)?.language?.orElse(null)
        if (language != null) "${value.stringValue()}@$language" else value.stringValue()
    }.toSet()

    // ── Read ─────────────────────────────────────────────────────────────────

    @Test
    fun `a property has each of its values once, in the file's order, and its last is its value`() {
        val tags = parsed(
            """<property propertyDefinitionRef="pd-tags"><value>city</value><value xml:lang="en">city</value><value> cargo </value><value>city</value><value xml:lang="EN">city</value><value/></property>""",
        ).single()
        assertEquals(listOf(ExchangeValue("city"), ExchangeValue("city", "en"), ExchangeValue("cargo")), tags.values)
        assertEquals("cargo", tags.value)
        assertEquals(null, tags.lang)
        assertEquals(tags.values, tags.said)
    }

    @Test
    fun `a property with one value that says something has that value, in its language`() {
        val segment = parsed("""<property propertyDefinitionRef="pd-segment"><value xml:lang="nl">Toerist</value><value xml:lang="en">  </value></property>""").single()
        assertEquals(ExchangePropertyValue("pd-segment", "Segment", "Toerist", "nl"), segment)
        assertEquals(listOf(ExchangeValue("Toerist", "nl")), segment.said)
    }

    @Test
    fun `a property with no value element has its value attribute, else the text written in it, and one with neither has none`() {
        val read = parsed(
            """<property propertyDefinitionRef="pd-tags" value="city"/><property key="Colour"> red </property><property propertyDefinitionRef="pd-tags"><value>  </value></property>""",
        )
        assertEquals(
            listOf(ExchangePropertyValue("pd-tags", "Tags", "city"), ExchangePropertyValue(null, "Colour", "red"), ExchangePropertyValue("pd-tags", "Tags")),
            read,
        )
        assertEquals(emptyList<ExchangeValue>(), read.last().said)
    }

    @Test
    fun `the unit and the value field of a currency's value are an amount in that currency, in either order and in no language`() {
        val read = parsed(
            """<property propertyDefinitionRef="pd-price"><value><field fieldRef="unit">EUR</field><field fieldRef="value"> 450.50 </field></value></property>
               <property propertyDefinitionRef="pd-price"><value xml:lang="en"><field fieldRef="value">12</field><field fieldRef="unit">USD</field></value><value>about 15</value></property>""",
        )
        assertEquals(ExchangePropertyValue("pd-price", "Purchase price", "450.50", null, "EUR"), read[0])
        assertEquals(listOf(ExchangeValue("12", null, "USD"), ExchangeValue("about 15")), read[1].values)
        assertEquals("about 15", read[1].value)
        assertEquals(null, read[1].currency)
    }

    @Test
    fun `any other fields are one text, the fields' texts in the file's order`() {
        val read = parsed(
            """<property propertyDefinitionRef="pd-load"><value>
                 <field fieldRef="unit">kg</field>
                 <field fieldRef="value">120</field>
               </value></property>
               <property propertyDefinitionRef="pd-price"><value><field fieldRef="unit">EUR</field><field fieldRef="value"></field></value></property>""",
        )
        // No currency's value, and an amount that is not there.
        assertEquals(listOf(ExchangePropertyValue("pd-load", "Load", "kg, 120"), ExchangePropertyValue("pd-price", "Purchase price", "EUR")), read)
    }

    // ── Written ──────────────────────────────────────────────────────────────

    @Test
    fun `a value is written in its language, and its pair is named with it`() {
        val model = convert(
            """<property propertyDefinitionRef="pd-segment"><value xml:lang="nl">Toerist</value></property>
               <property propertyDefinitionRef="pd-tags"><value>city</value></property>""",
        )
        val segment = PartIri.propertyValue(bike, "pd-segment", "Segment", "Toerist", language = "nl")
        val tags = PartIri.propertyValue(bike, "pd-tags", "Tags", "city")
        assertEquals(setOf<Resource>(segment, tags), pairs(model))
        assertEquals(setOf("Toerist@nl"), said(model, segment, schemaValue))
        // A value in no language is plain text, in the pair it always had.
        assertEquals(setOf("city"), said(model, tags, schemaValue))
        assertEquals(false, segment == PartIri.propertyValue(bike, "pd-segment", "Segment", "Toerist"))
    }

    @Test
    fun `a property with several values is one pair that says each, named by its last`() {
        val model = convert(
            """<property propertyDefinitionRef="pd-segment"><value xml:lang="en">Tourist</value><value xml:lang="nl">Toerist</value></property>
               <property propertyDefinitionRef="pd-tags"><value>city</value><value>cargo</value><value>electric</value><value>city</value></property>""",
        )
        val segment = PartIri.propertyValue(bike, "pd-segment", "Segment", "Toerist", language = "nl")
        val tags = PartIri.propertyValue(bike, "pd-tags", "Tags", "electric")
        assertEquals(setOf<Resource>(segment, tags), pairs(model))
        assertEquals(setOf("Tourist@en", "Toerist@nl"), said(model, segment, schemaValue))
        assertEquals(setOf("city", "cargo", "electric"), said(model, tags, schemaValue))
        assertEquals(setOf("Tags"), said(model, tags, schemaName))
    }

    @Test
    fun `two properties of one definition stay two pairs`() {
        val model = convert(
            """<property propertyDefinitionRef="pd-tags"><value>city</value></property>
               <property propertyDefinitionRef="pd-tags"><value>cargo</value></property>""",
        )
        assertEquals(
            setOf<Resource>(PartIri.propertyValue(bike, "pd-tags", "Tags", "city"), PartIri.propertyValue(bike, "pd-tags", "Tags", "cargo")),
            pairs(model),
        )
    }

    @Test
    fun `an amount in a currency is a part of its pair, which is named by the amount`() {
        val model = convert("""<property propertyDefinitionRef="pd-price"><value><field fieldRef="unit">EUR</field><field fieldRef="value">450.50</field></value></property>""")
        val pair = PartIri.propertyValue(bike, "pd-price", "Purchase price", "450.50")
        val amount = PartIri.propertyAmount(pair, "450.50", "EUR")
        assertEquals(setOf<Resource>(pair), pairs(model))
        assertEquals(setOf(amount.stringValue()), said(model, pair, schemaValue))
        assertEquals(setOf(monetaryAmount.stringValue()), said(model, amount, RDF.TYPE))
        assertEquals(setOf("450.50"), said(model, amount, schemaValue))
        assertEquals(setOf("EUR"), said(model, amount, schemaCurrency))
        assertEquals("${pair.stringValue()}/value/", amount.stringValue().substringBeforeLast('/') + "/")
    }
}
