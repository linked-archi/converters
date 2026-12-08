package archi.linked.converter.plantuml

import archi.linked.converter.core.IriSegment
import archi.linked.converter.core.LabelIdentity
import net.sourceforge.plantuml.BlockUml
import net.sourceforge.plantuml.FileSystem
import net.sourceforge.plantuml.SourceStringReader
import net.sourceforge.plantuml.abel.Entity
import net.sourceforge.plantuml.abel.GroupType
import net.sourceforge.plantuml.abel.LeafType
import net.sourceforge.plantuml.abel.Link
import net.sourceforge.plantuml.classdiagram.AbstractEntityDiagram
import net.sourceforge.plantuml.core.Diagram
import net.sourceforge.plantuml.decoration.LinkDecor
import net.sourceforge.plantuml.klimt.creole.Display
import net.sourceforge.plantuml.security.SFile
import net.sourceforge.plantuml.sequencediagram.Message
import net.sourceforge.plantuml.sequencediagram.Participant
import net.sourceforge.plantuml.sequencediagram.ParticipantType
import net.sourceforge.plantuml.sequencediagram.SequenceDiagram
import net.sourceforge.plantuml.skin.ArrowHead
import org.slf4j.LoggerFactory
import java.io.File

/**
 * Parses a PlantUML file into a [PumlModel] using the plantuml-mit JVM library.
 *
 * Supported diagram types:
 * - Class diagrams (classes, interfaces, enums, packages, relationships)
 * - Component diagrams (components, interfaces, packages, dependencies)
 * - Sequence diagrams (participants, messages)
 * - Use case diagrams (actors, use cases, include/extend)
 *
 * Uses the PlantUML library's internal AST (AbstractEntityDiagram / SequenceDiagram)
 * to extract elements and relationships without re-implementing the PlantUML grammar.
 */
class PlantUmlParser {

    private val log = LoggerFactory.getLogger(PlantUmlParser::class.java)

    /**
     * @param modelId the `arch:Model` this file contributes to
     * @param viewId the `arch:View` this file becomes. Defaults to [modelId] only because a
     *   `.puml` carries no diagram id of its own — a diagram index supplies the real one.
     */
    fun parse(file: File, modelId: String, viewId: String = modelId): PumlModel {
        FileSystem.getInstance().setCurrentDir(SFile.fromFile(file.absoluteFile.parentFile))
        try {
            return parseSource(file.readText(), modelId, file.name, viewId)
        } finally {
            FileSystem.getInstance().reset()
        }
    }

    fun parseSource(
        source: String,
        modelId: String,
        sourceFile: String,
        viewId: String = modelId,
    ): PumlModel {
        val reader = SourceStringReader(source)
        val blocks: List<BlockUml> = reader.blocks

        if (blocks.isEmpty()) {
            log.warn("No PlantUML diagrams found in: $sourceFile")
            return PumlModel(modelId, sourceFile, DiagramType.UNKNOWN, null, emptyList(), emptyList(), emptyList())
        }

        return when (val diagram: Diagram = blocks.first().diagram) {
            is AbstractEntityDiagram -> parseEntityDiagram(diagram, modelId, sourceFile, viewId)
            is SequenceDiagram       -> parseSequenceDiagram(diagram, modelId, sourceFile, viewId)
            else -> {
                log.warn("Unsupported diagram type: ${diagram::class.simpleName} in $sourceFile")
                PumlModel(modelId, sourceFile, DiagramType.UNKNOWN, null, emptyList(), emptyList(), emptyList())
            }
        }
    }

    // ---- Entity diagrams (class, component, use case, deployment) ----

