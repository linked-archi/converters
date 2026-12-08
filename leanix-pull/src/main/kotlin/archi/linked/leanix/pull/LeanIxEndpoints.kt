package archi.linked.leanix.pull

/**
 * The URLs a pull needs, derived from a workspace subdomain.
 *
 * A LeanIX tenant is reached at `https://{subdomain}.leanix.net`, with authentication under
 * `/services/mtm/v1` and the Pathfinder API under `/services/pathfinder/v1`. All are overridable
 * because a dedicated or regional instance does not follow the pattern, and a self-hosted MTM is
 * documented as a real case.
 *
 * @see <a href="https://docs-eam.leanix.net/reference/authentication-for-managing-api-tokens">SAP
 *   LeanIX — authentication</a>
 */
data class LeanIxEndpoints(
    val tokenUrl: String,
    val graphQlUrl: String,
    /**
     * The Pathfinder bookmarks collection, which is where **diagrams** live.
     *
     * Fact sheets come over GraphQL; diagrams do not. A LeanIX diagram is a *bookmark* — upstream uses
     * one resource for saved searches, reports, diagrams and dashboards, discriminated by
     * `bookmarkType`, and only the REST API exposes them. So a diagram pull is a second protocol
     * against the same host with the same bearer token, rather than another query.
     *
     * @see <a href="https://docs-eam.leanix.net/reference/retrieving-diagrams">SAP LeanIX —
     *   retrieving diagrams</a>
     */
    val bookmarksUrl: String,
    /**
     * The workspace's own base URL, for a `lx:factSheetUrl` a reader can click.
     *
     * Not used to call anything — it is the human-facing address of the workspace, which is what
     * makes a converted fact sheet traceable back to the record someone maintains.
     */
    val workspaceUrl: String,
) {

    companion object {

        /**
         * Endpoints for [subdomain], with any of the three overridden when given.
         *
         * @param subdomain the workspace subdomain, i.e. `acme` in `https://acme.leanix.net`. The
         *   full host is accepted too, since that is what a user copies out of the browser.
         */
        fun of(
            subdomain: String,
            tokenUrl: String? = null,
            graphQlUrl: String? = null,
            workspaceUrl: String? = null,
            bookmarksUrl: String? = null,
        ): LeanIxEndpoints {
            val host = host(subdomain)
            return LeanIxEndpoints(
                tokenUrl = tokenUrl ?: "https://$host/services/mtm/v1/oauth2/token",
                graphQlUrl = graphQlUrl ?: "https://$host/services/pathfinder/v1/graphql",
                bookmarksUrl = bookmarksUrl ?: "https://$host/services/pathfinder/v1/bookmarks",
                workspaceUrl = (workspaceUrl ?: "https://$host/").let {
                    if (it.endsWith("/")) it else "$it/"
                },
            )
        }

        /**
         * [raw] as a host.
         *
         * Accepts `acme`, `acme.leanix.net` and `https://acme.leanix.net/` alike: all three are
         * things a user has in front of them, and refusing two of them would be pedantry about a
         * value that is unambiguous.
         */
        private fun host(raw: String): String {
            val trimmed = raw.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
            require(trimmed.isNotEmpty()) { "--subdomain must not be empty." }
            require(!trimmed.contains('/')) {
                "--subdomain '$raw' looks like a path rather than a workspace host. Pass the " +
                    "subdomain alone (acme) or its host (acme.leanix.net)."
            }
            return if (trimmed.contains('.')) trimmed else "$trimmed.leanix.net"
        }
    }
}
