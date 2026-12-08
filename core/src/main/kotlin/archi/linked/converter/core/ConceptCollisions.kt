package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Statement
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS

/**
 * Detects identity collisions when several views contribute to one model.
 *
 * Sharing a model namespace is the point of grouping views: an `OrderService` drawn in three
 * diagrams should be **one** `arch:Element` with three nodes pointing at it. Merging happens
 * by IRI, so it only works while the same local id really does mean the same thing.
 *
 * Where local ids are tool-assigned and only unique per file — BPMN `Task_1` in two separate
 * processes — the merge is silent and wrong: one resource ends up with two labels and two
 * types. This class catches that case by remembering the label and types seen for each
 * concept IRI and reporting the ones that disagree.
 *
 * Relationships are inspected on the same terms as elements: a relationship is minted into the same
 * per-model namespace and collides the same way.
 *
 * ## Two different disagreements, with two different answers
 *
 * A shared id can mean two things, and treating them alike made the check useless on a real corpus.
 *
 * **The views disagree about what the thing is** — different `rdf:type` sets, or labels that are
 * genuinely different text. The id means two things, nothing can reconcile that, and the run fails.
 *
 * **The views agree about the thing and spell its label differently** — `Show offers` against
 * `show offers`, `Command Cancel Request` against `Command (Cancel) Request`. This is *not* a
 * collision. A relationship id is derived from the label through [LabelIdentity.canonical], which
 * folds case and punctuation on purpose, so these were only ever one resource by design. Failing on
 * them meant rejecting exactly the differences the id derivation had deliberately discarded — an
 * identifier that folds case cannot then demand case agreement.
 *
 * On the corpus that prompted this, 13 runs aborted and every one was of the second kind: eight
 * differing in case, four in optional parentheses, one in where the bold markers sat. Zero were two
 * genuinely different messages. Because the failure was fatal it stopped at the first, so they were
 * found one failed run at a time.
 *
 * So variance is reported and **resolved** rather than refused: [resolveLabelVariance] keeps the
 * first spelling seen and drops the others, which it must, because leaving both would publish two
 * `skos:prefLabel` values in one language on one resource and SKOS permits only one.
 */
class ConceptCollisions {

    private data class Identity(val label: String?, val types: Set<IRI>, val sourceFile: String)

    /** A subject two views labelled with the same words spelled differently. */
    private data class Variance(
        val subject: IRI,
        val kept: String,
        val keptFrom: String,
        val dropped: String,
        val droppedFrom: String,
    )

    private val seen = mutableMapOf<IRI, Identity>()
    private val conflicts = mutableListOf<String>()
    private val variances = mutableListOf<Variance>()

    /** Records the concepts in [emitted] as coming from [sourceFile], collecting any conflicts. */
    fun inspect(emitted: Model, sourceFile: String) {
        for (subject in emitted.subjects().filterIsInstance<IRI>()) {
            if (!isModelConcept(subject)) continue
            val types = emitted.filter(subject, RDF.TYPE, null).objects()
                .filterIsInstance<IRI>().toSet()
            if (types.isEmpty()) continue
            val label = labelOf(emitted, subject)
            val identity = Identity(label, types, sourceFile)
            val previous = seen.putIfAbsent(subject, identity) ?: continue

            val typesDiffer = previous.types != identity.types
            val sameLabel = LabelIdentity.sameLabel(previous.label, identity.label)
            val labelsDiffer = previous.label != identity.label

            when {
                // Two different things on one id. Nothing can reconcile this.
                typesDiffer || (labelsDiffer && !sameLabel) ->
                    conflicts += describe(subject, previous, identity)

                // One thing, spelled two ways. The id already treats them as one on purpose.
                labelsDiffer ->
                    variances += Variance(
                        subject = subject,
                        kept = previous.label!!,
                        keptFrom = previous.sourceFile,
                        dropped = identity.label!!,
                        droppedFrom = identity.sourceFile,
                    )
            }
        }
    }

    /**
     * Whether [subject] is an element or a relationship of a model, decided by IRI path.
     *
     * `IriMinting` puts them under `/element/` and `/relationship/` inside the model namespace,
     * and every converter that groups views into one model mints through it. Matching the path
     * rather than `rdf:type arch:ModelConcept` keeps the check working when `--ns-core` repoints
     * the core vocabulary, and excludes the view layer — `/view/…/node/…` and `/view/…/link/…` are
     * per-view by construction and cannot collide.
     */
    private fun isModelConcept(subject: IRI): Boolean =
        subject.stringValue().let { it.contains("/element/") || it.contains("/relationship/") }