    private fun parseEntityDiagram(
        diagram: AbstractEntityDiagram,
        modelId: String,
        sourceFile: String,
        viewId: String,
    ): PumlModel {
        val diagramType = detectEntityDiagramType(diagram)
        val title = displayText(diagram.titleDisplay)

        val elements = mutableListOf<PumlElement>()
        val elementIdByCode = mutableMapOf<String, String>()

        // Leaves (non-group entities: classes, interfaces, actors, states, etc.)
        for (leaf in diagram.leafs()) {
            val keyword = leafTypeToKeyword(leaf)
            val displayed = stripBrackets(leaf.display.toString().trim())
            // `[*]` carries no display, so it used to be dropped here — and then reappeared as a
            // relationship endpoint via the emitter's fallback, minting an IRI with no type on it,
            // which is what the shapes reported as neither a Classifier nor a ModelConcept. It is a
            // real vertex of the machine, so it is emitted as one.
            val implicit = implicitVertexName(leaf.leafType)
            if (displayed.isEmpty() && implicit == null) continue
            val name = displayed.ifEmpty { implicit!! }
            val id = elementId(leaf.quark.name, name)
            elements.add(
                PumlElement(
                    id = id, name = name, keyword = keyword, namespace = groupElementId(leaf.parentContainer),
                    code = leaf.quark.name,
                )
            )
            elementIdByCode[leaf.quark.name] = id
        }

        // Groups (packages, namespaces, frames)
        for (group in diagram.groups()) {
            if (group.isRoot) continue
            val id = groupElementId(group) ?: continue
            val name = stripBrackets(group.display.toString().trim())
            val keyword = groupTypeToKeyword(group.groupType)
            elements.add(
                PumlElement(
                    id = id, name = name, keyword = keyword, namespace = groupElementId(group.parentContainer),
                    code = group.quark.name,
                )
            )
            elementIdByCode[group.quark.name] = id
        }

        // Relationships (links)
        val relationships = mutableListOf<PumlRelationship>()
        val relCounter = mutableMapOf<String, Int>()
        for (link in diagram.links) {
            val srcCode = link.entity1.quark.name
            val tgtCode = link.entity2.quark.name
            val srcId = elementIdByCode[srcCode] ?: slugify(srcCode)
            val tgtId = elementIdByCode[tgtCode] ?: slugify(tgtCode)
            val label = displayText(link.label)
            val relType = linkToRelType(link, diagramType)
            val relName = relationshipId(srcId, tgtId, label, relType, relCounter)
            relationships.add(PumlRelationship(id = relName.id, sourceId = srcId, targetId = tgtId, label = label, relType = relType, notation = relName.notation))
        }

        val view = PumlView(
            id = viewId,
            title = title,
            elementIds = elements.map { it.id },
            relationshipIds = relationships.map { it.id }
        )
        return PumlModel(modelId, sourceFile, diagramType, title, elements, relationships, listOf(view))
    }

    // ---- Sequence diagrams ----

    private fun parseSequenceDiagram(
        diagram: SequenceDiagram,
        modelId: String,
        sourceFile: String,
        viewId: String,
    ): PumlModel {
        val title = displayText(diagram.titleDisplay)

        val elements = mutableListOf<PumlElement>()
        val elementIdByCode = mutableMapOf<String, String>()

        for (participant in diagram.participants()) {
            val name = stripBrackets(participant.getDisplay(false).toString().trim())
            if (name.isEmpty()) continue
            val id = elementId(participant.code, name)
            val keyword = participantTypeToKeyword(participant.type)
            elements.add(
                PumlElement(
                    id = id, name = name, keyword = keyword, namespace = null,
                    code = participant.code,
                )
            )
            elementIdByCode[participant.code] = id
        }

        val relationships = mutableListOf<PumlRelationship>()
        val relCounter = mutableMapOf<String, Int>()
        for (event in diagram.events()) {
            if (event !is Message) continue
            val srcId = elementIdByCode[event.participant1.code] ?: slugify(event.participant1.code)
            val tgtId = elementIdByCode[event.participant2.code] ?: slugify(event.participant2.code)
            val label = displayText(event.label)
            val arrow = event.arrowConfiguration
            // isDotted before isAsync deliberately. `-->>` is both — a dotted async arrow, read as
            // an asynchronous reply — and UML's MessageSort cannot say so: `reply` is a sort in its
            // own right, not a modifier, so it cannot be combined with `asynchCall`. One of the two
            // facts has to go. Dropping the asynchrony keeps the arrow out of the set of calls,
            // which is what a consumer asking "what calls what" needs; dropping the return
            // semantics would put a reply into that set. So the dotted body wins.
            val relType = when {
                arrow.isDotted  -> RelType.SEQUENCE_RETURN
                arrow.isAsync1() || arrow.isAsync2() -> RelType.SEQUENCE_ASYNC
                else            -> RelType.SEQUENCE_CALL
            }
            // `A ->x B` — PlantUML's lost message. The cross sits on the arrow's target end, so it
            // is `dressing2` that carries it. UML records this as messageKind rather than as a
            // sort, which is why it is a separate field: a lost synchronous call is still a
            // synchCall.
            val lost = arrow.dressing2.head == ArrowHead.CROSSX
            val relName = relationshipId(srcId, tgtId, label, relType, relCounter)
            relationships.add(
                PumlRelationship(
                    id = relName.id, sourceId = srcId, targetId = tgtId, label = label,
                    relType = relType, lost = lost, notation = relName.notation,
                )
            )
        }

        val view = PumlView(
            id = viewId,
            title = title,
            elementIds = elements.map { it.id },
            relationshipIds = relationships.map { it.id }
        )
        return PumlModel(modelId, sourceFile, DiagramType.SEQUENCE, title, elements, relationships, listOf(view))
    }

