package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeFolder
import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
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
 * A file's folders, `<organizations>`:
 *
 * - a folder is named by its first `<label>` that says something;
 * - a folder no label of which says anything — some tools write each folder at the top so, every label empty —
 *   is a folder with no name: what it holds stays in it, and its part of the path is its place among the
 *   folders with no name beside it, `untitled`, then `untitled-2`;
 * - the folders after an item with no label stay in their parent;
 * - an item that names something holds nothing: what is inside it is read as listed beside it, to any depth —
 *   an item that names something in the folder that item is in, a folder a folder of it; at the top, where it
 *   is in no folder, in none.
 */
class ArchiMateFoldersTest {

    private val vf = SimpleValueFactory.getInstance()
    private val CORE_NS = "https://meta.linked.archi/core#"
    private val SCHEMA_NS = "https://schema.org/"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "folders-test"
    private val ns = "${baseIri}model/$modelId/"

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
               xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
               identifier="id-model-folders">
          <name xml:lang="en">Bicycle rental</name>
          <elements>
            <element identifier="e-desk" xsi:type="BusinessActor"><name xml:lang="en">Front desk</name></element>
            <element identifier="e-clerk" xsi:type="BusinessRole"><name xml:lang="en">Clerk</name></element>
            <element identifier="e-till" xsi:type="ApplicationComponent"><name xml:lang="en">Till</name></element>
            <element identifier="e-bike" xsi:type="BusinessObject"><name xml:lang="en">Bike</name></element>
            <element identifier="e-repair" xsi:type="BusinessProcess"><name xml:lang="en">Repair</name></element>
            <element identifier="e-helmet" xsi:type="BusinessObject"><name xml:lang="en">Helmet</name></element>
            <element identifier="e-lock" xsi:type="BusinessObject"><name xml:lang="en">Lock</name></element>
            <element identifier="e-pump" xsi:type="BusinessObject"><name xml:lang="en">Pump</name></element>
            <element identifier="e-shed" xsi:type="BusinessObject"><name xml:lang="en">Shed</name></element>
            <element identifier="e-rack" xsi:type="BusinessObject"><name xml:lang="en">Rack</name></element>
          </elements>
          <organizations>
            <item>
              <label xml:lang="en"></label>
              <label xml:lang="nl"></label>
              <item identifierRef="e-desk"/>
              <item>
                <label xml:lang="en">Roles</label>
                <item identifierRef="e-clerk"/>
              </item>
            </item>
            <item>
              <item identifierRef="e-till"/>
            </item>
            <item>
              <label xml:lang="en">Business</label>
              <item>
                <item identifierRef="e-bike"/>
              </item>
              <item>
                <label xml:lang="en">Processes</label>
                <item identifierRef="e-repair"/>
              </item>
              <item identifierRef="e-desk">
                <item identifierRef="e-helmet">
                  <item identifierRef="e-lock"/>
                </item>
                <item>
                  <label xml:lang="en">Under an item</label>
                  <item identifierRef="e-pump"/>
                </item>
              </item>
            </item>
            <item>
              <label xml:lang="en">  </label>
              <label xml:lang="nl">Zaken</label>
              <item identifierRef="e-repair"/>
            </item>
            <item identifierRef="e-till">
              <item identifierRef="e-shed"/>
              <item>
                <label xml:lang="en">Beside the till</label>
                <item identifierRef="e-rack"/>
              </item>
            </item>
          </organizations>
        </model>
    """.trimIndent()

    @Test
    fun `a folder no label of which says anything is kept, with what it holds, named by its place`() {
        val tree = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true).folderTree
        assertEquals(
            listOf(
                listOf("untitled", "", listOf("e-desk"), listOf(listOf("untitled--roles", "Roles", listOf("e-clerk"), emptyList<Any>()))),
                listOf("untitled-2", "", listOf("e-till"), emptyList<Any>()),
                // What the item that names the desk holds is beside it: the helmet and the lock under that in
                // Business, the folder a folder of Business.
                listOf(
                    "business",
                    "Business",
                    listOf("e-desk", "e-helmet", "e-lock"),
                    listOf(
                        listOf("business--untitled", "", listOf("e-bike"), emptyList<Any>()),
                        listOf("business--processes", "Processes", listOf("e-repair"), emptyList<Any>()),
                        listOf("business--under-an-item", "Under an item", listOf("e-pump"), emptyList<Any>()),
                    ),
                ),
                // Named by its first label that says something.
                listOf("zaken", "Zaken", listOf("e-repair"), emptyList<Any>()),
                // Under an item at the top, which is in no folder: a folder at the top.
                listOf("beside-the-till", "Beside the till", listOf("e-rack"), emptyList<Any>()),
            ),
            outline(tree),
        )
    }

    @Test
    fun `a folder with no name has no name in the graph, and its path as its notation`() {
        val model = convert()
        val folders = model.filter(null, RDF.TYPE, vf.createIRI(CORE_NS, "Folder")).subjects()
        assertEquals(
            setOf<Resource>(
                iri("folder/untitled"), iri("folder/untitled--roles"), iri("folder/untitled-2"),
                iri("folder/business"), iri("folder/business--untitled"), iri("folder/business--processes"), iri("folder/zaken"),
                iri("folder/business--under-an-item"), iri("folder/beside-the-till"),
            ),
            folders,
        )
        assertTrue(model.filter(iri("folder/untitled"), schema("name"), null).isEmpty())
        assertTrue(model.filter(iri("folder/business--untitled"), schema("name"), null).isEmpty())
        assertEquals(setOf("untitled"), texts(model, iri("folder/untitled"), SKOS.NOTATION))
        assertEquals(setOf("business--untitled"), texts(model, iri("folder/business--untitled"), SKOS.NOTATION))
        assertEquals(setOf("Zaken@nl"), texts(model, iri("folder/zaken"), schema("name")))
        // In its parent, holding what it holds.
        assertTrue(model.contains(iri("folder/business--untitled"), DCTERMS.IS_PART_OF, iri("folder/business")))
        assertTrue(model.contains(iri("element/e-bike"), DCTERMS.IS_PART_OF, iri("folder/business--untitled")))
        assertTrue(model.contains(iri("folder/untitled--roles"), DCTERMS.IS_PART_OF, iri("folder/untitled")))
        assertTrue(model.contains(iri("element/e-clerk"), DCTERMS.IS_PART_OF, iri("folder/untitled--roles")))
    }

    @Test
    fun `the folders after an item with no label stay in their parent`() {
        val model = convert()
        assertTrue(model.contains(iri("folder/business--processes"), DCTERMS.IS_PART_OF, iri("folder/business")))
    }

    @Test
    fun `what an item that names something lists is beside it - in the folder that item is in, or in none at the top`() {
        val model = convert()
        val folderOf = { id: String ->
            model.filter(iri("element/$id"), DCTERMS.IS_PART_OF, null).objects().filter { it.stringValue().contains("/folder/") }.toSet()
        }
        // An item under the item that names the desk, and one under that: in Business, as the desk is there.
        assertEquals(setOf(iri("folder/business")), folderOf("e-helmet"))
        assertEquals(setOf(iri("folder/business")), folderOf("e-lock"))
        // A folder under it: a folder of Business, with what it holds.
        assertTrue(model.contains(iri("folder/business--under-an-item"), DCTERMS.IS_PART_OF, iri("folder/business")))
        assertEquals(setOf("Under an item@en"), texts(model, iri("folder/business--under-an-item"), schema("name")))
        assertEquals(setOf(iri("folder/business--under-an-item")), folderOf("e-pump"))
        // Under an item at the top, which is in no folder: the item it lists is in none, and the folder is at the
        // top, where a folder of the file's own is.
        assertEquals(emptySet<Any>(), folderOf("e-shed"))
        assertEquals(
            model.filter(iri("folder/zaken"), DCTERMS.IS_PART_OF, null).objects(),
            model.filter(iri("folder/beside-the-till"), DCTERMS.IS_PART_OF, null).objects(),
        )
        assertEquals(setOf(iri("folder/beside-the-till")), folderOf("e-rack"))
        // Each is listed in its folder, after what the file lists before it.
        val listed = { folder: String ->
            model.filter(iri("folder/$folder"), schema("itemListElement"), null).objects()
                .map { entry -> model.filter(entry as Resource, schema("item"), null).objects().first().stringValue().removePrefix(ns) }
                .toSet()
        }
        assertEquals(
            setOf("element/e-desk", "element/e-helmet", "element/e-lock", "folder/business--untitled", "folder/business--processes", "folder/business--under-an-item"),
            listed("business"),
        )
    }

    /** Each folder as `[id, name, members, folders]`. */
    private fun outline(folders: List<ExchangeFolder>): List<Any> =
        folders.map { listOf(it.id, it.name, it.memberRefs, outline(it.children)) }

    private fun convert(): Model {
        val exchange = ExchangeParser.parse(ByteArrayInputStream(xml.toByteArray()), includeViews = true)
        val config = ConverterConfig(
            base = baseIri,
            modelId = modelId,
            nsCore = CORE_NS,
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
            labelLanguage = "en",
        )
        val out = ByteArrayOutputStream()
        LinkedArchiEmitter.write(exchange, config, out, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(out.toByteArray()), baseIri, RDFFormat.TRIG)
    }

    private fun iri(local: String) = vf.createIRI(ns + local)
    private fun schema(local: String) = vf.createIRI(SCHEMA_NS, local)

    /** A subject's texts under a predicate, each as `text@language`, or `text` where it is in none. */
    private fun texts(model: Model, s: Resource, p: IRI): Set<String> =
        model.filter(s, p, null).objects().map { it as Literal }.map { it.label + it.language.map { lang -> "@$lang" }.orElse("") }.toSet()
}
