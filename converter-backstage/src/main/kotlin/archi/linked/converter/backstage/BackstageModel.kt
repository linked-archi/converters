package archi.linked.converter.backstage

import java.io.File

/**
 * Intermediate model for Backstage catalog entities.
 *
 * Backstage entities follow the kind/namespace/name triple:
 * - kind: Component, System, API, Resource, Domain, Group, User
 * - namespace: default or custom
 * - name: unique within namespace+kind
 */
data class BackstageModel(
    val modelId: String,
    val sourceFile: String,
    val entities: List<BackstageEntity>,
    val relationships: List<BackstageRelation>
)

data class BackstageEntity(
    val kind: String,           // Component, System, API, Resource, Domain, Group, User, Template, Location, or a house kind
    val name: String,           // entity name (stable ID)
    val namespace: String,      // usually "default"
    val title: String?,         // display name
    val description: String?,
    val type: String?,          // spec.type token — well-known meaning varies by kind, see BackstageWellKnown
    val lifecycle: String?,     // spec.lifecycle token, e.g. "production", "experimental", "deprecated"
    val owner: String?,         // ref to Group/User
    val system: String?,        // ref to System (for Components, APIs, Resources)
    val domain: String?,        // ref to Domain (for Systems)
    val tags: List<String> = emptyList(),
    /**
     * `metadata.uid` / `metadata.etag` — output-only fields the catalog API assigns. Rarely present
     * in an authored descriptor file, but a lift converting a catalog API dump may have them.
     */
    val uid: String? = null,
    val etag: String? = null,
    /**
     * `metadata.annotations`, kept as the raw key/value map. Well-known annotations are lifted to
     * named `bs:` properties by [LinkedArchiEmitter]; unrecognised keys are left unmapped rather
     * than guessed at, since the annotation vocabulary is explicitly open-ended.
     */
    val annotations: Map<String, String> = emptyMap(),
    /**
     * `metadata.labels`, kept as the raw key/value map.
     *
     * A documented field on every kind, whose values are always strings — Backstage borrows Kubernetes'
     * label semantics, and states the restriction outright. The ontology publishes
     * [`bs:label`](https://meta.linked.archi/backstage/onto#label) as an *abstract super-property* for
     * them, which is deliberately not a predicate to emit: a key/value pair has no home on a
     * super-property. Each key therefore becomes its own predicate, exactly as an annotation with no
     * published term does. See [LinkedArchiEmitter.emitLabels].
     */
    val labels: Map<String, String> = emptyMap(),
    /** `spec.profile` — optional display info on a User or Group. */
    val profile: BackstageProfile? = null,
    /** `spec.definition` — required on an API, the machine-readable interface document. */
    val definition: String? = null,
    /** `metadata.links` — external hyperlinks related to the entity. */
    val links: List<BackstageLink> = emptyList(),
    /** `spec.subcomponentOf` — ref to the component this Component is part of. */
    val subcomponentOf: String? = null,
    /** `spec.subdomainOf` — ref to the domain this Domain is part of. */
    val subdomainOf: String? = null,
    /** `spec.parent` — ref to the immediate parent Group in the org hierarchy. */
    val parent: String? = null,
    /** `spec.visibility` — an API's consumption scope: `public`, `restricted`, or `private`. */
    val visibility: String? = null,
    /**
     * A Location's `spec.target` and `spec.targets`, in that order: the places it points the catalog
     * to, each an absolute path or URL, or a path relative to the location. Empty for any other kind.
     */
    val locationTargets: List<String> = emptyList(),
    /** A Location's `spec.presence`: `required` or `optional`. Null for any other kind, or when absent. */
    val presence: String? = null,
    /**
     * Every `spec` key this converter has no mapping for, with its values as authored.
     *
     * Backstage
     * [permits a house field in `spec`](https://github.com/backstage/backstage/blob/master/docs/features/software-catalog/extending-the-model.md#adding-new-fields-to-the-spec-object-of-an-existing-kind)
     * — a kind's schema does not forbid unknown keys and the catalog stores them — so a real
     * descriptor may carry `deployedTo` or `maintainedBy` beside the documented fields. They are
     * captured here verbatim rather than interpreted, because whether a value names another entity or
     * is a string is not decidable from the value: `--type-mapping`'s `spec-relations:` is what says
     * which, and that configuration reaches the emitter rather than the parser.
     *
     * Always a list, so a scalar and a single-item list are one shape downstream — the multi-valued
     * case (two deployment targets) is the one that motivated reading these at all.
     *
     * **As the YAML loader resolved them**, not as strings. `42` arrives an `Integer`, `true` a
     * `Boolean`, `2024-01-01` a `Date`, `gold` a `String`. That is what lets a field declared under
     * `spec-literals:` reach the graph with the right XSD datatype without anyone declaring one: the
     * catalog already said. A field declared under `spec-relations:` takes `toString()` of the same
     * value, a reference being textual by nature.
     *
     * An empty list means the key was present but held nothing readable — an empty value, or a nested
     * mapping. Kept rather than dropped so the emitter can report it: a key the converter discarded
     * silently is indistinguishable from one the catalog never carried.
     */
    val customSpecFields: Map<String, List<Any>> = emptyMap(),
    /**
     * Every `metadata` key this converter has no mapping for, with its values as authored.
     *
     * The `metadata` object is
     * [open for extension](https://github.com/backstage/backstage/blob/master/docs/features/software-catalog/extending-the-model.md#adding-new-fields-to-the-metadata-object)
     * just as `spec` is — Backstage stores unknown keys there verbatim and cautions against relying on
     * it — so the same treatment applies: captured as authored, emitted only where `metadata-literals:`
     * declares the key, and reported otherwise rather than vanishing.
     *
     * Kept apart from [customSpecFields] because `metadata.tier` and `spec.tier` are two different
     * statements, and one declaration must not silently serve both.
     */
    val customMetadataFields: Map<String, List<Any>> = emptyMap(),
    /**
     * `status.items` — the catalog's own report on ingesting this entity. Empty for an authored file.
     *
     * See [BackstageStatusItem]. Read because a lift of a catalog API dump otherwise discards the one
     * field that says whether the entity it just converted was ingested cleanly.
     */
    val statusItems: List<BackstageStatusItem> = emptyList(),
    /**
     * The catalog file this entity was read from.
     *
     * Recorded per entity rather than per model because [BackstageParser.parseDirectory] converts
     * every file under a directory into **one** model: the model's own `sourceFile` names the
     * directory, so without this the origin of an individual entity is not recoverable. The emitter
     * uses it to point each entity at the `prov:Entity` for its own file.
     *
     * Nullable for a caller that builds a model without a file behind it, which is only ever a test.
     */
    val sourceFile: File? = null,
)

