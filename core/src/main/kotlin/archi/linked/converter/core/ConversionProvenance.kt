package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.XSD
import java.security.MessageDigest
import java.time.OffsetDateTime

/**
 * Describes *how a graph came to be*, in PROV-O.
 *
 * Dublin Core keeps describing the diagram — its title, author, dates and description. This
 * describes the event: a [PROV.ACTIVITY] for the conversion run, a [PROV.SOFTWARE_AGENT] for the
 * container image that performed it, and a [PROV.ENTITY] for the source file at the commit it was
 * read from. The two vocabularies answer different questions, and conflating them is what made
 * `dct:created` carry both an author's date and a build timestamp on one subject.
 *
 * Returns a [Model] rather than writing into a `ModelBuilder`, for the same reason [Succession]
 * does: the three converter emitters are built on different RDF4J APIs — `ModelBuilder` in the
 * PlantUML, BPMN, Structurizr and Backstage emitters, a bare `LinkedHashModel` in the ArchiMate
 * one — and statements are the only currency all of them accept. That is what lets this be shared
 * without first rewriting any of them.
 *
 * Every node is a fragment of the provenance graph IRI. A run writes one file and provenance is not
 * accumulated across runs, so there is nothing for a `prov:Bundle` to separate, and no new
 * IRI-minting policy is needed. The IRIs are opaque: what identifies a thing travels in triples,
 * not in the IRI, so nothing here depends on how a forge shapes its URLs.
 *
 * See [ADR 0008](../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md).
 */
object ConversionProvenance {

    private val vf = SimpleValueFactory.getInstance()

    private val dctIdentifier = vf.createIRI("http://purl.org/dc/terms/identifier")
    private val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
    private val schemaName = vf.createIRI("https://schema.org/name")

    /**
     * The web page for a thing this graph names by identifier.
     *
     * Not `rdfs:seeAlso`, which both of its uses started as: `seeAlso` says only "here is related
     * information" and leaves a consumer to guess what the relationship is. `schema:url` says the object
     * is *the* URL of the subject, which is the statement intended in both cases — the forge's page for a
     * commit, and the page for the converter revision an agent was built from. The same objection retired
     * `seeAlso` from the source entity, where `prov:alternateOf` already carried the link; here nothing
     * else names these pages, so the term was replaced rather than dropped.
     */
    private val schemaUrl = vf.createIRI("https://schema.org/url")

    /**
     * The address that identifies a person, published so the node joins to other notations' people.
     *
     * `schema:email` rather than `bs:email` or `lmm:subscriberEmail`, both of which are one source's own
     * term. The LeanIX converter already chose `schema:email` on `arch:Stakeholder` for this reason, so a
     * git author and a LeanIX stakeholder are joinable on the same predicate.
     */
    private val schemaEmail = vf.createIRI("https://schema.org/email")
    private val schemaSoftwareVersion = vf.createIRI("https://schema.org/softwareVersion")
    private val schemaSoftwareApplication = vf.createIRI("https://schema.org/SoftwareApplication")

    /**
     * `schema:sha256` — [the SHA-256 of the item's content](https://schema.org/sha256).
     *
     * Chosen over minting a term or adding a checksum vocabulary because the `schema:` prefix is
     * already published by this unit and the property means exactly this.
     */
    private val schemaSha256 = vf.createIRI("https://schema.org/sha256")

    /** `prov:` and the other prefixes this unit emits, for an emitter registering namespaces. */
    val NAMESPACES: Map<String, String> = mapOf(
        "prov" to PROV.NAMESPACE,
        "dct" to "http://purl.org/dc/terms/",
        "schema" to "https://schema.org/",
    )

    /**
     * The container image that performed a conversion, and which converter in it ran.
     *
     * The released artefact is an image holding every converter, so the agent is the image — not
     * `"{notation}2linkedarchi"`, which names a wrapper script and cannot carry a version, a digest
     * and a source revision at once.
     *
     * @property entrypoint which converter of the image ran, e.g. `bpmn2linkedarchi`
     * @property version the converter version, from the JAR manifest
     * @property reference the image reference, digest-pinned when the caller pinned one. Null when
     *   nothing told the run what image it is, in which case no image claim is made rather than a
     *   guessed one — a container cannot discover its own tag or digest.
     * @property revisionUrl where the converter source revision can be read. Recorded even for an
     *   unpinned run, so the code that produced a graph is always identified.
     */
    data class ConverterImage(
        val entrypoint: String,
        val version: String? = null,
        val reference: String? = null,
        val revisionUrl: String? = null,
    )

