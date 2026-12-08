package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.util.ModelBuilder
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.RDFS
import org.eclipse.rdf4j.model.vocabulary.SKOS
import java.io.File

/**
 * Base emitter providing shared infrastructure for all Linked.Archi converters.
 *
 * Provides helpers for:
 * - Folder structure emission (arch:Folder + schema:itemListElement)
 * - Provenance graph emission
 * - Namespace registration
 * - Ordered folder membership tracking
 *
 * Subclasses implement the notation-specific emission logic and call into these helpers.
 */
abstract class BaseLinkedArchiEmitter(
    /** Notation slug (e.g. "archimate", "bpmn", "plantuml") used for provenance */
    protected val notationSlug: String
) {
    protected val vf: ValueFactory = SimpleValueFactory.getInstance()

    /**
     * Tracks the next position counter per folder IRI for ordered membership.
     */
    private val folderPositions = mutableMapOf<IRI, Int>()

    /** The members each folder has listed, kept and reset with [folderPositions]. */
    private val folderMembers = mutableSetOf<Pair<IRI, IRI>>()

    /**
     * Creates a language-tagged literal for a `skos:prefLabel`.
     *
     * The core SHACL shapes constrain `skos:prefLabel` to `rdf:langString`, so labels
     * must carry a language tag — a plain literal would be `xsd:string` and fail
     * validation. Use this for every label emission.
     *
     * @param language BCP-47 tag, typically `opts.labelLanguage`.
     */
    protected fun labelLiteral(
        text: String,
        language: String = ConversionOptions.LABEL_LANGUAGE_DEFAULT
    ): org.eclipse.rdf4j.model.Literal = vf.createLiteral(text, language)

    /**
     * Registers standard Linked.Archi namespaces on a ModelBuilder.
     */
    protected fun registerNamespaces(mb: ModelBuilder, opts: ConversionOptions) {
        mb.setNamespace("arch", opts.nsCore)
        mb.setNamespace("archvis", opts.nsCoreVis)
        mb.setNamespace("skos", SKOS.NAMESPACE)
        mb.setNamespace("dct", "http://purl.org/dc/terms/")
        mb.setNamespace("adms", LifecycleState.ADMS_NAMESPACE)
        mb.setNamespace("schema", "https://schema.org/")
        mb.setNamespace("rdf", RDF.NAMESPACE)
        mb.setNamespace("rdfs", RDFS.NAMESPACE)
        // Registered unconditionally, not only when provenance is switched on. A prefix costs one
        // line in the output and an unregistered one makes every PROV term a full IRI, which is the
        // difference between a readable provenance graph and an unreadable one.
        mb.setNamespace("prov", PROV.NAMESPACE)
        // The model states its namespace with VANN (DD-41, [ModelIdentity]).
        mb.setNamespace("vann", ModelIdentity.VANN)
        opts.typeMapping.namespaces.forEach { (prefix, uri) -> mb.setNamespace(prefix, uri) }
    }

    /**
     * The model's identity (DD-41): its namespace on it, in [modelGraph], and the alias from the IRI it
     * had before DD-41, in [provenanceGraph]. See [ModelIdentity].
     */
    protected fun emitModelIdentity(mb: ModelBuilder, mint: IriMinting, modelGraph: IRI, provenanceGraph: IRI) {
        ModelIdentity.statements(mint, modelGraph, provenanceGraph).forEach { st ->
            mb.namedGraph(st.context as IRI).subject(st.subject).add(st.predicate, st.`object`)
        }
    }

    /**
     * Fails when [view] lists one element or relationship twice ([what] says which).
     *
     * A converter that names a node after the element it shows, or a link after its relationship, would
     * give the two drawings one IRI and keep one of them (DD-41): a view may draw each once.
     */
    protected fun requireDrawnOnce(view: String, what: String, ids: List<String>, shapes: ShapeRegistry, iri: (String) -> IRI) {
        ids.forEachIndexed { i, id -> shapes.claim(iri(id), "$what '$id', entry ${i + 1} of view '$view'") }
    }

    /**
     * Emits the standard folder structure: root model folder, Elements, Relationships, Views.
     */
    protected fun emitStandardFolders(
        mb: ModelBuilder,
        graph: IRI,
        vocab: LinkedArchiVocab,
        mint: IriMinting,
        modelId: String
    ): StandardFolders {
        val modelFolderIri = mint.folderIri(notationSlug, modelId)
        val elemFolderIri = mint.folderIri(notationSlug, modelId, "Elements")
        val relFolderIri = mint.folderIri(notationSlug, modelId, "Relationships")
        val viewFolderIri = mint.folderIri(notationSlug, modelId, "Views")

        for ((folderIri, name, parentIri) in listOf(
            Triple(modelFolderIri, modelId, null),
            Triple(elemFolderIri, "Elements", modelFolderIri),
            Triple(relFolderIri, "Relationships", modelFolderIri),
            Triple(viewFolderIri, "Views", modelFolderIri)
        )) {
            mb.namedGraph(graph).subject(folderIri)
                .add(RDF.TYPE, vocab.folder)
                .add(vocab.schemaName, vf.createLiteral(name))
            if (parentIri != null) {
                mb.namedGraph(graph).subject(folderIri).add(vocab.dctIsPartOf, parentIri)
            }
        }

        return StandardFolders(modelFolderIri, elemFolderIri, relFolderIri, viewFolderIri)
    }

    /**
     * Places [memberIri] in [folderIri]: the ordered `schema:itemListElement` entry and the member's
     * own `dct:isPartOf`.
     *
     * Both directions of the containment are emitted here, in [graph]. They used to be split — the
     * `dct:isPartOf` written inline beside each concept's type triples, the list entry written here —
     * which put one relation in two places and, once the semantic graph was partitioned by input, in two
     * *graphs*: the concept's source graph and the curated graph. Folder placement is a curation
     * decision either way, so both halves belong wherever the folders themselves are defined.
     */
    protected fun emitFolderMember(mb: ModelBuilder, graph: IRI, vocab: LinkedArchiVocab, folderIri: IRI, memberIri: IRI) {
        // Once per folder. The entry is named after its member (PartIri), so placing a member a second
        // time — two input files of one model both naming it — would give the one entry a second
        // schema:position; it keeps the first instead.
        if (!folderMembers.add(folderIri to memberIri)) {
            mb.namedGraph(graph).subject(memberIri).add(vocab.dctIsPartOf, folderIri)
            return
        }
        val pos = folderPositions.merge(folderIri, 1, Int::plus)!!
        val li = PartIri.listItem(folderIri, memberIri)
        mb.namedGraph(graph).subject(folderIri).add(vocab.schemaItemListElement, li)
        mb.namedGraph(graph).subject(li)
            .add(RDF.TYPE, vocab.schemaListItem)
            .add(vocab.schemaPosition, vf.createLiteral(pos))
            .add(vocab.schemaItem, memberIri)
        mb.namedGraph(graph).subject(memberIri).add(vocab.dctIsPartOf, folderIri)
    }

    /**
     * Emits `arch:architectureState` for whichever levels the index declared it on.
     *
     * Into the **semantic** graph, not provenance, for two reasons that point the same way. It says
     * which reality the diagram describes rather than how the file came to be, so it is not
     * provenance in the sense the other index metadata is. And the same predicate can be written
     * through the generic annotation route, which lands in the semantic graph — one predicate
     * appearing in two named graphs depending on which route wrote it would silently halve the
     * results of any query scoped to a single graph.
     *
     * Not gated behind `--emit-extension-data`. That flag exists because a file authored in a
     * modelling tool arrives full of its tool's own extension elements; a field the author wrote in
     * the index is not that, any more than `status:` is.
     *
     * @param viewIri the view the index named, or null when it named none. The view-level value then
     *   falls back to the model, which is what the flat schema has always done with entry-level
     *   fields — there one file *is* one model, so the two coincide.
     */
    protected fun emitArchitectureState(
        mb: ModelBuilder,
        semanticGraph: IRI,
        vocab: LinkedArchiVocab,
        modelIri: IRI,
        viewIri: IRI? = null,
        /**
         * The view's state, already reconciled across whatever routes the notation has. Passed in
         * rather than read from [ModelMetadata] because PlantUML can also carry it in the source
         * file, and which value wins is settled before it gets here — see
         * [ArchitectureState.reconcile].
         */
        viewState: ArchitectureState? = null,
        /** The model's state, which only ever comes from the index. */
        modelState: ArchitectureState? = null,
    ) {
        viewState?.let { state ->
            mb.namedGraph(semanticGraph).subject(viewIri ?: modelIri)
                .add(vocab.architectureStatePredicate, vocab.architectureState(state))
        }
        modelState?.let { state ->
            mb.namedGraph(semanticGraph).subject(modelIri)
                .add(vocab.architectureStatePredicate, vocab.architectureState(state))
        }
    }

    /**
     * Emits the provenance named graph with conversion metadata and optional
     * index metadata (title, author, version, dates, description).
     */
    protected fun emitProvenance(
        mb: ModelBuilder,
        provenanceGraph: IRI,
        /**
         * The graph's base IRI, which is where provenance nodes live — see [ConversionProvenance.Nodes].
         *
         * Not derivable from [provenanceGraph] or [modelIri], and required rather than defaulted so that
         * a default would let a call site omit it and mint nodes under a namespace nothing else agrees on.
         */
        baseIri: String,
        modelIri: IRI,
        vocab: LinkedArchiVocab,
        /**
         * The file being converted, not its name.
         *
         * The `File` rather than a `String` because the PROV description needs to place it in a
         * repository, and only the path can do that. Passing a name meant the path had to come from
         * somewhere else — in practice from the run, which knows one path and is reused for every
         * input, so a multi-file model reported one file's path under every file's IRI.
         */
        sourceFile: File,
        metadata: ModelMetadata? = null,
        /**
         * How to describe where a source file came from, or null to ask git about the working tree.
         *
         * Null is right whenever the input is committed beside the model, which is five of the six
         * converters. A converter whose input was fetched from elsewhere supplies its own — see
         * [SourceMap] — because a working tree can say nothing about a file copied into it.
         */
        locateSource: ((File) -> ConversionProvenance.SourceRef)? = null,
        /**
         * The files the PROV description should describe, when that is not [sourceFile] itself.
         *
         * For a model built from one file this is empty and [sourceFile] is described, which is every
         * converter's normal case. It is non-empty when one conversion reads several files — a
         * Backstage directory walk — where [sourceFile] is the *directory*: a directory is not a
         * source file and describing it as a `prov:Entity` would attach a `dct:source` and a blob URL
         * to something nothing was read from.
         *
         * [sourceFile] still supplies the model's own `dct:source`, since that names what was
         * converted rather than what was read.
         */
        provSources: List<File> = emptyList(),
        /**
         * Subject for the file-level facts (`dct:source`, conversion timestamp). When a model
         * is built from several files, one per view, the source file describes the **view**,
         * not the model — saying `dct:source` twice on one model would be a lie about which
         * file it came from. Defaults to the model for single-file models.
         */
        viewIri: IRI? = null,
        /**
         * The successor the entry declares under `supersededBy:`, already minted.
         *
         * Passed in rather than derived here because minting it needs the base IRI, which an
         * emitter has and this method does not. Use [Succession.successorIri].
         */
        successorIri: IRI? = null,
        /**
         * The run to describe in PROV, or null to describe none.
         *
         * Null leaves the provenance graph carrying only what the author declared, which is what a
         * caller that has not opted into provenance gets. Resolve it once per run — normally from
         * `ConversionOptions.runProvenance` — so every model in a run describes the same run.
         */
        runProvenance: ConversionProvenance.Run? = null,
        /**
         * The graphs whose content this conversion **lifted from its inputs** — the semantic and views
         * graphs — each described as a `prov:Bundle` derived from every input described by this call.
         *
         * Passing them is what makes "everything this file produced" one `GRAPH` clause: the derivation
         * is carried once by the graph rather than once per concept. A converter that partitions its
         * semantic graph by input describes those graphs itself, since only it knows which input each
         * one holds — see [ConversionProvenance.emitBundles].
         */
        liftedGraphs: List<IRI> = emptyList(),
        /**
         * The graphs whose content this conversion **curated** — the model graph.
         *
         * Described as derived from the diagram index, which is the only input it has. See
         * [ConversionProvenance.Content.Curated].
         */
        curatedGraphs: List<IRI> = emptyList(),
    ) {
        val fileSubject = viewIri ?: modelIri

        // Resolved once here rather than inside the provenance block below, because the `dct:source`
        // value depends on it. Null when provenance is off, which is the case that still has to produce
        // a `dct:source`.
        val locate: ((File) -> ConversionProvenance.SourceRef)? = runProvenance?.let { run ->
            locateSource ?: { file -> GitProvenance.locate(file, run.commit) }
        }
        val located: List<ConversionProvenance.SourceRef> =
            locate?.let { provSources.ifEmpty { listOf(sourceFile) }.map(it) } ?: emptyList()

        // Which input this view or model came from. `dct:source` is correct on *this* subject in a way it
        // was not on the source entity: an output really is "derived from" its input, which is what DCMI
        // defines the term to mean. So it stays here, and the value follows the same rule as everywhere
        // else — the commit-pinned blob IRI where the run can name one, the bare filename where it
        // cannot, which is every run with provenance off.
        //
        // `singleOrNull` rather than `first`: where one call covers several inputs, `sourceFile` is the
        // directory and no ref describes it, and two inputs of the same name in different directories
        // are not distinguishable by name. Both fall back to the literal rather than guess.
        val subjectBlob = located.singleOrNull { it.fileName == sourceFile.name }
            ?.blobUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        mb.namedGraph(provenanceGraph).subject(fileSubject)
            .add(vocab.dctSource, subjectBlob?.let { vf.createIRI(it) } ?: vf.createLiteral(sourceFile.name))

        // Neither the conversion time nor the software that did it is emitted here any more, and
        // both omissions are the point. `dct:created` used to carry a wall-clock reading *and*, a
        // few lines below, the author's `created:` — two values under one predicate on one subject,
        // in one graph, with nothing to tell them apart. `dct:creator` collided the same way, with
        // "{notation}2linkedarchi" and the author's `author:` both landing on the model.
        //
        // Both facts belong to the run rather than the diagram, so they moved to the PROV activity
        // and its agent. Dublin Core is left saying only what it can say unambiguously: what the
        // author declared about the diagram. See ADR 0008.
        runProvenance?.let { run ->
            // One description per source file. Several calls rather than a wider entry point: the run
            // and agent triples are identical every time and RDF is a set, so they coalesce, while
            // each file gets its own `prov:Entity` and the model comes out `prov:wasDerivedFrom` all
            // of them — which is what a model built from several files is.
            located.forEach { source ->
                ConversionProvenance.emit(
                    graph = provenanceGraph,
                    baseIri = baseIri,
                    modelIri = modelIri,
                    generated = fileSubject,
                    source = source,
                    run = run,
                ).forEach { st ->
                    mb.namedGraph(provenanceGraph).subject(st.subject).add(st.predicate, st.`object`)
                }
            }

            // Each graph this conversion wrote, as a `prov:Bundle`. The refs are the ones just
            // described, so a bundle's derivation names the same entities the inputs do — deriving
            // them a second time is what would let a bundle point at a node nothing else asserts.
            val bundles: Map<IRI, ConversionProvenance.Content> =
                liftedGraphs.associateWith { ConversionProvenance.Content.Lifted(located) } +
                    curatedGraphs.associateWith { ConversionProvenance.Content.Curated }
            ConversionProvenance.emitBundles(
                graph = provenanceGraph,
                baseIri = baseIri,
                bundles = bundles,
                run = run,
            ).forEach { st ->
                mb.namedGraph(provenanceGraph).subject(st.subject).add(st.predicate, st.`object`)
            }
        }

        // Emit index metadata if available.
        //
        // Which subject gets what follows the level the field describes. A title or a date
        // belongs to the diagram, so it goes on the view; an author or a version describes the
        // model as a whole. When the index names no view, [fileSubject] *is* the model and both
        // groups land there — which is what the flat schema has always produced.
        if (metadata != null) {
            val dctTitle = vf.createIRI("http://purl.org/dc/terms/title")
            val dctModified = vf.createIRI("http://purl.org/dc/terms/modified")
            val dctDescription = vf.createIRI("http://purl.org/dc/terms/description")
            val owlVersionInfo = vf.createIRI("http://www.w3.org/2002/07/owl#versionInfo")

            metadata.title?.let { mb.namedGraph(provenanceGraph).subject(fileSubject).add(dctTitle, vf.createLiteral(it)) }
            metadata.created?.let { mb.namedGraph(provenanceGraph).subject(fileSubject).add(vocab.dctCreated, vf.createLiteral(it)) }
            metadata.modified?.let { mb.namedGraph(provenanceGraph).subject(fileSubject).add(dctModified, vf.createLiteral(it)) }
            metadata.description?.let { mb.namedGraph(provenanceGraph).subject(fileSubject).add(dctDescription, vf.createLiteral(it)) }

            metadata.modelTitle?.let { mb.namedGraph(provenanceGraph).subject(modelIri).add(dctTitle, vf.createLiteral(it)) }
            metadata.author?.let { mb.namedGraph(provenanceGraph).subject(modelIri).add(vocab.dctCreator, vf.createLiteral(it)) }
            metadata.version?.let { mb.namedGraph(provenanceGraph).subject(modelIri).add(owlVersionInfo, vf.createLiteral(it)) }

            // The status describes the diagram the index entry selected, so it sits beside that
            // entry's title and dates on [fileSubject]. Only a declared state is emitted: the
            // absence of `status:` is not an author saying the diagram is finished.
            metadata.state?.let { state ->
                mb.namedGraph(provenanceGraph).subject(fileSubject)
                    .add(vocab.admsStatusPredicate, vocab.admsStatus(state))
            }

            // Where to go instead. The status says a diagram is retired; this says what replaced
            // it, which is the half of a deprecation a reader actually needs.
            successorIri?.let { successor ->
                Succession.emit(provenanceGraph, fileSubject, successor).forEach { st ->
                    mb.namedGraph(provenanceGraph).subject(st.subject).add(st.predicate, st.`object`)
                }
            }
        }
    }

    /** Model whose folder positions [folderPositions] currently holds. */
    private var positionsModelId: String? = null

    /**
     * Resets internal state (folder position counters) for a new conversion run.
     *
     * Pass [modelId] when several input files can contribute to one model: the counters must
     * then continue across those files, or every file would restart at position 1 and the
     * model's folders would contain several members claiming the same `schema:position`.
     * Counters are dropped as soon as a different model starts.
     */
    protected fun resetState(modelId: String? = null) {
        if (modelId == null || modelId != positionsModelId) {
            folderPositions.clear()
            folderMembers.clear()
            positionsModelId = modelId
        }
    }

    /**
     * Holds the standard folder IRIs created by [emitStandardFolders].
     */
    data class StandardFolders(
        val model: IRI,
        val elements: IRI,
        val relationships: IRI,
        val views: IRI
    )
}
