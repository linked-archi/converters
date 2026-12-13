package archi.linked.converter.bpmn

import archi.linked.converter.bpmn.extension.BpmnExtensionParser
import archi.linked.converter.bpmn.extension.ExtensionEmitter
import archi.linked.converter.core.extension.ExtensionAssertionEmitter
import archi.linked.converter.core.ArchitectureState
import archi.linked.converter.core.Conformance
import archi.linked.converter.core.ConversionProvenance
import archi.linked.converter.core.GitProvenance
import archi.linked.converter.core.LifecycleState
import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.PartIri
import archi.linked.converter.core.Succession
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.util.ModelBuilder
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.OWL
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.RDFS
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.slf4j.LoggerFactory


/**
 * Emits a named-graph RDF dataset (semantic / views / provenance) from a CMOF-typed [Model]
 * produced by [BpmnXmlToRdfConverter].
 *
 * Design:
 * - The CMOF converter already emits correct rdf:type triples using the v0.2 ontology IRIs.
 * - This emitter wraps those triples into named graphs, adds arch:Element / arch:QualifiedRelationship
 *   dual-typing for consumers without inference, maps BPMNDI to archvis:, and writes provenance.
 * - Subject IRIs are re-minted as model-scoped path IRIs: <base>model/<id>/element/<bpmnId>
 *   and <base>model/<id>/relationship/<bpmnId>, replacing the flat fragment IRIs from the CMOF converter.
 * - bpmn:id can optionally be replaced with skos:notation.
 * - bpmn:name is always kept and, unless switched off, *mirrored* to a language-tagged
 *   skos:prefLabel — never replaced by it. See the CONVERTER CONTRACT published on the
 *   bpmn:name property in the BPMN ontology.
 * - bpmn:sourceRef / bpmn:targetRef are suppressed by default; arch:source / arch:target always emitted.
 * - predicates / qualifiedPredicates from type-mapping drive the direct triple, its rdf:reifies bridge
 *   back to the flow resource, and the qualified relation triple ({source} {qualifiedPred} {relationship}).
 */
