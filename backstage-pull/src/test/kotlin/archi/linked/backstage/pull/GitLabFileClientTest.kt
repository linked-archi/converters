package archi.linked.backstage.pull

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Reading one file at one ref, against a stub forge.
 *
 * A real HTTP server rather than a mocked client: what is under test is the request this builds — the
 * percent-encoded project path, ref and commit, the token header — and a mock accepting any URL would
 * verify none of it.
 */
class GitLabFileClientTest {

    private lateinit var server: HttpServer
    private val requests = mutableListOf<String>()
    private val headers = mutableListOf<String?>()
    private var respond: (String) -> Pair<Int, String> = { 200 to "" }

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests += exchange.requestURI.toString()
            headers += exchange.requestHeaders.getFirst("PRIVATE-TOKEN")
            val (status, body) = respond(exchange.requestURI.toString())
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun baseUrl() = "http://127.0.0.1:${server.address.port}"

    private fun client(token: String? = "tok") = GitLabFileClient(
        baseUrl(), token,
        initialBackoff = Duration.ofMillis(1),
    )

    private fun fileResponse(
        content: String = "kind: Component\n",
        lastCommit: String? = LAST_COMMIT,
        commitId: String? = REF_HEAD,
        sha256: String? = "4c294617b60715c1d218e61164a3abd4808a4284cbc30e6728a01ad9aada4481",
        filePath: String = "catalog-info.yaml",
    ): String = buildString {
        append("{\"file_name\":\"catalog-info.yaml\",\"file_path\":\"$filePath\",")
        append("\"encoding\":\"base64\",\"ref\":\"main\",")
        append("\"content\":\"${Base64.getEncoder().encodeToString(content.toByteArray())}\"")
        sha256?.let { append(",\"content_sha256\":\"$it\"") }
        commitId?.let { append(",\"commit_id\":\"$it\"") }
        lastCommit?.let { append(",\"last_commit_id\":\"$it\"") }
        append("}")
    }

    private fun commitResponse(
        name: String? = "A. Author",
        email: String? = "author@example.org",
        committedAt: String? = "2026-08-21T09:12:33.000+00:00",
    ): String = buildString {
        append("{")
        val fields = listOfNotNull(
            name?.let { "\"author_name\":\"$it\"" },
            email?.let { "\"author_email\":\"$it\"" },
            committedAt?.let { "\"committed_date\":\"$it\"" },
        )
        append(fields.joinToString(","))
        append("}")
    }

    private fun success(uri: String, file: String = fileResponse(), commit: String = commitResponse()) =
        if ("/repository/commits/" in uri) 200 to commit else 200 to file

    // ── The requests ────────────────────────────────────────────────────────

    @Test
    fun `the project, file and commit are percent-encoded, and the ref is a parameter`() {
        respond = { success(it) }
        client().fetch("https://git.example.org/group/sub/app", "catalog/catalog-info.yaml", "main")

        assertEquals(
            listOf(
                "/api/v4/projects/group%2Fsub%2Fapp/repository/files/catalog%2Fcatalog-info.yaml?ref=main",
                "/api/v4/projects/group%2Fsub%2Fapp/repository/commits/$LAST_COMMIT",
            ),
            requests,
        )
    }

    @Test
    fun `the token travels as a header on both requests, never in a URL`() {
        respond = { success(it) }
        client(token = "secret-value").fetch("https://git.example.org/g/a", "catalog-info.yaml", "HEAD")

        assertEquals(listOf<String?>("secret-value", "secret-value"), headers)
        assertTrue(requests.none { it.contains("secret-value") }, "a token in a URL reaches access logs")
    }

    @Test
    fun `an anonymous run sends no token header`() {
        respond = { success(it) }
        client(token = null).fetch("https://git.example.org/g/a", "catalog-info.yaml", "HEAD")
        assertTrue(headers.all { it == null })
    }

    // ── The response ────────────────────────────────────────────────────────

