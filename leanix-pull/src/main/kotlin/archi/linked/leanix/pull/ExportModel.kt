package archi.linked.leanix.pull

import com.google.gson.GsonBuilder
import java.io.File

/**
 * The canonical LeanIX export — the file this tool writes and `leanix2linkedarchi` reads.
 *
 * ## Why there is a canonical format at all
 *
 * The converter could have read a raw GraphQL response. It deliberately does not, because the raw
 * response is shaped by the query that produced it: relations arrive as differently-named fields per
 * type (`relApplicationToITComponent`), each wrapped in its own `edges`/`node` envelope, and the set
 * of fields present depends on what was asked for. A converter reading that would have to know the
 * query, which would couple the mapping to the pull configuration and make a hand-written test
 * fixture nearly impossible to author.
 *
 * So the pull normalises once: every fact sheet becomes one [FactSheetRecord] with its relations in a
 * single list that names its own type. The converter then depends on this file format and nothing
 * else — which is also what lets a fixture, a webhook-driven patch, or a completely different puller
 * feed it.
 *
 * ## Stability
 *
 * Written with a fixed key order and pretty-printed, so an unchanged workspace produces an unchanged
 * file. That is what makes an export reviewable in a merge request: the diff is the change in the
 * inventory, not noise from a reserialisation. [exportedAt] is the one field that always moves, which
 * is why it is a single line near the top rather than repeated per record.
 */
data class LeanIxExport(
    /** Format marker, so a reader can refuse a file from a future version rather than misread it. */
    val leanixExport: String = FORMAT_VERSION,
    val exportedAt: String,
    val workspace: Workspace,
    /** The types this export was scoped to, in the order they were pulled. */
    val factSheetTypes: List<String>,
    val factSheets: List<FactSheetRecord>,
) {

    data class Workspace(
        /** The subdomain or host the export came from. */
        val name: String,
        /** Human-facing base URL of the workspace, used to compose a link to each fact sheet. */
        val url: String,
    )

    /**
     * One fact sheet.
     *
     * [id] is a LeanIX UUID and is the whole reason this converter has an easy time with identity:
     * it is stable across renames, so an element IRI minted from it survives the fact sheet being
     * retitled. Names are labels here, never identifiers.
     */
    data class FactSheetRecord(
        val id: String,
        /**
         * The fact sheet type, which in LeanIX is always the parent one — `Application`, never
         * `BusinessApplication`. [subType] is what narrows it.
         */
        val type: String,
        /**
         * The fact sheet's subtype, as the workspace spells it: `businessApplication`, `software`.
         *
         * A named property rather than an entry in [fields], which is the one exception to that map's
         * rule, and deliberate. Everything in [fields] is a per-tenant attribute with no meaning the
         * converter can act on; a subtype is a statement of **kind**, and the converter resolves it to a
         * class. Leaving it among the fields is what made `software` an opaque string in the author's own
         * namespace instead of a type.
         *
         * Null when the type has no subtype field, or has one and this fact sheet leaves it empty.
         */
        val subType: String? = null,
        val name: String?,
        val displayName: String?,
        val description: String?,
        /** `ACTIVE`, `ARCHIVED` or `BROKEN` — the fact sheet's own state in the workspace. */
        val status: String?,
        val createdAt: String?,
        val updatedAt: String?,
        /** Completion ratio, 0..1, as LeanIX computes it. */
        val completion: Double? = null,
        val lifecycle: Lifecycle? = null,
        val tags: List<Tag> = emptyList(),
        val subscriptions: List<Subscription> = emptyList(),
        /**
         * Type-specific scalar fields, exactly as the workspace names them.
         *
         * A map rather than named properties because the set is defined per workspace. The converter
         * emits them under a configurable vocabulary namespace for the same reason — see
         * `--ns-vocab` in the converter.
         *
         * The subtype field is **not** in here; it is lifted to [subType]. Anything else the pull was
         * configured to ask for is.
         */
        val fields: Map<String, String> = emptyMap(),
        val relations: List<Relation> = emptyList(),
    )

    /** A lifecycle, flattened out of LeanIX's phase list. */
    data class Lifecycle(
        /** The current phase, e.g. `active`, as LeanIX resolves it. */
        val current: String?,
        val phases: List<Phase> = emptyList(),
    )

    data class Phase(val phase: String, val startDate: String?)

    data class Tag(val id: String?, val name: String, val group: String?)

    data class Subscription(
        val email: String?,
        /** `RESPONSIBLE`, `ACCOUNTABLE`, `OBSERVER`. */
        val type: String?,
        val roles: List<String> = emptyList(),
    )

    /**
     * One relation, as seen from the fact sheet that holds it.
     *
     * Both directions are present in a LeanIX workspace — an Application's
     * `relApplicationToITComponent` and the component's `relITComponentToApplication` describe one
     * edge — so an export scoped to both types contains it twice, once from each side. That is not
     * deduplicated here: the pull records what each fact sheet says, and which of the two is the
     * canonical direction is a modelling decision the converter makes, not a fetching one.
     */
    data class Relation(
        /** The relation's own LeanIX id, which is stable and is what the relationship IRI is minted from. */
        val id: String?,
        /** The relation field name, e.g. `relApplicationToITComponent`. */
        val type: String,
        val targetId: String,
        val targetType: String?,
        val activeFrom: String? = null,
        val activeUntil: String? = null,
        val description: String? = null,
    )

    /** Writes this export to [file] as UTF-8 JSON. */
    fun writeTo(file: File) {
        file.parentFile?.mkdirs()
        file.writeText(GSON.toJson(this) + "\n", Charsets.UTF_8)
    }

    companion object {
        /**
         * The format version [leanixExport] carries.
         *
         * Bumped only for a change a reader cannot absorb. Adding a field is not one: the converter
         * reads what it recognises and ignores the rest, so a new field reaches older converters
         * harmlessly.
         */
        const val FORMAT_VERSION = "v1"

        /**
         * Null-omitting and pretty-printed.
         *
         * Omitting nulls keeps a sparse workspace's export readable, and the converter cannot tell
         * an absent key from a null one anyway — both mean the workspace said nothing.
         */
        private val GSON = GsonBuilder().setPrettyPrinting().create()
    }
}