    // ---- Helpers ----

    /**
     * [display] as one line of text, or null when there is none.
     *
     * Used for a diagram's title and for a relationship's label, which had the same bug for the
     * same reason.
     *
     * A [Display] is a *list* of lines, and its `toString()` is the list's — so reading it as a
     * string produced two wrong answers at once. An untitled diagram carries the [Display.NULL]
     * sentinel, which renders as the four characters `NULL`, so every untitled diagram was labelled
     * `NULL`; and a titled one rendered as `[Order Flow]`, brackets included, so every titled
     * diagram published its label wrapped in the list's punctuation.
     *
     * A relationship label went the same way: `ClientApp -> OrderService: create order` published
     * `skos:prefLabel "[create order]"`, and an *unlabelled* arrow yielded the two characters `[]`
     * — which is not empty, so it counted as a label. That second case is why this matters beyond
     * the literal: [relationshipId] keys an unlabelled relationship on its kind instead, and could
     * not tell that it had no label to key on.
     *
     * So the sentinel is tested rather than its text — which also keeps a title that genuinely reads
     * `NULL` — and the lines are read as lines. They are joined with a space because a label is one
     * line of text: a two-line `title` is one name the author wrapped for the picture's sake, not
     * two names, and a newline inside a `skos:prefLabel` only moves the problem to whoever renders
     * it.
     */
    private fun displayText(display: Display?): String? =
        display
            ?.takeUnless { Display.isNull(it) }
            ?.asList()
            ?.map { it.toString().trim() }
            ?.filter { it.isNotEmpty() }
            ?.joinToString(" ")
            ?.takeIf { it.isNotEmpty() }

