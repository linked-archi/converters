package archi.linked.converter.structurizr

/**
 * Intermediate model produced by [StructurizrParser] from a Structurizr workspace JSON.
 * Maps the C4 model abstraction levels (Person, SoftwareSystem, Container, Component)
 * and their relationships.
 */
data class StructurizrModel(
    val modelId: String,
    val sourceFile: String,
    val name: String?,
    val description: String?,
    val elements: List<C4Element>,
    val relationships: List<C4Relationship>,
    val views: List<C4View>,
    /**
     * `documentation.sections[]` on the workspace itself — the workspace-level `!docs`.
     *
     * Kept apart from the per-element sections because its subject is the model rather than an
     * element. A workspace's own documentation is the overview an author writes once; hanging it off
     * some arbitrary element would misattribute it.
     */
    val sections: List<DocSection> = emptyList(),
    /**
     * `documentation.decisions[]` on the workspace itself — the workspace-level `!adrs`, which is
     * where the DSL puts them by default.
     *
     * These are the ones with no element to relate to, so they carry no [Decision.aboutElementId].
     */
    val decisions: List<Decision> = emptyList(),
)

/**
 * One entry of a `perspectives` block — a named, valued annotation on an element or relationship.
 *
 * Structurizr's own documentation traces the idea to *viewpoints and perspectives*: a way of looking
 * at a model to answer one question, such as security or performance. The DSL writes it as a name, a
 * description and an optional value:
 *
 * ```
 * perspectives {
 *     "Security" "Handles cardholder data" "High"
 * }
 * ```
 *
 * All three parts are the author's own words. `arch:Perspective` exists in core but means a
 * *stakeholder* perspective — strategic, operations, physical — and nothing published relates an
 * `arch:Element` to one or gives it a value, so a perspective is emitted as the property-value pair
 * it structurally is. See `LinkedArchiEmitter.emitPerspectives`.
 */
data class Perspective(
    val name: String,
    val description: String?,
    val value: String?,
)

/**
 * One entry of `documentation.sections[]` — a block of authored prose, from `!docs`.
 *
 * `content` is the whole section as text, in `format`. `order` is the position the author gave it,
 * which matters because documentation is read in sequence and a set of triples has no order of its
 * own.
 */
data class DocSection(
    val content: String,
    /** `Markdown` or `AsciiDoc`, as the workspace spells it. */
    val format: String?,
    /** The file the section was read from, when `!docs` pointed at a directory. */
    val filename: String?,
    val order: Int?,
)

/**
 * One entry of `documentation.decisions[]` — an architecture decision record, from `!adrs`.
 *
 * This is the one construct in a workspace that is a *record about* the architecture rather than a
 * part of it, and the project already publishes a vocabulary for it: `arch-decision`, with
 * `ad:Decision`, `ad:decisionState` and the five states Structurizr also uses. So unlike a custom
 * element, this needs no invention at all — see `LinkedArchiEmitter.emitDecisions`.
 */
data class Decision(
    /** The author's own ADR id — `1`, `0007`, `ADR-042`. Becomes the IRI segment. */
    val id: String,
    val title: String?,
    /** ISO-8601 as the workspace wrote it, or null. */
    val date: String?,
    /** `Proposed`, `Accepted`, `Superseded`, `Deprecated`, `Rejected`. */
    val status: String?,
    val content: String?,
    val format: String?,
    /** `links[]` — other decisions this one names, each with the author's own description. */
    val links: List<DecisionLink> = emptyList(),
    /**
     * The element whose `documentation` block held this decision, or null for a workspace-level one.
     *
     * Becomes `ad:relatedConcept`, whose published range is `arch:ModelConcept` — which is what makes
     * "which decisions affect this container" answerable.
     */
    val aboutElementId: String? = null,
)

/** One entry of a decision's `links[]` — the id of another decision, and how it relates. */
data class DecisionLink(
    val id: String,
    val description: String?,
)

data class C4Element(
    val id: String,
    val name: String,
    val description: String?,
    val type: C4ElementType,
    val technology: String?,
    val tags: List<String> = emptyList(),
    /** Parent element ID (for containment: system→container→component, node→node) */
    val parentId: String? = null,
    /**
     * The element's `properties` map, verbatim.
     *
     * Structurizr lets an author attach an arbitrary `Map<String, String>` to any element,
     * relationship or view, and organisations use it for exactly the facts a cross-model graph is
     * built to join on — an owning architect, a LeanIX fact sheet URL, a service catalogue link:
     *
     * ```json
     * "properties" : {
     *   "structurizr.dsl.identifier" : "sundeals",
     *   "architect" : "Lead Architect",
     *   "leanIXUrl" : "https://acme.leanix.net/Acme/factsheet/Application/00000000-…"
     * }
     * ```
     *
     * None of it reached the graph before: the key `properties` did not appear anywhere in this
     * module, so every value above was discarded with no warning and no count. The map is kept
     * unmodified here and interpreted once, at emission — [StructurizrVocabulary] holds the table
     * settling which key goes where, because the answer depends on run options the parser has no
     * access to.
     */
    val properties: Map<String, String> = emptyMap(),
    /**
     * `structurizr:environment` — which deployment environment this node belongs to.
     *
     * Read from the deployment node itself. Structurizr writes `environment` on every node in a
     * deployment tree, not only the root, so a nested node carries it too and no inheritance has to
     * be reconstructed here.
     */
    val environment: String? = null,
    /** `structurizr:instances` — replica count on a deployment node, as the workspace wrote it. */
    val instances: String? = null,
    /**
     * A custom element's `metadata` — the free-text token an author writes where a C4 element would
     * carry a class.
     *
     * `element "Amazon S3" "Infrastructure"` puts `Infrastructure` here, and Structurizr renders it in
     * the place a C4 element shows `[Container: Spring Boot]`. It is the only thing in a custom element
     * that says *what kind of thing this is*, so it is the type token: the key `--type-mapping` is
     * looked up under, and the literal `dct:type` keeps when nothing maps it. See
     * [C4ElementType.CUSTOM].
     *
     * Null on every other element type — C4's own four carry `technology` instead, and a deployment
     * node has a published class already.
     */
    val metadata: String? = null,
    /**
     * `url` — a link to a page about this element, from the DSL's `url` keyword.
     *
     * Emitted as `schema:url`, which is what the LeanIX converter already uses for a fact sheet's page
     * in its workspace. Every element kind can carry one: it is declared on Structurizr's `ModelItem`,
     * the base of elements and relationships alike.
     */
    val url: String? = null,
    /** `perspectives[]` — see [Perspective]. */
    val perspectives: List<Perspective> = emptyList(),
    /** `documentation.sections[]` attached to this element — see [DocSection]. */
    val sections: List<DocSection> = emptyList(),
    /** `documentation.decisions[]` attached to this element — see [Decision]. */
    val decisions: List<Decision> = emptyList(),
)

