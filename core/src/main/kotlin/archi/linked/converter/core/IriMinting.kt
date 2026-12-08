package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.ValueFactory

/**
 * Mints stable IRIs for Linked.Archi resources in the layout every Linked.Archi tool mints (DD-41,
 * <https://meta.linked.archi/docs/guide/iri-minting/>):
 *
 * ```
 * {base}{notation}/{modelId}/       the model namespace, {ns}, which the model states (vann)
 * {ns}model                         the arch:Model
 * {ns}{kind}/{id}                   element, relationship, view, folder, decision, documentation
 * {view}#{node|link}-{id}           a shape drawn in a view, named in the view's IRI
 * {owner}/{part}[/{key}]            a part of another resource (PartIri); a shape's: {shape}-{part}[-{key}]
 * {ns}graph/…                       the named graphs
 * ```
 *
 * An id is written as it is when it is a plain path segment and percent-encoded otherwise
 * ([IriSegment.pathSegment]).
 *
 * @param vf RDF4J value factory
 * @param base base IRI (e.g. "https://archi.example.org/graph/"), an `https:` or `http:` IRI with no
 *   `#` or `?` ([UriUtil.normalizeBase])
 * @param notation notation slug (e.g. "archimate", "bpmn", "plantuml")
 * @param modelId stable model identifier
 */
