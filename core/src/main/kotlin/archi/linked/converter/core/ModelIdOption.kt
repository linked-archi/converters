package archi.linked.converter.core

/**
 * Resolution of the explicit `--model-id` option, shared by every `convert` command so the
 * option means the same thing everywhere.
 *
 * A model ID identifies exactly one model, which is why one explicit value cannot serve a
 * batch. Each converter used to deal with that on its own, and all three differed:
 *  - BPMN and PlantUML silently ignored `--model-id` as soon as a second input appeared,
 *    so an explicit identity was dropped without a word.
 *  - Backstage applied it to every input, collapsing several catalogues into one model
 *    IRI namespace — the same defect the diagram index rejects as a duplicate `id`.
 *
 * Both are now refused up front.
 */
object ModelIdOption {

    /**
     * Validates [option] against the shape of the run and returns it normalised, or null
     * when no usable value was given.
     *
     * @param activeInputs number of files the run will actually process
     * @param isIndexed whether a diagram index is in play, in which case its `id` wins
     * @param onWarn receives a message when the option is accepted but has no effect
     * @throws IllegalArgumentException if one explicit ID would have to name several models
     */
    fun resolve(
        option: String?,
        activeInputs: Int,
        isIndexed: Boolean,
        indexSupported: Boolean = true,
        onWarn: (String) -> Unit = {},
    ): String? {
        val value = option?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        require(activeInputs <= 1) {
            val remedy = if (indexSupported)
                "Convert the files one at a time, or use --diagrams-index to give each one its own id."
            else
                "Convert the files one at a time."
            "--model-id '$value' cannot be used with $activeInputs input files: a model ID names " +
                "one model. $remedy"
        }
        if (isIndexed) {
            onWarn(
                "--model-id '$value' is ignored: the diagram index supplies the id for every " +
                    "file it selects."
            )
        }
        return value
    }
}
