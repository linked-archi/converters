package archi.linked.converter.leanix

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import java.io.File

/**
 * Reads a canonical LeanIX export into a [LeanIxModel].
 *
 * The export is the format `leanix-pull` writes — a normalised snapshot of a workspace, not a raw
 * GraphQL response. Fetching and converting are separate tools, so this converter reads a file and
 * never a network, which is what makes a conversion reproducible and a test fixture writable by hand.
 *
 * ```json
 * {
 *   "leanixExport": "v1",
 *   "exportedAt": "2026-08-15T09:12:00Z",
 *   "workspace": { "name": "acme", "url": "https://acme.leanix.net/" },
 *   "factSheetTypes": ["BusinessCapability", "Application"],
 *   "factSheets": [
 *     {
 *       "id": "8f2c…", "type": "Application", "subType": "businessApplication",
 *       "displayName": "Payments Gateway",
 *       "status": "ACTIVE", "completion": 0.83,
 *       "lifecycle": { "current": "active", "phases": [ { "phase": "active", "startDate": "2021-04-01" } ] },
 *       "tags": [ { "name": "Cloud", "group": "Hosting" } ],
 *       "subscriptions": [ { "email": "subscriber@example.org", "type": "RESPONSIBLE", "roles": ["Owner"] } ],
 *       "fields": { "functionalSuitability": "adequate" },
 *       "relations": [ { "id": "r1", "type": "relApplicationToITComponent", "targetId": "1b3d…" } ]
 *     }
 *   ]
 * }
 * ```
 *
 * Read with Gson's tree API and never with reflection onto data classes, matching the Structurizr
 * converter. Reading a format defined elsewhere means every field is optional until proven otherwise,
 * and a tree read says which fields are being relied on at the point they are used.
 */