class IriMinting(
    private val vf: ValueFactory,
    base: String,
    private val notation: String,
    private val modelId: String
) {
    private val base = UriUtil.normalizeBase(base)

    /** The model namespace, `{base}{notation}/{modelId}/`: every IRI of the model is in it. */
    fun namespace(): String = UriUtil.join(base, "$notation/$modelId/")

    /** The `arch:Model`, `{ns}model`. */
    fun modelIri(): IRI = iri("$notation/$modelId/model")

    /**
     * The model's IRI before DD-41, `{base}{notation}/{modelId}`, which every run aliases to [modelIri]
     * ([ModelIdentity]) so that a consumer holding it still reaches the model.
     */
    fun legacyModelIri(): IRI = iri("$notation/$modelId")
    fun viewsGraphIri(): IRI = iri("$notation/$modelId/${GraphSuffix.VIEWS}")
    fun provenanceGraphIri(): IRI = iri("$notation/$modelId/${GraphSuffix.PROVENANCE}")

    /**
     * The graph holding facts lifted from one input, or the whole model's when [sourcePath] is null.
     *
     * @param sourcePath the input's slug segments from
     *   [ConversionProvenance.Nodes.sourcePath] — `{repo}/{path}`, naming the **file** and carrying no
     *   commit sha, for the reason that method's own documentation gives: a later run replaces this
     *   graph, so keying it on a revision would accumulate one graph per revision in a union. Null keeps
     *   the single per-model graph, which is what a conversion with one input wants: splitting it would
     *   name a graph after the only file there is.
     */
    fun semanticGraphIri(sourcePath: String? = null): IRI =
        if (sourcePath == null) iri("$notation/$modelId/${GraphSuffix.SEMANTIC}")
        else iri("$notation/$modelId/${GraphSuffix.SEMANTIC}/$sourcePath")

    /**
     * The graph holding the **curated** model: the `arch:Model` resource, its metamodel conformance,
     * its folders and their ordering.
     *
     * Separate from the semantic graphs because none of it comes from an input file. Measured on a
     * two-descriptor catalog, 27 of 60 semantic triples were folders, ordering and the model resource —
     * nearly half, attributable to no source. Its own input is the diagram index, which is what it is
     * described as derived from.
     */
    fun modelGraphIri(): IRI = iri("$notation/$modelId/${GraphSuffix.MODEL}")

    /**
     * The path suffixes that name a model's four named graphs, relative to its namespace ([namespace]).
     *
     * Held as constants because two code paths mint them. Every converter but one goes through
     * [IriMinting]; the ArchiMate emitter cannot, because its IRI scheme is configurable
     * (`--path-model`, `--path-element`, …) and does not follow the `{notation}/{modelId}` shape
     * this class hard-codes. It therefore builds the same four suffixes onto its own model IRI, and
     * before these constants existed it did so with its own copy of the string literals — so the
     * graph layout had two definitions that had to be changed in step and nothing said so.
     *
     * @see <a href="https://meta.linked.archi/core#Model">arch:Model</a>
     */
    object GraphSuffix {

        /**
         * Facts lifted from an input: concepts, relationships and the view resources themselves.
         *
         * Partitioned by input where a model has more than one — `graph/semantic/{repo}/{path}` — so
         * "every triple this input produced" is one `GRAPH` clause rather than a join, and so a fact
         * asserted by two inputs is attributable to each. A single-input conversion keeps the bare
         * `graph/semantic`.
         */
        const val SEMANTIC = "graph/semantic"

        /**
         * The curated model: the `arch:Model` resource, metamodel conformance, folders and ordering.
         *
         * Not `semantic`, because none of it is lifted from an input — its input is the diagram index.
         * Keeping it separate is what lets `semantic` be partitioned by source at all: the curated
         * content has no source to be partitioned by.
         */
        const val MODEL = "graph/model"

        /** Presentation only: `archvis:` nodes, links, points, bounds and styles. */
        const val VIEWS = "graph/views"

        /**
         * How the file came to be: `dct:source`, the PROV activity, editorial metadata, status, and each
         * of the graphs above described as a `prov:Bundle`.
         *
         * The run, agent, commit and source nodes are **not** fragments of this graph. They live under
         * `{base}provenance/{kind}/…`, shared across every model and run, and only the statements about
         * them land here. See `ConversionProvenance.Nodes`.
         */
        const val PROVENANCE = "graph/provenance"
    }

    /** An element, `{ns}element/{id}`; a compound id (Backstage's `{kind}/{namespace}/{name}`) keeps its `/`. */
    fun elementIri(id: String): IRI = iri("$notation/$modelId/element/${IriSegment.pathSegments(id)}")

    /** A qualified relationship, `{ns}relationship/{id}`. */
    fun relationshipIri(id: String): IRI = iri("$notation/$modelId/relationship/${IriSegment.pathSegments(id)}")

    /** A view, `{ns}view/{id}`. */
    fun viewIri(viewId: String): IRI = iri("$notation/$modelId/view/${IriSegment.pathSegment(viewId)}")

    /**
     * A node drawn in [view], `{view}#node-{id}`: named in the view, which it never leaves, so that its IRI
     * opens the view's page and scrolls to it. [view] is the view's IRI as it was minted — `{ns}view/{id}`,
     * or the process that is a BPMN collaboration diagram's view.
     *
     * After the `#` everything is joined with `-`, which a Turtle prefixed name holds as it is: with a
     * prefix bound to `{view}#` the node is `mv3ef7da72:node-{id}`, where a `/` would have to be written `\/`.
     */
    fun nodeIri(view: IRI, nodeId: String): IRI = shapeIri(view, "node", nodeId)

    /** A link drawn in [view], `{view}#link-{id}`; see [nodeIri]. */
    fun linkIri(view: IRI, linkId: String): IRI = shapeIri(view, "link", linkId)

    private fun shapeIri(view: IRI, kind: String, id: String): IRI {
        require('#' !in view.stringValue()) { "A view's IRI holds no '#', so a shape can be named in it: ${view.stringValue()}" }
        return vf.createIRI("${view.stringValue()}#$kind-${IriSegment.pathSegment(id)}")
    }

    /**
     * An architecture decision record — `ad:Decision`, from a source that carries ADRs inline.
     *
     * Its own path segment rather than `element/`, even though `ad:Decision` is
     * `rdfs:subClassOf arch:Element`. A decision is a record *about* the architecture, and an author's
     * ADR id (`1`, `0007`, `ADR-042`) is numbered independently of the element ids, so sharing the
     * segment would let ADR `3` and container `3` collide on one IRI.
     *
     * Added for `structurizr2linkedarchi`, whose `!adrs` block holds the records in the workspace.
     * Placed here rather than built in that emitter so the path scheme stays in one place.
     */
    fun decisionIri(decisionId: String): IRI = iri("$notation/$modelId/decision/${IriSegment.pathSegment(decisionId)}")

    /**
     * A stakeholder, `{ns}stakeholder/{key}` — an `arch:Stakeholder`, which a LeanIX subscriber becomes.
     *
     * Its own kind rather than `element/`, though `arch:Stakeholder` is an `arch:Element`, for the reason a
     * decision has one: it is keyed by an email address, an id space of its own beside the fact sheet ids,
     * so the two cannot collide on one IRI (DD-41's kinds table).
     */
    fun stakeholderIri(key: String): IRI = iri("$notation/$modelId/stakeholder/${IriSegment.pathSegment(key)}")

    /**
     * The document holding a decision's rationale — the object of `ad:justificationDocument`.
     *
     * A prose ADR *is* its own recorded rationale: the body an author writes under Context and
     * Consequences is the justification, and `ad:justificationDocument` has range
     * `schema:CreativeWork`, so the content becomes a document beside the decision rather than a bare
     * string on it. That also gives the prose somewhere to carry its media type.
     */
    fun decisionRationaleIri(decisionId: String): IRI = vf.createIRI("${decisionIri(decisionId).stringValue()}/rationale")

    /**
     * One section of authored documentation about [ownerId] — a `!docs` block in Structurizr terms.
     *
     * Addressable rather than a blank node: a documentation section is a thing a reader links to, a
     * generator renders, and a review comments on. It is named by its [file], so that a section added
     * before it does not rename it (DD-41); only a section with no file of its own is named by its
     * [ordinal], its position within its owner.
     */
    fun documentationIri(ownerId: String, file: String?, ordinal: Int): IRI =
        iri("$notation/$modelId/documentation/${IriSegment.pathSegments(ownerId)}/" +
            (file?.let { IriSegment.pathSegment(it) } ?: ordinal.toString()))

    /**
     * A folder, `{notation}/{modelId}/folder/{segments…}`, or, for the two segments alone, the model's
     * root folder, `…/folder/am-root`.
     *
     * The root has a name of its own rather than being `…/folder` itself: that IRI is a prefix of every
     * other folder's, so a reader finding a resource's owner as the nearest enclosing resource (DD-41)
     * would take each folder, and the root's own list entries, for parts of it.
     */
    fun folderIri(vararg segments: String): IRI {
        val prefix = segments.take(2).joinToString("/")
        val suffix = segments.drop(2).joinToString("/")
        return if (suffix.isEmpty()) iri("$prefix/folder/$ROOT_FOLDER") else iri("$prefix/folder/$suffix")
    }

    fun customIri(path: String): IRI = iri(path)

    private fun iri(path: String): IRI = vf.createIRI(UriUtil.join(base, path))

    companion object {
        /** The root folder's id, `{ns}folder/am-root`: see [folderIri]. */
        const val ROOT_FOLDER = "am-root"
    }
}