    /**
     * The commit a source file was read at.
     *
     * URLs are passed in already built rather than derived here, so this stays forge-agnostic and
     * the detector that reads CI variables handles the forge's URL shapes.
     *
     * **Everything here is true of the run, not of a file.** A path and a blob URL used to live on
     * this record, and because a run resolves one of these and reuses it for every input, all of a
     * multi-file model's source entities reported the *first* file's path — each under an IRI minted
     * from its own name, so the graph looked right and said the same thing 36 times. Per-file facts
     * are [SourceRef], derived once per file by `GitProvenance.locate`.
     *
     * @property sha the full commit sha
     * @property committedAt ISO-8601 commit timestamp
     * @property authorName the commit author's display name, for a human to read.
     * @property authorEmail the commit author's address, which is what **identifies** them.
     *
     *   A display name is not an identity: it changes when someone marries, standardises on a
     *   different form, or configures one machine as `J. Doe` and another as `Jane Doe` — and every
     *   change mints a new person node for the same human, which is the defect this field exists to
     *   remove. Git has no other stable handle: a commit records a name and an address, and no
     *   username or numeric id.
     *
     *   This reverses an earlier position that an address is "personal data in a published graph for no
     *   gain in provenance". The gain is stable identity, and the graph is internal — the same judgement
     *   the LeanIX converter already makes for `arch:Stakeholder`, and Backstage for `bs:email`.
     * @property commitUrl the browsable commit, when a forge is known
     * @property repoRoot the repository root, retained so a per-file path can be derived later
     * @property projectUrl the forge project, retained so a per-file blob URL can be derived later
     * @property blobBaseUrl the URL prefix for a tracked path at this revision, when the forge is known
     */
    data class SourceCommit(
        val sha: String,
        val committedAt: String? = null,
        val authorName: String? = null,
        val authorEmail: String? = null,
        val commitUrl: String? = null,
        val repoRoot: String? = null,
        val projectUrl: String? = null,
        val blobBaseUrl: String? = null,
    )

    /**
     * Where one source file sits in its repository.
     *
     * Split from [SourceCommit] because these vary per file and that does not. Built by
     * `GitProvenance.locate` so the forge's URL shapes stay in one place.
     *
     * @property fileName the file's own name, the fallback identity when no repository is known
     * @property repoRelativePath the path within the repository. This is the identity where it
     *   exists: names repeat across directories, and a catalog of 44 `catalog-info.yaml` files would
     *   otherwise mint one source entity carrying 44 `dct:source` values.
     * @property blobUrl the file at this commit on the forge, or null when nothing can build one —
     *   no project URL, or a path the commit does not track. A link that 404s by construction is
     *   worse than no link.
     * @property commit the commit **this file** was read at, when that is not the run's own.
     *
     *   Null for every converter whose input is committed beside the model, where one commit describes
     *   the whole run and [Run.commit] carries it. Non-null when the inputs were pulled from elsewhere:
     *   a catalog collected from forty-four repositories has forty-four commits and none of them is the
     *   commit of the repository doing the converting. Supplied by a source map — see [SourceMap].
     * @property repoUrl the repository [repoRelativePath] is relative to, as a browsable URL.
     *
     *   The dimension [repoRelativePath] alone cannot supply. For an input committed beside the model
     *   the path identifies the file, because one repository describes the whole run. For a **pulled**
     *   input the path is relative to a repository the converting run does not own, and it identifies
     *   nothing: every Backstage descriptor in every repository is called `catalog-info.yaml`, so a
     *   catalog collected from forty-four repositories produced forty-four source entities all
     *   reporting the same `dct:source` and distinguished only by a truncated commit sha.
     *
     *   Emitted as `dct:isPartOf`, so the repository is a statement rather than something a consumer
     *   has to parse out of a forge URL.
     * @property contentSha256 the SHA-256 of the file's content, when whoever read it recorded one.
     *
     *   Answers a different question from [commit]: a commit says which revision, a digest says which
     *   bytes. Two commits sharing a digest are a file that moved commit without changing — which is
     *   what an incremental re-pull produces, and what a commit sha alone cannot show.
     */
    data class SourceRef(
        val fileName: String,
        val repoRelativePath: String? = null,
        val blobUrl: String? = null,
        val commit: SourceCommit? = null,
        val repoUrl: String? = null,
        val contentSha256: String? = null,
    ) {
        /** What identifies this file: its repository path where known, else its bare name. */
        val identity: String get() = repoRelativePath ?: fileName
    }

    /**
     * Everything about one run that does not vary per source file.
     *
     * Resolved once by the command and carried on [ConversionOptions], so an emitter takes one
     * parameter rather than five and every model in a run describes the same run.
     *
     * @property startedAt ISO-8601 start of the run, or null to omit both run times
     * @property endedAt ISO-8601 end of the run, or null to omit both run times
     * @property commit the commit the source was read at, when git provenance was asked for
     * @property jobUrl the CI job, so several models' descriptions of one run are correlatable
     * @property index the diagram index the run was given, when it was given one.
     *
     *   Run-level and not per-file: one index names the models of a whole batch, which is why it is
     *   here rather than beside the inputs. It is the input of the **curated** graph — the
     *   `arch:Model` resource, its title and author, its folders and their ordering — and nothing
     *   else in a conversion has one. Without it that graph is derived from nothing, which for a
     *   two-descriptor catalog left 27 of 60 semantic triples attributable to no input at all.
     */
    data class Run(
        val image: ConverterImage,
        val startedAt: String? = null,
        val endedAt: String? = null,
        val commit: SourceCommit? = null,
        val jobUrl: String? = null,
        val index: SourceRef? = null,
    )

