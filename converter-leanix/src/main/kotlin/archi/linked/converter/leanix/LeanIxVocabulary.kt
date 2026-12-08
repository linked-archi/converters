package archi.linked.converter.leanix

/**
 * The published LeanIX Meta Model v4 vocabulary, as this converter targets it.
 *
 * Everything here is transcribed from the published documents rather than invented:
 *
 * | Document | Namespace | Prefix |
 * |---|---|---|
 * | Ontology (v4) | `https://meta.linked.archi/leanix/onto#` | `lmm` |
 * | Ontology (v3) | `https://meta.linked.archi/leanix/v3/onto#` | `lmm3` |
 * | SHACL shapes | `https://meta.linked.archi/leanix/shapes#` | `lmmsh` |
 * | Metamodel manifest (v4) | `https://meta.linked.archi/leanix/metamodel#` | `lmmmm` |
 * | Metamodel manifest (v3) | `https://meta.linked.archi/leanix/v3/metamodel#` | `lmm3mm` |
 * | Viewpoints | `https://meta.linked.archi/leanix/viewpoints#` | `lmmvp` |
 * | Architecture processes | `https://meta.linked.archi/arch-processes#` | `ap` |
 *
 * ## Where the terms come from
 *
 * Three things follow from the ontology being the authority rather than this file:
 *
 * - **Relationships are semantic**, not derived from field names. Each declares an unqualified
 *   property, a qualified class and a qualified property, with `arch:domainIncludes` /
 *   `arch:rangeIncludes` stating which way it runs — so the direction of an edge LeanIX exports twice
 *   is a decision made upstream rather than a tie-break made here.
 * - **State vocabularies are named individuals**, not strings. A status is `lmm:StatusActive`, not
 *   `"ACTIVE"`; a subscription type is `lmm:Responsible`. The shapes enforce the value set with
 *   `sh:in` rather than the ontology closing it with `owl:oneOf`, so a workspace can add a value
 *   without editing a published document.
 * - **Lifecycle stages are reused, not minted.** They are `ap:` individuals from the Architecture
 *   Processes extension, which is why validating this converter's output needs that document loaded.
 *   [LIFECYCLE_STAGES] maps LeanIX's own phase tokens onto them, read off the `skos:closeMatch`
 *   each `ap:LifecycleStage` carries to the LeanIX lifecycle documentation.
 *
 * ## What is still not published, and one rule handed back to the converter
 *
 * **Workspace-defined fields get no term, deliberately** — they are per-tenant by definition, so
 * `--ns-vocab` remains their only honest home. That is the whole of what is missing: every relationship
 * the documented metamodel's diagram draws and every attribute is declared, and each relationship has an
 * endpoint shape listing the pairs of fact sheet types it admits.
 *
 * The hierarchy shape checks one fact sheet type at both ends by class: an `Organization` may be the
 * parent of a `Team` (a subclass of it), a `BusinessApplication` of a `Microservice` (both
 * Applications). A workspace's own renamed or added type is checked by [LinkedArchiEmitter]'s hierarchy
 * check, which compares the type tokens the graph carries as `dct:type`.
 */
object LeanIxVocabulary {

    /** LeanIX Meta Model v4 ontology namespace. */
    const val NS = "https://meta.linked.archi/leanix/onto#"

    /** Preferred prefix, from `vann:preferredNamespacePrefix` in the published document. */
    const val PREFIX = "lmm"

    /** LeanIX Meta Model v3, a separate live namespace with a different set of fact sheet types. */
    const val NS_V3 = "https://meta.linked.archi/leanix/v3/onto#"

    /** Preferred prefix for [NS_V3]. */
    const val PREFIX_V3 = "lmm3"

    /**
     * The Architecture Processes extension, which owns the lifecycle stage individuals.
     *
     * Not a LeanIX document. The LeanIX ontology reuses `ap:atLifecycleStage` and the five stages of
     * `ap:ApplicationLifecycle` instead of minting its own, so this namespace is part of the
     * converter's output and part of what `validate` has to load.
     */
    const val NS_ARCH_PROCESSES = "https://meta.linked.archi/arch-processes#"