class LeanIxExportParser(
    /** Reports what the export said that could not be used. */
    private val report: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(LeanIxExportParser::class.java)
    private val gson = Gson()

    fun parse(file: File, modelId: String): LeanIxModel {
        require(file.exists()) { "Export not found: ${file.absolutePath}" }
        val root = runCatching { gson.fromJson(file.readText(), JsonObject::class.java) }.getOrNull()
            ?: throw IllegalArgumentException(
                "${file.name} is not a JSON object. Expected a LeanIX export as written by " +
                    "'leanix-pull pull'."
            )

        checkFormat(root, file)

        val workspace = root.objectOrNull("workspace")?.let { ws ->
            val name = ws.string("name")
            if (name == null) null else LeanIxModel.Workspace(name = name, url = ws.string("url"))
        }

        val factSheets = mutableListOf<LeanIxModel.FactSheet>()
        val relationsBySheet = LinkedHashMap<String, List<LeanIxRelation.RawRelation>>()
        val seen = mutableSetOf<String>()

        for (entry in root.arrayOrNull("factSheets").orEmpty()) {
            val node = entry.objectOrNull() ?: continue
            val id = node.string("id") ?: run {
                report("${file.name}: a fact sheet has no id and was skipped — nothing could identify it.")
                continue
            }
            val type = node.string("type") ?: run {
                report(
                    "${file.name}: fact sheet $id has no type and was skipped. Its type is what " +
                        "decides the class it is emitted as, and guessing one would publish a claim " +
                        "the export does not make."
                )
                continue
            }
            if (!seen.add(id)) {
                // Two records for one fact sheet would mint one IRI twice with different contents,
                // and which of the two won would depend on iteration order.
                report("${file.name}: fact sheet $id appears more than once; the later copy was ignored.")
                continue
            }

            factSheets += LeanIxModel.FactSheet(
                id = id,
                type = type,
                // Absent in an export from before `leanix-pull` lifted it out of `fields`, and in one from
                // a workspace whose types have no subtypes. Not reconstructed from `fields["category"]`
                // when it is missing: an older pull may have carried that field for its own sake, and
                // promoting it to a statement of kind would be this converter deciding what the export
                // meant. Re-pull to get the subtype.
                subType = node.string("subType"),
                name = node.string("name"),
                displayName = node.string("displayName"),
                description = node.string("description"),
                status = node.string("status"),
                createdAt = node.string("createdAt"),
                updatedAt = node.string("updatedAt"),
                completion = node.number("completion"),
                lifecycle = lifecycle(node.objectOrNull("lifecycle")),
                tags = tags(node.arrayOrNull("tags")),
                subscriptions = subscriptions(node.arrayOrNull("subscriptions")),
                fields = fields(node.objectOrNull("fields")),
            )
            relationsBySheet[id] = relations(node.arrayOrNull("relations"), id, file.name)
        }

        val relations = LeanIxRelation.canonicalise(factSheets, relationsBySheet)
        val declaredRelations = relationsBySheet.values.sumOf { it.size }

        log.info(
            "Parsed {}: {} fact sheet(s), {} relation(s) from {} declared",
            file.name, factSheets.size, relations.size, declaredRelations,
        )

        return LeanIxModel(
            modelId = modelId,
            sourceFile = file.name,
            workspace = workspace,
            factSheetTypes = strings(root.arrayOrNull("factSheetTypes")),
            exportedAt = root.string("exportedAt"),
            factSheets = factSheets,
            relations = relations,
        )
    }

    /**
     * Refuses an export whose format marker is one this converter does not know.
     *
     * A missing marker is accepted: a hand-written fixture is a legitimate input and asking it to
     * carry a version would be ceremony. A *newer* marker is refused, because the point of the marker
     * is to fail with "this file is newer than the converter" rather than to silently drop whatever
     * changed.
     */
    private fun checkFormat(root: JsonObject, file: File) {
        val declared = root.string("leanixExport") ?: return
        require(declared == SUPPORTED_FORMAT) {
            "${file.name} declares export format '$declared', and this converter reads " +
                "'$SUPPORTED_FORMAT'. Convert with a matching version of leanix2linkedarchi, or " +
                "re-pull with a matching leanix-pull."
        }
    }

    private fun relations(
        raw: JsonArray?,
        ownerId: String,
        fileName: String,
    ): List<LeanIxRelation.RawRelation> = raw.orEmpty().mapNotNull { entry ->
        val node = entry.objectOrNull() ?: return@mapNotNull null
        val type = node.string("type") ?: return@mapNotNull null
        val targetId = node.string("targetId") ?: run {
            report(
                "$fileName: a '$type' relation on fact sheet $ownerId names no targetId and was " +
                    "skipped — a relationship with one end is not a relationship."
            )
            return@mapNotNull null
        }
        if (targetId == ownerId) {
            // A fact sheet related to itself would emit a relationship whose two ends are one node.
            // Possible in a workspace, meaningless in a graph, and always worth seeing.
            report("$fileName: fact sheet $ownerId has a '$type' relation to itself; it was skipped.")
            return@mapNotNull null
        }
        LeanIxRelation.RawRelation(
            id = node.string("id"),
            type = type,
            targetId = targetId,
            targetType = node.string("targetType"),
            activeFrom = node.string("activeFrom"),
            activeUntil = node.string("activeUntil"),
            description = node.string("description"),
        )
    }

    private fun lifecycle(raw: JsonObject?): LeanIxModel.Lifecycle? {
        if (raw == null) return null
        val phases = raw.arrayOrNull("phases").orEmpty().mapNotNull { entry ->
            val node = entry.objectOrNull() ?: return@mapNotNull null
            val phase = node.string("phase") ?: return@mapNotNull null
            LeanIxModel.Phase(phase = phase, startDate = node.string("startDate"))
        }
        val current = raw.string("current")
        if (current == null && phases.isEmpty()) return null
        return LeanIxModel.Lifecycle(current = current, phases = phases)
    }

    private fun tags(raw: JsonArray?): List<LeanIxModel.Tag> =
        raw.orEmpty().mapNotNull { entry ->
            val node = entry.objectOrNull() ?: return@mapNotNull null
            val name = node.string("name") ?: return@mapNotNull null
            LeanIxModel.Tag(id = node.string("id"), name = name, group = node.string("group"))
        }

    private fun subscriptions(raw: JsonArray?): List<LeanIxModel.Subscription> =
        raw.orEmpty().mapNotNull { entry ->
            val node = entry.objectOrNull() ?: return@mapNotNull null
            val email = node.string("email")
            val roles = strings(node.arrayOrNull("roles"))
            if (email == null && roles.isEmpty()) return@mapNotNull null
            LeanIxModel.Subscription(email = email, type = node.string("type"), roles = roles)
        }

    private fun fields(raw: JsonObject?): Map<String, String> {
        if (raw == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((key, value) in raw.entrySet()) {
            val name = key?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (!value.isJsonPrimitive) continue
            val text = value.asString?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            out[name] = text
        }
        return out
    }

    // ── JSON helpers ────────────────────────────────────────────────────────────
    //
    // Gson's typed accessors throw rather than return null: `getAsJsonArray` on a JSON null is a
    // ClassCastException and `asString` on an object is an IllegalStateException. An export written
    // from a sparse workspace contains explicit nulls, and a hand-written one can contain anything, so
    // every read checks the kind first.

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.number(key: String): Double? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.objectOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arrayOrNull(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonElement.objectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun strings(raw: JsonArray?): List<String> =
        raw.orEmpty().mapNotNull {
            it.takeIf { element -> element.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty)
        }

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray()

    private companion object {
        /** The one export format version this converter reads. */
        const val SUPPORTED_FORMAT = "v1"
    }
}
