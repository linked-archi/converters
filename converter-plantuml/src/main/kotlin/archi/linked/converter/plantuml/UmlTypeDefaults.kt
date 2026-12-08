package archi.linked.converter.plantuml

/**
 * Default mappings from the PlantUML keyword that declared an element, and from PlantUML's
 * relationship types, to the Linked.Archi UML 2.5.1 ontology IRIs at
 * https://meta.linked.archi/uml/onto#.
 *
 * These are applied when no explicit --type-mapping YAML overrides them.
 *
 * **The keyword is not a UML stereotype.** It comes from PlantUML's `LeafType`, `GroupType` and
 * `ParticipantType` — the keyword the author typed — and UML's actual stereotype mechanism
 * (`uml:Profile`, `uml:Stereotype`, `uml:ProfileApplication`) is not involved. It used to be
 * published as `uml:stereotype`, a predicate nothing upstream declares, which both squatted on the
 * `uml:` namespace and implied a profile application that was not happening. See ADR 0007.
 */
object UmlTypeDefaults {

    const val UML_NS = "https://meta.linked.archi/uml/onto#"

    /**
     * Maps the PlantUML keyword to the UML ontology element class it resolves to.
     */
    val ELEMENT_TYPES: Map<String, String> = mapOf(
        "class"       to "${UML_NS}Class",
        "interface"   to "${UML_NS}Interface",
        "abstract"    to "${UML_NS}Class",            // abstract class is still a Class
        "enum"        to "${UML_NS}Enumeration",
        "annotation"  to "${UML_NS}Class",            // Java annotation → modeled as Class
        "entity"      to "${UML_NS}Class",            // JPA entity → modeled as Class
        "package"     to "${UML_NS}Package",
        "component"   to "${UML_NS}Component",
        "actor"       to "${UML_NS}Actor",
        "usecase"     to "${UML_NS}UseCase",
        "boundary"    to "${UML_NS}Class",            // Robustness: boundary → Class
        "control"     to "${UML_NS}Class",            // Robustness: control → Class
        // Deployment vocabulary. PlantUML reports all of these as `LeafType.DESCRIPTION` and tells them
        // apart only by the symbol it draws, so until the parser started reading the symbol they all
        // became `component` and none of these four entries was reachable.
        "database"    to "${UML_NS}Node",             // a database is a Node that stores something
        "node"        to "${UML_NS}Node",
        "device"      to "${UML_NS}Device",
        "artifact"    to "${UML_NS}Artifact",
        "collections" to "${UML_NS}Class",
        "queue"       to "${UML_NS}Class",
        "participant" to "${UML_NS}Lifeline",         // sequence diagram participant
        "state"       to "${UML_NS}State",
        // `[*]` — and the two ends of it are different things in UML, not one. The initial one is a
        // Pseudostate, a transient vertex the machine passes straight through. The final one is a
        // FinalState, a State the machine rests in. PlantUML tells them apart by leaf type
        // (CIRCLE_START / CIRCLE_END), so nothing has to be inferred from arrow direction.
        "initialState" to "${UML_NS}Pseudostate",
        "finalState"   to "${UML_NS}FinalState",
    )

    /**
     * Maps PlantUML relationship type names (from RelType enum, capitalized) to UML ontology IRIs.
     */
    val RELATIONSHIP_TYPES: Map<String, String> = mapOf(
        "Association"     to "${UML_NS}Association",
        "Dependency"      to "${UML_NS}Dependency",
        "Realization"     to "${UML_NS}Realization",
        "Generalization"  to "${UML_NS}Generalization",
        "Composition"     to "${UML_NS}Composition",
        "Aggregation"     to "${UML_NS}Aggregation",
        "Uses"            to "${UML_NS}Usage",
        "Sequence_call"   to "${UML_NS}Message",
        "Sequence_return" to "${UML_NS}Message",
        "Sequence_async"  to "${UML_NS}Message",
        // A state-machine transition is a Transition, never an Association. `uml:Transition` is
        // already declared an `arch:QualifiedRelationship` upstream, so the alignment is free.
        "State_transition" to "${UML_NS}Transition",
        "Include"         to "${UML_NS}Include",
        "Extend"          to "${UML_NS}Extend",
        "Unknown"         to "${UML_NS}Association",
    )

    /**
     * Resolves an element class IRI from the PlantUML keyword.
     * Uses explicit mapping first, then falls back to namespace + capitalized name.
     */
    fun resolveElementType(keyword: String, fallbackNs: String): String =
        ELEMENT_TYPES[keyword] ?: "${fallbackNs}${keyword.replaceFirstChar { it.uppercaseChar() }}"

