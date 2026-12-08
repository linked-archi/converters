package archi.linked.converter.backstage

/**
 * Resolves Backstage's well-known, YAML-token vocabularies onto the named individuals published in
 * the Backstage ontology (0.3.0) — `bs:ComponentType`, `bs:APIType`, `bs:ResourceType`,
 * `bs:GroupType`, `bs:SystemType`, `bs:DomainType`, `bs:LifecycleState`, `bs:ApiVisibility`, and a
 * Location's `bs:LocationType` and `bs:LocationPresence` — and carries the well-known annotation keys
 * the ontology lifts to named `bs:` properties.
 *
 * Every one of these `spec.type` vocabularies is open per the descriptor format ("no enforced set of
 * values", left to the adopting organisation), so an unrecognised token is not an error: it mints an
 * individual derived from the token, typed as the vocabulary's class so `sh:class` shapes are
 * satisfied without the published ontology's ground facts to lean on. It is minted under `--ns-vocab`,
 * never in [LinkedArchiEmitter.BS_NS]: the ontology names its own individuals, and its scope notes on
 * resource, group, system and domain types and on lifecycle states tell adopters to add theirs "in
 * their own namespace". Without `--ns-vocab` the value is left out and reported. Lifecycle, API
 * visibility and location presence are the exceptions with a closed severity in the shapes (`sh:in`,
 * Warning for lifecycle and Violation for the other two) — see the shapes' own rationale — so an
 * unknown token there is reported either way: by the shape when it is minted under `--ns-vocab`, and by
 * the run when it is left out.
 */
object BackstageWellKnown {

    /** One vocabulary of named individuals: known tokens, and how an unknown one is minted. */
    private class Vocabulary(
        val known: Map<String, String>,
        /** Appended to the derived local name for an unknown token, e.g. "ResourceType". Empty for
         *  vocabularies whose known individuals carry no suffix (API types: `OpenAPI`, `GRPC`, …). */
        val unknownSuffix: String,
        /** The vocabulary's own class local name, e.g. "ResourceType" — `rdf:type` for a minted individual. */
        val classLocalName: String,
    )

    private val COMPONENT_TYPE = Vocabulary(
        known = mapOf("service" to "ServiceType", "website" to "WebsiteType", "library" to "LibraryType"),
        unknownSuffix = "ComponentType", classLocalName = "ComponentType",
    )
    private val API_TYPE = Vocabulary(
        known = mapOf("openapi" to "OpenAPI", "asyncapi" to "AsyncAPI", "graphql" to "GraphQL", "grpc" to "GRPC"),
        unknownSuffix = "", classLocalName = "APIType",
    )
    private val RESOURCE_TYPE = Vocabulary(
        known = mapOf(
            "database" to "DatabaseResourceType",
            "s3-bucket" to "S3BucketResourceType",
            "kubernetes-cluster" to "KubernetesClusterResourceType",
        ),
        unknownSuffix = "ResourceType", classLocalName = "ResourceType",
    )
    private val GROUP_TYPE = Vocabulary(
        known = mapOf(
            "team" to "TeamGroupType",
            "business-unit" to "BusinessUnitGroupType",
            "product-area" to "ProductAreaGroupType",
            "root" to "RootGroupType",
        ),
        unknownSuffix = "GroupType", classLocalName = "GroupType",
    )
    private val SYSTEM_TYPE = Vocabulary(
        known = mapOf(
            "product" to "ProductSystemType",
            "service" to "ServiceSystemType",
            "feature-set" to "FeatureSetSystemType",
        ),
        unknownSuffix = "SystemType", classLocalName = "SystemType",
    )
    private val DOMAIN_TYPE = Vocabulary(
        known = mapOf(
            "product-area" to "ProductAreaDomainType",
            "product-group" to "ProductGroupDomainType",
            "bundle" to "BundleDomainType",
        ),
        unknownSuffix = "DomainType", classLocalName = "DomainType",
    )
    private val LIFECYCLE_STATE = Vocabulary(
        known = mapOf("experimental" to "Experimental", "production" to "Production", "deprecated" to "DeprecatedState"),
        unknownSuffix = "", classLocalName = "LifecycleState",
    )
    private val API_VISIBILITY = Vocabulary(
        known = mapOf("public" to "Public", "restricted" to "Restricted", "private" to "Private"),
        unknownSuffix = "", classLocalName = "ApiVisibility",
    )
    /** A Location's `spec.type`: the two types the catalog documents, and any an integration adds. */
    private val LOCATION_TYPE = Vocabulary(
        known = mapOf("url" to "UrlLocationType", "file" to "FileLocationType"),
        unknownSuffix = "LocationType", classLocalName = "LocationType",
    )
    /** A Location's `spec.presence`, which the schema closes at these two values. */
    private val LOCATION_PRESENCE = Vocabulary(
        known = mapOf("required" to "RequiredPresence", "optional" to "OptionalPresence"),
        unknownSuffix = "Presence", classLocalName = "LocationPresence",
    )

