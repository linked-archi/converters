package archi.linked.converter.core

import java.net.URI

/**
 * Utility for normalizing and joining base IRIs.
 */
object UriUtil {

    /**
     * [base] as a base IRI: an `https:` or `http:` IRI with no `#` or `?`, ending with '/'.
     *
     * Refused otherwise, because every model namespace is made under it (DD-41): a shape adds the one
     * `#` an IRI may hold to its view's IRI, so a base holding a `#` would give it two, and a URN has no
     * path for a name relative to `@base` to resolve against or for a page to be served from.
     */
    fun normalizeBase(base: String): String {
        val trimmed = base.trim()
        val uri = URI(trimmed)
        require(uri.isAbsolute) { "Base IRI must be absolute: '$base'" }
        require(uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) {
            "Base IRI must be an https: or http: IRI: '$base'"
        }
        require('#' !in trimmed && '?' !in trimmed) { "Base IRI must hold no '#' or '?': '$base'" }
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    /**
     * Joins a normalized base IRI with a relative path segment.
     */
    fun join(base: String, path: String): String = normalizeBase(base) + path.removePrefix("/")

    /**
     * [base] with a terminator, so a local name can be appended to it.
     *
     * For `--ns-global-id`, which is a namespace rather than a path: without this,
     * `--ns-global-id https://example.org/graph` mints `https://example.org/graphCAP-1`. A `#` is
     * added when the author left the terminator off, since a namespace ending in neither is almost
     * always a hash namespace written without it — and unlike [normalizeBase] this must not assume
     * `/`, which would silently change the meaning of an intended hash namespace.
     */
    fun ensureNamespaceTerminator(base: String): String =
        if (base.endsWith("#") || base.endsWith("/")) base else "$base#"
}
