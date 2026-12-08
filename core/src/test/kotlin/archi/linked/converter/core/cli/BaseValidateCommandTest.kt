package archi.linked.converter.core.cli

import archi.linked.converter.core.validation.PublishedAssets
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SHACL
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BaseValidateCommandTest {

    private val values = SimpleValueFactory.getInstance()

    private fun command(directory: File, data: String): BaseValidateCommand {
        val input = File(directory, "data.ttl").apply { writeText(data) }
        val shapes = File(directory, "shapes.ttl").apply {
            writeText(
                """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix ex: <https://example.org/> .
                ex:NamedThing a sh:NodeShape ;
                    sh:targetClass ex:Thing ;
                    sh:property [ sh:path ex:name ; sh:minCount 1 ] .
                """.trimIndent()
            )
        }
        return object : BaseValidateCommand() {
            override val converterId = "validation-test"
            override fun defaultShapeAssets(): List<PublishedAssets.Asset> = emptyList()
        }.apply {
            this.input = input
            this.shapes = listOf(shapes.absolutePath)
            reportFile = File(directory, "out/report.ttl")
            assetDir = File(directory, "assets")
            offline = true
        }
    }

    @Test
    fun `successful validation writes a conforming report`(@TempDir directory: File) {
        val command = command(
            directory,
            "<https://example.org/thing> a <https://example.org/Thing> ; <https://example.org/name> \"Thing\" ."
        )

        assertEquals(0, command.call())
        val report = command.reportFile!!.inputStream().use { Rio.parse(it, "", RDFFormat.TURTLE) }
        val subject = report.filter(null, RDF.TYPE, SHACL.VALIDATION_REPORT).subjects().single()
        assertTrue(report.contains(subject, SHACL.CONFORMS, values.createLiteral(true)))
        assertFalse(report.contains(subject, SHACL.RESULT, null))
    }

    @Test
    fun `a successful rerun replaces the previous violation report`(@TempDir directory: File) {
        val command = command(directory, "<https://example.org/thing> a <https://example.org/Thing> .")

        assertEquals(1, command.call())
        val failedReport = command.reportFile!!.inputStream().use { Rio.parse(it, "", RDFFormat.TURTLE) }
        assertTrue(failedReport.contains(null, SHACL.CONFORMS, values.createLiteral(false)))
        assertTrue(failedReport.contains(null, SHACL.RESULT, null))

        command.input!!.appendText("\n<https://example.org/thing> <https://example.org/name> \"Thing\" .\n")
        assertEquals(0, command.call())
        val cleanReport = command.reportFile!!.inputStream().use { Rio.parse(it, "", RDFFormat.TURTLE) }
        assertTrue(cleanReport.contains(null, SHACL.CONFORMS, values.createLiteral(true)))
        assertFalse(cleanReport.contains(null, SHACL.RESULT, null))
    }

    @Test
    fun `execution errors do not create a conforming report`(@TempDir directory: File) {
        val command = command(directory, "not valid Turtle")

        assertEquals(2, command.call())
        assertFalse(command.reportFile!!.exists())
    }
}
