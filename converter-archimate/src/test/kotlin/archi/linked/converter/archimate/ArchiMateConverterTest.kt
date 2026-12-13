package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.rio.RDFFormat
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ArchiMateConverterTest {

    private val vf = SimpleValueFactory.getInstance()
    private val AM_NS = "https://meta.linked.archi/archimate3/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "payment-platform"

    private lateinit var output: String
    private lateinit var sampleFile: File

    @BeforeAll
    fun convert() {
        sampleFile = File(javaClass.classLoader.getResource("payment-platform.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(sampleFile.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = false)
        }

        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = ARCH_NS,
            nsArchimate = AM_NS,
            nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = false,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now()
        )

        val baos = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchangeModel, config, baos, RDFFormat.TRIG)
        output = baos.toString(Charsets.UTF_8)
    }

    // ─── Parser ──────────────────────────────────────────────────────

    @Test
    fun `parser extracts elements`() {
        val model = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it) }
        assertEquals(11, model.elements.size)
    }

    @Test
    fun `parser extracts relationships`() {
        val model = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it) }
        assertEquals(10, model.relationships.size)
    }

    @Test
    fun `parser extracts element types`() {
        val model = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it) }
        val types = model.elements.mapNotNull { it.type }.toSet()
        assertTrue(types.contains("BusinessActor"))
        assertTrue(types.contains("ApplicationComponent"))
        assertTrue(types.contains("BusinessService"))
    }

    @Test
    fun `parser extracts properties with resolved names`() {
        val model = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it) }
        val gateway = model.elements.first { it.id == "id-ac-gateway" }
        val propKeys = gateway.properties.mapNotNull { it.key }
        assertTrue(propKeys.contains("lifecycle"), "Should resolve prop-def-3 to 'lifecycle'")
        assertTrue(propKeys.contains("technology"), "Should resolve prop-def-5 to 'technology'")
        assertTrue(propKeys.contains("leanixUrl"), "Should resolve prop-def-1 to 'leanixUrl'")
    }

    @Test
    fun `parser extracts folder structure`() {
        val model = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it) }
        assertTrue(model.folderTree.isNotEmpty(), "Should have folder tree")
        val folderNames = model.folderTree.map { it.name }
        assertTrue(folderNames.contains("Business"))
        assertTrue(folderNames.contains("Application"))
        assertTrue(folderNames.contains("Technology"))
    }

    // ─── Emitter output ──────────────────────────────────────────────

    @Test
    fun `output contains arch Element type`() {
        assertTrue(output.contains("arch:Element"), "Should emit arch:Element")
    }

    @Test
    fun `output contains am BusinessActor type`() {
        assertTrue(output.contains("am:BusinessActor"), "Should emit am:BusinessActor")
    }

    @Test
    fun `output contains am ApplicationComponent type`() {
        assertTrue(output.contains("am:ApplicationComponent"), "Should emit am:ApplicationComponent")
    }

    @Test
    fun `output contains am Serving relationship type`() {
        assertTrue(output.contains("am:Serving"), "Should emit am:Serving (stripped from ServingRelationship)")
    }

    @Test
    fun `output contains each element's identifier`() {
        assertTrue(output.contains("dcterms:identifier \"id-ac-gateway\""), "Should emit the element's ID as its dcterms:identifier")
        assertTrue(!output.contains("skos:notation \"id-ac-gateway\""), "Should not emit the element's ID as a notation too")
    }

    @Test
    fun `output contains skos prefLabel`() {
        assertTrue(output.contains("skos:prefLabel"), "Should emit skos:prefLabel")
        assertTrue(output.contains("Payment Gateway"), "Should emit element name as prefLabel")
    }

    @Test
    fun `output contains arch QualifiedRelationship`() {
        assertTrue(output.contains("arch:QualifiedRelationship"), "Should emit arch:QualifiedRelationship")
    }

    // ─── Label language fallback ────────────────────────────────────

    private fun convertUnlabeled(labelLanguage: String? = null): String {
        val file = File(javaClass.classLoader.getResource("unlabeled-name.xml")!!.toURI())
        val exchangeModel = Files.newInputStream(file.toPath()).use { ins ->
            ExchangeParser.parse(ins, includeViews = false)
        }
        val config = ConverterConfig(
            base = baseIri,
            modelId = "unlabeled",
            nsCore = ARCH_NS,
            nsArchimate = AM_NS,
            nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = false,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
            labelLanguage = labelLanguage ?: "en",
        )
        val baos = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchangeModel, config, baos, RDFFormat.TRIG)
        return baos.toString(Charsets.UTF_8)
    }

    @Test
    fun `name without xml lang still gets an rdf langString prefLabel via default fallback`() {
        val out = convertUnlabeled()
        assertTrue(
            out.contains("\"Untagged Actor\"@en"),
            "An untagged <name> should fall back to the default --label-language (en), not a plain xsd:string"
        )
    }

    @Test
    fun `label-language overrides the fallback for untagged names`() {
        val out = convertUnlabeled(labelLanguage = "fr")
        assertTrue(
            out.contains("\"Untagged Actor\"@fr"),
            "An untagged <name> should use the configured --label-language fallback"
        )
    }

    @Test
    fun `explicit xml lang still wins over the configured fallback`() {
        // payment-platform.xml declares xml:lang="en" on every name; a non-default fallback
        // must not override it.
        val model = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it, includeViews = false) }
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = ARCH_NS,
            nsArchimate = AM_NS,
            nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = false,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = true,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
            labelLanguage = "fr",
        )
        val baos = ByteArrayOutputStream()
        LinkedArchiEmitter.write(model, config, baos, RDFFormat.TRIG)
        val out = baos.toString(Charsets.UTF_8)
        assertTrue(out.contains("\"Payment Gateway\"@en"), "Source xml:lang=\"en\" must not be overridden by --label-language")
    }

    @Test
    fun `output contains arch source and target`() {
        assertTrue(output.contains("arch:source") || output.contains("<${ARCH_NS}source>"),
            "Should emit arch:source on relationships")
        assertTrue(output.contains("arch:target") || output.contains("<${ARCH_NS}target>"),
            "Should emit arch:target on relationships")
    }

    @Test
    fun `output contains named graphs`() {
        assertTrue(output.contains("graph/semantic"), "Should have semantic named graph")
        assertTrue(output.contains("graph/provenance"), "Should have provenance named graph")
    }

    @Test
    fun `output contains property values`() {
        assertTrue(output.contains("lifecycle"), "Should emit lifecycle property")
        assertTrue(output.contains("production"), "Should emit property value 'production'")
        assertTrue(output.contains("leanixUrl"), "Should emit leanixUrl property")
        assertTrue(output.contains("leanix.example.com"), "Should emit LeanIX URL value")
    }

    @Test
    fun `output contains folder structure`() {
        assertTrue(output.contains("arch:Folder") || output.contains("<${ARCH_NS}Folder>"),
            "Should emit arch:Folder")
        assertTrue(output.contains("schema:name") || output.contains("<https://schema.org/name>"),
            "Should emit folder names")
    }

    @Test
    fun `output contains provenance`() {
        assertTrue(output.contains("prov:generatedAtTime") || output.contains("generatedAtTime"),
            "Should emit provenance timestamp")
    }

    // ─── Type mapping ────────────────────────────────────────────────

    @Test
    fun `type mapping overrides element type`() {
        val mapping = TypeMapping(elements = mapOf("BusinessActor" to "https://vocab.example.org/ont#Actor"))
        val model = Files.newInputStream(sampleFile.toPath()).use { ExchangeParser.parse(it) }
        val config = ConverterConfig(
            base = baseIri, modelId = modelId,
            nsCore = ARCH_NS, nsArchimate = AM_NS, nsCoreVis = "https://meta.linked.archi/core-vis#",
            includeViews = false, emitDirectRelationshipTriples = false,
            strictTypeMapping = false, skipUnmapped = false, validateRefs = true,
            typeMapping = mapping, runTimestamp = OffsetDateTime.now()
        )
        val baos = ByteArrayOutputStream()
        LinkedArchiEmitter.write(model, config, baos, RDFFormat.TRIG)
        val out = baos.toString(Charsets.UTF_8)
        // The IRI may be serialized as full URL or as a CURIE (m:Actor) with a registered prefix
        assertTrue(out.contains("vocab.example.org/ont#Actor") || out.contains("vocab.example.org/ont#") ,
            "Should register custom namespace or emit custom type IRI")
    }

    @Test
    fun `no _gen_ IRIs in output`() {
        assertFalse(output.contains("_gen_"), "Should not contain generated fallback IRIs")
    }
}
