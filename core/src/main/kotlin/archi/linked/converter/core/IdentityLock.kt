package archi.linked.converter.core

import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * Record of the identities a converter has published, used to detect a change to one.
 *
 * A model ID is the IRI namespace of everything in the model, and a view ID names an `arch:View`
 * and its rendered SVG. Changing either relocates addresses that consumers already hold. An index
 * states the identity a model has now and carries no record of what it had before, so detecting a
 * change requires state: this file is that state.
 *
 * It is generated, committed, and reviewed like a dependency lock file. See
 * [ADR 0003](../../../../../../../docs/architecture/decisions/0003-identity-change.md).
 *
 * The same record answers a second question, for the same reason. A lifecycle state is a move from
 * the state before it, and an index states only where a diagram is now. Recording the published
 * state is what makes `draft` and `in-review` more than labels: the run can tell approval from a
 * skipped review, and re-validation of something live from a first review of something new. See
 * [ADR 0004](../../../../../../../docs/architecture/decisions/0004-lifecycle-states.md).
 *
 * ```yaml
 * # identity-lock.yaml
 * identities:
 *   order-fulfillment.bpmn:
 *     model: order-domain
 *     view: order-fulfillment
 *     status: publish
 * ```
 */
class IdentityLock private constructor(
    private val file: File,
    private val recorded: Map<String, Entry>,
) {

    data class Entry(val modelId: String, val viewId: String?, val state: LifecycleState? = null)

    private val current = mutableMapOf<String, Entry>()

    /** True when no lock file existed, i.e. this run establishes the record. */
    val isNew: Boolean = recorded.isEmpty()

    /**
     * Checks the identity resolved for [sourceKey] against the record, and stages it for writing.
     *
     * This detects a change; it does not describe one. What the graph and the rendered output
     * publish about a superseded ID comes from `formerIds:`, which stands in the index for as long
     * as the alias is meant to resolve. Deriving it from the record instead would publish the alias
     * only in the run that performed the rename, because that run also rewrites the record.
     *
     * @param sourceKey the source file's path as the index names it
     * @param formerModelIds model IDs the entry declares as superseded
     * @param formerViewIds view IDs the entry declares as superseded
     * @param state the lifecycle state the entry declares now, checked against the recorded one
     * @param allowChange when true, a difference is accepted and the record updated
     * @param allowStateChange when true, an illegal state transition is accepted
     * @throws IllegalArgumentException when an identity differs from the record and the change was
     *   neither declared nor allowed, or when the state moved somewhere it cannot
     */
    fun reconcile(
        sourceKey: String,
        modelId: String,
        viewId: String?,
        formerModelIds: List<String> = emptyList(),
        formerViewIds: List<String> = emptyList(),
        state: LifecycleState? = null,
        allowChange: Boolean = false,
        allowStateChange: Boolean = false,
    ) {
        val previous = recorded[sourceKey]
        current[sourceKey] = Entry(modelId, viewId, state)
        if (previous == null) {
            // Nothing recorded, so nothing to move from. The first run establishes the record.
            return
        }
        reconcileState(sourceKey, previous.state, state, allowStateChange)
        if (allowChange) return

        val modelChanged = previous.modelId != modelId
        val viewChanged = previous.viewId != null && previous.viewId != viewId
        // Each level is checked against its own declarations: a former view id says nothing about
        // a renamed model, and vice versa.
        val undeclared = buildList {
            if (modelChanged && previous.modelId !in formerModelIds)
                add("model id was published as '${previous.modelId}', now '$modelId'")
            if (viewChanged && previous.viewId !in formerViewIds)
                add("view id was published as '${previous.viewId}', now '$viewId'")
        }
        require(undeclared.isEmpty()) {
            "Identity change for '$sourceKey': ${undeclared.joinToString("; ")}. Declare the " +
                "previous id under formerIds:, or pass --allow-identity-change."
        }
    }

    /**
     * Checks a state transition against the recorded one.
     *
     * Only a *recorded* previous state can be checked, so an index adopting states for the first
     * time passes freely and the run after it is the one that starts enforcing. That is the same
     * bootstrap the identity check has, and it means adopting this needs no migration.
     */
    private fun reconcileState(
        sourceKey: String,
        previous: LifecycleState?,
        next: LifecycleState?,
        allowStateChange: Boolean,
    ) {
        if (previous == null || next == null || allowStateChange) return
        require(previous.canMoveTo(next)) {
            "Illegal state change for '$sourceKey': '${previous.id}' cannot become " +
                "'${next.id}'. ${explain(previous, next)} Allowed from '${previous.id}': " +
                previous.transitionsTo.joinToString(", ") { it.id } +
                ". Move through one of those, or pass --allow-state-change."
        }
    }

    /** The reason a particular move is refused, so the message says more than "not allowed". */
    private fun explain(previous: LifecycleState, next: LifecycleState): String = when {
        next == LifecycleState.DRAFT && previous.published ->
            "'${previous.id}' has been published, and a published diagram cannot become work in " +
                "progress again — its IRIs are already public. Send it to 'in-review' instead."
        previous == LifecycleState.DRAFT && next == LifecycleState.PUBLISH ->
            "That would publish without the validation 'in-review' exists to require."
        else ->
            "The lifecycle does not connect those two states."
    }

    /**
     * Reconciles the entries this run withheld, and returns anything worth saying about them.
     *
     * Withheld entries have to be reconciled too, and that is easy to miss. The set is empty unless
     * `--exclude-states` asked for it, since every state is converted by default — but a build that
     * does exclude a state is exactly the build where a diagram can leave the output without anyone
     * editing it. Moving an entry to an excluded state is enough, and checking only what was
     * converted would skip precisely those moves.
     *
     * Three things happen per entry, all needing the same lookup:
     *
     * 1. **The transition is checked**, so an illegal move fails whether or not it was published.
     * 2. **The new state is recorded, and the recorded ids are kept.** Only the state moved; no new
     *    identity was published, so overwriting the ids would let a rename of a published IRI slip
     *    past the identity check on the run that eventually republishes it.
     * 3. **A warning is returned** when the entry had been published. Withholding it is legal and
     *    was asked for, so it is not an error — but it stops the IRIs resolving, which is a link
     *    breaking and should not happen quietly. Recording the new state is also what stops the
     *    warning repeating on every later run: it is said once, when the link actually breaks.
     *
     * An entry with no record is skipped entirely. Nothing was ever published for it and nothing
     * has been observed to move, so there is no transition to check and nothing to warn about.
     *
     * @return one warning per entry that was published and is now withheld
     * @throws IllegalArgumentException when a withheld entry's state moved somewhere it cannot
     */
    fun reconcileWithheld(
        withheld: Collection<ModelMetadata>,
        allowStateChange: Boolean = false,
    ): List<String> = withheld.mapNotNull { entry ->
        val key = DiagramsIndex.normalizePath(entry.fileName)
        val previous = recorded[key] ?: return@mapNotNull null
        val next = entry.effectiveState
        reconcileState(key, previous.state, next, allowStateChange)
        current[key] = previous.copy(state = next)

        val was = previous.state
        if (was == null || !was.published) return@mapNotNull null
        "'${entry.fileName}' was published as '${was.id}' and is now '${next.id}', which this run " +
            "excludes, so it is left out and its IRIs stop resolving. Drop '${next.id}' from " +
            "--exclude-states to keep publishing it while it is out of use."
    }

    /**
     * Writes the staged identities, merged over the previous record.
     *
     * A run converts whichever files it was given, which is often a subset of the index. Replacing
     * the record instead of merging it would drop the entries for every file this run did not
     * touch, and the next run would then see no recorded identity and detect no change.
     */
    fun write() {
        if (current.isEmpty()) return
        val merged = recorded + current
        val body = buildString {
            appendLine("# Identities published by the converters. Generated — commit this file.")
            appendLine("# A change to an id here is a change to published IRIs; see ADR 0003.")
            appendLine("identities:")
            merged.toSortedMap().forEach { (source, entry) ->
                appendLine("  $source:")
                appendLine("    model: ${entry.modelId}")
                entry.viewId?.let { appendLine("    view: $it") }
                entry.state?.let { appendLine("    status: ${it.id}") }
            }
        }
        file.parentFile?.mkdirs()
        file.writeText(body)
    }

    companion object {

        /** Default file name, written beside the diagram index. */
        const val FILE_NAME = "identity-lock.yaml"

        /**
         * Loads the lock beside [indexFile], or an empty record when there is none.
         *
         * @return null when no index is in use, since without one there is no set of declared
         *   identities to lock
         */
        fun beside(indexFile: File?): IdentityLock? {
            val index = indexFile ?: return null
            return at(File(index.parentFile ?: File("."), FILE_NAME))
        }

        fun at(file: File): IdentityLock = IdentityLock(file, read(file))

        @Suppress("UNCHECKED_CAST")
        private fun read(file: File): Map<String, Entry> {
            if (!file.isFile) return emptyMap()
            val root = Yaml().load<Map<String, Any>>(file.readText()) ?: return emptyMap()
            val identities = root["identities"] as? Map<String, Map<String, Any>> ?: return emptyMap()
            return identities.mapNotNull { (source, values) ->
                val model = values["model"]?.toString() ?: return@mapNotNull null
                // A status the current build does not recognise is read as no status rather than
                // failing: the record is generated, and refusing to start over a stale one would
                // leave no way to regenerate it.
                val state = values["status"]?.toString()?.let(LifecycleState::parseOrNull)
                source to Entry(model, values["view"]?.toString(), state)
            }.toMap()
        }
    }
}