class LinkedArchiEmitter(
    private val metaModel: MetaModel,
    /**
     * Reports data the author needs to see, on top of the log.
     *
     * Extension mapping can only warn about what it could not map — an undeclared prefix, an
     * annotation on an element with no id — and those are the author's to fix, not the operator's.
     * A run that logs them to a file nobody reads has told no one, so the command passes a sink
     * that also writes to stderr.
     */
    private val report: (String) -> Unit = {},
) {

    /** Folder position counters per model, so views of one model keep counting up. */
    private val positionsByModel = mutableMapOf<String, MutableMap<IRI, Int>>()

    /**
     * The members each folder of a model has listed, kept beside [positionsByModel]: a folder entry is
     * named after its member, so a member placed again by another view of the model is not listed twice.
     */
    private val membersByModel = mutableMapOf<String, MutableSet<Pair<IRI, IRI>>>()

    /** Models whose child-folder listing has been emitted, so it is not repeated per view. */
    private val foldersListedFor = mutableSetOf<String>()

    /**
     * The BPMN id of each element and relationship the last [emit] published, with its IRI: what a
     * reference from another file of the run is joined to. See [CrossFileReferences].
     */
    var lastEmittedIds: Map<String, IRI> = emptyMap()
        private set

    private val log = LoggerFactory.getLogger(LinkedArchiEmitter::class.java)
    private val vf: ValueFactory = SimpleValueFactory.getInstance()


    /**
     * Returns [value] as a language-tagged literal suitable for `skos:prefLabel`.
     *
     * BPMN names arrive from the CMOF model as plain (`xsd:string`) literals, but
     * `bpmnsh:RequiredNameShape` asserts `sh:datatype rdf:langString`, so an untagged literal
     * does not satisfy it — the failure would surface as a datatype violation rather than a
     * missing label. Values that already carry a language tag are passed through unchanged;
     * non-literals are returned as-is.
     */
    private fun asLangLabel(value: org.eclipse.rdf4j.model.Value, opts: ConversionOptions): org.eclipse.rdf4j.model.Value {
        if (value !is org.eclipse.rdf4j.model.Literal) return value
        return if (value.language.isPresent) value
        else vf.createLiteral(value.stringValue(), opts.labelLanguage)
    }

    fun emit(cmofModel: Model, opts: ConversionOptions): Model {
        val mint = archi.linked.converter.core.IriMinting(vf, opts.baseIri, "bpmn", opts.modelId)
        val ns = opts.nsCore
        val nsVis = opts.nsCoreVis

        // Relationship type keys that `--emit-direct-rel-triples` reached with no predicate to use.
        // Collected across the run and reported once at the end, rather than per relationship.
        val directTriplesWithoutPredicate = linkedSetOf<String>()

        val archElement              = vf.createIRI(opts.typeMapping.vocabIri("arch:Element",              ns + "Element"))
        val archDiagram              = vf.createIRI(opts.typeMapping.vocabIri("arch:Diagram",               ns + "Diagram"))
        val archView                 = vf.createIRI(opts.typeMapping.vocabIri("arch:View",                  ns + "View"))
        val archModel                = vf.createIRI(opts.typeMapping.vocabIri("arch:Model",                 ns + "Model"))
        val archQualifiedRelationship = vf.createIRI(opts.typeMapping.vocabIri("arch:QualifiedRelationship", ns + "QualifiedRelationship"))
        val archModelConcept         = vf.createIRI(opts.typeMapping.vocabIri("arch:ModelConcept",         ns + "ModelConcept"))
        val archInModel          = vf.createIRI(opts.typeMapping.vocabIri("arch:inModel",          ns + "inModel"))
        val archInView               = vf.createIRI(opts.typeMapping.vocabIri("arch:inView",               ns + "inView"))
        val archHasQualifiedRelationship = vf.createIRI(
            opts.typeMapping.vocabIri("arch:hasQualifiedRelationship", ns + "hasQualifiedRelationship")
        )
        // `rdf:reifies`, not overridable: it is a W3C term, so a `vocab:` override would only be a way
        // to write a different predicate under an RDF 1.2 name and mean something else by it.
        val rdfReifies               = vf.createIRI(RDF.NAMESPACE, "reifies")
        val archViewConformsToViewpoint = vf.createIRI(
            opts.typeMapping.vocabIri("arch:viewConformsToViewpoint", ns + "viewConformsToViewpoint")
        )
        val archModelConformsToMetamodel = vf.createIRI(
            opts.typeMapping.vocabIri("arch:modelConformsToMetamodel", ns + "modelConformsToMetamodel")
        )
        val archRelSource            = vf.createIRI(opts.typeMapping.vocabIri("arch:source",               ns + "source"))
        val archRelTarget            = vf.createIRI(opts.typeMapping.vocabIri("arch:target",               ns + "target"))
        val archvisArchNode          = vf.createIRI(opts.typeMapping.vocabIri("archvis:ArchNode",           nsVis + "ArchNode"))
        // A label is a Node but not an ArchNode: `archvis:ArchNode` is the domain of
        // `archvis:archElement`, so it means "this shape depicts that model element", and a label depicts
        // nothing — it is where its owner's text sits. `archvis:LabelNode` is the class for exactly that,
        // and `archvis:label` is how its owner points at it.
        val archvisLabelNode         = vf.createIRI(opts.typeMapping.vocabIri("archvis:LabelNode",          nsVis + "LabelNode"))
        val archvisLabel             = vf.createIRI(opts.typeMapping.vocabIri("archvis:label",              nsVis + "label"))
        val archvisLink              = vf.createIRI(opts.typeMapping.vocabIri("archvis:Link",               nsVis + "Link"))
        val archvisArchElement       = vf.createIRI(opts.typeMapping.vocabIri("archvis:archElement",        nsVis + "archElement"))
        val archvisArchRelationship  = vf.createIRI(opts.typeMapping.vocabIri("archvis:archRelationship",   nsVis + "archRelationship"))
        val archvisSource            = vf.createIRI(opts.typeMapping.vocabIri("archvis:source",             nsVis + "source"))
        val archvisTarget            = vf.createIRI(opts.typeMapping.vocabIri("archvis:target",             nsVis + "target"))
        val archvisBoundsX           = vf.createIRI(opts.typeMapping.vocabIri("archvis:bounds-x",          nsVis + "bounds-x"))
        val archvisBoundsY           = vf.createIRI(opts.typeMapping.vocabIri("archvis:bounds-y",          nsVis + "bounds-y"))
        val archvisBoundsW           = vf.createIRI(opts.typeMapping.vocabIri("archvis:bounds-w",          nsVis + "bounds-w"))
        val archvisBoundsH           = vf.createIRI(opts.typeMapping.vocabIri("archvis:bounds-h",          nsVis + "bounds-h"))
        val archvisPoints            = vf.createIRI(opts.typeMapping.vocabIri("archvis:points",            nsVis + "points"))
        val archvisPointList         = vf.createIRI(opts.typeMapping.vocabIri("archvis:pointList",         nsVis + "pointList"))
        val archvisPointListPoint    = vf.createIRI(opts.typeMapping.vocabIri("archvis:pointListPoint",    nsVis + "pointListPoint"))
        val archvisPointX            = vf.createIRI(opts.typeMapping.vocabIri("archvis:point-x",           nsVis + "point-x"))
        val archvisPointY            = vf.createIRI(opts.typeMapping.vocabIri("archvis:point-y",           nsVis + "point-y"))

        val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
        val dctSource   = vf.createIRI("http://purl.org/dc/terms/source")

        val bpmnId        = vf.createIRI(MetaModel.BPMN_BASE, "id")
        val bpmnName      = vf.createIRI(MetaModel.BPMN_BASE, "name")
        val bpmnSourceRef = vf.createIRI(MetaModel.BPMN_BASE, "sourceRef")
        val bpmnTargetRef = vf.createIRI(MetaModel.BPMN_BASE, "targetRef")

        val gSemantic = mint.semanticGraphIri()
        val gModel = mint.modelGraphIri()
        val gViews    = mint.viewsGraphIri()
        val gProv     = mint.provenanceGraphIri()
        val modelIri  = mint.modelIri()
        val shapes    = archi.linked.converter.core.ShapeRegistry()

        val mb = ModelBuilder()
        mb.setNamespace("arch",   ns)
        mb.setNamespace("archvis", nsVis)
        mb.setNamespace("bpmn",   MetaModel.BPMN_BASE)
        mb.setNamespace("bpmndi", MetaModel.BPMNDI_BASE)
        mb.setNamespace("bpmnvp", opts.nsBpmnViewpoints)
        mb.setNamespace("vann",   archi.linked.converter.core.ModelIdentity.VANN)
        mb.setNamespace("di",     MetaModel.DI_BASE)
        mb.setNamespace("dc",     MetaModel.DC_BASE)
        mb.setNamespace("infra",  MetaModel.INFRA_BASE)
        mb.setNamespace("rdf",    RDF.NAMESPACE)
        mb.setNamespace("rdfs",   RDFS.NAMESPACE)
        mb.setNamespace("skos",   SKOS.NAMESPACE)
        mb.setNamespace("dct",    "http://purl.org/dc/terms/")
        mb.setNamespace("adms",   LifecycleState.ADMS_NAMESPACE)
        mb.setNamespace("schema", "https://schema.org/")
        // Registered whether or not provenance is switched on: without it every PROV term is
        // written as a full IRI, which is the difference between a readable provenance graph and
        // an unreadable one.
        mb.setNamespace("prov",   PROV.NAMESPACE)
        opts.typeMapping.namespaces.forEach { (prefix, uri) -> mb.setNamespace(prefix, uri) }

        // ---- Build IRI remap table: old fragment IRI -> new model-scoped path IRI
        // The CMOF converter mints <baseIri>#<bpmnId>. We re-mint as model/<id>/element/<bpmnId>
        // or model/<id>/relationship/<bpmnId> based on type.
        val bpmndiSubjects = cmofModel.subjects()
            .filter { s -> s is IRI && isBpmnDiSubject(cmofModel, s) }
            .toSet()

        val semanticSubjects = cmofModel.subjects()
            .filterIsInstance<IRI>()
            .filter { it !in bpmndiSubjects }
            .toList()

        // ---- Build unified IRI remap table covering both semantic and DI subjects.
        // The CMOF converter mints fragment IRIs (<base>#<id>). We re-mint all of them
        // as model-scoped path IRIs to avoid invalid /#-style IRIs.

        val remap = mutableMapOf<IRI, IRI>()

        // BPMN id -> the IRI this file emitted for it. Extension data is authored against the id
        // in the source file, so this is what turns an annotation into a subject.
        val iriByBpmnId = mutableMapOf<String, IRI>()

        // Semantic subjects: element or relationship path IRIs
        semanticSubjects.forEach { subj ->
            val rawId = cmofModel.filter(subj, bpmnId, null).objects().firstOrNull()?.stringValue()
                ?: subj.localName  // fallback: extract from fragment IRI (e.g. _gen_uuid)
            val types = cmofModel.filter(subj, RDF.TYPE, null).objects().filterIsInstance<IRI>()
            val isRel = types.any { metaModel.relationshipEnds(it.localName) != null }
            remap[subj] = (if (isRel) mint.relationshipIri(rawId) else mint.elementIri(rawId))
                .also { iriByBpmnId[rawId] = it }
        }
        lastEmittedIds = iriByBpmnId.toMap()

        // DI subjects: view, node, and link path IRIs
        val bpmndiPlane = vf.createIRI(MetaModel.BPMNDI_BASE, "plane")
        val diPlaneElement = vf.createIRI(MetaModel.DI_BASE, "planeElement")
        val diLabel = vf.createIRI(MetaModel.BPMNDI_BASE, "label")
        val diSubjToDiagramIri = mutableMapOf<IRI, IRI>() // shape/edge/label old IRI -> new diagram IRI (for archvis:view)

        /**
         * A `BPMNLabel`'s old IRI → the old IRI of the shape or edge that owns it.
         *
         * A label has no identity of its own: it is where its owner's text is drawn. So the graph has to
         * say whose label it is, which `archvis:label` does — domain `DiagElement`, range `LabelNode` — and this
         * is what remembers the pairing, since the emission loop visits subjects independently and cannot
         * otherwise see the containment it came from.
         */
        val diLabelParent = mutableMapOf<IRI, IRI>()

        val bpmnParticipants = vf.createIRI(MetaModel.BPMN_BASE, "participants")
        val bpmnProcessRef   = vf.createIRI(MetaModel.BPMN_BASE, "processRef")

        /** View IRI → the viewpoint it conforms to, resolved below while its plane is in hand. */
        val viewpointByView = mutableMapOf<IRI, IRI>()

        // BPMNDiagram raw IRI → remapped Process IRI (the semantic view identity)

        val diagramSubjects = bpmndiSubjects.filterIsInstance<IRI>().filter { s ->
            cmofModel.filter(s, RDF.TYPE, null).objects().filterIsInstance<IRI>().any { it.localName == "BPMNDiagram" }
        }
        for (diagramSubj in diagramSubjects) {
            // An index view id is a deliberate, published name for this diagram, so it wins over
            // both the file's own BPMNDiagram id and the process remap below.
            val indexViewId = opts.metadata?.viewId
            val diagramBpmnId = indexViewId ?: diagramSubj.localName

            // Resolve Process IRI: BPMNDiagram → bpmndi:plane → BPMNPlane → bpmndi:bpmnElement → Collaboration
            //   → bpmn:participants → Participant → bpmn:processRef → Process
            val bpmndiPlaneElem = vf.createIRI(MetaModel.BPMNDI_BASE, "bpmnElement")
            // What the plane depicts. Read once and used twice: for the Process resolution below, and
            // for the diagram's kind — a plane over a Collaboration is a collaboration diagram, one
            // over a Process is a process flow. Nothing else in the file says which.
            val planeElement = cmofModel.filter(diagramSubj, bpmndiPlane, null).objects().filterIsInstance<IRI>().firstOrNull()
                ?.let { plane -> cmofModel.filter(plane, bpmndiPlaneElem, null).objects().filterIsInstance<IRI>().firstOrNull() }
            val processIri = planeElement
                ?.let { collab ->
                    cmofModel.filter(collab, bpmnParticipants, null).objects().filterIsInstance<IRI>()
                        .firstNotNullOfOrNull { part ->
                            // Only a process of this file: one a participant names in an imported file
                            // keeps its own IRI there, and is not this diagram's view.
                            cmofModel.filter(part, bpmnProcessRef, null).objects().filterIsInstance<IRI>()
                                .firstNotNullOfOrNull { proc -> remap[proc] }
                        }
                }

            // Without an index view id the Process IS the view, so the BPMNDiagram is remapped
            // onto the Process IRI. With one, the view is its own resource under /view/{id}:
            // a named view must keep its identity even when it happens to depict one process.
            val viewIri = if (indexViewId != null) mint.viewIri(indexViewId) else processIri ?: mint.viewIri(diagramBpmnId)
            remap[diagramSubj] = viewIri

            // Which BPMN viewpoint this diagram conforms to, from the type of the thing its plane
            // depicts. Recorded here rather than at emission because this is where the plane is
            // already in hand; the view typing below only has the remapped subject. See ADR 0006.
            bpmnViewpointIri(
                planeElementTypes = planeElement
                    ?.let { cmofModel.filter(it, RDF.TYPE, null).objects().filterIsInstance<IRI>().map { t -> t.localName } }
                    .orEmpty(),
                ns = opts.nsBpmnViewpoints,
            )?.let { viewpointByView[viewIri] = vf.createIRI(it) }

            val planeSubjs = cmofModel.filter(diagramSubj, bpmndiPlane, null).objects().filterIsInstance<IRI>()
            for (planeSubj in planeSubjs) {
                remap[planeSubj] = viewIri
                val childSubjs = cmofModel.filter(planeSubj, diPlaneElement, null).objects().filterIsInstance<IRI>()
                for (childSubj in childSubjs) {
                    val childTypes = cmofModel.filter(childSubj, RDF.TYPE, null).objects().filterIsInstance<IRI>()
                    val childBpmnId = childSubj.localName
                    val isEdge = childTypes.any { it.localName == "BPMNEdge" }
                    // In the view's IRI, whichever it is — the index's view, the process that is a
                    // collaboration diagram's view, or the diagram's own (DD-41). A file's shape ids
                    // are unique, so two shapes of one view never get one IRI; the registry says so
                    // if a file ever breaks that.
                    val newChildIri = if (isEdge) mint.linkIri(viewIri, childBpmnId)
                                      else mint.nodeIri(viewIri, childBpmnId)
                    shapes.claim(newChildIri, childBpmnId)
                    remap[childSubj] = newChildIri
                    diSubjToDiagramIri[childSubj] = diagramSubj

                    // A shape or edge can own a BPMNLabel, and that label is **not** a planeElement —
                    // `BPMNShape-label` and `BPMNEdge-label` are composite properties of the shape and
                    // the edge (BPMNDI.cmof), so the label hangs one level below this loop.
                    //
                    // Nothing reached it, and the consequences compounded. Missing from `remap`, a label
                    // kept its raw parse-time IRI — `{base}#Label_Start`, outside the model namespace
                    // altogether, and the only such IRI the converter produced. Missing from
                    // `diSubjToDiagramIri`, it had no `archvis:view`, which is what the self-check
                    // reported: 447 incomplete nodes across 20 diagrams, every one a label.
                    //
                    // Both carriers are walked because they are separate properties in the metamodel; a
                    // fix that handled only shapes would have left every edge label broken.
                    //
                    // The label is a part of its shape or edge, `{node}-label` or `{link}-label`
                    // (DD-41): it has no life outside its owner, and an owner has at most one.
                    for (labelSubj in cmofModel.filter(childSubj, diLabel, null).objects().filterIsInstance<IRI>()) {
                        remap[labelSubj] = PartIri.label(newChildIri)
                        diSubjToDiagramIri[labelSubj] = diagramSubj
                        diLabelParent[labelSubj] = childSubj
                    }
                }
            }
        }

        fun remap(v: Value): Value = if (v is IRI) remap.getOrDefault(v, v) else v
        fun remapIri(iri: IRI): IRI = remap.getOrDefault(iri, iri)

        if (opts.emitOntologyImports) {
            mb.namedGraph(gSemantic).subject(modelIri)
                .add(RDF.TYPE, OWL.ONTOLOGY)
                .add(OWL.IMPORTS, vf.createIRI(MetaModel.SUITE_IRI))
        }

        // ---- Folder structure
        val folders = FolderStructure(opts.baseIri, opts)
        // Several files can be views of one model, and each is emitted separately. Continue the
        // folder position counters for that model, or every file would restart at 1 and the
        // model's folders would hold several members claiming the same schema:position.
        positionsByModel[opts.modelId]?.let { folders.memberPositions.putAll(it) }
        val archFolder = vf.createIRI(opts.nsCore + "Folder")
        val schemaName = vf.createIRI("https://schema.org/name")
        val schemaItemListElement = vf.createIRI("https://schema.org/itemListElement")
        val schemaListItem = vf.createIRI("https://schema.org/ListItem")
        val schemaPosition = vf.createIRI("https://schema.org/position")
        val schemaItem = vf.createIRI("https://schema.org/item")
        // The child-folder listing describes the model, not the file, so it is emitted once per
        // model. Its list items are named after the child they list (PartIri), so a second view of
        // the same model would write the same triples again; it is still emitted once, which keeps
        // each view's output free of a listing that view did not add. The folder triples themselves
        // are keyed by IRI and collapse.
        val listChildFolders = foldersListedFor.add(opts.modelId)
        for (f in folders.allFolders) {
            mb.namedGraph(gModel).subject(f.iri)
                .add(RDF.TYPE, archFolder)
                .add(schemaName, vf.createLiteral(f.name))
                .add(dctIsPartOf, f.parentIri ?: modelIri)
            if (!listChildFolders) continue
            // Emit schema:itemListElement for child folders
            f.children.forEachIndexed { i, child ->
                val li = PartIri.listItem(f.iri, child.iri)
                mb.namedGraph(gModel).subject(f.iri).add(schemaItemListElement, li)
                mb.namedGraph(gModel).subject(li)
                    .add(RDF.TYPE, schemaListItem)
                    .add(schemaPosition, vf.createLiteral(i + 1))
                    .add(schemaItem, child.iri)
            }
        }

        // Helper to emit a schema:itemListElement entry for a member in its folder — once per folder:
        // the entry is named after its member (PartIri), so placing the member again, from another
        // view of the model, would give the one entry a second schema:position.
        val listedMembers = membersByModel.getOrPut(opts.modelId) { mutableSetOf() }
        fun emitFolderMember(folderIri: IRI, memberIri: IRI) {
            if (!listedMembers.add(folderIri to memberIri)) {
                mb.namedGraph(gModel).subject(memberIri).add(dctIsPartOf, folderIri)
                return
            }
            val pos = folders.nextPosition(folderIri)
            val li = PartIri.listItem(folderIri, memberIri)
            mb.namedGraph(gModel).subject(folderIri).add(schemaItemListElement, li)
            mb.namedGraph(gModel).subject(li)
                .add(RDF.TYPE, schemaListItem)
                .add(schemaPosition, vf.createLiteral(pos))
                .add(schemaItem, memberIri)
            mb.namedGraph(gModel).subject(memberIri).add(dctIsPartOf, folderIri)
        }

        // One DOM for everything the CMOF parse skipped: the file's own dc:/dcterms: metadata,
        // read further down, and the foreign extension data mapped straight after this loop.
        val document = parseDom(opts.inputFile)

        // Subjects that received `arch:ModelConcept` in this run, by remapped IRI.
        //
        // The DI loop below asserts `arch:inView` on the concept a shape depicts, and that property
        // declares `rdfs:domain arch:ModelConcept`. Whether a given subject carries that type depends
        // on `--dual-typing` and, for elements, on not being a document container — so the DI loop
        // cannot infer it and must be told. Recording it here is cheaper and more honest than
        // re-deriving the same two conditions from the raw model a second time.
        val dualTypedConcepts = mutableSetOf<IRI>()

        // ---- Semantic subjects
        semanticSubjects.forEach { subj ->
            val mappedSubj = remapIri(subj)
            val types = cmofModel.filter(subj, RDF.TYPE, null).objects()
                .filterIsInstance<IRI>().toList()

            // The predicates holding its ends, when it is a relationship: `sourceRef`/`targetRef`,
            // or `sources`/`targets` on a BPMN Relationship. Exactly one of each by now — the parse
            // dropped any relationship that had other than that.
            val ends = types.firstNotNullOfOrNull { metaModel.relationshipEnds(it.localName) }
                ?.let { (s, t) -> vf.createIRI(MetaModel.BPMN_BASE, s) to vf.createIRI(MetaModel.BPMN_BASE, t) }
            val isBpmnRelationship = ends != null
            val endSource = ends?.first ?: bpmnSourceRef
            val endTarget = ends?.second ?: bpmnTargetRef

            // Serialization containers (bpmn:definitions and its imports) describe the
            // document, not the architecture. They keep their BPMN infrastructure types
            // but are not dual-typed as arch:Element / arch:ModelConcept, which would
            // otherwise oblige them to carry architectural metadata such as a label.
            val isDocumentContainer = types.any { it.stringValue() in DOCUMENT_CONTAINER_TYPES }

            val typeKey = types.firstOrNull()?.localName?.replaceFirstChar { it.lowercaseChar() }
            val mappedType = if (isBpmnRelationship)
                typeKey?.let { opts.typeMapping.relationshipClassIriOrNull(it) }?.let { vf.createIRI(it) }
            else
                typeKey?.let { opts.typeMapping.elementClassIriOrNull(it) }?.let { vf.createIRI(it) }

            cmofModel.filter(subj, null, null).forEach { stmt ->
                val obj = remap(stmt.`object`)
                when {
                    stmt.predicate == RDF.TYPE && mappedType != null ->
                        mb.namedGraph(gSemantic).subject(mappedSubj).add(RDF.TYPE, mappedType)
                    // The file's own id for the element, said in the shared term in place of bpmn:id (ADR 0012).
                    stmt.predicate == bpmnId && opts.emitIdentifiers ->
                        mb.namedGraph(gSemantic).subject(mappedSubj).add(DCTERMS.IDENTIFIER, obj)
                    stmt.predicate == bpmnId && !opts.emitIdentifiers ->
                        mb.namedGraph(gSemantic).subject(mappedSubj).add(stmt.predicate, obj)
                    // Both predicates, per the CONVERTER CONTRACT published on bpmn:name: the
                    // source attribute verbatim, and a language-tagged skos:prefLabel mirroring
                    // it. They are not redundant. bpmn:name is the round-trip record and the only
                    // name-bearing property on the BPMN classes that are not architecture elements;
                    // skos:prefLabel is the canonical label every Linked.Archi consumer reads, and
                    // the only one bpmnsh:RequiredNameShape accepts.
                    stmt.predicate == bpmnName -> {
                        mb.namedGraph(gSemantic).subject(mappedSubj).add(stmt.predicate, obj)
                        if (opts.emitSkosLabels)
                            mb.namedGraph(gSemantic).subject(mappedSubj).add(SKOS.PREF_LABEL, asLangLabel(obj, opts))
                    }
                    (stmt.predicate == endSource || stmt.predicate == endTarget) && !opts.emitBpmnSourceTarget ->
                        return@forEach
                    else ->
                        mb.namedGraph(gSemantic).subject(mappedSubj).add(stmt.predicate, obj)
                }
            }

            // Assign to the Elements or the Relationships folder
            val folderIri =
                if (isBpmnRelationship) folders.relationshipsFolder else folders.elementsFolder
            emitFolderMember(folderIri, mappedSubj)

            if (isBpmnRelationship) {
                if (opts.dualTyping) {
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(RDF.TYPE, archQualifiedRelationship)
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(RDF.TYPE, archModelConcept)
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(archInModel, modelIri)
                    dualTypedConcepts.add(mappedSubj)
                }
                cmofModel.filter(subj, endSource, null).objects().filterIsInstance<IRI>().forEach { src ->
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(archRelSource, remapIri(src))
                }
                cmofModel.filter(subj, endTarget, null).objects().filterIsInstance<IRI>().forEach { tgt ->
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(archRelTarget, remapIri(tgt))
                }
                // The forms `bpmn/onto` publishes for the class the resource keeps. A type mapping that
                // retypes it to another vocabulary's class names that vocabulary's predicates too:
                // there is no published form this converter is entitled to guess at.
                val published = (mappedType ?: types.firstOrNull())
                    ?.takeIf { it.namespace == MetaModel.BPMN_BASE }
                    ?.let { MetaModel.PUBLISHED_FORMS[it.localName] }
                // `predicates:` where the operator declared one, else the published form. A type that
                // reaches neither — a BPMN Relationship, or a flow retyped without a predicate — is
                // noted rather than silently skipped: see `directTriplesWithoutPredicate` below.
                val pred = typeKey?.let { opts.typeMapping.predicateIri(it) }?.let { vf.createIRI(it) }
                    ?: published?.let { vf.createIRI(MetaModel.BPMN_BASE, it.first) }
                if (pred == null && opts.emitDirectRelationshipTriples) {
                    typeKey?.let { directTriplesWithoutPredicate += it }
                }
                if (pred != null && opts.emitDirectRelationshipTriples) {
                    cmofModel.filter(subj, endSource, null).objects().filterIsInstance<IRI>().forEach { src ->
                        cmofModel.filter(subj, endTarget, null).objects().filterIsInstance<IRI>().forEach { tgt ->
                            val srcIri = remapIri(src)
                            val tgtIri = remapIri(tgt)
                            mb.namedGraph(gSemantic).subject(srcIri).add(pred, tgtIri)
                            // RDF 1.2 bridge from the flow resource back to the triple it qualifies,
                            // as ArchiMate and LeanIX emit it. This replaces `arch:relPredicate`,
                            // which core does not publish: its historyNote on QualifiedRelationship
                            // records the rdf:Statement design behind that name being dropped.
                            mb.namedGraph(gSemantic).subject(mappedSubj)
                                .add(rdfReifies, vf.createTripleTerm(srcIri, pred, tgtIri))
                        }
                    }
                }
                // `qualifiedPredicates:` where the operator declared one, else the qualified property
                // `bpmn/onto` publishes, else `arch:hasQualifiedRelationship`. Core names that as the
                // fallback for a type the metamodel maps no specific predicate for, and without one the
                // resource is unreachable from its own endpoints: `arch:source` points out of it and
                // nothing points in. The fallback is gated on `dualTyping` because its declared domain
                // is `arch:ModelConcept`, which is the type that flag decides whether to assert.
                val qualPred = typeKey?.let { opts.typeMapping.qualifiedPredicateIri(it) }?.let { vf.createIRI(it) }
                    ?: published?.let { vf.createIRI(MetaModel.BPMN_BASE, it.second) }
                    ?: archHasQualifiedRelationship.takeIf { opts.dualTyping }
                if (qualPred != null) {
                    cmofModel.filter(subj, endSource, null).objects().filterIsInstance<IRI>().forEach { src ->
                        mb.namedGraph(gSemantic).subject(remapIri(src)).add(qualPred, mappedSubj)
                    }
                }
            } else {
                if (opts.dualTyping && !isDocumentContainer) {
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(RDF.TYPE, archElement)
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(RDF.TYPE, archModelConcept)
                    mb.namedGraph(gSemantic).subject(mappedSubj).add(archInModel, modelIri)
                    dualTypedConcepts.add(mappedSubj)
                }
            }
        }

        // ---- Extension data: foreign children of bpmn:extensionElements, on the elements they
        // annotate. Off by default because a BPMN file authored in a tool is usually full of that
        // tool's own extension elements, and turning them into triples unasked would change the
        // graph of every existing model.
        // ---- Architecture state ----
        // Ungated, unlike extension data: which reality a diagram describes is a property of the
        // diagram, like its status. Index-only here — a .bpmn has nowhere to declare it. In the
        // semantic graph, matching the generic annotation route so the predicate never lands in two
        // graphs depending on how it was written.
        opts.metadata?.let { meta ->
            val archStatePred = vf.createIRI(ns + ArchitectureState.PROPERTY_LOCAL_NAME)
            // The index-named view, the same subject provenance uses. Without one there is no view
            // to describe, so the model carries it, as the flat schema does for every field.
            val viewSubject = meta.viewId?.let { mint.viewIri(it) } ?: modelIri
            meta.architectureState?.let { state ->
                mb.namedGraph(gSemantic).subject(viewSubject)
                    .add(archStatePred, vf.createIRI(state.iri(ns)))
            }
            meta.modelArchitectureState?.let { state ->
                mb.namedGraph(gSemantic).subject(modelIri)
                    .add(archStatePred, vf.createIRI(state.iri(ns)))
            }
        }

        if (opts.emitExtensionData) {
            emitExtensionData(document, opts, gSemantic, iriByBpmnId, mb)
            emitSubjectAssertions(opts, gSemantic, modelIri, mint, mb)
        }

        // ---- Views graph: BPMNDI subjects mapped to archvis:
        if (opts.includeDi) {
            val dcBoundsType = vf.createIRI(MetaModel.DC_BASE, "Bounds")
            val dcPointType  = vf.createIRI(MetaModel.DC_BASE, "Point")
            val diBounds     = vf.createIRI(MetaModel.DI_BASE, "bounds")
            val diWaypoint   = vf.createIRI(MetaModel.DI_BASE, "waypoint")
            val rawGeometrySubjects = if (!opts.emitRawDiGeometry) {
                bpmndiSubjects.filterIsInstance<IRI>().filter { s ->
                    cmofModel.filter(s, RDF.TYPE, null).objects().filterIsInstance<IRI>().any {
                        it == dcBoundsType || it == dcPointType
                    }
                }.toSet()
            } else emptySet()

            val bpmnElement   = vf.createIRI(MetaModel.BPMNDI_BASE, "bpmnElement")
            val sourceElement = vf.createIRI(MetaModel.BPMNDI_BASE, "sourceElement")
            val targetElement = vf.createIRI(MetaModel.BPMNDI_BASE, "targetElement")
            val archvisView   = vf.createIRI(opts.nsCoreVis + "view")

            // Build a reverse lookup: raw semantic element IRI → new view-node IRI.
            // Used to derive archvis:source / archvis:target for BPMNEdge elements that
            // do not carry sourceElement / targetElement attributes (which is the common
            // case for files exported by Camunda and most other BPMN tools).
            //
            // Strategy: for each BPMNShape, read its bpmnElement attribute (which points
            // at a raw semantic IRI like base#Activity_1) and map it to the re-minted
            // view-node IRI.  Then for a BPMNEdge without sourceElement/targetElement,
            // follow: bpmnElement → semantic relationship → its sourceRef / targetRef
            // → look up the corresponding view-node IRI in this map.
            val semanticElemToViewNode = mutableMapOf<IRI, IRI>()
            bpmndiSubjects.filterIsInstance<IRI>().forEach { shapeSubj ->
                val isShape = cmofModel.filter(shapeSubj, RDF.TYPE, null).objects()
                    .filterIsInstance<IRI>().any { it.localName == "BPMNShape" }
                if (isShape) {
                    cmofModel.filter(shapeSubj, bpmnElement, null).objects().filterIsInstance<IRI>().forEach { semElem ->
                        semanticElemToViewNode[semElem] = remapIri(shapeSubj)
                    }
                }
            }

            bpmndiSubjects.filterIsInstance<IRI>()
                .filter { it !in rawGeometrySubjects }
                .forEach { subj ->
                val mappedSubj = remapIri(subj)
                val types = cmofModel.filter(subj, RDF.TYPE, null).objects().filterIsInstance<IRI>().toList()

                // Which graph this DI subject's own attributes belong in.
                //
                // A `BPMNDiagram` *is* the view resource, and so is the `BPMNPlane` that remaps onto
                // the same view IRI (see `remap[planeSubj] = viewIri` above). Their id and name are
                // facts about the diagram as a model concept, so they belong beside the `arch:View`
                // type that the `isBpmnDiagram` branch below already emits into the semantic graph.
                // Everything else reaching this loop is a shape, an edge or a label — geometry,
                // which stays in the views graph.
                //
                // Routing the whole loop into `gViews` split the view resource across both graphs:
                // its type, viewpoint and `dct:isPartOf` the model in semantic, its `skos:notation`
                // and `skos:prefLabel` in views. Neither graph then described the diagram on its
                // own, so a semantic-only query found a typed view with no name, and a consumer
                // dropping the views graph to shed geometry lost the diagram's label with it.
                val isViewResource = types.any { it.localName == "BPMNDiagram" || it.localName == "BPMNPlane" }
                val gAttrs = if (isViewResource) gSemantic else gViews

                cmofModel.filter(subj, null, null).forEach { stmt ->
                    if (!opts.emitRawDiGeometry && (stmt.predicate == diBounds || stmt.predicate == diWaypoint))
                        return@forEach
                    val pred = stmt.predicate
                    when (pred.localName) {
                        "id" -> if (opts.emitIdentifiers)
                            mb.namedGraph(gAttrs).subject(mappedSubj).add(DCTERMS.IDENTIFIER, remap(stmt.`object`))
                        else
                            mb.namedGraph(gAttrs).subject(mappedSubj).add(pred, remap(stmt.`object`))
                        // Both, for the same reason as the semantic graph above.
                        "name" -> {
                            mb.namedGraph(gAttrs).subject(mappedSubj).add(pred, remap(stmt.`object`))
                            if (opts.emitSkosLabels)
                                mb.namedGraph(gAttrs).subject(mappedSubj)
                                    .add(SKOS.PREF_LABEL, asLangLabel(remap(stmt.`object`), opts))
                        }
                        else -> mb.namedGraph(gAttrs).subject(mappedSubj).add(pred, remap(stmt.`object`))
                    }
                }
                val isBpmnDiagram = types.any { it.localName == "BPMNDiagram" }
                val isBpmnShape   = types.any { it.localName == "BPMNShape" }
                val isBpmnEdge    = types.any { it.localName == "BPMNEdge" }
                val isBpmnLabel   = types.any { it.localName == "BPMNLabel" }

                // The view IRI for nodes/links is the remapped diagram subject (= Process IRI)
                val viewIri = diSubjToDiagramIri[subj]?.let { remapIri(it) }

                fun emitBounds(target: IRI) {
                    cmofModel.filter(subj, null, null)
                        .filter { it.`object` is IRI && cmofModel.contains(it.`object` as IRI, RDF.TYPE, dcBoundsType) }
                        .forEach { boundsStmt ->
                            val boundsNode = boundsStmt.`object` as IRI
                            fun lit(prop: String) = cmofModel.filter(boundsNode, vf.createIRI(MetaModel.DC_BASE, prop), null)
                                .objects().firstOrNull()
                            lit("x")?.let      { mb.namedGraph(gViews).subject(target).add(archvisBoundsX, it) }
                            lit("y")?.let      { mb.namedGraph(gViews).subject(target).add(archvisBoundsY, it) }
                            lit("width")?.let  { mb.namedGraph(gViews).subject(target).add(archvisBoundsW, it) }
                            lit("height")?.let { mb.namedGraph(gViews).subject(target).add(archvisBoundsH, it) }
                        }
                }

                when {
                    isBpmnDiagram -> {
                        // mappedSubj is the view: the Process IRI, or /view/{id} when the index
                        // named the view. arch:View is the ontology's class for a diagram
                        // surface; arch:Diagram stays alongside it so existing queries match.
                        mb.namedGraph(gSemantic).subject(mappedSubj)
                            .add(RDF.TYPE, archView)
                            .add(RDF.TYPE, archDiagram)
                            .add(archInModel, modelIri)
                            .add(dctIsPartOf, modelIri)
                        viewpointByView[mappedSubj]?.let { viewpoint ->
                            mb.namedGraph(gSemantic).subject(mappedSubj)
                                .add(archViewConformsToViewpoint, viewpoint)
                        }

                        // The Views folder lists the views, and nothing else.
                        //
                        // This used to run for every DI subject, which put all 24 shapes, edges and
                        // labels of a two-diagram file into the folder alongside the two diagrams —
                        // a folder tree that no longer mirrored the model's organisation. ArchiMate,
                        // which has a real folder tree to reproduce, files only elements,
                        // relationships and views; geometry is reached through `archvis:view`
                        // instead. It also ran twice per view, because a `BPMNDiagram` and the
                        // `BPMNPlane` beneath it both remap onto the same view IRI, so each view was
                        // filed twice under two different `schema:position` values.
                        //
                        // Both halves land in the semantic graph, where the folder tree lives: the
                        // `dct:isPartOf` here and the reciprocal `schema:itemListElement` that
                        // `emitFolderMember` writes. Previously the first went to `gViews` and the
                        // second to `gSemantic`, so neither graph held the whole containment.
                        emitFolderMember(folders.viewsFolder, mappedSubj)
                    }
                    isBpmnShape -> {
                        mb.namedGraph(gViews).subject(mappedSubj).add(RDF.TYPE, archvisArchNode)
                        viewIri?.let { mb.namedGraph(gViews).subject(mappedSubj).add(archvisView, it) }
                        cmofModel.filter(subj, bpmnElement, null).objects().filterIsInstance<IRI>().forEach { ref ->
                            val refIri = remapIri(ref)
                            mb.namedGraph(gViews).subject(mappedSubj).add(archvisArchElement, refIri)
                            // The same membership as a semantic statement, on the depicted element
                            // rather than on the shape, and in gSemantic rather than gViews. BPMN is
                            // the one notation here with full authored geometry, so `no-geometry` and
                            // `no-views` are both meaningful publications of it — and both would
                            // otherwise lose "which diagram shows this task". See DD-30.
                            //
                            // Only for a concept this run typed arch:ModelConcept, which is what
                            // dualTypedConcepts records: arch:inView declares that domain, and a
                            // shape may depict a document container, or the run may have --dual-typing
                            // off entirely. archvis:archElement above makes no typing claim, so it is
                            // emitted either way.
                            if (viewIri != null && refIri in dualTypedConcepts) {
                                mb.namedGraph(gSemantic).subject(refIri).add(archInView, viewIri)
                                mb.namedGraph(gViews)
                            }
                        }
                        emitBounds(mappedSubj)
                    }
                    isBpmnLabel -> {
                        // `LabelNode`, not `ArchNode`. The old typing claimed a label depicted a model
                        // element, which is what `ArchNode` means, and it never carried the
                        // `archvis:archElement` that would have made the claim true.
                        mb.namedGraph(gViews).subject(mappedSubj).add(RDF.TYPE, archvisLabelNode)
                        viewIri?.let { mb.namedGraph(gViews).subject(mappedSubj).add(archvisView, it) }
                        // Whose label this is: a shape's or an edge's. core-vis declares `archvis:label`
                        // on `arch-vis:DiagElement`, which a `Node` and a `Link` both are, so an edge's
                        // label is reached the same way as a shape's — beside the notation-native
                        // `bpmndi:label` triple the raw passthrough emits.
                        diLabelParent[subj]?.let { parent ->
                            mb.namedGraph(gViews).subject(remapIri(parent)).add(archvisLabel, mappedSubj)
                        }
                        emitBounds(mappedSubj)
                    }
                    isBpmnEdge -> {
                        mb.namedGraph(gViews).subject(mappedSubj).add(RDF.TYPE, archvisLink)
                        viewIri?.let { mb.namedGraph(gViews).subject(mappedSubj).add(archvisView, it) }
                        cmofModel.filter(subj, bpmnElement, null).objects().filterIsInstance<IRI>().forEach { ref ->
                            val refIri = remapIri(ref)
                            mb.namedGraph(gViews).subject(mappedSubj).add(archvisArchRelationship, refIri)
                            // Directly on the relationship resource — it already carries arch:source
                            // and arch:target, and a QualifiedRelationship is a ModelConcept, so this
                            // needs no reification. Gated as the shape case is.
                            if (viewIri != null && refIri in dualTypedConcepts) {
                                mb.namedGraph(gSemantic).subject(refIri).add(archInView, viewIri)
                                mb.namedGraph(gViews)
                            }
                        }

                        // Prefer explicit sourceElement / targetElement attributes (optional in BPMN spec).
                        // Most tools (Camunda, Signavio, etc.) omit them, so fall back to deriving
                        // source/target from the semantic relationship the edge visualises:
                        //   bpmnElement → semantic rel → its sourceRef / targetRef
                        //                              → semanticElemToViewNode lookup
                        val explicitSrc = cmofModel.filter(subj, sourceElement, null).objects().filterIsInstance<IRI>()
                        val explicitTgt = cmofModel.filter(subj, targetElement, null).objects().filterIsInstance<IRI>()

                        if (explicitSrc.isNotEmpty()) {
                            explicitSrc.forEach { mb.namedGraph(gViews).subject(mappedSubj).add(archvisSource, remapIri(it)) }
                        } else {
                            // Derive from the semantic relationship's sourceRef: bpmnElement is the raw fragment IRI
                            // of the semantic relationship, which is a direct key in the remap table.
                            cmofModel.filter(subj, bpmnElement, null).objects().filterIsInstance<IRI>().forEach { rawSemRel ->
                                cmofModel.filter(rawSemRel, bpmnSourceRef, null).objects().filterIsInstance<IRI>().forEach { semElem ->
                                    semanticElemToViewNode[semElem]?.let {
                                        mb.namedGraph(gViews).subject(mappedSubj).add(archvisSource, it)
                                    }
                                }
                            }
                        }

                        if (explicitTgt.isNotEmpty()) {
                            explicitTgt.forEach { mb.namedGraph(gViews).subject(mappedSubj).add(archvisTarget, remapIri(it)) }
                        } else {
                            // Derive from the semantic relationship's targetRef
                            cmofModel.filter(subj, bpmnElement, null).objects().filterIsInstance<IRI>().forEach { rawSemRel ->
                                cmofModel.filter(rawSemRel, bpmnTargetRef, null).objects().filterIsInstance<IRI>().forEach { semElem ->
                                    semanticElemToViewNode[semElem]?.let {
                                        mb.namedGraph(gViews).subject(mappedSubj).add(archvisTarget, it)
                                    }
                                }
                            }
                        }
                        val waypoint = vf.createIRI(MetaModel.DI_BASE, "waypoint")
                        val wpNodes = cmofModel.filter(subj, waypoint, null).objects().filterIsInstance<IRI>().toList()
                        if (wpNodes.isNotEmpty()) {
                            // Build a proper RDF list so the rdf:rest*/rdf:first SPARQL path works
                            fun lit(wp: IRI, prop: String) = cmofModel
                                .filter(wp, vf.createIRI(MetaModel.DC_BASE, prop), null)
                                .objects().firstOrNull()
                            // Build list tail-first, then attach head. The cells and the points are
                            // named after the edge and their position in the route (PartIri).
                            var tail: org.eclipse.rdf4j.model.Value = RDF.NIL
                            for ((i, wp) in wpNodes.withIndex().reversed()) {
                                val cell = PartIri.routeCell(mappedSubj, i)
                                val point = PartIri.routePoint(mappedSubj, i)
                                lit(wp, "x")?.let { mb.namedGraph(gViews).subject(point).add(archvisPointX, it) }
                                lit(wp, "y")?.let { mb.namedGraph(gViews).subject(point).add(archvisPointY, it) }
                                mb.namedGraph(gViews).subject(cell)
                                    .add(RDF.FIRST, point)
                                    .add(RDF.REST, tail)
                                tail = cell
                            }
                            mb.namedGraph(gViews).subject(mappedSubj).add(archvisPoints, tail)
                        }
                    }
                }
            }
        }

        // ---- Model
        mb.namedGraph(gModel).subject(modelIri).add(RDF.TYPE, archModel)
        // Its namespace on it, and the alias from the IRI it had before DD-41. See ModelIdentity.
        archi.linked.converter.core.ModelIdentity.statements(mint, gModel, gProv).forEach { st ->
            mb.namedGraph(st.context as IRI).subject(st.subject).add(st.predicate, st.`object`)
        }
        // Which BPMN metamodel this conversion typed the model in — the full 2.0.2 vocabulary, or the
        // reduced BPMN Lite profile when a type-mapping redirected the types there. See ADR 0006.
        //
        // Curated, so the model graph and not the semantic one. It is the converter stating which
        // metamodel it typed the model in, decided by `--type-mapping` rather than carried by the BPMN
        // file, and it belongs beside the model resource the line above declares.
        mb.namedGraph(gModel).subject(modelIri)
            .add(archModelConformsToMetamodel, vf.createIRI(Conformance.bpmnMetamodel(opts.typeMapping)))

        // ---- Provenance
        // When the index names the view, the source file describes that view — several views can
        // share this model, so the model cannot claim one file. Under the flat schema one file is
        // the model and provenance stays on the model, unchanged.
        val provenanceSubject = opts.metadata?.viewId?.let { mint.viewIri(it) } ?: modelIri
        // The blob IRI where the run can name one, the bare filename otherwise — the same rule the
        // shared emitter applies, so one predicate means one thing across every converter. A filename
        // alone identifies nothing; see ADR 0008 §5.
        val provenanceRef = opts.runProvenance?.let { GitProvenance.locate(opts.inputFile, it.commit) }
        val provenanceBlob = provenanceRef?.blobUrl
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        mb.namedGraph(gProv).subject(provenanceSubject)
            .add(dctSource, provenanceBlob?.let { vf.createIRI(it) } ?: vf.createLiteral(opts.inputFile.name))

        // The conversion timestamp and the software that did it are no longer emitted as Dublin
        // Core, and both omissions are the point. `dct:created` carried a wall-clock reading here
        // *and* the author's `created:` a few lines below — two values, one predicate, one subject.
        // `dct:creator` collided the same way, with "bpmn2linkedarchi" and the author's `author:`
        // both landing on the model. Both facts describe the run, not the diagram, so they moved to
        // the PROV activity and its agent, and Dublin Core is left saying only what the author
        // declared. See ADR 0008.
        opts.runProvenance?.let { run ->
            val source = provenanceRef ?: GitProvenance.locate(opts.inputFile, run.commit)
            ConversionProvenance.emit(
                graph = gProv,
                baseIri = opts.baseIri,
                modelIri = modelIri,
                generated = provenanceSubject,
                source = source,
                run = run,
            ).forEach { st ->
                mb.namedGraph(gProv).subject(st.subject).add(st.predicate, st.`object`)
            }

            // Each graph this conversion wrote, as a `prov:Bundle`, so "everything this file
            // produced" is one `GRAPH` clause rather than a per-concept derivation.
            ConversionProvenance.emitBundles(
                graph = gProv,
                baseIri = opts.baseIri,
                bundles = mapOf(
                    gSemantic to ConversionProvenance.Content.Lifted(listOf(source)),
                    gViews to ConversionProvenance.Content.Lifted(listOf(source)),
                    gModel to ConversionProvenance.Content.Curated,
                ),
                run = run,
            ).forEach { st ->
                mb.namedGraph(gProv).subject(st.subject).add(st.predicate, st.`object`)
            }
        }

        // ---- Model metadata: BPMN-embedded dc:/dcterms: fields, overlaid by index metadata
        val bpmnMeta = readBpmnMetadata(document, opts.inputFile)
        val effectiveMeta = bpmnMeta.mergeWith(opts.metadata)
        fun metaPred(field: String, default: String) = vf.createIRI(opts.typeMapping.metadataPredicateIri(field, default))
        val dctTitle    = metaPred("title",       "http://purl.org/dc/terms/title")
        val dctModified = metaPred("modified",    "http://purl.org/dc/terms/modified")
        val dctDesc     = metaPred("description", "http://purl.org/dc/terms/description")
        val owlVersion  = metaPred("version",     "http://www.w3.org/2002/07/owl#versionInfo")
        val metaCreator = metaPred("author",      "http://purl.org/dc/terms/creator")
        val metaCreated = metaPred("created",     "http://purl.org/dc/terms/created")
        // Diagram-level facts go to the view, model-level facts to the model. Where no view is
        // named, provenanceSubject is the model and both land there as before.
        effectiveMeta.title?.let       { mb.namedGraph(gProv).subject(provenanceSubject).add(dctTitle,    vf.createLiteral(it)) }
        effectiveMeta.created?.let     { mb.namedGraph(gProv).subject(provenanceSubject).add(metaCreated, vf.createLiteral(it)) }
        effectiveMeta.modified?.let    { mb.namedGraph(gProv).subject(provenanceSubject).add(dctModified, vf.createLiteral(it)) }
        effectiveMeta.description?.let { mb.namedGraph(gProv).subject(provenanceSubject).add(dctDesc,     vf.createLiteral(it)) }
        effectiveMeta.modelTitle?.let  { mb.namedGraph(gProv).subject(modelIri).add(dctTitle,    vf.createLiteral(it)) }
        effectiveMeta.author?.let      { mb.namedGraph(gProv).subject(modelIri).add(metaCreator, vf.createLiteral(it)) }
        effectiveMeta.version?.let     { mb.namedGraph(gProv).subject(modelIri).add(owlVersion,  vf.createLiteral(it)) }
        // The declared lifecycle state, beside the other facts about this diagram. Only when the
        // index declared one: no `status:` is not an author calling the diagram finished.
        effectiveMeta.state?.let { state ->
            mb.namedGraph(gProv).subject(provenanceSubject)
                .add(vf.createIRI(LifecycleState.ADMS_STATUS), vf.createIRI(state.admsStatus))
        }
        // Where to go instead, for a retired diagram that names its replacement.
        Succession.successorIri(effectiveMeta, opts.baseIri, "bpmn")?.let { successor ->
            Succession.emit(gProv, provenanceSubject, successor).forEach { st ->
                mb.namedGraph(gProv).subject(st.subject).add(st.predicate, st.`object`)
            }
        }

        positionsByModel[opts.modelId] = folders.memberPositions

        // `--emit-direct-rel-triples` that resolved nothing, said once for the run.
        //
        // The flag used to be accepted, write neither the shortcut nor the `rdf:reifies` bridge, and
        // exit successfully having told no one. An operator who passed it to make traversal queries
        // work got an empty result at query time and no way back to the cause.
        //
        // One notice listing the type keys, not one per relationship: two unmapped relationships of
        // one type are one thing to fix. The published `arch:unqualifiedForm` answers for every
        // connector `bpmn/onto` gives one, so what reaches this is a BPMN Relationship, or a type
        // retyped to another vocabulary without its predicate: naming the remedy is the whole of
        // what this converter can do.
        if (opts.emitDirectRelationshipTriples && opts.directRelTriplesRequested &&
            directTriplesWithoutPredicate.isNotEmpty()
        ) {
            val keys = directTriplesWithoutPredicate.sorted()
            val located = "${opts.inputFile.name}: --emit-direct-rel-triples resolved no predicate " +
                "for ${keys.joinToString(", ")}, so no direct triple and no rdf:reifies bridge was " +
                "written for ${if (keys.size == 1) "that type" else "those types"}. Neither the BPMN " +
                "ontology nor the type mapping gives ${if (keys.size == 1) "it" else "them"} an unqualified form, so the " +
                "predicate has to be declared: add it under 'predicates:' in a --type-mapping file, keyed " +
                "'${keys.first()}'. The relationship resources themselves are unaffected — " +
                "arch:source and arch:target still carry every statement."
            log.warn(located)
            report(located)
        }

        return mb.build()
    }

    /**
     * Maps foreign `bpmn:extensionElements` children onto the elements they annotate.
     *
     * Every diagnostic names the file, because a batch run converts many and a warning about
     * `Activity_1` is useless without knowing which document holds it.
     */
    private fun emitExtensionData(
        document: org.w3c.dom.Document?,
        opts: ConversionOptions,
        graph: IRI,
        iriByBpmnId: Map<String, IRI>,
        mb: ModelBuilder,
    ) {
        val warn: (String) -> Unit = { message ->
            val located = "${opts.inputFile.name}: $message"
            log.warn(located)
            report(located)
        }
        if (document == null) {
            warn("Extension data was not mapped: the file could not be read as a DOM.")
            return
        }

        val extensions = BpmnExtensionParser.parse(
            document = document,
            isBpmnNamespace = { ns -> metaModel.packageKeyForXmlNamespace(ns) != null },
            warn = warn,
        )

        var written = 0
        if (!extensions.isEmpty) {
            written += ExtensionEmitter(
                nsGlobalId = opts.nsGlobalId,
                warn = warn,
                vf = vf,
            ).emit(extensions, graph, iriByBpmnId::get, mb)
        }

        // The index route, shared with every other converter. Additive with the in-file route
        // above: the two exist because different people own them, not as alternatives. BPMN keeps
        // its own emitter for the in-file half because an extension element's predicate is an XML
        // qualified name the parser already resolved, so there is no CURIE to resolve there.
        // View- and model-level statements are handled separately, in emitSubjectAssertions.
        val assertions = opts.metadata?.assertions.orEmpty()
        if (assertions.isNotEmpty()) {
            written += ExtensionAssertionEmitter(
                prefixes = opts.metadata?.prefixes.orEmpty(),
                nsGlobalId = opts.nsGlobalId,
                warn = warn,
                vf = vf,
            ).emit(assertions, graph, iriByBpmnId::get, mb)
        }

        if (extensions.isEmpty && assertions.isEmpty()) return

        log.info(
            "{}: mapped {} extension triple(s) from {} link(s), {} data element(s) and {} index assertion(s)",
            opts.inputFile.name, written,
            extensions.links.values.sumOf { it.size },
            extensions.properties.values.sumOf { it.size },
            assertions.size,
        )
    }

    /**
     * Writes the index's view- and model-level statements, whose subject is not an element.
     *
     * Index-only: BPMN's in-file extension point nests inside the element it annotates, so there is
     * nowhere in a `.bpmn` to put a statement about the diagram as a whole.
     *
     * The view subject is the index-declared view, the same one provenance uses. A `.bpmn` may hold
     * several `BPMNDiagram`s and the converter mints a view per diagram, so "the view" is only
     * well defined when the index names it — which it does whenever a view entry carries `links:`,
     * since that entry is the view. The guard is for the flat schema, where there is no view entry
     * and so nothing should have landed here.
     */
    private fun emitSubjectAssertions(
        opts: ConversionOptions,
        graph: IRI,
        modelIri: IRI,
        mint: archi.linked.converter.core.IriMinting,
        mb: ModelBuilder,
    ) {
        val warn: (String) -> Unit = { message ->
            val located = "${opts.inputFile.name}: $message"
            log.warn(located)
            report(located)
        }
        val viewAssertions = opts.metadata?.viewAssertions.orEmpty()
        val modelAssertions = opts.metadata?.modelAssertions.orEmpty()
        if (viewAssertions.isEmpty() && modelAssertions.isEmpty()) return

        val emitter = ExtensionAssertionEmitter(
            prefixes = opts.metadata?.prefixes.orEmpty(),
            nsGlobalId = opts.nsGlobalId,
            warn = warn,
            vf = vf,
        )

        val viewIri = opts.metadata?.viewId?.let { mint.viewIri(it) }
        if (viewAssertions.isNotEmpty()) {
            if (viewIri == null) warn(
                "${viewAssertions.size} view-level statement(s) were not emitted: the index entry " +
                    "names no view, so there is no single view to attach them to. Move them to " +
                    "the model, or use the model/views schema."
            ) else emitter.emitAbout(viewAssertions, graph, viewIri, mb)
        }
        if (modelAssertions.isNotEmpty()) emitter.emitAbout(modelAssertions, graph, modelIri, mb)
    }

    private fun isBpmnDiSubject(model: Model, subj: IRI): Boolean {
        return model.filter(subj, RDF.TYPE, null).objects().filterIsInstance<IRI>().any { t ->
            t.namespace == MetaModel.BPMNDI_BASE || t.namespace == MetaModel.DI_BASE || t.namespace == MetaModel.DC_BASE
        }
    }

    /**
     * [file] as a DOM, or null when it cannot be read as one.
     *
     * Separate from the CMOF StAX parse because the two want opposite things from the document:
     * that one maps what the BPMN metamodel knows and skips every namespace it does not, while
     * the metadata and extension readers here want precisely the parts it skips. One DOM serves
     * both of them.
     *
     * External entities and DTDs are refused. The document is third-party input, and more of it
     * now reaches the output than when this parse only read a handful of `dc:` fields, so a
     * document that resolves an entity against the local filesystem should not be read at all.
     */
    private fun parseDom(file: java.io.File): org.w3c.dom.Document? = try {
        javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            // Not every implementation supports every feature, and an unsupported one is not a
            // reason to fail the conversion.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "") }
            runCatching { setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
        }.newDocumentBuilder().parse(file)
    } catch (ex: Exception) {
        log.debug("Could not read {} as a DOM: {}", file.name, ex.message)
        null
    }

    private fun readBpmnMetadata(doc: org.w3c.dom.Document?, file: java.io.File): ModelMetadata {
        if (doc == null) return ModelMetadata(modelId = "", fileName = file.name)
        return try {
            val defs = doc.documentElement
            fun children(node: org.w3c.dom.Element): List<org.w3c.dom.Element> {
                val list = mutableListOf<org.w3c.dom.Element>()
                val nl = node.childNodes
                for (i in 0 until nl.length) { val n = nl.item(i); if (n is org.w3c.dom.Element) list += n }
                return list
            }
            val searchRoots = listOf(defs) + children(defs).filter { it.localName == "process" }
            val ext = searchRoots.firstNotNullOfOrNull { root ->
                children(root).firstOrNull { it.localName == "extensionElements" }
            }
            fun text(ns: String, local: String) = ext?.let {
                children(it).firstOrNull { e -> e.namespaceURI == ns && e.localName == local }
                    ?.textContent?.trim()?.takeIf { s -> s.isNotEmpty() }
            }
            val docText = children(defs).firstOrNull { it.localName == "documentation" }
                ?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            // No state: a BPMN file describes itself, not the decision to publish it. That is
            // the index's to make, and `mergeWith` takes it from there.
            ModelMetadata(
                modelId = "", fileName = file.name,
                title       = text(DC_ELEMENTS, "title"),
                author      = text(DC_ELEMENTS, "creator"),
                description = text(DC_ELEMENTS, "description") ?: docText,
                version     = text(DC_TERMS, "version"),
                created     = text(DC_TERMS, "created"),
                modified    = text(DC_TERMS, "modified"),
            )
        } catch (_: Exception) { ModelMetadata(modelId = "", fileName = file.name) }
    }

    companion object {
        private const val DC_ELEMENTS = "http://purl.org/dc/elements/1.1/"
        private const val DC_TERMS    = "http://purl.org/dc/terms/"

        /**
         * BPMN infrastructure types that describe the *serialization document* rather than
         * the architecture, and are therefore not dual-typed as `arch:Element` /
         * `arch:ModelConcept`. Doing so would oblige a `bpmn:definitions` wrapper to carry
         * architectural metadata such as a `skos:prefLabel`, which BPMN does not require it
         * to have (`name` is optional on `definitions`).
         *
         * `bpmn:extensionElements` would be another, but [BpmnXmlToRdfConverter] does not make a
         * resource of it: the CMOF has no such class, and what it carries is mapped onto the element
         * it hangs off — see [emitExtensionData] — which is where a consumer would look for it anyway.
         */
        private val DOCUMENT_CONTAINER_TYPES = setOf(
            MetaModel.INFRA_BASE + "Definitions",
            MetaModel.INFRA_BASE + "Import",
        )

        /**
         * The `arch:Viewpoint` for a BPMN diagram, from the type of what its plane depicts.
         *
         * A `BPMNPlane` references exactly one top-level element and that reference is what fixes the
         * diagram's kind: BPMN 2.0.2 §12.2 allows a plane over a `Process`, a `Collaboration` or a
         * `Choreography`, and those are three different kinds of diagram drawn with three different
         * subsets of the notation. Nothing else in the file says which, and the converter previously
         * recorded nothing at all — every BPMN view was a bare `arch:View, arch:Diagram`.
         *
         * `Collaboration` is checked before `Process` because a collaboration diagram's plane
         * references the Collaboration while the pools inside it reference Processes; taking the first
         * match the other way round would call every collaboration a process flow.
         *
         * A conversation diagram is not reachable from the plane type — BPMN draws it over a
         * `Collaboration` too, distinguished only by the presence of `ConversationNode` elements — so
         * `bpmnvp:ConversationDiagram` is never claimed here. A plane over anything else claims
         * nothing.
         *
         * @param planeElementTypes local names of the `rdf:type`s of the plane's `bpmnElement`
         */
        fun bpmnViewpointIri(planeElementTypes: Collection<String>, ns: String): String? = when {
            planeElementTypes.contains("Choreography") -> "${ns}ChoreographyDiagram"
            planeElementTypes.contains("Collaboration") -> "${ns}CollaborationDiagram"
            planeElementTypes.contains("Process") -> "${ns}ProcessFlow"
            else -> null
        }
    }
}

/** Index metadata overrides BPMN-embedded fields where non-null. */
private fun ModelMetadata.mergeWith(override: ModelMetadata?): ModelMetadata = if (override == null) this else copy(
    title       = override.title       ?: title,
    author      = override.author      ?: author,
    version     = override.version     ?: version,
    created     = override.created     ?: created,
    modified    = override.modified    ?: modified,
    description = override.description ?: description,
    // Model-level identity and title only ever come from the index: a BPMN file describes
    // itself, not the model it was grouped into. The same goes for the lifecycle state and the
    // successor, which are decisions about publishing the file rather than facts recorded in it.
    //
    // modelId included because the BPMN-derived side leaves it empty, and minting a successor IRI
    // for a view needs the model that holds it.
    modelId      = override.modelId,
    viewId       = override.viewId,
    modelTitle   = override.modelTitle,
    state        = override.state,
    supersededBy = override.supersededBy,
)