    /** Preferred prefix for [NS_ARCH_PROCESSES]. */
    const val PREFIX_ARCH_PROCESSES = "ap"

    /**
     * `lmm:FactSheet` — the root of the fact sheet hierarchy, and a subclass of `arch:Element`.
     *
     * Emitted on every fact sheet, whatever its type. It is what `lmmsh:LeanIXFactSheetLabelShape` and
     * `lmmsh:LeanIXFactSheetAttributeShape` target, so a fact sheet that does not carry it is not
     * validated at all; and for a workspace type the ontology has no class for, it is the one true
     * thing that can still be said.
     */
    const val FACT_SHEET = "FactSheet"

    /**
     * The fact sheet types the v4 ontology declares, by local name: the twelve default ones and the optional
     * `System`, `DataProduct` and `Contract`. A LeanIX type name matches one of these exactly, which is why
     * lookup is by the name as the workspace spells it.
     */
    val FACT_SHEET_TYPES: Set<String> = setOf(
        // Strategy & Transformation
        "Objective", "Initiative", "Platform",
        // Business
        "BusinessCapability", "Organization", "BusinessContext",
        // Application & Data
        "Application", "Interface", "DataObject",
        // Technical
        "ITComponent", "TechCategory", "Provider",
        // Optional
        "System", "DataProduct", "Contract",
    )

    /**
     * Each v4 fact sheet type's subtypes, by local name, as the ontology declares them (`rdfs:subClassOf` the
     * type): the 28 of SAP's meta model.
     */
    val SUB_TYPES: Map<String, Set<String>> = mapOf(
        "Initiative" to setOf("Idea", "Program", "Project", "Epic"),
        "Organization" to setOf("BusinessUnit", "Region", "LegalEntity", "Team", "Customer"),
        "BusinessContext" to setOf("ValueStream", "CustomerJourney", "Process", "Product", "ESGCapability"),
        "Application" to setOf("BusinessApplication", "AIAgent", "Microservice", "Extension"),
        "Interface" to setOf("LogicalInterface", "API", "MCPServer"),
        "ITComponent" to setOf("SaaS", "PaaS", "IaaS", "Software", "Hardware", "Service", "AIModel"),
    )

    /** The fact sheet classes the v4 ontology declares, by local name: the types and their subtypes. */
    val FACT_SHEET_CLASSES: Set<String> = FACT_SHEET_TYPES + SUB_TYPES.values.flatten()

    /**
     * LeanIX subtype tokens that do not name their class once case and punctuation are set aside: the
     * ontology keeps `lmm:Product`'s IRI for what SAP now calls a Business Product.
     */
    private val SUB_TYPE_ALIASES: Map<String, String> = mapOf("businessproduct" to "Product")

    /**
     * The v4 subtype class a LeanIX subtype token names on a fact sheet of [type], or null.
     *
     * Matched without case or punctuation against the type's own subtypes — `saas` is `SaaS`, `aiAgent` and
     * `AI_AGENT` are `AIAgent`, `mcpServer` is `MCPServer` — because the ontology names its classes as SAP
     * labels them and a workspace's token spells the same word its own way. Only the type's own subtypes are
     * candidates, so `service` on an IT Component is `lmm:Service` and nothing else.
     */
    fun subTypeClassFor(type: String, token: String): String? {
        val key = token.lowercase().filter { it.isLetterOrDigit() }
        val candidates = SUB_TYPES[type] ?: return null
        SUB_TYPE_ALIASES[key]?.takeIf { it in candidates }?.let { return it }
        return candidates.firstOrNull { it.lowercase() == key }
    }