    /**
     * The individual [token] resolves to.
     *
     * @return the local name to mint an IRI from, and — only when [token] was not one of the known
     *   values — the vocabulary's own class local name, so the caller also emits `rdf:type` on the
     *   minted individual. Null when a known token resolved, since the published ontology already
     *   types that individual.
     */
    private fun resolve(token: String, vocab: Vocabulary): Pair<String, String?> {
        val normalized = token.trim().lowercase()
        vocab.known[normalized]?.let { return it to null }
        val derived = normalized.split('-', '_', ' ')
            .filter { it.isNotBlank() }
            .joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
        return "$derived${vocab.unknownSuffix}" to vocab.classLocalName
    }

    fun componentType(token: String) = resolve(token, COMPONENT_TYPE)
    fun apiType(token: String) = resolve(token, API_TYPE)
    fun resourceType(token: String) = resolve(token, RESOURCE_TYPE)
    fun groupType(token: String) = resolve(token, GROUP_TYPE)
    fun systemType(token: String) = resolve(token, SYSTEM_TYPE)
    fun domainType(token: String) = resolve(token, DOMAIN_TYPE)
    fun lifecycleState(token: String) = resolve(token, LIFECYCLE_STATE)
    fun apiVisibility(token: String) = resolve(token, API_VISIBILITY)
    fun locationType(token: String) = resolve(token, LOCATION_TYPE)
    fun locationPresence(token: String) = resolve(token, LOCATION_PRESENCE)

    /**
     * Well-known annotation keys lifted to a single-valued `bs:` datatype property, per the
     * ontology's "Catalog Provenance Properties" and "External Identity Bridges" sections.
     *
     * Excludes the four annotations with their own handling: `backstage.io/orphan` (string "true" →
     * `xsd:boolean`), `backstage.io/techdocs-entity` and `…-entity-path` (become a relationship, not
     * an entity property — see [BackstageParser]), and `gocd.org/pipelines` (comma-separated, so
     * multi-valued rather than single).
     */
    val SIMPLE_ANNOTATION_PROPERTIES: Map<String, String> = mapOf(
        "backstage.io/managed-by-location" to "managedByLocation",
        "backstage.io/managed-by-origin-location" to "managedByOriginLocation",
        "backstage.io/view-url" to "viewUrl",
        "backstage.io/edit-url" to "editUrl",
        "backstage.io/source-location" to "sourceLocation",
        "backstage.io/source-template" to "sourceTemplate",
        "backstage.io/techdocs-ref" to "techdocsRef",
        "jenkins.io/job-full-name" to "jenkinsJobFullName",
        "circleci.com/project-slug" to "circleciProjectSlug",
        "sentry.io/project-slug" to "sentryProjectSlug",
        "rollbar.com/project-slug" to "rollbarProjectSlug",
        "sonarqube.org/project-key" to "sonarqubeProjectKey",
        "periskop.io/service-name" to "periskopServiceName",
        "vault.io/secrets-path" to "vaultSecretsPath",
        "github.com/project-slug" to "githubProjectSlug",
        "github.com/team-slug" to "githubTeamSlug",
        "github.com/user-login" to "githubUserLogin",
        "github.com/user-id" to "githubUserId",
        "gitlab.com/user-id" to "gitlabUserId",
        "backstage.io/ldap-rdn" to "ldapRdn",
        "backstage.io/ldap-uuid" to "ldapUuid",
        "backstage.io/ldap-dn" to "ldapDn",
        "graph.microsoft.com/tenant-id" to "msGraphTenantId",
        "graph.microsoft.com/group-id" to "msGraphGroupId",
        "graph.microsoft.com/user-id" to "msGraphUserId",
    )

    /** `gocd.org/pipelines` — comma-separated, one triple per pipeline name. */
    const val GOCD_PIPELINES_ANNOTATION = "gocd.org/pipelines"

    /** `backstage.io/orphan` — present with the exact string `"true"`, or absent. Never `"false"`. */
    const val ORPHAN_ANNOTATION = "backstage.io/orphan"

