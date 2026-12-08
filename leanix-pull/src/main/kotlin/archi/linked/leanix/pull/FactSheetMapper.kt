package archi.linked.leanix.pull

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * Turns one `allFactSheets` node into a [LeanIxExport.FactSheetRecord].
 *
 * The mapping is driven by the [PullConfig.TypeSelection] that produced the query rather than by
 * inspecting the node, for one reason: a relation field and a scalar field are both just keys in the
 * JSON, and telling them apart by shape would mean guessing. The configuration already knows which is
 * which, so it decides.
 *
 * Anything the node carries that the configuration did not ask for is ignored rather than swept into
 * [LeanIxExport.FactSheetRecord.fields]. A key nobody selected arrived because the API adds it
 * unasked, and publishing it would put data in the graph that no one chose to publish.
 */
object FactSheetMapper {

    /** [node] as a record, or null when it has no `id` and so cannot be identified at all. */
    fun map(node: JsonObject, type: PullConfig.TypeSelection): LeanIxExport.FactSheetRecord? {
        val id = node.string("id") ?: return null

        return LeanIxExport.FactSheetRecord(
            id = id,
            // The node's own `type` when it has one; the selection's name otherwise. Both are the parent
            // fact sheet type — `type` does not narrow to a subtype, whatever the facet filter asked for,
            // which is what `subType` below is for.
            type = node.string("type") ?: type.name,
            subType = type.subTypeField?.let { node.string(it) },
            name = node.string("name"),
            displayName = node.string("displayName"),
            description = node.string("description"),
            status = node.string("status"),
            createdAt = node.string("createdAt"),
            updatedAt = node.string("updatedAt"),
            completion = node.objectOrNull("completion")?.number("completion"),
            lifecycle = lifecycle(node.objectOrNull("lifecycle")),
            tags = tags(node.arrayOrNull("tags")),
            subscriptions = subscriptions(node.objectOrNull("subscriptions")),
            fields = fields(node, type),
            relations = relations(node, type),
        )
    }

    /**
     * The type's scalar fields, as strings.
     *
     * Stringified deliberately, and the converter types them back on the way out. A LeanIX field can
     * be a single select, a multi-line text, a number or a date, and the workspace's own data model is
     * what says which — not the JSON, where an enum single-select and a free-text field are both
     * strings. Keeping one representation here means the export has one obvious shape, and the typing
     * decision stays in the place that can be configured.
     *
     * A list value — a multi-select — is joined on `; ` rather than dropped, and an object value is
     * skipped: a nested structure has no faithful one-line form, and inventing one would publish a
     * shape nobody wrote.
     *
     * The subtype field is skipped here whether or not it was also listed under `fields:`, because it has
     * already been lifted to [LeanIxExport.FactSheetRecord.subType]. Carrying it in both places would put
     * one value in the export twice, and the converter would then emit it as a class *and* as an ordinary
     * tenant field — two statements of the same thing, one of them opaque.
     */
    private fun fields(node: JsonObject, type: PullConfig.TypeSelection): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (field in type.fields) {
            if (field == type.subTypeField) continue
            val value = node.get(field) ?: continue
            when {
                value.isJsonNull -> continue
                value.isJsonPrimitive -> out[field] = value.asString
                value.isJsonArray -> value.asJsonArray
                    .filter { it.isJsonPrimitive }
                    .map { it.asString }
                    .takeIf { it.isNotEmpty() }
                    ?.let { out[field] = it.joinToString("; ") }
                else -> continue
            }
        }
        return out
    }

    /**
     * Every relation edge the type asked for, flattened into one list.
     *
     * An edge with no far-end id is dropped: it names no target, so a relationship built from it would
     * point at nothing.
     */
    private fun relations(node: JsonObject, type: PullConfig.TypeSelection): List<LeanIxExport.Relation> {
        val out = mutableListOf<LeanIxExport.Relation>()
        for (relationField in type.relations) {
            val edges = node.objectOrNull(relationField)?.arrayOrNull("edges") ?: continue
            for (edge in edges) {
                val relation = edge.objectOrNull()?.objectOrNull("node") ?: continue
                val target = relation.objectOrNull("factSheet")
                val targetId = target?.string("id") ?: continue
                out += LeanIxExport.Relation(
                    id = relation.string("id"),
                    type = relationField,
                    targetId = targetId,
                    targetType = target.string("type"),
                    activeFrom = relation.string("activeFrom"),
                    activeUntil = relation.string("activeUntil"),
                    description = relation.string("description"),
                )
            }
        }
        return out
    }

    private fun lifecycle(raw: JsonObject?): LeanIxExport.Lifecycle? {
        if (raw == null) return null
        val phases = raw.arrayOrNull("phases").orEmpty().mapNotNull { entry ->
            val phase = entry.objectOrNull() ?: return@mapNotNull null
            val name = phase.string("phase") ?: return@mapNotNull null
            LeanIxExport.Phase(phase = name, startDate = phase.string("startDate"))
        }
        val current = raw.string("asString")
        if (current == null && phases.isEmpty()) return null
        return LeanIxExport.Lifecycle(current = current, phases = phases)
    }

    private fun tags(raw: JsonArray?): List<LeanIxExport.Tag> =
        raw.orEmpty().mapNotNull { entry ->
            val tag = entry.objectOrNull() ?: return@mapNotNull null
            val name = tag.string("name") ?: return@mapNotNull null
            LeanIxExport.Tag(
                id = tag.string("id"),
                name = name,
                group = tag.objectOrNull("tagGroup")?.string("name"),
            )
        }

    private fun subscriptions(raw: JsonObject?): List<LeanIxExport.Subscription> =
        raw?.arrayOrNull("edges").orEmpty().mapNotNull { entry ->
            val subscription = entry.objectOrNull()?.objectOrNull("node") ?: return@mapNotNull null
            val email = subscription.objectOrNull("user")?.string("email")
            val type = subscription.string("type")
            val roles = subscription.arrayOrNull("roles").orEmpty().mapNotNull {
                it.objectOrNull()?.string("name")
            }
            // A subscription that names neither a person nor a role says nothing worth emitting.
            if (email == null && roles.isEmpty()) return@mapNotNull null
            LeanIxExport.Subscription(email = email, type = type, roles = roles)
        }

    // ── JSON helpers ────────────────────────────────────────────────────────────
    //
    // Gson's typed accessors throw rather than return null: `getAsJsonArray` on a JSON null is a
    // ClassCastException, and `asString` on an object is an IllegalStateException. Both are ordinary
    // inputs here — a sparse workspace returns explicit nulls for fields nobody filled in — so every
    // read is guarded by the kind check first.

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { (it as JsonPrimitive).asString }
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.number(key: String): Double? =
        get(key)?.takeIf { it.isJsonPrimitive && (it as JsonPrimitive).isNumber }?.asDouble

    private fun JsonObject.objectOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arrayOrNull(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonElement.objectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray()
}