    /**
     * Resolves an element class IRI, taking into account which kind of diagram the element is in.
     *
     * [ELEMENT_TYPES] is a class-diagram table, and applying it to a sequence diagram produced three
     * unrelated metaclasses on one lifeline axis. Measured on one diagram before this change:
     *
     * ```turtle
     * <…/element/Web_Shop>  a uml:Lifeline .   # participant — the only correct one
     * <…/element/Customer>  a uml:Actor .      # actor
     * <…/element/Order_DB>  a uml:Node .       # database — a *deployment* metaclass
     * ```
     *
     * UML 2.5.1 §17.3 is unambiguous: every participant in an Interaction **is** a `Lifeline`. What it
     * stands for is a separate fact, carried by `Lifeline::represents` — which needs a
     * `ConnectableElement` this converter does not synthesise, so it is not emitted. The actor-ness or
     * database-ness survives as `schema:keywords`, and `uml:Lifeline` is the type.
     *
     * `uml:Lifeline` is also `rdfs:subClassOf uml:NamedElement`, not a Classifier, so the old output
     * was not two granularities of one idea — `uml:Actor` and `uml:Lifeline` sit on different branches
     * of the hierarchy and satisfy different shapes.
     *
     * Only sequence diagrams are overridden. `actor` in a use case diagram is genuinely a `uml:Actor`
     * and keeps that type, which is why this takes the diagram kind rather than changing the table.
     */
    fun resolveElementType(keyword: String, fallbackNs: String, diagramType: DiagramType): String =
        if (diagramType == DiagramType.SEQUENCE) "${fallbackNs}Lifeline"
        else resolveElementType(keyword, fallbackNs)

    /**
     * Whether [keyword] asserts that the classifier is abstract.
     *
     * `abstract class Foo` is the one keyword carrying a fact UML models directly:
     * `Classifier::isAbstract` (UML 2.5.1 §9.2), published as `uml:isAbstract`. It used to be
     * published only as the string `uml:stereotype "abstract"`, so a consumer asking "which classes
     * are abstract" had to know PlantUML's keyword vocabulary to find out — and the class was
     * `uml:Class` either way, so nothing else recorded it.
     */
    fun isAbstractKeyword(keyword: String?): Boolean = keyword == "abstract"

    /**
     * The keyword to publish as `schema:keywords`, or null when it says nothing worth publishing.
     *
     * The rule is one comparison: **publish the keyword only when it does not already name the class
     * the element was typed with.** `class` resolves to `uml:Class` and `interface` to
     * `uml:Interface`, so republishing those as a keyword restates the `rdf:type` in a weaker form.
     * `boundary` and `control` also resolve to `uml:Class`, so the keyword is the only record that
     * the author drew a robustness stereotype, and it survives.
     *
     * Deriving the rule rather than tabulating it matters because the resolved class is
     * context-dependent: after [resolveElementType] is asked for a sequence diagram, `actor` resolves
     * to `uml:Lifeline` rather than `uml:Actor`, so the same keyword is redundant in a use case
     * diagram and informative in a sequence diagram. A table would have to encode the context twice.
     *
     * Two sets of documented exceptions, because the derived rule is a string comparison and two kinds
     * of redundancy do not show up as one:
     *
     * [KEYWORDS_CARRIED_BY_ANOTHER_PREDICATE] — a different predicate already states the fact:
     *
     * - `abstract` → [isAbstractKeyword] publishes `uml:isAbstract true`.
     * - `initialState` / `finalState` → the class is `uml:Pseudostate` / `uml:FinalState` and
     *   `uml:pseudostateKind` says which kind.
     *
     * [KEYWORDS_NAMING_NO_DISTINCTION] — the keyword restates its class in different letters:
     *
     * - `enum` is an abbreviation of `uml:Enumeration`.
     * - `participant` is PlantUML's *default* participant, the absence of a shape choice, so
     *   `uml:Lifeline` already says everything it says. Its siblings — `actor`, `database`, `boundary`
     *   — are genuine choices and do survive.
     *
     * @param classIri the IRI the element was actually typed with, after type-mapping overrides
     */
    fun publishableKeyword(keyword: String?, classIri: String): String? {
        if (keyword == null) return null
        if (keyword in KEYWORDS_CARRIED_BY_ANOTHER_PREDICATE) return null
        if (keyword in KEYWORDS_NAMING_NO_DISTINCTION) return null
        val localName = classIri.substringAfterLast('#').substringAfterLast('/')
        return keyword.takeUnless { it.equals(localName, ignoreCase = true) }
    }

    /** Keywords whose meaning is published by a dedicated predicate — see [publishableKeyword]. */
    private val KEYWORDS_CARRIED_BY_ANOTHER_PREDICATE =
        setOf("abstract", "initialState", "finalState")

