package archi.linked.backstage.pull

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The hand-authored input to a pull: which repositories a catalog is collected from. */
class SourcesManifestTest {

    @TempDir
    lateinit var dir: File

    private fun manifest(body: String): File =
        File(dir, "sources.yaml").apply { writeText(body.trimIndent()) }

    @Test
    fun `an entry needs only an id and a repo`() {
        val source = SourcesManifest.load(
            manifest(
                """
                sources:
                  - id: order-service
                    repo: https://git.example.org/group/order-service
                """
            )
        ).sources.single()

        assertEquals("order-service", source.id)
        assertEquals(SourcesManifest.DEFAULT_REF, source.ref, "HEAD is GitLab's default branch")
        assertEquals(SourcesManifest.DEFAULT_PATH, source.path)
        assertNull(source.group)
        assertEquals("order-service.yaml", source.outputPath)
    }

    @Test
    fun `defaults apply where an entry says nothing, and an entry overrides them`() {
        val sources = SourcesManifest.load(
            manifest(
                """
                defaults:
                  ref: main
                  path: catalog/catalog-info.yaml
                sources:
                  - id: inherits
                    repo: https://git.example.org/group/a
                  - id: overrides
                    repo: https://git.example.org/group/b
                    ref: release-2026-08
                    path: catalog-info.yaml
                """
            )
        ).sources.associateBy { it.id }

        assertEquals("main", sources.getValue("inherits").ref)
        assertEquals("catalog/catalog-info.yaml", sources.getValue("inherits").path)
        assertEquals("release-2026-08", sources.getValue("overrides").ref)
        assertEquals("catalog-info.yaml", sources.getValue("overrides").path)
    }

    @Test
    fun `a group becomes an output directory`() {
        val source = SourcesManifest.load(
            manifest(
                """
                sources:
                  - id: order-service
                    group: orders
                    repo: https://git.example.org/group/order-service
                """
            )
        ).sources.single()
        assertEquals("orders/order-service.yaml", source.outputPath)
    }

    // ── What is refused ─────────────────────────────────────────────────────

    @Test
    fun `an id that cannot be an IRI path segment is refused here, not by the converter`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SourcesManifest.load(
                manifest(
                    """
                    sources:
                      - id: "Order Service"
                        repo: https://git.example.org/group/order-service
                    """
                )
            )
        }
        assertTrue(error.message!!.contains("cannot be an id"), error.message)
    }

    @Test
    fun `a repeated id is refused, since it names the written file`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SourcesManifest.load(
                manifest(
                    """
                    sources:
                      - id: order-service
                        repo: https://git.example.org/group/a
                      - id: order-service
                        repo: https://git.example.org/group/b
                    """
                )
            )
        }
        assertTrue(error.message!!.contains("Duplicate id"), error.message)
    }

    @Test
    fun `two entries reading one file are refused, since the catalog would hold it twice`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SourcesManifest.load(
                manifest(
                    """
                    sources:
                      - id: one
                        repo: https://git.example.org/group/a
                      - id: two
                        repo: https://git.example.org/group/a
                    """
                )
            )
        }
        assertTrue(error.message!!.contains("read the same file"), error.message)
    }

    @Test
    fun `a monorepo publishing two descriptors is allowed`() {
        // Same repository, different paths: two descriptors, not one read twice.
        val sources = SourcesManifest.load(
            manifest(
                """
                sources:
                  - id: one
                    repo: https://git.example.org/group/mono
                    path: services/one/catalog-info.yaml
                  - id: two
                    repo: https://git.example.org/group/mono
                    path: services/two/catalog-info.yaml
                """
            )
        ).sources
        assertEquals(2, sources.size)
    }

    @Test
    fun `an entry without an id is refused rather than named after its repository`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SourcesManifest.load(
                manifest(
                    """
                    sources:
                      - repo: https://git.example.org/group/order-service
                    """
                )
            )
        }
        assertTrue(error.message!!.contains("no 'id:'"), error.message)
    }

    @Test
    fun `an empty sources list is refused rather than pulling nothing`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SourcesManifest.load(manifest("sources: []"))
        }
        assertTrue(error.message!!.contains("lists no sources"), error.message)
    }
}
