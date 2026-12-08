package archi.linked.leanix.pull

import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * What to ask a LeanIX workspace for.
 *
 * A LeanIX metamodel is **workspace-configurable**: fact sheet types can be renamed, added and
 * removed, their fields are defined per workspace, and a relation between two types is a field whose
 * name is derived from the pair (`relApplicationToITComponent`). None of that is knowable from the
 * outside, so nothing here is hardcoded into the query builder — a query is composed from this
 * configuration, and [DEFAULTS] only describes the out-of-the-box metamodel that most workspaces
 * still resemble.
 *
 * That is also why [FactSheetQuery.of] is worth running before a pull: `leanix-pull print-query`
 * prints exactly what would be sent, which can be pasted into the workspace's own GraphiQL to find
 * out whether a field exists. A field that does not is a GraphQL validation error naming it, which
 * [GraphQlClient] surfaces verbatim rather than swallowing.
 *
 * ## Subtypes
 *
 * A fact sheet **subtype** is not a fact sheet type, and asking for one under `types:` does not work. LeanIX
 * models a Business Application as an `Application` whose `category` is `businessApplication`, so a subtype
 * is a *field value*, filtered with a `category` facet beside the `FactSheetTypes` one. `subType:` names the
 * field it rides on — see [TypeSelection.subTypeField], which is also where the reason it is per type rather
 * than a base field lives.
 *
 * ```yaml
 * pageSize: 500
 * baseFields: [id, name, displayName, type, description, status, createdAt, updatedAt]
 * tags: true
 * subscriptions: true
 * completion: true
 * types:
 *   - name: BusinessCapability
 *     fields: [level]
 *     relations: [relToChild, relBusinessCapabilityToApplication]
 *   - name: Application
 *     fields: [functionalSuitability, technicalSuitability]
 *     lifecycle: true
 *     subType: category
 *     relations: [relApplicationToBusinessCapability, relApplicationToITComponent]
 * ```
 */
