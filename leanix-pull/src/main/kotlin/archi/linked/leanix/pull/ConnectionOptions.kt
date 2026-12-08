package archi.linked.leanix.pull

import picocli.CommandLine.Option

/**
 * How to reach a workspace, shared by every command that talks to one.
 *
 * A picocli `@Mixin`, following `ProvenanceOptions` in the converters: the options are declared once
 * and mean the same thing wherever they appear.
 */
class ConnectionOptions {

    @Option(
        names = ["--subdomain"],
        required = true,
        description = [
            "Workspace subdomain, i.e. 'acme' in https://acme.leanix.net. The host " +
                "(acme.leanix.net) is accepted too."
        ],
    )
    lateinit var subdomain: String

    @Option(
        names = ["--api-token"],
        description = [
            "API token of a technical user. Prefer the ${LeanIxAuth.TOKEN_ENV} environment " +
                "variable: a token on the command line is recorded in shell history and in CI job logs."
        ],
    )
    var apiToken: String? = null

    @Option(
        names = ["--token-url"],
        description = ["Override the OAuth2 token endpoint. For a dedicated or regional MTM instance."],
    )
    var tokenUrl: String? = null

    @Option(
        names = ["--graphql-url"],
        description = ["Override the GraphQL endpoint."],
    )
    var graphQlUrl: String? = null

    @Option(
        names = ["--bookmarks-url"],
        description = [
            "Override the Pathfinder bookmarks endpoint, which is where diagrams live. Only " +
                "'pull-diagrams' uses it.",
        ],
    )
    var bookmarksUrl: String? = null

    @Option(
        names = ["--workspace-url"],
        description = [
            "Human-facing base URL of the workspace, recorded in the export so each fact sheet " +
                "can be linked back to the record someone maintains. Defaults to the subdomain host."
        ],
    )
    var workspaceUrl: String? = null

    /** The endpoints these options name. */
    fun endpoints(): LeanIxEndpoints =
        LeanIxEndpoints.of(subdomain, tokenUrl, graphQlUrl, workspaceUrl, bookmarksUrl)

    /**
     * The API token, from the option or the environment.
     *
     * @throws IllegalArgumentException when neither supplied one
     */
    fun token(env: Map<String, String> = System.getenv()): String {
        val fromOption = apiToken?.trim()?.takeIf { it.isNotEmpty() }
        val fromEnv = env[LeanIxAuth.TOKEN_ENV]?.trim()?.takeIf { it.isNotEmpty() }
        return fromOption ?: fromEnv ?: throw IllegalArgumentException(
            "No LeanIX API token. Set ${LeanIxAuth.TOKEN_ENV}, or pass --api-token."
        )
    }
}
