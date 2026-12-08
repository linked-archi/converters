package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The webhook queue — the trigger a scheduled pull consults.
 */
class WebhookQueueTest {

    private val gson = Gson()

    private fun queueFile(): File =
        File(Files.createTempDirectory("leanix-queue").toFile().apply { deleteOnExit() }, "pending.jsonl")

    private fun payload(json: String): JsonObject = gson.fromJson(json.trimIndent(), JsonObject::class.java)

    @Test
    fun `a payload becomes one line, and appending does not rewrite the file`() {
        val file = queueFile()

        WebhookQueue.append(file, payload("""{ "type": "FACT_SHEET_UPDATED", "factSheetId": "app-1" }"""))
        WebhookQueue.append(file, payload("""{ "type": "FACT_SHEET_CREATED", "factSheetId": "app-2" }"""))

        assertEquals(2, file.readLines().count { it.isNotBlank() })
        val changes = WebhookQueue.read(file)
        assertEquals(listOf("FACT_SHEET_UPDATED", "FACT_SHEET_CREATED"), changes.map { it.event })
        assertEquals(listOf("app-1", "app-2"), changes.map { it.factSheetId })
        assertTrue(changes.all { it.at.isNotEmpty() }, "each change records when it was received")
    }

    @Test
    fun `the fact sheet id is found wherever the payload puts it`() {
        // The payload differs per event type and the documented examples are not one schema, so a
        // handful of plausible shapes are read rather than one being insisted on.
        val nested = queueFile()
        WebhookQueue.append(nested, payload("""{ "type": "X", "factSheet": { "id": "app-3", "type": "Application" } }"""))
        assertEquals("app-3", WebhookQueue.read(nested).single().factSheetId)
        assertEquals("Application", WebhookQueue.read(nested).single().factSheetType)

        val deeper = queueFile()
        WebhookQueue.append(deeper, payload("""{ "eventType": "Y", "data": { "factSheet": { "id": "app-4" } } }"""))
        assertEquals("app-4", WebhookQueue.read(deeper).single().factSheetId)
        assertEquals("Y", WebhookQueue.read(deeper).single().event)
    }

    @Test
    fun `an unrecognised payload is still recorded as a change`() {
        // The point of the queue is to know that *something* changed. A shape nobody anticipated is
        // still a delivery, and dropping it would leave a real change unpulled.
        val file = queueFile()
        WebhookQueue.append(file, payload("""{ "unexpected": true }"""))
        assertEquals(1, WebhookQueue.read(file).size)
    }

    @Test
    fun `a malformed line is skipped rather than blocking every later pull`() {
        val file = queueFile()
        WebhookQueue.append(file, payload("""{ "type": "FACT_SHEET_UPDATED", "factSheetId": "app-1" }"""))
        file.appendText("not json at all\n")
        WebhookQueue.append(file, payload("""{ "type": "FACT_SHEET_DELETED", "factSheetId": "app-2" }"""))

        val changes = WebhookQueue.read(file)
        assertEquals(listOf("app-1", "app-2"), changes.map { it.factSheetId })
    }

    @Test
    fun `no queue file means nothing pending`() {
        assertTrue(WebhookQueue.read(File(queueFile().parentFile, "absent.jsonl")).isEmpty())
    }

    @Test
    fun `clearing removes the queue`() {
        val file = queueFile()
        WebhookQueue.append(file, payload("""{ "type": "FACT_SHEET_UPDATED" }"""))
        WebhookQueue.clear(file)
        assertFalse(file.exists())
        assertTrue(WebhookQueue.read(file).isEmpty())
    }
}
