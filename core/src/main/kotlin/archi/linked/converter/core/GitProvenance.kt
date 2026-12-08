package archi.linked.converter.core

import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.TimeUnit

/**
 * Finds the commit a source file was read at.
 *
 * GitLab and GitHub Actions supply the source and build URLs. A local checkout supplies its commit
 * information through `git`.
 *
 * The forge's URL shapes live here and nowhere else, so [ConversionProvenance] stays free of them.
 *
 * See [ADR 0008](../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md).
 */
object GitProvenance {

    private fun isGitHub(projectUrl: String): Boolean =
        runCatching { URI(projectUrl).host.equals("github.com", ignoreCase = true) }.getOrDefault(false)

    private fun webPrefix(projectUrl: String, github: Boolean): String =
        projectUrl.trimEnd('/') + if (github) "/" else "/-/"

    internal fun commitUrl(projectUrl: String, sha: String): String =
        "${webPrefix(projectUrl, isGitHub(projectUrl))}commit/$sha"

    private fun githubProject(env: Map<String, String>): String? {
        if (env["GITHUB_ACTIONS"] != "true") return null
        val server = env["GITHUB_SERVER_URL"]?.takeIf { it.isNotBlank() } ?: return null
        val repository = env["GITHUB_REPOSITORY"]?.takeIf { it.isNotBlank() } ?: return null
        return "${server.trimEnd('/')}/$repository"
    }