    @Test
    fun `content and stable author identity are returned for the commit that last modified the file`() {
        respond = { uri ->
            success(uri, file = fileResponse(content = "kind: Component\nmetadata:\n  name: a\n"))
        }
        val fetched = client().fetch("https://git.example.org/g/a", "catalog-info.yaml", "main")!!

        assertEquals("kind: Component\nmetadata:\n  name: a\n", fetched.content)
        // last_commit_id, not commit_id. The ref head moves on every unrelated push, so recording it
        // would rewrite the source map — and every provenance IRI derived from it — on a pull where
        // no descriptor had changed.
        assertEquals(LAST_COMMIT, fetched.commit)
        assertEquals(
            "4c294617b60715c1d218e61164a3abd4808a4284cbc30e6728a01ad9aada4481",
            fetched.contentSha256,
        )
        assertEquals("A. Author", fetched.authorName)
        assertEquals("author@example.org", fetched.authorEmail)
        assertEquals("2026-08-21T09:12:33.000+00:00", fetched.committedAt)
        assertTrue(requests.last().endsWith("/repository/commits/$LAST_COMMIT"))
    }

    @Test
    fun `commit_id is accepted only when last_commit_id is absent`() {
        respond = { success(it, file = fileResponse(lastCommit = null)) }
        val fetched = client().fetch("https://git.example.org/g/a", "catalog-info.yaml", "main")!!
        assertEquals(REF_HEAD, fetched.commit)
        assertTrue(requests.last().endsWith("/repository/commits/$REF_HEAD"))
    }

    @Test
    fun `a response with no commit at all fails before metadata, since that is what a pull records`() {
        respond = { success(it, file = fileResponse(lastCommit = null, commitId = null)) }
        val error = assertFailsWith<IllegalArgumentException> {
            client().fetch("https://git.example.org/g/a", "catalog-info.yaml", "main")
        }
        assertTrue(error.message!!.contains("cannot say which commit"), error.message)
        assertEquals(1, requests.size)
    }

    @Test
    fun `partial commit metadata preserves each field independently`() {
        respond = { success(it, commit = commitResponse(email = null, committedAt = null)) }
        val fetched = client().fetch("https://git.example.org/g/a", "catalog-info.yaml", "main")!!
        assertEquals("A. Author", fetched.authorName)
        assertNull(fetched.authorEmail)
        assertNull(fetched.committedAt)
    }

