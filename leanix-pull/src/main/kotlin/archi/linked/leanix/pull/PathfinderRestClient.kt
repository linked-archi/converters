package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * GETs from the Pathfinder REST API.
 *
 * ## Why there is a second client at all
 *
 * Fact sheets come over GraphQL. **Diagrams do not** — a LeanIX diagram is a bookmark, and bookmarks
 * are only exposed by the REST API. Same host, same bearer token, different protocol, so this is a
 * second client rather than a second query. It is deliberately the smaller of the two: one verb, no
 * body, no schema.
 *
 * ## Failure handling is [GraphQlClient]'s, on purpose
 *
 * 429 and 5xx are retried with exponential backoff; anything else fails with a message rather than a
 * stack trace, because a rejected token or a missing permission is something the operator acts on. A
 * pull that behaved differently depending on which half of the API it was talking to would be a
 * pull whose failures need two explanations.
 *
 * One difference, and it is a real one: a REST error carries no `errors` array to quote, so the
 * status line and the body prefix are all there is to report. 403 is called out by name because it is
 * the likely answer here rather than a rarity — bookmark access is permissioned separately from fact
 * sheet access, so a token that pulls the inventory happily can still be refused diagrams.
 */
class PathfinderRestClient(
    private val accessToken: String,
    private val client: HttpClient = LeanIxAuth.defaultClient(),
    /** Attempts per request, including the first. */
    private val maxAttempts: Int = 4,
    /** Delay before the second attempt; doubled for each one after. */
    private val initialBackoff: Duration = Duration.ofSeconds(2),
    /** Where a retry announces itself, so a slow pull does not look like a hung one. */
    private val onRetry: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(PathfinderRestClient::class.java)
    private val gson = Gson()

    /**
     * The JSON object [url] returns, with [query] appended as a query string.
     *
     * @param query parameters to append, percent-encoded here so a caller never has to
     * @throws IllegalArgumentException on a non-retryable status, a body that is not a JSON object, or
     *   retries exhausted — conditions the operator has to act on, so they arrive as a message.
     */
    fun get(url: String, query: Map<String, String> = emptyMap()): JsonObject {
        val target = if (query.isEmpty()) url else "$url?${encode(query)}"

        var backoff = initialBackoff
        var lastFailure = ""

        repeat(maxAttempts) { attempt ->
            val request = HttpRequest.newBuilder(URI(target))
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .timeout(Duration.ofMinutes(2))
                .GET()
                .build()

            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            val status = response.statusCode()

            if (status == 200) return objectOf(response.body(), target)

            lastFailure = "HTTP $status: ${response.body().take(500)}"
            val retryable = status == 429 || status >= 500
            require(retryable) {
                "GET $target failed with $lastFailure" + when (status) {
                    401 -> " — the access token was rejected."
                    403 -> " — the token was accepted but is not permitted to read this resource. " +
                        "Bookmark access is granted separately from fact sheet access, so a token " +
                        "that pulls the inventory can still be refused diagrams. Check the " +
                        "technical user's role in the workspace."
                    404 -> " — no such resource. If this is a dedicated or regional instance, its " +
                        "paths may differ; override the URL rather than the subdomain."
                    else -> ""
                }
            }

            if (attempt < maxAttempts - 1) {
                val message = "LeanIX returned HTTP $status; retrying in ${backoff.toSeconds()}s " +
                    "(attempt ${attempt + 2} of $maxAttempts)."
                log.warn(message)
                onRetry(message)
                Thread.sleep(backoff.toMillis())
                backoff = backoff.multipliedBy(2)
            }
        }

        throw IllegalArgumentException(
            "GET $target still failing after $maxAttempts attempts. Last failure — $lastFailure"
        )
    }

    private fun objectOf(raw: String, target: String): JsonObject =
        gson.fromJson(raw, JsonObject::class.java)
            ?: throw IllegalArgumentException(
                "GET $target returned a body that is not a JSON object: ${raw.take(500)}"
            )

    /** [query] as a percent-encoded query string, in the order given so a log line is predictable. */
    private fun encode(query: Map<String, String>): String =
        query.entries.joinToString("&") { (key, value) ->
            "${enc(key)}=${enc(value)}"
        }

    private fun enc(text: String): String = URLEncoder.encode(text, StandardCharsets.UTF_8)
}
