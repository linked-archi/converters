package archi.linked.converter.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Unit tests for identity declaration, agreement and change detection.
 *
 * The observable contract is specified in `spec/.../declared-identity.feature`; these cover the
 * rules underneath it — precedence, the lock's merge behaviour, and the messages each failure
 * produces.
 */
class IdentityTest {

    @TempDir
    lateinit var dir: File

    private val source get() = File(dir, "flow.puml")

    // ── DeclaredIdentity ─────────────────────────────────────────────────────

    @Test
    fun `a declared id is used as given`() {
        assertEquals(
            "order-domain",
            DeclaredIdentity.modelId("order-domain", source, requireDeclared = true),
        )
    }

    @Test
    fun `a blank declaration counts as absent`() {
        assertEquals(
            "flow",
            DeclaredIdentity.modelId("   ", source, requireDeclared = false),
        )
    }

    @Test
    fun `a declared id is validated wherever it was declared`() {
        val error = assertFailsWith<IllegalArgumentException> {
            DeclaredIdentity.modelId("My Model", source, requireDeclared = false)
        }
        assertTrue(error.message!!.contains("Invalid model id 'My Model'"), error.message)

        val viewError = assertFailsWith<IllegalArgumentException> {
            DeclaredIdentity.viewId("Order Flow", source)
        }
        assertTrue(viewError.message!!.contains("Invalid view id 'Order Flow'"), viewError.message)
        assertEquals("order-flow", DeclaredIdentity.viewId("order-flow", source))
        assertNull(DeclaredIdentity.viewId(null, source))
    }

    @Test
    fun `an unusable filename warns rather than failing`() {
        val odd = File(dir, "My Diagram.puml").apply { writeText("") }
        val warnings = mutableListOf<String>()

        val id = DeclaredIdentity.modelId(null, odd, requireDeclared = false) { warnings += it }

        assertEquals("My Diagram", id, "the derivation is still used")
        assertEquals(1, warnings.size, "and it is reported")
        assertTrue(warnings.single().contains("is not a valid id"), warnings.single())
    }

