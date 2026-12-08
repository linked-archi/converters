package archi.linked.backstage.pull

import archi.linked.converter.core.SourceMap
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the puller writes is what the converter reads.
 *
 * The two halves live in different modules — `SourceMapWriter` here, `SourceMap` in core — so the format
 * is only actually a format if a round trip holds. Testing them together is the point.
 */
class SourceMapRoundTripTest {

    @TempDir
    lateinit var dir: File

    private fun entry(
        file: String,
        commit: String = "4f2c1ab8e0d1c2b3a4958677889900aabbccddee",
        path: String = "catalog-info.yaml",
        repo: String = "https://git.example.org/group/order-service",
    ) = SourceMap.Entry(
        file = file,
        repo = repo,
        ref = "main",
        commit = commit,
        path = path,
        blobUrl = SourceMapWriter.blobUrl(repo, commit, path),
        contentSha256 = "4c294617b60715c1d218e61164a3abd4808a4284cbc30e6728a01ad9aada4481",
        committedAt = "2026-08-21T09:12:33.000+00:00",
        authorName = "A. Author",
        authorEmail = "author@example.org",
    )

    private fun write(vararg entries: SourceMap.Entry, pulledAt: String? = "2026-08-21T09:12:33Z"): File =
        File(dir, "catalog-sources.yaml").also { SourceMapWriter.write(it, entries.toList(), pulledAt) }

    // ── Round trip ──────────────────────────────────────────────────────────

    @Test
    fun `every field survives a round trip`() {
        val original = entry("orders/order-service.yaml")
        val loaded = SourceMap.load(write(original))

        val read = loaded.entryFor(File(dir, "orders/order-service.yaml"))
        assertNotNull(read)
        assertEquals(original, read)
    }

    @Test
    fun `an entry becomes the SourceRef a converter needs`() {
        val loaded = SourceMap.load(write(entry("orders/order-service.yaml")))
        val ref = loaded.entryFor(File(dir, "orders/order-service.yaml"))!!.sourceRef("order-service.yaml")

        // The path inside the *source* repository, not inside the working tree the pull wrote. That is
        // the whole point: dct:source should name the file where a reader can go and find it.
        assertEquals("catalog-info.yaml", ref.repoRelativePath)
        assertEquals("catalog-info.yaml", ref.identity)
        assertEquals(
            "https://git.example.org/group/order-service/-/blob/" +
                "4f2c1ab8e0d1c2b3a4958677889900aabbccddee/catalog-info.yaml",
            ref.blobUrl,
        )
        assertEquals("4f2c1ab8e0d1c2b3a4958677889900aabbccddee", ref.commit?.sha)
        assertEquals("2026-08-21T09:12:33.000+00:00", ref.commit?.committedAt)
        assertEquals("A. Author", ref.commit?.authorName)
        assertEquals("author@example.org", ref.commit?.authorEmail)
        assertEquals(
            "https://git.example.org/group/order-service/-/commit/" +
                "4f2c1ab8e0d1c2b3a4958677889900aabbccddee",
            ref.commit?.commitUrl,
        )
    }

    @Test
    fun `a file is found however its path was spelled`() {
        val map = SourceMap.load(write(entry("orders/order-service.yaml")))
        for (spelling in listOf(
            File(dir, "orders/order-service.yaml"),
            File(dir, "./orders/order-service.yaml"),
            File("${dir.absolutePath}/orders/order-service.yaml"),
        )) {
            assertNotNull(map.entryFor(spelling), "should resolve $spelling")
        }
    }

    @Test
    fun `a file the map does not mention returns nothing`() {
        val map = SourceMap.load(write(entry("orders/order-service.yaml")))
        assertNull(map.entryFor(File(dir, "orders/other.yaml")))
    }

    // ── Stable output ───────────────────────────────────────────────────────

    @Test
    fun `an unchanged pull produces an unchanged file`() {
        // What makes the map reviewable in a merge request: the diff is the descriptors that moved,
        // not noise from a reserialisation.
        val a = entry("a.yaml", commit = "1111111111111111111111111111111111111111")
        val b = entry("b.yaml", commit = "2222222222222222222222222222222222222222")
        assertEquals(
            SourceMapWriter.render(listOf(a, b), pulledAt = null),
            SourceMapWriter.render(listOf(b, a), pulledAt = null),
            "entries are sorted, so upstream iteration order does not reach the file",
        )
    }

    @Test
    fun `the only value that always changes is one line at the top`() {
        val one = SourceMapWriter.render(listOf(entry("a.yaml")), pulledAt = "2026-08-21T09:00:00Z")
        val two = SourceMapWriter.render(listOf(entry("a.yaml")), pulledAt = "2026-08-21T10:00:00Z")
        val differing = one.lines().zip(two.lines()).filter { (l, r) -> l != r }
        assertEquals(1, differing.size, "was $differing")
        assertTrue(differing.single().first.startsWith("${SourceMapWriter.PULLED_AT}:"))
    }

    // ── What is refused ─────────────────────────────────────────────────────

    @Test
    fun `an empty pull writes an explicitly empty list, which loads`() {
        val map = SourceMap.load(write())
        assertTrue(map.isEmpty)
    }

    @Test
    fun `an entry missing a required field is refused rather than defaulted`() {
        // A converter that read a half-filled entry would fall back to its own repository, producing
        // exactly the wrong attribution this file exists to prevent.
        val file = File(dir, "map.yaml").apply {
            writeText(
                """
                ${SourceMap.FORMAT_KEY}: "${SourceMap.FORMAT_VERSION}"
                catalogs:
                  - file: a.yaml
                    repo: https://git.example.org/g/a
                    ref: main
                """.trimIndent()
            )
        }
        val error = assertFailsWith<IllegalArgumentException> { SourceMap.load(file) }
        assertTrue(error.message!!.contains("no 'commit:'"), error.message)
    }

    @Test
    fun `a future format version is refused rather than misread`() {
        val file = File(dir, "map.yaml").apply {
            writeText("${SourceMap.FORMAT_KEY}: \"99\"\ncatalogs: []\n")
        }
        val error = assertFailsWith<IllegalArgumentException> { SourceMap.load(file) }
        assertTrue(error.message!!.contains("declares"), error.message)
    }

    @Test
    fun `one file described twice is refused`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SourceMap.load(write(entry("a.yaml"), entry("./a.yaml")))
        }
        assertTrue(error.message!!.contains("more than once"), error.message)
    }

    @Test
    fun `no source map at all is an empty one, not a failure`() {
        assertTrue(SourceMap.load(null).isEmpty)
    }
}
