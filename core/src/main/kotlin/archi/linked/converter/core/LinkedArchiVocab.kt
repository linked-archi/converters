package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.ValueFactory

/**
 * Shared vocabulary IRIs for the Linked.Archi foundational ontology.
 *
 * Pre-resolved from namespace strings to avoid repeated IRI creation in emitters.
 */
class LinkedArchiVocab(vf: ValueFactory, nsCore: String, nsCoreVis: String) {

    // ---- Core types ----
    val element: IRI = vf.createIRI(nsCore, "Element")
    val modelConcept: IRI = vf.createIRI(nsCore, "ModelConcept")

    /**
     * `arch:Stakeholder` — an individual, team or organisation holding concerns for the system.
     *
     * A subclass of `arch:Element`, so a stakeholder minted by one converter is the same kind of thing as one
     * named by another and is reachable by the same queries. Derived from ISO/IEC/IEEE 42010 and aligned with
     * ArchiMate's Stakeholder.
     */
    val stakeholder: IRI = vf.createIRI(nsCore, "Stakeholder")

    /**
     * `arch:conceptOwner` — who answers for a concept's maintenance and governance.
     *
     * `arch:ModelConcept` → [stakeholder]. Worth emitting wherever a notation records accountability in its
     * own terms, because it makes "who owns this" answerable without knowing which notation the answer came
     * from: LeanIX has accountable subscriptions, Backstage has `spec.owner`, ArchiMate has assignment.
     */
    val conceptOwner: IRI = vf.createIRI(nsCore, "conceptOwner")
    val qualifiedRelationship: IRI = vf.createIRI(nsCore, "QualifiedRelationship")
    val diagram: IRI = vf.createIRI(nsCore, "Diagram")
    val view: IRI = vf.createIRI(nsCore, "View")
    val model: IRI = vf.createIRI(nsCore, "Model")
    val folder: IRI = vf.createIRI(nsCore, "Folder")

    // ---- Core predicates ----

    /**
     * `rdf:reifies` — the RDF 1.2 bridge from a relationship resource to the direct triple it qualifies.
     *
     * The object is a triple term, `<<( source predicate target )>>`, so the resource and the shortcut
     * triple are one statement rather than two unrelated ones. This is the **instance-level** answer to
     * "which predicate does this relationship stand for". The schema-level answer is
     * [`arch:unqualifiedForm`](https://meta.linked.archi/core#unqualifiedForm), declared on the
     * `QualifiedRelationship` subclass in each notation's ontology and deliberately never written onto
     * instance data.
     *
     * Replaces `arch:relPredicate`, which this class used to expose. That predicate was never published
     * by core — its `skos:historyNote` on `QualifiedRelationship` records the `rdf:Statement` design
     * behind `relSource`/`relTarget`/`relPredicate` being dropped, and the metamodel linter flags the
     * name — so converters emitting it were writing a term no consumer could resolve.
     */
    val rdfReifies: IRI = vf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#", "reifies")

    /**
     * `arch:viewConformsToViewpoint` — which kind of diagram a view is.
     *
     * The object is an `arch:Viewpoint` individual from the notation's published viewpoint catalogue
     * (`umlvp:SequenceDiagram`, `c4vp:ContainerDiagram`, `amvp:ApplicationCooperationViewpoint`), never a
     * string. See ADR 0006 for why the diagram kind is a viewpoint rather than a subclass of
     * `arch:Diagram` or a literal.
     *
     * Emitted into the **semantic** graph, for the reason [architectureStatePredicate] documents at
     * length: the same predicate is writable through the generic annotation route, which lands there,
     * and one predicate arriving in two named graphs depending on the route would halve the results of
     * any graph-scoped query. That an author can write it is also why a converter-detected value is
     * suppressed when a declared one exists — the shapes allow `sh:maxCount 1`.
     */
    val viewConformsToViewpoint: IRI = vf.createIRI(nsCore, "viewConformsToViewpoint")

