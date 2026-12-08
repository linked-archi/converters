package archi.linked.converter.core

import org.eclipse.rdf4j.rio.RDFFormat

/**
 * Supported RDF output serialization formats.
 *
 * @property keepsNamedGraphs whether the format can carry a statement's graph, or flattens everything
 *   into one default graph.
 *
 *   Load-bearing rather than descriptive: a conversion puts its facts in several named graphs, and where
 *   the semantic graph is partitioned by input the graph *is* the answer to "which input asserted this".
 *   A format that flattens keeps every triple and loses that question, which is why the choice is worth
 *   stating in code and not only in prose. Nothing branches on it today — the RDF4J writer already
 *   honours or drops the context on its own — so it exists to be queryable by a caller that needs to
 *   warn, and to stop the next format being added without the question being asked.
 */
enum class OutputFormat(
    val rdfFormat: RDFFormat,
    val fileExtensions: List<String>,
    val keepsNamedGraphs: Boolean,
) {
    TRIG(RDFFormat.TRIG, listOf("trig"), keepsNamedGraphs = true),
    TURTLE(RDFFormat.TURTLE, listOf("ttl", "turtle"), keepsNamedGraphs = false),
    JSONLD(RDFFormat.JSONLD, listOf("jsonld", "json"), keepsNamedGraphs = true),
    RDFXML(RDFFormat.RDFXML, listOf("rdf", "xml"), keepsNamedGraphs = false),
    NTRIPLES(RDFFormat.NTRIPLES, listOf("nt"), keepsNamedGraphs = false),

    /**
     * N-Quads — N-Triples plus a graph term, so one quad per line and named graphs intact.
     *
     * The pairing a line-based consumer needs: `NTRIPLES` streams and greps well but silently drops the
     * graph, which since the semantic graph became per-input drops the attribution with it. This keeps
     * both, at the cost of no prefixes and no abbreviation — the same trade `NTRIPLES` already makes.
     */
    NQUADS(RDFFormat.NQUADS, listOf("nq"), keepsNamedGraphs = true);

    companion object {
        /**
         * Resolves format from a user-provided string (case-insensitive match against enum name).
         */
        fun fromString(s: String): OutputFormat? =
            entries.firstOrNull { it.name.equals(s.trim(), ignoreCase = true) }

        /**
         * Infers format from output file extension.
         */
        fun fromFileName(name: String): OutputFormat? {
            val ext = name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            return entries.firstOrNull { ext in it.fileExtensions }
        }

        /**
         * Resolves a format written by a user: the enum name, or a file extension standing for it.
         *
         * `--format ttl` means Turtle to almost everyone who types it, and it used to be *accepted*
         * by accident: [fromString] returned null, the caller fell through to inferring from the
         * output filename, and the two happened to agree. That silence was the problem, not the
         * spelling — had the file been named `.trig`, the run would have quietly written TriG while
         * the command line said `ttl`. Recognising the extension here makes the intent authoritative
         * instead of incidental, and leaves a genuinely unknown value to be refused.
         */
        fun fromToken(s: String): OutputFormat? = fromString(s) ?: run {
            val token = s.trim().lowercase()
            entries.firstOrNull { token in it.fileExtensions }
        }
    }
}
