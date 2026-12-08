package archi.linked.converter.plantuml

import archi.linked.converter.core.IriSegment
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * How a relationship gets its identity, which in PlantUML has to be synthesised.
 *
 * The observable half is specified in `spec/.../index-validation.feature` under `@collision`; these
 * cover the rule underneath it. The rule matters because the id becomes a published IRI: it decides
 * which arrows are one resource across views and which are two, and it used to decide that wrongly —
 * while the id was `{source}__{target}` with a repeat counter kept per *file* and a namespace per
 * *model*, a call in one view and a reply in another collided on one `uml:Message`.
 */
class RelationshipIdentityTest {

    private val parser = PlantUmlParser()

    private fun sequence(vararg lines: String) = parser.parseSource(
        "@startuml\nparticipant ClientApp\nparticipant OrderService\n" + lines.joinToString("\n") + "\n@enduml\n",
        modelId = "order-domain",
        sourceFile = "test.puml",
    )

    private fun ids(model: PumlModel) = model.relationships.map { it.id }

    /**
     * The composed, readable form of each id — what these tests assert identity against.
     *
     * The id itself is that form bounded: truncated, with a digest appended, because a segment
     * composed from two endpoint ids and a label has no length limit while a filename does. Asserting
     * against digests would say nothing a reader could check, so the semantics are pinned on the
     * composed form and the bounding is pinned separately below.
     */
    private fun notations(model: PumlModel) = model.relationships.map { it.notation }

    // ── The label carries identity ───────────────────────────────────────────

    @Test
    fun `a labelled message is keyed on its label`() {
        val model = sequence("ClientApp -> OrderService: create order")
        assertEquals(listOf("ClientApp__OrderService__create_order"), notations(model))
    }

    @Test
    fun `a call and a reply between the same pair are two relationships`() {
        // The originally reported defect, at the level it is caused: these differ in label, so they
        // differ in id, and nothing has to merge them or fail.
        val model = sequence(
            "ClientApp -> OrderService: create order",
            "ClientApp --> OrderService: order created",
        )
        assertEquals(
            listOf("ClientApp__OrderService__create_order", "ClientApp__OrderService__order_created"),
            notations(model),
        )
        assertEquals(
            listOf(RelType.SEQUENCE_CALL, RelType.SEQUENCE_RETURN),
            model.relationships.map { it.relType },
        )
    }

    @Test
    fun `label case and spacing do not affect the id`() {
        // An edited capital must not move a published IRI, so the label is normalised on the way
        // into the id. It is *not* normalised on the way into the graph: the label stays as the
        // author wrote it, internal spacing and all, because rewriting someone's prose is not the
        // converter's business. So these two agree on identity and disagree on their label, which is
        // the spelling variance ConceptCollisions reconciles rather than refuses — the normalisation
        // here and the comparison there are the same function, LabelIdentity.canonical.
        val lower = sequence("ClientApp -> OrderService: create order")
        val upper = sequence("ClientApp -> OrderService:   Create   Order")

        assertEquals(notations(lower), notations(upper))
        assertEquals(listOf("ClientApp__OrderService__create_order"), notations(upper))
        assertEquals("create order", lower.relationships.single().label)
        assertEquals("Create   Order", upper.relationships.single().label)
    }

    @Test
    fun `a label is read without the punctuation of the list it is stored in`() {
        // A PlantUML Display is a list of lines and its toString() is the list's, so reading it as a
        // string published skos:prefLabel "[create order]" — brackets included.
        val model = sequence("ClientApp -> OrderService: create order")
        assertEquals("create order", model.relationships.single().label)
    }

    // ── Unlabelled relationships fall back to their kind ─────────────────────

    @Test
    fun `unlabelled messages are keyed on their kind`() {
        val model = sequence("ClientApp -> OrderService", "ClientApp --> OrderService", "ClientApp ->> OrderService")
        assertEquals(listOf("ClientApp__OrderService__call", "ClientApp__OrderService__reply", "ClientApp__OrderService__async"), notations(model))
    }

    @Test
    fun `an unlabelled message has no label rather than an empty one`() {
        // An unlabelled arrow used to yield the two characters "[]", which is not empty, so it
        // counted as a label — and the id had nothing to fall back to.
        assertNull(sequence("ClientApp -> OrderService").relationships.single().label)
    }

    // ── Order of appearance is the last resort, not the first ────────────────

    @Test
    fun `only arrows identical in every respect need a positional suffix`() {
        val model = sequence(
            "ClientApp -> OrderService: create order",
            "ClientApp -> OrderService: create order",
        )
        assertEquals(
            listOf("ClientApp__OrderService__create_order", "ClientApp__OrderService__create_order_2"),
            notations(model),
        )
    }

    @Test
    fun `arrows differing only in kind do not need a positional suffix`() {
        val model = sequence("ClientApp -> OrderService: ping", "ClientApp --> OrderService: ping")
        assertEquals(listOf("ClientApp__OrderService__ping", "ClientApp__OrderService__ping_2"), notations(model))
        // Same label, different sort: the id cannot express the difference, so the counter carries
        // it. Recorded rather than asserted as desirable — the sort is in uml:messageSort either way.
        assertEquals(
            listOf(RelType.SEQUENCE_CALL, RelType.SEQUENCE_RETURN),
            model.relationships.map { it.relType },
        )
    }

