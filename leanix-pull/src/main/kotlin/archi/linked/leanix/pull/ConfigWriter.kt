package archi.linked.leanix.pull

import java.io.File

/**
 * Writes a pull configuration from what a workspace's schema actually declares.
 *
 * Two decisions about what goes in, both of which follow the rule the rest of this tool works by — *only
 * what was asked for is exported*:
 *
 * - **Every relation field is listed**, because relations are what the converter turns into relationships
 *   and a missing one is a missing edge. They are also the names most likely to differ from the documented
 *   metamodel, which is the whole reason for introspecting.
 * - **No scalar field is listed**, with one exception. A fact sheet type can declare dozens, and requesting
 *   all of them would pull data nobody chose and put it in a committed file. The available names are written
 *   as a comment beside each type instead, so choosing is a matter of deleting a `#`.
 *
 * `lifecycle: true` is set where the type has the field, since that one is unambiguous and the converter maps
 * it onto published terms. `subType: category` is set on the same terms and is the exception above: it is a
 * scalar field, but it is the one scalar that says what *kind* of fact sheet this is, so omitting it would
 * flatten every subtype in the workspace into its parent type rather than merely leave an attribute behind.
 */
object ConfigWriter {

    /**
     * Writes a configuration for [types] to [file], unless it exists.
     *
     * Never overwrites, for the reason [IndexWriter] does not either: a configuration is edited after it is
     * generated — fields chosen, types dropped — and regenerating over the top would discard that.
     *
     * @param workspace the subdomain, recorded in the header so a file found later can be placed
     * @param selected when non-empty, only these type names are written
     * @return true when a file was written, false when one was already there
     */
    fun writeIfAbsent(
        file: File,
        types: List<SchemaIntrospection.FactSheetType>,
        workspace: String,
        selected: List<String> = emptyList(),
    ): Boolean {
        if (file.exists()) return false

        val chosen = if (selected.isEmpty()) types else types.filter { it.name in selected }
        require(chosen.isNotEmpty()) {
            "None of the requested types exist in this workspace's schema. It declares: " +
                types.joinToString(", ") { it.name }
        }

        file.parentFile?.mkdirs()
        file.writeText(
            buildString {
                appendLine("# LeanIX pull configuration, generated from the workspace's own GraphQL schema.")
                appendLine("#")
                appendLine("# Workspace: $workspace")
                appendLine("# Fact sheet types found: ${types.size}${
                    if (chosen.size != types.size) ", ${chosen.size} written" else ""
                }")
                appendLine("#")
                appendLine("# Relation fields are listed in full: they are what the converter turns into")
                appendLine("# relationships, and they are the names most likely to differ from the documented")
                appendLine("# metamodel. Scalar fields are NOT listed — requesting every one would pull data")
                appendLine("# nobody chose — but each type's available fields are in a comment beside it, so")
                appendLine("# selecting one is a matter of deleting a '#'.")
                appendLine("#")
                appendLine("# Generated once. A later 'introspect' will not overwrite this file.")
                appendLine()
                appendLine("pageSize: ${PullConfig.DEFAULT_PAGE_SIZE}")
                appendLine("baseFields: [${PullConfig.DEFAULT_BASE_FIELDS.joinToString(", ")}]")
                appendLine("tags: true")
                appendLine("completion: true")
                appendLine("# Subscriptions carry subscriber email addresses. Set false if a graph published")
                appendLine("# more widely than the workspace should not carry contact details.")
                appendLine("subscriptions: true")
                appendLine()
                appendLine("types:")
                for (type in chosen) {
                    appendLine("  - name: ${type.name}")
                    if (type.hasLifecycle) appendLine("    lifecycle: true")
                    // Written wherever the schema has it, unlike scalar fields. A subtype is not extra
                    // data the author might not want — it is half of what the fact sheet's type *is*, and
                    // leaving it out silently flattens every Business Application and Microservice into
                    // an undifferentiated Application.
                    type.subTypeField?.let { appendLine("    subType: $it") }
                    appendLine("    fields: []")
                    // Only the fields not already requested at base level or claimed as the subtype.
                    // Offering `id` and `displayName` here would be a menu of things already on the plate,
                    // and offering `category` would invite asking for the subtype a second time as an
                    // opaque string.
                    val claimed = PullConfig.DEFAULT_BASE_FIELDS.toSet() + setOfNotNull(type.subTypeField)
                    val choosable = type.scalarFields - claimed
                    if (choosable.isNotEmpty()) {
                        appendLine("    # available: ${wrap(choosable)}")
                    }
                    if (type.relationFields.isEmpty()) {
                        appendLine("    relations: []")
                    } else {
                        appendLine("    relations:")
                        type.relationFields.forEach { appendLine("      - $it") }
                    }
                    appendLine()
                }
            },
            Charsets.UTF_8,
        )
        return true
    }

    /** Field names on one comment line, wrapped so a long list stays readable. */
    private fun wrap(names: List<String>, width: Int = 88): String {
        val out = StringBuilder()
        var lineLength = 0
        for ((index, name) in names.withIndex()) {
            val piece = if (index == 0) name else ", $name"
            if (lineLength + piece.length > width) {
                out.append("\n    #            ")
                lineLength = 0
                out.append(name)
                lineLength += name.length
            } else {
                out.append(piece)
                lineLength += piece.length
            }
        }
        return out.toString()
    }
}
