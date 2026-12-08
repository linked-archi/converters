package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeElement
import archi.linked.converter.archimate.exchange.ExchangeModel
import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.exchange.ExchangeRelationship
import archi.linked.converter.archimate.exchange.ExchangeView
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.OutputFormat
import archi.linked.converter.core.RdfIo
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.util.Models
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArchiMateRelationshipEndpointTest {
    private val values = SimpleValueFactory.getInstance()
    private val base = "https://example.org/synthetic/"
    private val core = "https://meta.linked.archi/core#"
    private val archimate = "https://meta.linked.archi/archimate3/onto#"
    private val source = values.createIRI(core, "source")
    private val target = values.createIRI(core, "target")
    private val qualified = values.createIRI(core, "QualifiedRelationship")
    private val elements = listOf(
        ExchangeElement("element-a", "ApplicationComponent"),
        ExchangeElement("element-b", "ApplicationComponent"),
    )

    private fun config(validateRefs: Boolean = true, skipUnmapped: Boolean = false) = ConverterConfig(
        base = base, modelId = "model", nsCore = core, nsArchimate = archimate,
        nsCoreVis = "https://meta.linked.archi/core-vis#", includeViews = false,
        emitDirectRelationshipTriples = true, strictTypeMapping = false, skipUnmapped = skipUnmapped,
        validateRefs = validateRefs,
        typeMapping = if (skipUnmapped) TypeMapping(
            elements = mapOf("ApplicationComponent" to archimate + "ApplicationComponent"),
            relationships = mapOf("Association" to archimate + "Association"),
        ) else TypeMapping.EMPTY,
        runTimestamp = OffsetDateTime.parse("2026-01-01T00:00:00Z"),
    )

    private fun element(identifier: String): IRI = values.createIRI("${base}model/model/element/$identifier")
    private fun relationship(identifier: String): IRI = values.createIRI("${base}model/model/relationship/$identifier")
    private fun association(identifier: String, sourceId: String, targetId: String) =
        ExchangeRelationship(identifier, "AssociationRelationship", sourceId, targetId)

    private fun exchange(relationships: List<ExchangeRelationship>) =
        ExchangeModel(modelId = "model", elements = elements, relationships = relationships)

    private fun assertEndpoints(model: Model, identifier: String, sourceIri: IRI, targetIri: IRI) {
        val relationshipIri = relationship(identifier)
        assertEquals(setOf(sourceIri), model.filter(relationshipIri, source, null).objects())
        assertEquals(setOf(targetIri), model.filter(relationshipIri, target, null).objects())
        assertTrue(model.contains(relationshipIri, RDF.TYPE, qualified))
        assertTrue(model.contains(sourceIri, values.createIRI(archimate, "qualifiedAssociation"), relationshipIri))
        val predicate = values.createIRI(archimate, "associatedWith")
        assertTrue(model.contains(sourceIri, predicate, targetIri))
        assertEquals(setOf(values.createTripleTerm(sourceIri, predicate, targetIri)),
            model.filter(relationshipIri, RDF.REIFIES, null).objects())
    }

    @Test
    fun `forward relationship endpoints survive exchange parsing and RDF round trip`() {
        val xml = """
            <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" identifier="model">
              <elements>
                <element identifier="element-a" xsi:type="ApplicationComponent"/>
                <element identifier="element-b" xsi:type="ApplicationComponent"/>
              </elements>
              <relationships>
                <relationship identifier="from-relationship" xsi:type="AssociationRelationship"
                    source="base-relationship" target="element-a"/>
                <relationship identifier="to-relationship" xsi:type="AssociationRelationship"
                    source="element-b" target="base-relationship"/>
                <relationship identifier="base-relationship" xsi:type="AssociationRelationship"
                    source="element-a" target="element-b"/>
              </relationships>
            </model>
        """.trimIndent()
        val parsed = ExchangeParser.parse(xml.byteInputStream())
        val built = LinkedArchiEmitter.build(parsed, config())
        assertEquals(3, built.stats.relationshipsEmitted)
        assertEndpoints(built.model, "from-relationship", relationship("base-relationship"), element("element-a"))
        assertEndpoints(built.model, "to-relationship", element("element-b"), relationship("base-relationship"))
        assertFalse(built.model.contains(element("base-relationship"), null, null))
        assertFalse(built.model.contains(null, null, element("base-relationship")))
        val output = ByteArrayOutputStream()
        RdfIo.write(built.model, output, OutputFormat.TRIG)
        val restored = Rio.parse(output.toByteArray().inputStream(), base, RDFFormat.TRIG)
        assertTrue(Models.isomorphic(built.model, restored))
    }

    @Test
    fun `cycles and self references do not depend on source ordering`() {
        val relationships = listOf(
            association("first", "second", "element-a"),
            association("second", "element-b", "first"),
            association("self", "self", "first"),
        )
        for (skipUnmapped in listOf(false, true)) {
            val forward = LinkedArchiEmitter.build(exchange(relationships), config(skipUnmapped = skipUnmapped))
            val reverse = LinkedArchiEmitter.build(exchange(relationships.reversed()), config(skipUnmapped = skipUnmapped))
            assertEquals(3, forward.stats.relationshipsEmitted)
            assertTrue(Models.isomorphic(forward.model, reverse.model))
            assertEndpoints(forward.model, "first", relationship("second"), element("element-a"))
            assertEndpoints(forward.model, "second", element("element-b"), relationship("first"))
            assertEndpoints(forward.model, "self", relationship("self"), relationship("first"))
        }
    }

    @Test
    fun `missing endpoints prune dependent chains and cycles but not unrelated relationships`() {
        val relationships = listOf(
            association("chain", "dependent", "element-a"),
            association("dependent", "missing-endpoint", "element-b"),
            association("cycle-a", "missing-endpoint", "cycle-b"),
            association("cycle-b", "cycle-a", "element-a"),
            association("missing-endpoint", "absent-element", "element-a"),
            association("independent", "element-a", "element-b"),
        )
        for (order in listOf(relationships, relationships.reversed())) {
            val built = LinkedArchiEmitter.build(exchange(order), config())
            assertEquals(1, built.stats.relationshipsEmitted)
            assertEquals(setOf(relationship("independent")), built.model.filter(null, RDF.TYPE, qualified).subjects())
            assertEndpoints(built.model, "independent", element("element-a"), element("element-b"))
            assertFalse(built.model.contains(null, source, relationship("missing-endpoint")))
            assertFalse(built.model.contains(null, target, relationship("cycle-b")))
        }
    }

    @Test
    fun `unmapped relationship removal cascades with reference validation on or off`() {
        val relationships = listOf(
            association("outer", "inner", "element-a"),
            association("inner", "unmapped", "element-b"),
            ExchangeRelationship("unmapped", "ServingRelationship", "element-a", "element-b"),
            association("independent", "element-a", "element-b"),
        )
        for (validateRefs in listOf(false, true)) {
            val built = LinkedArchiEmitter.build(exchange(relationships), config(validateRefs, skipUnmapped = true))
            assertEquals(1, built.stats.relationshipsEmitted)
            assertEquals(setOf(relationship("independent")), built.model.filter(null, RDF.TYPE, qualified).subjects())
            assertFalse(built.model.contains(null, source, relationship("unmapped")))
            assertFalse(built.model.contains(null, source, relationship("inner")))
        }
    }

    @Test
    fun `unmapped element removal prunes relationships and their dependents`() {
        val model = exchange(listOf(
            association("outer", "inner", "element-a"),
            association("inner", "unmapped-element", "element-b"),
        )).copy(elements = elements + ExchangeElement("unmapped-element", "BusinessActor"))
        for (validateRefs in listOf(false, true)) {
            val built = LinkedArchiEmitter.build(model, config(validateRefs, skipUnmapped = true))
            assertEquals(0, built.stats.relationshipsEmitted)
            assertTrue(built.model.filter(null, RDF.TYPE, qualified).isEmpty())
        }
    }

    @Test
    fun `disabling validation retains legacy missing endpoint fallback but resolves known relationships`() {
        val built = LinkedArchiEmitter.build(exchange(listOf(
            association("outer", "inner", "element-a"),
            association("inner", "absent-element", "element-b"),
        )), config(validateRefs = false))
        assertEquals(2, built.stats.relationshipsEmitted)
        assertEndpoints(built.model, "outer", relationship("inner"), element("element-a"))
        assertEndpoints(built.model, "inner", element("absent-element"), element("element-b"))
        assertFalse(built.model.contains(null, source, element("inner")))
    }

    @Test
    fun `view identifiers are not relationship endpoints`() {
        val model = exchange(listOf(association("invalid", "diagram", "element-a")))
            .copy(views = listOf(ExchangeView("diagram", "Diagram")))
        val built = LinkedArchiEmitter.build(model, config().copy(includeViews = true))
        assertEquals(0, built.stats.relationshipsEmitted)
        assertTrue(built.model.filter(null, RDF.TYPE, qualified).isEmpty())
    }

    @Test
    fun `relationship endpoint IRIs keep the layout's kinds, whatever paths are configured, and encode identifiers`() {
        // --path-relationship and --path-element are deprecated: the kind segments are fixed (DD-41).
        val configured = config().copy(pathRelationship = "edges", pathElement = "nodes")
        val built = LinkedArchiEmitter.build(exchange(listOf(
            association("outer", "inner relationship", "element-a"),
            association("inner relationship", "element-a", "element-b"),
        )), configured)
        assertEquals(2, built.stats.relationshipsEmitted)
        assertTrue(built.model.contains(values.createIRI("${base}model/model/relationship/outer"), source,
            values.createIRI("${base}model/model/relationship/inner%20relationship")))
        assertTrue(built.model.contains(values.createIRI("${base}model/model/relationship/outer"), target,
            values.createIRI("${base}model/model/element/element-a")))
        assertFalse(built.model.subjects().any { it.stringValue().contains("/edges/") || it.stringValue().contains("/nodes/") })
    }
}