    /**
     * Where the nodes of a provenance description live, and how each one is named.
     *
     * ## Base-scoped, not graph-scoped
     *
     * **A node identified by its content lives in a namespace shared by every model and every run; only
     * the statements about it are per-model.** One file at one commit is one node. One run is one node.
     * The statements still land in each model's own provenance graph, so a model's description is
     * self-contained and a TriG consumer reading one graph sees the whole of it.
     *
     * A provenance graph IRI is per model, so naming nodes as fragments of it makes a file read by two
     * models into two nodes with nothing relating them, and one run into one activity per model. These
     * graphs are published for an aggregating consumer, and the questions that consumer asks — everything
     * derived from this file, which run produced this — are asked of a single subject or not at all.
     *
     * ## One reserved segment
     *
     * `{base}` holds notation slugs — `{base}bpmn/…`, `{base}backstage/…` — so sources at `{base}source/`
     * would reserve a word among them, and this class of node needs six. Everything lives under
     * `{base}provenance/{kind}/…`, which reserves one; a notation may not be called `provenance`. Spelled
     * out rather than `prov/`, so it is not read as the `prov:` prefix.
     *
     * The IRIs remain opaque in the sense ADR 0008 §3 means: legible, but nothing is required to parse
     * or resolve one, because every component is also asserted as a triple.
     */
    class Nodes(baseIri: String) {

        private val root = "${UriUtil.normalizeBase(baseIri)}provenance/"

        /** `{base}provenance/{kind}/{parts…}`, each part bounded so it survives being a filename. */
        private fun node(kind: String, vararg parts: String): IRI =
            vf.createIRI(root + kind + parts.joinToString("") { "/" + segment(it) })

        /**
         * The file at the commit it was read at.
         *
         * Every dimension that is known, in a fixed order: repository, commit, path. A dimension that is
         * unknown is omitted rather than filled with a placeholder — `--git-provenance` off leaves no
         * commit, and a conversion outside CI knows no forge — so the IRI says what the run could
         * establish and no more.
         *
         * The repository is a key and not a decoration. A path identifies a file only relative to a
         * repository, and forty-four `catalog-info.yaml` files pulled from forty-four repositories share
         * one path — so keyed on path and commit alone, two of them whose shas share a prefix would be
         * one node carrying two `dct:isPartOf` values, saying a file is part of two repositories.
         */
        fun source(source: SourceRef, commitSha: String?): IRI =
            node("source", *sourceParts(source, commitSha))

        /**
         * The derivation of something from [source] **by a particular run**.
         *
         * Keyed on both, because that pair is what the node states. One node serves every concept derived
         * from that file in that run — a derivation record says which entity was used and which activity
         * did it, and names no derived entity, so sharing is not an approximation.
         */
        fun derivation(source: SourceRef, commitSha: String?, run: Run): IRI =
            node("derivation", *sourceParts(source, commitSha), runToken(run))

        private fun sourceParts(source: SourceRef, commitSha: String?): Array<String> =
            listOfNotNull(
                source.repoUrl?.let(::repositorySlug),
                commitSha?.let(::shortSha),
                slug(source.identity),
            ).toTypedArray()

        /**
         * The path segments naming the **file**, as a relative path: `{repo}/{path}`.
         *
         * Exposed so a named graph holding the facts lifted from that input can be minted from the
         * segments that identify the input, rather than from a name derived independently — which is the
         * drift [sourceEntityIri] already exists to prevent for the entity itself.
         *
         * ## No commit sha, unlike [source]
         *
         * The entity is the file **at a revision**: its bytes, its author, its blob URL, all of which
         * change with the commit, and accumulating one node per revision across runs is what gives an
         * aggregate its history. A named graph is not that. It holds the current facts lifted from a
         * file, and a later run replaces it — so it is keyed on the file.
         *
         * Keying it on the commit too would make a re-pull that moved one file's commit write a *second*
         * graph beside the first instead of replacing it, and a union query would then return that
         * file's facts once per revision it had ever been read at. That is the same fault that keeps runs
         * out of graph IRIs: the graph names the current state, and git carries the history.
         *
         * The two are still relatable — the graph's segments are the entity's minus the revision — and
         * the exact link is stated outright, as `prov:wasDerivedFrom` from the graph to the entity.
         */
        fun sourcePath(source: SourceRef): String =
            listOfNotNull(source.repoUrl?.let(::repositorySlug), slug(source.identity))
                .joinToString("/") { segment(it) }

        /** The commit, keyed by the only thing that identifies it. */
        fun commit(sha: String): IRI = node("commit", shortSha(sha))

        /**
         * The conversion run.
         *
         * Keyed on the first thing that distinguishes one run from another: the CI job, else the start
         * time and the image. Where a run carries none of those it is genuinely indistinguishable from
         * another such run, and the shared node is honest rather than lossy — with no times, no job and
         * no image reference there is nothing for the two descriptions to disagree about.
         */
        fun run(run: Run): IRI = node("run", runToken(run))

