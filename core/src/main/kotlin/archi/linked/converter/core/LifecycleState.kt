package archi.linked.converter.core

/**
 * The publication state a diagram-index entry declares under `status:`.
 *
 * Every state is converted by default. What a state changes is **what the graph says about the
 * diagram** ([admsStatus]), not whether the diagram is there at all: a state is descriptive, and a
 * consumer that wants only current diagrams filters on `adms:status` in the triplestore rather
 * than relying on the converter to have withheld them. Leaving a diagram out is a publishing
 * decision, so it is asked for explicitly with `--exclude-states`.
 *
 * [published] is a separate question from selection, and the two must not be conflated. It records
 * whether an IRI for a diagram in this state has ever been public, which is what makes a
 * transition judgeable: a diagram that is already addressed from documentation and downstream
 * graphs cannot go back to being unfinished, and taking one out of a build breaks links in a way
 * that taking out a never-published draft does not. Selection can be overridden per run;
 * [published] is a fact about the state itself and is fixed.
 *
 * An unknown value is refused rather than ignored. Before this type existed `status:` was a free
 * string and only the exact token `draft` had any effect, so `status: Draft`, `status: archived`
 * and `status: publsih` all published silently.
 *
 * @see <a href="https://www.w3.org/TR/vocab-adms/#status">ADMS — adms:status</a>
 */
