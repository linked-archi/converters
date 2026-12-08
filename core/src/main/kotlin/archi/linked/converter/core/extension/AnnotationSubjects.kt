package archi.linked.converter.core.extension

import org.eclipse.rdf4j.model.IRI

/**
 * Resolves the name an annotation refers to onto the IRI that element was minted under.
 *
 * Every route that *refers* to an element rather than containing it needs this, and every notation
 * gives an element more than one usable name — a display label, a source identifier, a minted id.
 * The converter mints IRIs from one of them, and that is usually the least likely for an author to
 * write, since it is derived rather than authored. So each notation registers the aliases it
 * considers fair game, and lookup is over all of them.
 *
 * The rule worth sharing is what happens when a name matches **two** elements, which is real as
 * soon as one element's identifier is another's display name: it is refused and reported, never
 * resolved to whichever was parsed last. A silently mis-attached statement is worse than a missing
 * one, because nothing downstream can tell it apart from a statement the author meant.
 *
 * BPMN's in-file route needs none of this: an `extensionElements` block is nested inside the element
 * it describes, so there is no name to resolve.
 */
class AnnotationSubjects private constructor(
    private val byName: Map<String, Set<IRI>>,
) {

    /** True when nothing was registered, so every lookup will miss. */
    val isEmpty: Boolean get() = byName.isEmpty()

    /**
     * The IRI [name] refers to, or null when nothing does or more than one thing does.
     *
     * @param onAmbiguous called when [name] matches more than one element. Reported rather than
     *   resolved arbitrarily.
     */
    fun resolve(name: String, onAmbiguous: (String, Set<IRI>) -> Unit = { _, _ -> }): IRI? {
        val matches = byName[name.trim()] ?: return null
        if (matches.size > 1) {
            onAmbiguous(name, matches)
            return null
        }
        return matches.first()
    }

    companion object {

        /**
         * An index over [subjects], each an IRI and the names an author may refer to it by.
         *
         * Every alias maps to a *set*, so a collision is detectable at lookup time rather than
         * being silently won by whichever entry was registered last. Blank aliases are dropped:
         * they would otherwise all collide with each other and make the empty string ambiguous.
         */
        fun of(subjects: Iterable<Pair<IRI, List<String>>>): AnnotationSubjects {
            val byName = mutableMapOf<String, MutableSet<IRI>>()
            for ((iri, aliases) in subjects) {
                for (alias in aliases) {
                    val key = alias.trim().takeIf { it.isNotEmpty() } ?: continue
                    byName.getOrPut(key) { mutableSetOf() }.add(iri)
                }
            }
            return AnnotationSubjects(byName)
        }
    }
}
