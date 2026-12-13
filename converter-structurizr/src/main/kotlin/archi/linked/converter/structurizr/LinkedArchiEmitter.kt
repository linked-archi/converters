package archi.linked.converter.structurizr

import archi.linked.converter.core.*
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.util.ModelBuilder
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.OWL
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.model.vocabulary.XSD

/**
 * Emits a Linked.Archi RDF dataset from a [StructurizrModel].
 *
 * Types come from two published documents, and [StructurizrVocabulary] holds both:
 * - `c4:` for the abstract model — `c4:Person`, `c4:SoftwareSystem`, `c4:Container`, `c4:Component`,
 *   `c4:Using`, and the `c4:hasContainer` / `c4:hasComponent` containment predicates.
 * - `structurizr:` for the deployment extension — `structurizr:DeploymentNode`,
 *   `structurizr:InfrastructureNode`, `structurizr:Deployment`.
 *
 * A custom element has no class in either document, by construction rather than by omission, and none
 * is invented for it — see [elementClass]. A relationship with such an element at either end, or one a
 * mapping gave another language's class, is the core's `arch:Association`, because C4's Using relates
 * C4's elements only.
 *
 * @param report where to send a fact a user needs to see rather than only a log reader: the property
 *   values that reached the graph as reified pairs for want of `--ns-vocab`, the custom element
 *   kinds that reached it with no class, and the relationships written as Association because an end
 *   is no C4 element.
 */
