package archi.linked.converter.core

/**
 * The one definition of "these two labels are the same label".
 *
 * It exists because two separate places need that answer and they must not disagree.
 *
 * A converter with no identifiers of its own has to synthesise one, and the honest source for a
 * relationship's identifier is the label its author wrote on it (see ADR 0005). So a label is folded
 * into an id by [canonical]. But `ConceptCollisions` then has to decide whether two views claiming one
 * id *mean* the same thing, and it was answering with raw string equality — a stricter test than the
 * one that produced the id in the first place.
 *
 * The result was a check that failed on exactly the differences the id derivation had deliberately
 * discarded. Two views writing `Wait for **CONFIRMED** or DENIED` and `Wait for CONFIRMED or
 * **DENIED**` produce one id on purpose, because emphasis markup is not part of what a message *is* —
 * and then the run aborted saying the labels disagreed. On one real corpus every single fatal
 * collision was of that kind: differing case, optional parentheses, or where the bold markers sat.
 *
 * An identifier that folds case cannot then demand case agreement. Both questions are answered here
 * so that they cannot drift apart again.
 */
object LabelIdentity {

    /**
     * A name reduced to something usable as an IRI path segment.
     *
     * Case is **preserved**: this is for names someone capitalised deliberately, like the element name
     * `OrderService`, and folding it would merge `OrderService` with `orderservice`.
     */
    fun slug(name: String): String =
        name.trim()
            .replace(Regex("[^a-zA-Z0-9_\\-.]"), "_")
            .replace(Regex("_+"), "_")
            .trimStart('_')
            .trimEnd('_')
            .ifEmpty { "element" }

    /**
     * A label reduced to its identity: [slug], then case folded.
     *
     * This is the equivalence class. Two labels with the same canonical form are the same label as far
     * as identity is concerned, which means:
     *
     * - `create order` ≡ `Create Order` — capitalisation is not a distinction
     * - `Command Cancel Request` ≡ `Command (Cancel) Request` — punctuation is not a distinction
     * - `**A** or B` ≡ `A or **B**` — where emphasis markup sits is not a distinction
     *
     * All three collapse because [slug] turns every character outside `[A-Za-z0-9_\-.]` into `_` and
     * then collapses runs of `_`. That is deliberate: an id is an address, and an address should not
     * move because someone bolded a different word.
     *
     * The *label itself* is never rewritten by this. The author's text reaches `skos:prefLabel`
     * exactly as written; only the comparison and the id are normalised.
     */
    fun canonical(label: String): String = slug(label).lowercase()

    /** Whether [a] and [b] are the same label under [canonical]. Two nulls are not a match. */
    fun sameLabel(a: String?, b: String?): Boolean =
        a != null && b != null && canonical(a) == canonical(b)
}
