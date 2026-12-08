package archi.linked.converter.leanix

import archi.linked.converter.core.LifecycleState
import org.slf4j.LoggerFactory
import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * Per-diagram editorial facts, keyed by LeanIX diagram id.
 *
 * ```yaml
 * diagrams:
 *   - id: d1000000-0000-4000-8000-000000000001
 *     viewpoint: CapabilityMap
 *     status: publish
 *   - id: d1000000-0000-4000-8000-000000000002
 *     viewpoint: https://example.org/viewpoints#PaymentsFlow
 *     status: draft
 * ```
 *
 * ## Why the viewpoint cannot be inferred
 *
 * `arch:viewConformsToViewpoint` is what makes a view answerable — "show me every capability map" — and
 * the published `lmmvp:` catalogue has five viewpoints to choose from. The tempting inference is from a
 * diagram's contents, and the published documents rule it out: `lmmvp:ApplicationPortfolio` and
 * `lmmvp:CapabilityMap` declare **identical** `arch:includesConcept` sets, so no set of fact sheet types
 * can distinguish them. The bookmark does not say either — a Free Draw canvas is a blank canvas whatever
 * was drawn on it.
 *
 * So it is a judgement, and this file is where a person records one. A diagram with no entry, or an entry
 * with no `viewpoint:`, simply carries none — which is true, and better than a plausible guess that would
 * make `lmmvp:CapabilityMap` mean "this converter thought so".
 *
 * ## Why this is not the ordinary diagram index
 *
 * `DiagramsIndex` is keyed by *file*: one entry is one file is one model with at most one view. That fits
 * a notation where a `.bpmn` is one diagram. One LeanIX diagram export holds every diagram in the
 * workspace, so there is nowhere in that schema for per-diagram facts. The two coexist — the fact sheet
 * index still names the model — and this one adds only what is per diagram.
 */
class DiagramIndex private constructor(
    private val entries: Map<String, Entry>,
    /** True when an index file was supplied at all. */
    val isPresent: Boolean,
) {

    /**
     * What the index says about one diagram.
     *
     * @param viewpoint as written: a bare local name from the published catalogue, or an absolute IRI
     * @param state the lifecycle state, or null when the entry declared none. Null is not `PUBLISH` —
     *   an author who said nothing is not asserting the diagram is finished
     */
    data class Entry(
        val id: String,
        val viewpoint: String? = null,
        val state: LifecycleState? = null,
        val title: String? = null,
    )

    /** What the index says about [diagramId], or null when it says nothing. */
    fun entryFor(diagramId: String): Entry? = entries[diagramId]

    /** Ids the index names that the export does not contain — normally a diagram somebody deleted. */
    fun idsNotIn(known: Set<String>): List<String> = entries.keys.filterNot { it in known }.sorted()

    companion object {

        private val log = LoggerFactory.getLogger(DiagramIndex::class.java)

        /** An index with nothing in it, for a run that was given no file. */
        val EMPTY = DiagramIndex(emptyMap(), isPresent = false)

        /**
         * Reads [file], or returns [EMPTY] when it is null.
         *
         * @param warn where a malformed entry is reported. A bad entry is skipped rather than failing the
         *   run: the diagrams are in the export, so refusing to convert them because an annotation is
         *   misspelled would withhold data over metadata. A misspelled *state* is the exception — see below.
         */
        fun load(file: File?, warn: (String) -> Unit = {}): DiagramIndex {
            if (file == null) return EMPTY
            require(file.exists()) { "Diagram index not found: ${file.absolutePath}" }

            @Suppress("UNCHECKED_CAST")
            val root = file.inputStream().use { Yaml().load<Any?>(it) } as? Map<String, Any?>
                ?: throw IllegalArgumentException(
                    "${file.name} is not a YAML mapping. Expected a 'diagrams:' list as written by " +
                        "'leanix-pull pull-diagrams --write-index'."
                )

            val list = root["diagrams"] as? List<*>
            if (list == null) {
                warn(
                    "${file.name} has no 'diagrams:' list, so nothing in it was applied. A generated " +
                        "index has one even when it is empty."
                )
                return DiagramIndex(emptyMap(), isPresent = true)
            }

            val entries = LinkedHashMap<String, Entry>()
            for (raw in list) {
                val entry = raw as? Map<*, *> ?: continue
                val id = (entry["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: run {
                    warn("${file.name}: an entry has no 'id:' and was skipped — nothing identifies it.")
                    continue
                }
                if (entries.containsKey(id)) {
                    warn("${file.name}: diagram $id is listed twice; the later entry was ignored.")
                    continue
                }

                // A misspelled status fails the run rather than defaulting, which is the rule
                // `LifecycleState.parse` already sets for every other index: reading an unknown value as
                // the default is how a typo in `status:` publishes a draft.
                val state = (entry["status"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    LifecycleState.parse(it) { "diagram $id in ${file.name}" }
                }

                entries[id] = Entry(
                    id = id,
                    viewpoint = (entry["viewpoint"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                    state = state,
                    title = (entry["title"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                )
            }

            log.info("Read {} diagram annotation(s) from {}", entries.size, file.name)
            return DiagramIndex(entries, isPresent = true)
        }
    }
}
