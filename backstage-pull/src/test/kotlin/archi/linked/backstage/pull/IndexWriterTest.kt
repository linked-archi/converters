package archi.linked.backstage.pull

import archi.linked.converter.core.DiagramsIndex
import archi.linked.converter.core.LifecycleState
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The editorial artifact: generated once, then owned by whoever edits it. */
class IndexWriterTest {

    @TempDir
    lateinit var dir: File

    private fun source(id: String, group: String? = null) = SourcesManifest.Source(
        id = id,
        repo = "https://git.example.org/group/$id",
        ref = SourcesManifest.DEFAULT_REF,
        path = SourcesManifest.DEFAULT_PATH,
        group = group,
    )

    @Test
    fun `the generated index is one the converter can read`() {
        // The point of generating it: a file the converter refuses is worse than no file, and the
        // parser is the only authority on what it accepts.
        val target = File(dir, "catalog-index.yaml")
        IndexWriter.writeIfAbsent(
            target,
            listOf(source("order-service", group = "orders"), source("payment-service", group = "payments")),
            modelId = "service-catalog",
            title = "Service Catalog",
        )

        val entries = DiagramsIndex.parse(target, LifecycleState.DEFAULT_SELECTION)
        assertEquals(listOf("service-catalog", "service-catalog"), entries.map { it.modelId })
        assertEquals(listOf("order-service", "payment-service"), entries.map { it.viewId })
        assertEquals(
            listOf("orders/order-service.yaml", "payments/payment-service.yaml"),
            entries.map { it.fileName },
        )
        assertTrue(entries.all { it.state == LifecycleState.PUBLISH })
        assertEquals("Service Catalog", entries.first().modelTitle)
    }

    @Test
    fun `an existing index is left alone`() {
        // It holds editorial decisions a pull knows nothing about — which entries are published, which
        // extension statements a team attached — and regenerating would discard exactly those.
        val target = File(dir, "catalog-index.yaml")
        val authored = """
            model:
              id: service-catalog
            views:
              - id: order-service
                file: orders/order-service.yaml
                status: deprecated
        """.trimIndent()
        target.writeText(authored)

        val wrote = IndexWriter.writeIfAbsent(target, listOf(source("order-service")), "service-catalog")

        assertFalse(wrote)
        assertEquals(authored, target.readText())
    }

    @Test
    fun `views are ordered by id, so the file does not depend on manifest order`() {
        val target = File(dir, "index.yaml")
        IndexWriter.writeIfAbsent(
            target,
            listOf(source("zebra"), source("aardvark")),
            modelId = "catalog",
        )
        val ids = DiagramsIndex.parse(target, LifecycleState.DEFAULT_SELECTION).map { it.viewId }
        assertEquals(listOf("aardvark", "zebra"), ids)
    }

    @Test
    fun `an invalid model id fails here rather than in the converter`() {
        val error = assertFailsWith<IllegalArgumentException> {
            IndexWriter.writeIfAbsent(File(dir, "i.yaml"), listOf(source("a")), "Service Catalog")
        }
        assertTrue(error.message!!.contains("cannot be a model id"), error.message)
    }

    @Test
    fun `a model id is derived from a name, and refused when nothing usable remains`() {
        assertEquals("service-catalog", IndexWriter.modelIdFor("Service Catalog"))
        assertEquals("sources", IndexWriter.modelIdFor("sources"))
        assertFailsWith<IllegalArgumentException> { IndexWriter.modelIdFor("!!!") }
    }
}