    /**
     * The concept's human-readable name, whichever predicate the notation used for it.
     *
     * `skos:prefLabel` is the aligned form, but it is opt-in on some converters, and BPMN
     * carries `bpmn:name` by default. Comparing only the aligned predicate would let a real
     * collision through whenever labels are notation-native, so any `…#name` /`…/name`
     * predicate counts.
     */
    private fun labelOf(emitted: Model, subject: IRI): String? =
        emitted.filter(subject, SKOS.PREF_LABEL, null).objects().firstOrNull()?.stringValue()
            ?: emitted.filter(subject, null, null)
                .firstOrNull { it.predicate.localName == "name" }
                ?.`object`?.stringValue()

    private fun describe(subject: IRI, first: Identity, second: Identity): String = buildString {
        append("<").append(subject).append("> is claimed by two views: ")
        append("'").append(first.sourceFile).append("' says ")
        append(first.label ?: "(no label)").append(" ").append(typeNames(first.types))
        append(", '").append(second.sourceFile).append("' says ")
        append(second.label ?: "(no label)").append(" ").append(typeNames(second.types))
        append(" — ").append(advice(first, second))
    }

    /**
     * What the author should do about a conflict, which depends on what disagreed.
     *
     * Only reachable for genuine disagreements now: a spelling difference is handled by
     * [resolveLabelVariance] and never arrives here.
     */
    private fun advice(first: Identity, second: Identity): String = when {
        first.types != second.types ->
            "they disagree about what it is, so the id means two different things. Give them " +
                "distinct ids in the source files, or put the diagrams in separate models."

        else ->
            "the labels are different text, not a different spelling of the same text. If these " +
                "are the same thing, make the sources agree; if they are not, they need distinct " +
                "ids or separate models."
    }

    private fun typeNames(types: Set<IRI>) =
        types.map { it.localName }.sorted().joinToString("/", "(", ")")

    /**
     * Whether any two views spelled one label differently. See [resolveLabelVariance].
     */
    fun hasLabelVariance(): Boolean = variances.isNotEmpty()

    /**
     * Reduces each subject two views spelled differently to a single label, in [merged].
     *
     * Necessary rather than cosmetic. Both views emitted their own `skos:prefLabel` for the same IRI
     * and the merge is a union, so without this the graph carries two of them in one language, which
     * SKOS does not allow — the variance would simply move from a conversion error to an invalid
     * graph.
     *
     * The **first spelling seen wins**, which makes the outcome depend on input order. That is a
     * deliberate trade: the alternative is picking by a rule nobody asked for, such as the longest
     * string, which would be just as arbitrary and harder to predict. Every drop is reported with both
     * source files, so the fix — make the sources agree — is always visible.
     *
     * @param warn receives one message per subject reduced
     */
    fun resolveLabelVariance(merged: Model, warn: (String) -> Unit) {
        for (v in variances) {
            val losing: List<Statement> = merged.filter(v.subject, null, null)
                .filter { it.predicate == SKOS.PREF_LABEL || it.predicate.localName == "name" }
                .filter { it.`object`.stringValue() != v.kept }
            merged.removeAll(losing.toSet())

            warn(
                "<${v.subject}> is labelled '${v.kept}' in '${v.keptFrom}' and '${v.dropped}' in " +
                    "'${v.droppedFrom}'. Both mean the same thing — the id folds case and " +
                    "punctuation — so '${v.kept}' was kept and the other dropped, because a " +
                    "resource can carry only one skos:prefLabel per language. Spell it the same " +
                    "way in both sources to choose for yourself."
            )
        }
    }

    /**
     * Fails when any concept IRI was claimed by two views that meant different things.
     *
     * A difference of *spelling* is not one of those; see [resolveLabelVariance].
     *
     * @throws IllegalArgumentException naming each collision and both source files
     */
    fun requireNoCollisions(modelId: String) {
        require(conflicts.isEmpty()) {
            "Identity collision in model '$modelId': " + conflicts.joinToString("; ") +
                " Views of one model share one namespace, so the same id is the same element or " +
                "relationship."
        }
    }
}