/**
 * One entry of the read-only `status.items` array, as a catalog API dump carries it.
 *
 * Never present in an authored descriptor: the catalog's own ingestion writes it, chiefly to report
 * errors and warnings back to the reader. It says nothing about architecture and everything about the
 * health of the pipeline that produced the entity, which is why it lands beside the provenance rather
 * than among the entity's own properties.
 *
 * The optional `error` object is deliberately not read. It is a serialised exception — name, message,
 * stack — whose shape Backstage does not fix, and a stack trace in an architecture graph is noise. The
 * `message` carries the same information in the form a human reads.
 */
data class BackstageStatusItem(
    /** `type` — an arbitrary key naming the system that contributed the item, prefixed by convention. */
    val type: String?,
    /** `level` — `info`, `warning` or `error`. */
    val level: String?,
    /** `message` — a brief description intended for a person. */
    val message: String?,
)

/** `spec.profile` on a User or Group — display info, all fields optional. */
data class BackstageProfile(
    val displayName: String? = null,
    val email: String? = null,
    val picture: String? = null,
)

/** One entry of `metadata.links`. Only `url` is required by the descriptor format. */
data class BackstageLink(
    val url: String,
    val title: String? = null,
    val icon: String? = null,
    val type: String? = null,
)

/**
 * What a relationship points at.
 *
 * Every relationship a descriptor's documented fields produce ends at another catalog entity, so this
 * existed as a plain [BackstageEntityRef] until custom `spec` fields were read. A house field's value
 * resolves by the same rules an extension value does — a prefixed name against `namespaces:`, an
 * absolute IRI, otherwise an entity reference — and the first two of those name something the catalog
 * does not contain. `deployedTo: https://k8s.example.com/clusters/prod` is a legitimate statement about
 * a component, and there is no entity triplet for it.
 */
sealed interface RelationEndpoint {

    /** An entity of the catalog, identified by its triplet. */
    data class Entity(val ref: BackstageEntityRef) : RelationEndpoint

    /**
     * A resource outside the catalog, already an IRI.
     *
     * Only reachable from a custom `spec` field, and only when the value resolved as a CURIE or an
     * absolute IRI. No `bs:` triples describe it: it is a node this graph points at, not one it
     * defines.
     */
    data class External(val iri: String) : RelationEndpoint
}

/**
 * A relationship derived from a `spec` field or a well-known annotation.
 *
 * The source is always a resolved reference rather than the string the catalog wrote, because the same
 * entity can be referred to in several ways and only the triplet says which entity is meant. See
 * [BackstageEntityRef]. The target is a [RelationEndpoint], since a custom field may point outside the
 * catalog.
 */
data class BackstageRelation(
    val type: String,               // ownedBy, partOfSystem, consumesAPI, providesAPI, dependsOn,
                                     // belongsToDomain, memberOf, childOf, subcomponentOf, subdomainOf,
                                     // techdocsDelegatedTo, or a custom spec field name
    val source: BackstageEntityRef,
    val target: RelationEndpoint,
    /**
     * Attributes of the relationship itself rather than of either endpoint — currently only
     * `techdocsEntityPath`, from `backstage.io/techdocs-entity-path`, which is meaningless without
     * the delegation edge it deep-links into. Empty for every other relationship type.
     */
    val attributes: Map<String, String> = emptyMap(),
    /**
     * The catalog file this relationship was derived from — see [BackstageEntity.sourceFile].
     *
     * A relationship is an `arch:QualifiedRelationship` and a model concept in its own right, so its
     * origin is as much a fact about it as an element's is about the element. It is the file holding
     * the `spec` field the edge came from, which for `spec.children` and `spec.members` is the file
     * of the *target* group rather than of the source.
     */
    val sourceFile: File? = null,
) {
    /**
     * A relationship to another catalog entity — every relationship a documented `spec` field derives.
     *
     * Present so those call sites read as they did before an endpoint could be external, rather than
     * wrapping a reference at each one.
     */
    constructor(
        type: String,
        source: BackstageEntityRef,
        target: BackstageEntityRef,
        attributes: Map<String, String> = emptyMap(),
        sourceFile: File? = null,
    ) : this(type, source, RelationEndpoint.Entity(target), attributes, sourceFile)

    /** The target's entity reference, or null when it is outside the catalog. */
    val targetRef: BackstageEntityRef? get() = (target as? RelationEndpoint.Entity)?.ref
}