    @Test
    fun `a usable filename warns about nothing`() {
        val warnings = mutableListOf<String>()
        DeclaredIdentity.modelId(null, File(dir, "order-flow.puml"), false) { warnings += it }
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `the filename is the fallback only when an id is not required`() {
        assertEquals("flow", DeclaredIdentity.modelId(null, source, requireDeclared = false))

        val error = assertFailsWith<IllegalArgumentException> {
            DeclaredIdentity.modelId(null, source, requireDeclared = true)
        }
        assertTrue(error.message!!.contains("no model id was declared for 'flow.puml'"), error.message)
        assertTrue(error.message!!.contains("diagram index"), "should suggest the index remedy")
    }

    @Test
    fun `a converter without index support suggests only --model-id`() {
        val error = assertFailsWith<IllegalArgumentException> {
            DeclaredIdentity.modelId(null, source, requireDeclared = true, indexSupported = false)
        }
        assertTrue(error.message!!.contains("Pass --model-id."), error.message)
        assertTrue(!error.message!!.contains("diagram index"), error.message)
    }

    // ── IdentityAgreement ────────────────────────────────────────────────────

    @Test
    fun `one declaration wins uncontested, whichever side it is on`() {
        val index = File(dir, "index.yaml")
        assertEquals("a", IdentityAgreement.reconcile("view", "a", null, source, index))
        assertEquals("b", IdentityAgreement.reconcile("view", null, "b", source, index))
        assertNull(IdentityAgreement.reconcile("view", null, null, source, index))
    }

    @Test
    fun `agreeing declarations are accepted`() {
        assertEquals(
            "order-flow",
            IdentityAgreement.reconcile("view", "order-flow", "order-flow", source, null),
        )
    }

    @Test
    fun `disagreeing declarations fail and name both sides`() {
        val error = assertFailsWith<IllegalArgumentException> {
            IdentityAgreement.reconcile("model", "a", "b", source, File(dir, "index.yaml"))
        }
        assertTrue(error.message!!.contains("Conflicting model id for 'flow.puml'"), error.message)
        assertTrue(error.message!!.contains("declares 'a'"), error.message)
        assertTrue(error.message!!.contains("index.yaml declares 'b'"), error.message)
    }

    // ── IdentityLock ─────────────────────────────────────────────────────────

    private fun lock() = IdentityLock.at(File(dir, IdentityLock.FILE_NAME))

    @Test
    fun `the first run records without complaint`() {
        val lock = lock()
        assertTrue(lock.isNew, "no record exists yet")
        lock.reconcile("flow.puml", "order-domain", "order-flow")
        lock.write()

        val written = File(dir, IdentityLock.FILE_NAME)
        assertTrue(written.isFile)
        assertTrue(written.readText().contains("model: order-domain"), written.readText())
        assertTrue(written.readText().contains("view: order-flow"), written.readText())
        assertTrue(!lock().isNew, "a second run reads the record back")
    }

    @Test
    fun `an unchanged identity passes`() {
        lock().apply { reconcile("flow.puml", "m", "v") }.write()

        lock().reconcile("flow.puml", "m", "v")
    }

    @Test
    fun `an undeclared change fails and leaves the record intact`() {
        lock().apply { reconcile("flow.puml", "m", "order-flow") }.write()
        val before = File(dir, IdentityLock.FILE_NAME).readText()

        val error = assertFailsWith<IllegalArgumentException> {
            lock().reconcile("flow.puml", "m", "fulfilment")
        }
        assertTrue(error.message!!.contains("view id was published as 'order-flow', now 'fulfilment'"), error.message)
        assertEquals(before, File(dir, IdentityLock.FILE_NAME).readText())
    }

    @Test
    fun `a change declared under formerIds is authorised`() {
        lock().apply { reconcile("flow.puml", "m", "order-flow") }.write()

        lock().reconcile("flow.puml", "m", "fulfilment", formerViewIds = listOf("order-flow"))
    }

    @Test
    fun `a former id authorises its own level only`() {
        lock().apply { reconcile("flow.puml", "old-model", "order-flow") }.write()

        // The view's former id says nothing about the model that was renamed with it.
        val error = assertFailsWith<IllegalArgumentException> {
            lock().reconcile("flow.puml", "new-model", "fulfilment", formerViewIds = listOf("order-flow", "old-model"))
        }
        assertTrue(error.message!!.contains("model id was published as 'old-model'"), error.message)
        assertTrue(!error.message!!.contains("view id was published"), error.message)

        lock().reconcile(
            "flow.puml", "new-model", "fulfilment",
            formerModelIds = listOf("old-model"), formerViewIds = listOf("order-flow"),
        )
    }

    @Test
    fun `allowChange accepts an undeclared change`() {
        lock().apply { reconcile("flow.puml", "m", "order-flow") }.write()

        lock().apply { reconcile("flow.puml", "m", "fulfilment", allowChange = true) }.write()

        assertTrue(File(dir, IdentityLock.FILE_NAME).readText().contains("view: fulfilment"))
    }

    // ── Lifecycle state transitions ──────────────────────────────────────────

    @Test
    fun `the record carries the published state`() {
        lock().apply {
            reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH)
        }.write()

        val text = File(dir, IdentityLock.FILE_NAME).readText()
        assertTrue(text.contains("status: publish"), text)
    }

    @Test
    fun `a published diagram can be sent back for validation`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()