    /**
     * The fact sheet classes the **v3** ontology declares, by local name.
     *
     * The twelve concrete types. The `FactSheet` root is not listed, for the same reason it is not listed
     * in [FACT_SHEET_CLASSES]: it is emitted on every fact sheet whatever its type, so it is not something
     * a type name resolves *to*.
     *
     * Four of them — `UserGroup`, `Project`, `Process`
     * and `TechPlatform` — are the ones v4 replaced, and are the reason a v3 workspace needs
     * [LeanIxMetaModel.V3] rather than a wider v4 mapping: `UserGroup` became `Organization`, `Project`
     * became `Initiative`, `Process` became a `BusinessContext` subtype and `TechPlatform` became
     * `Platform`. Those are renames with changed semantics, not aliases, so nothing here is mapped onto a
     * v4 class.
     *
     * Note `Process` and `Product` appear in both sets, as classes in both documents with different
     * definitions — which is exactly why the namespace has to be chosen rather than inferred per type.
     */
    val FACT_SHEET_CLASSES_V3: Set<String> = setOf(
        "Application", "BusinessCapability", "UserGroup", "Project",
        "Process", "Product",
        "ITComponent", "TechCategory", "TechPlatform",
        "Interface", "DataObject", "Provider",
    )

    // ── Attribute terms ─────────────────────────────────────────────────────────

    /**
     * The local name a fact sheet's subtype token is emitted under, in the author's own namespace.
     *
     * `subType` and not `category`, even though `category` is the field LeanIX carries it on. The field name
     * is a workspace detail — a tenant can rename it — and what the triple states is the subtype, so the
     * predicate is named for the meaning rather than for the column it arrived in. It also keeps the graph
     * stable across a workspace that renames the field.
     *
     * Not in this namespace. The published ontology declares no datatype property at all, so this is a
     * local name for `--ns-vocab` to qualify, like every other attribute the ontology has no term for. The
     * subtype's *class* is a different matter and does reach published terms — see
     * `LinkedArchiEmitter.subTypeClass`.
     */
    const val SUB_TYPE = "subType"

    /** `lmm:completion` — an `xsd:decimal` ratio in 0..1, per `LeanIXFactSheetAttributeShape`. */
    const val COMPLETION = "completion"

    /** `lmm:factSheetStatus` — an object property onto a [Status] individual. */
    const val FACT_SHEET_STATUS = "factSheetStatus"

    /**
     * The three `lmm:FactSheetStatus` individuals, keyed by the token a LeanIX export carries.
     *
     * A string would not satisfy `LeanIXFactSheetAttributeShape`, which constrains the value with
     * `sh:in ( lmm:StatusActive lmm:StatusArchived lmm:StatusBroken )` — and says so in its message.
     * Each individual carries the token as its own `skos:notation`, which is what makes this mapping a
     * transcription rather than a guess.
     */
    val STATUSES: Map<String, String> = mapOf(
        "ACTIVE" to "StatusActive",
        "ARCHIVED" to "StatusArchived",
        "BROKEN" to "StatusBroken",
    )

    /** `ap:atLifecycleStage` — the stage a fact sheet, or one of its phases, is in. */
    const val AT_LIFECYCLE_STAGE = "atLifecycleStage"

    /**
     * LeanIX lifecycle phase token → `ap:LifecycleStage` individual.
     *
     * Read off the `skos:closeMatch` each stage carries to the LeanIX lifecycle documentation, which is
     * why `endOfLife` maps to `ap:Retired` rather than to a name that looks like it: the mapping is
     * upstream's, not this converter's. The shapes constrain both the fact sheet's stage and a phase's
     * stage to exactly this set.
     */
    val LIFECYCLE_STAGES: Map<String, String> = mapOf(
        "plan" to "Plan",
        "phaseIn" to "PhaseIn",
        "active" to "Active",
        "phaseOut" to "PhaseOut",
        "endOfLife" to "Retired",
    )

    /** `lmm:LifecyclePhase` and its two properties. A phase needs both to be worth emitting. */
    const val LIFECYCLE_PHASE_CLASS = "LifecyclePhase"
    const val HAS_LIFECYCLE_PHASE = "hasLifecyclePhase"
    const val PHASE_START = "phaseStart"

    /** `lmm:Subscription` and its properties. */
    const val SUBSCRIPTION_CLASS = "Subscription"
    const val HAS_SUBSCRIPTION = "hasSubscription"
    const val SUBSCRIPTION_TYPE = "subscriptionType"
    const val SUBSCRIPTION_ROLE = "subscriptionRole"

