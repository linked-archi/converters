package archi.linked.backstage.pull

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
import java.util.Base64

/**
 * Reads one file from a GitLab repository at a ref.
 *
 * Uses the repository files API, `GET /projects/:id/repository/files/:file_path?ref=…`, which returns
 * the content together with the commit it came from — and that pairing is the whole reason a pull
 * exists. Cloning would fetch the content and lose the association unless every clone were kept.
 *
 * Retries 429 and 5xx with exponential backoff, as `GraphQlClient` does: a pull is one request per
 * source and a transient failure forty repositories in should not discard the work.
 */
class GitLabFileClient(
    private val baseUrl: String,
    private val token: String?,
    private val client: HttpClient = defaultClient(),
    /** Attempts per request, including the first. */
    private val maxAttempts: Int = 4,
    /** Delay before the second attempt; doubled for each one after. */
    private val initialBackoff: Duration = Duration.ofSeconds(2),
    /** Where retries and best-effort metadata losses announce themselves, so a slow or thinner pull is visible. */
    private val onRetry: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(GitLabFileClient::class.java)
    private val gson = Gson()
    private val metadataByCommit = mutableMapOf<String, CommitMetadata?>()

    /**
     * What a fetch returns: the content, where it came from, and the optional facts about that commit.
     *
     * @property commit the commit that last modified the file — GitLab's `last_commit_id`, not
     *   `commit_id`. `commit_id` is the head of the ref, which moves on every unrelated push to the
     *   repository; recording it would rewrite the source map, and every provenance IRI derived from
     *   it, on a pull where no catalog descriptor had changed. `last_commit_id` moves when the file
     *   does, which is what "the commit this content is from" means.
     * @property committedAt the commit time from GitLab's commit resource, when enrichment succeeded
     * @property authorName the git author's display name, when enrichment succeeded
     * @property authorEmail the git author's address — the stable identity key — when enrichment succeeded
     */
    data class Fetched(
        val content: String,
        val commit: String,
        val contentSha256: String?,
        val filePath: String,
        val ref: String,
        val committedAt: String? = null,
        val authorName: String? = null,
        val authorEmail: String? = null,
    )

    private data class CommitMetadata(
        val committedAt: String?,
        val authorName: String?,
        val authorEmail: String?,
    )

    /**
     * [path] in [repoUrl] at [ref], or null when the repository has no such file.
     *
     * Null rather than a failure for 404 alone: a repository that has not adopted Backstage yet is the
     * ordinary case in a partial rollout, and a pull over forty repositories should report the twelve
     * without a descriptor and write the twenty-eight that have one. Every other status fails the run.
     *
     * Commit-author enrichment is different: the file and its SHA are already known, and author name,
     * address and time are optional source-map facts. A failed enrichment warns and returns the file
     * rather than turning a valid descriptor into a missing one.
     *
     * @throws IllegalArgumentException on 401 or 403 from the file endpoint — a rejected token is a
     *   condition for the operator to fix, and treating it as "no descriptor" would silently shrink the
     *   catalog.
     */
    fun fetch(repoUrl: String, path: String, ref: String): Fetched? {
        val project = projectPath(repoUrl)
        val url = "${baseUrl.trimEnd('/')}/api/v4/projects/${encode(project)}" +
            "/repository/files/${encode(path)}?ref=${encode(ref)}"

        var backoff = initialBackoff
        var lastFailure = ""

        repeat(maxAttempts) { attempt ->
            val response = client.send(request(url), HttpResponse.BodyHandlers.ofString())
            when (val status = response.statusCode()) {
                200 -> {
                    val fetched = decode(response.body(), repoUrl, path, url)
                    val metadata = commitMetadata(project, fetched.commit, repoUrl, path)
                    return fetched.copy(
                        committedAt = metadata?.committedAt,
                        authorName = metadata?.authorName,
                        authorEmail = metadata?.authorEmail,
                    )
                }
                404 -> return null
                401, 403 -> throw IllegalArgumentException(
                    "GitLab rejected the request for $path in $repoUrl with HTTP $status. The token " +
                        "was refused or lacks read_repository on that project" +
                        (if (token == null) " — this run sent no token (--anonymous)." else ".")
                )
                else -> {
                    lastFailure = "HTTP $status: ${response.body().take(500)}"
                    require(status == 429 || status >= 500) {
                        "Reading $path from $repoUrl failed with $lastFailure"
                    }
                    if (attempt < maxAttempts - 1) {
                        announceRetry(status, path, repoUrl, attempt, backoff)
                        Thread.sleep(backoff.toMillis())
                        backoff = backoff.multipliedBy(2)
                    }
                }
            }
        }
        throw IllegalArgumentException(
            "Reading $path from $repoUrl still failing after $maxAttempts attempts. " +
                "Last failure — $lastFailure"
        )
    }

    /**
     * Optional author/time enrichment for one commit, cached because many descriptors can share it.
     *
     * A metadata failure is not a file failure. It leaves the three optional values null and announces
     * the loss once for that commit; required provenance — repository, path, SHA and bytes — survives.
     */
    private fun commitMetadata(project: String, commit: String, repoUrl: String, path: String): CommitMetadata? {
        val key = "$project@$commit"
        if (metadataByCommit.containsKey(key)) return metadataByCommit[key]

        val url = "${baseUrl.trimEnd('/')}/api/v4/projects/${encode(project)}" +
            "/repository/commits/${encode(commit)}"
        var backoff = initialBackoff
        var lastFailure = ""

        try {
            repeat(maxAttempts) { attempt ->
                val response = client.send(request(url), HttpResponse.BodyHandlers.ofString())
                val status = response.statusCode()
                if (status == 200) {
                    val metadata = decodeCommit(response.body(), url)
                    metadataByCommit[key] = metadata
                    return metadata
                }

                lastFailure = "HTTP $status: ${response.body().take(500)}"
                if ((status == 429 || status >= 500) && attempt < maxAttempts - 1) {
                    announceRetry(status, "commit $commit for $path", repoUrl, attempt, backoff)
                    Thread.sleep(backoff.toMillis())
                    backoff = backoff.multipliedBy(2)
                } else {
                    return metadataUnavailable(key, commit, repoUrl, path, lastFailure)
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while reading commit $commit from $repoUrl", e)
        } catch (e: Exception) {
            return metadataUnavailable(
                key, commit, repoUrl, path,
                e.message ?: e::class.simpleName.orEmpty(),
            )
        }
        return metadataUnavailable(key, commit, repoUrl, path, lastFailure)
    }

    private fun decodeCommit(body: String, url: String): CommitMetadata {
        val json = gson.fromJson(body, JsonObject::class.java)
            ?: throw IllegalArgumentException("GitLab returned a body that is not JSON for $url")
        fun string(field: String): String? =
            json.get(field)?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() }
        return CommitMetadata(
            committedAt = string("committed_date"),
            authorName = string("author_name"),
            authorEmail = string("author_email"),
        )
    }

    private fun metadataUnavailable(
        key: String,
        commit: String,
        repoUrl: String,
        path: String,
        failure: String,
    ): CommitMetadata? {
        val message = "Read $path from $repoUrl at $commit, but could not enrich that commit's " +
            "author/time metadata ($failure). The descriptor and required source identity are kept."
        log.warn(message)
        onRetry(message)
        metadataByCommit[key] = null
        return null
    }

    private fun request(url: String): HttpRequest {
        val builder = HttpRequest.newBuilder(URI(url))
            .header("Accept", "application/json")
            .timeout(Duration.ofSeconds(60))
            .GET()
        token?.let { builder.header("PRIVATE-TOKEN", it) }
        return builder.build()
    }

    private fun announceRetry(status: Int, subject: String, repoUrl: String, attempt: Int, backoff: Duration) {
        val message = "GitLab returned HTTP $status for $subject in $repoUrl; retrying " +
            "in ${backoff.toSeconds()}s (attempt ${attempt + 2} of $maxAttempts)."
        log.warn(message)
        onRetry(message)
    }

    private fun decode(body: String, repoUrl: String, path: String, url: String): Fetched {
        val json = gson.fromJson(body, JsonObject::class.java)
            ?: throw IllegalArgumentException("GitLab returned a body that is not JSON for $url")

        fun string(field: String): String? =
            json.get(field)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }

        val encoded = string("content")
            ?: throw IllegalArgumentException("GitLab returned no content for $path in $repoUrl")
        val encoding = string("encoding") ?: "base64"
        require(encoding == "base64") {
            "GitLab returned $path in $repoUrl with encoding '$encoding'; this reads base64, which is " +
                "what the repository files API documents."
        }
        // `last_commit_id` first — see [Fetched.commit]. `commit_id` is accepted as a fallback only so
        // a self-hosted instance that omits the former still yields a usable, if noisier, map.
        val commit = string("last_commit_id") ?: string("commit_id")
            ?: throw IllegalArgumentException(
                "GitLab returned neither last_commit_id nor commit_id for $path in $repoUrl, so this " +
                    "pull cannot say which commit the content is from — which is the fact it exists " +
                    "to record."
            )
        return Fetched(
            content = String(Base64.getMimeDecoder().decode(encoded), StandardCharsets.UTF_8),
            commit = commit,
            contentSha256 = string("content_sha256"),
            filePath = string("file_path") ?: path,
            ref = string("ref") ?: SourcesManifest.DEFAULT_REF,
        )
    }

    companion object {

        /** A 10-second connect timeout, and redirects followed as `LeanIxAuth` does. */
        fun defaultClient(): HttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

        /**
         * The project path inside a repository URL: `https://git.example.org/group/sub/app` → `group/sub/app`.
         *
         * A trailing `.git` and a leading `/` are stripped, so a manifest may paste whatever the forge
         * offered to copy.
         */
        fun projectPath(repoUrl: String): String {
            val trimmed = repoUrl.trim()
            val hasScheme = trimmed.startsWith("https://") || trimmed.startsWith("http://")
            val authority = trimmed
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("git@")
            // Where the host ends depends on whether a scheme was written, because the two forms use
            // ':' for different things. With a scheme, `host:8443/group/app` — the colon is a port and
            // the path starts at the slash. Without one, `host:group/app` — the colon starts the path.
            // Splitting on whichever comes first would read the port as the project path; splitting on
            // '/' unconditionally would reduce `git@host:group/app` to `app`.
            val hostEnd = if (hasScheme) {
                authority.indexOf('/').takeIf { it >= 0 } ?: authority.length
            } else {
                listOf(authority.indexOf(':'), authority.indexOf('/'))
                    .filter { it >= 0 }
                    .minOrNull() ?: authority.length
            }
            val cleaned = authority.drop(hostEnd + 1).trim('/').removeSuffix(".git")
            require(cleaned.isNotEmpty()) {
                "'$repoUrl' names no project path. Write the repository as " +
                    "https://git.example.org/group/project."
            }
            return cleaned
        }

        /**
         * The host part of a repository URL, as a base URL for the API.
         *
         * A port is kept where the URL had a scheme and dropped where it did not, because those are
         * two different colons: `https://git.example.org:8443/g/a` names a port, and
         * `git@git.example.org:group/app` uses the colon to start the path. Stripping at the first
         * colon either way would silently send every request for a self-hosted instance to port 443.
         */
        fun instanceUrl(repoUrl: String): String {
            val trimmed = repoUrl.trim()
            val hasScheme = trimmed.startsWith("https://") || trimmed.startsWith("http://")
            val scheme = if (trimmed.startsWith("http://")) "http://" else "https://"
            val authority = trimmed
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("git@")
                .substringBefore('/')
            val host = if (hasScheme) authority else authority.substringBefore(':')
            require(host.isNotEmpty()) { "'$repoUrl' names no host." }
            return "$scheme$host"
        }

        /** Percent-encoding for a path segment, which is what the API wants for a project or a file. */
        private fun encode(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
    }
}