        lock().reconcile("flow.puml", "m", "v", state = LifecycleState.IN_REVIEW)
    }

    @Test
    fun `a published diagram cannot become work in progress again`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()

        val error = assertFailsWith<IllegalArgumentException> {
            lock().reconcile("flow.puml", "m", "v", state = LifecycleState.DRAFT)
        }
        assertTrue(error.message!!.contains("'publish' cannot become 'draft'"), error.message)
        assertTrue(error.message!!.contains("Send it to 'in-review' instead"), error.message)
    }

    @Test
    fun `a draft cannot skip validation`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.DRAFT) }.write()

        val error = assertFailsWith<IllegalArgumentException> {
            lock().reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH)
        }
        assertTrue(error.message!!.contains("validation 'in-review' exists to require"), error.message)
    }

    @Test
    fun `the review round trip is legal in both directions`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.DRAFT) }.write()
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.IN_REVIEW) }.write()
        // Sent back for more work, then resubmitted and approved.
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.DRAFT) }.write()
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.IN_REVIEW) }.write()
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()

        assertTrue(File(dir, IdentityLock.FILE_NAME).readText().contains("status: publish"))
    }

    @Test
    fun `staying in the same state is never a change`() {
        LifecycleState.entries.forEach { state ->
            val fresh = File(dir, "same-$state").apply { mkdirs() }
            val at = { IdentityLock.at(File(fresh, IdentityLock.FILE_NAME)) }
            at().apply { reconcile("flow.puml", "m", "v", state = state) }.write()
            at().reconcile("flow.puml", "m", "v", state = state)
        }
    }

    @Test
    fun `allowStateChange accepts an illegal transition`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()

        lock().apply {
            reconcile("flow.puml", "m", "v", state = LifecycleState.DRAFT, allowStateChange = true)
        }.write()

        assertTrue(File(dir, IdentityLock.FILE_NAME).readText().contains("status: draft"))
    }

    @Test
    fun `an index adopting states for the first time passes freely`() {
        // No status recorded, so there is no move to check. The run after this one enforces.
        lock().apply { reconcile("flow.puml", "m", "v") }.write()

        lock().reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH)
    }

    @Test
    fun `withholding something that was published is warned about, not failed`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()

        val warnings = lock().reconcileWithheld(listOf(withheldEntry(LifecycleState.IN_REVIEW)))

        assertEquals(1, warnings.size, warnings.toString())
        assertTrue(warnings.single().contains("was published as 'publish'"), warnings.single())
        // The remedy is to stop excluding the state: nothing else can withhold an entry now.
        assertTrue(warnings.single().contains("--exclude-states"), warnings.single())
    }

    @Test
    fun `an illegal transition is caught even when the entry is withheld`() {
        // The moves that withhold a diagram are the ones whose entry is then never converted, so
        // checking only converted entries would skip exactly the interesting cases.
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()

        val error = assertFailsWith<IllegalArgumentException> {
            lock().reconcileWithheld(listOf(withheldEntry(LifecycleState.DRAFT)))
        }
        assertTrue(error.message!!.contains("'publish' cannot become 'draft'"), error.message)
    }

    @Test
    fun `withholding records the new state but keeps the published ids`() {
        lock().apply { reconcile("flow.puml", "m", "published-view", state = LifecycleState.PUBLISH) }.write()

        lock().apply { reconcileWithheld(listOf(withheldEntry(LifecycleState.IN_REVIEW))) }.write()

        val text = File(dir, IdentityLock.FILE_NAME).readText()
        assertTrue(text.contains("status: in-review"), "the state moved:\n$text")
        // Nothing new was published, so what was published has not changed. Overwriting it would
        // let a rename slip past the identity check on the run that republishes.
        assertTrue(text.contains("view: published-view"), "the published id must survive:\n$text")
    }

    @Test
    fun `the warning is said once, not on every later run`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()

        lock().apply {
            assertEquals(1, reconcileWithheld(listOf(withheldEntry(LifecycleState.IN_REVIEW))).size)
        }.write()

        // The record now says in-review, which was never published, so there is nothing left to say.
        assertEquals(
            emptyList(),
            lock().reconcileWithheld(listOf(withheldEntry(LifecycleState.IN_REVIEW))),
        )
    }

    @Test
    fun `withholding something with no record does nothing at all`() {
        // Never published, never observed: no transition to check and nothing to warn about.
        assertEquals(emptyList(), lock().reconcileWithheld(listOf(withheldEntry(LifecycleState.DRAFT))))
    }

    @Test
    fun `a withheld state still moves on, so the next transition is judged from it`() {
        lock().apply { reconcile("flow.puml", "m", "v", state = LifecycleState.PUBLISH) }.write()
        lock().apply { reconcileWithheld(listOf(withheldEntry(LifecycleState.IN_REVIEW))) }.write()

        // in-review -> draft is legal; it would not be from publish.
        lock().reconcileWithheld(listOf(withheldEntry(LifecycleState.DRAFT)))
    }

    private fun withheldEntry(state: LifecycleState) = ModelMetadata(
        modelId = "m", fileName = "flow.puml", viewId = "v", state = state,
    )

    @Test
    fun `every state can reach a published state again`() {
        // Nothing may be a dead end: an author who retires or withdraws a diagram must be able to
        // bring it back without editing the lock by hand.
        LifecycleState.entries.forEach { state ->
            val reachable = state.transitionsTo + state
            assertTrue(
                reachable.any { it.published } ||
                    state.transitionsTo.any { next -> next.transitionsTo.any { it.published } },
                "'${state.id}' cannot reach a published state",
            )
        }
    }

    @Test
    fun `a partial run keeps the records of files it did not process`() {
        lock().apply {
            reconcile("a.puml", "m", "view-a")
            reconcile("b.puml", "m", "view-b")
        }.write()

        // A later run converts only a.puml.
        lock().apply { reconcile("a.puml", "m", "view-a") }.write()

        val text = File(dir, IdentityLock.FILE_NAME).readText()
        assertTrue(text.contains("a.puml"), text)
        assertTrue(text.contains("b.puml"), "the untouched entry must survive:\n$text")
    }

    @Test
    fun `no lock is kept when no index is in use`() {
        assertNull(IdentityLock.beside(null))
    }
}