    /** `backstage.io/techdocs-entity` — an entity ref, the source of a `bs:TechDocsDelegation`. */
    const val TECHDOCS_ENTITY_ANNOTATION = "backstage.io/techdocs-entity"

    /** `backstage.io/techdocs-entity-path` — an attribute of that delegation, not of either entity. */
    const val TECHDOCS_ENTITY_PATH_ANNOTATION = "backstage.io/techdocs-entity-path"

    /**
     * How a relation type from the catalog API's `relations` array reaches the graph.
     *
     * @param relationType this converter's own relation type, which the emitter maps to a `bs:` class.
     *   Null for `partOf`/`hasPart`, whose class depends on the endpoints — see [partOfRelation].
     * @param swap whether source and target exchange places. True for the reverse member of each pair.
     */
    data class CanonicalRelation(val relationType: String?, val swap: Boolean)

    /**
     * The seven [well-known relation](https://backstage.io/docs/features/software-catalog/well-known-relations/)
     * pairs, mapped onto the ontology's single canonical direction per pair.
     *
     * Backstage materialises **both** directions of every relation, so an API dump carries `ownedBy` on
     * the component and `ownerOf` on the group for one fact. Emitting each as written would double every
     * edge and point half of them backwards. The reverse member of each pair therefore swaps its
     * endpoints onto the canonical property, which is the policy `spec.children`, `spec.members` and
     * `spec.dependencyOf` already follow — and it is what makes the array's edges merge with the ones
     * derived from `spec` rather than duplicating them.
     */
    val CANONICAL_RELATIONS: Map<String, CanonicalRelation> = mapOf(
        "ownedBy" to CanonicalRelation("ownedBy", swap = false),
        "ownerOf" to CanonicalRelation("ownedBy", swap = true),
        "providesApi" to CanonicalRelation("providesAPI", swap = false),
        "apiProvidedBy" to CanonicalRelation("providesAPI", swap = true),
        "consumesApi" to CanonicalRelation("consumesAPI", swap = false),
        "apiConsumedBy" to CanonicalRelation("consumesAPI", swap = true),
        "dependsOn" to CanonicalRelation("dependsOn", swap = false),
        "dependencyOf" to CanonicalRelation("dependsOn", swap = true),
        "childOf" to CanonicalRelation("childOf", swap = false),
        "parentOf" to CanonicalRelation("childOf", swap = true),
        "memberOf" to CanonicalRelation("memberOf", swap = false),
        "hasMember" to CanonicalRelation("memberOf", swap = true),
        // Resolved from the endpoints rather than the name: see partOfRelation.
        "partOf" to CanonicalRelation(null, swap = false),
        "hasPart" to CanonicalRelation(null, swap = true),
    )

    /**
     * Which relation a `partOf` edge from [sourceKind] to [targetKind] is, or null when the pair is one
     * the ontology has no relation for.
     *
     * `partOf`/`hasPart` is the one pair that cannot be mapped by name. Backstage collapses four distinct
     * containments onto it — a component in a system, a component in a component, a system in a domain, a
     * domain in a domain — while the ontology publishes a separate class for each. The kinds at the ends
     * are what tell them apart, and an entity reference always carries its kind, so both are known.
     */
    fun partOfRelation(sourceKind: String, targetKind: String): String? =
        when (sourceKind.lowercase() to targetKind.lowercase()) {
            "component" to "system", "api" to "system", "resource" to "system" -> "partOfSystem"
            "component" to "component" -> "subcomponentOf"
            "system" to "domain" -> "belongsToDomain"
            "domain" to "domain" -> "subdomainOf"
            else -> null
        }

    // There is deliberately no list of "documented fields this converter does not read".
    //
    // One existed briefly, naming the five Template and Location fields the published ontology then had
    // no term for — spec.parameters, spec.steps, spec.target, spec.targets, spec.presence — purely so a
    // warning could call them documented rather than house-invented. It changed no behaviour: both
    // populations are unread, and both are published the same way, by declaring the key under
    // 'spec-relations:' or 'spec-literals:' with a predicate from a namespace the reader owns.
    //
    // A hardcoded copy of another project's schema that alters only the wording of a message is worse
    // than none: it goes stale the moment Backstage adds a field to either kind, and it goes stale
    // silently, reporting the new field as house-invented — the exact thing it was added to prevent.
    // The report is phrased to be true of both instead. See LinkedArchiEmitter.reportSpecFieldGaps.
}
