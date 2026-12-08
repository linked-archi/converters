package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Unit tests for cross-view identity collision detection.
 *
 * The element half is specified in `spec/.../index-validation.feature`; these cover the rules
 * underneath it, and in particular that **relationships** are held to the same terms — a relationship
 * is minted into the same per-model namespace and collides the same way.
 *
 * The division these tests exist to hold is between a *conflict* and a *variance*. Two views can
 * disagree about what a thing is, which nothing can reconcile and which fails the run; or they can
 * agree about the thing and spell its label differently, which [LabelIdentity] already treats as one
 * thing on purpose and which is reduced to a single label with a warning. Collapsing the second into
 * the first is what made the check unusable: on the corpus that prompted the change, every fatal
 * collision was a spelling variance and none was a genuine conflict.
 */
class ConceptCollisionsTest {

    private val vf = SimpleValueFactory.getInstance()

    private val uml = "https://meta.linked.archi/uml/onto#"
    private val model = "https://example.org/graph/plantuml/order-domain"

    private fun concept(
        iri: String,
        label: String?,
        vararg types: String,
    ): Model = LinkedHashModel().apply {
        val subject: IRI = vf.createIRI(iri)
        types.forEach { add(subject, RDF.TYPE, vf.createIRI(it)) }
        label?.let { add(subject, SKOS.PREF_LABEL, vf.createLiteral(it, "en")) }
    }

    // ── Relationships ────────────────────────────────────────────────────────

    @Test
    fun `a relationship claimed by two views with different labels is a collision`() {
        // Reachable from BPMN, where ids are tool-assigned and independent of the label. PlantUML
        // cannot produce this any more — its relationship id is built from the label — except for
        // the case/spacing variant below.
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/relationship/Flow_1", "Ship order", "${uml}Message"), "proc-a.bpmn")
        collisions.inspect(concept("$model/relationship/Flow_1", "Cancel order", "${uml}Message"), "proc-c.bpmn")

        val error = assertFailsWith<IllegalArgumentException> { collisions.requireNoCollisions("order-domain") }
        val message = error.message ?: ""
        assertTrue(message.contains("Identity collision in model 'order-domain'"), message)
        assertTrue(message.contains("relationship/Flow_1"), message)
        // Both files are named, because the point of failing here rather than at validation time
        // is that the graph can still be traced back to the sources that built it.
        assertTrue(message.contains("proc-a.bpmn"), message)
        assertTrue(message.contains("proc-c.bpmn"), message)
        assertTrue(message.contains("different text"), message)
    }

    // ── Spelling variance: one thing written two ways ────────────────────────
    //
    // Not a collision, and this is the heart of the class. A relationship id is derived from the
    // label through LabelIdentity.canonical, which folds case and punctuation deliberately, so these
    // pairs were only ever one resource. Failing on them meant refusing exactly the differences the
    // id derivation had discarded on purpose.

    @Test
    fun `labels differing only in case are resolved, not refused`() {
        val id = "$model/relationship/ClientApp__OrderService__create_order"
        val collisions = ConceptCollisions()
        collisions.inspect(concept(id, "create order", "${uml}Message"), "lower.puml")
        collisions.inspect(concept(id, "Create Order", "${uml}Message"), "upper.puml")

        collisions.requireNoCollisions("order-domain")
        assertTrue(collisions.hasLabelVariance())
    }

    @Test
    fun `labels differing only in optional punctuation are resolved, not refused`() {
        val id = "$model/relationship/A__B__command_cancel_request"
        val collisions = ConceptCollisions()
        collisions.inspect(concept(id, "Command Cancel Request", "${uml}Message"), "plain.puml")
        collisions.inspect(concept(id, "Command (Cancel) Request", "${uml}Message"), "parens.puml")

        collisions.requireNoCollisions("order-domain")
        assertTrue(collisions.hasLabelVariance())
    }

    @Test
    fun `labels differing only in where the emphasis markup sits are resolved, not refused`() {
        val id = "$model/relationship/A__B__wait_for_confirmed_or_denied"
        val collisions = ConceptCollisions()
        collisions.inspect(concept(id, "Wait for **CONFIRMED** or DENIED", "${uml}Message"), "one.puml")
        collisions.inspect(concept(id, "Wait for CONFIRMED or **DENIED**", "${uml}Message"), "two.puml")

        collisions.requireNoCollisions("order-domain")
        assertTrue(collisions.hasLabelVariance())
    }

    @Test
    fun `resolving variance leaves one label on the merged resource`() {
        // The reason this is a fix and not a downgrade: both views emitted a prefLabel for the same
        // IRI, so simply not failing would publish two of them in one language, which SKOS forbids.
        val id = "$model/relationship/ClientApp__OrderService__create_order"
        val collisions = ConceptCollisions()
        val first = concept(id, "create order", "${uml}Message")
        val second = concept(id, "Create Order", "${uml}Message")
        collisions.inspect(first, "lower.puml")
        collisions.inspect(second, "upper.puml")

        val merged: Model = LinkedHashModel().apply { addAll(first); addAll(second) }
        assertEquals(2, merged.filter(vf.createIRI(id), SKOS.PREF_LABEL, null).size)

        val warnings = mutableListOf<String>()
        collisions.resolveLabelVariance(merged) { warnings += it }

        val labels = merged.filter(vf.createIRI(id), SKOS.PREF_LABEL, null).objects().map { it.stringValue() }
        assertEquals(listOf("create order"), labels, "the first spelling seen wins")
        assertEquals(1, warnings.size)
        // The warning has to name both files and both spellings, because the only real fix is in the
        // sources and the author cannot make it without knowing where to look.
        assertTrue(warnings[0].contains("lower.puml"), warnings[0])
        assertTrue(warnings[0].contains("upper.puml"), warnings[0])
        assertTrue(warnings[0].contains("Create Order"), warnings[0])
    }

