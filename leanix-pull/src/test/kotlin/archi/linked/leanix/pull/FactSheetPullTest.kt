package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pagination, retries and error handling, against a real HTTP server.
 *
 * The JDK's own `HttpServer`, so there is no new dependency and no mocking of the client: the paging
 * loop, the cursor handling and the retry policy are the parts most likely to be subtly wrong, and they
 * are only exercised by an actual request/response cycle.
 */
class FactSheetPullTest {

    private val gson = Gson()
    private val application = PullConfig.TypeSelection(name = "Application")
    private val config = PullConfig(pageSize = 2, types = listOf(application))

    /** Runs [block] against a server whose handler is [handle], and always shuts it down. */
    private fun withServer(handle: (HttpExchange, Int) -> Unit, block: (LeanIxEndpoints) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var calls = 0
        server.createContext("/graphql") { exchange ->
            calls++
            handle(exchange, calls)
        }
        server.start()
        try {
            val port = server.address.port
            block(
                LeanIxEndpoints(
                    tokenUrl = "http://127.0.0.1:$port/token",
                    graphQlUrl = "http://127.0.0.1:$port/graphql",
                    bookmarksUrl = "http://127.0.0.1:$port/bookmarks",
                    workspaceUrl = "http://127.0.0.1:$port/",
                ),
            )
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.respond(status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun HttpExchange.requestJson(): JsonObject =
        gson.fromJson(requestBody.readBytes().toString(Charsets.UTF_8), JsonObject::class.java)

    private fun page(ids: List<String>, hasNext: Boolean, cursor: String?, total: Int): String {
        val edges = ids.joinToString(",") {
            """{ "node": { "id": "$it", "type": "Application", "displayName": "$it" } }"""
        }
        return """
            { "data": { "allFactSheets": {
              "totalCount": $total,
              "pageInfo": { "hasNextPage": $hasNext, "endCursor": ${cursor?.let { "\"$it\"" } ?: "null"} },
              "edges": [$edges]
            } } }
        """.trimIndent()
    }

    @Test
    fun `pages are followed by cursor until the last one`() {
        val cursorsSeen = mutableListOf<String?>()

        withServer({ exchange, call ->
            val variables = exchange.requestJson().getAsJsonObject("variables")
            cursorsSeen += variables.get("after")?.takeIf { !it.isJsonNull }?.asString
            assertEquals(2, variables.get("first").asInt)

            when (call) {
                1 -> exchange.respond(200, page(listOf("a", "b"), hasNext = true, cursor = "c2", total = 5))
                2 -> exchange.respond(200, page(listOf("c", "d"), hasNext = true, cursor = "c3", total = 5))
                else -> exchange.respond(200, page(listOf("e"), hasNext = false, cursor = null, total = 5))
            }
        }) { endpoints ->
            val result = FactSheetPull(GraphQlClient(endpoints, "token"), config).run().single()

            assertEquals(listOf("a", "b", "c", "d", "e"), result.records.map { it.id })
            assertEquals(3, result.pages)
            assertEquals(5, result.totalCount)
            assertEquals(listOf(null, "c2", "c3"), cursorsSeen, "each page asks after the previous cursor")
        }
    }

    @Test
    fun `hasNextPage with no cursor ends the walk instead of looping`() {
        withServer({ exchange, _ ->
            // A server claiming another page but supplying no cursor would otherwise re-request page one
            // forever.
            exchange.respond(200, page(listOf("a"), hasNext = true, cursor = null, total = 1))
        }) { endpoints ->
            val result = FactSheetPull(GraphQlClient(endpoints, "token"), config).run().single()
            assertEquals(1, result.pages)
            assertEquals(listOf("a"), result.records.map { it.id })
        }
    }

    @Test
    fun `a fact sheet appearing on two pages is kept once`() {
        withServer({ exchange, call ->
            when (call) {
                1 -> exchange.respond(200, page(listOf("a", "b"), hasNext = true, cursor = "c2", total = 3))
                else -> exchange.respond(200, page(listOf("b", "c"), hasNext = false, cursor = null, total = 3))
            }
        }) { endpoints ->
            val result = FactSheetPull(GraphQlClient(endpoints, "token"), config).run().single()
            assertEquals(listOf("a", "b", "c"), result.records.map { it.id })
        }
    }

    @Test
    fun `a GraphQL error fails the pull instead of writing a partial export`() {
        withServer({ exchange, _ ->
            // HTTP 200 with an errors array is what a field the workspace does not have looks like.
            exchange.respond(
                200,
                """
                { "errors": [ { "message": "Cannot query field \"nope\" on type \"Application\"." } ],
                  "data": { "allFactSheets": null } }
                """.trimIndent(),
            )
        }) { endpoints ->
            val failure = runCatching {
                FactSheetPull(GraphQlClient(endpoints, "token"), config).run()
            }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
            assertTrue(failure.message!!.contains("Cannot query field"), "the API's own diagnosis is kept")
            assertTrue(failure.message!!.contains("print-query"), "and it says how to find the right name")
        }
    }

    @Test
    fun `a server error is retried and the pull continues`() {
        val retries = mutableListOf<String>()

        withServer({ exchange, call ->
            when (call) {
                1 -> exchange.respond(503, "temporarily unavailable")
                else -> exchange.respond(200, page(listOf("a"), hasNext = false, cursor = null, total = 1))
            }
        }) { endpoints ->
            val client = GraphQlClient(
                endpoints = endpoints,
                accessToken = "token",
                initialBackoff = Duration.ofMillis(10),
                onRetry = { retries += it },
            )
            val result = FactSheetPull(client, config).run().single()

            assertEquals(listOf("a"), result.records.map { it.id })
            assertEquals(1, retries.size, "the retry is announced, so a slow pull is not a silent one")
        }
    }

    @Test
    fun `an unauthorised response is not retried`() {
        var calls = 0
        withServer({ exchange, call ->
            calls = call
            exchange.respond(401, "unauthorized")
        }) { endpoints ->
            val failure = runCatching {
                FactSheetPull(GraphQlClient(endpoints, "token", initialBackoff = Duration.ofMillis(1)), config).run()
            }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
            assertTrue(failure.message!!.contains("rejected"))
            assertEquals(1, calls, "a rejected token will not become accepted by asking again")
        }
    }

    @Test
    fun `retries are exhausted with a message naming the last failure`() {
        withServer({ exchange, _ -> exchange.respond(500, "boom") }) { endpoints ->
            val client = GraphQlClient(
                endpoints = endpoints,
                accessToken = "token",
                maxAttempts = 2,
                initialBackoff = Duration.ofMillis(5),
            )
            val failure = runCatching { FactSheetPull(client, config).run() }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertTrue(failure.message!!.contains("2 attempts"))
            assertTrue(failure.message!!.contains("boom"))
        }
    }

    @Test
    fun `the bearer token is sent on every request`() {
        withServer({ exchange, _ ->
            assertEquals("Bearer secret-token", exchange.requestHeaders.getFirst("Authorization"))
            exchange.respond(200, page(listOf("a"), hasNext = false, cursor = null, total = 1))
        }) { endpoints ->
            FactSheetPull(GraphQlClient(endpoints, "secret-token"), config).run()
        }
    }
}