        /** The software that ran, identified by the image reference where one is known. */
        fun agent(image: ConverterImage): IRI =
            node("agent", digest(image.reference ?: "${image.entrypoint}:${image.version ?: "unversioned"}"))

        /**
         * A person, keyed on their email address where one is known and on a digest of their display
         * name where none is.
         *
         * The address, because it is the only handle git offers that survives a rename: keyed on the
         * name, `J. Doe` and `Jane Doe` are two people, and every author who ever adjusted their
         * `user.name` is several. Lower-cased, since `Jane@` and `jane@` are one person — the same
         * normalisation the LeanIX converter applies to `arch:Stakeholder`.
         *
         * The address ends up in the IRI, readable, following that converter's reasoning exactly: the
         * graph carries it as `schema:email` anyway, so hashing it would hide nothing while making the
         * resource unrecognisable. Worth knowing that an IRI travels further than a literal.
         *
         * The name digest remains the fallback rather than the name itself, so behaviour is unchanged
         * for a commit that carries no address — a local `git log` on a repo with `user.email` unset,
         * or a source map written before addresses were recorded.
         */
        fun person(name: String, email: String? = null): IRI {
            val address = canonicalEmail(email)
            return node("person", address?.let { emailSegment(it) } ?: digest(name))
        }

        private fun runToken(run: Run): String = digest(
            run.jobUrl
                ?: listOfNotNull(run.startedAt, run.image.reference).takeIf { it.isNotEmpty() }?.joinToString("|")
                ?: "unidentified-run"
        )

        /** The repository as its forge project path, slugged — `group/app` becomes `group-app`. */
        private fun repositorySlug(repoUrl: String): String = slug(projectPath(repoUrl) ?: repoUrl)

        /**
         * A canonical address as one collision-safe IRI path segment.
         *
         * Percent encoding is reversible, unlike replacing punctuation with `-`: `a+b@example.org` and
         * `a-b@example.org` must not become one person. If an unusually long encoded address would exceed
         * the filesystem-safe segment bound, keep a readable token-aligned prefix and append the full
         * SHA-256 of the canonical address.
         */
        private fun emailSegment(email: String): String {
            val tokens = email.toByteArray(Charsets.UTF_8).map { byte ->
                val value = byte.toInt() and 0xff
                if (
                    value in 'a'.code..'z'.code || value in '0'.code..'9'.code ||
                    value == '-'.code || value == '.'.code || value == '_'.code || value == '~'.code
                ) {
                    value.toChar().toString()
                } else {
                    "%%%02X".format(value)
                }
            }
            val encoded = tokens.joinToString("")
            if (IriSegment.fits(encoded)) return encoded

            val head = buildString {
                for (token in tokens) {
                    if (length + token.length > IriSegment.READABLE_BUDGET) break
                    append(token)
                }
            }
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(email.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return "${head}__${hash}"
        }

        private fun segment(part: String): String =
            if (IriSegment.fits(part)) part else IriSegment.bounded(part)
    }

    /**
     * The PROV description of one conversion.
     *
     * @param graph the model's provenance graph, which every **statement** is written into. The nodes are
     *   not fragments of it — see [Nodes] for why.
     * @param baseIri the graph's base, from which the provenance node namespace is derived. Required
     *   rather than defaulted: a default would let a call site omit it and mint nodes under a namespace
     *   nothing else in the run agrees on.
     * @param modelIri the converted model, which carries `prov:generatedAtTime`
     * @param generated the resource this source file produced — the view when the index named one,
     *   else the model. It gets `prov:wasGeneratedBy` and `prov:wasDerivedFrom`.
     * @param source which file this describes and where it sits, which is what distinguishes the
     *   source entities of a model built from several files
     */
    fun emit(
        graph: IRI,
        baseIri: String,
        modelIri: IRI,
        generated: IRI = modelIri,
        source: SourceRef,
        run: Run,
    ): Model {
        val nodes = Nodes(baseIri)
        val image = run.image
        val startedAt = run.startedAt
        val endedAt = run.endedAt
        // The file's own commit where it has one, else the run's. A run reads one repository in the
        // ordinary case and its commit describes every input; a pulled input carries its own, and
        // attributing it to the converting repository's commit is what made every blob URL in a pull
        // pipeline point at a path that repository never held.
        val commit = source.commit ?: run.commit
        val jobUrl = run.jobUrl
        val model = LinkedHashModel()
        val runNode = nodes.run(run)
        val agent = nodes.agent(image)

        fun add(s: IRI, p: IRI, o: Value) = model.add(s, p, o, graph)

        // ---- The run
        add(runNode, RDF.TYPE, PROV.ACTIVITY)
        startedAt?.let { add(runNode, PROV.STARTED_AT_TIME, dateTime(it)) }
        endedAt?.let { add(runNode, PROV.ENDED_AT_TIME, dateTime(it)) }
        add(runNode, PROV.WAS_ASSOCIATED_WITH, agent)
        jobUrl?.let { add(runNode, dctIdentifier, vf.createLiteral(it)) }

        // The cheapest possible answer to "when was this made", for a consumer that should not have
        // to traverse to the activity to get it. Deliberately the same value as the run's end time.
        endedAt?.let { add(modelIri, PROV.GENERATED_AT_TIME, dateTime(it)) }

        // ---- What ran
        add(agent, RDF.TYPE, PROV.SOFTWARE_AGENT)
        add(agent, RDF.TYPE, schemaSoftwareApplication)
        add(agent, schemaName, vf.createLiteral(image.entrypoint))
        image.version?.let { add(agent, schemaSoftwareVersion, vf.createLiteral(it)) }
        // The image reference is the agent's identifier. `schema:url` carries the converter revision
        // rather than a second `dct:identifier`, which would repeat on this subject the ambiguity that
        // having two `dct:created` created on the diagram.
        image.reference?.let { add(agent, dctIdentifier, vf.createLiteral(it)) }
        image.revisionUrl?.let { add(agent, schemaUrl, vf.createIRI(it)) }

        // ---- The source, and the commit it was read at
        val sourceNode = describeSource(model, graph, nodes, source, commit)
        add(runNode, PROV.USED, sourceNode)
        add(generated, PROV.WAS_GENERATED_BY, runNode)
        add(generated, PROV.WAS_DERIVED_FROM, sourceNode)
        return model
    }