    /**
     * `lmm:subscriberEmail` — the address the workspace holds, as retained source data.
     *
     * Always emitted, because it is what the workspace has and the shapes accept it as the identification a
     * subscription needs. Explicitly *not* a substitute for [SUBSCRIBER]: an address is not a person, and one
     * person can appear under two addresses across systems.
     */
    const val SUBSCRIBER_EMAIL = "subscriberEmail"

    /**
     * `lmm:subscriber` — the person the subscription belongs to, ranging over `arch:Stakeholder`.
     *
     * The better of the two, since it makes a subscriber the same kind of thing as a stakeholder named by any
     * other notation. Emitted only under `--emit-stakeholders`, because minting a resource for a person out
     * of an inventory export is a disclosure decision rather than a modelling one.
     */
    const val SUBSCRIBER = "subscriber"

    /**
     * The `lmm:Accountable` individual, singled out because it is the one that means ownership.
     *
     * The ontology names it "the natural source for arch:conceptOwner where the subscriber is modelled as a
     * stakeholder". `Responsible` keeps a fact sheet's data accurate and `Observer` only follows it, so
     * neither answers "who owns this".
     */
    const val ACCOUNTABLE = "Accountable"

    /**
     * The three `lmm:SubscriptionType` individuals, keyed by the token a LeanIX export carries.
     *
     * `lmm:Accountable` is documented as the natural source for `arch:conceptOwner` where the subscriber
     * is modelled as a stakeholder — which this converter cannot do, since an export gives it an email
     * address and no stable identity to mint an `arch:Stakeholder` from.
     */
    val SUBSCRIPTION_TYPES: Map<String, String> = mapOf(
        "RESPONSIBLE" to "Responsible",
        "ACCOUNTABLE" to "Accountable",
        "OBSERVER" to "Observer",
    )

    // ── Viewpoints ──────────────────────────────────────────────────────────────

    /**
     * The published LeanIX viewpoint catalogue namespace.
     *
     * Reached only by a **diagram**, never by an inventory export: a viewpoint says what kind of view
     * something is, and an export of fact sheets is not a view at all.
     */
    const val NS_VIEWPOINTS = "https://meta.linked.archi/leanix/viewpoints#"

    /** Preferred prefix for [NS_VIEWPOINTS], from `vann:preferredNamespacePrefix`. */
    const val PREFIX_VIEWPOINTS = "lmmvp"

    /**
     * The five `arch:Viewpoint` individuals the published catalogue declares.
     *
     * Transcribed, not invented — and **not inferable**, which is the point worth stating here rather
     * than only at the point of use. `ApplicationPortfolio` and `CapabilityMap` declare identical
     * `arch:includesConcept` sets (`lmm:Application`, `lmm:BusinessCapability`, `lmm:Organization`), so
     * no examination of a diagram's contents can tell them apart. A viewpoint is therefore something an
     * author declares, and this set is what a declaration is checked against — an unrecognised local
     * name is refused rather than minted, on the same rule as every other term: `lmmvp:` is a published
     * namespace this converter reads and does not own.
     */
    val VIEWPOINTS: Set<String> = setOf(
        "ApplicationPortfolio",
        "TechnologyLandscape",
        "InterfaceMap",
        "CapabilityMap",
        "TransformationRoadmap",
    )

    /** `lmm:Tag` and its properties. `lmm:tagName` is required on a tag node by the shapes. */
    const val TAG_CLASS = "Tag"
    const val HAS_TAG = "hasTag"
    const val TAG_NAME = "tagName"
    const val TAG_GROUP = "tagGroup"

    // ── Relationships ───────────────────────────────────────────────────────────

    /**
     * One published relationship: the three terms and the direction they run in.
     *
     * @param qualifiedClass the `arch:QualifiedRelationship` subclass, e.g. `Uses`
     * @param unqualified the direct predicate, e.g. `uses` — the object of `arch:unqualifiedForm`
     * @param qualified the predicate from the source to the relationship resource, e.g. `qualifiedUses`
     * @param domains the classes `arch:domainIncludes` names. Plural because a relationship admits several
     *   pairs: an Application, a Platform, an Initiative and a BusinessCapability all *support* something.
     * @param ranges the classes `arch:rangeIncludes` names. Plural for the same reason — an Initiative
     *   *affects* an Application, a Platform, an Interface… Which pairs a relationship admits is the endpoint
     *   shape's; the direction of a field is [relationshipFor]'s.
     */
    data class Relationship(
        val qualifiedClass: String,
        val unqualified: String,
        val qualified: String,
        val domains: Set<String>,
        val ranges: Set<String>,
    )

