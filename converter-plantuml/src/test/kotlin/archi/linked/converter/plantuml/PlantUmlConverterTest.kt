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
