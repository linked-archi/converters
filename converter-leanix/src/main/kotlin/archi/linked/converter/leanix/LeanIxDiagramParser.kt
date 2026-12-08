package archi.linked.converter.leanix

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import java.io.File

/**
 * Reads a canonical LeanIX diagram export into [LeanIxDiagrams].
 *
 * ```json
 * {
 *   "leanixDiagramExport": "v1",
 *   "exportedAt": "2026-08-16T09:12:00Z",
 *   "workspace": { "name": "acme", "url": "https://acme.leanix.net/" },
 *   "bookmarkType": "VISUALIZER",
 *   "diagrams": [
 *     {
 *       "id": "d1000000-0000-4000-8000-000000000001",
 *       "name": "Payments landscape",
 *       "factSheetIds": ["a1000000-…", "c1000000-…"],
 *       "stateCoverage": { "factSheetIdsFound": 2, "recognisedKeys": ["factSheetId"] }
 *     }
 *   ]
 * }
 * ```
 *
 * `state` and `stateCoverage` are read past rather than read: the first is a layout blob this converter
 * has no way to interpret, and the second is a note from the pull to whoever is diagnosing one. Both
 * belong to the export for the pull's own reasons, and a converter that consumed them would be claiming
 * to understand a format nobody has published.
 *
 * Tree API rather than reflection, matching [LeanIxExportParser] and the Structurizr converter: reading
 * a format defined elsewhere means every field is optional until proven otherwise.
 */
class LeanIxDiagramParser(
    /** Reports what the export said that could not be used. */
    private val report: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(LeanIxDiagramParser::class.java)
    private val gson = Gson()

    fun parse(file: File): LeanIxDiagrams {
        require(file.exists()) { "Diagram export not found: ${file.absolutePath}" }
        val root = runCatching { gson.fromJson(file.readText(), JsonObject::class.java) }.getOrNull()
            ?: throw IllegalArgumentException(
                "${file.name} is not a JSON object. Expected a LeanIX diagram export as written by " +
                    "'leanix-pull pull-diagrams'."
            )

        checkFormat(root, file)

        val diagrams = mutableListOf<LeanIxDiagrams.Diagram>()
        val seen = mutableSetOf<String>()

        for (entry in root.arrayOrNull("diagrams").orEmpty()) {
            val node = entry.objectOrNull() ?: continue
            val id = node.string("id") ?: run {
                report(
                    "${file.name}: a diagram has no id and was skipped — the id is what the view IRI " +
                        "is minted from, so there is nothing to call it."
                )
                continue
            }
            if (!seen.add(id)) {
                report("${file.name}: diagram $id appears more than once; the later copy was ignored.")
                continue
            }

            // Fact sheet ids are lower-cased here as well as in the pull. The pull normalises what it
            // discovers, but a hand-written fixture or an export from another tool need not have, and a
            // reference that differs from an element id only in case would silently miss.
            val factSheetIds = strings(node.arrayOrNull("factSheetIds"))
                .map { it.lowercase() }
                .distinct()

            diagrams += LeanIxDiagrams.Diagram(
                id = id,
                name = node.string("name"),
                description = node.string("description"),
                diagramKind = node.string("diagramKind"),
                createdAt = node.string("createdAt"),
                updatedAt = node.string("updatedAt"),
                url = node.string("url"),
                ownerEmail = node.string("ownerEmail"),
                predefined = node.bool("predefined"),
                factSheetIds = factSheetIds,
            )
        }

        val withMembers = diagrams.count { it.factSheetIds.isNotEmpty() }
        log.info(
            "Parsed {}: {} diagram(s), {} with fact sheet references",
            file.name, diagrams.size, withMembers,
        )

        return LeanIxDiagrams(
            sourceFile = file.name,
            exportedAt = root.string("exportedAt"),
            bookmarkType = root.string("bookmarkType"),
            diagrams = diagrams,
        )
    }

    /**
     * Refuses an export whose format marker is one this converter does not know.
     *
     * Missing is accepted, so a hand-written fixture needs no ceremony. Newer is refused, which is the
     * whole purpose of the marker: fail with "this file is newer than the converter" rather than
     * silently drop whatever changed.
     */
    private fun checkFormat(root: JsonObject, file: File) {
        val declared = root.string("leanixDiagramExport") ?: return
        require(declared == SUPPORTED_FORMAT) {
            "${file.name} declares diagram export format '$declared', and this converter reads " +
                "'$SUPPORTED_FORMAT'. Convert with a matching version of leanix2linkedarchi, or " +
                "re-pull with a matching leanix-pull."
        }
    }

    // ── JSON helpers ────────────────────────────────────────────────────────────

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.bool(key: String): Boolean? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

    private fun JsonObject.arrayOrNull(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonElement.objectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun strings(raw: JsonArray?): List<String> =
        raw.orEmpty().mapNotNull {
            it.takeIf { element -> element.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty)
        }

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray()

    private companion object {
        /** The one diagram export format version this converter reads. */
        const val SUPPORTED_FORMAT = "v1"
    }
}