    /**
     * The relationships the v4 ontology declares: one per label of SAP's Meta Model v4 diagram — supports,
     * uses, owns, affects… — each admitting the pairs of fact sheet types the diagram draws it between (a
     * relationship shape in `leanIX-shapes.ttl` lists them), and the hierarchy.
     */
    val RELATIONSHIPS: List<Relationship> = listOf(
        Relationship("Supports", "supports", "qualifiedSupports", setOf("Application", "Platform", "Initiative", "BusinessCapability", "DataProduct", "Provider", "Microservice"), setOf("BusinessCapability", "BusinessContext", "Objective", "Platform", "Initiative", "BusinessApplication", "Extension")),
        Relationship("Uses", "uses", "qualifiedUses", setOf("Application", "Organization", "Interface", "System"), setOf("ITComponent", "Application", "DataProduct")),
        Relationship("Owns", "owns", "qualifiedOwns", setOf("Organization", "Team"), setOf("Objective", "Initiative", "BusinessContext", "ITComponent", "Microservice")),
        Relationship("Affects", "affects", "qualifiedAffects", setOf("Initiative"), setOf("Platform", "Application", "BusinessContext", "DataObject", "Interface", "ITComponent", "TechCategory", "System")),
        Relationship("Improves", "improves", "qualifiedImproves", setOf("Objective", "Initiative"), setOf("BusinessCapability", "ESGCapability")),
        Relationship("Provides", "provides", "qualifiedProvides", setOf("Application", "Provider"), setOf("Interface", "Contract")),
        Relationship("Consumes", "consumes", "qualifiedConsumes", setOf("Application"), setOf("Interface", "DataProduct")),
        Relationship("Crud", "crud", "qualifiedCrud", setOf("Application"), setOf("DataObject")),
        Relationship("Transfers", "transfers", "qualifiedTransfers", setOf("Interface"), setOf("DataObject")),
        Relationship("Offers", "offers", "qualifiedOffers", setOf("Provider"), setOf("ITComponent")),
        Relationship("BelongsTo", "belongsTo", "qualifiedBelongsTo", setOf("ITComponent"), setOf("TechCategory")),
        Relationship("Implements", "implements", "qualifiedImplements", setOf("ITComponent"), setOf("Platform")),
        Relationship("Runs", "runs", "qualifiedRuns", setOf("Platform"), setOf("Application")),
        Relationship("RunsOn", "runsOn", "qualifiedRunsOn", setOf("Application", "AIAgent"), setOf("System", "BusinessApplication")),
        Relationship("IsAssociatedWith", "isAssociatedWith", "qualifiedIsAssociatedWith", setOf("BusinessContext", "BusinessCapability"), setOf("BusinessCapability", "ESGCapability")),
        Relationship("Produces", "produces", "qualifiedProduces", setOf("Application"), setOf("DataProduct")),
        Relationship("Realizes", "realizes", "qualifiedRealizes", setOf("DataProduct"), setOf("DataObject")),
        Relationship("DerivesFrom", "derivesFrom", "qualifiedDerivesFrom", setOf("DataProduct"), setOf("DataProduct")),
        Relationship("IsAttachedTo", "isAttachedTo", "qualifiedIsAttachedTo", setOf("Contract"), setOf("Application")),
        Relationship("Powers", "powers", "qualifiedPowers", setOf("Extension"), setOf("BusinessApplication")),
        // The fact sheet hierarchy. Named for what LeanIX calls it rather than "Composition", which in a
        // merged graph would invite reading it as ArchiMate's composition — a different relationship with
        // whole-part semantics this one does not assert.
        Relationship("FactSheetHierarchy", "parentOf", "qualifiedFactSheetHierarchy", setOf(FACT_SHEET), setOf(FACT_SHEET)),
    )

    private val byQualifiedClass = RELATIONSHIPS.associateBy { it.qualifiedClass }