    /**
     * Describes one input file: what it is, where it sits, which bytes, and the commit it was read at.
     *
     * Says nothing about *what was made from it*, so it can describe an input that produced no concepts
     * of its own. The diagram index is exactly that — it names models and selects files, and the graph
     * derived from it is the curated one — and describing it needed this block to be reachable without
     * also asserting a derivation. Leaving it unreachable is what would make the bundle description
     * point at a node carrying no type and no `dct:source`.
     *
     * @return the node the caller should relate things to
     */
    private fun describeSource(
        model: Model,
        graph: IRI,
        nodes: Nodes,
        source: SourceRef,
        commit: SourceCommit?,
    ): IRI {
        fun add(s: IRI, p: IRI, o: Value) = model.add(s, p, o, graph)

        // The IRI and the payload both come from one [SourceRef], so an entity cannot be named for one
        // file and describe another. Reading them from separate places is what allows that, and there is
        // no reason to take a value from anywhere but the ref being described.
        val sourceNode = nodes.source(source, commit?.sha)
        add(sourceNode, RDF.TYPE, PROV.ENTITY)

        // No `dct:source` on this node, deliberately. This entity *is* the file at that commit — that is
        // what `prov:alternateOf` below says about it, what `schema:sha256` digests and what the commit
        // activity generated. A `dct:source` pointing at the same blob would say the file was derived
        // from itself, and pointing at a bare filename would say nothing at all. The derivation runs
        // from the *output* to this node and is carried by `prov:wasDerivedFrom` on the output, which is
        // the subject the relation actually holds of.
        //
        // Consequence for consumers: `?s a prov:Entity` also matches the blob, so a source file is
        // enumerated as `?s a prov:Entity ; schema:name ?path`. The blob carries only its type.

        // The identifying path — the repository-relative one where it is known, the bare filename
        // otherwise. A statement of its own rather than something to be parsed back out of the blob URL,
        // which ADR 0008 §3 says not to do. Same choice as the repository node below, which already
        // carries its `group/subgroup/name` path under `schema:name`. Not `dct:title`: a title is chosen
        // for display, a path is not a title.
        add(sourceNode, schemaName, vf.createLiteral(source.identity))
        val blob = source.blobUrl?.takeIf { isHttpUrl(it) }?.let { vf.createIRI(it) }

        // The repository the path is relative to, and the dimension the path alone cannot supply: for a
        // pulled Backstage catalog the path is `catalog-info.yaml` for every descriptor in the run.
        // Repository plus path plus commit is the identity, and each is a statement of its own rather
        // than something to be parsed back out of a forge URL.
        //
        // `dct:isPartOf` because that is the relation: the file is part of the repository. The same term
        // already carries a view's folder membership, and a file in a repository is the same statement.
        // The repository URL is the node IRI directly rather than a minted proxy — unlike a file at a
        // commit, a repository has a stable published IRI that other graphs will cite too, so a local
        // proxy would fragment it for nothing.
        // `prov:Collection` alone, not also `prov:Entity`. PROV-O declares Collection a subclass of
        // Entity, so the second type adds nothing a reasoner needs — and it would add something a
        // *non*-reasoning consumer does not want, because `?s a prov:Entity` is how one enumerates
        // source files. A repository is not a source file, and typing it as one would put it in every
        // such result.
        source.repoUrl?.takeIf { isHttpUrl(it) }?.let { repoUrl ->
            val repository = vf.createIRI(repoUrl)
            add(sourceNode, dctIsPartOf, repository)
            add(repository, RDF.TYPE, PROV.COLLECTION)
            projectPath(repoUrl)?.let { add(repository, schemaName, vf.createLiteral(it)) }
        }

        // Which bytes, as distinct from which revision. Recorded by whoever read the file — only a
        // puller can know it, and it already computes one to tell a changed descriptor from an
        // unchanged one. Under `schema:sha256` rather than a second `dct:identifier`, which already
        // carries the commit sha: two identifiers on one subject is the ambiguity ADR 0008 removed
        // from the diagram, and there is no reason to reintroduce it here.
        source.contentSha256?.let { add(sourceNode, schemaSha256, vf.createLiteral(it)) }

        if (commit != null) {
            val commitNode = nodes.commit(commit.sha)
            add(sourceNode, dctIdentifier, vf.createLiteral(commit.sha))
            add(sourceNode, PROV.WAS_GENERATED_BY, commitNode)
            // Both IRIs are pinned to the same commit, so they present aspects of one thing at one
            // specificity — which is what `prov:alternateOf` says and what a consumer asking "which file
            // is this?" needs. Not `owl:sameAs`, which would licence inferences about the document this
            // block does not intend, and not `prov:atLocation`, which says where to look rather than
            // what it is. No `rdfs:seeAlso` beside it: `seeAlso` asserts no relationship between the two
            // IRIs, so as a second link to the same blob it was a statement that said nothing.
            //
            // The blob is typed because `prov:alternateOf` has `prov:Entity` at both ends; leaving it
            // untyped would make the alternate a dangling node.
            blob?.let {
                add(sourceNode, PROV.ALTERNATE_OF, it)
                add(it, RDF.TYPE, PROV.ENTITY)
            }

            add(commitNode, RDF.TYPE, PROV.ACTIVITY)
            add(commitNode, dctIdentifier, vf.createLiteral(commit.sha))
            commit.committedAt?.let { add(commitNode, PROV.ENDED_AT_TIME, dateTime(it)) }
            commit.commitUrl?.let { add(commitNode, schemaUrl, vf.createIRI(it)) }

            // A name is enough to describe a person and not enough to identify one, so the node is keyed
            // on the address where there is one. `schema:email` and not `bs:email`, which is Backstage's
            // own term: the LeanIX converter already publishes `schema:email` on `arch:Stakeholder` so
            // that people join across notations on more than a label, and this is the same join.
            //
            // An address with no name still gets a node: it identifies the person, which is the harder
            // half, and `schema:name` is simply omitted.
            val authorEmail = canonicalEmail(commit.authorEmail)
            if (commit.authorName != null || authorEmail != null) {
                val author = nodes.person(commit.authorName ?: authorEmail!!, authorEmail)
                add(commitNode, PROV.WAS_ASSOCIATED_WITH, author)
                add(sourceNode, PROV.WAS_ATTRIBUTED_TO, author)
                add(author, RDF.TYPE, PROV.PERSON)
                commit.authorName?.let { add(author, schemaName, vf.createLiteral(it)) }
                authorEmail?.let { add(author, schemaEmail, vf.createLiteral(it)) }
            }
        }
        return sourceNode
    }