data class PullConfig(
    /**
     * Fact sheets per request.
     *
     * The API caps a single `allFactSheets` query at 15,000 edges and the documentation recommends
     * no more than 1,000 per page, so this is bounded at [MAX_PAGE_SIZE] rather than trusted.
     */
    val pageSize: Int = DEFAULT_PAGE_SIZE,
    /**
     * Fields requested on every fact sheet, whatever its type.
     *
     * Deliberately short. Anything that exists on only some types belongs in that type's
     * [TypeSelection.fields], because GraphQL rejects a field the interface does not declare and one
     * over-eager entry here would fail the whole pull rather than one type of it.
     */
    val baseFields: List<String> = DEFAULT_BASE_FIELDS,
    val tags: Boolean = true,
    val subscriptions: Boolean = true,
    val completion: Boolean = true,
    val types: List<TypeSelection> = emptyList(),
) {

    /** One fact sheet type, and what to ask for on it. */
    data class TypeSelection(
        val name: String,
        /** Scalar fields declared on this type, e.g. `functionalSuitability` on an Application. */
        val fields: List<String> = emptyList(),
        /**
         * Relation fields to traverse, e.g. `relApplicationToITComponent`.
         *
         * Only the **edge** is pulled — its id, its validity dates and the id and type of the fact
         * sheet at the far end. Not the far end's own fields: whichever type it is, it is either in
         * this pull under its own entry or deliberately out of scope, and pulling a partial copy of
         * it here would produce two descriptions of one fact sheet in one export.
         */
        val relations: List<String> = emptyList(),
        /** Whether this type carries a `lifecycle`, which the out-of-the-box metamodel puts on some. */
        val lifecycle: Boolean = false,
        /**
         * The field carrying this type's **subtype**, or null when it has none to ask for.
         *
         * Almost always [DEFAULT_SUBTYPE_FIELD]. LeanIX does not expose a fact sheet subtype as its own
         * GraphQL type or as a `subType` field: a Business Application is an `Application` fact sheet whose
         * `category` is `businessApplication`, and the API filters one with a `category` facet beside the
         * `FactSheetTypes` facet. So `type` alone cannot distinguish a Business Application from a
         * Microservice, and this is the field that can.
         *
         * Named rather than assumed, for the reason nothing else here is hardcoded either — a tenant can
         * rename it — and **opt-in per type**, because `category` is not on `BaseFactSheet`. The same
         * reasoning that keeps it out of [DEFAULT_BASE_FIELDS] applies: a type that does not declare it
         * turns the request into a GraphQL validation error that fails the whole query for that type.
         *
         * Lifted out of [fields] on the way into the export rather than left among them, so that the
         * converter can resolve it to a class. A subtype is a statement of *kind*, and leaving it in the
         * generic field map is what made it an opaque string in the author's own namespace.
         */
        val subTypeField: String? = null,
    ) {

        /**
         * Every scalar field to request on this type, [subTypeField] included, each once.
         *
         * De-duplicated because listing `category` under `fields:` *and* as the subtype field is a
         * reasonable thing for an author to do — the second is a refinement of the first — and asking
         * for it twice in one selection set is noise in a document `print-query` exists to have read.
         */
        val requestedFields: List<String>
            get() = if (subTypeField == null || subTypeField in fields) fields else fields + subTypeField
    }

    /** [types] narrowed to [names], preserving the order they were asked for in. */
    fun onlyTypes(names: List<String>): PullConfig {
        if (names.isEmpty()) return this
        val known = types.associateBy { it.name }
        val selected = names.map { requested ->
            known[requested] ?: TypeSelection(name = requested)
        }
        return copy(types = selected)
    }

    /** Fails when the configuration cannot produce a query. */
    fun validated(): PullConfig {
        require(types.isNotEmpty()) {
            "No fact sheet type selected. Pass --type Application (repeatable, or comma-separated), " +
                "or list types: in the pull configuration."
        }
        types.forEach { type ->
            require(TYPE_NAME.matches(type.name)) {
                "'${type.name}' is not a fact sheet type name. A type name is the one the workspace's " +
                    "own data model uses, e.g. Application or BusinessCapability."
            }
        }
        require(pageSize in 1..MAX_PAGE_SIZE) {
            "pageSize must be between 1 and $MAX_PAGE_SIZE (the API caps one query at 15,000 edges " +
                "and recommends no more than $MAX_PAGE_SIZE per page); got $pageSize."
        }
        return this
    }

    companion object {

        /** LeanIX's own recommendation: no more than a thousand fact sheets per page. */
        const val MAX_PAGE_SIZE = 1000

        /** Conservative enough that a first pull of a large workspace does not time out. */
        const val DEFAULT_PAGE_SIZE = 500

        /**
         * Fields the `BaseFactSheet` interface declares, so they are safe for any type.
         *
         * `level` and `category` are **not** here even though many types have them: they are
         * type-specific in the out-of-the-box metamodel, and a base-level request for one fails the
         * whole query for the types that lack it.
         *
         * Note that `type` here is the **fact sheet type**, which in LeanIX is always the parent —
         * `Application`, never `BusinessApplication`. The subtype rides on `category`, per type, via
         * [TypeSelection.subTypeField].
         */
        val DEFAULT_BASE_FIELDS = listOf(
            "id", "name", "displayName", "type", "description", "status", "createdAt", "updatedAt",
        )

        /**
         * The field a LeanIX fact sheet's subtype rides on, in every workspace that has not renamed it.
         *
         * `category` and not `subType`: the latter is not a field the API has, which is a mistake worth
         * making only once. See [TypeSelection.subTypeField].
         */
        const val DEFAULT_SUBTYPE_FIELD = "category"

        /** A fact sheet type name as the workspace data model spells it. */
        private val TYPE_NAME = Regex("^[A-Za-z][A-Za-z0-9]*$")

        /**
         * The out-of-the-box metamodel, for a workspace nobody has reshaped yet.
         *
         * Covers the four types an architecture graph normally starts from — capabilities,
         * applications, the interfaces between them and the components beneath them — because that is
         * the subset worth converting first and the one whose relations close over each other.
         *
         * Treat it as a starting point, not a schema. A workspace with a custom type, a renamed
         * field, or the newer `Service`/`Product` types needs its own configuration file.
         */
        val DEFAULTS = PullConfig(
            types = listOf(
                TypeSelection(
                    name = "BusinessCapability",
                    fields = listOf("level"),
                    relations = listOf(
                        "relToChild", "relToParent",
                        "relBusinessCapabilityToApplication",
                    ),
                ),
                TypeSelection(
                    name = "Application",
                    fields = listOf("functionalSuitability", "technicalSuitability"),
                    lifecycle = true,
                    // Kept to the relations the documented metamodel is clearest about. A field name
                    // this workspace does not have is a GraphQL validation error that fails the whole
                    // query for this type, so a speculative entry here is expensive — better to add
                    // one after checking it with `print-query`.
                    relations = listOf(
                        "relToChild", "relToParent",
                        "relApplicationToBusinessCapability",
                        "relApplicationToITComponent",
                        "relApplicationToInterface",
                    ),
                ),
                TypeSelection(
                    name = "Interface",
                    fields = listOf("interfaceType", "frequency"),
                    relations = listOf(
                        "relInterfaceToProviderApplication",
                        "relInterfaceToConsumerApplication",
                        "relInterfaceToITComponent",
                        "relInterfaceToDataObject",
                    ),
                ),
                TypeSelection(
                    name = "ITComponent",
                    // `category` moved from fields: to subType:. It was never an ordinary attribute — it
                    // is where `software`, `hardware` and `service` live, which are ITComponent's
                    // subtypes. As a field it reached the graph as a string in the author's namespace; as
                    // the subtype it reaches a class.
                    //
                    // This is the one type DEFAULTS claims a subtype field for, because it is the one the
                    // standard metamodel documents a subtype set for *and* the one this config already
                    // shipped `category` on, so the field is known to exist. Application's three subtypes
                    // are optional and off by default upstream, so a workspace that has not added them may
                    // have no `category` on Application at all — and a field a type does not declare fails
                    // the whole query for that type. `introspect` reads the real schema and sets this
                    // wherever it is actually there, which is the reliable way to get the rest.
                    subTypeField = DEFAULT_SUBTYPE_FIELD,
                    lifecycle = true,
                    relations = listOf(
                        "relToChild", "relToParent",
                        "relITComponentToApplication",
                        "relITComponentToProvider",
                    ),
                ),
            ),
        )

        /** [DEFAULTS], or the configuration in [file] when one was given. */
        fun loadOrDefaults(file: File?): PullConfig {
            if (file == null) return DEFAULTS
            require(file.exists()) { "Pull configuration not found: ${file.absolutePath}" }
            val root = Yaml().load<Any>(file.readText()) as? Map<*, *>
                ?: throw IllegalArgumentException(
                    "Pull configuration ${file.name} is empty or is not a YAML mapping."
                )

            val types = (root["types"] as? List<*>).orEmpty().mapNotNull { entry ->
                val map = entry as? Map<*, *> ?: return@mapNotNull null
                val name = map["name"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException(
                        "A types: entry in ${file.name} has no name:. Each entry names one fact " +
                            "sheet type, e.g. '- name: Application'."
                    )
                TypeSelection(
                    name = name,
                    fields = strings(map["fields"]),
                    relations = strings(map["relations"]),
                    lifecycle = map["lifecycle"] as? Boolean ?: false,
                    subTypeField = subTypeField(map["subType"]),
                )
            }

            return PullConfig(
                pageSize = (root["pageSize"] as? Number)?.toInt() ?: DEFAULT_PAGE_SIZE,
                baseFields = strings(root["baseFields"]).ifEmpty { DEFAULT_BASE_FIELDS },
                tags = root["tags"] as? Boolean ?: true,
                subscriptions = root["subscriptions"] as? Boolean ?: true,
                completion = root["completion"] as? Boolean ?: true,
                // An empty types: is left empty rather than defaulted. A file that lists none is
                // asking for none, and quietly substituting four would pull data nobody selected.
                types = types.ifEmpty { if (root.containsKey("types")) emptyList() else DEFAULTS.types },
            )
        }

        private fun strings(raw: Any?): List<String> =
            (raw as? List<*>).orEmpty().mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }

        /**
         * The field a `subType:` entry names, or null for none.
         *
         * A string names the field. `subType: true` is accepted as shorthand for
         * [DEFAULT_SUBTYPE_FIELD], because it sits beside `lifecycle: true` in the same entry and reads as
         * the same kind of switch — requiring a field name for one and a boolean for the other is a
         * papercut. `subType: false` and an absent key both mean none.
         */
        private fun subTypeField(raw: Any?): String? = when (raw) {
            null -> null
            is Boolean -> if (raw) DEFAULT_SUBTYPE_FIELD else null
            else -> raw.toString().trim().takeIf { it.isNotEmpty() }
        }
    }
}
