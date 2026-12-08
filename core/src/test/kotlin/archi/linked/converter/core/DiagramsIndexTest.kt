package archi.linked.converter.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Unit tests for the index parser and lookup.
 *
 * The user-visible contract lives in the Gherkin features under `:spec`; these cover the rules
 * that are cheaper to state as a table than as a scenario — slug shape, which schema a file is
 * written in, and how an input file resolves to its entry.
 */
class DiagramsIndexTest {

    @TempDir
    lateinit var dir: File

    private fun index(content: String): File =
        File(dir, "index.yaml").apply { writeText(content.trimIndent()) }

    // ── Schema detection ─────────────────────────────────────────────────────

    /**
     * What keeps a view's shapes in one file (DD-41): several files form one model only through an index
     * that gives each file's view an id, so a view entry without one is no view, and two files never share
     * one. Shape ids are unique only within a file, as BPMN's are, so this is what keeps them unique in a view.
     */
    @Test
    fun `a view entry without an id is not a view`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: order-flow
                file: a.bpmn
              - file: b.bpmn
            """
        )
        assertEquals(listOf("order-flow"), DiagramsIndex.parse(file).map { it.viewId })
    }

    @Test
    fun `single model with views yields one entry per view`() {
        val file = index(
            """
            model:
              id: order-domain
              title: Order Domain
              author: Commerce Team
            views:
              - id: order-flow
                file: a.puml
              - id: fulfilment-flow
                file: b.puml
            """
        )
        val entries = DiagramsIndex.parse(file)

        assertEquals(listOf("order-domain", "order-domain"), entries.map { it.modelId })
        assertEquals(listOf("order-flow", "fulfilment-flow"), entries.map { it.viewId })
        assertEquals(listOf("Order Domain", "Order Domain"), entries.map { it.modelTitle })
    }

    @Test
    fun `several models each contribute their own views`() {
        val file = index(
            """
            models:
              - id: order-domain
                views:
                  - id: order-flow
                    file: a.puml
              - id: payments
                views:
                  - id: authorisation
                    file: b.puml
            """
        )
        val entries = DiagramsIndex.parse(file)

        assertEquals(
            listOf("order-domain" to "order-flow", "payments" to "authorisation"),
            entries.map { it.modelId to it.viewId },
        )
    }

    @Test
    fun `model level metadata is inherited by a view that does not override it`() {
        val file = index(
            """
            model:
              id: order-domain
              author: Commerce Team
              version: "2.0"
            views:
              - id: order-flow
                file: a.puml
                title: Order Flow
              - id: other
                file: b.puml
                version: "3.0"
            """
        )
        val entries = DiagramsIndex.parse(file)

        assertEquals("Commerce Team", entries[0].author)
        assertEquals("2.0", entries[0].version)
        assertEquals("Order Flow", entries[0].title)
        assertEquals("3.0", entries[1].version, "a view may override an inherited field")
        assertNull(entries[1].title, "a view title is not inherited from the model")
    }

    @Test
    fun `the flat schema leaves the view id unset so the notation can supply one`() {
        val file = index(
            """
            diagrams:
              - id: order-flow
                file: a.puml
            """
        )
        val entry = DiagramsIndex.parse(file).single()

        assertEquals("order-flow", entry.modelId)
        assertNull(entry.viewId)
    }

    @Test
    fun `models without nested views is the legacy flat list under an old alias`() {
        val file = index(
            """
            models:
              - id: order-flow
                file: a.puml
              - id: fulfilment-flow
                file: b.puml
            """
        )
        val entries = DiagramsIndex.parse(file)

        assertEquals(listOf("order-flow", "fulfilment-flow"), entries.map { it.modelId })
        assertTrue(entries.all { it.viewId == null }, "flat entries have no view id")
    }

    @Test
    fun `a model without views is rejected rather than converting nothing`() {
        val file = index(
            """
            model:
              id: order-domain
            """
        )
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file)
        }
        assertTrue(error.message!!.contains("no 'views:'"), error.message)
    }

    // ── formerIds ────────────────────────────────────────────────────────────

    @Test
    fun `formerIds are read at the level they are declared on`() {
        val file = index(
            """
            model:
              id: order-domain
              formerIds: [orders, order-mgmt]
            views:
              - id: fulfilment
                formerIds: order-flow
                file: a.puml
            """
        )
        val entry = DiagramsIndex.parse(file).single()

        assertEquals(listOf("orders", "order-mgmt"), entry.formerModelIds)
        assertEquals(listOf("order-flow"), entry.formerViewIds, "a single value is also a list")
        // The view id names the rendered SVG, so it is the view's former ids that are former
        // filenames.
        assertEquals(listOf("order-flow"), entry.formerOutputNames)
    }

    @Test
    fun `in the flat schema formerIds supersede the model id, which also names the output`() {
        val file = index(
            """
            diagrams:
              - id: order-flow
                formerIds: [orders]
                file: a.puml
            """
        )
        val entry = DiagramsIndex.parse(file).single()

        assertEquals(listOf("orders"), entry.formerModelIds)
        assertTrue(entry.formerViewIds.isEmpty(), "there is no view id to supersede")
        assertEquals(listOf("orders"), entry.formerOutputNames)
    }

    @Test
    fun `a former id is held to the same shape as a current one`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: fulfilment
                formerIds: ["../escape"]
                file: a.puml
            """
        )
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file)
        }
        assertTrue(error.message!!.contains("Invalid formerIds"), error.message)
        assertTrue(error.message!!.contains("'../escape'"), error.message)
    }

    // ── Lifecycle state ──────────────────────────────────────────────────────

    private fun allStates() = index(
        """
        model:
          id: order-domain
        views:
          - id: current
            file: a.puml
            status: publish
          - id: being-written
            file: b.puml
            status: draft
          - id: awaiting-approval
            file: c.puml
            status: in-review
          - id: on-the-way-out
            file: d.puml
            status: deprecated
          - id: kept-for-the-record
            file: e.puml
            status: archived
          - id: unstated
            file: f.puml
        """
    )

    @Test
    fun `every state is converted by default`() {
        // A state says what a diagram is, not whether it exists. Filtering on maturity is the
        // consumer's job, done against adms:status in the graph.
        assertEquals(
            listOf(
                "current", "being-written", "awaiting-approval",
                "on-the-way-out", "kept-for-the-record", "unstated",
            ),
            DiagramsIndex.parse(allStates()).map { it.viewId },
        )
    }

    @Test
    fun `--exclude-states withholds the states it names and nothing else`() {
        val selection = LifecycleState.selection(listOf("draft", "in-review"))
        assertEquals(
            listOf("current", "on-the-way-out", "kept-for-the-record", "unstated"),
            DiagramsIndex.parse(allStates(), selection).map { it.viewId },
        )
    }

    @Test
    fun `--exclude-states accepts one comma-separated value as well as repeats`() {
        assertEquals(
            LifecycleState.selection(listOf("draft", "in-review")),
            LifecycleState.selection(listOf("draft,in-review")),
        )
    }

    @Test
    fun `--exclude-states normalises case and separators like status does`() {
        assertEquals(
            setOf(LifecycleState.PUBLISH, LifecycleState.DEPRECATED, LifecycleState.ARCHIVED),
            LifecycleState.selection(listOf("Draft", "IN_REVIEW")),
        )
    }

    @Test
    fun `an unknown --exclude-states value fails the run`() {
        val error = assertFailsWith<IllegalArgumentException> {
            LifecycleState.selection(listOf("publsih"))
        }
        assertTrue(error.message!!.contains("--exclude-states"), error.message)
        assertTrue(error.message!!.contains("publsih"), error.message)
    }

    @Test
    fun `excluding every state is refused rather than writing an empty graph`() {
        val error = assertFailsWith<IllegalArgumentException> {
            LifecycleState.selection(LifecycleState.entries.map { it.id })
        }
        assertTrue(error.message!!.contains("every state"), error.message)
    }

    @Test
    fun `--include-states is accepted, ignored, and explained`() {
        // It only ever added to the processed set, and that set is now everything, so honouring it
        // means doing nothing. Reinterpreting it as "only these" would narrow existing pipelines.
        @Suppress("DEPRECATION")
        val notice = LifecycleState.redundantSelectionNotice(listOf("draft"), includeDrafts = false)
        assertNotNull(notice)
        assertTrue(notice.contains("--include-states"), notice)
        assertTrue(notice.contains("--exclude-states"), notice)
        assertEquals(
            listOf(
                "current", "being-written", "awaiting-approval",
                "on-the-way-out", "kept-for-the-record", "unstated",
            ),
            DiagramsIndex.parse(allStates(), LifecycleState.selection(emptyList()))
                .map { it.viewId },
        )
    }

    @Test
    fun `no notice when neither deprecated selection flag was passed`() {
        @Suppress("DEPRECATION")
        val notice = LifecycleState.redundantSelectionNotice(emptyList(), includeDrafts = false)
        assertNull(notice)
    }

    @Test
    fun `published records whether an IRI was ever public, independent of selection`() {
        // The distinction selection used to carry: it survives as its own property because the
        // lock file needs it to judge a transition and to warn about a link breaking.
        assertEquals(
            setOf(LifecycleState.PUBLISH, LifecycleState.DEPRECATED, LifecycleState.ARCHIVED),
            LifecycleState.PUBLISHED,
        )
        assertEquals(LifecycleState.entries.toSet(), LifecycleState.DEFAULT_SELECTION)
    }

    @Test
    fun `an undeclared status stays undeclared, so nothing is emitted about it`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: stated
                file: a.puml
                status: publish
              - id: unstated
                file: b.puml
            """
        )
        val entries = DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
            .associateBy { it.viewId }
        assertEquals(LifecycleState.PUBLISH, entries.getValue("stated").state)
        assertNull(entries.getValue("unstated").state)
        // Both are still selected: the default is to publish.
        assertEquals(LifecycleState.PUBLISH, entries.getValue("unstated").effectiveState)
    }

    @Test
    fun `a model-level status is the default for its views`() {
        val file = index(
            """
            model:
              id: order-domain
              status: archived
            views:
              - id: inherits
                file: a.puml
              - id: overrides
                file: b.puml
                status: publish
            """
        )
        val entries = DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
            .associateBy { it.viewId }
        assertEquals(LifecycleState.ARCHIVED, entries.getValue("inherits").state)
        assertEquals(LifecycleState.PUBLISH, entries.getValue("overrides").state)
    }

    @ParameterizedTest
    @CsvSource(
        "draft, DRAFT",
        "Draft, DRAFT",
        "'  draft  ', DRAFT",
        "in-review, IN_REVIEW",
        "in_review, IN_REVIEW",
        "'in review', IN_REVIEW",
        "IN-REVIEW, IN_REVIEW",
        "publish, PUBLISH",
        "published, PUBLISH",
        "deprecated, DEPRECATED",
        "obsolete, DEPRECATED",
        "archived, ARCHIVED",
    )
    fun `accepted status spellings`(raw: String, expected: LifecycleState) {
        assertEquals(expected, LifecycleState.parseOrNull(raw))
    }

    @ParameterizedTest
    @ValueSource(strings = ["publsih", "final", "wip", "live", "banana", "drafts"])
    fun `an unknown status fails the run instead of publishing`(raw: String) {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: order-flow
                file: a.puml
                status: "$raw"
            """
        )
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
        }
        assertTrue(error.message!!.contains("Unknown status '$raw'"), error.message)
        assertTrue(error.message!!.contains("a.puml"), error.message)
    }

    @Test
    fun `an unknown status is refused even on an entry that would be filtered out`() {
        // The point of validating first: a typo in a state nobody publishes yet still has to
        // surface on the run that introduced it.
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: order-flow
                file: a.puml
                status: draft
              - id: broken
                file: b.puml
                status: nonsense
            """
        )
        assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
        }
    }

    @Test
    fun `every state maps to a dereferenceable ADMS concept`() {
        LifecycleState.entries.forEach { state ->
            assertTrue(
                state.admsStatus.startsWith(LifecycleState.ADMS_STATUS_BASE),
                "${state.id} -> ${state.admsStatus}",
            )
        }
        assertEquals(
            "http://purl.org/adms/status/Completed",
            LifecycleState.PUBLISH.admsStatus,
        )
        assertEquals(
            "http://purl.org/adms/status/Deprecated",
            LifecycleState.DEPRECATED.admsStatus,
        )
        assertEquals(
            "http://purl.org/adms/status/Withdrawn",
            LifecycleState.ARCHIVED.admsStatus,
        )
        assertEquals(
            "http://purl.org/adms/status/UnderDevelopment",
            LifecycleState.IN_REVIEW.admsStatus,
        )
    }

    // ── Succession ───────────────────────────────────────────────────────────

    private fun succession(status: String = "deprecated", supersededBy: String = "v2"): File = index(
        """
        model:
          id: order-domain
        views:
          - id: v1
            file: a.puml
            status: $status
            supersededBy: $supersededBy
          - id: v2
            file: b.puml
            status: publish
        """
    )

    @Test
    fun `a retired view may name its successor`() {
        val entries = DiagramsIndex.parse(succession(), LifecycleState.DEFAULT_SELECTION)
            .associateBy { it.viewId }
        assertEquals("v2", entries.getValue("v1").supersededBy)
        assertNull(entries.getValue("v2").supersededBy)
    }

    @ParameterizedTest
    @ValueSource(strings = ["publish", "draft", "in-review"])
    fun `only a retired view may name a successor`(status: String) {
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(succession(status = status), LifecycleState.DEFAULT_SELECTION)
        }
        assertTrue(error.message!!.contains("supersededBy on a current entry"), error.message)
        assertTrue(error.message!!.contains("'deprecated' or 'archived'"), error.message)
    }

    @Test
    fun `a successor that is not in the index is refused`() {
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(succession(supersededBy = "nowhere"), LifecycleState.DEFAULT_SELECTION)
        }
        assertTrue(error.message!!.contains("Unresolved supersededBy"), error.message)
        assertTrue(error.message!!.contains("'nowhere'"), error.message)
    }

    @Test
    fun `an entry cannot replace itself`() {
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(succession(supersededBy = "v1"), LifecycleState.DEFAULT_SELECTION)
        }
        assertTrue(error.message!!.contains("Self-referential supersededBy"), error.message)
        assertTrue(error.message!!.contains("formerIds"), error.message)
    }

    @Test
    fun `a successor nobody publishes is refused`() {
        // dct:isReplacedBy would point at an IRI a default build mints nothing for.
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: v1
                file: a.puml
                status: deprecated
                supersededBy: v2
              - id: v2
                file: b.puml
                status: draft
            """
        )
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
        }
        assertTrue(error.message!!.contains("points at an unpublished entry"), error.message)
    }

    @Test
    fun `a chain of successors is allowed`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: v1
                file: a.puml
                status: archived
                supersededBy: v2
              - id: v2
                file: b.puml
                status: deprecated
                supersededBy: v3
              - id: v3
                file: c.puml
                status: publish
            """
        )
        val entries = DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
        assertEquals(3, entries.size)
    }

    @Test
    fun `a cycle of successors is refused`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: v1
                file: a.puml
                status: deprecated
                supersededBy: v2
              - id: v2
                file: b.puml
                status: deprecated
                supersededBy: v1
            """
        )
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
        }
        assertTrue(error.message!!.contains("Circular supersededBy"), error.message)
    }

    @Test
    fun `a successor is looked up at the level the entry sits on`() {
        // Flat schema: the entry id is the model id, so the successor names another model.
        val file = index(
            """
            diagrams:
              - id: order-flow-v1
                file: a.puml
                status: deprecated
                supersededBy: order-flow-v2
              - id: order-flow-v2
                file: b.puml
                status: publish
            """
        )
        val entries = DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
            .associateBy { it.modelId }
        assertEquals("order-flow-v2", entries.getValue("order-flow-v1").supersededBy)
        assertNull(entries.getValue("order-flow-v1").viewId)
    }

    @Test
    fun `a successor in another model is refused, since the lookup is per model`() {
        val file = index(
            """
            models:
              - id: order-domain
                views:
                  - id: v1
                    file: a.puml
                    status: deprecated
                    supersededBy: v2
              - id: payments
                views:
                  - id: v2
                    file: b.puml
                    status: publish
            """
        )
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file, LifecycleState.DEFAULT_SELECTION)
        }
        assertTrue(error.message!!.contains("Unresolved supersededBy"), error.message)
    }

    @ParameterizedTest
    @ValueSource(strings = ["Not A Slug", "../escape", "v2#x"])
    fun `a malformed successor id is refused`(bad: String) {
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(
                succession(supersededBy = "\"$bad\""),
                LifecycleState.DEFAULT_SELECTION,
            )
        }
        assertTrue(error.message!!.contains("Invalid supersededBy"), error.message)
    }

    // ── The state machine ────────────────────────────────────────────────────

    @Test
    fun `draft and in-review differ in whose turn it is, not in what is published`() {
        // Neither has been released, and both are converted, so the distinction cannot live in
        // selection or in adms:status. It lives in the lifecycle: whose turn it is.
        assertTrue(!LifecycleState.DRAFT.published && !LifecycleState.IN_REVIEW.published)
        assertEquals(LifecycleState.DRAFT.admsStatus, LifecycleState.IN_REVIEW.admsStatus)
        // A draft is the author's to submit; only review leads to publication.
        assertEquals(setOf(LifecycleState.IN_REVIEW), LifecycleState.DRAFT.transitionsTo)
        assertTrue(LifecycleState.PUBLISH in LifecycleState.IN_REVIEW.transitionsTo)
        assertTrue(LifecycleState.PUBLISH !in LifecycleState.DRAFT.transitionsTo)
    }

    @Test
    fun `re-validation is the only way back from published without retiring`() {
        val fromPublish = LifecycleState.PUBLISH.transitionsTo
        assertTrue(LifecycleState.IN_REVIEW in fromPublish)
        assertTrue(LifecycleState.DRAFT !in fromPublish)
        assertEquals(
            setOf(LifecycleState.IN_REVIEW, LifecycleState.DEPRECATED, LifecycleState.ARCHIVED),
            fromPublish,
        )
    }

    @Test
    fun `no published state can fall back to work in progress`() {
        LifecycleState.PUBLISHED.forEach { published ->
            assertTrue(
                LifecycleState.DRAFT !in published.transitionsTo,
                "'${published.id}' must not be able to become a draft again",
            )
        }
    }

    @Test
    fun `only the retired states may name a successor`() {
        assertEquals(
            setOf(LifecycleState.DEPRECATED, LifecycleState.ARCHIVED),
            LifecycleState.entries.filter { it.retired }.toSet(),
        )
    }

    // ── State filtering ──────────────────────────────────────────────────────

    @Test
    fun `drafts are converted unless excluded, and validated either way`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: published
                file: a.puml
                status: publish
              - id: draft-one
                file: b.puml
                status: draft
            """
        )
        assertEquals(
            listOf("published", "draft-one"),
            DiagramsIndex.parse(file).map { it.viewId },
        )
        assertEquals(
            listOf("published"),
            DiagramsIndex.parse(file, LifecycleState.selection(listOf("draft"))).map { it.viewId },
        )
    }

    @Test
    fun `a draft with a broken id fails before it is ever published`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: "Not A Slug"
                file: b.puml
                status: draft
            """
        )
        assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
    }

    // ── Id validation ────────────────────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(strings = ["order-flow", "order_flow", "order.flow.v2", "a", "0rder", "a-b_c.d"])
    fun `accepted id shapes`(id: String) {
        assertTrue(DiagramsIndex.ID_PATTERN.matches(id), "'$id' should be a valid id")
    }

    @ParameterizedTest
    @ValueSource(strings = ["Order", "order flow", "order#v2", "order?x", "a/b", "../x", "-lead", "_lead", "", "100%"])
    fun `rejected id shapes`(id: String) {
        assertTrue(!DiagramsIndex.ID_PATTERN.matches(id), "'$id' should be rejected")
    }

    @ParameterizedTest
    @CsvSource(
        "'My Model', order-flow, model id 'My Model'",
        "order-domain, 'Order Flow', view id 'Order Flow'",
    )
    fun `an invalid id is reported with the level it belongs to`(
        modelId: String,
        viewId: String,
        expected: String,
    ) {
        val file = index(
            """
            model:
              id: "$modelId"
            views:
              - id: "$viewId"
                file: a.puml
            """
        )
        val error = assertFailsWith<IllegalArgumentException> {
            DiagramsIndex.parse(file)
        }
        assertTrue(error.message!!.contains(expected), error.message)
    }

    @Test
    fun `a view id may repeat across models but not within one`() {
        val shared = index(
            """
            models:
              - id: order-domain
                views:
                  - id: overview
                    file: a.puml
              - id: payments
                views:
                  - id: overview
                    file: b.puml
            """
        )
        assertEquals(2, DiagramsIndex.parse(shared).size, "same view id in two models is fine")

        val clashing = index(
            """
            model:
              id: order-domain
            views:
              - id: overview
                file: a.puml
              - id: overview
                file: b.puml
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(clashing) }
        assertTrue(error.message!!.contains("Duplicate view id(s)"), error.message)
    }

    @Test
    fun `one file may not be claimed by two views, whatever the spelling`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: flow
                file: nested/a.puml
              - id: legacy-flow
                file: ./nested/./a.puml
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("Duplicate file(s)"), error.message)
    }

    @Test
    fun `the two schemas cannot be mixed in one file`() {
        val file = index(
            """
            models:
              - id: order-domain
                views:
                  - id: flow
                    file: a.puml
              - id: standalone
                file: b.puml
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("has no 'views:'"), error.message)
        assertTrue(error.message!!.contains("cannot be mixed in"), error.message)
    }

    // ── Architecture state ───────────────────────────────────────────────────

    @Test
    fun `architectureState is read per level and not inherited`() {
        // Unlike status:, where a model-level value is only a default for its views. Here each
        // level describes itself: the ontology puts arch:architectureState on a Model as readily
        // as on a view, so a model saying 'baseline' is a claim about the model.
        val file = index(
            """
            model:
              id: order-domain
              architectureState: baseline
            views:
              - id: as-built
                file: a.puml
              - id: planned
                file: b.puml
                architectureState: target
            """
        )
        val entries = DiagramsIndex.parse(file).associateBy { it.viewId }

        assertNull(entries.getValue("as-built").architectureState, "not inherited from the model")
        assertEquals(ArchitectureState.TARGET, entries.getValue("planned").architectureState)
        entries.values.forEach {
            assertEquals(ArchitectureState.BASELINE, it.modelArchitectureState)
        }
    }

    @Test
    fun `an entry that says nothing about architecture state carries none`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: plain
                file: a.puml
            """
        )
        val entry = DiagramsIndex.parse(file).single()
        assertNull(entry.architectureState)
        assertNull(entry.modelArchitectureState)
    }

    @Test
    fun `an unknown architectureState fails the whole run, naming the file`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: planned
                file: b.puml
                architectureState: Targt
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("Targt"), error.message)
        assertTrue(error.message!!.contains("b.puml"), error.message)
    }

    @Test
    fun `an unknown architectureState on the model names the model`() {
        val file = index(
            """
            model:
              id: order-domain
              architectureState: nonsense
            views:
              - id: one
                file: a.puml
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("model 'order-domain'"), error.message)
    }

    @Test
    fun `the flat schema reads architectureState as the model's`() {
        // One file is one model there, and no view is named for the index to describe.
        val file = index(
            """
            diagrams:
              - id: order-flow
                file: a.puml
                architectureState: to-be
            """
        )
        val entry = DiagramsIndex.parse(file).single()
        assertNull(entry.architectureState)
        assertEquals(ArchitectureState.TARGET, entry.modelArchitectureState)
    }

    // ── Statements about the view and the model ──────────────────────────────

    @Test
    fun `links and data on a view entry are about the view, not about an element`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: target-payments
                file: a.puml
                links:
                  arch:architectureState: arch:Target
                data:
                  x:reviewedBy: Jane Doe
            """
        )
        val entry = DiagramsIndex.parse(file).single()

        assertTrue(entry.assertions.isEmpty(), "nothing here names an element")
        assertEquals(2, entry.viewAssertions.size)

        val link = entry.viewAssertions.single { !it.objectIsLiteral }
        assertEquals("target-payments", link.subject, "the subject is the view's own id")
        assertEquals("arch:architectureState", link.predicate)
        assertEquals("arch:Target", link.target)

        val data = entry.viewAssertions.single { it.objectIsLiteral }
        assertEquals("Jane Doe", data.target)
    }

    @Test
    fun `links on the model entry stay at model level rather than landing on its views`() {
        // The same separation formerIds has: merging the two levels would attach a model-wide
        // claim to every view under it.
        val file = index(
            """
            model:
              id: order-domain
              links:
                arch:architectureState: arch:Baseline
            views:
              - id: one
                file: a.puml
              - id: two
                file: b.puml
            """
        )
        val entries = DiagramsIndex.parse(file)

        assertEquals(2, entries.size)
        entries.forEach { e ->
            assertTrue(e.viewAssertions.isEmpty(), "the model said this, not the view")
            assertEquals("order-domain", e.modelAssertions.single().subject)
            assertEquals("arch:Baseline", e.modelAssertions.single().target)
        }
    }

    @Test
    fun `a view-level link may declare a direction, for a predicate that points at the view`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: opt-b
                file: a.puml
                links:
                  arch:inView: { target: kg:ReadReplicas, direction: Backward }
            """
        )
        val link = DiagramsIndex.parse(file).single().viewAssertions.single()

        assertEquals("kg:ReadReplicas", link.target)
        assertEquals(archi.linked.converter.core.extension.LinkDirection.BACKWARD, link.direction)
    }

    @Test
    fun `one view-level predicate may name several targets`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: opt-b
                file: a.puml
                links:
                  arch:inView: [kg:OptionA, kg:OptionB]
            """
        )
        val targets = DiagramsIndex.parse(file).single().viewAssertions.map { it.target }
        assertEquals(listOf("kg:OptionA", "kg:OptionB"), targets)
    }

    @Test
    fun `the flat schema reads links on the entry as being about the model`() {
        // One file is one model there and no view is named, so there is no view to describe.
        val file = index(
            """
            prefixes:
              arch: https://meta.linked.archi/core#
            diagrams:
              - id: order-flow
                file: a.puml
                links:
                  arch:architectureState: arch:Baseline
            """
        )
        val entry = DiagramsIndex.parse(file).single()

        assertTrue(entry.viewAssertions.isEmpty())
        assertEquals("order-flow", entry.modelAssertions.single().subject)
        assertEquals(
            "https://meta.linked.archi/core#", entry.prefixes["arch"],
            "index-level prefixes must reach the flat schema, or its CURIEs cannot resolve",
        )
    }

    @Test
    fun `a colon inside a key needs no quoting, so an entity ref works as written`() {
        // YAML ends a key at a colon followed by whitespace, not at any colon. Worth pinning:
        // every CURIE and every Backstage entity ref in this file contains one.
        val file = index(
            """
            diagrams:
              - id: catalog
                file: catalog.yaml
                elements:
                  component:default/order-service:
                    links:
                      am:realizes: kg:CAP-Orders
            """
        )
        val assertion = DiagramsIndex.parse(file).single().assertions.single()

        assertEquals("component:default/order-service", assertion.subject)
        assertEquals("am:realizes", assertion.predicate)
        assertEquals("kg:CAP-Orders", assertion.target)
    }

    @Test
    fun `a mapping value with no target is refused rather than silently dropped`() {
        // How an author reaches this: YAML reads anything starting with '{' as a mapping, so an
        // unquoted literal like {n/a} arrives here as a map. Skipping it would drop the statement
        // and say nothing, which in a graph is the hardest kind of mistake to notice.
        val file = index(
            """
            diagrams:
              - id: catalog
                file: catalog.yaml
                elements:
                  order-service:
                    data:
                      x:note: { n/a }
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }

        assertTrue(error.message!!.contains("no 'target:'"), error.message)
        assertTrue(error.message!!.contains("x:note"), error.message)
        assertTrue(
            error.message!!.contains("quote the value"),
            "the message must name the fix, was ${error.message}",
        )
    }

    @Test
    fun `the target and direction mapping form still works`() {
        val file = index(
            """
            diagrams:
              - id: catalog
                file: catalog.yaml
                elements:
                  order-service:
                    links:
                      am:serves: { target: lx:APP-api, direction: Backward }
            """
        )
        val assertion = DiagramsIndex.parse(file).single().assertions.single()

        assertEquals("lx:APP-api", assertion.target)
        assertEquals(
            archi.linked.converter.core.extension.LinkDirection.BACKWARD,
            assertion.direction,
        )
    }

    @Test
    fun `an entry with no links or data carries no statements`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: plain
                file: a.puml
            """
        )
        val entry = DiagramsIndex.parse(file).single()
        assertTrue(entry.viewAssertions.isEmpty() && entry.modelAssertions.isEmpty())
    }

    // ── A block the parser cannot read is refused, not discarded ──────────────
    //
    // All four shapes below were tried downstream against a real catalog, with full predicate IRIs
    // to rule out prefix resolution. Every run emitted the file's other triples, wrote no warning,
    // and mentioned extension data nowhere — indistinguishable from an index that declared none.
    // `elements:` as a list of records is the natural guess, because a list of records is what most
    // YAML schemas use and nothing said this one is keyed by subject.

    @Test
    fun `elements written as a list is refused, and the message shows the keyed form`() {
        val file = index(
            """
            diagrams:
              - id: catalog
                file: catalog.yaml
                elements:
                  - id: order-service
                    data:
                      - predicate: https://example.org/vocab#repo
                        value: https://git.example.org/group/order
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("Malformed 'elements:'"), error.message)
        assertTrue(error.message!!.contains("a list of 1 item(s)"), error.message)
        assertTrue(error.message!!.contains("catalog"), "name the entry to edit: ${error.message}")
    }

    @Test
    fun `data written as a list of records is refused on a view`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: flow
                file: a.puml
                data:
                  - subject: flow
                    predicate: https://example.org/vocab#reviewedBy
                    value: Lead Architect
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("Malformed 'data:'"), error.message)
        assertTrue(error.message!!.contains("'flow'"), error.message)
    }

    @Test
    fun `links written as a list of records is refused on a model`() {
        val file = index(
            """
            model:
              id: order-domain
              links:
                - subject: order-domain
                  predicate: https://example.org/vocab#owns
                  target: kg:CAP-1
            views:
              - id: flow
                file: a.puml
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("Malformed 'links:'"), error.message)
        assertTrue(error.message!!.contains("'order-domain'"), error.message)
    }

    @Test
    fun `an element entry whose body is not links or data is refused`() {
        val file = index(
            """
            diagrams:
              - id: catalog
                file: catalog.yaml
                elements:
                  order-service: https://git.example.org/group/order
            """
        )
        val error = assertFailsWith<IllegalArgumentException> { DiagramsIndex.parse(file) }
        assertTrue(error.message!!.contains("order-service"), error.message)
        assertTrue(error.message!!.contains("a single value"), error.message)
    }

    @Test
    fun `an absent block is still silent, so nothing has to declare one`() {
        // The refusal is about a block that is present and unreadable. Absence is not an error.
        val file = index(
            """
            diagrams:
              - id: catalog
                file: catalog.yaml
            """
        )
        val entry = DiagramsIndex.parse(file).single()
        assertTrue(entry.assertions.isEmpty() && entry.modelAssertions.isEmpty())
    }

    // ── Lookup ───────────────────────────────────────────────────────────────

    @Test
    fun `an input resolves by relative path, then by unambiguous bare name`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: nested
                file: processes/a.puml
              - id: flat
                file: b.puml
            """
        )
        val selection = DiagramsIndex.select(file, dir)

        assertEquals("nested", selection.metadataFor(File(dir, "processes/a.puml"))?.viewId)
        assertEquals("flat", selection.metadataFor(File(dir, "b.puml"))?.viewId)
        // Outside the root: the relative path misses, so the bare name is tried.
        assertEquals("flat", selection.metadataFor(File("/elsewhere/b.puml"))?.viewId)
        assertNull(selection.metadataFor(File(dir, "unlisted.puml")))
    }

    @Test
    fun `an ambiguous bare name resolves to neither entry`() {
        val file = index(
            """
            model:
              id: order-domain
            views:
              - id: in-processes
                file: processes/a.puml
              - id: in-events
                file: events/a.puml
            """
        )
        val selection = DiagramsIndex.select(file, dir)

        assertEquals("in-processes", selection.metadataFor(File(dir, "processes/a.puml"))?.viewId)
        assertNull(
            selection.metadataFor(File("/elsewhere/a.puml")),
            "a bare name shared by two entries must not be guessed",
        )
    }

    @Test
    fun `no index selects every input and supplies no metadata`() {
        val selection = DiagramsIndex.select(null, dir)

        assertTrue(!selection.isIndexed)
        assertTrue(selection.includes(File(dir, "anything.puml")))
        assertNull(selection.metadataFor(File(dir, "anything.puml")))
    }
}
