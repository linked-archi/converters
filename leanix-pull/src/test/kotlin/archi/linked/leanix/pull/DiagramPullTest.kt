package archi.linked.leanix.pull

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Paging, permissions and what a diagram pull refuses to do quietly, against a real HTTP server.
 *
 * The JDK's own `HttpServer`, as [FactSheetPullTest] uses: the paging loop is the part most likely to be
 * subtly wrong, and it only exists in an actual request/response cycle.
 *
 * The scenario worth the most here is a **server that ignores the page parameter**. The bookmarks
 * collection's paging is not documented, so that is a live possibility rather than a hypothetical — and
 * the failure it would cause without a guard is an infinite loop, or worse, a plausible-looking partial
 * export that publishes a graph missing views for no visible reason.
 */
class DiagramPullTest {

    private val d1 = "d1000000-0000-4000-8000-000000000001"
    private val d2 = "d1000000-0000-4000-8000-000000000002"
    private val d3 = "d1000000-0000-4000-8000-000000000003"
    private val appId = "a1000000-0000-4000-8000-000000000001"

    /** Runs [block] against a server whose `/bookmarks` handler is [handle]. */
    private fun withServer(
        handle: (HttpExchange, Int) -> Unit,
        block: (LeanIxEndpoints) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var calls = 0
        server.createContext("/bookmarks") { exchange ->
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

    /** One bookmark, with a layout carrying [factSheetIds]. */
    private fun bookmark(id: String, name: String, vararg factSheetIds: String): String {
        val nodes = factSheetIds.joinToString(",") { """{ "id": "n-$it", "factSheetId": "$it" }""" }
        return """
            { "id": "$id", "name": "$name", "type": "VISUALIZER",
              "createdAt": "2026-01-02T10:00:00Z", "updatedAt": "2026-08-01T12:00:00Z",
              "user": { "email": "owner@example.org" },
              "predefined": false,
              "state": { "graph": { "nodes": [$nodes] }, "viewport": { "zoom": 1 } } }
        """.trimIndent()
    }

    private fun page(total: Int, vararg bookmarks: String): String =
        """{ "total": $total, "data": [${bookmarks.joinToString(",")}] }"""

    private fun pull(
        endpoints: LeanIxEndpoints,
        pageSize: Int = 2,
        retainState: Boolean = false,
        report: (String) -> Unit = {},
    ) = DiagramPull(
        client = PathfinderRestClient("token", initialBackoff = Duration.ofMillis(5)),
        endpoints = endpoints,
        pageSize = pageSize,
        retainState = retainState,
        report = report,
    ).pull()

    // ── The happy path ──────────────────────────────────────────────────────────

    @Test
    fun `a diagram becomes a record with its members and its metadata`() {
        withServer({ exchange, _ ->
            exchange.respond(200, page(1, bookmark(d1, "Payments landscape", appId)))
        }) { endpoints ->
            val diagram = pull(endpoints).single()

            assertEquals(d1, diagram.id)
            assertEquals("Payments landscape", diagram.name)
            assertEquals("VISUALIZER", diagram.bookmarkType)
            assertEquals(listOf(appId), diagram.factSheetIds)
            assertEquals("owner@example.org", diagram.ownerEmail)
            assertEquals(false, diagram.predefined)
            assertEquals("2026-08-01T12:00:00Z", diagram.updatedAt)
            assertTrue(
                diagram.url!!.endsWith("/diagrams/$d1"),
                "a view a reader can open is what makes the graph checkable against its source: ${diagram.url}",
            )
        }
    }

    @Test
    fun `the request names the bookmark type, so saved searches are not swept in`() {
        val queries = mutableListOf<String>()
        withServer({ exchange, _ ->
            queries += exchange.requestURI.query ?: ""
            exchange.respond(200, page(1, bookmark(d1, "One", appId)))
        }) { endpoints ->
            pull(endpoints)
        }

        assertTrue(queries.single().contains("bookmarkType=VISUALIZER"), queries.toString())
    }

    @Test
    fun `the bearer token is sent`() {
        withServer({ exchange, _ ->
            assertEquals("Bearer token", exchange.requestHeaders.getFirst("Authorization"))
            exchange.respond(200, page(1, bookmark(d1, "One", appId)))
        }) { endpoints ->
            pull(endpoints)
        }
    }

    // ── State retention ─────────────────────────────────────────────────────────

    @Test
    fun `the layout blob is dropped by default and kept when asked for`() {
        withServer({ exchange, _ ->
            exchange.respond(200, page(1, bookmark(d1, "One", appId)))
        }) { endpoints ->
            // Off by default: a layout changes whenever somebody nudges a box, so a committed export
            // full of coordinates stops being reviewable as a diff.
            assertNull(pull(endpoints).single().state)
            assertNotNull(pull(endpoints, retainState = true).single().state)
        }
    }

    @Test
    fun `coverage records how the members were found, and what was skipped`() {
        withServer({ exchange, _ ->
            exchange.respond(200, page(1, bookmark(d1, "One", appId)))
        }) { endpoints ->
            val coverage = pull(endpoints).single().stateCoverage!!

            assertEquals(1, coverage.factSheetIdsFound)
            assertEquals(listOf("factSheetId"), coverage.recognisedKeys)
            assertEquals(
                listOf("viewport"), coverage.unrecognisedTopLevelKeys,
                "the viewport contributed nothing, which is correct and still worth recording",
            )
        }
    }

    @Test
    fun `a diagram whose layout yielded nothing is reported per diagram`() {
        val reported = mutableListOf<String>()
        withServer({ exchange, _ ->
            exchange.respond(
                200,
                page(1, """{ "id": "$d1", "name": "Sketch", "state": { "shapes": [ { "kind": "box" } ] } }"""),
            )
        }) { endpoints ->
            val diagram = pull(endpoints, report = { reported += it }).single()

            assertTrue(diagram.factSheetIds.isEmpty())
            val message = reported.single()
            assertTrue(message.contains("Sketch"), message)
            assertTrue(
                message.contains("shapes"),
                "naming the keys it did see is the only way anyone can tell an empty canvas from a " +
                    "layout format that moved: $message",
            )
            assertTrue(message.contains("--retain-state"), message)
        }
    }

    // ── Paging ──────────────────────────────────────────────────────────────────

    @Test
    fun `pages are followed until the declared total is reached`() {
        val pagesAsked = mutableListOf<String>()
        withServer({ exchange, call ->
            exchange.requestURI.query
                ?.split("&")?.firstOrNull { it.startsWith("page=") }?.removePrefix("page=")
                ?.let { pagesAsked += it }
            when (call) {
                1 -> exchange.respond(200, page(3, bookmark(d1, "One", appId), bookmark(d2, "Two", appId)))
                else -> exchange.respond(200, page(3, bookmark(d3, "Three", appId)))
            }
        }) { endpoints ->
            val diagrams = pull(endpoints)

            assertEquals(listOf(d1, d2, d3), diagrams.map { it.id })
            assertEquals(listOf("0", "1"), pagesAsked, "pages are zero-based and asked for in order")
        }
    }

    @Test
    fun `a server that ignores the page parameter is stopped rather than looped`() {
        var calls = 0
        val reported = mutableListOf<String>()
        withServer({ exchange, call ->
            calls = call
            // Always page one, whatever was asked. Undocumented paging makes this a live possibility,
            // and without the duplicate-id guard this would never terminate.
            exchange.respond(200, page(99, bookmark(d1, "One", appId), bookmark(d2, "Two", appId)))
        }) { endpoints ->
            val diagrams = pull(endpoints, report = { reported += it })

            assertEquals(listOf(d1, d2), diagrams.map { it.id }, "each diagram once, not ninety-nine times")
            assertTrue(calls <= 3, "the loop stopped as soon as a page repeated; it made $calls calls")
            val short = reported.single { it.contains("but 2 were read") }
            assertTrue(
                short.contains("incomplete"),
                "a partial export is worse than a failed pull, so it says so: $short",
            )
        }
    }

    @Test
    fun `a short final page ends the walk`() {
        var calls = 0
        withServer({ exchange, call ->
            calls = call
            exchange.respond(200, page(1, bookmark(d1, "One", appId)))
        }) { endpoints ->
            assertEquals(1, pull(endpoints).size)
            assertEquals(1, calls, "one page shorter than the page size is the last one")
        }
    }

    @Test
    fun `an empty collection is not an error`() {
        withServer({ exchange, _ -> exchange.respond(200, """{ "total": 0, "data": [] }""") }) { endpoints ->
            assertTrue(pull(endpoints).isEmpty())
        }
    }

    // ── Failures ────────────────────────────────────────────────────────────────

    @Test
    fun `a forbidden response says that bookmark access is permissioned separately`() {
        withServer({ exchange, _ -> exchange.respond(403, "forbidden") }) { endpoints ->
            val failure = runCatching { pull(endpoints) }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
            assertTrue(
                failure.message!!.contains("granted separately"),
                "the likely cause here, not a rarity: a token that pulls the inventory can still be " +
                    "refused diagrams. Got: ${failure.message}",
            )
        }
    }

    @Test
    fun `a server error is retried and the pull continues`() {
        val retries = mutableListOf<String>()
        withServer({ exchange, call ->
            when (call) {
                1 -> exchange.respond(503, "unavailable")
                else -> exchange.respond(200, page(1, bookmark(d1, "One", appId)))
            }
        }) { endpoints ->
            val diagrams = DiagramPull(
                client = PathfinderRestClient(
                    "token",
                    initialBackoff = Duration.ofMillis(5),
                    onRetry = { retries += it },
                ),
                endpoints = endpoints,
            ).pull()

            assertEquals(1, diagrams.size)
            assertEquals(1, retries.size, "announced, so a slow pull is not a silent one")
        }
    }

    @Test
    fun `a bookmark with no id is skipped rather than mint a nameless view`() {
        withServer({ exchange, _ ->
            exchange.respond(200, page(2, """{ "name": "Nameless" }""", bookmark(d1, "One", appId)))
        }) { endpoints ->
            assertEquals(listOf(d1), pull(endpoints).map { it.id })
        }
    }
}
