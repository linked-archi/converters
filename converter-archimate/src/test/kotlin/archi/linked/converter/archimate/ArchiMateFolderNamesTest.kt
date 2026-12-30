package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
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
 * The path of a folder, which its IRI ends in and which is its `skos:notation`, keeps the letters and digits of every
 * script. la-gram's import of an Exchange file makes the same path from the same names.
 */
class ArchiMateFolderNamesTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "folder-names"
    private val ns = "${baseIri}model/$modelId/"

    /** Converts a file with these folders side by side, each holding one element: `e0` in the first, and so on. */
    private fun convert(vararg folderNames: String): Model {
        val elements = folderNames.indices.joinToString("\n") {
            """<element identifier="e$it" xsi:type="BusinessActor"><name xml:lang="en">Role $it</name></element>"""
        }
        val folders = folderNames.withIndex().joinToString("\n") { (n, name) ->
            """<item><label xml:lang="en">${name.replace("&", "&amp;")}</label><item identifierRef="e$n"/></item>"""
        }
        return convertFile(elements, folders)
    }

    private fun convertFile(elements: String, folders: String): Model {
        val file = """
            <?xml version="1.0" encoding="UTF-8"?>
            <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
                   xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" identifier="id-names">
              <name xml:lang="en">Folder names</name>
              <elements>$elements</elements>
              <organizations>$folders</organizations>
            </model>
        """.trim()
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
        LinkedArchiEmitter.write(ExchangeParser.parse(ByteArrayInputStream(file.toByteArray())), config, out, RDFFormat.TRIG)
        // The parser refuses an IRI with a character that an IRI cannot have.
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    /** The path of the folder that each element is in, by the element's identifier. */
    private fun pathsByElement(model: Model): Map<String, String> =
        model.filter(null, DCTERMS.IS_PART_OF, null)
            .filter { it.subject.stringValue().startsWith("${ns}element/") }
            .associate { it.subject.stringValue().removePrefix("${ns}element/") to it.`object`.stringValue().removePrefix("${ns}folder/") }

    /** The path that a conversion gives a folder with this name. */
    private fun pathOf(folderName: String): String = pathsByElement(convert(folderName)).getValue("e0")

    @Test
    fun `folders side by side with names in other scripts stay separate folders`() {
        val model = convert("Клиенти", "Доставчици", "Πελάτες", "注文管理")
        assertEquals(
            mapOf("e0" to "клиенти", "e1" to "доставчици", "e2" to "πελάτες", "e3" to "注文管理"),
            pathsByElement(model),
        )
        val folders = model.filter(null, RDF.TYPE, vf.createIRI("https://meta.linked.archi/core#Folder")).subjects()
        assertEquals(4, folders.size)
        for (folder in folders) {
            val path = (folder as IRI).stringValue().removePrefix("${ns}folder/")
            assertEquals(setOf(path), model.filter(folder, SKOS.NOTATION, null).objects().map { it.stringValue() }.toSet())
        }
    }

    @Test
    fun `a path keeps the letters and digits of every script, in lower case`() {
        assertEquals("métier", pathOf("Métier"))
        assertEquals("größe-gewicht", pathOf("Größe & Gewicht"))
        assertEquals("gestión-de-pedidos", pathOf("Gestión de pedidos"))
        assertEquals("процеси-2026", pathOf("Процеси 2026"))
        assertEquals("हिन्दी-नाम", pathOf("हिन्दी नाम"))
        assertEquals("co₂", pathOf("CO₂"))
    }

    @Test
    fun `a name in the letters a to z has the path it had before`() {
        assertEquals("technology-physical", pathOf("Technology & Physical"))
        assertEquals("checkout-2026", pathOf("  Checkout (2026) "))
        assertEquals("views", pathOf("--Views--"))
        assertEquals("a-b-c", pathOf("a_b.c"))
        assertEquals("1-strategy", pathOf("1\uFE0F\u20E3 Strategy"))
        assertEquals("services", pathOf("\u2699\uFE0F Services"))
    }

    @Test
    fun `an accent written as a character of its own gives the same path as the letter with the accent`() {
        assertEquals("caf\u00E9", pathOf("Cafe\u0301"))
        assertEquals("caf\u00E9", pathOf("Caf\u00E9"))
        // The sign ≠, as one character and as an equals sign with a stroke after it.
        assertEquals("a-b", pathOf("A \u2260 B"))
        assertEquals("a-b", pathOf("A =\u0338 B"))
    }

    @Test
    fun `a capital sigma gives the same letter everywhere in a name, so that la-gram makes the same path`() {
        // In lower case, Σ is ς at the end of a word. Java and JavaScript do not always agree on where a word ends.
        assertEquals("πελατησ", pathOf("ΠΕΛΑΤΗΣ"))
        assertEquals("ρολοσ-α", pathOf("ΡΟΛΟΣ-Α"))
        assertEquals("ρολοσ-α", pathOf("ΡΟΛΟΣ: Α"))
        // A name that has ς keeps it.
        assertEquals("πελάτες", pathOf("Πελάτες"))
    }

    @Test
    fun `an invisible character that chooses the drawing of a letter is left out, because an IRI cannot have it`() {
        // 葛 with a variation selector after it, U+E0100, as names of places in Japan are written.
        assertEquals("葛飾区", pathOf("葛\uDB40\uDD00飾区"))
    }

    @Test
    fun `the path of a folder in a folder has the names of both`() {
        val model = convertFile(
            elements = """<element identifier="e0" xsi:type="BusinessActor"><name xml:lang="en">Role</name></element>""",
            folders = """
                <item><label xml:lang="de">Geschäft</label>
                  <item><label xml:lang="de">Kunden &amp; Märkte</label><item identifierRef="e0"/></item>
                </item>
            """,
        )
        assertEquals(mapOf("e0" to "geschäft--kunden-märkte"), pathsByElement(model))
    }
}
