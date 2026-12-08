package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The two files a pull leaves behind: the export, and the index the converter reads.
 */
class ExportAndIndexTest {

    private fun tempDir(): File = Files.createTempDirectory("leanix-pull-test").toFile().apply { deleteOnExit() }

    private fun export(vararg ids: String) = LeanIxExport(
        exportedAt = "2026-08-15T09:12:00Z",
        workspace = LeanIxExport.Workspace(name = "acme", url = "https://acme.leanix.net/"),
        factSheetTypes = listOf("Application"),
        factSheets = ids.map { id ->
            LeanIxExport.FactSheetRecord(
                id = id, type = "Application", name = id, displayName = id, description = null,
                status = "ACTIVE", createdAt = null, updatedAt = null,
            )
        },
    )

    // ── Export ──────────────────────────────────────────────────────────────────

    @Test
    fun `an export is valid JSON carrying its format version`() {
        val file = File(tempDir(), "factsheets.json")
        export("app-1").writeTo(file)

        val root = Gson().fromJson(file.readText(), JsonObject::class.java)
        assertEquals("v1", root.get("leanixExport").asString)
        assertEquals("acme", root.getAsJsonObject("workspace").get("name").asString)
        assertEquals(1, root.getAsJsonArray("factSheets").size())
    }

    @Test
    fun `writing the same export twice produces identical bytes`() {
        // The export is meant to be committed, so a re-pull of an unchanged workspace must produce an
        // unchanged file: the diff should be the change in the inventory, not a reserialisation.
        val dir = tempDir()
        val first = File(dir, "a.json").also { export("app-1", "app-2").writeTo(it) }
        val second = File(dir, "b.json").also { export("app-1", "app-2").writeTo(it) }
        assertEquals(first.readText(), second.readText())
    }

    @Test
    fun `nulls are omitted rather than written out`() {
        val file = File(tempDir(), "factsheets.json")
        export("app-1").writeTo(file)
        assertFalse(file.readText().contains("null"), "an absent value and a null one mean the same thing")
    }

    @Test
    fun `the export directory is created if it does not exist`() {
        val file = File(tempDir(), "nested/deeper/factsheets.json")
        export("app-1").writeTo(file)
        assertTrue(file.exists())
    }

    // ── Index ───────────────────────────────────────────────────────────────────

    @Test
    fun `the generated index is the grouped model and views schema`() {
        val dir = tempDir()
        val exportFile = File(dir, "factsheets.json").also { export("app-1").writeTo(it) }
        val indexFile = File(dir, "factsheet-index.yaml")

        assertTrue(
            IndexWriter.writeIfAbsent(
                file = indexFile,
                exportFile = exportFile,
                modelId = "leanix-acme",
                title = "LeanIX — acme",
                factSheetTypes = listOf("Application", "Interface"),
            ),
        )

        val yaml = indexFile.readText()
        assertTrue(yaml.contains("model:"))
        assertTrue(yaml.contains("id: leanix-acme"))
        assertTrue(yaml.contains("views:"))
        assertTrue(yaml.contains("- id: factsheets"))
        assertTrue(yaml.contains("file: factsheets.json"), "the path is relative to the index")
        assertTrue(yaml.contains("status: publish"))
        assertTrue(yaml.contains("Application, Interface"), "the scope is recorded for a reader")
    }

    @Test
    fun `an existing index is never overwritten`() {
        // The index holds editorial decisions — the model id, the lifecycle state, extension links —
        // none of which can be regenerated from an export.
        val dir = tempDir()
        val exportFile = File(dir, "factsheets.json").also { export("app-1").writeTo(it) }
        val indexFile = File(dir, "factsheet-index.yaml").apply { writeText("# hand-edited\n") }

        val written = IndexWriter.writeIfAbsent(indexFile, exportFile, "leanix-acme")

        assertFalse(written)
        assertEquals("# hand-edited\n", indexFile.readText())
    }

    @Test
    fun `an invalid model id is refused where it is written, not where it is read`() {
        val dir = tempDir()
        val exportFile = File(dir, "factsheets.json").also { export("app-1").writeTo(it) }

        val failure = runCatching {
            IndexWriter.writeIfAbsent(File(dir, "index.yaml"), exportFile, "LeanIX Acme")
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("IRI path segment"))
    }

    @Test
    fun `a model id is derived from a subdomain however it was written`() {
        assertEquals("leanix-acme", IndexWriter.modelIdFor("acme"))
        assertEquals("leanix-acme", IndexWriter.modelIdFor("acme.leanix.net"))
        assertEquals("leanix-acme", IndexWriter.modelIdFor("https://acme.leanix.net/"))
        assertEquals("leanix-acme-eu", IndexWriter.modelIdFor("Acme_EU".replace('_', '-')))
    }

    @Test
    fun `a subdomain that cannot become an id asks for one instead of inventing it`() {
        val failure = runCatching { IndexWriter.modelIdFor("---") }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("--model-id"))
    }

    // ── Endpoints ───────────────────────────────────────────────────────────────

    @Test
    fun `endpoints are derived from a subdomain in any of the forms a user has to hand`() {
        val expected = LeanIxEndpoints(
            tokenUrl = "https://acme.leanix.net/services/mtm/v1/oauth2/token",
            graphQlUrl = "https://acme.leanix.net/services/pathfinder/v1/graphql",
            // Diagrams come from the REST bookmarks collection rather than from GraphQL, so the same
            // subdomain has to yield that URL too.
            bookmarksUrl = "https://acme.leanix.net/services/pathfinder/v1/bookmarks",
            workspaceUrl = "https://acme.leanix.net/",
        )
        assertEquals(expected, LeanIxEndpoints.of("acme"))
        assertEquals(expected, LeanIxEndpoints.of("acme.leanix.net"))
        assertEquals(expected, LeanIxEndpoints.of("https://acme.leanix.net/"))
    }

    @Test
    fun `a regional or dedicated instance can override each endpoint`() {
        val endpoints = LeanIxEndpoints.of(
            subdomain = "acme",
            tokenUrl = "https://eu.example.net/token",
            graphQlUrl = "https://eu.example.net/graphql",
            workspaceUrl = "https://eu.example.net/acme",
        )
        assertEquals("https://eu.example.net/token", endpoints.tokenUrl)
        assertEquals("https://eu.example.net/graphql", endpoints.graphQlUrl)
        assertEquals("https://eu.example.net/acme/", endpoints.workspaceUrl, "terminated, so a path can be appended")
    }

    @Test
    fun `a path where a subdomain belongs is refused`() {
        assertTrue(runCatching { LeanIxEndpoints.of("acme.leanix.net/acme/factsheet") }.isFailure)
        assertTrue(runCatching { LeanIxEndpoints.of("  ") }.isFailure)
    }
}
