package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Posts GraphQL documents to the pathfinder endpoint.
 *
 * Two behaviours are worth stating, because both are about what a pull does with a bad answer:
 *
 *  1. **A GraphQL `errors` array fails the run**, even when it arrives with HTTP 200 and a partial
 *     `data` object — which is what happens when a query names a field the workspace does not have.
 *     Writing the partial answer would produce an export that is missing fact sheets for a reason no
 *     reader could see, and the next conversion would delete triples as if the data were gone.
 *  2. **429 and 5xx are retried** with exponential backoff, because a full pull is thousands of
 *     requests long and a transient failure two hours in should not throw away the work.
 */
class GraphQlClient(
    private val endpoints: LeanIxEndpoints,
    private val accessToken: String,
    private val client: HttpClient = LeanIxAuth.defaultClient(),
    /** Attempts per request, including the first. */
    private val maxAttempts: Int = 4,
    /** Delay before the second attempt; doubled for each one after. */
    private val initialBackoff: Duration = Duration.ofSeconds(2),
    /** Where a retry announces itself, so a slow pull does not look like a hung one. */
    private val onRetry: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(GraphQlClient::class.java)
    private val gson = Gson()

    /**
     * The `data` object of [query] executed with [variables].
     *
     * @throws IllegalArgumentException on a GraphQL error, an HTTP status that is not retryable, or
     *   retries exhausted — all of which are conditions the operator has to act on rather than
     *   defects, so they arrive as a message rather than a stack trace (see `CliRunner`).
     */
    fun execute(query: String, variables: Map<String, Any?> = emptyMap()): JsonObject {
        val payload = JsonObject().apply {
            addProperty("query", query)
            add("variables", gson.toJsonTree(variables))
        }
        val body = gson.toJson(payload)

        var backoff = initialBackoff
        var lastFailure = ""

        repeat(maxAttempts) { attempt ->
            val request = HttpRequest.newBuilder(URI(endpoints.graphQlUrl))
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .timeout(Duration.ofMinutes(2))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()

            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            val status = response.statusCode()

            if (status == 200) return dataOf(response.body())

            lastFailure = "HTTP $status: ${response.body().take(500)}"
            val retryable = status == 429 || status >= 500
            require(retryable) {
                "GraphQL request to ${endpoints.graphQlUrl} failed with $lastFailure" +
                    if (status == 401 || status == 403) {
                        " — the access token was rejected or lacks permission for this workspace."
                    } else ""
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
            "GraphQL request to ${endpoints.graphQlUrl} still failing after $maxAttempts " +
                "attempts. Last failure — $lastFailure"
        )
    }

    /**
     * The `data` object of a 200 response, or a failure describing the `errors` it carried instead.
     *
     * A GraphQL error is reported with its own message text because that text is the diagnosis: a
     * misspelled or workspace-absent field comes back as `Cannot query field "x" on type "Y"`, which
     * says precisely what to fix in the pull configuration.
     */
    private fun dataOf(raw: String): JsonObject {
        val root = gson.fromJson(raw, JsonObject::class.java)
            ?: throw IllegalArgumentException("LeanIX returned a body that is not JSON: ${raw.take(500)}")

        root.getAsJsonArray("errors")?.takeIf { !it.isEmpty }?.let { errors ->
            val messages = errors.mapNotNull { it.asJsonObject?.get("message")?.asString }
            throw IllegalArgumentException(
                "LeanIX rejected the query: ${messages.joinToString("; ").take(1000)}. " +
                    "Field and relation names are defined per workspace — run 'print-query' and " +
                    "try it in the workspace's GraphiQL to see which names it has."
            )
        }

        return root.getAsJsonObject("data")
            ?: throw IllegalArgumentException("LeanIX returned no data object: ${raw.take(500)}")
    }
}
