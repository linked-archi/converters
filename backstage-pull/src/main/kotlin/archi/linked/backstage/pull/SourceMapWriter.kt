package archi.linked.backstage.pull

import archi.linked.converter.core.SourceMap
import java.io.File

/**
 * Writes the source map a pull produces and `backstage2linkedarchi --source-map` reads.
 *
 * Machine-owned: rewritten in full on every pull, unlike the catalog index. It holds one thing a person
 * cannot supply — the commit each descriptor was read at — and nothing a person would want to edit.
 *
 * ## Stable output
 *
 * Written with a fixed key order, entries sorted by `file`, and no wall-clock value inside an entry, so
 * **an unchanged upstream produces an unchanged file**. That is what makes the map reviewable in a merge
 * request: the diff is the catalog descriptors that moved, not noise from a reserialisation. [PULLED_AT]
 * is the one line that always changes, which is why it sits at the top rather than being repeated per
 * entry.
 *
 * The commit recorded is the one that last modified the descriptor, not the head of the ref — see
 * [GitLabFileClient.Fetched.commit]. Recording the ref head would move this file on every unrelated push
 * to a source repository, which would defeat the stability the format is written for.
 *
 * Emitted by hand rather than through snakeyaml's dumper: the dumper decides its own key order and quoting,
 * and neither is stable enough to diff against. The values here are URLs, shas and paths, so the escaping
 * needed is one rule — quote a value and escape a quote.
 */
object SourceMapWriter {

    /** The always-changing line, kept out of the entries so it moves once rather than per file. */
    const val PULLED_AT = "pulledAt"

    /**
     * Writes [entries] to [file], replacing whatever was there.
     *
     * @param pulledAt ISO-8601 instant of the pull, or null to omit it — which is what a test wants,
     *   since a timestamp is the one thing that makes the output differ between runs.
     */
    fun write(file: File, entries: List<SourceMap.Entry>, pulledAt: String?) {
        file.absoluteFile.parentFile?.mkdirs()
        file.writeText(render(entries, pulledAt), Charsets.UTF_8)
    }

    /** The file's text, so a test can assert on it without touching a disk. */
    fun render(entries: List<SourceMap.Entry>, pulledAt: String?): String = buildString {
        appendLine("# Where each catalog descriptor came from. Written by 'backstage-pull pull'.")
        appendLine("#")
        appendLine("# Machine-owned: rewritten in full on every pull, so do not edit it. Editorial")
        appendLine("# decisions — model id, lifecycle state, extension statements — belong in the")
        appendLine("# catalog index, which a pull never overwrites.")
        appendLine("#")
        appendLine("# Read by: backstage2linkedarchi convert … --source-map <this file>")
        appendLine("${SourceMap.FORMAT_KEY}: \"${SourceMap.FORMAT_VERSION}\"")
        pulledAt?.let { appendLine("$PULLED_AT: \"${escape(it)}\"") }
        if (entries.isEmpty()) {
            // Explicitly empty rather than absent: `SourceMap.load` refuses a file with no
            // `catalogs:` key, because an absent list and an empty one would otherwise be the same
            // thing and a pull that fetched nothing would read as a malformed map.
            appendLine("catalogs: []")
            return@buildString
        }
        appendLine("catalogs:")
        for (entry in entries.sortedBy { it.file }) {
            appendLine("  - file: \"${escape(entry.file)}\"")
            appendLine("    repo: \"${escape(entry.repo)}\"")
            appendLine("    ref: \"${escape(entry.ref)}\"")
            appendLine("    commit: \"${escape(entry.commit)}\"")
            appendLine("    path: \"${escape(entry.path)}\"")
            entry.blobUrl?.let { appendLine("    blobUrl: \"${escape(it)}\"") }
            entry.contentSha256?.let { appendLine("    contentSha256: \"${escape(it)}\"") }
            entry.committedAt?.let { appendLine("    committedAt: \"${escape(it)}\"") }
            entry.authorName?.let { appendLine("    authorName: \"${escape(it)}\"") }
            entry.authorEmail?.let { appendLine("    authorEmail: \"${escape(it)}\"") }
        }
    }

    /**
     * The browsable URL of [path] at [commit] in [repo], in GitLab's shape.
     *
     * Composed here rather than in the converter for the reason `GitProvenance` gives: the forge's URL
     * shapes live in the one place that talks to the forge, so the converter stays free of them.
     */
    fun blobUrl(repo: String, commit: String, path: String): String =
        "${repo.trimEnd('/')}/-/blob/$commit/$path"

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")
}
