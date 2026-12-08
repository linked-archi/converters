package archi.linked.converter.leanix

import archi.linked.converter.core.Conformance

/**
 * Which SAP LeanIX meta model a workspace is shaped by, and therefore which published namespace its fact
 * sheets belong in.
 *
 * ## Why this is a choice and not a detail
 *
 * Both meta models are live and both are published. A workspace that has not migrated has `UserGroup`,
 * `Project`, `Process` and `TechPlatform` fact sheets — the four types v4 replaced — and its applications
 * are `lmm3:Application`, a class in a different document from `lmm:Application`. Without this option such
 * a workspace got two things wrong at once: its model claimed `lmmmm:LeanIXv4` conformance, which is false,
 * and its v3-only types fell back to `lmm:FactSheet` with a warning apiece, which reads as a defect in the
 * export rather than as the converter having been pointed at the wrong vocabulary.
 *
 * ## What differs between the two, beyond the class list
 *
 * v3 publishes **fact sheet classes only**. Its manifest says so and is deliberately thin: no
 * relationships, no attributes, no taxonomy, no viewpoints. Three consequences the converter has to
 * honour rather than paper over:
 *
 * - **No relationship classes.** A v3 conversion emits relationships as `arch:QualifiedRelationship` with
 *   the workspace's own field name on `dct:type` and `arch:hasQualifiedRelationship` as the route in. The
 *   v4 classes are *not* borrowed: `lmmsh:SupportsEndpointsShape` requires an `lmm:Application` at
 *   the source, and a v3 source is an `lmm3:Application`, so borrowing them would turn every edge into a
 *   validation violation. `--type-mapping` remains available for a workspace that wants to point its
 *   relations somewhere on purpose.
 * - **Attributes still use the `lmm:` terms.** Status, completion, tags, subscriptions and lifecycle are
 *   platform features rather than meta model versions, and `lmm:` is where they are declared. They are
 *   attached with `arch:domainIncludes`, which does not entail a type, so an `lmm:completion` on an
 *   `lmm3:Application` does not silently make it a v4 fact sheet. They go unvalidated, though:
 *   `LeanIXFactSheetAttributeShape` targets `lmm:FactSheet` only, and says so.
 * - **Labels are still validated.** `LeanIXFactSheetLabelShape` targets `lmm3:FactSheet` as well, which is
 *   why a v3 export is a supported input rather than an archived one.
 *
 * @param token what `--meta-model` accepts
 * @param ns the ontology namespace fact sheet classes come from
 * @param prefix the prefix that namespace is registered under in the output
 * @param metamodelIri the `arch:Metamodel` individual the model declares conformance to
 */
enum class LeanIxMetaModel(
    val token: String,
    val ns: String,
    val prefix: String,
    val metamodelIri: String,
) {
    /** Meta Model v4, the current one: its fact sheet classes, the relationships of SAP's meta model diagram, full attributes. */
    V4("v4", LeanIxVocabulary.NS, LeanIxVocabulary.PREFIX, Conformance.Metamodels.LEANIX),

    /** Meta Model v3, deprecated upstream but still live: thirteen fact sheet classes and nothing else. */
    V3("v3", LeanIxVocabulary.NS_V3, LeanIxVocabulary.PREFIX_V3, Conformance.Metamodels.LEANIX_V3),
    ;

    /**
     * The fact sheet *type* names this meta model declares a class for — what a fact sheet's `type` resolves
     * against. Not its subtypes: v4's `Project` is an Initiative subtype, and a v3 `Project` fact sheet is not
     * one.
     */
    val factSheetTypes: Set<String>
        get() = when (this) {
            V4 -> LeanIxVocabulary.FACT_SHEET_TYPES
            V3 -> LeanIxVocabulary.FACT_SHEET_CLASSES_V3
        }

    /** Every fact sheet class this meta model declares, types and subtypes, by local name. */
    val factSheetClasses: Set<String>
        get() = when (this) {
            V4 -> LeanIxVocabulary.FACT_SHEET_CLASSES
            V3 -> LeanIxVocabulary.FACT_SHEET_CLASSES_V3
        }

    /**
     * Whether relationships reach a published class.
     *
     * False for v3, which publishes none — see the class KDoc for why the v4 ones are not borrowed.
     */
    val declaresRelationships: Boolean get() = this == V4

    /** The other one, for the "did you mean" hint when an export looks like it belongs to it. */
    val other: LeanIxMetaModel get() = if (this == V4) V3 else V4

    companion object {

        /** v4, because a workspace created in the last few years is v4 and says nothing about it. */
        val DEFAULT: LeanIxMetaModel = V4

        /** What `--meta-model` shows in its help. */
        val TOKENS: String = entries.sortedBy { it.token }.joinToString(" | ") { it.token }

        /**
         * The meta model [text] names, or null.
         *
         * Accepts `v4`, `V4` and `4`, since an export or a pipeline variable may carry the bare number.
         */
        fun fromToken(text: String): LeanIxMetaModel? {
            val trimmed = text.trim()
            return entries.firstOrNull {
                it.token.equals(trimmed, ignoreCase = true) || it.token.drop(1) == trimmed
            }
        }
    }
}
