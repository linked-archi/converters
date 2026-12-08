package archi.linked.converter.core

/**
 * The temporal reality a view or model describes, from `architectureState:`.
 *
 * A repository holds the same architecture several times over: how it is today, how it is meant to
 * end up, and the stable plateaus in between. Without a way to say which, a graph merges them —
 * a target-state component and its baseline counterpart become one resource making contradictory
 * claims, and a query for "what runs today" returns things nobody has built yet.
 *
 * **Orthogonal to [LifecycleState].** The two are easy to confuse and answer different questions:
 *
 * | | Question | Subject |
 * |---|---|---|
 * | [LifecycleState] (`status:`) | has this diagram been released? | the diagram as a document |
 * | [ArchitectureState] (`architectureState:`) | which reality does it describe? | the architecture |
 *
 * A target-state diagram can be perfectly `publish`ed — finished, reviewed, and describing a future
 * that does not exist yet. Nothing about one implies anything about the other, which is why they are
 * separate fields rather than one vocabulary.
 *
 * Unlike a lifecycle state this one is **not defaulted**. An entry that says nothing gets no
 * `arch:architectureState`, because a repository that has never thought about baseline versus target
 * is not thereby asserting everything is baseline.
 *
 * @see <a href="https://meta.linked.archi/core#ArchitectureState">arch:ArchitectureState</a>
 */
enum class ArchitectureState(
    /** The token as written under `architectureState:`. */
    val id: String,
    /** Local name of this state's individual in the Linked.Archi core namespace. */
    private val coreLocalName: String,
) {

    /** How the architecture exists today: implemented, operational reality. */
    BASELINE("baseline", coreLocalName = "Baseline"),

    /** How it should exist once the planned changes are realised. */
    TARGET("target", coreLocalName = "Target"),

    /**
     * A stable plateau between baseline and target, existing for a defined period.
     *
     * There may be several on one migration path, which is why this is not "the" transition: each
     * one is its own view or model, distinguished by its id rather than by its state.
     */
    TRANSITIONAL("transitional", coreLocalName = "Transitional"),

    ;

    /** This state as an IRI in [nsCore], the object of `arch:architectureState`. */
    fun iri(nsCore: String): String = nsCore + coreLocalName

    companion object {

        /** Local name of the `arch:architectureState` property. */
        const val PROPERTY_LOCAL_NAME = "architectureState"

        /**
         * Accepted tokens, including the spelling variants the ontology itself records.
         *
         * Every alias here is a `skos:altLabel` on the corresponding individual in `core-onto.ttl`,
         * so the words an author is most likely to reach for are the words the vocabulary already
         * claims. Recognising them beats failing a run over a synonym the ontology endorses.
         */
        private val byToken: Map<String, ArchitectureState> = buildMap {
            ArchitectureState.entries.forEach { put(it.id, it) }
            put("as-is", BASELINE)
            put("current", BASELINE)
            put("current-state", BASELINE)
            put("to-be", TARGET)
            put("future", TARGET)
            put("future-state", TARGET)
            put("transition", TRANSITIONAL)
            put("intermediate", TRANSITIONAL)
            put("intermediate-state", TRANSITIONAL)
        }

        /** The canonical tokens, for error messages and `--help`. */
        val accepted: String get() = entries.joinToString(", ") { it.id }

        /**
         * Collapses spelling differences that carry no meaning: surrounding space, case, and `_` or
         * a space where the canonical token has `-`.
         *
         * The same normalisation `status:` gets, for the same reason: `As Is`, `as_is` and `as-is`
         * are one word an author typed three ways, and refusing two of them buys nothing.
         */
        private fun normalise(raw: String): String =
            raw.trim().lowercase().replace(Regex("[\\s_]+"), "-")

        /** [raw] as a state, or null when it is not a state at all. */
        fun parseOrNull(raw: String): ArchitectureState? = byToken[normalise(raw)]

        /**
         * [raw] as a state, failing with [describeSource] named in the message.
         *
         * Refused rather than passed through, which is the whole point of the field existing. The
         * same statement can be written as a generic link — `arch:architectureState arch:Targt` —
         * and there a typo emits a link to an IRI nothing defines and nothing complains, because a
         * generic predicate has no closed set of values to check against. This one does.
         *
         * @param describeSource what carried the value, e.g. `"'flow.puml' in /repo/index.yaml"`.
         *   Called only on failure, since the caller usually has to build the string.
         */
        fun parse(raw: String, describeSource: () -> String): ArchitectureState =
            parseOrNull(raw) ?: throw IllegalArgumentException(
                "Unknown architectureState '$raw' for ${describeSource()}. Accepted: $accepted. " +
                    "A state says which reality the diagram describes, so an unrecognised one is " +
                    "refused rather than published as a link to a term nothing defines. Note this " +
                    "is not the publication status: 'draft' and 'publish' belong under 'status:'."
            )

        /**
         * The one state two routes agree on, or null when neither declared one.
         *
         * Both routes may state this — the author in the source file, the pipeline in the index —
         * and a disagreement is refused rather than resolved by precedence. Baseline and target are
         * opposite claims about the same diagram, so quietly preferring one would publish a future
         * architecture as current, or the reverse. That is not a difference worth guessing at, and
         * unlike a prefix declared twice there is no sense in which either declaration is the more
         * specific one.
         *
         * @param describe what to name in the message, e.g. the source file
         * @throws IllegalArgumentException when both are declared and differ
         */
        fun reconcile(
            inFile: ArchitectureState?,
            inIndex: ArchitectureState?,
            describe: () -> String,
        ): ArchitectureState? {
            if (inFile != null && inIndex != null && inFile != inIndex) {
                throw IllegalArgumentException(
                    "Conflicting architectureState for ${describe()}: the source file says " +
                        "'${inFile.id}' and the diagram index says '${inIndex.id}'. Those are " +
                        "different claims about which reality the diagram describes, so neither is " +
                        "preferred. Remove one, or make them agree."
                )
            }
            return inFile ?: inIndex
        }
    }
}