    /** The published relationship with this local class name, or null. */
    fun relationshipByClass(qualifiedClass: String): Relationship? = byQualifiedClass[qualifiedClass]

    /** The field names written from the relationship's target end, which have to be turned round. */
    private val AGAINST_DIRECTION: Set<String> by lazy {
        RELATION_FIELDS.flatMap { it.third }.toSet() + HIERARCHY_TO_PARENT
    }

    /**
     * Per relationship: the field names written from its source end, and those written from its target end.
     *
     * Direction is listed, not read off the field name against the relationship's ends: one relationship
     * admits several pairs — `supports` runs from an Application to a BusinessCapability *and* from a
     * BusinessCapability to a Platform — so a type that is a source in one pair is a target in another, and
     * only the pair says which end a field is written from. The target end's fields are each a source-end
     * field's mirror (`relBusinessCapabilityToApplication` for `relApplicationToBusinessCapability`), and the
     * few LeanIX names otherwise (`relInterfaceToProviderApplication`).
     */
    private val RELATION_FIELDS: List<Triple<String, List<String>, List<String>>> by lazy {
        listOf(
            Triple(
                "Supports",
                listOf("relApplicationToBusinessCapability", "relApplicationToBusinessContext", "relApplicationToProcess", "relApplicationToProduct", "relApplicationToValueStream", "relPlatformToObjective", "relInitiativeToObjective", "relBusinessCapabilityToPlatform", "relDataProductToInitiative", "relDataProductToBusinessCapability", "relProviderToInitiative"),
                listOf("relBusinessCapabilityToApplication", "relBusinessContextToApplication", "relProcessToApplication", "relProductToApplication", "relValueStreamToApplication", "relObjectiveToPlatform", "relObjectiveToInitiative", "relPlatformToBusinessCapability", "relInitiativeToDataProduct", "relBusinessCapabilityToDataProduct", "relInitiativeToProvider"),
            ),
            Triple(
                "Uses",
                listOf("relApplicationToITComponent", "relOrganizationToApplication", "relInterfaceToITComponent", "relSystemToITComponent", "relOrganizationToDataProduct", "relUserGroupToApplication"),
                listOf("relApplicationToOwningUserGroup", "relITComponentToApplication", "relApplicationToOrganization", "relITComponentToInterface", "relITComponentToSystem", "relDataProductToOrganization"),
            ),
            Triple(
                "Owns",
                listOf("relOrganizationToObjective", "relOrganizationToInitiative", "relOrganizationToBusinessContext", "relOrganizationToITComponent"),
                listOf("relObjectiveToOrganization", "relInitiativeToOrganization", "relBusinessContextToOrganization", "relITComponentToOrganization", "relApplicationToOwningTeam"),
            ),
            Triple(
                "Affects",
                listOf("relInitiativeToApplication", "relInitiativeToPlatform", "relInitiativeToBusinessContext", "relInitiativeToDataObject", "relInitiativeToInterface", "relInitiativeToITComponent", "relInitiativeToTechCategory", "relInitiativeToSystem"),
                listOf("relApplicationToInitiative", "relPlatformToInitiative", "relBusinessContextToInitiative", "relDataObjectToInitiative", "relInterfaceToInitiative", "relITComponentToInitiative", "relTechCategoryToInitiative", "relSystemToInitiative"),
            ),
            Triple(
                "Improves",
                listOf("relObjectiveToBusinessCapability", "relInitiativeToBusinessCapability"),
                listOf("relBusinessCapabilityToObjective", "relBusinessCapabilityToInitiative"),
            ),
            Triple(
                "Provides",
                listOf("relApplicationToInterface", "relApplicationToProvidedInterface", "relProviderToContract"),
                listOf("relInterfaceToProviderApplication", "relInterfaceToApplication", "relContractToProvider"),
            ),
            Triple(
                "Consumes",
                listOf("relApplicationToConsumedInterface"),
                listOf("relInterfaceToConsumerApplication"),
            ),
            Triple(
                "Crud",
                listOf("relApplicationToDataObject"),
                listOf("relDataObjectToApplication"),
            ),
            Triple(
                "Transfers",
                listOf("relInterfaceToDataObject"),
                listOf("relDataObjectToInterface"),
            ),
            Triple(
                "Offers",
                listOf("relProviderToITComponent"),
                listOf("relITComponentToProvider"),
            ),
            Triple(
                "BelongsTo",
                listOf("relITComponentToTechCategory"),
                listOf("relTechCategoryToITComponent"),
            ),
            Triple(
                "Implements",
                listOf("relITComponentToPlatform"),
                listOf("relPlatformToITComponent"),
            ),
            Triple(
                "Runs",
                listOf("relPlatformToApplication"),
                listOf("relApplicationToPlatform"),
            ),
            Triple(
                "RunsOn",
                listOf("relApplicationToSystem"),
                listOf("relSystemToApplication"),
            ),
            Triple(
                "IsAssociatedWith",
                listOf("relBusinessContextToBusinessCapability", "relProcessToBusinessCapability", "relValueStreamToBusinessCapability"),
                listOf("relBusinessCapabilityToBusinessContext", "relBusinessCapabilityToProcess", "relBusinessCapabilityToValueStream"),
            ),
            Triple(
                "Realizes",
                listOf("relDataProductToDataObject"),
                listOf("relDataObjectToDataProduct"),
            ),
            Triple(
                "IsAttachedTo",
                listOf("relContractToApplication"),
                listOf("relApplicationToContract"),
            ),
        )
    }