    /** Runs a git command in [dir], returning its trimmed output, or null when it fails. */
    private fun git(dir: File, vararg args: String): String? =
        try {
            val process = ProcessBuilder(listOf("git") + args)
                .directory(dir)
                .redirectErrorStream(false)
                .start()
            val output = process.inputStream.bufferedReader().readText().trim()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                null
            } else if (process.exitValue() != 0 || output.isEmpty()) {
                null
            } else {
                output
            }
        } catch (_: Exception) {
            // No git on PATH, not a repository, or no permission to run it. All mean the same thing
            // here: this run cannot state a commit, so it says nothing rather than guessing.
            null
        }

    /**
     * The commit [inputFile] was read at, or null when neither CI nor git can say.
     *
     * @param env the environment to read, injected so this is testable without a pipeline
     * @param runGit the git runner, injected so this is testable without a repository
     */
    fun detect(
        inputFile: File,
        env: Map<String, String> = System.getenv(),
        runGit: (File, Array<out String>) -> String? = { dir, args -> git(dir, *args) },
    ): ConversionProvenance.SourceCommit? {
        val searchDir = (inputFile.absoluteFile.parentFile ?: inputFile.absoluteFile)

        val gitLabSha = env["CI_COMMIT_SHA"]?.takeIf { it.isNotBlank() }
        val localSha = if (gitLabSha == null) runGit(searchDir, arrayOf("rev-parse", "HEAD")) else null
        val githubProject = githubProject(env)
        val githubSha = env["GITHUB_SHA"]?.takeIf { githubProject != null && it.isNotBlank() }
        val sha = gitLabSha ?: localSha ?: githubSha ?: return null
        // A workflow can check out a different revision or repository. Link the workflow's
        // repository only when its advertised revision agrees with the checkout.
        val githubRun = gitLabSha == null && githubSha == sha
        val projectUrl = if (githubRun) githubProject else
            env["CI_PROJECT_URL"]?.takeIf { it.isNotBlank() }?.trimEnd('/')
        val prefix = projectUrl?.let { webPrefix(it, githubRun || isGitHub(it)) }

        val root = env["CI_PROJECT_DIR"]?.takeIf { !githubRun && it.isNotBlank() }
            ?: runGit(searchDir, arrayOf("rev-parse", "--show-toplevel"))
            ?: env["GITHUB_WORKSPACE"]?.takeIf { githubRun && it.isNotBlank() }

        val committedAt = env["CI_COMMIT_TIMESTAMP"]?.takeIf { it.isNotBlank() }
            ?: runGit(searchDir, arrayOf("log", "-1", "--format=%cI"))

        // `CI_COMMIT_AUTHOR` is `Name <email>`; the local fallbacks are asked for the two halves
        // separately. The address is read rather than discarded because it is what makes one person one
        // node across renames — see `ConversionProvenance.Nodes.person`.
        val rawAuthor = env["CI_COMMIT_AUTHOR"]?.takeIf { it.isNotBlank() }
        val author = authorName(rawAuthor ?: runGit(searchDir, arrayOf("log", "-1", "--format=%an")))
        val authorAddress = authorEmail(rawAuthor)
            ?: runGit(searchDir, arrayOf("log", "-1", "--format=%ae"))?.trim()?.takeIf { it.isNotEmpty() }

        // No path and no blob URL here. [inputFile] located the repository; it is not the only file
        // the run converts, and a run resolves this once. Storing its path on a per-run record is
        // what made every source entity of a multi-file model report the same file. Per-file facts
        // come from [locate].
        return ConversionProvenance.SourceCommit(
            sha = sha,
            committedAt = committedAt,
            authorName = author,
            authorEmail = authorAddress,
            commitUrl = prefix?.let { "${it}commit/$sha" },
            repoRoot = root,
            projectUrl = projectUrl,
            blobBaseUrl = prefix?.let { "${it}blob/$sha/" },
        )
    }

    /**
     * Where [file] sits in the repository described by [commit].
     *
     * Called once per source file, unlike [detect], which is called once per run. Everything a
     * [ConversionProvenance.SourceRef] holds varies per file, and everything a
     * [ConversionProvenance.SourceCommit] holds does not.
     *
     * A blob URL is emitted only when the forge is known **and** the commit tracks the path. The
     * second condition is the one worth having: a pipeline that pulls its inputs into a gitignored
     * working tree and converts them there produces paths that have never existed at any commit, so
     * composing a URL from the recorded sha yields a link that 404s by construction rather than one
     * that has gone stale. Checking costs one `git ls-files` and makes the situation self-reporting.
     *
     * @param commit the run's commit, or null when it has none — then only the file name is known
     * @param runGit the git runner, injected so this is testable without a repository
     */
    fun locate(
        file: File,
        commit: ConversionProvenance.SourceCommit?,
        runGit: (File, Array<out String>) -> String? = { dir, args -> git(dir, *args) },
    ): ConversionProvenance.SourceRef {
        val name = file.name
        // Either no commit, or one whose repository could not be located, or a file lying outside it.
        // All three mean the same thing: this run can name the file and cannot place it, so it says
        // the name and claims no path rather than passing a bare name off as a repository path.
        val root = commit?.repoRoot?.let(::File) ?: return ConversionProvenance.SourceRef(name)
        val path = repoRelativePath(file, root) ?: return ConversionProvenance.SourceRef(name)

        val projectUrl = commit.projectUrl
        val blobBaseUrl = commit.blobBaseUrl ?: projectUrl?.let {
            "${webPrefix(it, isGitHub(it))}blob/${commit.sha}/"
        }
        return ConversionProvenance.SourceRef(
            fileName = name,
            repoRelativePath = path,
            // A local run states the commit without pretending to know where it is published, and no
            // run links to a path its commit does not track.
            blobUrl = if (blobBaseUrl != null && isTracked(root, path, runGit)) {
                blobBaseUrl + path.split('/').joinToString("/") { URLEncoder.encode(it, UTF_8).replace("+", "%20") }
            } else {
                null
            },
            // The repository this path is relative to, stated rather than left implicit. One
            // repository describes the whole run here, so [path] already identifies the file and this
            // adds no discrimination — it is emitted for the same reason anyway: a consumer merging
            // this model's provenance with a pulled catalog's should not have to know which route
            // produced a source entity to find out which repository it came from. Null when the run
            // knows no forge, which is every local conversion outside CI.
            repoUrl = projectUrl,
            // No digest. Computing one means reading every input a second time, and unlike a pulled
            // file nothing has already done it — the source map records what the puller hashed as it
            // fetched. The commit sha covers the "which revision" question for a committed input.
            contentSha256 = null,
        )
    }

    /**
     * Whether [path] is tracked in the repository at [root].
     *
     * `git ls-files --error-unmatch` prints the path and exits 0 for a tracked file, and exits
     * non-zero for one that is untracked or ignored — which [git] reports as null.
     */
    private fun isTracked(
        root: File,
        path: String,
        runGit: (File, Array<out String>) -> String?,
    ): Boolean = runGit(root, arrayOf("ls-files", "--error-unmatch", "--", path)) != null

    /** The CI job, so several models' descriptions of one run can be seen to be one run. */
    fun jobUrl(env: Map<String, String> = System.getenv()): String? {
        env["CI_JOB_URL"]?.takeIf { it.isNotBlank() }?.let { return it }
        val project = githubProject(env) ?: return null
        val runId = env["GITHUB_RUN_ID"]?.takeIf { it.isNotBlank() } ?: return null
        return "$project/actions/runs/$runId"
    }

    /**
     * [file] relative to [root], or null when it lies outside [root].
     *
     * The path is what identifies the file across models holding same-named files. Null rather than a
     * bare name for the outside case, so a caller can tell "the path is this" from "there is no path"
     * — a name presented as a repository path composes into a forge URL that points at the repository
     * root.
     *
     * Symlinks are resolved before the containment test, because the two paths reach this function from
     * different places and need not spell the same directory the same way: the root comes from
     * `CI_PROJECT_DIR` or `git rev-parse --show-toplevel`, the file from the command line. Where one
     * side traverses a symlink and the other does not, a purely lexical comparison reports the file as
     * outside the repository, and the run then states neither a path nor a repository nor a blob URL —
     * silently dropping the facts a caller asked for by passing `--git-provenance`.
     */
    private fun repoRelativePath(file: File, root: File): String? {
        val (filePath, rootPath) = canonicalisePair(file, root)
        return if (filePath.startsWith(rootPath)) {
            rootPath.relativize(filePath).joinToString("/") { it.toString() }
        } else {
            null
        }
    }

    /**
     * [file] and [root] as absolute paths spelled the same way, so a prefix test between them means
     * something.
     *
     * Symlinks resolved when **both** sides can be resolved, lexically normalised when either cannot.
     * All-or-nothing on purpose: `toRealPath` requires the path to exist, so resolving whichever side
     * happens to exist and normalising the other produces two spellings of one directory that no longer
     * share a prefix — turning a resolvable path into "outside the repository", which is the failure this
     * exists to prevent rather than cause.
     *
     * The normalising branch is the previous behaviour exactly, so a pair that cannot be resolved — a
     * unit test injecting both, a file that has since been moved — is no worse off than before.
     */
    private fun canonicalisePair(file: File, root: File): Pair<java.nio.file.Path, java.nio.file.Path> {
        val resolved = realPath(file)?.let { f -> realPath(root)?.let { r -> f to r } }
        return resolved
            ?: (file.absoluteFile.normalize().toPath() to root.absoluteFile.normalize().toPath())
    }

    /** [file] with symlinks resolved, or null when it does not exist. */
    private fun realPath(file: File): java.nio.file.Path? =
        try {
            file.absoluteFile.toPath().toRealPath()
        } catch (_: java.io.IOException) {
            null
        }

    /** The name out of `Name <email>`, or the whole string when it carries no address. */
    private fun authorName(author: String?): String? =
        author?.substringBefore('<')?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The address out of `Name <email>`, or null when the string carries none.
     *
     * Kept, not dropped: an address is the only handle git has that survives someone changing their
     * display name, so it is what keys the person node. The two halves are separated here rather than
     * downstream so that neither ever lands in the other's field.
     */
    private fun authorEmail(author: String?): String? =
        author?.substringAfter('<', "")?.substringBefore('>')?.trim()?.takeIf { it.contains('@') }
}
