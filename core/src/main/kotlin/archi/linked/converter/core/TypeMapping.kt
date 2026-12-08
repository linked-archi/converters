package archi.linked.converter.core

import org.slf4j.LoggerFactory
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.io.FileInputStream

/**
 * Represents a type-mapping YAML file that controls how source notation types
 * are mapped to domain ontology IRIs.
 *
 * This is the unified superset of all converter-specific mapping structures.
 * Each converter uses the sections relevant to it.
 *
 * YAML structure:
 * ```yaml
 * namespaces:
 *   ont: https://custom.linked.archi/ont#
 *
 * vocab:
 *   arch:Element: https://custom.linked.archi/ont#Element
 *
 * elements:
 *   BusinessActor: https://example.org/ontology#BusinessActor
 *
 * relationships:
 *   Serving: https://example.org/ontology#Serving
 *
 * predicates:
 *   Serving: https://example.org/ontology#serves
 *
 * qualifiedPredicates:
 *   Serving: https://example.org/ontology#qualifiedServing
 *
 * views:
 *   Diagram: https://example.org/ontology#DiagramView
 *
 * metadata-predicates:
 *   title: http://purl.org/dc/terms/title
 *
 * object-properties:
 *   - arch:architectureState
 *   - ':realizes'
 *
 * spec-relations:
 *   deployedTo: Resource
 *
 * spec-literals:
 *   - tier
 * ```
 */