    /**
     * The derivation of [derived] from [source] by [run], in the qualified form.
     *
     * ## Why the qualified form at all
     *
     * `prov:wasDerivedFrom` alone cannot say *which activity* a derivation went through, and PROV does
     * not let you infer it: `prov:used` and `prov:wasGeneratedBy` follow *from* a derivation, not the
     * reverse. That was tolerable while a graph held one activity. It never did — a run over thirty-six
     * descriptors emits one conversion activity plus one commit activity per distinct commit — and it
     * matters as soon as an aggregator holds several runs, which is exactly what an incremental re-pull
     * produces: a descriptor whose commit has not moved keeps its source entity, so a later run
     * legitimately re-asserts a derivation an earlier run already asserted.
     *
     * ## Why one shared node, and an IRI rather than a blank node
     *
     * A `prov:Derivation` states which entity was used and which activity did it. It names no derived
     * entity, so every concept lifted out of one file in one run shares one derivation — that is not an
     * approximation, it is what the record says. The alternative costs a node per concept: a
     * 500-entity catalog would carry 500 of them to say one thing 500 times.
     *
     * An IRI and not a blank node, which is the load-bearing half. The point of the qualified form is a
     * graph merged across runs, and a blank node is relabelled on every parse — two runs' descriptions
     * of one derivation could never be recognised as one. Minted from the source and the run, they
     * merge exactly when they should.
     *
     * ## What is deliberately not emitted
     *
     * `prov:hadUsage` and `prov:hadGeneration`. Supplying both makes this a *precise-1* derivation under
     * PROV-CONSTRAINTS, which brings ordering obligations between that usage and that generation, and
     * neither adds anything here: `prov:hadGeneration` is per-derived-entity by construction, so
     * adopting it means giving up the shared node and paying the per-concept cost, and its only content
     * would restate the `prov:wasGeneratedBy` the concept can already carry; `prov:hadUsage` is
     * shareable but would say what `{run} prov:used {source}` already says.
     *
     * @param graph the provenance graph the statements are written into
     * @param baseIri the graph's base, so the nodes match the ones [emit] minted
     * @param derived the concepts derived from this file. Passing the whole set rather than one at a
     *   time is what lets the derivation node be minted once.
     */
    fun emitDerivations(
        graph: IRI,
        baseIri: String,
        derived: Collection<IRI>,
        source: SourceRef,
        run: Run,
    ): Model {
        val model = LinkedHashModel()
        if (derived.isEmpty()) return model

        val nodes = Nodes(baseIri)
        val commitSha = (source.commit ?: run.commit)?.sha
        val sourceNode = nodes.source(source, commitSha)
        val derivation = nodes.derivation(source, commitSha, run)

        model.add(derivation, RDF.TYPE, PROV.DERIVATION, graph)
        // `ENTITY_PROP` is `prov:entity`, the property; `PROV.ENTITY` is `prov:Entity`, the class. A class
        // IRI in the predicate position parses, validates against nothing and means nothing, so the test
        // for this asserts the predicate's IRI string rather than reaching for the same constant.
        model.add(derivation, PROV.ENTITY_PROP, sourceNode, graph)
        model.add(derivation, PROV.HAD_ACTIVITY, nodes.run(run), graph)

        for (concept in derived.distinct()) {
            model.add(concept, PROV.WAS_DERIVED_FROM, sourceNode, graph)
            model.add(concept, PROV.QUALIFIED_DERIVATION, derivation, graph)
        }
        return model
    }