    /**
     * Which kind of diagram this is, from the PlantUML diagram class and then from what it contains.
     *
     * PlantUML offers only **three** entity-diagram classes, which is the whole difficulty:
     *
     * | PlantUML class | UML diagram kinds it serves |
     * |---|---|
     * | `ClassDiagram` | class |
     * | `StateDiagram` | state machine |
     * | `DescriptionDiagram` | component, use case, **and** deployment |
     *
     * So the class name settles two of the kinds and cannot settle the third. This used to match
     * substrings against the class name for `Component`, `UseCase`, `Deploy` and `Activity` — none of
     * which appear in any of the three names, so all four branches were dead and every component, use
     * case and deployment diagram fell through `else` to [DiagramType.CLASS]. Measured: a component
     * diagram, a use case diagram and a deployment diagram all resolved to `CLASS`.
     *
     * That was survivable while the kind was published as a string nobody read. It is not survivable
     * now that it becomes `arch:viewConformsToViewpoint`, because a component diagram claiming
     * conformance to `umlvp:ClassDiagram` is a false statement that SHACL will act on and a consumer
     * will believe.
     *
     * A `DescriptionDiagram` is therefore classified by the leaves it actually holds, which is the only
     * evidence there is. Use case wins over the others because an actor pointing at a use case is
     * unambiguous, while a `node` may plausibly appear on a component diagram. When the leaves say
     * nothing — an empty diagram, or one built only from generic boxes — the answer is
     * [DiagramType.UNKNOWN] and **no viewpoint is claimed**, which is the honest outcome and the one
     * `UmlTypeDefaults.viewpointIri` maps to silence.
     *
     * The old `else -> CLASS` fallback is gone for the same reason: a diagram class this parser does
     * not recognise is not evidence of a class diagram.
     */
    private fun detectEntityDiagramType(diagram: AbstractEntityDiagram): DiagramType {
        val name = diagram::class.simpleName ?: ""
        return when {
            name.contains("Class", ignoreCase = true) -> DiagramType.CLASS
            name.contains("State", ignoreCase = true) -> DiagramType.STATE
            name.contains("Description", ignoreCase = true) -> describedDiagramType(diagram)
            else -> DiagramType.UNKNOWN
        }
    }

    /**
     * Which kind of diagram a `DescriptionDiagram` is, from what it draws.
     *
     * Ordered by how conclusive each piece of evidence is rather than by preference:
     *
     * 1. **A use case leaf** only appears on a use case diagram. `LeafType.USECASE` is a distinct leaf
     *    type, so this is the one case the leaf type alone settles.
     * 2. **A node, device or artifact symbol** is deployment vocabulary. These are *not* distinct leaf
     *    types — PlantUML reports `node Server` and `artifact App` as `LeafType.DESCRIPTION` like any
     *    other box, and the only thing separating them is the `USymbol` chosen to draw them. Checked
     *    before the component case because a deployment diagram normally draws components too.
     * 3. **Anything else with a description leaf** is read as a component diagram, which is what a bare
     *    `[Box]` means in PlantUML.
     * 4. **No leaves at all** claims nothing.
     *
     * Step 2 is the uncomfortable one: it matches on the simple names of PlantUML's own symbol classes,
     * which is the same coupling that made the original detection fail silently. It is used because it
     * is the only evidence that exists, and the mitigation is that [DiagramType] is now pinned per kind
     * by `ViewpointConformanceTest` — a PlantUML rename fails a test rather than quietly relabelling
     * every deployment diagram as a component diagram.
     */
    private fun describedDiagramType(diagram: AbstractEntityDiagram): DiagramType {
        val leaves = diagram.leafs()
        if (leaves.isEmpty()) return DiagramType.UNKNOWN

        if (leaves.any { it.leafType == LeafType.USECASE || it.leafType == LeafType.USECASE_BUSINESS }) {
            return DiagramType.USECASE
        }
        if (leaves.any { isDeploymentSymbol(it) }) return DiagramType.DEPLOYMENT
        if (leaves.any { it.leafType == LeafType.DESCRIPTION }) return DiagramType.COMPONENT
        return DiagramType.UNKNOWN
    }

    /**
     * Whether [leaf] is drawn with one of UML's deployment symbols.
     *
     * `node`, `device`, `artifact` and `database` all arrive as `LeafType.DESCRIPTION`; the symbol is
     * the only thing that distinguishes them from a component. Read defensively — the accessor is
     * PlantUML's and a null symbol is normal on other diagram kinds.
     */
    private fun isDeploymentSymbol(leaf: Entity): Boolean =
        descriptionSymbolKeyword(leaf) in DEPLOYMENT_KEYWORDS