class LinkedArchiEmitter(
    private val report: (String) -> Unit = {},
) : BaseLinkedArchiEmitter("c4") {

    companion object {
        const val C4_NS = StructurizrVocabulary.NS_C4

        /**
         * The `--type-mapping` key that gives every custom element one class, whatever its token.
         *
         * `C4ElementType.CUSTOM.name.lowercase()`, so it sits in the same key space as `person` and
         * `software_system` and needs no separate section. Written as a constant because the emitter and
         * the report have to name the same key.
         */
        const val CUSTOM_MAPPING_KEY = "custom"

        /** Stands for "a custom element with no `metadata`" in [unmappedCustomTypes]. */
        private const val UNTYPED_CUSTOM = "\u0000none"

        /**
         * The IRI segment the workspace's own documentation sections are minted under.
         *
         * `workspace` rather than an element id, because the subject is the model. It cannot collide
         * with an element's segment: Structurizr ids are numeric counters.
         */
        const val WORKSPACE_DOC_OWNER = "workspace"

        /**
         * The `arch:Viewpoint` individual for a C4 view kind, or null when there is nothing to claim.
         *
         * `C4ViewType` was parsed by `StructurizrParser` and then **discarded** at emission: every view
         * came out as a bare `arch:Diagram` with no record of whether it was a container diagram or a
         * system landscape, even though the workspace JSON says so and the parser read it. `c4vp:`
         * publishes the vocabulary, so the fact now has somewhere to go. See ADR 0006.
         *
         * [C4ViewType.FILTERED] claims nothing. A filtered view is a *view of another view* with tags
         * included or excluded — it has no kind of its own, it inherits the base view's, so naming a
         * viewpoint for it would assert something Structurizr does not say.
         */
        /**
         * Structurizr tags that say nothing a consumer cannot already read off `rdf:type`.
         *
         * Structurizr writes tags as a comma-separated list and prepends its own structural ones, so
         * `tags: "Element,Container,Database"` is two automatic tags followed by the author's single
         * real one. Publishing all three would restate `c4:Container` in a weaker form and add
         * `Element`, which is true of every element in the workspace.
         *
         * The same redundant-versus-informative split PlantUML's keyword gets from
         * `UmlTypeDefaults.publishableKeyword`, reached differently: here the redundant set is fixed by
         * the tool rather than derivable from the class name, because Structurizr spells its tags with
         * a space (`Software System`) while the class is `c4:SoftwareSystem`.
         *
         * `Relationship` is included because Structurizr tags relationships too, with the same
         * automatic first entry.
         *
         * `Container Instance` and `Software System Instance` are the tags Structurizr puts on a
         * deployment instance. They were not in this set before because instances never reached the
         * emitter at all — the parser stopped at the top of the deployment tree. Now that they do,
         * publishing `Container Instance` as a keyword would restate the `structurizr:Deployment` the
         * instance is already emitted as.
         */
        val STRUCTURAL_TAGS = setOf(
            "Element", "Person", "Software System", "Container", "Component",
            "Deployment Node", "Infrastructure Node", "Relationship",
            "Container Instance", "Software System Instance",
        )

        /**
         * The author's own tags — everything Structurizr did not add itself.
         *
         * These were parsed into [C4Element.tags] and [C4Relationship.tags] and then **discarded** at
         * emission, so a `Database` tag an author had written, and any tag a view filtered on, existed
         * in the workspace and nowhere in the graph. Published as `schema:keywords`, the same predicate
         * PlantUML's surviving keyword uses. See ADR 0007.
         */
        fun authoredTags(tags: List<String>): List<String> =
            tags.map { it.trim() }.filter { it.isNotEmpty() && it !in STRUCTURAL_TAGS }

        fun viewpointIri(type: C4ViewType, ns: String): String? = when (type) {
            C4ViewType.SYSTEM_LANDSCAPE -> "${ns}SystemLandscape"
            C4ViewType.SYSTEM_CONTEXT -> "${ns}SystemContext"
            C4ViewType.CONTAINER -> "${ns}ContainerDiagram"
            C4ViewType.COMPONENT -> "${ns}ComponentDiagram"
            // `c4vp:C4Deployment`, not `DeploymentDiagram` — the published local name breaks the
            // pattern because C4's own name for the level is "deployment", not "deployment diagram".
            C4ViewType.DEPLOYMENT -> "${ns}C4Deployment"
            C4ViewType.DYNAMIC -> "${ns}DynamicDiagram"
            C4ViewType.FILTERED -> null
            // The published C4 catalogue declares seven viewpoints and none is this one, because a
            // custom view is by definition not a C4 level. Nothing to claim, so nothing claimed.
            C4ViewType.CUSTOM -> null
        }
    }

    /**
     * Why a property key reached the graph as a reified pair instead of as a predicate.
     *
     * Bucketed by *remedy* rather than counted together, because the three have nothing to do with one
     * another and a single message covering all of them would tell most readers to do the wrong thing:
     * renaming `schema:award` fixes nothing, and `--ns-vocab` does not reach it either.
     */
    private enum class PairReason {
        /** A plain key, and no `--ns-vocab` to mint it into. */
        NO_VOCAB_NAMESPACE,

        /** A key that cannot be a local name in an IRI — a space, a dot, a slash. */
        NOT_A_LOCAL_NAME,

        /** A prefixed key whose prefix no `--type-mapping` declares a namespace for. */
        UNDECLARED_PREFIX,

        /** `@id`, with no `--ns-global-id` to resolve it against. */
        NO_GLOBAL_NAMESPACE,

        /** `@type`, naming a class that resolves to no IRI. */
        UNRESOLVED_TYPE,

        /**
         * Two keys on one subject wanted the same predicate — `:gitUrl` and `gitUrl`.
         *
         * Both spellings promote here, so both used to be emitted, giving one predicate two values
         * with nothing to tell them apart. That is the fault ADR 0008 removed from `dct:created`,
         * arriving through a different door, and it silently broke the one-value-per-key rule the C4
         * authoring guide states. One spelling now wins and the other keeps its value as a pair.
         */
        SPELLED_TWICE,
    }

    /** Keys that reached the graph only as reified pairs, by reason, for the end-of-run report. */
    private val pairedKeys = linkedMapOf<PairReason, MutableSet<String>>()

    /**
     * Custom element `metadata` tokens that resolved to no class, for the end-of-run report.
     *
     * Holds [UNTYPED_CUSTOM] for a custom element that carries no token at all, so the two cases can be
     * told apart in the message: one needs a mapping keyed on its token, the other has no token to key
     * on and needs the blanket `custom` entry.
     */
    private val unmappedCustomTypes = linkedSetOf<String>()

    /** ADR status tokens that matched no published `ad:DecisionState`, for the end-of-run report. */
    private val unmappedDecisionStates = linkedSetOf<String>()

    /** Relationships written as the core's Association, an end being no C4 element, for the end-of-run report. */
    private val betweenLanguages = mutableListOf<String>()

    fun emit(model: StructurizrModel, opts: ConversionOptions): Model {
        // The model id, not nothing: `convert models/*.json --model-id one-model` converts several
        // workspaces into one model, and folder position counters have to continue across them or
        // each file restarts at 1 and the model's folders hold several members claiming the same
        // `schema:position`.
        resetState(opts.modelId)
        pairedKeys.clear()
        unmappedCustomTypes.clear()
        unmappedDecisionStates.clear()
        betweenLanguages.clear()

        val idOf = elementIds(model, opts)
        val mint = IriMinting(vf, opts.baseIri, notationSlug, opts.modelId)
        val vocab = LinkedArchiVocab(vf, opts.nsCore, opts.nsCoreVis)
        val terms = StructurizrVocabulary(vf, C4_NS, opts.nsStructurizr)

        val gSemantic = mint.semanticGraphIri()

        val gModel = mint.modelGraphIri()
        val gViews = mint.viewsGraphIri()
        val gProv = mint.provenanceGraphIri()
        val shapes = ShapeRegistry()

        val mb = ModelBuilder()
        registerNamespaces(mb, archi.linked.converter.core.ConversionOptions(
            inputFile = opts.inputFile, baseIri = opts.baseIri, modelId = opts.modelId,
            nsCore = opts.nsCore, nsCoreVis = opts.nsCoreVis, typeMapping = opts.typeMapping
        ))
        mb.setNamespace(StructurizrVocabulary.PREFIX_C4, C4_NS)
        mb.setNamespace(StructurizrVocabulary.PREFIX_STRUCTURIZR, opts.nsStructurizr)
        mb.setNamespace("c4vp", opts.nsC4Viewpoints)
        // Only when the workspace actually holds decision records, so a graph with no `!adrs` does not
        // carry a prefix for a vocabulary it never uses.
        if (model.elements.any { it.decisions.isNotEmpty() } || model.decisions.isNotEmpty()) {
            mb.setNamespace(StructurizrVocabulary.PREFIX_ARCH_DECISION, StructurizrVocabulary.NS_ARCH_DECISION)
        }
        // Registered last so they win over any prefix from the type mapping pointing at the same IRI,
        // which is the order the ArchiMate converter settled on for the same two options.
        opts.nsGlobalId?.let { mb.setNamespace("global", it) }
        opts.nsVocab?.let { mb.setNamespace("vocab", it) }
        if (opts.nsGlobalId != null) mb.setNamespace("owl", OWL.NAMESPACE)

        // ── Model ──
        // The model was minted for provenance and never declared as anything, so the container the
        // views belong to had no type. It needs one before it can carry a metamodel link — and every
        // other converter types it — so `arch:Model` is emitted here rather than left implied.
        mb.namedGraph(gModel).subject(mint.modelIri()).add(RDF.TYPE, vocab.model)
        emitModelIdentity(mb, mint, gModel, gProv)
        mb.namedGraph(gModel).subject(mint.modelIri())
            .add(vocab.modelConformsToMetamodel, vf.createIRI(Conformance.Metamodels.C4))

        // The workspace's own `!docs`, whose subject is the model rather than any element.
        emitSections(mb, gSemantic, terms, mint, mint.modelIri(), WORKSPACE_DOC_OWNER, model.sections)

        // ── Folders ──
        val folders = emitStandardFolders(mb, gModel, vocab, mint, opts.modelId)

        // ── Elements ──
        val elementIriById = mutableMapOf<String, IRI>()
        /** The class each element was given; `null` for a custom element no mapping names one for. */
        val elementClassById = mutableMapOf<String, IRI?>()
        for (elem in model.elements) {
            val iri = mint.elementIri(idOf(elem.id))
            elementIriById[elem.id] = iri

            val typeIri = elementClass(elem, terms, opts)
            elementClassById[elem.id] = typeIri

            mb.namedGraph(gSemantic).subject(iri)
                .add(RDF.TYPE, vocab.element)
                .add(RDF.TYPE, vocab.modelConcept)
                .add(vocab.inModel, mint.modelIri())

            // Optional, because a custom element may have no class to claim — see [elementClass].
            typeIri?.let { mb.namedGraph(gSemantic).subject(iri).add(RDF.TYPE, it) }

            // The author's own kind token, kept whether or not a class was found. Emitted even when
            // one was, because a mapped class is the *consumer's* reading of the token and the token
            // is what the workspace actually says — the same reason LeanIX keeps `dct:type` beside a
            // mapped fact sheet class.
            elem.metadata?.takeIf { it.isNotBlank() }?.let {
                mb.namedGraph(gSemantic).subject(iri).add(terms.dctType, vf.createLiteral(it))
            }

            if (opts.emitSkosLabels) mb.namedGraph(gSemantic).subject(iri).add(SKOS.PREF_LABEL, labelLiteral(elem.name, opts.labelLanguage))
            // The number the workspace gives the element, which an export assigns anew. A notation and not an
            // identifier: the name its author wrote, `structurizr.dsl.identifier`, is the `dcterms:identifier`
            // where a workspace has one, and two values under one term could not be told apart (ADR 0012).
            if (opts.emitIdentifiers) mb.namedGraph(gSemantic).subject(iri).add(SKOS.NOTATION, vf.createLiteral(elem.id))
            if (elem.description != null) mb.namedGraph(gSemantic).subject(iri).add(SKOS.DEFINITION, vf.createLiteral(elem.description))
            if (elem.technology != null) mb.namedGraph(gSemantic).subject(iri).add(terms.technology, vf.createLiteral(elem.technology))
            for (tag in authoredTags(elem.tags)) {
                mb.namedGraph(gSemantic).subject(iri).add(vocab.schemaKeywords, vf.createLiteral(tag))
            }
            elem.url?.let {
                mb.namedGraph(gSemantic).subject(iri).add(terms.schemaUrl, vf.createLiteral(it, XSD.ANYURI))
            }
            emitDeploymentAttributes(mb, gSemantic, terms, iri, elem)
            emitPerspectives(mb, gSemantic, terms, iri, elem.perspectives)
            emitSections(mb, gSemantic, terms, mint, iri, idOf(elem.id), elem.sections)
            emitProperties(mb, gSemantic, terms, iri, elem.properties, opts)

            // Containment: parent → child
            if (elem.parentId != null) {
                val parentIri = mint.elementIri(idOf(elem.parentId))
                val containmentPred = when (elem.type) {
                    C4ElementType.CONTAINER -> terms.hasContainer
                    C4ElementType.COMPONENT -> terms.hasComponent
                    // A deployment node nested in another, or an infrastructure node inside one. The
                    // published extension declares no parent/child predicate, and `c4:hasContainer`
                    // — which every non-C4 child used to fall through to — says the child is a
                    // `c4:Container`, which a deployment node is not. `arch:hasPart` is the generic
                    // core composition property, transitive, over `arch:ModelConcept`.
                    C4ElementType.DEPLOYMENT_NODE, C4ElementType.INFRASTRUCTURE_NODE -> vocab.hasPart
                    else -> terms.hasContainer
                }
                mb.namedGraph(gSemantic).subject(parentIri).add(containmentPred, iri)
            }

            emitFolderMember(mb, gModel, vocab, folders.elements, iri)
        }

        // ── Relationships ──
        for (rel in model.relationships) {
            val iri = mint.relationshipIri(rel.id)
            val srcIri = elementIriById[rel.sourceId] ?: mint.elementIri(idOf(rel.sourceId))
            val tgtIri = elementIriById[rel.targetId] ?: mint.elementIri(idOf(rel.targetId))

            val mappingKey = when (rel.type) {
                C4RelationshipType.USING -> "using"
                C4RelationshipType.DEPLOYMENT -> "deployment"
            }
            val mappedRelType = opts.typeMapping.relationshipClassIriOrNull(mappingKey)?.let { vf.createIRI(it) }
            // An end that is no C4 element (a custom element, which has no C4 class, or one the type
            // mapping gave a class of another language) puts the relationship between two languages.
            // C4's Using relates C4's elements and the Structurizr extension's nodes, and its shapes list
            // them, so such a relationship is the core's Association instead (meta's DD-40): it claims no
            // more than that the two have to do with each other. Not Depends On, because Using means "uses
            // or interacts with", which does not say which end needs the other (DD-44). An end this
            // workspace does not declare is not judged. A mapping that names the relationship's class
            // still decides.
            val outsideC4 = { id: String ->
                elementClassById.containsKey(id) && !isC4Class(elementClassById[id], opts)
            }
            val acrossLanguages = rel.type == C4RelationshipType.USING && mappedRelType == null &&
                (outsideC4(rel.sourceId) || outsideC4(rel.targetId))
            if (acrossLanguages) betweenLanguages += rel.id
            val relTypeIri = mappedRelType
                ?: when {
                    acrossLanguages -> vocab.association
                    rel.type == C4RelationshipType.USING -> terms.using
                    else -> terms.deployment
                }

            mb.namedGraph(gSemantic).subject(iri)
                .add(RDF.TYPE, vocab.qualifiedRelationship)
                .add(RDF.TYPE, vocab.modelConcept)
                .add(vocab.inModel, mint.modelIri())
                .add(RDF.TYPE, relTypeIri)
                .add(vocab.source, srcIri)
                .add(vocab.target, tgtIri)

            // The workspace's number for the relationship: a notation, as an element's is (ADR 0012).
            if (opts.emitIdentifiers) mb.namedGraph(gSemantic).subject(iri).add(SKOS.NOTATION, vf.createLiteral(rel.id))
            if (rel.description != null && opts.emitSkosLabels) mb.namedGraph(gSemantic).subject(iri).add(SKOS.PREF_LABEL, labelLiteral(rel.description, opts.labelLanguage))
            if (rel.technology != null) mb.namedGraph(gSemantic).subject(iri).add(terms.technology, vf.createLiteral(rel.technology))
            for (tag in authoredTags(rel.tags)) {
                mb.namedGraph(gSemantic).subject(iri).add(vocab.schemaKeywords, vf.createLiteral(tag))
            }
            rel.url?.let {
                mb.namedGraph(gSemantic).subject(iri).add(terms.schemaUrl, vf.createLiteral(it, XSD.ANYURI))
            }
            emitPerspectives(mb, gSemantic, terms, iri, rel.perspectives)
            emitProperties(mb, gSemantic, terms, iri, rel.properties, opts)

            // The qualified predicate: `{source} c4:qualifiedUsing {relationship}`. Both forms are
            // published with `arch:unqualifiedForm`, and the class already decided which edge this is,
            // so the pair is read off the same `when` the direct triple uses rather than configured.
            //
            // Ungated. The resource carries the technology, the description, the tags and the
            // perspectives, and until now nothing pointed at it from either endpoint — so everything on
            // it was reachable only by scanning `arch:source` across the graph. A mapping override is
            // honoured where `qualifiedPredicates:` names one, which is the route a house ontology takes.
            // A mapping for Using's qualified predicate is not one for the Association written in its place.
            val mappedQualPred = if (acrossLanguages) null
                else opts.typeMapping.qualifiedPredicateIri(mappingKey)?.let { vf.createIRI(it) }
            val qualPred = mappedQualPred ?: when {
                acrossLanguages -> vocab.qualifiedAssociation
                rel.type == C4RelationshipType.USING -> terms.qualifiedUsing
                else -> terms.qualifiedDeployment
            }
            mb.namedGraph(gSemantic).subject(srcIri).add(qualPred, iri)

            // Direct triple, in the unqualified form the relationship's own class declares:
            // `c4:uses` for a C4 relationship, `structurizr:deployedOn` for a deployment,
            // `arch:associatedWith` for one between two languages. One predicate for the first two would
            // have said a container *uses* the node it runs on.
            if (opts.emitDirectRelTriples) {
                val directPred = when {
                    acrossLanguages -> vocab.associatedWith
                    rel.type == C4RelationshipType.USING -> terms.uses
                    else -> terms.deployedOn
                }
                mb.namedGraph(gSemantic).subject(srcIri).add(directPred, tgtIri)
                // RDF 1.2 bridge from the resource back to the triple it qualifies, as ArchiMate and
                // LeanIX emit it. Without it the shortcut triple and the resource are two unrelated
                // statements, and nothing at instance level says which predicate the resource stands
                // for — the schema-level answer, `arch:unqualifiedForm`, is on the class and by design
                // never written onto instance data.
                mb.namedGraph(gSemantic).subject(iri)
                    .add(vocab.rdfReifies, vf.createTripleTerm(srcIri, directPred, tgtIri))
            }

            emitFolderMember(mb, gModel, vocab, folders.relationships, iri)
        }

        // ── Views ──
        if (opts.includeViews) {
            for (view in model.views) {
                val viewIri = mint.viewIri(view.id)
                mb.namedGraph(gSemantic).subject(viewIri)
                    // `arch:View` alongside `arch:Diagram`, matching every other converter. Only
                    // `arch:Diagram` was emitted here, so a query written against `arch:View` — which
                    // is what the viewpoint shapes target — missed every C4 view.
                    .add(RDF.TYPE, vocab.view)
                    .add(RDF.TYPE, vocab.diagram)
                    .add(vocab.inModel, mint.modelIri())
                    .add(vocab.dctIsPartOf, mint.modelIri())

                // Which C4 level this view sits at, from the workspace's own view type.
                viewpointIri(view.type, opts.nsC4Viewpoints)?.let { viewpoint ->
                    mb.namedGraph(gSemantic).subject(viewIri)
                        .add(vocab.viewConformsToViewpoint, vf.createIRI(viewpoint))
                }

                if (view.title != null && opts.emitSkosLabels) {
                    mb.namedGraph(gSemantic).subject(viewIri).add(SKOS.PREF_LABEL, labelLiteral(view.title, opts.labelLanguage))
                }
                // The view's key, which its author writes or the workspace derives: its identifier (ADR 0012).
                if (opts.emitIdentifiers) mb.namedGraph(gSemantic).subject(viewIri).add(DCTERMS.IDENTIFIER, vf.createLiteral(view.id))
                emitProperties(mb, gSemantic, terms, viewIri, view.properties, opts)
                emitFolderMember(mb, gModel, vocab, folders.views, viewIri)

                // View nodes (no geometry — Structurizr auto-layouts)
                //
                // `arch:inView` goes beside the node, into the *semantic* graph rather than `views`.
                // Structurizr is the case that makes the pair worth having: it names view membership
                // but authors no coordinates, so `--views-profile no-views` drops the whole node layer
                // and takes "what is on this diagram" with it unless the semantic statement exists
                // independently. See DD-30.
                // A node is named in its view after the element it shows, and a link after its
                // relationship (DD-41), so a view may draw each once.
                requireDrawnOnce(view.id, "element", view.elementIds, shapes) { mint.nodeIri(viewIri, it) }
                requireDrawnOnce(view.id, "relationship", view.relationshipIds, shapes) { mint.linkIri(viewIri, it) }
                for (elemId in view.elementIds) {
                    val elemIri = elementIriById[elemId] ?: continue
                    val nodeIri = mint.nodeIri(viewIri, elemId)
                    mb.namedGraph(gViews).subject(nodeIri)
                        .add(RDF.TYPE, vocab.archNode)
                        .add(vocab.archVisView, viewIri)
                        .add(vocab.archElement, elemIri)
                    mb.namedGraph(gSemantic).subject(elemIri).add(vocab.inView, viewIri)
                }

                // View links
                for (relId in view.relationshipIds) {
                    val rel = model.relationships.find { it.id == relId } ?: continue
                    val linkIri = mint.linkIri(viewIri, relId)
                    val srcNodeIri = mint.nodeIri(viewIri, rel.sourceId)
                    val tgtNodeIri = mint.nodeIri(viewIri, rel.targetId)
                    val relIri = mint.relationshipIri(relId)
                    mb.namedGraph(gViews).subject(linkIri)
                        .add(RDF.TYPE, vocab.link)
                        .add(vocab.archVisView, viewIri)
                        .add(vocab.archRelationship, relIri)
                        .add(vocab.archVisSource, srcNodeIri)
                        .add(vocab.archVisTarget, tgtNodeIri)
                    // Directly on the relationship resource, which already carries arch:source and
                    // arch:target — the domain is arch:ModelConcept, so no reification is involved.
                    mb.namedGraph(gSemantic).subject(relIri).add(vocab.inView, viewIri)
                }
            }
        }

        // ── Decisions ──
        // Every ADR in the workspace, whether it hung off the workspace or off an element. Emitted
        // after the elements so `ad:relatedConcept` can point at an element IRI already minted.
        emitDecisions(
            mb, gSemantic, gModel, terms, mint, vocab, folders,
            model.decisions + model.elements.flatMap { it.decisions },
            elementIriById, opts,
        )

        // ── Provenance ──
        emitProvenance(
            mb, gProv, opts.baseIri, mint.modelIri(), vocab, opts.inputFile,
            runProvenance = opts.runProvenance,
            liftedGraphs = listOf(gSemantic, gViews),
            curatedGraphs = listOf(gModel),
        )
        emitDecisionDerivation(
            mb, gProv, mint, model.decisions + model.elements.flatMap { it.decisions },
            opts.inputFile, opts,
        )

        reportUnmappedCustomTypes(opts)
        reportUnmappedDecisionStates(opts)
        reportBetweenLanguages(opts)
        reportUnmintedKeys(opts)

        return mb.build()
    }

    /**
     * Resolves a workspace id to the local name its IRI is minted from.
     *
     * The identity of an element is the one thing a property map can change, so it is settled here for
     * the whole model before anything is minted. Doing it per element would leave a relationship's
     * `arch:source` minted from the numeric id while the element itself used its DSL identifier — two
     * IRIs for one thing, and no triple joining them.
     *
     * Returns identity when `--iri-from-dsl-identifier` is off, and for any element whose workspace
     * supplied no `structurizr.dsl.identifier`. A mixed model is the honest outcome: an element that
     * was never named in a DSL has no stable name to use.
     */
    private fun elementIds(model: StructurizrModel, opts: ConversionOptions): (String) -> String {
        if (!opts.iriFromDslIdentifier) return { it }
        val byId = model.elements.mapNotNull { elem ->
            elem.properties[StructurizrVocabulary.DSL_IDENTIFIER]
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { elem.id to it }
        }.toMap()
        return { id -> byId[id] ?: id }
    }

    /**
     * The notation class for an element, or null when there is none to give it.
     *
     * Null happens for exactly one kind: a custom element nothing maps. Every other kind has a
     * published class — C4's four, and the extension's two — so for them this is total, and a
     * `--type-mapping` entry keyed on the lowercased type name still overrides.
     *
     * A custom element resolves in three steps, none of which is a guess:
     *
     * 1. `--type-mapping` under `elements:`, keyed on the element's own `metadata` token. This is the
     *    key space a user actually has — `Infrastructure`, `SaaS` — and it is where LeanIX keys a
     *    renamed fact sheet type too.
     * 2. `--type-mapping` under `elements:` keyed `custom`, for a workspace that wants one class for
     *    all of them regardless of token. Falls out of the lowercased enum name the other kinds use.
     * 3. Nothing. The element keeps `arch:Element` and `arch:ModelConcept`, its token stays on
     *    `dct:type`, and the run reports the token once with the option that would map it.
     *
     * Step 3 is not a fallback class, deliberately. `c4:CustomElement` and `structurizr:CustomElement`
     * are both undeclared: those namespaces are published documents this converter reads and does not
     * own, so a term invented in one would look like part of the vocabulary while nothing declares its
     * meaning and no shape could constrain it — the objection ADR 0006 and ADR 0007 both turn on. And
     * there is no published root to fall back to the way LeanIX falls back to `lmm:FactSheet`: `c4:`
     * declares no `c4:Element`, and `c4sh:C4ElementLabelShape` enumerates the four C4 classes rather
     * than targeting `arch:Element`, with a comment saying why.
     *
     * The consequence is worth stating plainly: an unmapped custom element is covered by **no** label
     * shape, so nothing checks that it has a name. That is the honest residue of a construct the
     * vocabulary does not reach, and it is why the omission is reported rather than papered over.
     * Filed upstream as issue 8 in `todo/UPSTREAM-ISSUES-meta.md`.
     */
    private fun elementClass(
        elem: C4Element,
        terms: StructurizrVocabulary,
        opts: ConversionOptions,
    ): IRI? {
        if (elem.type == C4ElementType.CUSTOM) {
            elem.metadata?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
                opts.typeMapping.elementClassIriOrNull(token)?.let { return vf.createIRI(it) }
            }
            opts.typeMapping.elementClassIriOrNull(CUSTOM_MAPPING_KEY)?.let { return vf.createIRI(it) }
            unmappedCustomTypes.add(elem.metadata?.trim()?.takeIf { it.isNotEmpty() } ?: UNTYPED_CUSTOM)
            return null
        }

        opts.typeMapping.elementClassIriOrNull(elem.type.name.lowercase())?.let { return vf.createIRI(it) }

        return when (elem.type) {
            C4ElementType.PERSON -> terms.person
            C4ElementType.SOFTWARE_SYSTEM -> terms.softwareSystem
            C4ElementType.CONTAINER -> terms.container
            C4ElementType.COMPONENT -> terms.component
            // Both were `c4:SoftwareSystem` and `c4:Container` under a `// fallback` comment,
            // which is what an untyped element looks like once a converter has run out of
            // vocabulary. The published extension has had these two classes all along.
            C4ElementType.DEPLOYMENT_NODE -> terms.deploymentNode
            C4ElementType.INFRASTRUCTURE_NODE -> terms.infrastructureNode
            // Handled above; a custom element never reaches here.
            C4ElementType.CUSTOM -> null
        }
    }

    /** Whether a class is C4's or the Structurizr extension's: one whose elements C4's Using relates. */
    private fun isC4Class(classIri: IRI?, opts: ConversionOptions): Boolean =
        classIri != null && (classIri.namespace == C4_NS || classIri.namespace == opts.nsStructurizr)

    /**
     * Says once per run which relationships were written as the core's Association rather than C4's Using,
     * an end being no C4 element, and how to keep Using for them.
     */
    private fun reportBetweenLanguages(opts: ConversionOptions) {
        if (betweenLanguages.isEmpty()) return
        report(
            "${opts.inputFile.name}: ${betweenLanguages.size} relationship(s) have an end that is no C4 element: " +
                "${betweenLanguages.joinToString(", ")}. C4's Using relates C4's elements and the Structurizr " +
                "extension's nodes, and its shapes say so, so these were written as the core's arch:Association. " +
                "Such an end is a custom element with no C4 class, or an element --type-mapping maps to a class " +
                "outside C4. Give such an element a C4 class under 'elements:' to keep c4:Using; a class named " +
                "under 'relationships:' for 'using' decides for every relationship instead."
        )
    }

    /**
     * Says once per run which custom element kinds reached the graph without a class.
     *
     * Grouped by token rather than by element, because a workspace that models ten S3 buckets as custom
     * elements has one thing to fix and would otherwise be told about it ten times — the same reason
     * [reportUnmintedKeys] buckets property keys.
     */
    private fun reportUnmappedCustomTypes(opts: ConversionOptions) {
        if (unmappedCustomTypes.isEmpty()) return
        val named = unmappedCustomTypes.filter { it != UNTYPED_CUSTOM }.sorted()
        val anonymous = UNTYPED_CUSTOM in unmappedCustomTypes

        val subject = when {
            named.isEmpty() -> "custom element(s) with no 'metadata' token"
            else -> "custom element kind(s) ${named.joinToString(", ") { "'$it'" }}" +
                if (anonymous) ", plus some with no 'metadata' token" else ""
        }
        report(
            "${opts.inputFile.name}: $subject reached the graph as arch:Element with no C4 class. A " +
                "custom element sits outside the C4 model by definition, so no published class covers " +
                "it and none is invented" +
                (if (named.isEmpty()) "" else " — the token is kept on dct:type") +
                ". Nothing validates its name as a result. Map it with --type-mapping under " +
                "'elements:' keyed " +
                (if (named.isEmpty()) "'$CUSTOM_MAPPING_KEY'" else
                    "${named.joinToString(", ") { "'$it'" }}, or '$CUSTOM_MAPPING_KEY' for all of them") +
                "."
        )
    }

    /**
     * `structurizr:environment` and `structurizr:instances` on a deployment node.
     *
     * Both are published datatype properties of the extension, and both were unread. `instances` is
     * typed `xsd:integer` upstream, so a value that is not an integer is left out rather than emitted
     * as a literal the shapes would reject — a workspace can write `"instances": "auto"`, which is
     * true of the deployment and not expressible under that range.
     */
    private fun emitDeploymentAttributes(
        mb: ModelBuilder,
        graph: IRI,
        terms: StructurizrVocabulary,
        subject: IRI,
        elem: C4Element,
    ) {
        if (elem.type != C4ElementType.DEPLOYMENT_NODE && elem.type != C4ElementType.INFRASTRUCTURE_NODE) return

        elem.environment?.takeIf { it.isNotBlank() }?.let {
            mb.namedGraph(graph).subject(subject).add(terms.environment, vf.createLiteral(it))
        }
        elem.instances?.trim()?.toIntOrNull()?.let {
            mb.namedGraph(graph).subject(subject)
                .add(terms.instances, vf.createLiteral(it.toString(), XSD.INTEGER))
        }
    }

    /**
     * A `perspectives` block as `schema:PropertyValue` nodes.
     *
     * A perspective is a name, a description and a value that an author attached to an element to
     * answer one question about it — "Security: handles cardholder data / High". Structurally that is a
     * property-value pair, and schema.org's `additionalProperty` is defined as exactly "an additional
     * characteristic of the entity", with `schema:name`, `schema:value` and `schema:description` all
     * available on the node. So all three parts survive with no term invented.
     *
     * Not `arch:Perspective`. Core does publish that class, but it means a *stakeholder* perspective —
     * strategic, operations, physical — and its two properties have domain `arch:Stakeholder` and
     * `arch:Viewpoint`. Nothing relates an `arch:Element` to one, and nothing carries a value for one,
     * so typing a Structurizr perspective as `arch:Perspective` would claim membership of a class whose
     * published examples are a different kind of thing, and still leave the value homeless.
     *
     * [StructurizrVocabulary.PERSPECTIVE_PROPERTY_ID] on `schema:propertyID` is what separates these
     * from the property pairs that share the predicate. Without it a consumer asking "what perspectives
     * does this element carry" would have to guess from the presence of a description.
     */
    private fun emitPerspectives(
        mb: ModelBuilder,
        graph: IRI,
        terms: StructurizrVocabulary,
        subject: IRI,
        perspectives: List<Perspective>,
    ) {
        for (perspective in perspectives) {
            // Named after the element and what the perspective says (PartIri), as a pair is.
            val node = PartIri.propertyValue(
                subject,
                StructurizrVocabulary.PERSPECTIVE_PROPERTY_ID,
                perspective.name,
                perspective.value,
                perspective.description,
            )
            mb.namedGraph(graph).subject(subject).add(terms.schemaAdditionalProperty, node)
            mb.namedGraph(graph).subject(node)
                .add(RDF.TYPE, terms.schemaPropertyValue)
                .add(
                    terms.schemaPropertyId,
                    vf.createLiteral(StructurizrVocabulary.PERSPECTIVE_PROPERTY_ID),
                )
                .add(terms.schemaName, vf.createLiteral(perspective.name))
            perspective.value?.let {
                mb.namedGraph(graph).subject(node).add(terms.schemaValue, vf.createLiteral(it))
            }
            perspective.description?.let {
                mb.namedGraph(graph).subject(node).add(terms.schemaDescription, vf.createLiteral(it))
            }
        }
    }

    /**
     * A `documentation.sections[]` block as `schema:CreativeWork` resources about [subject].
     *
     * `!docs` is how a Structurizr author writes the prose that explains a model — the context, the
     * constraints, the reasoning a diagram cannot carry. None of it reached the graph, so a converted
     * workspace kept the boxes and lost the argument.
     *
     * Each section becomes its own addressable resource rather than a literal on the element, for three
     * reasons that all point the same way: there can be several, they are ordered, and each carries its
     * own media type. `schema:subjectOf` is schema.org's "a CreativeWork about this Thing", which is
     * what the relationship is, and its inverse `schema:about` makes the traversal work either way.
     *
     * @param ownerId the IRI segment the sections are minted under — an element's id, or
     *   [WORKSPACE_DOC_OWNER] for the workspace's own documentation.
     */
    private fun emitSections(
        mb: ModelBuilder,
        graph: IRI,
        terms: StructurizrVocabulary,
        mint: IriMinting,
        subject: IRI,
        ownerId: String,
        sections: List<DocSection>,
    ) {
        if (sections.isEmpty()) return

        // Ordered by the author's own `order` where they gave one, so the minted ordinals follow the
        // reading order rather than the order the exporter happened to serialise.
        sections.sortedWith(compareBy({ it.order ?: Int.MAX_VALUE }, { it.filename ?: "" }))
            .forEachIndexed { index, section ->
                // Named by its file, so that a section added before it does not rename it (DD-41); a
                // section with no file keeps its position.
                val docIri = mint.documentationIri(ownerId, section.filename?.takeIf { it.isNotBlank() }, index + 1)
                mb.namedGraph(graph).subject(subject).add(terms.schemaSubjectOf, docIri)
                mb.namedGraph(graph).subject(docIri)
                    .add(RDF.TYPE, terms.schemaCreativeWork)
                    .add(terms.schemaText, vf.createLiteral(section.content))
                    // The author's own order where there is one, the reading position otherwise. A
                    // section set with no order is still a sequence; leaving it unstated would make the
                    // graph unable to reproduce the document.
                    .add(
                        terms.schemaPosition,
                        vf.createLiteral((section.order ?: (index + 1)).toString(), XSD.INTEGER),
                    )
                StructurizrVocabulary.mediaType(section.format)?.let {
                    mb.namedGraph(graph).subject(docIri)
                        .add(terms.schemaEncodingFormat, vf.createLiteral(it))
                }
                section.filename?.let {
                    mb.namedGraph(graph).subject(docIri).add(terms.schemaName, vf.createLiteral(it))
                }
            }
    }

    /**
     * A workspace's `documentation.decisions[]` as `ad:Decision` records.
     *
     * The one construct here that needed no design work, because the project already publishes a
     * vocabulary for it. `arch-decision` declares `ad:Decision` as an `arch:Element`, `ad:decisionState`
     * over exactly the five states Structurizr writes, `ad:relatedConcept` back to the
     * `arch:ModelConcept` the decision is about, and `ad:supersededBy` / `ad:replaces` under the
     * general `ad:relatedDecision`. Every triple below is a published term.
     *
     * A decision goes in the Elements folder because `ad:Decision rdfs:subClassOf arch:Element`, and
     * "every `arch:Element` in this model is listed in its Elements folder" is an invariant worth
     * keeping over the tidiness of a separate folder that core does not offer.
     *
     * An unrecognised `status` is reported and left off rather than minted: `adsh:` constrains
     * `ad:decisionState` with `sh:in` over the five individuals, so an invented state would turn
     * correct input into a validation failure. The token is kept on `dct:type` so nothing is lost.
     */
    private fun emitDecisions(
        mb: ModelBuilder,
        graph: IRI,
        /** Where folder placement goes: a curation decision, so the curated graph rather than [graph]. */
        modelGraph: IRI,
        terms: StructurizrVocabulary,
        mint: IriMinting,
        vocab: LinkedArchiVocab,
        folders: StandardFolders,
        decisions: List<Decision>,
        elementIriById: Map<String, IRI>,
        opts: ConversionOptions,
    ) {
        if (decisions.isEmpty()) return

        for (decision in decisions) {
            val iri = mint.decisionIri(decision.id)

            // `ad:Decision` is `rdfs:subClassOf arch:Element` upstream, and the core types are stated
            // here as well rather than left to a reasoner — every other subject this converter emits
            // carries them explicitly, and a consumer querying `arch:Element` without inference should
            // find decisions too.
            mb.namedGraph(graph).subject(iri)
                .add(RDF.TYPE, terms.decision)
                .add(RDF.TYPE, vocab.element)
                .add(RDF.TYPE, vocab.modelConcept)
                .add(vocab.inModel, mint.modelIri())

            if (opts.emitSkosLabels) {
                // An ADR's title is its name. Falling back to the id keeps the record findable when a
                // workspace wrote none, and an ADR always has an id.
                val label = decision.title?.takeIf { it.isNotBlank() } ?: decision.id
                mb.namedGraph(graph).subject(iri)
                    .add(SKOS.PREF_LABEL, labelLiteral(label, opts.labelLanguage))
            }
            if (opts.emitIdentifiers) {
                mb.namedGraph(graph).subject(iri).add(DCTERMS.IDENTIFIER, vf.createLiteral(decision.id))
            }

            // The ADR body as the rationale document it is, not as a string on the decision.
            //
            // `adsh:AcceptedDecisionRationaleShape` requires an accepted decision to record why the
            // choice was made, through `ad:justification` (prose) or `ad:justificationDocument` (a
            // reference). A Structurizr ADR *is* the documented rationale — the Context and
            // Consequences an author wrote under the title — and `ad:justificationDocument` ranges over
            // `schema:CreativeWork`, which is already how this converter represents authored prose. So
            // the body becomes a document beside the decision, where its media type also has a home;
            // `ad:justification`'s range is a bare `xsd:string` with nowhere to say it is Markdown.
            decision.content?.let { content ->
                val rationale = mint.decisionRationaleIri(decision.id)
                mb.namedGraph(graph).subject(iri).add(terms.justificationDocument, rationale)
                mb.namedGraph(graph).subject(rationale)
                    .add(RDF.TYPE, terms.schemaCreativeWork)
                    .add(terms.schemaText, vf.createLiteral(content))
                StructurizrVocabulary.mediaType(decision.format)?.let {
                    mb.namedGraph(graph).subject(rationale)
                        .add(terms.schemaEncodingFormat, vf.createLiteral(it))
                }
            }
            // Typed only when it parses as a date-time. A value that does not is kept as a plain
            // literal rather than labelled with a datatype it does not satisfy — the same call the
            // provenance emitter makes, and for the same reason: a wrong datatype is worse than none.
            decision.date?.let {
                mb.namedGraph(graph).subject(iri).add(terms.dctDate, dateLiteral(it))
            }

            decision.status?.let { token ->
                val state = terms.decisionStateIri(token)
                if (state != null) {
                    mb.namedGraph(graph).subject(iri).add(terms.decisionStatePredicate, state)
                } else {
                    unmappedDecisionStates.add(token)
                }
                // Kept either way. When the state resolved this is the author's own spelling of it;
                // when it did not, it is the only record of what they wrote.
                mb.namedGraph(graph).subject(iri).add(terms.dctType, vf.createLiteral(token))
            }

            // What the decision is about. The published range is `arch:ModelConcept`, so this only
            // ever points at an element that exists — a workspace-level ADR has nothing to name and
            // correctly carries none.
            decision.aboutElementId?.let { elementId ->
                elementIriById[elementId]?.let { target ->
                    mb.namedGraph(graph).subject(iri).add(terms.relatedConcept, target)
                }
            }

            for (link in decision.links) {
                val target = mint.decisionIri(link.id)
                mb.namedGraph(graph).subject(iri).add(decisionLinkPredicate(link, terms), target)
            }

            emitFolderMember(mb, modelGraph, vocab, folders.elements, iri)
        }
    }

    /**
     * `prov:wasDerivedFrom` from each lifted ADR to the source it was lifted out of.
     *
     * A decision record is an artifact in its own right, not a description of the workspace, so where
     * it came from is a fact about it and not only about the model. Without this, a consumer holding a
     * merged graph can see an `ad:Decision` and has no way to tell a record lifted out of a `!adrs`
     * block from one authored directly in the vocabulary — which is the difference between "the options
     * are prose in a Markdown body somewhere" and "no options were recorded".
     *
     * **Into the provenance graph, not the semantic one.** That is where a lift marker belongs (DD-15),
     * and `arch-decision-shapes` 0.2.0 relies on the separation: its changelog says the marker is
     * deliberately kept out of `adsh:AcceptedDecisionSelectionShape`'s condition precisely *because* a
     * validator run over the semantic graph cannot see it, so conformance never depends on how a
     * consumer assembled the graph. Emitting it here would make it visible to that shape and undo the
     * reasoning.
     *
     * The target is the workspace file's `prov:Entity`, reused rather than re-minted so the derivation
     * points at the node `emitProvenance` already describes — with the commit sha and repo-relative
     * path when the run has git provenance.
     *
     * **The file is the finest granularity the export offers.** Structurizr's `Decision` carries an id,
     * a title, a date, a status, links and a body, and no filename — unlike a documentation `Section`,
     * which does. So the path of the individual `.md` the ADR came from is not in the workspace JSON
     * and cannot be recovered from it; pointing at the file that *was* recorded is the whole of what is
     * knowable, and inventing `adrs/0001-….md` from the id would be a guess about a directory layout
     * the converter never saw.
     */
    private fun emitDecisionDerivation(
        mb: ModelBuilder,
        provenanceGraph: IRI,
        mint: IriMinting,
        decisions: List<Decision>,
        sourceFile: java.io.File,
        opts: ConversionOptions,
    ) {
        if (decisions.isEmpty()) return

        // Only when the run describes its source. The `prov:Entity` this points at is minted by
        // `ConversionProvenance`, which runs only under `runProvenance` — so emitting the link
        // unconditionally would aim `prov:wasDerivedFrom` at a node nothing types or names. A dangling
        // reference is worse than an absent one, and provenance is opt-in everywhere else here.
        val provenance = opts.runProvenance ?: return

        // Located the same way the provenance emission locates it, from the same file and commit, so
        // both name one entity. A name alone would diverge as soon as a repository path is known,
        // because that is what the IRI is minted from.
        //
        // Routed through `emitDerivations` rather than adding the predicate here, so a lifted ADR carries
        // the same qualified form as any other derived concept — one `prov:Derivation` for this workspace
        // in this run, shared by every decision it holds.
        ConversionProvenance.emitDerivations(
            graph = provenanceGraph,
            baseIri = opts.baseIri,
            derived = decisions.distinctBy { it.id }.map { mint.decisionIri(it.id) },
            source = GitProvenance.locate(sourceFile, provenance.commit),
            run = provenance,
        ).forEach { st ->
            mb.namedGraph(provenanceGraph).subject(st.subject).add(st.predicate, st.`object`)
        }
    }

    /**
     * An ADR's `date` as a typed literal where it parses, plain otherwise.
     *
     * Structurizr writes an ISO-8601 instant, but the field is a free string in the workspace schema
     * and an author's export may hold a date alone or something else entirely. Typing whatever arrives
     * as `xsd:dateTime` would put a malformed literal in the graph, which every SHACL datatype
     * constraint then reports against correct input.
     */
    private fun dateLiteral(value: String): org.eclipse.rdf4j.model.Literal {
        val text = value.trim()
        return try {
            vf.createLiteral(java.time.OffsetDateTime.parse(text).toString(), XSD.DATETIME)
        } catch (_: java.time.format.DateTimeParseException) {
            try {
                vf.createLiteral(java.time.LocalDate.parse(text).toString(), XSD.DATE)
            } catch (_: java.time.format.DateTimeParseException) {
                vf.createLiteral(text)
            }
        }
    }

    /** Says once per run which ADR statuses matched no published `ad:DecisionState`. */
    private fun reportUnmappedDecisionStates(opts: ConversionOptions) {
        if (unmappedDecisionStates.isEmpty()) return
        report(
            "${opts.inputFile.name}: ${unmappedDecisionStates.size} decision status(es) match no " +
                "published ad:DecisionState and were kept on dct:type without one: " +
                "${unmappedDecisionStates.sorted().joinToString(", ") { "'$it'" }}. The published set is " +
                "${StructurizrVocabulary.DECISION_STATES.values.joinToString(", ")}, and " +
                "adsh: constrains ad:decisionState to exactly those, so no state was invented."
        )
    }

    /**
     * The predicate for one decision-to-decision link.
     *
     * Structurizr's ADR tooling writes the relationship as free text in the link's description —
     * "Supersedes", "Superseded by" — so the two specific predicates are reached by matching those
     * phrases, and everything else falls to `ad:relatedDecision`. Both specific properties are
     * declared `rdfs:subPropertyOf ad:relatedDecision`, so the general fact holds either way and the
     * match only ever adds precision.
     *
     * Worth being explicit that this is a text match on author-facing words: it is right for what
     * Structurizr generates and will not recognise a phrasing it does not use, in which case the link
     * still arrives as `ad:relatedDecision`. `ad:supersededBy`'s own scope note asks for the
     * replacement to be stated as its own assertion rather than left in the status line, which is what
     * makes the refinement worth attempting at all.
     */
    private fun decisionLinkPredicate(link: DecisionLink, terms: StructurizrVocabulary): IRI {
        val text = link.description?.trim()?.lowercase() ?: return terms.relatedDecision
        return when {
            text.startsWith("superseded by") || text.startsWith("superceded by") -> terms.supersededBy
            text.startsWith("supersedes") || text.startsWith("supercedes") -> terms.replaces
            else -> terms.relatedDecision
        }
    }

    /**
     * Writes a workspace `properties` map, one key at a time, by the table in [StructurizrVocabulary].
     *
     * Nothing here ran before: `properties` was not read by the parser and not mentioned by the
     * emitter, so an author's owning architect, LeanIX link and service-catalogue URL were dropped
     * with no warning and no count. The dispatch is the ArchiMate converter's, so an organisation
     * converting both notations gets one set of conventions rather than two.
     *
     * Order is deliberate: the reserved keys first, because they identify or classify the subject
     * rather than describe it, then the routes that produce a real predicate, then the reified
     * fallback that keeps the value when nothing else can.
     */
    private fun emitProperties(
        mb: ModelBuilder,
        graph: IRI,
        terms: StructurizrVocabulary,
        subject: IRI,
        properties: Map<String, String>,
        opts: ConversionOptions,
    ) {
        if (properties.isEmpty()) return

        // Which key wants which predicate, worked out for the whole subject before anything is
        // written. Two spellings of one key — `:gitUrl` and `gitUrl` — both promote to the same
        // predicate, and emitting as we went gave it two values with nothing to tell them apart.
        // Resolving first is what makes the clash visible while both values can still be kept.
        val intended: Map<String, IRI> = properties
            .filterKeys { it !in StructurizrVocabulary.RESERVED_KEYS }
            .filterValues { it.isNotBlank() }
            .mapNotNull { (key, _) -> promotedPredicate(key, opts)?.let { key to it } }
            .toMap()
        val displaced: Set<String> = intended.entries
            .groupBy({ it.value }, { it.key })
            .filterValues { it.size > 1 }
            .values
            .flatMap { keys -> keys.sortedBy(::spellingRank).drop(1) }
            .toSet()

        for ((key, value) in properties) {
            if (value.isBlank()) continue

            when {
                // The name the author gave the element in the DSL. Published whether or not it is also
                // the IRI segment, so the join key is queryable without changing addresses.
                key == StructurizrVocabulary.DSL_IDENTIFIER ->
                    mb.namedGraph(graph).subject(subject).add(terms.dctIdentifier, vf.createLiteral(value))

                // Same thing, described elsewhere.
                key == StructurizrVocabulary.GLOBAL_ID -> {
                    val target = opts.nsGlobalId?.let { globalIri(it, value) }
                    if (target != null) {
                        mb.namedGraph(graph).subject(subject).add(OWL.SAMEAS, vf.createIRI(target))
                    } else {
                        // Without a base there is nothing to resolve a bare id against, and inventing
                        // one would mint an IRI that resolves nowhere. Kept as a pair so the value
                        // survives.
                        pair(mb, graph, terms, subject, key, value, PairReason.NO_GLOBAL_NAMESPACE)
                    }
                }

                key == StructurizrVocabulary.EXTRA_TYPE -> {
                    val typeIri = extraTypeIri(value, opts)
                    if (typeIri != null) {
                        mb.namedGraph(graph).subject(subject).add(RDF.TYPE, typeIri)
                    } else {
                        pair(mb, graph, terms, subject, key, value, PairReason.UNRESOLVED_TYPE)
                    }
                }

                // Everything else is a candidate for promotion: a CURIE whose prefix the type mapping
                // declares (`schema:award`), or a plain or colon-prefixed key against `--ns-vocab`.
                // `:architect` and `architect` both land in the vocabulary namespace — ArchiMate needs
                // the leading colon to tell a custom term from free text an author typed into a
                // dialogue, while a Structurizr key comes from DSL source, so both are accepted.
                else -> {
                    val predicate = intended[key]
                    when {
                        predicate == null ->
                            pair(mb, graph, terms, subject, key, value, unmintableReason(key, opts))
                        // Another spelling of this key already claimed the predicate. Emitting both
                        // would leave one predicate holding two values with nothing to say which the
                        // author meant, so this one keeps its key and travels as a pair instead.
                        key in displaced ->
                            pair(mb, graph, terms, subject, key, value, PairReason.SPELLED_TWICE)
                        else -> mb.namedGraph(graph).subject(subject)
                            .add(predicate, vf.createLiteral(value))
                    }
                }
            }
        }
    }

    /**
     * The predicate [key] would be promoted to, or null when no namespace can reach it.
     *
     * Split out so the clash check and the emission agree by construction. Working the predicate out
     * twice — once to detect a clash, once to write it — is exactly how the two would drift apart.
     */
    private fun promotedPredicate(key: String, opts: ConversionOptions): IRI? =
        if (key.contains(':') && !key.startsWith(':')) {
            val (prefix, local) = key.split(":", limit = 2)
            opts.typeMapping.namespaces[prefix]
                ?.takeIf { StructurizrVocabulary.isMintableKey(local) }
                ?.let { vf.createIRI(it, local) }
        } else {
            val local = key.removePrefix(":")
            opts.nsVocab
                ?.takeIf { StructurizrVocabulary.isMintableKey(local) }
                ?.let { vf.createIRI(it, local) }
        }

    /** Why [key] could not be promoted, bucketed by the remedy that applies. */
    private fun unmintableReason(key: String, opts: ConversionOptions): PairReason =
        if (key.contains(':') && !key.startsWith(':')) {
            if (opts.typeMapping.namespaces[key.substringBefore(':')] == null) {
                PairReason.UNDECLARED_PREFIX
            } else {
                PairReason.NOT_A_LOCAL_NAME
            }
        } else {
            if (opts.nsVocab == null) PairReason.NO_VOCAB_NAMESPACE else PairReason.NOT_A_LOCAL_NAME
        }

    /**
     * Which spelling of a contested predicate keeps it.
     *
     * The colon form wins, because it is the one that says "this is a vocabulary term" out loud — and
     * because it is the only spelling ArchiMate promotes, so a property written both ways reaches the
     * same predicate from either converter. Beyond that the order is alphabetical, so which value is
     * promoted never depends on map iteration order.
     */
    private fun spellingRank(key: String): String =
        (if (key.startsWith(":")) "0" else "1") + key

    /**
     * The generic form: a `schema:PropertyValue` carrying the key and the value, named after its
     * subject and what it says — `{subject}/property/{digest}` (PartIri).
     *
     * The floor under every other route, so no property is ever dropped — which is what separates this
     * from the LeanIX converter's workspace fields. There the values arrive from a tenant schema with
     * no key to reify and are genuinely lost without `--ns-vocab`; here the key is in the file, so it
     * can always be published as a literal beside its value.
     *
     * Not queryable as a predicate, which is the cost, and why the run reports which keys ended up
     * here and which option would promote them.
     */
    private fun pair(
        mb: ModelBuilder,
        graph: IRI,
        terms: StructurizrVocabulary,
        subject: IRI,
        key: String,
        value: String,
        reason: PairReason,
    ) {
        pairedKeys.getOrPut(reason) { linkedSetOf() }.add(key)
        val node = PartIri.propertyValue(subject, null, key, value)
        mb.namedGraph(graph).subject(subject).add(terms.schemaAdditionalProperty, node)
        mb.namedGraph(graph).subject(node)
            .add(RDF.TYPE, terms.schemaPropertyValue)
            .add(terms.schemaName, vf.createLiteral(key))
            .add(terms.schemaValue, vf.createLiteral(value))
    }

    /** An absolute `@id` value stands alone; a bare one resolves against `--ns-global-id`. */
    private fun globalIri(nsGlobalId: String, value: String): String =
        if (value.startsWith("http://") || value.startsWith("https://")) value else nsGlobalId + value

    /**
     * An `@type` value as a class IRI: absolute, a CURIE the type mapping declares, or a bare local
     * name against `--ns-vocab`. Null when none of the three resolves, which sends it to the pair form
     * rather than typing the subject with an IRI that resolves nowhere.
     */
    private fun extraTypeIri(value: String, opts: ConversionOptions): IRI? = when {
        value.startsWith("http://") || value.startsWith("https://") -> vf.createIRI(value)
        value.contains(':') -> {
            val (prefix, local) = value.split(":", limit = 2)
            val ns = opts.typeMapping.namespaces[prefix] ?: opts.nsVocab
            if (ns != null && StructurizrVocabulary.isMintableKey(local)) vf.createIRI(ns, local) else null
        }
        else -> opts.nsVocab
            ?.takeIf { StructurizrVocabulary.isMintableKey(value) }
            ?.let { vf.createIRI(it, value) }
    }

    /**
     * Says once per run which property keys are in the graph but not queryable as predicates.
     *
     * Once per run rather than per element, because a key an organisation uses appears on every
     * element that has an owner — a per-subject warning would bury the one line that matters under
     * hundreds of copies of itself. The message names the option that fixes it, and separates the two
     * reasons a key lands here: no namespace to mint into, or a key that cannot be a local name.
     */
    private fun reportUnmintedKeys(opts: ConversionOptions) {
        val file = opts.inputFile.name
        for ((reason, keys) in pairedKeys) {
            if (keys.isEmpty()) continue
            val listed = keys.sorted().joinToString(", ")
            report(
                when (reason) {
                    PairReason.NO_VOCAB_NAMESPACE ->
                        "$file: ${keys.size} property key(s) reached the graph as " +
                            "schema:additionalProperty pairs rather than predicates you can query: " +
                            "$listed. Pass --ns-vocab <your namespace> to promote them."

                    PairReason.NOT_A_LOCAL_NAME ->
                        "$file: ${keys.size} property key(s) cannot be a local name in an IRI — a " +
                            "space, a dot or a slash — so no namespace can reach them and they are " +
                            "emitted as schema:additionalProperty pairs: $listed. Rename the key in " +
                            "the workspace to promote it."

                    PairReason.UNDECLARED_PREFIX ->
                        "$file: ${keys.size} property key(s) are written as prefixed names whose " +
                            "prefix nothing declares, so they are emitted as " +
                            "schema:additionalProperty pairs rather than guessed at: $listed. " +
                            "Declare the prefix under 'namespaces:' in --type-mapping."

                    PairReason.NO_GLOBAL_NAMESPACE ->
                        "$file: a property keyed '@id' names this element in the cross-model graph, " +
                            "but there is no base to resolve it against, so no owl:sameAs was " +
                            "emitted. Pass --ns-global-id <base IRI>."

                    PairReason.UNRESOLVED_TYPE ->
                        "$file: a property keyed '@type' resolves to no class IRI, so no extra " +
                            "rdf:type was emitted. Write an absolute IRI, a prefixed name whose " +
                            "prefix --type-mapping declares, or a bare local name with --ns-vocab set."

                    PairReason.SPELLED_TWICE ->
                        "$file: ${keys.size} property key(s) are a second spelling of a key already " +
                            "promoted on the same element, so they would have shared one predicate " +
                            "with it: $listed. The colon form wins; these keep their value as a " +
                            "schema:additionalProperty pair. Write each key one way — a predicate " +
                            "holding two values says nothing about which one the author meant."
                }
            )
        }
    }
}
