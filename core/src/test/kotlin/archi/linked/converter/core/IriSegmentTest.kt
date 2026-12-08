package archi.linked.converter.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Unit tests for bounding a minted IRI path segment.
 *
 * The defect these pin: a relationship id composed from two endpoint ids and a label has no length
 * limit, but the segment becomes a filename wherever the graph is materialised as documents, and 255
 * bytes is the ceiling. On a real corpus 116 segments exceeded it and the longest reached 644 — from
 * ordinary input, participants named after the URL of their API contract.
 *
 * Bounding is only safe if it keeps the identity properties the composed form had, so most of what is
 * asserted here is that nothing else moved: equal input still gives equal output (two views merge),
 * different input still gives different output (a call still separates from a reply), and the result is
 * stable across runs (a published address does not drift).
 */
class IriSegmentTest {

    /** A participant named after the URL of its API contract, which is what makes this ordinary. */
    private val urlish =
        "https_git.example.org_group-one_subgroup_spec-registry_alpha-api-contract_-_blob_main_" +
            "specifications_openapi_v3_alpha-api-contract-openapi.yaml_alpha-api-endpoint"

    // ── The bound itself ─────────────────────────────────────────────────────

    @Test
    fun `a segment composed from two URL-shaped ids and a label fits the filesystem limit`() {
        val readable = "${urlish}__${urlish.replace("one", "two")}__wait_for_confirmation"
        assertTrue(readable.length > IriSegment.MAX_BYTES, "the input must actually be over-long: ${readable.length}")

        val segment = IriSegment.bounded(readable)
        assertTrue(IriSegment.fits(segment), "segment is ${segment.toByteArray().size} bytes: $segment")
    }

    @Test
    fun `the bound leaves headroom for a consumer's own extension`() {
        // A generator writing one file per resource appends its own suffix. Filling the 255 bytes
        // exactly would push the failure into a consumer the converter cannot see.
        val segment = IriSegment.bounded("x".repeat(4000))
        assertTrue(
            segment.toByteArray().size <= IriSegment.MAX_BYTES - 40,
            "expected ~50 bytes of headroom, got ${segment.toByteArray().size}",
        )
    }

    @Test
    fun `length is bounded however long the input grows`() {
        val lengths = listOf(1, 100, 1_000, 10_000).map { IriSegment.bounded("a".repeat(it)).length }
        assertTrue(lengths.max() <= IriSegment.READABLE_BUDGET + 2 + IriSegment.DIGEST_CHARS, "$lengths")
    }

    @Test
    fun `the limit is measured in bytes, not characters`() {
        // A multi-byte character would let a 255-character name exceed a 255-byte filename. Slugs are
        // ASCII by construction, so this guards the helper rather than the current caller.
        val threeBytesEach = "☃".repeat(100)
        assertEquals(300, threeBytesEach.toByteArray().size)
        assertTrue(!IriSegment.fits(threeBytesEach))
    }

    // ── Identity preserved ───────────────────────────────────────────────────

    @Test
    fun `equal composed forms give equal segments, so two views merge`() {
        // The property the whole grouping feature rests on: one arrow drawn in two diagrams must mint
        // one IRI. A counter-based id could not promise this; a digest of the content can.
        val readable = "ClientApp__OrderService__create_order"
        assertEquals(IriSegment.bounded(readable), IriSegment.bounded(readable))
    }

    @Test
    fun `a call and a reply stay distinct`() {
        assertNotEquals(
            IriSegment.bounded("ClientApp__OrderService__call"),
            IriSegment.bounded("ClientApp__OrderService__reply"),
        )
    }

    @Test
    fun `two over-long segments sharing a truncated prefix are still distinct`() {
        // The case truncation alone would break. Both readable forms agree for the first 180
        // characters and differ only in the label at the end, so without the digest they would
        // collapse onto one resource — trading an unwritable id for a silently wrong one.
        val a = "${urlish}__${urlish}__approve"
        val b = "${urlish}__${urlish}__reject"
        assertEquals(a.take(IriSegment.READABLE_BUDGET), b.take(IriSegment.READABLE_BUDGET), "premise")
        assertNotEquals(IriSegment.bounded(a), IriSegment.bounded(b))
    }

    // ── Stability ────────────────────────────────────────────────────────────

    @Test
    fun `the digest is a fixed value, not merely self-consistent`() {
        // Pinned deliberately. An id scheme that shifts between releases silently moves every
        // published address, so this test is meant to fail loudly if the algorithm is ever changed.
        assertEquals("60f79e38d012a705ddc3", IriSegment.digest("ClientApp__OrderService__create_order"))
    }

    @Test
    fun `the readable head stays greppable in the segment`() {
        // The reason for keeping a prefix at all: an operator reading a graph can still see which
        // participants and which label an id came from, without resolving it.
        val segment = IriSegment.bounded("ClientApp__OrderService__create_order")
        assertTrue(segment.startsWith("ClientApp__OrderService__create_order__"), segment)
    }

    @Test
    fun `the head does not run into the digest with a trailing separator`() {
        // Truncation can land mid-separator, which would read as `..._____digest`.
        val readable = "a".repeat(IriSegment.READABLE_BUDGET - 1) + "___tail"
        val segment = IriSegment.bounded(readable)
        assertTrue(!segment.contains("____"), segment)
    }
}