    /**
     * The PlantUML keyword that declared [leaf].
     *
     * Reads the leaf rather than only its [LeafType] because on a `DescriptionDiagram` the type is not
     * enough: `actor`, `component`, `node`, `artifact` and `database` all arrive as
     * `LeafType.DESCRIPTION`, and the only thing separating them is the `USymbol` PlantUML chose to
     * draw. Mapping the type alone made every one of them `component`, which is why `uml:Actor` was
     * **never emitted from any diagram** — the `"actor"` entry in `UmlTypeDefaults.ELEMENT_TYPES` was
     * reachable only from a sequence participant, and those are lifelines.
     *
     * The same coupling to PlantUML's internal class names as [describedDiagramType], and the same
     * mitigation: each keyword is pinned by a test, so a rename upstream fails the build instead of
     * quietly relabelling every actor as a component.
     */
    private fun leafTypeToKeyword(leaf: Entity): String {
        if (leaf.leafType == LeafType.DESCRIPTION) {
            descriptionSymbolKeyword(leaf)?.let { return it }
        }
        return leafTypeToKeyword(leaf.leafType)
    }

    /**
     * The keyword a `DescriptionDiagram` leaf's `USymbol` stands for, or null when it is not one we
     * distinguish.
     *
     * Matched as substrings because the symbol classes carry version suffixes — `USymbolComponent2` —
     * so an exact name would break on the next PlantUML revision without saying why.
     */
    private fun descriptionSymbolKeyword(leaf: Entity): String? {
        val symbol = try {
            leaf.uSymbol?.let { it::class.simpleName }
        } catch (e: Throwable) {
            null
        } ?: return null
        return DESCRIPTION_SYMBOL_KEYWORDS.entries
            .firstOrNull { (fragment, _) -> symbol.contains(fragment, ignoreCase = true) }
            ?.value
    }

    private fun leafTypeToKeyword(type: LeafType): String = when (type) {
        LeafType.INTERFACE      -> "interface"
        LeafType.ABSTRACT_CLASS -> "abstract"
        LeafType.ENUM           -> "enum"
        LeafType.ANNOTATION     -> "annotation"
        LeafType.USECASE,
        LeafType.USECASE_BUSINESS -> "usecase"
        LeafType.DESCRIPTION    -> "component"
        LeafType.ENTITY         -> "entity"
        // A simple state used to fall through to `class`, so every state in every state diagram was
        // published as a `uml:Class`. Only *composite* states were typed correctly, because those are
        // groups and took the `GroupType.STATE` branch in [groupTypeToKeyword] instead. Nothing
        // reported it: `uml:Class` is a Classifier, so it satisfied the association shapes the
        // transitions were being checked against.
        LeafType.STATE          -> "state"
        // The two ends of `[*]`. PlantUML distinguishes them itself, so which is which does not have
        // to be inferred from the direction of the transition that mentions it.
        LeafType.CIRCLE_START   -> "initialState"
        LeafType.CIRCLE_END     -> "finalState"
        else                    -> "class"
    }

    /**
     * A readable name for a vertex PlantUML draws rather than names, or null for anything named.
     *
     * `[*]` has no label — its display is empty — and something has to fill the gap, because a
     * `uml:Pseudostate` and a `uml:FinalState` are both `uml:Vertex`, hence both `uml:NamedElement`,
     * and `umlsh:NamedElementShape` requires a `skos:prefLabel` on every one of those.
     *
     * These names are not identifiers. The id comes from PlantUML's own region-scoped quark name, so
     * the two `[*]`s of a machine with a nested region stay distinct (`start`, `start_Running`) while
     * both read "initial".
     */
    private fun implicitVertexName(type: LeafType): String? = when (type) {
        LeafType.CIRCLE_START -> "initial"
        LeafType.CIRCLE_END   -> "final"
        else                  -> null
    }

    private fun groupTypeToKeyword(type: GroupType): String = when (type) {
        GroupType.PACKAGE -> "package"
        GroupType.STATE   -> "state"
        else              -> "package"
    }

    private fun participantTypeToKeyword(type: ParticipantType): String = when (type) {
        ParticipantType.ACTOR       -> "actor"
        ParticipantType.BOUNDARY    -> "boundary"
        ParticipantType.CONTROL     -> "control"
        ParticipantType.ENTITY      -> "entity"
        ParticipantType.DATABASE    -> "database"
        ParticipantType.COLLECTIONS -> "collections"
        ParticipantType.QUEUE       -> "queue"
        else                        -> "participant"
    }

