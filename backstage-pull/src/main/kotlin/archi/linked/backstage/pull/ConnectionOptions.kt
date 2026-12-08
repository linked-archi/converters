package archi.linked.backstage.pull

import picocli.CommandLine.Option

/**
 * How to reach the forge, shared by every command that talks to one.
 *
 * A picocli `@Mixin`, following `ProvenanceOptions` in the converters and `ConnectionOptions` in
 * `leanix-pull`: declared once, meaning the same thing wherever it appears.
 *
 * ## GitLab only, deliberately
 *
 * The same limit `GitProvenance` draws, for the same reason: it is the forge in use, and the API shape
 * lives in one place so a second forge is a second client rather than a redesign. A manifest entry
 * names a repository by URL, so the host it names has to be a GitLab instance.
 */
class ConnectionOptions {

    @Option(
        names = ["--gitlab-url"],
        description = [
            "Base URL of the GitLab instance, e.g. https://git.example.org. Defaults to the host of " +
                "the first repository in the manifest, which is right whenever every source is on one " +
                "instance.",
        ],
    )
    var gitlabUrl: String? = null

    @Option(
        names = ["--token"],
        description = [
            "Access token with read_repository on the source projects. Prefer the $TOKEN_ENV " +
                "environment variable: a token on the command line is recorded in shell history and " +
                "in CI job logs. In a pipeline, $CI_TOKEN_ENV is read as a fallback.",
        ],
    )
    var token: String? = null

    @Option(
        names = ["--anonymous"],
        description = [
            "Send no token. Works only for public repositories, and is stated rather than inferred " +
                "from an absent token: a pull that silently went anonymous would report every private " +
                "repository as missing.",
        ],
    )
    var anonymous: Boolean = false

    /**
     * The token to send, or null when the run is anonymous.
     *
     * @throws IllegalArgumentException when neither a token nor `--anonymous` was given. Failing is
     *   the point: an absent token and a public repository are indistinguishable until a request
     *   comes back 404, and a pull that guessed would report a private repository as one that has no
     *   descriptor.
     */
    fun resolveToken(env: Map<String, String> = System.getenv()): String? {
        if (anonymous) return null
        val explicit = token?.trim()?.takeIf { it.isNotEmpty() }
        val fromEnv = env[TOKEN_ENV]?.trim()?.takeIf { it.isNotEmpty() }
        val fromCi = env[CI_TOKEN_ENV]?.trim()?.takeIf { it.isNotEmpty() }
        return explicit ?: fromEnv ?: fromCi ?: throw IllegalArgumentException(
            "No access token. Set $TOKEN_ENV, or pass --token, or pass --anonymous if every source " +
                "repository is public."
        )
    }

    companion object {
        /** Preferred environment variable, so a token never reaches a command line. */
        const val TOKEN_ENV = "BACKSTAGE_PULL_TOKEN"

        /**
         * The pipeline's own job token, read as a fallback.
         *
         * It reaches only the projects the job is authorised for, which for a cross-project pull is
         * usually fewer than all of them — hence a fallback rather than the preference.
         */
        const val CI_TOKEN_ENV = "CI_JOB_TOKEN"
    }
}