    /**
     * `arch:modelConformsToMetamodel` — which modelling language a model is expressed in.
     *
     * The object is an `arch:Metamodel` individual, one per *version* of a language:
     * `<https://meta.linked.archi/uml/metamodel#UML2>`, `…/c4/metamodel#C4Model`,
     * `…/archimate3/metamodel#ArchiMate3.2`. This is what makes "every C4 model in the merged graph" a
     * one-hop query rather than an inspection of the element types inside each model.
     *
     * Version-level by design, and not yet groupable into a language: see issue 6 in
     * `todo/UPSTREAM-ISSUES-meta.md`.
     */
    val modelConformsToMetamodel: IRI = vf.createIRI(nsCore, "modelConformsToMetamodel")

    /**
     * `arch:inModel` — which model a concept belongs to.
     *
     * [Published in `core`](https://meta.linked.archi/core#inModel) with domain `arch:ModelConcept`
     * and range `arch:Model`, so it applies to every element, relationship and view.
     *
     * Without it, membership is carried only by the named graph — and a graph is not a statement. A
     * consumer reading `TURTLE`, `RDFXML` or `NTRIPLES`, or a flattened `merged-graph.ttl`, has no way
     * to tell which model a concept belongs to except by parsing its IRI, which
     * [ADR 0008 §3](../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md)
     * forbids relying on. All four are supported outputs.
     *
     * Emitted wherever the concept is typed as an `arch:ModelConcept` and not otherwise: the property's
     * domain is that class, so asserting it on a subject the run has declined to type would be a domain
     * violation. In practice that means it follows `--emit-core-triples` in ArchiMate and dual typing in
     * BPMN, both of which decide whether `arch:` core types are emitted at all.
     *
     * Named `inModel` since core 0.4.0. The former `arch:partOfModel` is deprecated upstream and
     * declared `rdfs:subPropertyOf` this one, so a graph written by an older converter still answers a
     * query written against this property *if* the consumer runs RDFS — which nothing in this pipeline
     * does. Treat the rename as a cutover. See core DD-30.
     */
    val inModel: IRI = vf.createIRI(nsCore, "inModel")

    /**
     * `arch:inView` — which views present a concept.
     *
     * [Published in `core`](https://meta.linked.archi/core#inView) with domain `arch:ModelConcept` and
     * range `arch:View`, so an element, a qualified relationship and a nested view all carry it the
     * same way. Many-valued: one concept drawn on three diagrams gets three triples, and a concept
     * drawn nowhere gets none.
     *
     * **Emitted alongside the `archvis:` node layer, not instead of it, and not derived from it.**
     * Where a notation supplies geometry, an `archvis:ArchNode` carrying `archvis:view` and
     * `archvis:archElement` says something strictly more precise — it locates the concept on a canvas
     * and distinguishes two drawings of one element. Three reasons that is not enough on its own:
     *
     *  1. The node layer lives in `graph/views`, which `--views-profile no-views` and `no-diagrams`
     *     drop wholesale. Under those profiles the `arch:View` resources survive in `graph/semantic`
     *     while every trace of what is on them disappears. `arch:inView` lands in `semantic`, so
     *     "which diagram shows this" survives a geometry-free publication.
     *  2. Some notations have no coordinates to lift. PlantUML computes layout at render time, and
     *     Structurizr and LeanIX supply view membership without authored positions.
     *  3. The published ArchiMate viewpoint conformance shapes are written over this property. Keying
     *     them on the visual layer instead would make a *semantic* rule fail whenever geometry was
     *     absent, which is the wrong failure mode for a governance check.
     *
     * A `QualifiedRelationship` carries it directly. No reification: the relationship is already a
     * resource with [source] and [target], so `<rel> arch:inView <view>` is a plain triple.
     *
     * Gated exactly as [inModel] is, and for the same reason — shared domain.
     */
    val inView: IRI = vf.createIRI(nsCore, "inView")

    /**
     * `arch:architectureState` — which temporal reality a view or model describes.
     *
     * Emitted into the **semantic** graph rather than provenance, because it says what the diagram
     * is about rather than how it came to be — and because the same predicate is writable through
     * the generic annotation route, which lands there. One predicate appearing in two named graphs
     * depending on which route wrote it would break any query scoped to a single graph.
     */
    val architectureStatePredicate: IRI =
        vf.createIRI(nsCore, ArchitectureState.PROPERTY_LOCAL_NAME)

