package archi.linked.converter.plantuml

import archi.linked.converter.core.BaseLinkedArchiEmitter
import archi.linked.converter.core.Conformance
import archi.linked.converter.core.DeclaredTitle
import archi.linked.converter.core.IriMinting
import archi.linked.converter.core.LinkedArchiVocab
import archi.linked.converter.core.ShapeRegistry
import archi.linked.converter.core.Succession
import archi.linked.converter.core.UriUtil
import archi.linked.converter.core.extension.ExtensionAssertionEmitter
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.util.ModelBuilder
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS

/**
 * Emits a Linked.Archi RDF dataset from a [PumlModel].
 *
 * Foundational types emitted:
 * - arch:Element on every element
 * - arch:QualifiedRelationship + arch:source/target on every relationship
 * - arch:Diagram on every view (the diagram IS the view)
 * - archvis:ArchNode + archvis:view on view nodes (no geometry — PlantUML has no layout coordinates)
 * - archvis:Link + archvis:view + archvis:source/target on view links
 * - arch:Folder hierarchy: Elements/, Relationships/, Views/ per model
 */
class LinkedArchiEmitter(
    /**
     * Reports data the author needs to see, on top of the log.
     *
     * Extension mapping can only warn about what it could not map — a prefix nobody declared, an
     * annotation naming an element that is not in the diagram — and those are the author's to fix.
     * A run that logs them to a file nobody reads has told no one.
     */
    private val report: (String) -> Unit = {},
) : BaseLinkedArchiEmitter("plantuml") {

    private val log = org.slf4j.LoggerFactory.getLogger(LinkedArchiEmitter::class.java)

    fun emit(model: PumlModel, opts: ConversionOptions): Model {
        // Several .puml files can be views of one model, so folder positions continue while
        // the model does.
        resetState(opts.modelId)

        val mint = IriMinting(vf, opts.baseIri, notationSlug, opts.modelId)
        val vocab = LinkedArchiVocab(vf, opts.nsCore, opts.nsCoreVis)
        val nsPuml = opts.nsPuml

        val umlIsAbstract   = vf.createIRI(nsPuml, "isAbstract")
        val pumlNamespace   = vf.createIRI(nsPuml, "namespace")
        val umlPseudostateKind = vf.createIRI(nsPuml, "pseudostateKind")
        val umlMessageSort  = vf.createIRI(nsPuml, "messageSort")
        val umlMessageKind  = vf.createIRI(nsPuml, "messageKind")

        val gSemantic = mint.semanticGraphIri()

        val gModel = mint.modelGraphIri()
        val gViews    = mint.viewsGraphIri()
        val gProv     = mint.provenanceGraphIri()
        val modelIri  = mint.modelIri()
        val shapes    = ShapeRegistry()

        val mb = ModelBuilder()
        registerNamespaces(mb, archi.linked.converter.core.ConversionOptions(
            inputFile = opts.inputFile, baseIri = opts.baseIri, modelId = opts.modelId,
            nsCore = opts.nsCore, nsCoreVis = opts.nsCoreVis, typeMapping = opts.typeMapping
        ))
        mb.setNamespace("uml", nsPuml)
        mb.setNamespace("umlvp", opts.nsUmlViewpoints)

        // ---- Model ----
        // The container has to exist as a resource: it is what the views belong to, and what
        // a consumer asks for when it wants "this model's diagrams".
        mb.namedGraph(gModel).subject(modelIri).add(RDF.TYPE, vocab.model)
        emitModelIdentity(mb, mint, gModel, gProv)

        // Which modelling language this model is expressed in — UML 2.5.1, because PlantUML is a
        // syntax rather than a metamodel and the elements above are typed in UML. Without it a merged
        // graph can only answer "which of these are UML models" by inspecting the types inside each
        // one. See ADR 0006.
        mb.namedGraph(gModel).subject(modelIri)
            .add(vocab.modelConformsToMetamodel, vf.createIRI(Conformance.Metamodels.UML2))

        opts.modelTitle?.let {
            if (opts.emitSkosLabels) {
                mb.namedGraph(gModel).subject(modelIri).add(SKOS.PREF_LABEL, labelLiteral(it, opts.labelLanguage))
            }
        }

        // ---- Folder structure ----
        val folders = emitStandardFolders(mb, gModel, vocab, mint, opts.modelId)

        // ---- Elements ----
        // Two elements of one file resolving to one id would merge into a single resource carrying
        // both their types and labels. PlantUML resolves arrow endpoints by code and so keeps codes
        // unique, which is most of why identity is taken from there — but a nested `namespace a.b`
        // is reported as one group per segment, so `a.shared` and `c.shared` both yield `shared`.
        // Reported here, at the file that contains it, rather than left to `ConceptCollisions`:
        // that check compares *views of one model* and aborts the run, and its message would say
        // two views disagree when in fact one file names two things alike.
        model.elements.groupBy { it.id }
            .filterValues { it.size > 1 }
            .forEach { (id, clashing) ->
                val message = "${model.sourceFile}: ${clashing.size} elements resolve to the id " +
                    "'$id' (${clashing.joinToString { "'${it.name}'" }}), so they merge into one " +
                    "resource. Give them distinct names in the source."
                log.warn(message)
                report(message)
            }

        val elementIriById = mutableMapOf<String, IRI>()
        val elementIds = model.elements.mapTo(mutableSetOf()) { it.id }
        for (elem in model.elements) {
            val iri = mint.elementIri(elem.id)
            elementIriById[elem.id] = iri

            // An explicit `--type-mapping` still wins: a consumer who says what `database` means in
            // their vocabulary is making a deliberate statement, and the diagram-kind default is only
            // a default.
            val keyword = elem.keyword ?: "class"
            val resolvedTypeIri = opts.typeMapping.elementClassIriOrNull(keyword)
                ?: UmlTypeDefaults.resolveElementType(keyword, nsPuml, model.diagramType)
            val domainTypeIri = vf.createIRI(resolvedTypeIri)

            mb.namedGraph(gSemantic).subject(iri)
                .add(RDF.TYPE, vocab.element)
                .add(RDF.TYPE, vocab.modelConcept)
                .add(vocab.inModel, modelIri)
                .add(RDF.TYPE, domainTypeIri)

            // The id the diagram refers to the element by: the identifier its source gives it (ADR 0012).
            if (opts.emitIdentifiers) mb.namedGraph(gSemantic).subject(iri).add(DCTERMS.IDENTIFIER, vf.createLiteral(elem.id))
            if (opts.emitSkosLabels)   mb.namedGraph(gSemantic).subject(iri).add(SKOS.PREF_LABEL, labelLiteral(elem.name, opts.labelLanguage))

            // `abstract class Foo` is the one keyword stating a fact UML models directly, and it was
            // reachable only by knowing PlantUML's keyword vocabulary: the class is `uml:Class` whether
            // or not the author wrote `abstract`, so `uml:stereotype "abstract"` was the sole record.
            if (UmlTypeDefaults.isAbstractKeyword(elem.keyword)) {
                mb.namedGraph(gSemantic).subject(iri).add(umlIsAbstract, vf.createLiteral(true))
            }

            // What the author's keyword says that the element's class does not. `boundary` and
            // `control` both resolve to `uml:Class`, so the keyword is the only record of the
            // robustness stereotype the author drew; `class` and `interface` name their own class and
            // are dropped rather than restated in a weaker form.
            //
            // `schema:keywords` rather than the old `uml:stereotype`: it is published, it means
            // exactly "a tag describing this item", and it makes no claim that UML's profile
            // mechanism was used. C4 tags land on the same predicate. See ADR 0007.
            UmlTypeDefaults.publishableKeyword(elem.keyword, resolvedTypeIri)?.let { publishable ->
                mb.namedGraph(gSemantic).subject(iri).add(vocab.schemaKeywords, vf.createLiteral(publishable))
            }

            // `uml:Pseudostate` says the vertex is transient; without its kind an initial pseudostate
            // cannot be told from a join or a choice. PlantUML can only express the initial one, so
            // that is the only value this ever writes.
            UmlTypeDefaults.pseudostateKindIri(elem.keyword)?.let { kind ->
                mb.namedGraph(gSemantic).subject(iri).add(umlPseudostateKind, vf.createIRI(kind))
            }
            // The package (or namespace, node, frame…) the element is drawn inside, which the
            // parser emits as an element of its own: UML's NamedElement::namespace, an ownership
            // link between two resources rather than a name to match on.
            if (elem.namespace != null && elem.namespace in elementIds) {
                mb.namedGraph(gSemantic).subject(iri).add(pumlNamespace, mint.elementIri(elem.namespace))
            }

            emitFolderMember(mb, gModel, vocab, folders.elements, iri)
        }

        // ---- Relationships ----
        val relIriById = mutableMapOf<String, IRI>()
        for (rel in model.relationships) {
            val iri = mint.relationshipIri(rel.id)
            relIriById[rel.id] = iri

            val relTypeName = rel.relType.name.lowercase().replaceFirstChar { it.uppercaseChar() }
            val domainTypeIri = vf.createIRI(
                opts.typeMapping.relationshipClassIriOrNull(relTypeName)
                    ?: UmlTypeDefaults.resolveRelationshipType(relTypeName, nsPuml)
            )

            val srcIri = elementIriById[rel.sourceId] ?: mint.elementIri(rel.sourceId)
            val tgtIri = elementIriById[rel.targetId] ?: mint.elementIri(rel.targetId)

            mb.namedGraph(gSemantic).subject(iri)
                .add(RDF.TYPE, vocab.qualifiedRelationship)
                .add(RDF.TYPE, vocab.modelConcept)
                .add(vocab.inModel, modelIri)
                .add(RDF.TYPE, domainTypeIri)
                .add(vocab.source, srcIri)
                .add(vocab.target, tgtIri)

            // The *readable* form, not `rel.id`. For an element the two are the same and the notation
            // merely repeats the local name, but a relationship id is bounded by `IriSegment` —
            // truncated with a digest appended, because a segment composed from two endpoint ids and a
            // label would otherwise outgrow a 255-byte filename. That makes the id lossy, and this is
            // the way back from it to the arrow: `ClientApp__OrderService__create_order`, in full,
            // however long the endpoints were. A notation and not an identifier: PlantUML gives an arrow
            // no identifier, and this name is composed here (ADR 0012).
            if (opts.emitIdentifiers) mb.namedGraph(gSemantic).subject(iri).add(SKOS.NOTATION, vf.createLiteral(rel.notation))
            if (rel.label != null && opts.emitSkosLabels) mb.namedGraph(gSemantic).subject(iri).add(SKOS.PREF_LABEL, labelLiteral(rel.label, opts.labelLanguage))

            // A sequence arrow carries its sort in its syntax, and the parser already resolved it,
            // but all three kinds map to uml:Message — so without this the distinction between a
            // call, an async call and a reply is lost at emission. uml:messageSort is where UML
            // records it, and umlsh:MessageShape requires it.
            UmlTypeDefaults.messageSortIri(rel.relType)?.let { sort ->
                mb.namedGraph(gSemantic).subject(iri).add(umlMessageSort, vf.createIRI(sort))
            }

            // `A ->x B` is a message that was sent and never arrived, and without this it converts
            // to exactly the same triples as `A -> B`. The distinction is UML's messageKind rather
            // than a different sort, so it is emitted alongside: a lost synchronous call is still a
            // synchCall.
            UmlTypeDefaults.messageKindIri(rel.lost)?.let { kind ->
                mb.namedGraph(gSemantic).subject(iri).add(umlMessageKind, vf.createIRI(kind))
            }

            // The qualified predicate: `{source} {qualifiedPred} {relationship}`. Without it the
            // relationship resource is unreachable from its own endpoints — `arch:source` points out
            // of it and nothing points in, so "the relationships on this element" needs a scan rather
            // than a hop. Ungated and always emitted, which is what `docs/config/type-mapping.md`
            // already documents `qualifiedPredicates:` as doing.
            //
            // `arch:hasQualifiedRelationship` where the mapping declares nothing: core names it as the
            // fallback for exactly this case, so the hop exists even for an unmapped arrow.
            val qualPred = opts.typeMapping.qualifiedPredicateIri(relTypeName)?.let { vf.createIRI(it) }
                ?: vocab.hasQualifiedRelationship
            mb.namedGraph(gSemantic).subject(srcIri).add(qualPred, iri)

            // The direct shortcut's predicate: `predicates:` where the operator declared one, and
            // otherwise the published `arch:unqualifiedForm` for the resolved relationship class.
            //
            // The fallback is what makes the flag work unaided. The mapping used to be the only
            // source, so an ordinary run — which passes no mapping — resolved nothing, wrote neither
            // the shortcut nor the bridge, and said nothing about it.
            //
            // Resolved from `domainTypeIri` rather than `relTypeName` because the two are not
            // one-to-one: `Uses` is `uml:Usage`. A declared predicate replaces the published one, so
            // one edge is never stated twice under two predicates.
            val pred = (
                opts.typeMapping.predicateIri(relTypeName)
                    ?: UmlTypeDefaults.publishedUnqualifiedFormIri(domainTypeIri.stringValue())
                )?.let { vf.createIRI(it) }
            if (pred != null && opts.emitDirectRelTriples) {
                mb.namedGraph(gSemantic).subject(srcIri).add(pred, tgtIri)
                // RDF 1.2 bridge back from the resource to the triple, as ArchiMate and LeanIX emit
                // it. This is what used to be written as the unpublished `arch:relPredicate`.
                mb.namedGraph(gSemantic).subject(iri)
                    .add(vocab.rdfReifies, vf.createTripleTerm(srcIri, pred, tgtIri))
            }

            emitFolderMember(mb, gModel, vocab, folders.relationships, iri)
        }

        // ---- Views ----
        if (opts.includeViews) {
            for (view in model.views) {
                val viewIri = mint.viewIri(view.id)

                mb.namedGraph(gSemantic).subject(viewIri)
                    // arch:View is the ontology's class for a diagram surface; arch:Diagram is
                    // kept alongside it so queries written against either still match.
                    .add(RDF.TYPE, vocab.view)
                    .add(RDF.TYPE, vocab.diagram)
                    .add(vocab.inModel, modelIri)
                    .add(vocab.dctIsPartOf, modelIri)

                if (opts.emitIdentifiers) mb.namedGraph(gSemantic).subject(viewIri).add(DCTERMS.IDENTIFIER, vf.createLiteral(view.id))
                // The index title first, then the diagram's own, then the id as a last resort —
                // the same "index wins, notation fills the gap" rule identity follows. Resolved
                // even when labels are switched off, so the diagnostic does not depend on a flag
                // that has nothing to do with whether a title exists.
                val viewLabel = DeclaredTitle.forView(
                    indexTitle = opts.metadata?.title,
                    notationTitle = view.title,
                    fallbackId = view.id,
                    inputFile = opts.inputFile,
                    requireDeclared = opts.requireTitle,
                ) { message ->
                    log.warn(message)
                    report(message)
                }
                if (opts.emitSkosLabels) mb.namedGraph(gSemantic).subject(viewIri).add(SKOS.PREF_LABEL, labelLiteral(viewLabel, opts.labelLanguage))

                // What kind of diagram this is, as the published viewpoint the parser's DiagramType
                // corresponds to. Suppressed when the author declared one themselves — see
                // [detectedViewpoint].
                detectedViewpoint(opts, model)?.let { viewpoint ->
                    mb.namedGraph(gSemantic).subject(viewIri)
                        .add(vocab.viewConformsToViewpoint, vf.createIRI(viewpoint))
                }

                if (opts.svgBaseIri != null && opts.svgRelativePath != null) {
                    val imageIri = vf.createIRI(UriUtil.join(UriUtil.normalizeBase(opts.svgBaseIri), opts.svgRelativePath))
                    mb.namedGraph(gSemantic).subject(viewIri).add(vocab.schemaImage, imageIri)
                }

                emitFolderMember(mb, gModel, vocab, folders.views, viewIri)

                // View nodes
                //
                // `arch:inView` goes beside each node, into the semantic graph. PlantUML is the
                // strongest case for having it at all: a `.puml` is text, layout is computed by the
                // renderer, and there are no coordinates to lift — so the node layer here carries
                // membership and nothing else, and a geometry-free profile drops the only record of
                // what a diagram shows. The `elementIriById` lookup already guarantees the subject is
                // an element this run emitted and typed. See DD-30.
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
                    val relIri = relIriById[relId] ?: continue
                    val srcNodeIri = mint.nodeIri(viewIri, rel.sourceId)
                    val tgtNodeIri = mint.nodeIri(viewIri, rel.targetId)
                    val linkIri = mint.linkIri(viewIri, relId)
                    mb.namedGraph(gViews).subject(linkIri)
                        .add(RDF.TYPE, vocab.link)
                        .add(vocab.archVisView, viewIri)
                        .add(vocab.archRelationship, relIri)
                        .add(vocab.archVisSource, srcNodeIri)
                        .add(vocab.archVisTarget, tgtNodeIri)
                    // On the relationship itself. `relIriById` has already established it was
                    // emitted, and a QualifiedRelationship is a ModelConcept, so this is a plain
                    // triple rather than an annotation on one.
                    mb.namedGraph(gSemantic).subject(relIri).add(vocab.inView, viewIri)
                }
            }
        }

        // ---- Architecture state ----
        // Ungated: which reality a diagram describes is a property of the diagram, like its status,
        // not data borrowed from a modelling tool's extension point.
        emitArchitectureState(
            mb, gSemantic, vocab, modelIri,
            viewIri = model.views.singleOrNull()?.let { mint.viewIri(it.id) },
            viewState = opts.architectureState,
            modelState = opts.metadata?.modelArchitectureState,
        )

        // ---- Extension data ----
        // PlantUML has no extension point of its own, so the statements come from comments in the
        // source and from the diagram index. Both are additive: they exist because different people
        // own them, not as alternatives.
        if (opts.emitExtensionData) {
            emitExtensionData(opts, model, gSemantic, elementIriById, mb)
            emitSubjectAssertions(opts, model, gSemantic, modelIri, mint, mb)
        }

        // ---- Provenance ----
        // When the index names the view, the source file and the diagram's own metadata belong
        // to that view — several views can share this model, so the model cannot claim one
        // source file. Under the legacy flat schema one file *is* the model, and provenance
        // stays on the model exactly as before.
        val provenanceViewIri = opts.metadata?.viewId?.let { mint.viewIri(it) }
        emitProvenance(
            mb, gProv, opts.baseIri, modelIri, vocab, opts.inputFile, opts.metadata,
            viewIri = provenanceViewIri,
            successorIri = Succession.successorIri(opts.metadata, opts.baseIri, notationSlug),
            runProvenance = opts.runProvenance,
            liftedGraphs = listOf(gSemantic, gViews),
            curatedGraphs = listOf(gModel),
        )

        return mb.build()
    }

    /**
     * The viewpoint to emit for this diagram, or null when none should be.
     *
     * Null for two different reasons, and the difference matters:
     *
     * - **The kind was not recognised.** `DiagramType.UNKNOWN` has no viewpoint, so nothing is claimed.
     *   The old code emitted `uml:diagramType "UNKNOWN"`, a value that looked like a value.
     * - **The author already said.** Both annotation routes write `arch:viewConformsToViewpoint`
     *   directly — the index `links:` block and `'!la-view-link` — and a declared value beats a
     *   detected one, the precedence `DeclaredTitle.forView` applies to titles. Emitting both would
     *   give the view two viewpoints, and `archimate3.2-viewpoint-shapes.ttl` allows one, so an
     *   author's annotation would become a validation failure.
     *
     * The declared value is only honoured when it will actually be written: without
     * `--emit-extension-data` the annotations are read and ignored, so suppressing the detected value
     * on their account would leave the view with no viewpoint at all.
     *
     * Deliberately *not* [archi.linked.converter.core.ArchitectureState.reconcile]'s rule, which
     * refuses a disagreement instead of resolving it. Baseline and target are contradictory claims
     * about one diagram and only the author can settle which is meant; "the author says communication
     * diagram, the parser guessed sequence" has an obvious winner.
     */
    private fun detectedViewpoint(opts: ConversionOptions, model: PumlModel): String? {
        val detected = UmlTypeDefaults.viewpointIri(model.diagramType, opts.nsUmlViewpoints)
            ?: return null

        if (!opts.emitExtensionData) return detected
        val declared = Conformance.declaredAssertion(
            assertions = opts.viewAssertions,
            prefixes = opts.extensionPrefixes,
            predicateIri = opts.nsCore + "viewConformsToViewpoint",
        ) ?: return detected

        log.debug(
            "{}: viewpoint declared as '{}' in {}, so the detected {} was not emitted",
            model.sourceFile, declared.target, declared.origin, model.diagramType,
        )
        return null
    }

    /**
     * Writes the assertions both annotation routes produced onto the elements they name.
     *
     * Resolution and emission are [ExtensionAssertionEmitter]'s, shared with every other converter
     * that reads index annotations. All that is specific here is turning an authored element name
     * into a subject, which needs PlantUML's three-names-per-element problem solved first.
     */
    private fun emitExtensionData(
        opts: ConversionOptions,
        model: PumlModel,
        graph: IRI,
        elementIriById: Map<String, IRI>,
        mb: ModelBuilder,
    ) {
        val assertions = opts.extensionAssertions
        if (assertions.isEmpty()) return

        val warn: (String) -> Unit = { message ->
            log.warn(message)
            report(message)
        }
        val subjects = pumlAnnotationSubjects(model.elements) { id ->
            elementIriById[id] ?: IriMinting(vf, opts.baseIri, notationSlug, opts.modelId).elementIri(id)
        }

        val written = ExtensionAssertionEmitter(
            prefixes = opts.extensionPrefixes,
            nsGlobalId = opts.nsGlobalId,
            warn = warn,
            vf = vf,
        ).emit(assertions, graph, { name ->
            subjects.resolve(name) { ambiguous, matches ->
                warn(
                    "'$ambiguous' matches ${matches.size} elements (${matches.joinToString { it.localName }}), " +
                        "so the annotation was not attached. One element's name is another's " +
                        "identifier — use the identifier that is unique."
                )
            }
        }, mb)

        log.info(
            "{}: mapped {} extension triple(s) from {} assertion(s)",
            model.sourceFile, written, assertions.size,
        )
    }

    /**
     * Writes the assertions whose subject is the view or the model rather than an element.
     *
     * The only difference from [emitExtensionData] is that there is nothing to look up: the subject
     * is known before the assertion is read, so the resolver is a constant. That is why these
     * arrive as their own lists — a subject that is "the diagram" cannot be expressed as an element
     * name without reserving a name no element may use.
     *
     * A `.puml` yields exactly one view, so the view is unambiguous. Model-level statements come
     * only from the index, and are emitted from whichever view is being converted: the subject is
     * the model IRI either way, so converting three views of one model writes the same triples
     * three times and the graph is unchanged.
     */
    private fun emitSubjectAssertions(
        opts: ConversionOptions,
        model: PumlModel,
        graph: IRI,
        modelIri: IRI,
        mint: IriMinting,
        mb: ModelBuilder,
    ) {
        val viewIri = model.views.singleOrNull()?.let { mint.viewIri(it.id) }
        val levels = listOfNotNull(
            viewIri?.let { "view" to (opts.viewAssertions to it) },
            "model" to (opts.modelAssertions to modelIri),
        )

        val warn: (String) -> Unit = { message ->
            log.warn(message)
            report(message)
        }

        for ((level, work) in levels) {
            val (assertions, subject) = work
            if (assertions.isEmpty()) continue
            val written = ExtensionAssertionEmitter(
                prefixes = opts.extensionPrefixes,
                nsGlobalId = opts.nsGlobalId,
                warn = warn,
                vf = vf,
            ).emitAbout(assertions, graph, subject, mb)

            log.info(
                "{}: mapped {} {}-level triple(s) from {} assertion(s)",
                model.sourceFile, written, level, assertions.size,
            )
        }
    }
}
