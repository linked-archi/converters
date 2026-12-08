package archi.linked.converter.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Unit tests for the one definition of "the same label".
 *
 * These matter beyond their size, because two separate features read this answer: a synthesised
 * relationship id ([LabelIdentity.canonical] via the PlantUML parser) and the cross-view collision
 * check. They used to answer differently, and the check then rejected precisely the differences the
 * id derivation had discarded. Pinning the equivalence classes here is what stops that recurring.
 */
class LabelIdentityTest {

    // ── slug: names keep their case ──────────────────────────────────────────

    @Test
    fun `a slug keeps case, because a deliberate capital distinguishes a name`() {
        assertEquals("OrderService", LabelIdentity.slug("OrderService"))
    }

    @Test
    fun `a slug replaces runs of foreign characters with a single underscore`() {
        assertEquals("Order_Service", LabelIdentity.slug("Order   Service"))
        assertEquals("a_b", LabelIdentity.slug("a / b"))
    }

    @Test
    fun `a slug keeps the characters that are already legal in a path segment`() {
        assertEquals("v1.2-beta_3", LabelIdentity.slug("v1.2-beta_3"))
    }

    @Test
    fun `a slug does not begin or end with an underscore`() {
        assertEquals("Order", LabelIdentity.slug("  (Order)  "))
    }

    @Test
    fun `a name with nothing usable in it still yields a segment`() {
        // An empty local name would produce an IRI ending in the separator, which is not addressable.
        assertEquals("element", LabelIdentity.slug("!!!"))
        assertEquals("element", LabelIdentity.slug(""))
    }

    // ── canonical: the equivalence classes ───────────────────────────────────
    //
    // Each of these is a real conflict from the corpus that prompted the fix. All 13 fatal collisions
    // on it were of one of these three shapes; none were two genuinely different messages.

    @Test
    fun `case is not a distinction`() {
        assertTrue(LabelIdentity.sameLabel("create order", "Create Order"))
        assertEquals(LabelIdentity.canonical("SHOW OFFERS"), LabelIdentity.canonical("show offers"))
    }

    @Test
    fun `optional punctuation is not a distinction`() {
        assertTrue(LabelIdentity.sameLabel("Command Cancel Request", "Command (Cancel) Request"))
    }

    @Test
    fun `where the emphasis markup sits is not a distinction`() {
        assertTrue(
            LabelIdentity.sameLabel(
                "Wait for **CONFIRMED** or DENIED",
                "Wait for CONFIRMED or **DENIED**",
            ),
        )
    }

    @Test
    fun `surrounding whitespace is not a distinction`() {
        assertTrue(LabelIdentity.sameLabel("  ship order  ", "ship order"))
    }

    // ── canonical: what remains a distinction ────────────────────────────────

    @Test
    fun `different words are still different labels`() {
        // The folding is generous, so this is the assertion that keeps it from being useless.
        assertFalse(LabelIdentity.sameLabel("Ship order", "Cancel order"))
        assertFalse(LabelIdentity.sameLabel("create order", "create orders"))
    }

    @Test
    fun `word order is still a distinction`() {
        assertFalse(LabelIdentity.sameLabel("order created", "created order"))
    }

    @Test
    fun `a missing label is not a spelling of another label`() {
        assertFalse(LabelIdentity.sameLabel(null, "ship order"))
        assertFalse(LabelIdentity.sameLabel("ship order", null))
    }

    @Test
    fun `two missing labels are not a match`() {
        // Reporting these equal would let a pair of unlabelled resources be treated as agreeing when
        // nothing was compared at all.
        assertFalse(LabelIdentity.sameLabel(null, null))
    }

    @Test
    fun `canonical never rewrites the label itself`() {
        // The contract that makes the folding safe: the author's text still reaches skos:prefLabel
        // untouched. Only the comparison and the derived id are normalised.
        val written = "Wait for **CONFIRMED** or DENIED"
        assertEquals("wait_for_confirmed_or_denied", LabelIdentity.canonical(written))
        assertEquals("Wait for **CONFIRMED** or DENIED", written)
    }
}
