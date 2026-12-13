package archi.linked.converter.plantuml

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.TypeMapping
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class PlantUmlConverterTest {

    private val sampleFile = File(javaClass.classLoader.getResource("sample-component.puml")!!.toURI())

    @Test
    fun `parser extracts elements and relationships from component diagram`() {
        val parser = PlantUmlParser()
        val model = parser.parse(sampleFile, "test-order")

        assertTrue(model.elements.isNotEmpty(), "Should extract elements")
        assertTrue(model.relationships.isNotEmpty(), "Should extract relationships")
        // PlantUML may detect component diagrams as CLASS depending on syntax
        assertTrue(model.diagramType == DiagramType.COMPONENT || model.diagramType == DiagramType.CLASS,
            "Expected COMPONENT or CLASS, got ${model.diagramType}")
        assertEquals("test-order", model.modelId)
    }

    @Test
    fun `emitter produces valid Linked Archi RDF`() {
        val parser = PlantUmlParser()
        val pumlModel = parser.parse(sampleFile, "test-order")

        val emitter = LinkedArchiEmitter()
        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = "https://example.org/la/",
            modelId = "test-order"
        )

        val rdfModel = emitter.emit(pumlModel, opts)

        // Basic count checks
        val counts = ConversionVerifier.countEntities(rdfModel, opts.nsCore, opts.nsCoreVis)
        assertEquals(pumlModel.elements.size, counts.elements, "Element count mismatch")
        assertEquals(pumlModel.relationships.size, counts.relationships, "Relationship count mismatch")
        assertTrue(counts.diagrams > 0, "Should have at least one diagram")
        assertTrue(counts.folders > 0, "Should have folders")
        assertTrue(counts.viewNodes > 0, "Should have view nodes")
        assertTrue(counts.viewLinks > 0, "Should have view links")
    }

    @Test
    fun `emitter output passes verification checks`() {
        val parser = PlantUmlParser()
        val pumlModel = parser.parse(sampleFile, "test-order")

        val emitter = LinkedArchiEmitter()
        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = "https://example.org/la/",
            modelId = "test-order"
        )

        val rdfModel = emitter.emit(pumlModel, opts)
        val result = ConversionVerifier.verify(rdfModel)

        assertTrue(result.passed, "Verification failed: ${result.issues.joinToString("; ")}")
    }

    @Test
    fun `emitter uses type mapping overrides`() {
        val parser = PlantUmlParser()
        val pumlModel = parser.parse(sampleFile, "test-order")

        val mapping = TypeMapping(
            elements = mapOf("component" to "https://vocab.example.org/ont#ApplicationComponent"),
            namespaces = mapOf("ont" to "https://vocab.example.org/ont#")
        )

        val emitter = LinkedArchiEmitter()
        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = "https://example.org/la/",
            modelId = "test-order",
            typeMapping = mapping
        )

        val rdfModel = emitter.emit(pumlModel, opts)

        // Verify custom type IRI is used
        val customType = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
            .createIRI("https://vocab.example.org/ont#ApplicationComponent")
        val hasCustomType = rdfModel.contains(null, org.eclipse.rdf4j.model.vocabulary.RDF.TYPE, customType)
        assertTrue(hasCustomType, "Should use custom type mapping")
    }

    /**
     * What identifies a thing, and what names an arrow (ADR 0012).
     *
     * An element's id and a view's id are the identifiers their source gives them: a `dcterms:identifier`
     * each, said once. PlantUML gives an arrow none, so the name composed for it stays a `skos:notation`.
     * With the option off, neither is written.
     */
    @Test
    fun `an element's and a view's id are identifiers, and an arrow's composed name stays a notation`() {
        val vf = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        val identifier = vf.createIRI("http://purl.org/dc/terms/identifier")
        val notation = vf.createIRI("http://www.w3.org/2004/02/skos/core#notation")
        val base = "https://example.org/la/"
        val puml = PlantUmlParser().parseSource(
            "@startuml\nclass Alpha\nclass Beta\nAlpha --> Beta: owns\n@enduml\n",
            modelId = "shop",
            sourceFile = "classes.puml",
        )
        fun emit(emitIdentifiers: Boolean) = LinkedArchiEmitter().emit(
            puml,
            ConversionOptions(inputFile = sampleFile, baseIri = base, modelId = "shop", emitIdentifiers = emitIdentifiers),
        )
        val rdf = emit(true)
        fun said(predicate: org.eclipse.rdf4j.model.IRI) =
            rdf.filter(null, predicate, null).map { it.subject.stringValue().removePrefix(base) to it.`object`.stringValue() }.sortedBy { it.first }

        assertEquals(
            listOf(
                "plantuml/shop/element/Alpha" to "Alpha",
                "plantuml/shop/element/Beta" to "Beta",
                "plantuml/shop/view/shop" to "shop",
            ),
            said(identifier),
        )
        assertEquals(listOf("Alpha__Beta__owns"), said(notation).map { it.second })
        assertTrue(said(notation).single().first.startsWith("plantuml/shop/relationship/"))

        val bare = emit(false)
        assertTrue(bare.filter(null, identifier, null).isEmpty() && bare.filter(null, notation, null).isEmpty())
    }

    @Test
    fun `no generated IRIs in output`() {
        val parser = PlantUmlParser()
        val pumlModel = parser.parse(sampleFile, "test-order")

        val emitter = LinkedArchiEmitter()
        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = "https://example.org/la/",
            modelId = "test-order"
        )

        val rdfModel = emitter.emit(pumlModel, opts)
        val genIssues = ConversionVerifier.checkNoGeneratedIris(rdfModel)
        assertTrue(genIssues.isEmpty(), "Found _gen_ IRIs: $genIssues")
    }
}
