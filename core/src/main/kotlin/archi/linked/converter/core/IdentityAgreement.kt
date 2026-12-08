package archi.linked.converter.core

import java.io.File

/**
 * Reconciles an identity declared inside a source file with one declared in a diagram index.
 *
 * Both are declarations by the same team about the same thing, so a disagreement is not a
 * precedence question — it is a mistake in one of the two files. Silently preferring either
 * would publish under a name someone did not choose, which is the defect this rule exists to
 * prevent.
 *
 * The rule is therefore:
 *  - only one side declares it — that value is used;
 *  - both agree — that value is used;
 *  - both disagree — the run fails, naming both values and both locations.
 *
 * An index may still legitimately be the only declaration site: that is the "pinned" case for
 * notations whose files cannot carry an identity durably.
 */
object IdentityAgreement {

    /**
     * @param level what is being named, used in the error message: `model` or `view`
     * @param inFile the value declared in [sourceFile], or null
     * @param inIndex the value declared in the diagram index, or null
     * @param sourceFile the file whose declaration is being reconciled
     * @param indexFile the index that declared the other value, for the error message
     * @return the agreed value, or null when neither side declared one
     * @throws IllegalArgumentException when the two declarations differ
     */
    fun reconcile(
        level: String,
        inFile: String?,
        inIndex: String?,
        sourceFile: File,
        indexFile: File?,
    ): String? {
        val fromFile = inFile?.trim()?.takeIf { it.isNotEmpty() }
        val fromIndex = inIndex?.trim()?.takeIf { it.isNotEmpty() }
        if (fromFile == null) return fromIndex
        if (fromIndex == null) return fromFile
        require(fromFile == fromIndex) {
            "Conflicting $level id for '${sourceFile.name}': the source file declares " +
                "'$fromFile', ${indexFile?.name ?: "the diagram index"} declares '$fromIndex'. " +
                "Remove one of the two declarations."
        }
        return fromFile
    }
}
