package archi.linked.converter.plantuml

/**
 * Intermediate model produced by [PlantUmlParser] from a single .puml file.
 * Notation-agnostic: the emitter maps these to Linked.Archi RDF.
 */
data class PumlModel(
    val modelId: String,
    val sourceFile: String,
    val diagramType: DiagramType,
    val title: String?,
    val elements: List<PumlElement>,
    val relationships: List<PumlRelationship>,
    val views: List<PumlView>
)

enum class DiagramType {
    CLASS, COMPONENT, SEQUENCE, USECASE, ACTIVITY, STATE, DEPLOYMENT, UNKNOWN
}

data class PumlElement(
    /** Slug of [code] — the name the source refers to this element by. See `PlantUmlParser.elementId`. */
    val id: String,
    val name: String,
    /**
     * The PlantUML keyword that declared this element — `interface`, `abstract`, `actor`, `database`.
     *
     * **Not a UML stereotype**, despite what this field used to be called. It is derived purely from
     * PlantUML's own `LeafType`, `GroupType` and `ParticipantType`, which is to say from the keyword
     * the author wrote. A user-written `<<stereotype>>` — which *would* be a UML stereotype, applied
     * through `uml:Profile` and `uml:Stereotype` — is not read by this parser at all.
     *
     * Mostly a notation choice rather than a semantic one: `database Order_DB` in a sequence diagram
     * asks for a cylinder to be drawn, it does not assert that the participant is a database. So the
     * keyword resolves the element's UML class where it can, and what survives that is published as
     * `schema:keywords` rather than as a type claim. See ADR 0007.
     */
    val keyword: String?,
    /**
     * The [id] of the package, namespace or other group element that owns this one — UML's
     * `NamedElement::namespace`. Null at the top level.
     */
    val namespace: String?,
    /**
     * The identifier as written in the source: the name every arrow and annotation refers to.
     *
     * `class "Payment Gateway" as PayGw` displays *Payment Gateway* and is referred to as `PayGw`.
     * PlantUML sets this to the display text where the author writes no `as` clause, so it is always
     * populated, and [id] is a slug of it — see `PlantUmlParser.elementId` for why identity is taken
     * from here rather than from [name].
     *
     * An author annotating this element may still reach for the display name, so both resolve — see
     * `AnnotationSubjects`.
     */
    val code: String? = null,
    val properties: Map<String, String> = emptyMap()
)

data class PumlRelationship(
    val id: String,
    val sourceId: String,
    val targetId: String,
    val label: String?,
    val relType: RelType,
    val direction: RelDirection = RelDirection.FORWARD,
    /**
     * Whether this is a **lost** message: `A ->x B`, sent but never received.
     *
     * UML records it as `messageKind`, not as a [RelType] — a lost synchronous call is still a
     * `synchCall` — so it travels beside the sort rather than replacing it.
     *
     * There is no matching flag for a *found* message. PlantUML expresses one with gate syntax
     * (`[-> B`), which the library reports as a `MessageExo` rather than a `Message`, and the parser
     * reads only messages — so those arrows do not reach the graph at all. That is a gap in its own
     * right, not something this flag can carry.
     */
    val lost: Boolean = false,
    /**
     * The readable, untruncated form of [id], published as `skos:notation`.
     *
     * [id] is bounded by `IriSegment`, which truncates it and appends a digest, because a segment
     * composed from two endpoint ids and a label has no length limit while a filename does. That keeps
     * the address publishable but makes it lossy, so the composed form is carried here: it is the way
     * back from an id to the arrow that produced it.
     *
     * Defaults to [id], so a relationship built without one is still self-describing.
     */
    val notation: String = id,
)

enum class RelType {
    ASSOCIATION,        // -->  A -- B
    DEPENDENCY,         // ..>  A ..> B
    REALIZATION,        // ..|> A ..|> B
    GENERALIZATION,     // --|> A --|> B  (inheritance)
    COMPOSITION,        // *-- A *-- B
    AGGREGATION,        // o-- A o-- B
    USES,               // A --> B (component: uses/calls)
    SEQUENCE_CALL,      // A -> B  (sequence: synchronous call)
    SEQUENCE_RETURN,    // A --> B (sequence: return)
    SEQUENCE_ASYNC,     // A ->> B (sequence: async)
    STATE_TRANSITION,   // A --> B in a state diagram: a Transition, not an Association
    INCLUDE,            // use case: <<include>>
    EXTEND,             // use case: <<extend>>
    UNKNOWN
}

enum class RelDirection { FORWARD, BACKWARD, BIDIRECTIONAL }

/**
 * A view is the diagram itself. In PlantUML each file is one diagram,
 * so there is typically one view per model. The view contains references
 * to the elements and relationships visible in it.
 */
data class PumlView(
    val id: String,
    val title: String?,
    val elementIds: List<String>,
    val relationshipIds: List<String>
)