    /** The `arch:` individuals by state, the objects of [architectureStatePredicate]. */
    private val architectureStateConcepts: Map<ArchitectureState, IRI> =
        ArchitectureState.entries.associateWith { vf.createIRI(it.iri(nsCore)) }

    /** The core individual for [state]. */
    fun architectureState(state: ArchitectureState): IRI =
        architectureStateConcepts.getValue(state)

    /** Canonical relationship endpoints (`arch:source` / `arch:target`). */
    val source: IRI = vf.createIRI(nsCore, "source")
    val target: IRI = vf.createIRI(nsCore, "target")

    @Deprecated(
        "Superseded by `source`. The published core ontology models QualifiedRelationship " +
            "endpoints as arch:source/arch:target; relSource/relTarget was the earlier " +
            "rdf:Statement-based design and is not covered by the core SHACL shapes.",
        ReplaceWith("source")
    )
    val relSource: IRI = vf.createIRI(nsCore, "relSource")

    @Deprecated(
        "Superseded by `target`. See `relSource`.",
        ReplaceWith("target")
    )
    val relTarget: IRI = vf.createIRI(nsCore, "relTarget")

    val hasQualifiedRelationship: IRI = vf.createIRI(nsCore, "hasQualifiedRelationship")

    /**
     * `arch:hasPart` — generic composition between two `arch:ModelConcept`s, transitive.
     *
     * For a nesting a notation expresses but the notation's own ontology publishes no predicate for.
     * Structurizr's deployment nodes nest arbitrarily deep — AWS → region → cluster → pod — and the
     * published Structurizr extension declares no parent/child property, so this is the alternative
     * to inventing one or dropping the hierarchy.
     *
     * Deliberately **not** `dct:isPartOf`, which this project already uses for folder and model
     * membership. Reusing it here would put "sits in the Elements folder" and "is nested inside this
     * cluster" under one predicate on one subject, leaving a consumer no way to ask either question.
     *
     * The published definition is explicit that it is generic and that "in many cases more specific
     * semantics would be needed" — so prefer a notation's own predicate where one exists, as C4's
     * `c4:hasContainer` and `c4:hasComponent` do.
     */
    val hasPart: IRI = vf.createIRI(nsCore, "hasPart")

    // ---- The core's relationship types, for concepts of different languages ----
    //
    // A language's relationship types relate its own elements, and its shapes say so. Between an element of
    // the language and one that no class of it describes, a converter writes one of the core's types instead
    // (meta's DD-40): the one the language's relationship is aligned with, as Backstage's `dependsOn` is a
    // subproperty of `arch:dependsOn` (DD-44), and otherwise Association, which claims no more than that the
    // two have to do with each other.

    /** `arch:Association`: two concepts that have to do with each other, where nothing more specific is said. */
    val association: IRI = vf.createIRI(nsCore, "Association")

    /** `arch:associatedWith`, [association]'s unqualified form. Symmetric: the resource keeps which end is which. */
    val associatedWith: IRI = vf.createIRI(nsCore, "associatedWith")

    /** `arch:qualifiedAssociation`, from the source to an [association] resource. */
    val qualifiedAssociation: IRI = vf.createIRI(nsCore, "qualifiedAssociation")

    /** `arch:DependsOn`: from a concept to one it needs. */
    val dependsOnType: IRI = vf.createIRI(nsCore, "DependsOn")

    /** `arch:dependsOn`, [dependsOnType]'s unqualified form. */
    val dependsOn: IRI = vf.createIRI(nsCore, "dependsOn")

    /** `arch:qualifiedDependsOn`, from the dependent to a [dependsOnType] resource. */
    val qualifiedDependsOn: IRI = vf.createIRI(nsCore, "qualifiedDependsOn")

    // ---- Core-vis types ----
    val archNode: IRI = vf.createIRI(nsCoreVis, "ArchNode")
    val node: IRI = vf.createIRI(nsCoreVis, "Node")
    val link: IRI = vf.createIRI(nsCoreVis, "Link")
    val point: IRI = vf.createIRI(nsCoreVis, "Point")
    val style: IRI = vf.createIRI(nsCoreVis, "Style")