    // ── Lost messages ────────────────────────────────────────────────────────

    @Test
    fun `a lost message is marked and an ordinary one is not`() {
        val model = sequence("ClientApp ->x OrderService: fire and forget", "ClientApp -> OrderService: normal call")
        val (lost, normal) = model.relationships
        assertTrue(lost.lost, "`->x` is a lost message")
        assertFalse(normal.lost, "`->` is not")
        // Lostness is not a sort: a lost synchronous call is still a synchCall.
        assertEquals(RelType.SEQUENCE_CALL, lost.relType)
    }

    // ── The same rule applies to structural relationships ────────────────────

    @Test
    fun `a labelled class-diagram relationship is keyed on its label`() {
        val model = parser.parseSource(
            "@startuml\nclass A\nclass B\nA --> B: owns\nA --> B: manages\n@enduml\n",
            modelId = "shop",
            sourceFile = "classes.puml",
        )
        assertEquals(listOf("A__B__owns", "A__B__manages"), notations(model))
    }

    @Test
    fun `an unlabelled class-diagram relationship is keyed on its type`() {
        val model = parser.parseSource(
            "@startuml\nclass A\nclass B\nA --> B\n@enduml\n",
            modelId = "shop",
            sourceFile = "classes.puml",
        )
        assertEquals(listOf("A__B__association"), notations(model))
    }

    // ── The id is bounded, the notation is not ───────────────────────────────
    //
    // Composing endpoint ids and a label is right for identity and unbounded in length, and a path
    // segment becomes a filename the moment anything writes one document per resource. These pin the
    // split: the notation keeps the whole composed form, the id is what fits.

    @Test
    fun `the id is the bounded form of the notation`() {
        val rel = sequence("ClientApp -> OrderService: create order").relationships.single()
        assertEquals("ClientApp__OrderService__create_order", rel.notation)
        assertEquals(IriSegment.bounded(rel.notation), rel.id)
        // Still greppable: an operator reading the graph can see where it came from without resolving.
        assertTrue(rel.id.startsWith("ClientApp__OrderService__create_order__"), rel.id)
    }

    @Test
    fun `a message between participants named by URL gets an id that fits a filename`() {
        // The reported case, and it is ordinary rather than pathological: an author names a
        // participant after the URL of its API contract and gives it no alias, so the URL is what
        // the source refers to it by and therefore what its id is built from. Unbounded, this
        // produced 644-byte segments and the document generator aborted on them.
        val alpha = "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/" +
            "specifications/openapi/v3/alpha-api-contract-openapi.yaml"
        val beta = "https://git.example.org/group-two/platform-services/beta-proxy/-/blob/develop/" +
            "specifications/openapi/v3/beta-proxy-openapi-2.0.yml"
        val model = parser.parseSource(
            "@startuml\nparticipant \"$alpha\"\nparticipant \"$beta\"\n" +
                "\"$alpha\" -> \"$beta\": wait for confirmation\n@enduml\n",
            modelId = "order-domain",
            sourceFile = "urls.puml",
        )

        val rel = model.relationships.single()
        assertTrue(
            rel.notation.toByteArray().size > IriSegment.MAX_BYTES,
            "the composed form must actually be over-long: ${rel.notation.toByteArray().size}",
        )
        assertTrue(IriSegment.fits(rel.id), "id is ${rel.id.toByteArray().size} bytes: ${rel.id}")
    }

    @Test
    fun `two over-long messages that share a truncated prefix stay distinct`() {
        // What truncation alone would break. Both compose to the same first 180 characters and differ
        // only in the label, so without the digest they would collapse onto one resource — trading an
        // unwritable id for a silently wrong one.
        val long = "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/" +
            "specifications/openapi/v3/alpha-api-contract-openapi.yaml"
        val model = parser.parseSource(
            "@startuml\nparticipant \"$long\"\nparticipant \"${long}x\"\n" +
                "\"$long\" -> \"${long}x\": approve\n\"$long\" -> \"${long}x\": reject\n@enduml\n",
            modelId = "order-domain",
            sourceFile = "urls.puml",
        )

        val (approve, reject) = model.relationships
        assertEquals(
            approve.notation.take(IriSegment.READABLE_BUDGET),
            reject.notation.take(IriSegment.READABLE_BUDGET),
            "premise: the readable forms agree up to the budget",
        )
        assertNotEquals(approve.id, reject.id)
        assertTrue(IriSegment.fits(approve.id) && IriSegment.fits(reject.id))
    }

    @Test
    fun `the same arrow in two views still mints one id`() {
        // Bounding must not cost the property the whole grouping feature rests on. The digest is over
        // content alone, so it holds.
        val a = sequence("ClientApp -> OrderService: create order")
        val b = parser.parseSource(
            "@startuml\nparticipant ClientApp\nparticipant OrderService\n" +
                "ClientApp -> OrderService: Create Order\n@enduml\n",
            modelId = "order-domain",
            sourceFile = "other.puml",
        )
        assertEquals(ids(a), ids(b))
    }
}