enum class C4ElementType {
    PERSON,
    SOFTWARE_SYSTEM,
    CONTAINER,
    COMPONENT,
    DEPLOYMENT_NODE,
    INFRASTRUCTURE_NODE,

    /**
     * A custom element — the DSL's `element` keyword, `model.customElements[]` in a workspace.
     *
     * The one element kind with **no published class**, and by construction rather than by omission:
     * Structurizr documents it as "a custom element that sits outside of the C4 model", so no `c4:`
     * class can be right for it and the deployment extension does not reach it either. Its only
     * automatic tag is `Element`, where every other kind also gets one naming its class.
     *
     * Not minted as `c4:CustomElement` or `structurizr:CustomElement`: both namespaces are published
     * documents this converter reads and does not own, and an undeclared term in one of them looks
     * like part of the vocabulary while nothing declares its meaning and no shape can constrain it.
     * The same call the LeanIX converter makes for a fact sheet type its ontology does not declare.
     *
     * So a custom element carries the core classes, the author's own token on `dct:type`, and a report
     * naming `--type-mapping` as the way to give it a real class. Filed upstream as issue 8 in
     * `todo/UPSTREAM-ISSUES-meta.md`.
     */
    CUSTOM,
}

data class C4Relationship(
    val id: String,
    val sourceId: String,
    val targetId: String,
    val description: String?,
    val technology: String?,
    val tags: List<String> = emptyList(),
    val type: C4RelationshipType = C4RelationshipType.USING,
    /** The relationship's `properties` map, verbatim — see [C4Element.properties]. */
    val properties: Map<String, String> = emptyMap(),
    /** `url` — see [C4Element.url]. Declared on `ModelItem`, so a relationship carries one too. */
    val url: String? = null,
    /** `perspectives[]` — see [Perspective]. A relationship can be annotated just as an element can. */
    val perspectives: List<Perspective> = emptyList(),
)

/**
 * Which published class a relationship is emitted as.
 *
 * Every relationship used to become `c4:Using`, which is right for the model half of a workspace —
 * C4 has one relationship type and the ontology says so. It is wrong for the deployment half, where
 * the published Structurizr extension declares `structurizr:Deployment` with both endpoints
 * constrained, so a container instance emitted as `c4:Using` would claim the wrong class *and*
 * escape the shape that checks it.
 */
enum class C4RelationshipType {
    /**
     * `c4:Using` — every relationship the C4 model itself expresses.
     *
     * Between C4's elements only. The emitter writes one with an end that is no C4 element, a custom
     * element or one a mapping gave another language's class, as the core's `arch:Association`.
     */
    USING,

    /**
     * `structurizr:Deployment` — a container deployed on a deployment node.
     *
     * What a `containerInstances` entry becomes. The extension publishes no `ContainerInstance`
     * class, so the instance is emitted as the relationship it stands for: source the `c4:Container`
     * its `containerId` names, target the `structurizr:DeploymentNode` it sits inside.
     */
    DEPLOYMENT,
}

data class C4View(
    val id: String,
    val title: String?,
    val type: C4ViewType,
    val elementIds: List<String>,
    val relationshipIds: List<String>,
    /** The view's `properties` map, verbatim — see [C4Element.properties]. */
    val properties: Map<String, String> = emptyMap(),
)

enum class C4ViewType {
    SYSTEM_LANDSCAPE,
    SYSTEM_CONTEXT,
    CONTAINER,
    COMPONENT,
    DEPLOYMENT,
    DYNAMIC,
    FILTERED,

    /**
     * A custom view — the only place a custom element can be drawn.
     *
     * Read so that custom elements are not emitted with no diagram to appear on, which is what
     * supporting the elements without the view would mean. It claims no `arch:viewConformsToViewpoint`:
     * the published C4 catalogue declares seven viewpoints and none of them is this, because a custom
     * view is by definition not a C4 level. Same outcome as [FILTERED], for a different reason.
     */
    CUSTOM,
}
