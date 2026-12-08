package archi.linked.leanix.pull

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import java.io.File

/**
 * The canonical LeanIX **diagram** export — a second file, beside the fact sheet export.
 *
 * ## Why diagrams are a separate export rather than a section of the inventory one
 *
 * They answer a different question, come from a different API, and change on a different clock. The
 * inventory answers "what is in the workspace"; a diagram answers "what did somebody choose to show,
 * and to whom". Fact sheets arrive over GraphQL and diagrams over REST, so a single file would be two
 * pulls that fail independently pretending to be one artefact. And a diagram is edited by hand: it
 * moves when a person drags a box, not when the inventory changes, so merging the two would put
 * cosmetic churn in the same diff as inventory change.
 *
 * Keeping them apart also means an installation that wants only the inventory never has to hold a
 * token permitted to read bookmarks.
 *
 * ## What is certain here and what is not
 *
 * The endpoint and the envelope of a bookmark are documented: a bookmark has an id, a name, a
 * `bookmarkType`, timestamps, and a `state`. **What is inside `state` is not** — upstream says only
 * that it holds "the diagram layout and filters" and that its content varies by bookmark type. So this
 * format draws a hard line:
 *
 * - Everything in [DiagramRecord]'s named fields is read from documented envelope keys.
 * - [DiagramRecord.factSheetIds] is **discovered**, not parsed — see [DiagramStateReader] — and
 *   [DiagramRecord.stateCoverage] records how confident that was, so a consumer can tell "this diagram
 *   is empty" from "this diagram's layout was not understood".
 * - [DiagramRecord.state] retains the blob verbatim, and only when asked for. It is the raw material
 *   for a future release that can read layouts, and the evidence for a bug report about one that
 *   cannot.
 *
 * ## Stability
 *
 * Fixed key order, pretty-printed, nulls omitted — as [LeanIxExport], and for the same reason: the
 * file is committed, so its diff should be the change in the diagrams rather than noise from a
 * reserialisation.
 */
data class LeanIxDiagramExport(
    /** Format marker, so a reader can refuse a file from a future version rather than misread it. */
    val leanixDiagramExport: String = FORMAT_VERSION,
    val exportedAt: String,
    val workspace: LeanIxExport.Workspace,
    /**
     * The bookmark type this export was scoped to, verbatim.
     *
     * `VISUALIZER` is what upstream calls a diagram. Recorded because the same endpoint serves saved
     * searches, reports and dashboards, so a reader should be able to see which of them this is
     * without inferring it from the contents.
     */
    val bookmarkType: String,
    val diagrams: List<DiagramRecord>,
) {

    /**
     * One diagram, as a bookmark.
     *
     * @param id the bookmark's own id, stable across renames — which is what the view IRI is minted
     *   from, exactly as a fact sheet's id backs its element IRI
     * @param name what the diagram is called in the workspace
     * @param bookmarkType the type verbatim, so a mixed export stays readable
     * @param factSheetIds the fact sheets this diagram shows, **discovered** from [state] rather than
     *   parsed from a documented schema. Sorted, so the file is stable when the editor is not
     * @param stateCoverage how the discovery went, or null when [state] was absent
     * @param state the layout blob verbatim, present only under `--retain-state`
     */
    data class DiagramRecord(
        val id: String,
        val name: String?,
        val description: String? = null,
        val bookmarkType: String? = null,
        /** Free Draw, Data Flow and the rest, when the bookmark says which editor made it. */
        val diagramKind: String? = null,
        val createdAt: String? = null,
        val updatedAt: String? = null,
        /** The address of the diagram in the workspace, for a `schema:url` a reader can click. */
        val url: String? = null,
        /** Who owns it, when the bookmark names a user. An email, so the same caveats as a subscriber. */
        val ownerEmail: String? = null,
        /**
         * Whether LeanIX ships this bookmark rather than a person having made it.
         *
         * Worth keeping: a predefined bookmark is not somebody's architectural statement, and an
         * installation may reasonably not want the vendor's defaults in its graph.
         */
        val predefined: Boolean? = null,
        val factSheetIds: List<String> = emptyList(),
        val stateCoverage: StateCoverage? = null,
        val state: JsonObject? = null,
    )

    /**
     * What the state reader managed to make of one diagram's layout.
     *
     * Exists because the alternative is silence. A diagram whose `state` uses keys this reader does not
     * know yields no fact sheet ids, which looks exactly like an empty diagram — and an empty diagram
     * is unremarkable, so the failure would never be noticed. Recording the shape of what was skipped
     * turns that into something a reader, and a bug report, can act on.
     *
     * @param factSheetIdsFound how many distinct fact sheet ids were recognised
     * @param recognisedKeys the keys the ids were found under, so a reader can see *how* they were found
     * @param unrecognisedTopLevelKeys the top-level keys of `state` that contributed nothing. Not a
     *   fault by itself — a filter or a canvas size contributes nothing and should not — but the list is
     *   what tells somebody with a real tenant which key a layout is hiding under
     */
    data class StateCoverage(
        val factSheetIdsFound: Int,
        val recognisedKeys: List<String> = emptyList(),
        val unrecognisedTopLevelKeys: List<String> = emptyList(),
    )

    /** Writes this export to [file] as UTF-8 JSON. */
    fun writeTo(file: File) {
        file.parentFile?.mkdirs()
        file.writeText(GSON.toJson(this) + "\n", Charsets.UTF_8)
    }

    companion object {
        /** The format version [leanixDiagramExport] carries. */
        const val FORMAT_VERSION = "v1"

        /** What upstream calls a diagram, as opposed to a saved search, a report or a dashboard. */
        const val BOOKMARK_TYPE_DIAGRAM = "VISUALIZER"

        private val GSON = GsonBuilder().setPrettyPrinting().create()
    }
}
