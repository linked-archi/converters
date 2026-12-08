package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64

/**
 * Exchanges a LeanIX API token for the bearer token the GraphQL API accepts.
 *
 * The API token belongs to a **technical user** created by a workspace administrator; it is not
 * itself a bearer token. It is presented as the password of HTTP Basic credentials whose username is
 * the literal `apitoken`, against `client_credentials`, and what comes back is a short-lived
 * `access_token`.
 *
 * The token is never logged, and never included in an error message — a failed exchange reports the
 * status and the response body, and a response body from the token endpoint does not contain the
 * credential that was sent.
 *
 * @see <a href="https://docs-eam.leanix.net/reference/authentication-for-managing-api-tokens">SAP
 *   LeanIX — authentication to SAP LeanIX services</a>
 */
object LeanIxAuth {

    private val log = LoggerFactory.getLogger(LeanIxAuth::class.java)

    /** The username LeanIX requires for the Basic credentials; the API token is the password. */
    private const val BASIC_USER = "apitoken"

    /** Environment variable read when `--api-token` is absent, so a token never sits in shell history. */
    const val TOKEN_ENV = "LEANIX_API_TOKEN"

    /**
     * A bearer access token for [endpoints].
     *
     * @param apiToken the technical user's API token
     */
    fun accessToken(
        endpoints: LeanIxEndpoints,
        apiToken: String,
        client: HttpClient = defaultClient(),
    ): String {
        require(apiToken.isNotBlank()) {
            "No LeanIX API token. Pass --api-token, or set $TOKEN_ENV. Create one by adding a " +
                "technical user in the workspace administration."
        }

        val credentials = Base64.getEncoder()
            .encodeToString("$BASIC_USER:$apiToken".toByteArray(Charsets.UTF_8))

        val request = HttpRequest.newBuilder(URI(endpoints.tokenUrl))
            .header("Authorization", "Basic $credentials")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .timeout(Duration.ofSeconds(30))
            .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
            .build()

        log.debug("Requesting an access token from {}", endpoints.tokenUrl)
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())

        require(response.statusCode() == 200) {
            "Token request to ${endpoints.tokenUrl} failed with HTTP ${response.statusCode()}: " +
                response.body().take(500) +
                if (response.statusCode() == 401) {
                    " — the API token was rejected. Check that it belongs to a technical user of " +
                        "this workspace and has not been revoked."
                } else ""
        }

        val body = Gson().fromJson(response.body(), JsonObject::class.java)
        return body?.get("access_token")?.asString
            ?: throw IllegalArgumentException(
                "The token endpoint returned no access_token. Response: ${response.body().take(500)}"
            )
    }

    /**
     * A client that follows redirects normally but does **not** follow them from HTTPS to HTTP.
     *
     * `NORMAL` is exactly that policy. It matters here because the request carries a credential, and
     * a downgrade to plaintext would put it on the wire.
     */
    fun defaultClient(): HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(20))
        .build()
}