    /**
     * Keywords that restate their own class rather than adding to it — see [publishableKeyword].
     *
     * Kept explicit rather than guessed at with prefix matching, because "is this an abbreviation of
     * the class name" has no reliable mechanical test and a wrong answer silently drops author intent.
     */
    private val KEYWORDS_NAMING_NO_DISTINCTION = setOf("enum", "participant")

    /**
     * Resolves a relationship type IRI from the relationship type name.
     * Uses explicit mapping first, then falls back to namespace + capitalized name.
     */
    fun resolveRelationshipType(relTypeName: String, fallbackNs: String): String =
        RELATIONSHIP_TYPES[relTypeName] ?: "${fallbackNs}${relTypeName.replaceFirstChar { it.uppercaseChar() }}"

    /**
     * The published unqualified form of each UML relationship class, keyed by the class's local
     * name — not by the PlantUML arrow name.
     *
     * Read out of `arch:unqualifiedForm` in `uml-onto.ttl`, which declares it on seventeen
     * relationship classes. Keyed on the class because [RELATIONSHIP_TYPES] is not one-to-one:
     * `Uses` resolves to `uml:Usage`, and all three sequence arrows resolve to `uml:Message`. A
     * lookup on the arrow name would miss the first and invent an answer for the second.
     *
     * `Message` and `Transition` are absent on purpose: the ontology publishes no unqualified form
     * for either, so a sequence arrow and a state transition get no direct triple. The relationship
     * resource still carries the statement.
     */
    val PUBLISHED_UNQUALIFIED_FORM: Map<String, String> = mapOf(
        "Association"          to "associatedWith",
        "Aggregation"          to "aggregates",
        "Composition"          to "composedOf",
        "Generalization"       to "generalizes",
        "Realization"          to "realizes",
        "InterfaceRealization" to "realizesInterface",
        "Dependency"           to "dependsOn",
        "Usage"                to "uses",
        "Abstraction"          to "abstracts",
        "Include"              to "includes",
        "Extend"               to "extends",
        "Deployment"           to "deployedOn",
        "PackageImport"        to "importsPackage",
        "PackageMerge"         to "mergesPackage",
        "ControlFlow"          to "controlFlowsTo",
        "ObjectFlow"           to "objectFlowsTo",
        "InformationFlow"      to "informationFlowsTo",
    )

    /**
     * The predicate the published vocabulary declares for [relationshipClassIri], or `null`.
     *
     * Only answers for classes in the UML namespace. A relationship the type mapping retyped to
     * someone else's class has no published unqualified form this converter is entitled to guess
     * at — the mapping owner has to name the predicate too.
     */
    fun publishedUnqualifiedFormIri(relationshipClassIri: String): String? {
        if (!relationshipClassIri.startsWith(UML_NS)) return null
        val local = relationshipClassIri.removePrefix(UML_NS)
        return PUBLISHED_UNQUALIFIED_FORM[local]?.let { "$UML_NS$it" }
    }

    /**
     * The `uml:messageSort` value for a sequence-diagram arrow, or null for a relationship that
     * is not a message.
     *
     * All three sequence arrow kinds map to `uml:Message`, which loses the distinction PlantUML
     * draws — `->` from `->>` from the dotted reply — even though the parser already resolved it
     * (see [RelType]). `messageSort` is where UML 2.5.1 §17.4 records it, so emitting it keeps
     * information the conversion would otherwise discard, and satisfies `umlsh:MessageShape`.
     *
     * `asynchCall` rather than `asynchSignal` for `->>`: PlantUML does not distinguish a call from
     * a signal, and a call is the commoner reading of an async arrow between participants. UML's
     * own default for an unqualified message is `synchCall`, which is what `->` maps to.
     *
     * The values are the published `uml:MessageSort` individuals, and they live in [UML_NS] — the
     * same namespace as the classes. That is UML-DD-12: the nine UML Enumerations became
     * `owl:NamedIndividual`s closed with `owl:oneOf` inside `uml/onto`, and the separate
     * `uml/reference-data` namespace was retired. It now redirects to `uml/onto`, but a retired
     * *namespace* does not make its fragment IRIs resolvable, so emitting the old
     * `uml/reference-data#SynchCall` produced a term nothing defined.
     *
     * Unlike the class mappings above, these are deliberately **not** routed through
     * `--type-mapping`. They are individuals rather than a vocabulary to remap, and
     * `umlsh:MessageShape` now constrains them with `sh:class uml:MessageSort`, so a value moved
     * into a consumer's own namespace would not be a member of the enumeration.
     */
    fun messageSortIri(relType: RelType): String? = when (relType) {
        RelType.SEQUENCE_CALL   -> "${UML_NS}SynchCall"
        RelType.SEQUENCE_ASYNC  -> "${UML_NS}AsynchCall"
        RelType.SEQUENCE_RETURN -> "${UML_NS}Reply"
        else -> null
    }

