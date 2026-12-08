package archi.linked.leanix.pull

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * Reads the workspace's own GraphQL schema, so a pull configuration can be written from what the tenant
 * actually has rather than from what the documentation describes.
 *
 * ## Why introspection rather than a data-model endpoint
 *
 * A LeanIX metamodel is configured per tenant: types renamed, types added, relations named after the pair
 * they join. Everything else in this tool treats that as a fact to be configured around, which leaves one
 * gap — the configuration itself is still written by hand, and a field name that does not exist is a GraphQL
 * validation error that fails the whole query for that type.
 *
 * GraphQL introspection closes it, and is the right source for three reasons: it is a standard part of the
 * protocol rather than a LeanIX endpoint that could move, it is served by the same URL with the same
 * credentials the pull already uses, and it describes **exactly what the API will accept** — which is the
 * thing that actually breaks. A separate data-model description could disagree with the schema; the schema
 * cannot disagree with itself.
 *
 * ## What counts as a fact sheet type
 *
 * An object type implementing the `BaseFactSheet` interface. That is how the API models it — the
 * documentation describes `allFactSheets` as returning nodes of that interface — and it is why
 * [FACT_SHEET_INTERFACE] is matched rather than a naming convention: a tenant's `ProductFamily` is a fact
 * sheet type and nothing in its name says so.
 *
 * A schema that names the interface differently yields no types rather than wrong ones, and
 * [IntrospectCommand] reports that plainly instead of writing an empty configuration.
 */
object SchemaIntrospection {

    /** The interface every fact sheet type implements. */
    const val FACT_SHEET_INTERFACE = "BaseFactSheet"

    /**
     * A relation field is named for the pair it joins, `rel<A>To<B>`, or is one of the two hierarchy fields.
     *
     * Matched on the prefix rather than the full pattern, deliberately: a tenant can name a relation field
     * anything beginning `rel`, and the point of introspecting is to find the names that are *not* in the
     * documented set. The converter's mapping table is where a name is interpreted; here it is only
     * collected.
     */
    private val RELATION_FIELD = Regex("^rel[A-Z].*")

    /**
     * The field a fact sheet's subtype rides on, when the type declares one.
     *
     * Matched by name because that is all the schema offers: `category` is an ordinary enum field, with
     * nothing marking it as the one that carries the subtype. That makes this the one naming convention
     * this object relies on, and it is a safe one — it is the field LeanIX's own subtype facet filters on,
     * and a workspace that renamed it says so in the generated configuration instead.
     */
    const val SUBTYPE_FIELD = PullConfig.DEFAULT_SUBTYPE_FIELD

    /** One fact sheet type as the workspace's schema declares it. */
    data class FactSheetType(
        val name: String,
        /** Fields that resolve to a scalar or an enum, so they can be requested directly. */
        val scalarFields: List<String>,
        /** Fields whose names mark them as relations to other fact sheets. */
        val relationFields: List<String>,
        /** Whether the type has a `lifecycle` field. */
        val hasLifecycle: Boolean,
    ) {

        /**
         * The subtype field this type declares, or null when it declares none.
         *
         * Read from the schema rather than assumed, which is the point of introspecting: Application's
         * subtypes are optional upstream and off by default, so whether the field is there at all is a
         * per-workspace fact. A type without it gets no `subType:` line and no failed query.
         */
        val subTypeField: String? get() = SUBTYPE_FIELD.takeIf { it in scalarFields }
    }

    /** The introspection query. Deliberately minimal: type names, interfaces, and each field's type kind. */
    val QUERY: String = """
        query introspectFactSheetTypes {
          __schema {
            types {
              name
              kind
              interfaces { name }
              fields(includeDeprecated: false) {
                name
                type { kind name ofType { kind name ofType { kind name } } }
              }
            }
          }
        }
    """.trimIndent()

    /**
     * The fact sheet types in an introspection response, sorted by name.
     *
     * @param data the `data` object of the introspection response
     */
    fun factSheetTypes(data: JsonObject): List<FactSheetType> {
        val types = data.getAsJsonObject("__schema")
            ?.get("types")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IllegalArgumentException(
                "The introspection response carried no __schema.types array. Introspection may be " +
                    "disabled on this endpoint."
            )

        return types.mapNotNull { element ->
            val type = element.asObjectOrNull() ?: return@mapNotNull null
            if (type.string("kind") != "OBJECT") return@mapNotNull null
            val name = type.string("name") ?: return@mapNotNull null
            // Introspection's own bookkeeping types.
            if (name.startsWith("__")) return@mapNotNull null

            val implementsFactSheet = type.get("interfaces")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.any { it.asObjectOrNull()?.string("name") == FACT_SHEET_INTERFACE } ?: false
            if (!implementsFactSheet) return@mapNotNull null

            val fields = type.get("fields")?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()
            val scalars = mutableListOf<String>()
            val relations = mutableListOf<String>()
            var lifecycle = false

            for (fieldElement in fields) {
                val field = fieldElement.asObjectOrNull() ?: continue
                val fieldName = field.string("name") ?: continue
                when {
                    RELATION_FIELD.matches(fieldName) -> relations += fieldName
                    fieldName == "lifecycle" -> lifecycle = true
                    isScalar(field.getAsJsonObject("type")) -> scalars += fieldName
                }
            }

            FactSheetType(
                name = name,
                scalarFields = scalars.sorted(),
                relationFields = relations.sorted(),
                hasLifecycle = lifecycle,
            )
        }.sortedBy { it.name }
    }

    /**
     * Whether a field's type resolves to a scalar or an enum.
     *
     * Unwraps `NON_NULL` and `LIST` to reach the named type, because a field declared `[String!]!` is still a
     * field a query can ask for as a bare name. Anything that resolves to an object or an interface is left
     * out: it needs a sub-selection, and guessing one is how a generated configuration becomes an invalid
     * query.
     */
    private fun isScalar(type: JsonObject?): Boolean {
        var current: JsonObject = type ?: return false
        repeat(MAX_TYPE_DEPTH) {
            val kind = current.string("kind") ?: return false
            if (kind == "SCALAR" || kind == "ENUM") return true
            if (kind != "NON_NULL" && kind != "LIST") return false
            current = current.getAsJsonObject("ofType") ?: return false
        }
        return false
    }

    /**
     * How deep the wrapper chain is followed.
     *
     * Three is enough for every form GraphQL can produce here — `[String!]!` is two wrappers — and the query
     * above only requests three levels of `ofType`, so a deeper chain could not be read anyway.
     */
    private const val MAX_TYPE_DEPTH = 3

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonElement.asObjectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject
}