    /**
     * The kind of relationship a link represents, which depends on the kind of diagram it is in.
     *
     * [diagramType] is needed for state machines and only for them. A transition is written `-->`,
     * and PlantUML reports it with no decoration and a normal line — the same shape as a plain
     * association in a class diagram — so nothing about the link itself distinguishes the two. Every
     * transition therefore fell through to [RelType.ASSOCIATION], and a state diagram converted to a
     * set of classes joined by associations. The diagram kind is the only thing that can tell them
     * apart, and the parser has known it all along without using it.
     */
    private fun linkToRelType(link: Link, diagramType: DiagramType): RelType {
        if (diagramType == DiagramType.STATE) return RelType.STATE_TRANSITION

        val linkType = link.type
        val decor1 = linkType.decor1
        val decor2 = linkType.decor2
        val style = linkType.style.toString()
        val isDotted = style.contains("DASHED", ignoreCase = true)
                    || style.contains("DOTTED", ignoreCase = true)
        return when {
            // ..|> realization must be checked before generalization
            decor2 == LinkDecor.REDEFINES  || decor1 == LinkDecor.REDEFINES     -> RelType.REALIZATION
            isDotted && (decor2 == LinkDecor.EXTENDS || decor1 == LinkDecor.EXTENDS) -> RelType.REALIZATION
            linkType.isExtends                                                   -> RelType.GENERALIZATION
            decor2 == LinkDecor.EXTENDS    || decor1 == LinkDecor.EXTENDS       -> RelType.GENERALIZATION
            isDotted && (decor2 == LinkDecor.ARROW || decor1 == LinkDecor.ARROW) -> RelType.DEPENDENCY
            isDotted                                                             -> RelType.DEPENDENCY
            decor2 == LinkDecor.COMPOSITION || decor1 == LinkDecor.COMPOSITION  -> RelType.COMPOSITION
            decor2 == LinkDecor.AGREGATION  || decor1 == LinkDecor.AGREGATION   -> RelType.AGGREGATION
            decor2 == LinkDecor.ARROW || decor1 == LinkDecor.ARROW              -> RelType.ASSOCIATION
            else                                                                 -> RelType.ASSOCIATION
        }
    }

    /**
     * Removes the punctuation a `Display`'s `toString()` wraps its lines in.
     *
     * The same problem [displayText] solves by reading the lines instead, and deliberately *not* solved
     * the same way here. This shaves the display text, which is what an element without an `as`
     * clause takes its [elementId] from, and an id is a published IRI. A multi-line name yields
     * `a, b` through this path and would yield `a b` through [displayText] — a different slug, so a
     * different IRI for every element affected. Changing that is an identity change, not a cleanup.
     */
    private fun stripBrackets(s: String): String =
        s.removePrefix("[").removeSuffix("]")