    // ---- Core-vis predicates ----
    val archVisView: IRI = vf.createIRI(nsCoreVis, "view")
    val archElement: IRI = vf.createIRI(nsCoreVis, "archElement")
    val archRelationship: IRI = vf.createIRI(nsCoreVis, "archRelationship")
    val archVisSource: IRI = vf.createIRI(nsCoreVis, "source")
    val archVisTarget: IRI = vf.createIRI(nsCoreVis, "target")
    val boundsX: IRI = vf.createIRI(nsCoreVis, "bounds-x")
    val boundsY: IRI = vf.createIRI(nsCoreVis, "bounds-y")
    val boundsW: IRI = vf.createIRI(nsCoreVis, "bounds-w")
    val boundsH: IRI = vf.createIRI(nsCoreVis, "bounds-h")
    val points: IRI = vf.createIRI(nsCoreVis, "points")
    val pointX: IRI = vf.createIRI(nsCoreVis, "point-x")
    val pointY: IRI = vf.createIRI(nsCoreVis, "point-y")
    val stylePred: IRI = vf.createIRI(nsCoreVis, "style")
    val fillColor: IRI = vf.createIRI(nsCoreVis, "fillColor")
    val lineColor: IRI = vf.createIRI(nsCoreVis, "lineColor")
    val fontName: IRI = vf.createIRI(nsCoreVis, "fontName")
    val fontSize: IRI = vf.createIRI(nsCoreVis, "fontSize")
    val fontColor: IRI = vf.createIRI(nsCoreVis, "fontColor")

    // ---- External vocabulary ----
    val dctIsPartOf: IRI = vf.createIRI("http://purl.org/dc/terms/isPartOf")
    val dctCreated: IRI = vf.createIRI("http://purl.org/dc/terms/created")
    val dctSource: IRI = vf.createIRI("http://purl.org/dc/terms/source")
    val dctCreator: IRI = vf.createIRI("http://purl.org/dc/terms/creator")

    /**
     * `adms:status` — the maturity of the thing described, as a `skos:Concept`.
     *
     * Values come from the ADMS status vocabulary rather than this project's own namespace, so a
     * consumer that already understands DCAT-AP reads the lifecycle without knowing anything
     * about Linked.Archi. [admsStatus] resolves a [LifecycleState] to its concept.
     */
    val admsStatusPredicate: IRI = vf.createIRI(LifecycleState.ADMS_STATUS)

    /** ADMS status concepts by state, the objects of [admsStatusPredicate]. */
    private val admsStatusConcepts: Map<LifecycleState, IRI> =
        LifecycleState.entries.associateWith { vf.createIRI(it.admsStatus) }

    /** The ADMS status concept for [state]. */
    fun admsStatus(state: LifecycleState): IRI = admsStatusConcepts.getValue(state)

    /**
     * `schema:keywords` — a notation's own classification label for an element, as a plain literal.
     *
     * The shared home for the labels a source notation applies on top of its element types, where the
     * label is not itself a type: PlantUML's keyword (`boundary`, `database`) and Structurizr's `tags`
     * (`Database`, `Deprecated`). Multi-valued, and only ever carries what the element's `rdf:type`
     * does not already say.
     *
     * `schema:keywords` rather than a Linked.Archi term because there is no `arch:` property for this
     * and inventing one would be a third undeclared predicate. It is published, dereferenceable, means
     * exactly "keywords or tags describing this item", and `schema:` is already in use here. It is
     * deliberately *not* UML's stereotype mechanism (`uml:Profile` / `uml:Stereotype`), which none of
     * these notations actually use — see ADR 0007.
     *
     * ArchiMate's specialization is **not** mapped here. It is a metamodel-level specialization that
     * can carry its own attributes, which is a different thing from a label, and the converter does
     * not read it yet.
     */
    val schemaKeywords: IRI = vf.createIRI("https://schema.org/keywords")

    val schemaName: IRI = vf.createIRI("https://schema.org/name")
    val schemaImage: IRI = vf.createIRI("https://schema.org/image")
    val schemaItemListElement: IRI = vf.createIRI("https://schema.org/itemListElement")
    val schemaListItem: IRI = vf.createIRI("https://schema.org/ListItem")
    val schemaPosition: IRI = vf.createIRI("https://schema.org/position")
    val schemaItem: IRI = vf.createIRI("https://schema.org/item")
}