    /**
     * The `uml:messageKind` individual for a message, or null when there is nothing to say.
     *
     * Only `Lost` is ever emitted, and only for PlantUML's `A ->x B`. The other three members of
     * the enumeration are deliberately left alone:
     *
     * - `Complete` is derived in UML from a Message having **both** a `sendEvent` and a
     *   `receiveEvent`. This converter emits no `uml:MessageEnd` resources at all, so it has no
     *   grounds to assert completeness — it would be claiming a fact about a structure it does not
     *   model. Absent is honest; `Complete` would not be.
     * - `Found` needs the mirror notation, a message arriving from outside the diagram. PlantUML
     *   writes that with a gate (`[-> B`), which the library reports as a `MessageExo` rather than a
     *   `Message`, and the parser reads only messages. Those arrows never reach the graph, so there
     *   is nothing here to label.
     * - `Unknown` would be emitted for every message, which says less than saying nothing.
     *
     * `umlsh:MessageShape` allows this: `messageKind` carries `sh:maxCount 1` with no `minCount`,
     * so it is optional, and `sh:class uml:MessageKind` is satisfied by the published individual.
     */
    fun messageKindIri(lost: Boolean): String? = if (lost) "${UML_NS}Lost" else null

    /**
     * The `uml:pseudostateKind` individual for an element, or null when it is not a pseudostate.
     *
     * A `uml:Pseudostate` says only that the vertex is transient; `pseudostateKind` says which of the
     * ten kinds it is, and without it an initial pseudostate is indistinguishable from a join or a
     * choice. PlantUML can only express one of them — `[*]` in the source position of a transition —
     * so `initial` is the only value reachable, and it is emitted rather than left to a default that
     * a consumer would have to know about.
     *
     * The property is named `pseudostateKind` rather than `kind` upstream because UML reuses "kind"
     * on `Pseudostate`, `Transition` and `Connector`, which would collapse three unrelated value sets
     * into one predicate.
     */
    fun pseudostateKindIri(keyword: String?): String? =
        if (keyword == "initialState") "${UML_NS}InitialPseudostate" else null

    /**
     * The `arch:Viewpoint` individual for a diagram kind, or null when there is nothing to claim.
     *
     * This is what replaced `uml:diagramType "SEQUENCE"` — an undeclared predicate carrying a Kotlin
     * enum name as a plain string. `uml-viewpoints.ttl` publishes all fourteen UML 2.5.1 diagram types
     * as `arch:Viewpoint` individuals, each with `arch:includesConcept` naming the metaclasses it may
     * draw, so the fact has a home with labels, definitions and a range a shape can constrain. See
     * ADR 0006 for why a viewpoint rather than a subclass of `arch:Diagram`.
     *
     * [DiagramType.UNKNOWN] returns null and **nothing is emitted**. That is the reason for moving to
     * an IRI at all: `"UNKNOWN"` was a value that looked like one and actually meant "the detector did
     * not recognise this file", so a consumer could match on it. Absence says the same thing and
     * cannot be mistaken for a kind of diagram.
     *
     * PlantUML reaches only seven of the fourteen. The other seven — object, package, composite
     * structure, profile, communication, timing and interaction overview — are either not parsed into
     * a distinct [DiagramType] or not expressible in PlantUML at all, and are left to the author's own
     * `'!la-view-link` rather than guessed at.
     *
     * @param ns the viewpoint namespace, from `--ns-uml-viewpoints`. Separate from the ontology
     *   namespace because the two documents are separate: classes live in `uml/onto#` and viewpoints
     *   in `uml/viewpoints#`, so deriving one from the other would be string surgery on a value a user
     *   may repoint anywhere.
     */
    fun viewpointIri(diagramType: DiagramType, ns: String): String? = when (diagramType) {
        DiagramType.CLASS -> "${ns}ClassDiagram"
        DiagramType.COMPONENT -> "${ns}ComponentDiagram"
        DiagramType.SEQUENCE -> "${ns}SequenceDiagram"
        DiagramType.USECASE -> "${ns}UseCaseDiagram"
        DiagramType.ACTIVITY -> "${ns}ActivityDiagram"
        // `umlvp:StateMachineDiagram`, which is UML's name for it. PlantUML calls it a state diagram
        // and the enum follows PlantUML; the graph follows the specification.
        DiagramType.STATE -> "${ns}StateMachineDiagram"
        DiagramType.DEPLOYMENT -> "${ns}DeploymentDiagram"
        DiagramType.UNKNOWN -> null
    }
}
