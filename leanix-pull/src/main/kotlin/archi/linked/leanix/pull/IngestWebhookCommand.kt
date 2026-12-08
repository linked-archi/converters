package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import picocli.CommandLine.Command
import picocli.CommandLine.Option
import java.io.File

@Command(
    name = "ingest-webhook",
    mixinStandardHelpOptions = true,
    description = [
        "Record a LeanIX webhook payload as a pending change, so the next pull knows it is due.",
        "",
        "This is the push half of the pipeline. Point a LeanIX webhook (type PUSH, events",
        "FACT_SHEET_CREATED / FACT_SHEET_UPDATED / FACT_SHEET_DELETED) at something that runs this",
        "with the payload on stdin, then have the scheduled job run 'pull --if-pending'.",
        "",
        "The payload is a trigger, not a patch: it says a fact sheet changed, not what it now looks",
        "like, so the pull that follows re-reads the whole selected scope. That is what keeps the",
        "export internally consistent, which a per-event merge could not be.",
    ],
)
class IngestWebhookCommand : Runnable {

    private val log = LoggerFactory.getLogger(IngestWebhookCommand::class.java)

    @Option(
        names = ["--payload"],
        description = ["Webhook payload JSON file. Reads stdin when omitted."],
    )
    var payload: File? = null

    @Option(
        names = ["--queue"],
        required = true,
        description = [
            "Queue file to append to, the same one 'pull --if-pending' reads. One JSON object " +
                "per line, so concurrent deliveries do not need a lock."
        ],
    )
    lateinit var queue: File

    override fun run() {
        val raw = payload?.let {
            require(it.exists()) { "Payload not found: ${it.absolutePath}" }
            it.readText()
        } ?: System.`in`.readBytes().toString(Charsets.UTF_8)

        require(raw.isNotBlank()) {
            "Empty webhook payload. Pass --payload, or pipe the delivery body on stdin."
        }

        val json = runCatching { Gson().fromJson(raw, JsonObject::class.java) }.getOrNull()
            ?: throw IllegalArgumentException(
                "The webhook payload is not a JSON object: ${raw.take(200)}"
            )

        val change = WebhookQueue.append(queue, json)
        val described = listOfNotNull(
            change.event,
            change.factSheetType,
            change.factSheetId,
        ).joinToString(" ").ifEmpty { "an unrecognised event" }

        log.info("Recorded {} in {}", described, queue.path)
        println("Recorded $described in ${queue.path}")
    }
}