    /**
     * LeanIX relation field name → the published relationship it expresses.
     *
     * ## Why this is a mapping and not a derivation
     *
     * A relation field name is workspace-configurable, and the ontology names relationships semantically
     * (`Uses`), so there is no rule that turns one into the other — only a table. Both sides of each
     * pair are listed, because a relation is a field on both fact sheets it joins and an export scoped to
     * both types contains it twice. Both entries resolve to the same [Relationship], so the two collapse
     * onto one resource pointing the way the ontology says.
     *
     * Because the mapping is semantic it also collapses pairs whose *names* are not each other's mirror:
     * `relApplicationToInterface` and `relInterfaceToProviderApplication` are one ownership edge.
     *
     * ## What it is not
     *
     * These are the field names of the **documented out-of-the-box metamodel**, not of any particular
     * tenant. A workspace that renamed a relation, or added one, is not in here and cannot be — which is
     * what `--type-mapping` is for, and why an unmapped relation is a warning rather than a failure.
     */
    val FIELD_TO_RELATIONSHIP: Map<String, String> = buildMap {
        RELATION_FIELDS.forEach { (qualifiedClass, forward, backward) ->
            (forward + backward).forEach { put(it, qualifiedClass) }
        }
        put(HIERARCHY_TO_CHILD, HIERARCHY_CLASS)
        put(HIERARCHY_TO_PARENT, HIERARCHY_CLASS)
    }

    /**
     * The published relationship a field name expresses, or null when the table does not know it.
     *
     * @return the [Relationship], and `true` when [field] runs from the ontology's range end towards its
     *   domain end and so has to be reversed to point the published way
     */
    fun relationshipFor(field: String): Pair<Relationship, Boolean>? {
        val relationship = FIELD_TO_RELATIONSHIP[field]?.let { byQualifiedClass[it] } ?: return null
        return relationship to (field in AGAINST_DIRECTION)
    }

    /**
     * The hierarchy field names, which now map to a published relationship like any other pair.
     *
     * They keep named constants because they are the one pair whose direction cannot be read off the
     * field name — `relToParent` names no type — and because `skos:broader` is emitted alongside them.
     * The ontology asks for that explicitly, and is precise about why it is not a substitute: *"skos:broader
     * is additive… it carries no relationship resource, so it cannot be typed, annotated or validated."*
     */
    const val HIERARCHY_TO_PARENT = "relToParent"
    const val HIERARCHY_TO_CHILD = "relToChild"

    /** The published relationship the hierarchy pair resolves to. */
    const val HIERARCHY_CLASS = "FactSheetHierarchy"

    /** True when [field] is one of the hierarchy pair. */
    fun isHierarchy(field: String): Boolean =
        field == HIERARCHY_TO_PARENT || field == HIERARCHY_TO_CHILD
}