    @Test
    fun `commit metadata failure warns but keeps the fetched descriptor and required provenance`() {
        respond = { uri ->
            if ("/repository/commits/" in uri) 403 to "{\"message\":\"forbidden\"}"
            else 200 to fileResponse()
        }
        val warnings = mutableListOf<String>()
        val fetched = GitLabFileClient(
            baseUrl(), "tok",
            initialBackoff = Duration.ofMillis(1),
            onRetry = { warnings += it },
        ).fetch("https://git.example.org/g/a", "catalog-info.yaml", "main")

        assertNotNull(fetched)
        assertEquals(LAST_COMMIT, fetched.commit)
        assertEquals("kind: Component\n", fetched.content)
        assertNull(fetched.authorName)
        assertNull(fetched.authorEmail)
        assertNull(fetched.committedAt)
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("descriptor and required source identity are kept"))
    }

    @Test
    fun `commit metadata is fetched once when several files share one commit`() {
        respond = { uri ->
            if ("/repository/commits/" in uri) 200 to commitResponse()
            else 200 to fileResponse(filePath = uri.substringAfter("/repository/files/").substringBefore('?'))
        }
        val client = client()
        client.fetch("https://git.example.org/g/a", "catalog/a.yaml", "main")
        client.fetch("https://git.example.org/g/a", "catalog/b.yaml", "main")

        assertEquals(1, requests.count { "/repository/commits/" in it })
        assertEquals(2, requests.count { "/repository/files/" in it })
    }

    // ── File statuses ───────────────────────────────────────────────────────

    @Test
    fun `404 is no descriptor rather than a failure`() {
        respond = { 404 to "{\"message\":\"404 File Not Found\"}" }
        assertNull(client().fetch("https://git.example.org/g/a", "catalog-info.yaml", "main"))
        assertEquals(1, requests.size)
    }

    @Test
    fun `401 and 403 fail, since a rejected token would otherwise shrink the catalog silently`() {
        for (status in listOf(401, 403)) {
            requests.clear()
            respond = { status to "{\"message\":\"unauthorized\"}" }
            val error = assertFailsWith<IllegalArgumentException> {
                client().fetch("https://git.example.org/g/a", "catalog-info.yaml", "main")
            }
            assertTrue(error.message!!.contains("HTTP $status"), error.message)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `a retryable file status is retried and then enriched`() {
        var fileCalls = 0
        respond = { uri ->
            if ("/repository/commits/" in uri) 200 to commitResponse()
            else {
                fileCalls++
                if (fileCalls == 1) 503 to "unavailable" else 200 to fileResponse()
            }
        }
        val retries = mutableListOf<String>()
        val fetched = GitLabFileClient(
            baseUrl(), "tok",
            initialBackoff = Duration.ofMillis(1),
            onRetry = { retries += it },
        ).fetch("https://git.example.org/g/a", "catalog-info.yaml", "main")

        assertEquals(2, fileCalls)
        assertEquals(1, requests.count { "/repository/commits/" in it })
        assertEquals(1, retries.size, "a slow pull should not look like a hung one")
        assertNotNull(fetched)
        assertEquals("author@example.org", fetched.authorEmail)
    }

    @Test
    fun `a non-retryable file failure is reported rather than retried`() {
        respond = { 400 to "{\"message\":\"bad ref\"}" }
        val error = assertFailsWith<IllegalArgumentException> {
            client().fetch("https://git.example.org/g/a", "catalog-info.yaml", "no-such-ref")
        }
        assertTrue(error.message!!.contains("HTTP 400"), error.message)
        assertEquals(1, requests.size, "400 is the answer, not a hiccup")
    }

    // ── URL parsing ─────────────────────────────────────────────────────────

    @Test
    fun `a project path is read out of whatever form the forge offered to copy`() {
        assertEquals("group/app", GitLabFileClient.projectPath("https://git.example.org/group/app"))
        assertEquals("group/app", GitLabFileClient.projectPath("https://git.example.org/group/app.git"))
        assertEquals("group/app", GitLabFileClient.projectPath("https://git.example.org/group/app/"))
        assertEquals("group/sub/app", GitLabFileClient.projectPath("https://git.example.org/group/sub/app"))
        assertEquals("group/app", GitLabFileClient.projectPath("git@git.example.org:group/app.git"))
    }

    @Test
    fun `a port is not mistaken for the start of the project path`() {
        assertEquals("group/app", GitLabFileClient.projectPath("https://git.example.org:8443/group/app"))
        assertEquals("group/app", GitLabFileClient.projectPath("http://127.0.0.1:8731/group/app"))
        assertEquals("group/app", GitLabFileClient.projectPath("git@git.example.org:group/app"))
    }

    @Test
    fun `an instance url is the host, keeping the scheme it was written with`() {
        assertEquals("https://git.example.org", GitLabFileClient.instanceUrl("https://git.example.org/g/a"))
        assertEquals("http://localhost", GitLabFileClient.instanceUrl("http://localhost/g/a"))
    }

    @Test
    fun `a port survives, and an SSH colon does not become one`() {
        assertEquals(
            "https://git.example.org:8443",
            GitLabFileClient.instanceUrl("https://git.example.org:8443/g/a"),
        )
        assertEquals(
            "https://git.example.org",
            GitLabFileClient.instanceUrl("git@git.example.org:group/app.git"),
        )
    }

    @Test
    fun `a repository url with no project path is refused`() {
        assertFailsWith<IllegalArgumentException> {
            GitLabFileClient.projectPath("https://git.example.org")
        }
    }

    companion object {
        private const val LAST_COMMIT = "570e7b2abdd848b95f2f578043fc23bd6f6fd24d"
        private const val REF_HEAD = "d5a3ff139356ce33e37e73add446f16869741b50"
    }
}
