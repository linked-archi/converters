package archi.linked.converter.bpmn

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.TypeMapping
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class BpmnConverterTest {

    private val sampleFile = File(javaClass.classLoader.getResource("minimal-process.bpmn")!!.toURI())

    @Test
    fun `CMOF parser produces RDF model from BPMN XML`() {
        val metaModel = MetaModel.loadDefault()
        val converter = BpmnXmlToRdfConverter(metaModel)

        val cmofModel = converter.convert(
            xmlPath = sampleFile.toPath(),
            baseIri = "https://example.org/la/",
            includeDi = true,
            emitOntologyImports = false
        )

        assertTrue(cmofModel.size > 0, "Should produce triples")
    }

    @Test
    fun `emitter produces valid Linked Archi RDF`() {
        val metaModel = MetaModel.loadDefault()
        val converter = BpmnXmlToRdfConverter(metaModel)
        val emitter = LinkedArchiEmitter(metaModel)

        val cmofModel = converter.convert(
            xmlPath = sampleFile.toPath(),
            baseIri = "https://example.org/la/",
            includeDi = true,
            emitOntologyImports = false
        )

        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = "https://example.org/la/",
            modelId = "test-bpmn",
            includeDi = true
        )

        val rdfModel = emitter.emit(cmofModel, opts)

        val counts = ConversionVerifier.countEntities(rdfModel, opts.nsCore, opts.nsCoreVis)
        assertTrue(counts.elements > 0, "Should have elements")
        assertTrue(counts.relationships > 0, "Should have relationships")
        assertTrue(counts.folders > 0, "Should have folders")
        assertTrue(counts.totalTriples > 50, "Should have substantial output")
    }

    @Test
    fun `emitter output passes relationship endpoint verification`() {
        val metaModel = MetaModel.loadDefault()
        val converter = BpmnXmlToRdfConverter(metaModel)
        val emitter = LinkedArchiEmitter(metaModel)

        val cmofModel = converter.convert(
            xmlPath = sampleFile.toPath(),
            baseIri = "https://example.org/la/",
            includeDi = true,
            emitOntologyImports = false
        )

        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = "https://example.org/la/",
            modelId = "test-bpmn",
            includeDi = true
        )

        val rdfModel = emitter.emit(cmofModel, opts)
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(rdfModel, opts.nsCore)
        assertTrue(issues.isEmpty(), "Relationships missing endpoints: ${issues.joinToString("; ")}")
    }

    @Test
    fun `no generated IRIs in output`() {
        val metaModel = MetaModel.loadDefault()
        val converter = BpmnXmlToRdfConverter(metaModel)
        val emitter = LinkedArchiEmitter(metaModel)

        val cmofModel = converter.convert(
            xmlPath = sampleFile.toPath(),
            baseIri = "https://example.org/la/",
            includeDi = true,
            emitOntologyImports = false
        )

        val opts = ConversionOptions(
            inputFile = sampleFile,
            baseIri = "https://example.org/la/",
            modelId = "test-bpmn",
            includeDi = true
        )

        val rdfModel = emitter.emit(cmofModel, opts)
        val genIssues = ConversionVerifier.checkNoGeneratedIris(rdfModel)
        assertTrue(genIssues.isEmpty(), "Found _gen_ IRIs: $genIssues")
    }
}