    /**
     * Where a named graph's content came from, for describing that graph as a `prov:Bundle`.
     */
    sealed interface Content {

        /**
         * Lifted from [sources] — a semantic or views graph.
         *
         * A whole-model semantic graph passes every input the conversion read. A per-source semantic
         * graph passes the one it holds the facts of, which is what makes "everything this file
         * produced" a single `GRAPH` clause.
         */
        data class Lifted(val sources: Collection<SourceRef>) : Content

        /**
         * Curated rather than lifted: the `arch:Model` resource, metamodel conformance, folders and
         * their ordering.
         *
         * Derived from the diagram index where the run was given one — see [Run.index] — and from no
         * input where it was not, in which case the graph says only that the run generated it. That is
         * the truth: with no index, the model's identity comes from `--model-id` and its folders from
         * the converter's own layout, and neither is in any file.
         */
        data object Curated : Content
    }

    /**
     * Describes each named graph a conversion wrote, as a `prov:Bundle` in [graph].
     *
     * ## Why the graph is the subject
     *
     * A graph named after the input it was lifted from carries the derivation once, for every triple
     * in it. That is what lets `prov:wasDerivedFrom` on each individual concept become optional rather
     * than load-bearing: with the bundle described, "which input asserted this fact" is answered by the
     * `GRAPH` the fact is in, and the per-concept triple is recoverable with a `CONSTRUCT` over the
     * bundle description. Only two of six converters ever emitted the per-concept form, so the bundle
     * is also the first answer that holds for all of them.
     *
     * ## Typed `prov:Bundle` and not also `prov:Entity`
     *
     * PROV-O declares Bundle a subclass of Entity, so the second type adds nothing a reasoner needs.
     * It would add something a non-reasoning consumer does not want: `?s a prov:Entity` is how one
     * reaches the inputs of a run, and a graph is not an input. The repository node is typed
     * `prov:Collection` alone for the same reason.
     *
     * ## What is deliberately not described
     *
     * The provenance graph itself. It is the graph doing the describing, so a consumer holding it can
     * already name the run — every statement in it does — and a self-description would add a triple no
     * query needs.
     *
     * @param graph the provenance graph the statements are written into
     * @param baseIri the graph's base, so the run and source nodes match the ones [emit] minted
     * @param bundles each graph this conversion wrote, and where its content came from. Keyed by graph
     *   IRI, so a caller cannot describe one graph twice with different derivations.
     */
    fun emitBundles(
        graph: IRI,
        baseIri: String,
        bundles: Map<IRI, Content>,
        run: Run,
    ): Model {
        val model = LinkedHashModel()
        if (bundles.isEmpty()) return model

        val nodes = Nodes(baseIri)
        val runNode = nodes.run(run)

        fun add(s: IRI, p: IRI, o: Value) = model.add(s, p, o, graph)

        // Also typed by [emit], which every call site pairs this with, and RDF is a set so the two
        // coalesce. Stated here so the description stands on its own rather than depending on a
        // second call having been made: `prov:wasGeneratedBy` below would otherwise name an untyped node.
        add(runNode, RDF.TYPE, PROV.ACTIVITY)

        for ((bundle, content) in bundles) {
            add(bundle, RDF.TYPE, PROV.BUNDLE)
            add(bundle, PROV.WAS_GENERATED_BY, runNode)
            // The same value the run's end time carries, for a consumer that should not have to
            // traverse to the activity to date a graph. See the model's own `prov:generatedAtTime`.
            run.endedAt?.let { add(bundle, PROV.GENERATED_AT_TIME, dateTime(it)) }

            val sources = when (content) {
                is Content.Lifted -> content.sources
                Content.Curated -> listOfNotNull(run.index)
            }
            for (source in sources.distinct()) {
                val commit = source.commit ?: run.commit
                // Described here, not only related to. A `Lifted` source was already described by
                // [emit] and re-describing it costs nothing, RDF being a set. The index was not: it is
                // the one input a conversion reads without lifting anything out of it, so without this
                // the curated bundle would be derived from a node carrying no type and no `dct:source`.
                val sourceNode = describeSource(model, graph, nodes, source, commit)
                add(bundle, PROV.WAS_DERIVED_FROM, sourceNode)
                add(runNode, PROV.USED, sourceNode)
            }
        }
        return model
    }