    @Test
    fun `resolving variance also reduces notation-native name predicates`() {
        // BPMN carries bpmn:name rather than skos:prefLabel, and the duplicate is just as invalid.
        val id = "$model/element/Task_1"
        val subject = vf.createIRI(id)
        val name = vf.createIRI("https://meta.linked.archi/bpmn/onto#name")
        fun named(label: String): Model = LinkedHashModel().apply {
            add(subject, RDF.TYPE, vf.createIRI("${uml}Class"))
            add(subject, name, vf.createLiteral(label))
        }

        val collisions = ConceptCollisions()
        val first = named("Ship order")
        val second = named("ship order")
        collisions.inspect(first, "a.bpmn")
        collisions.inspect(second, "b.bpmn")

        val merged: Model = LinkedHashModel().apply { addAll(first); addAll(second) }
        collisions.resolveLabelVariance(merged) {}

        assertEquals(
            listOf("Ship order"),
            merged.filter(subject, name, null).objects().map { it.stringValue() },
        )
    }

    @Test
    fun `agreement records no variance to resolve`() {
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/element/OrderService", "OrderService", "${uml}Class"), "a.puml")
        collisions.inspect(concept("$model/element/OrderService", "OrderService", "${uml}Class"), "b.puml")

        assertFalse(collisions.hasLabelVariance())
    }

    @Test
    fun `a spelling difference does not excuse a type disagreement`() {
        // Variance is only ever about the label. If the views also disagree about what the thing is,
        // the id still means two things and the run still fails.
        val id = "$model/element/Order"
        val collisions = ConceptCollisions()
        collisions.inspect(concept(id, "order", "${uml}Class"), "a.puml")
        collisions.inspect(concept(id, "Order", "${uml}Interface"), "b.puml")

        val message = assertFailsWith<IllegalArgumentException> {
            collisions.requireNoCollisions("order-domain")
        }.message ?: ""
        assertTrue(message.contains("disagree about what it is"), message)
        assertFalse(collisions.hasLabelVariance())
    }

    @Test
    fun `a label present in one view and absent in the other is not a spelling variance`() {
        // null is not a spelling of anything. Treating it as one would silently accept a view that
        // forgot the label, and LabelIdentity.sameLabel deliberately reports two nulls as unequal.
        val id = "$model/relationship/A__B"
        val collisions = ConceptCollisions()
        collisions.inspect(concept(id, "owns", "${uml}Association"), "one.puml")
        collisions.inspect(concept(id, null, "${uml}Association"), "two.puml")

        assertFailsWith<IllegalArgumentException> { collisions.requireNoCollisions("order-domain") }
        assertFalse(collisions.hasLabelVariance())
    }

    @Test
    fun `disagreeing types are reported as disagreeing about what the thing is`() {
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/element/Order", "Order", "${uml}Class"), "a.puml")
        collisions.inspect(concept("$model/element/Order", "Order", "${uml}Interface"), "b.puml")

        val message = assertFailsWith<IllegalArgumentException> {
            collisions.requireNoCollisions("order-domain")
        }.message ?: ""
        assertTrue(message.contains("disagree about what it is"), message)
        assertTrue(message.contains("distinct ids"), message)
    }

    @Test
    fun `a relationship claimed by two views with different types is a collision`() {
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/relationship/A__B", "uses", "${uml}Association"), "one.puml")
        collisions.inspect(concept("$model/relationship/A__B", "uses", "${uml}Dependency"), "two.puml")

        assertFailsWith<IllegalArgumentException> { collisions.requireNoCollisions("order-domain") }
    }

    @Test
    fun `two views agreeing on a relationship merge quietly`() {
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/relationship/A__B", "owns", "${uml}Association"), "one.puml")
        collisions.inspect(concept("$model/relationship/A__B", "owns", "${uml}Association"), "two.puml")

        collisions.requireNoCollisions("order-domain")
    }

    // ── Elements: the pre-existing contract still holds ──────────────────────

    @Test
    fun `an element claimed by two views with different labels is a collision`() {
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/element/Task_1", "Ship Order", "${uml}Class"), "a.bpmn")
        collisions.inspect(concept("$model/element/Task_1", "Dispatch Parcel", "${uml}Class"), "c.bpmn")

        assertFailsWith<IllegalArgumentException> { collisions.requireNoCollisions("order-domain") }
    }

    @Test
    fun `two views agreeing on an element merge quietly`() {
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/element/OrderService", "OrderService", "${uml}Class"), "a.puml")
        collisions.inspect(concept("$model/element/OrderService", "OrderService", "${uml}Class"), "b.puml")

        collisions.requireNoCollisions("order-domain")
    }

    // ── Scope ────────────────────────────────────────────────────────────────

    @Test
    fun `view-scoped subjects are not compared`() {
        // A node and a link belong to exactly one view by construction, so the same local id in two
        // views is two different IRIs and cannot collide. Comparing them would report a conflict
        // for the normal case of one element drawn in two diagrams.
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/view/v1/link/A__B", "owns", "${uml}Association"), "one.puml")
        collisions.inspect(concept("$model/view/v2/link/A__B", "manages", "${uml}Association"), "two.puml")

        collisions.requireNoCollisions("order-domain")
    }

    @Test
    fun `an untyped subject is skipped rather than compared on its label alone`() {
        val collisions = ConceptCollisions()
        collisions.inspect(concept("$model/relationship/A__B", "first", *emptyArray()), "one.puml")
        collisions.inspect(concept("$model/relationship/A__B", "second", *emptyArray()), "two.puml")

        collisions.requireNoCollisions("order-domain")
    }
}