data class TypeMapping(
    val elements: Map<String, String> = emptyMap(),
    val relationships: Map<String, String> = emptyMap(),
    val predicates: Map<String, String> = emptyMap(),
    val qualifiedPredicates: Map<String, String> = emptyMap(),
    val views: Map<String, String> = emptyMap(),
    val namespaces: Map<String, String> = emptyMap(),
    val vocab: Map<String, String> = emptyMap(),
    val metadataPredicates: Map<String, String> = emptyMap(),
    /**
     * Property keys whose **value** is a reference rather than a string, from `object-properties:`.
     *
     * A property key normally promotes to a predicate carrying a literal, which is right for a cost
     * centre and wrong for anything naming another resource. Declaring a key here says the value is an
     * IRI, so `arch:architectureState = arch:Target` reaches the graph as a link into the published
     * state vocabulary rather than as the string `"Target"` — which would violate that property's
     * `rdfs:range` and lose the join.
     *
     * **Declared, not inferred.** Whether a predicate is an `owl:ObjectProperty` could in principle be
     * read from the ontology, and deliberately is not:
     *
     * - Conversion is offline. Only `validate` fetches ontologies, so inferring here would make the
     *   same model convert differently depending on whether a network was reachable.
     * - It cannot work for an organisation's own unpublished vocabulary, which is most of what
     *   `--ns-vocab` exists for.
     * - It contradicts the rule every other extension route follows: *links and literals are stated,
     *   not inferred* — `CC-4711` and `CAP-1` are both bare strings, and only the author knows which is
     *   which.
     *
     * Keys are matched **as authored** in the model, so a key written `:realizes` is declared
     * `':realizes'` and one written `arch:architectureState` is declared as that. There is no
     * normalisation, because two spellings of a key are two keys everywhere else in this file.
     */
    val objectProperties: Set<String> = emptySet(),
    /**
     * Custom `spec` keys to read as relationships, from `spec-relations:`, mapped to the entity kind
     * a bare reference in that field defaults to.
     *
     * Read by the Backstage converter only, where a descriptor may carry a house field the published
     * descriptor format does not declare — `deployedTo`, `maintainedBy` — which Backstage
     * [permits but advises against](https://github.com/backstage/backstage/blob/master/docs/features/software-catalog/extending-the-model.md#adding-new-fields-to-the-spec-object-of-an-existing-kind).
     * The value is the field's default kind, playing the part the descriptor format's documented
     * default plays for `spec.owner` (`Group`) or `spec.system` (`System`): a reference that omits its
     * kind takes this one.
     *
     * **Declared, not inferred**, for the reason [objectProperties] is. A `spec` key the converter has
     * no mapping for could in principle be read automatically and its value emitted as a literal, and
     * deliberately is not: only the author knows whether `prod-cluster` names another entity or is a
     * string, and guessing wrong produces either a dangling edge or a literal where a join was meant.
     * Listing the key here is what says it is a reference.
     *
     * A field declared here that a descriptor does not carry is silent — the declaration is a
     * standing statement about the catalog's schema, not an assertion that every entity uses it.
     */
    val specRelations: Map<String, String> = emptyMap(),
    /**
     * Custom `spec` keys to read as entity properties carrying a literal, from `spec-literals:`.
     *
     * The counterpart of [specRelations], and the reason both exist: `deployedTo: prod-cluster` and
     * `tier: gold` are the same YAML shape, so which one names another entity is the author's to say.
     * A key listed here is emitted as a literal on the entity; one under `spec-relations:` becomes an
     * edge. Declaring a key under both is ambiguous and is reported rather than resolved.
     *
     * A **list**, not a map, because unlike [specRelations] there is nothing per-key to configure: a
     * literal has no default kind, and its datatype is not declared either.
     *
     * **The datatype comes from YAML, not from here.** The parser hands over the value as the YAML
     * loader resolved it — `42` an integer, `true` a boolean, `2024-01-01` a date, `gold` a string —
     * and the emitter maps that onto the matching XSD type. Declaring it would let the configuration
     * disagree with the file, and the file is the fact. Quoting in the catalog is how an author forces
     * a string, which is also the remedy for YAML 1.1's implicit typing of `yes`/`no`/`on`/`off` as
     * booleans.
     *
     * The predicate comes from `predicates:` keyed by the field name, or from `--ns-vocab` plus the
     * name, exactly as it does for a relation field.
     */
    val specLiterals: Set<String> = emptySet(),
    /**
     * Custom `metadata` keys to read as entity properties carrying a literal, from `metadata-literals:`.
     *
     * The `metadata` object is open for extension in Backstage exactly as `spec` is, so a descriptor may
     * carry a house key there too. Declared separately from [specLiterals] rather than sharing one list,
     * because `metadata.tier` and `spec.tier` are different statements and one declaration must not
     * silently answer for both.
     *
     * No relation counterpart. A `metadata` key naming another entity is not a shape Backstage's own
     * guidance encourages — references belong in `spec` or in `metadata.labels`, whose purpose it calls
     * out — so this reads literals only. Predicate resolution and datatype handling are identical to
     * [specLiterals].
     */
    val metadataLiterals: Set<String> = emptySet(),
) {
    companion object {
        private val log = LoggerFactory.getLogger(TypeMapping::class.java)

        val EMPTY = TypeMapping()

        /**
         * Loads a type-mapping YAML from [file], or returns an empty mapping if [file] is null.
         */
        fun loadOrEmpty(file: File?): TypeMapping {
            if (file == null) return EMPTY
            require(file.exists()) { "Type mapping file does not exist: ${file.absolutePath}" }
            FileInputStream(file).use { fis ->
                val root = Yaml().load<Any>(fis) ?: return EMPTY
                if (root !is Map<*, *>) {
                    log.warn("Ignoring mapping file: root is not a map.")
                    return EMPTY
                }
                return TypeMapping(
                    elements = readMap(root, "elements"),
                    relationships = readMap(root, "relationships"),
                    predicates = readMap(root, "predicates"),
                    qualifiedPredicates = readMap(root, "qualifiedPredicates"),
                    views = readMap(root, "views"),
                    namespaces = readMap(root, "namespaces"),
                    vocab = readMap(root, "vocab"),
                    metadataPredicates = readMap(root, "metadata-predicates"),
                    objectProperties = readSet(root, "object-properties"),
                    specRelations = readMap(root, "spec-relations"),
                    specLiterals = readSet(root, "spec-literals"),
                    metadataLiterals = readSet(root, "metadata-literals"),
                )
            }
        }

        /**
         * A YAML list of strings, or a single string, at [key].
         *
         * A single value is accepted for the same reason `formerIds:` accepts one: declaring exactly one
         * object property is the common first step, and requiring a list for it is a papercut.
         */
        private fun readSet(root: Map<*, *>, key: String): Set<String> =
            when (val raw = root[key]) {
                null -> emptySet()
                is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }.toSet()
                else -> setOfNotNull(raw.toString().trim().takeIf { it.isNotEmpty() })
            }

        private fun readMap(root: Map<*, *>, key: String): Map<String, String> {
            val m = root[key] as? Map<*, *> ?: return emptyMap()
            return m.entries.mapNotNull { (k, v) ->
                val ks = k?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val vs = v?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                ks to vs
            }.toMap()
        }
    }

    // ---- Lookup helpers ----

    /**
     * Resolves element class IRI by type key. Falls back to [fallbackNs] + capitalized key.
     */
    fun elementClassIri(typeKey: String, fallbackNs: String): String =
        elements[typeKey] ?: "${fallbackNs}${typeKey.replaceFirstChar { it.uppercaseChar() }}"

    /**
     * Resolves element class IRI with no fallback (returns null if unmapped).
     */
    fun elementClassIriOrNull(typeKey: String): String? = elements[typeKey]

    /**
     * Resolves relationship class IRI by type key. Falls back to [fallbackNs] + capitalized key.
     */
    fun relationshipClassIri(typeKey: String, fallbackNs: String): String =
        relationships[typeKey] ?: "${fallbackNs}${typeKey.replaceFirstChar { it.uppercaseChar() }}"

    /**
     * Resolves relationship class IRI with no fallback (returns null if unmapped).
     */
    fun relationshipClassIriOrNull(typeKey: String): String? = relationships[typeKey]

    /** Whether [key], as authored in the model, was declared under `object-properties:`. */
    fun isObjectProperty(key: String): Boolean = key in objectProperties

    /**
     * The default entity kind for a bare reference in the custom `spec` field [key], or null when the
     * field was not declared under `spec-relations:`.
     */
    fun specRelationKind(key: String): String? = specRelations[key]

    /** Whether the custom `spec` field [key] was declared under `spec-literals:`. */
    fun isSpecLiteral(key: String): Boolean = key in specLiterals

    /** Whether the custom `metadata` field [key] was declared under `metadata-literals:`. */
    fun isMetadataLiteral(key: String): Boolean = key in metadataLiterals

    /** Whether [key] was declared under both `spec-relations:` and `spec-literals:`, which is ambiguous. */
    fun isAmbiguousSpecField(key: String): Boolean = specRelations.containsKey(key) && key in specLiterals

    fun predicateIri(typeKey: String): String? = predicates[typeKey]
    fun qualifiedPredicateIri(typeKey: String): String? = qualifiedPredicates[typeKey]
    fun viewTypeIri(typeKey: String): String? = views[typeKey]

    /**
     * Resolves a vocab override or returns the [default].
     */
    fun vocabIri(key: String, default: String): String = vocab[key] ?: default

    /**
     * Resolves a metadata predicate override or returns the [default].
     */
    fun metadataPredicateIri(field: String, default: String): String = metadataPredicates[field] ?: default

    /**
     * Extracts distinct namespace IRIs from all mapped type IRIs, generating prefixes m, m1, m2, ...
     */
    fun mappedNamespaces(): Map<String, String> {
        val all = elements.values + relationships.values + views.values + predicates.values + qualifiedPredicates.values
        return all
            .mapNotNull { iri ->
                val idx = maxOf(iri.lastIndexOf('#'), iri.lastIndexOf('/'))
                if (idx < 0) null else iri.substring(0, idx + 1)
            }
            .distinct()
            .mapIndexed { i, ns -> "m${if (i == 0) "" else "$i"}" to ns }
            .toMap()
    }
}