    /**
     * The identifier for an element: the name the author refers to it by in the source.
     *
     * PlantUML gives an element two names, and only one of them is an identifier.
     * `class "Payment Gateway" as PayGw` *displays* `Payment Gateway` and is *referred to* as
     * `PayGw` — in every arrow, and in every `'!la-link`. [code] is that referring name; PlantUML
     * calls it the entity's code, and sets it to the display text when the author writes no `as`
     * clause. So this reads "the alias where there is one, the display name otherwise" without
     * needing to branch on which case it is in.
     *
     * Two properties follow, and both are the reason the code is preferred over the display text.
     *
     * **The code is unique within a diagram; the display name is not.** PlantUML resolves an arrow
     * endpoint by code, so two entities cannot share one — declaring the same code twice declares
     * one entity. Nothing constrains the display text, so
     *
     * ```
     * class "Order Service" as Primary
     * class "Order Service" as Replica
     * Primary --> Replica : replicates
     * ```
     *
     * is two entities and one arrow between them. Keyed on the display name they mint one IRI, the
     * two collapse into a single resource, and the arrow becomes a self-loop whose `arch:source` and
     * `arch:target` are equal. Keyed on the code they are `Primary` and `Replica`, and the arrow
     * runs between them. The uniqueness an identifier needs is one PlantUML already enforces, so
     * this takes it rather than hoping the labels differ.
     *
     * **A label is edited; an identifier is not.** Renaming the box above to `"Payment Gateway (EU)"`
     * is a presentation change, and the code it is referred to by does not move — so neither does
     * its IRI, nor the IRIs of the relationships composed from it. The display text remains the
     * `skos:prefLabel`, which is where a reader's name belongs.
     *
     * A vertex PlantUML draws rather than names is covered by the same rule: `[*]` carries no
     * display text, and its code is region-scoped (`*start*`, `*start*Running`), so the two `[*]`s
     * of a machine with a nested region stay distinct while both read "initial".
     *
     * @param code the entity's referring name, from `quark.name` or `Participant.code`
     * @param displayName the fallback, for an entity whose code is absent
     */
    /**
     * The id of the element a group becomes, or null for the root and for a group with no name,
     * which become nothing. Also what a member's [PumlElement.namespace] names, so the two cannot
     * disagree about which groups exist.
     */
    private fun groupElementId(group: Entity?): String? {
        if (group == null || group.isRoot) return null
        val name = stripBrackets(group.display.toString().trim())
        return if (name.isEmpty()) null else elementId(group.quark.name, name)
    }

    private fun elementId(code: String?, displayName: String): String =
        code?.trim()?.takeIf { it.isNotEmpty() }?.let { slugify(it) } ?: slugify(displayName)

    /**
     * A name reduced to an IRI path segment.
     *
     * Delegates to [archi.linked.converter.core.LabelIdentity.slug], which is shared with the
     * cross-view collision check so that the rule deciding what an id *is* and the rule deciding
     * whether two views agree cannot drift apart.
     *
     * Applied to a code as well as to a display name, because a code is only *usually* free of
     * characters an IRI segment cannot hold: PlantUML sets it to the display text where there is no
     * `as` clause, so `participant "Book API"` carries the space through to here.
     */
    fun slugify(name: String): String = LabelIdentity.slug(name)

    /**
     * The local id for a relationship: its endpoints, then what distinguishes it between them.
     *
     * A relationship has no identifier of its own in PlantUML, so one is synthesised — and
     * `{source}__{target}` alone is not enough to name it. Two participants exchange many messages,
     * and two classes can be joined by more than one kind of relationship, so the endpoints
     * identify a *pair*, not an edge between them.
     *
     * The label is what an author uses to tell those edges apart, so it is what the id is built
     * from. That makes identity positional only as a last resort, and it makes it agree across
     * views: the same arrow drawn in
     * two diagrams mints one IRI and merges into one resource, which is the whole point of grouping
     * views into a model. It also removes a defect — the suffix below is counted per file while the
     * IRI namespace is per model, so while the base id was just the endpoints, a call in one view
     * and a reply in another collided on one resource and accumulated both labels and both
     * `uml:messageSort` values.
     *
     * The label is lower-cased on the way in, unlike an element's, because it is prose rather than
     * a name someone capitalised deliberately: `create order` and `Create Order` are the same
     * message written twice, and should not be two IRIs. An element keeps its case because
     * `OrderService` is a name.
     *
     * [kind] carries an unlabelled relationship, since PlantUML offers nothing else to key on —
     * `A -> B` and `A --> B` with no labels differ only in being a call and a reply. Where even that
     * is equal the arrows are indistinguishable in the source, and the counter separates them by
     * order of appearance. That last case is the only remaining order-dependence, and it is
     * confined to arrows a reader could not tell apart either.
     *
     * ## The composed form is not the id
     *
     * What this returns is a *pair*: the composed name, and the bounded IRI segment derived from it.
     *
     * The composition above has no length limit, because two endpoint ids and a label are all
     * author-supplied text. A path segment does have one: it becomes a filename wherever the graph is
     * materialised as documents, and 255 bytes is the ceiling on every mainstream filesystem. Composing
     * three unbounded pieces produced segments of 644 bytes on a real corpus — not from pathological
     * input, but from the ordinary practice of naming a participant after the URL of its API contract.
     *
     * So `IriSegment.bounded` truncates the composed form for legibility and appends a digest of the
     * whole of it to carry the identity. Every identity property described above survives untouched,
     * because the digest is taken over exactly the string that used to be the id: the same arrow drawn
     * in two views still digests the same and still merges, and a call still separates from a reply.
     * What changes is only that the address stops growing with its inputs.
     *
     * The composed form is published as `skos:notation`, so nothing is lost — it is the way back from
     * an id to the arrow.
     */
    private fun relationshipId(
        srcId: String,
        tgtId: String,
        label: String?,
        relType: RelType,
        counter: MutableMap<String, Int>,
    ): RelationshipName {
        val discriminator = label?.let { labelSlug(it) } ?: relType.idKind()
        val baseId = "${srcId}__${tgtId}__${discriminator}"
        val count = counter.merge(baseId, 1, Int::plus)!!
        val readable = if (count == 1) baseId else "${baseId}_$count"
        return RelationshipName(id = IriSegment.bounded(readable), notation = readable)
    }

