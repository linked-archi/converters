package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import java.time.Instant

/**
 * The record of workspace changes a webhook has reported since the last pull.
 *
 * ## What this is for
 *
 * A scheduled pull re-reads the whole scope whether anything changed or not, which is wasteful on a
 * large workspace and, more to the point, produces a commit whose diff is empty. LeanIX webhooks can
 * say when something changed. This is the seam between the two: `ingest-webhook` appends what a
 * webhook reported, and `pull --if-pending` does nothing when the queue is empty and clears it when a
 * pull succeeds.
 *
 * ## What this deliberately is not
 *
 * It is **not** a delta merge. A tempting design would apply each event to the last export and skip
 * the API entirely, and it would be wrong in a way that is hard to see: a webhook says a fact sheet
 * changed, not what it now looks like, relation changes arrive on one side of the edge only
 * (`FACT_SHEET_UPDATED` on a parent/child change reports the parent), and a deletion has to remove
 * triples that a merge-only pipeline never revisits. So the queue is a **trigger**, and the pull that
 * follows it is a full pull of the selected scope, which is always internally consistent.
 *
 * Events are kept, not just counted, because the list is the answer to "why did this export change" —
 * and it is written into the pull's own log line.
 *
 * @see <a href="https://docs-eam.leanix.net/reference/webhooks">SAP LeanIX — webhooks</a>
 */
object WebhookQueue {

    /** One reported change. */
    data class Change(
        val at: String,
        /** e.g. `FACT_SHEET_CREATED`, `FACT_SHEET_UPDATED`, `FACT_SHEET_DELETED`. */
        val event: String?,
        val factSheetId: String?,
        val factSheetType: String?,
    )

    private val gson = Gson()

    /**
     * The changes recorded in [file], or none when there is no queue.
     *
     * A malformed line is skipped rather than failing the read. The queue is written by an HTTP
     * endpoint receiving third-party payloads, so a bad line is a fact about one delivery; letting it
     * block every later pull would turn one bad webhook into an outage.
     */
    fun read(file: File): List<Change> {
        if (!file.exists()) return emptyList()
        return file.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                runCatching {
                    val json = gson.fromJson(line, JsonObject::class.java)
                    Change(
                        at = json.string("at") ?: "",
                        event = json.string("event"),
                        factSheetId = json.string("factSheetId"),
                        factSheetType = json.string("factSheetType"),
                    )
                }.getOrNull()
            }
    }

    /**
     * Appends what [payload] reported to [file], as one JSON object per line.
     *
     * JSON Lines rather than one JSON document, because appending is the whole operation: several
     * webhook deliveries can arrive concurrently, and a format whose append is a single write does not
     * need the readers and writers to agree on a lock.
     *
     * @param payload a LeanIX webhook payload
     * @return the change recorded
     */
    fun append(file: File, payload: JsonObject, now: Instant = Instant.now()): Change {
        val change = Change(
            at = now.toString(),
            event = eventOf(payload),
            factSheetId = factSheetIdOf(payload),
            factSheetType = factSheetTypeOf(payload),
        )
        val line = JsonObject().apply {
            addProperty("at", change.at)
            change.event?.let { addProperty("event", it) }
            change.factSheetId?.let { addProperty("factSheetId", it) }
            change.factSheetType?.let { addProperty("factSheetType", it) }
        }
        file.parentFile?.mkdirs()
        file.appendText(gson.toJson(line) + "\n", Charsets.UTF_8)
        return change
    }

    /** Removes [file], after a pull has taken account of everything in it. */
    fun clear(file: File) {
        if (file.exists()) file.delete()
    }

    /**
     * The event type, wherever the payload put it.
     *
     * Several shapes are accepted because the payload differs per event type and the documented
     * examples are not one schema. Reading a handful of plausible keys is honest about that; insisting
     * on one and failing on the rest would make the seam brittle for no gain, since the id is what the
     * queue actually needs.
     */
    private fun eventOf(payload: JsonObject): String? =
        payload.string("type")
            ?: payload.string("eventType")
            ?: payload.getAsJsonObject("event")?.string("type")

    private fun factSheetIdOf(payload: JsonObject): String? =
        payload.string("factSheetId")
            ?: payload.getAsJsonObject("factSheet")?.string("id")
            ?: payload.getAsJsonObject("data")?.getAsJsonObject("factSheet")?.string("id")
            ?: payload.getAsJsonObject("factSheet")?.string("factSheetId")

    private fun factSheetTypeOf(payload: JsonObject): String? =
        payload.string("factSheetType")
            ?: payload.getAsJsonObject("factSheet")?.string("type")
            ?: payload.getAsJsonObject("data")?.getAsJsonObject("factSheet")?.string("type")

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
}