enum class LifecycleState(
    /** The token as written under `status:`. */
    val id: String,
    /**
     * Whether an IRI for a diagram in this state has ever been public.
     *
     * Not a selection rule — every state is converted by default. This is the fact that makes a
     * transition judgeable and a withheld entry worth warning about; see the class comment.
     */
    val published: Boolean,
    /** Local name of this state's concept in the ADMS status vocabulary. */
    private val admsStatusLocalName: String,
) {

    /**
     * Work in progress. The author is still deciding what the diagram says.
     *
     * Converted like any other state, and marked `UnderDevelopment` so a consumer can tell. A
     * pipeline that must not publish unfinished work asks for that with `--exclude-states draft`.
     * A published diagram cannot return here: it is already public, which is the opposite of
     * unfinished. Send it to [IN_REVIEW] instead.
     */
    DRAFT("draft", published = false, admsStatusLocalName = "UnderDevelopment"),

    /**
     * Submitted and waiting for validation. Someone else has to look at it.
     *
     * The difference from [DRAFT] is whose turn it is, and that is why the two are separate states
     * rather than one. It is also the only state reachable from [PUBLISH] without retiring the
     * diagram, so it doubles as re-validation of something already live.
     */
    IN_REVIEW("in-review", published = false, admsStatusLocalName = "UnderDevelopment"),

    /** Current and published. Assumed when `status:` is omitted. */
    PUBLISH("publish", published = true, admsStatusLocalName = "Completed"),

    /** Published and still resolvable, but no longer the one to build on. */
    DEPRECATED("deprecated", published = true, admsStatusLocalName = "Deprecated"),

    /** Published and kept for the record only, superseded by whatever replaced it. */
    ARCHIVED("archived", published = true, admsStatusLocalName = "Withdrawn"),

    ;

    /**
     * Whether a diagram in this state is on its way out, and may therefore name a successor.
     *
     * `supersededBy:` is only meaningful here. "Current, and also replaced" is not a state a
     * consumer can act on.
     */
    val retired: Boolean get() = this == DEPRECATED || this == ARCHIVED

    /**
     * The states a diagram may move to from here.
     *
     * Declared lazily because the values reference each other, and an enum entry cannot see its
     * siblings while they are still being constructed.
     *
     * The shape of the table is one rule applied consistently: a diagram that has been published
     * never becomes work in progress again. It can be re-validated ([IN_REVIEW]), retired
     * ([DEPRECATED], [ARCHIVED]) or reinstated, but not un-published back to [DRAFT], because its
     * IRIs are already public and "unfinished" is not something a public resource can be. The one
     * other refusal is [DRAFT] straight to [PUBLISH], which would skip the validation that
     * [IN_REVIEW] exists to require.
     */
    val transitionsTo: Set<LifecycleState> by lazy {
        when (this) {
            DRAFT -> setOf(IN_REVIEW)
            IN_REVIEW -> setOf(DRAFT, PUBLISH)
            PUBLISH -> setOf(IN_REVIEW, DEPRECATED, ARCHIVED)
            DEPRECATED -> setOf(PUBLISH, ARCHIVED)
            ARCHIVED -> setOf(PUBLISH, DEPRECATED)
        }
    }

    /** Whether a diagram may move from this state to [next]. Staying put is always allowed. */
    fun canMoveTo(next: LifecycleState): Boolean = next == this || next in transitionsTo

    /**
     * This state as a concept IRI from the ADMS status vocabulary, the value of `adms:status`.
     *
     * ADMS offers four concepts and this enum has five states, so [DRAFT] and [IN_REVIEW] both
     * map to `UnderDevelopment`. The collapse loses the distinction between "nobody has looked at
     * this yet" and "someone is looking at it now" for a consumer reading only the graph, which is
     * accepted: whose turn it is drives the workflow and the transition rules, not what a
     * downstream reader needs from a maturity indicator. The three states of a settled diagram map
     * one-to-one.
     */
    val admsStatus: String get() = ADMS_STATUS_BASE + admsStatusLocalName

    companion object {

        /** The `adms:` namespace, for prefix registration. */
        const val ADMS_NAMESPACE = "http://www.w3.org/ns/adms#"

        /** `adms:status` — an indication of maturity, range `skos:Concept`. */
        const val ADMS_STATUS = ADMS_NAMESPACE + "status"

        /** Namespace of the ADMS status concept scheme. */
        const val ADMS_STATUS_BASE = "http://purl.org/adms/status/"

        /** The state assumed for an entry that declares no `status:`. */
        val DEFAULT: LifecycleState = PUBLISH

        /**
         * The states processed when the caller asks for nothing in particular: all of them.
         *
         * A run converts what the index lists. Withholding an entry is an explicit request
         * (`--exclude-states`), not something a state does on its own.
         */
        val DEFAULT_SELECTION: Set<LifecycleState> = entries.toSet()

        /** The states whose IRIs have been public, for a caller deciding about link breakage. */
        val PUBLISHED: Set<LifecycleState> = entries.filter { it.published }.toSet()

        /**
         * Accepted tokens, including spelling variants.
         *
         * The two aliases are the ones an author is most likely to reach for unprompted, and both
         * would have published silently under the old free-string handling. Recognising them
         * beats failing a run over a synonym.
         */
        private val byToken: Map<String, LifecycleState> = buildMap {
            LifecycleState.entries.forEach { put(it.id, it) }
            put("published", PUBLISH)
            put("obsolete", DEPRECATED)
        }

        /** The canonical tokens, for error messages and `--help`. */
        val accepted: String get() = entries.joinToString(", ") { it.id }

        /**
         * Collapses spelling differences that carry no meaning: surrounding space, case, and
         * `_` or a space where the canonical token has `-`.
         *
         * Case matters most. `status: Draft` used to publish a draft, because the filter compared
         * against the lowercase literal.
         */
        private fun normalise(raw: String): String =
            raw.trim().lowercase().replace(Regex("[\\s_]+"), "-")

        /** [raw] as a state, or null when it is not a state at all. */
        fun parseOrNull(raw: String): LifecycleState? = byToken[normalise(raw)]

        /**
         * [raw] as a state, failing with [describeSource] named in the message.
         *
         * @param describeSource what carried the value, e.g. `"'flow.puml' in /repo/index.yaml"`.
         *   Called only on failure, since the caller usually has to build the string.
         */
        fun parse(raw: String, describeSource: () -> String): LifecycleState =
            parseOrNull(raw) ?: throw IllegalArgumentException(
                "Unknown status '$raw' for ${describeSource()}. Accepted: $accepted. " +
                    "A status decides whether the entry is published and what the graph says " +
                    "about it, so an unrecognised one is refused rather than treated as " +
                    "publishable."
            )

        /**
         * The states to process: everything, less whatever `--exclude-states` names.
         *
         * Exclusion rather than inclusion because the two fail in opposite directions. An
         * inclusion list omits by default, so forgetting to name a state silently drops diagrams
         * and the missing IRIs only surface as dead links downstream. An exclusion list publishes
         * by default, so forgetting to name one publishes something early — visible, and undone by
         * a rerun.
         *
         * Excluding every state is refused. It converts nothing and writes an empty graph, which
         * looks like a successful build and is never what anyone wanted.
         *
         * @param excludeStates raw `--exclude-states` values, comma-separated or repeated
         * @throws IllegalArgumentException when a value is not a state, or when all five are named
         */
        fun selection(excludeStates: List<String>): Set<LifecycleState> {
            val excluded = tokens(excludeStates).map { parse(it) { "--exclude-states" } }.toSet()
            val selected = DEFAULT_SELECTION - excluded
            require(selected.isNotEmpty()) {
                "--exclude-states names every state ($accepted), so the run would convert nothing " +
                    "and write an empty graph. Leave at least one state in."
            }
            return selected
        }

        /**
         * Why `--include-states` / `--include-drafts` no longer do anything, or null when neither
         * was passed.
         *
         * Both are honoured by being unnecessary: they only ever *added* to the processed set, and
         * that set is now everything, so any state they could have named is already in. That makes
         * them safe to ignore rather than reinterpret — silently turning an "also include this"
         * into "only include this" would narrow an existing pipeline's output without asking.
         */
        fun redundantSelectionNotice(
            includeStates: List<String>,
            includeDrafts: Boolean,
        ): String? {
            val included = tokens(includeStates)
            // Deduplicated: `--include-states draft --include-drafts` names one state twice, and
            // saying "draft, draft" reads like a bug in the tool rather than a redundant flag.
            val named = (included + if (includeDrafts) listOf(DRAFT.id) else emptyList()).distinct()
            if (named.isEmpty()) return null
            val flags = buildList {
                if (included.isNotEmpty()) add("--include-states")
                if (includeDrafts) add("--include-drafts")
            }
            val subject = flags.joinToString(" and ")
            val verb = if (flags.size > 1) "no longer change" else "no longer changes"
            val noun = if (flags.size > 1) "The flags are" else "The flag is"
            return "$subject $verb anything: every state is converted by default, so " +
                "${named.joinToString(", ")} would have been included regardless. $noun " +
                "deprecated and ignored. To leave states out, use --exclude-states."
        }

        /** Splits repeated and comma-separated option values into non-empty tokens. */
        private fun tokens(raw: List<String>): List<String> =
            raw.flatMap { it.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }
    }
}