    /** The bounded IRI segment for a relationship, and the readable form it was derived from. */
    private data class RelationshipName(val id: String, val notation: String)

    /**
     * [slugify] for prose: case is folded too, so an edited capital does not move an IRI.
     *
     * This is [archi.linked.converter.core.LabelIdentity.canonical], and it is the *same* function the
     * collision check compares with — which is the point. A check that compared raw labels rejected
     * exactly the differences this discards.
     */
    private fun labelSlug(label: String): String = LabelIdentity.canonical(label)

    /**
     * The short name of a relationship kind, for the id of a relationship with no label.
     *
     * The sequence kinds are spelled for a reader of the IRI rather than after [RelType]: an
     * unlabelled arrow reads `ClientApp__OrderService__call`, not `ClientApp__OrderService__sequence_call`. The rest take the
     * enum name, which already reads as the UML class they map to.
     */
    private fun RelType.idKind(): String = when (this) {
        RelType.SEQUENCE_CALL     -> "call"
        RelType.SEQUENCE_RETURN   -> "reply"
        RelType.SEQUENCE_ASYNC    -> "async"
        RelType.STATE_TRANSITION  -> "transition"
        else                      -> name.lowercase()
    }

    private companion object {
        /**
         * PlantUML `USymbol` class-name fragments, and the keyword each one stands for.
         *
         * The single source for both jobs the symbol does: naming the element's keyword — hence its UML
         * class — in [descriptionSymbolKeyword], and telling a deployment diagram from a component one
         * in [describedDiagramType]. Those used to be two substring lists that could disagree.
         *
         * Matched as substrings because the classes carry version suffixes — `USymbolComponent2` — so an
         * exact name would break on the next PlantUML revision without saying why. Ordered, with
         * `Component` last, so a future symbol name that embeds a more specific word still resolves to
         * the specific keyword.
         */
        val DESCRIPTION_SYMBOL_KEYWORDS: Map<String, String> = linkedMapOf(
            "Actor" to "actor",
            "Usecase" to "usecase",
            "Boundary" to "boundary",
            "Control" to "control",
            "Collections" to "collections",
            "Queue" to "queue",
            "Database" to "database",
            "Artifact" to "artifact",
            "Device" to "device",
            "Node" to "node",
            "Interface" to "interface",
            "Entity" to "entity",
            "Component" to "component",
        )

        /**
         * Keywords that make a `DescriptionDiagram` a deployment diagram.
         *
         * `database` counts because `database X` is deployment vocabulary and it already resolves to
         * `uml:Node`.
         */
        val DEPLOYMENT_KEYWORDS = setOf("node", "artifact", "device", "database")
    }
}