    /**
     * The `prov:Entity` for a source file, so a caller can derive something else from it.
     *
     * Exposed because a source may contain records that are artifacts in their own right — a
     * Structurizr workspace's `!adrs` block holds decision records, and each one is derived from the
     * file it was lifted out of. Saying so needs this exact IRI: minting a parallel entity would put
     * two nodes in the graph for one file and make the derivation point at the wrong one.
     *
     * @param baseIri the same base passed to [emit], from which the node namespace derives
     * @param source the same [SourceRef] passed to [emit]. Taking the whole value rather than a name is
     *   deliberate: the IRI is minted from the repository, the commit and the path, so a caller
     *   reconstructing it from a file name would silently name an entity nothing else asserts.
     * @param commitSha the commit from `Run.commit`, or null when the run has no git provenance. It is
     *   part of the IRI, so passing the wrong value silently names an entity nothing else asserts.
     */
    fun sourceEntityIri(baseIri: String, source: SourceRef, commitSha: String? = null): IRI =
        Nodes(baseIri).source(source, commitSha)

    /**
     * The source entity's fragment.
     *
     * Carries both the commit and the file, because a model built from several files at one commit
     * would otherwise mint a single entity for all of them and claim every view came from the same
     * source.
     *
     * The commit, abbreviated for legibility. The full value is always `dct:identifier` on both the
     * source entity and the commit activity, so nothing has to read it out of an IRI.
     *
     * Twelve characters, not eight. Eight was sized when a source node was a fragment of one model's
     * provenance graph, so the population at risk was one model's inputs. These nodes are now shared
     * across every model and every run in an aggregate, and the sha is what separates two revisions of
     * one file — so the bound is no longer "one conversion" but "every commit that ever touched this
     * path". Twelve costs four bytes and removes the question; git grows its own abbreviation with
     * repository size for the same reason.
     */
    private fun shortSha(sha: String): String = sha.take(12)

    /**
     * Whether [value] can be used as a node IRI.
     *
     * A source map's `repo:` is whatever the puller wrote, and this unit turns it into a subject. An
     * `scp`-style or bare-path value would either throw in [vf] or publish a node nothing can
     * dereference, so an unusable value means the repository is not stated rather than stated wrongly —
     * the same rule [SourceMap.Entry.commitUrl] already applies before composing a forge URL.
     */
    private fun isHttpUrl(value: String): Boolean =
        value.startsWith("http://") || value.startsWith("https://")

    /**
     * The repository's path on its forge — `group/subgroup/name` — for a human-readable label.
     *
     * Generic URL handling rather than forge knowledge: everything after the authority, minus a
     * trailing `.git`. That holds for any forge that puts a project at a path, and where it does not
     * the result is still the best available label for the URL. Null when there is no path to take,
     * so a bare host is not labelled with an empty string.
     */
    private fun projectPath(repoUrl: String): String? =
        repoUrl.substringAfter("://")
            .substringBefore('?')
            .substringBefore('#')
            .substringAfter('/', missingDelimiterValue = "")
            .removeSuffix(".git")
            .trim('/')
            .takeIf { it.isNotEmpty() }

    /** Lowercased, with everything that is not a letter or digit collapsed to `-`. */
    private fun slug(text: String): String =
        text.lowercase()
            .map { if (it.isLetterOrDigit()) it else '-' }
            .joinToString("")
            .trim('-')
            .replace(Regex("-{2,}"), "-")
            .ifEmpty { "source" }

    private fun canonicalEmail(email: String?): String? =
        email?.trim()?.lowercase()?.takeIf { it.contains('@') }

    /** A short stable hash, for a fragment that must not carry the value it stands for. */
    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray())
            .take(4)
            .joinToString("") { "%02x".format(it) }

    /**
     * [value] as an `xsd:dateTime`, or as a plain literal when it is not one.
     *
     * A timestamp reaching here comes from a CI variable or `git log`, so it is normally ISO-8601.
     * Typing an unparseable one anyway would publish a literal whose lexical form contradicts its
     * datatype, which is worse than leaving it untyped.
     */
    private fun dateTime(value: String): Value =
        try {
            OffsetDateTime.parse(value)
            vf.createLiteral(value, XSD.DATETIME)
        } catch (_: java.time.format.DateTimeParseException) {
            vf.createLiteral(value)
        }
}
