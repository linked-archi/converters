package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.RDFS
import org.eclipse.rdf4j.model.vocabulary.XSD
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Unit tests for the PROV description of a conversion.
 *
 * The decision these enforce is [ADR 0008](../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md).
 */
class ConversionProvenanceTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val graph = vf.createIRI("https://example.org/la/bpmn/order-domain/graph/provenance")
    private val modelIri = vf.createIRI("https://example.org/la/bpmn/order-domain")
    private val viewIri = vf.createIRI("https://example.org/la/bpmn/order-domain/view/current")

    private val image = ConversionProvenance.ConverterImage(
        entrypoint = "bpmn2linkedarchi",
        version = "1.4.0",
        reference = "registry.gitlab.com/linked-archi/converters@sha256:89ab",
        revisionUrl = "https://gitlab.com/linked-archi/converters/-/commit/b28afe4",
    )

    private val commit = ConversionProvenance.SourceCommit(
        sha = "8c44d1a4e9f0112233445566778899aabbccddee",
        committedAt = "2026-07-30T12:01:02Z",
        authorName = "A. Author",
        commitUrl = "https://gitlab.com/linked-archi/models/-/commit/8c44d1a4e9",
        repoRoot = "/repo",
        projectUrl = "https://gitlab.com/linked-archi/models",
    )

    /** Where the file sits, which is a per-file fact and therefore not on [commit]. */
    private val source = ConversionProvenance.SourceRef(
        fileName = "process.bpmn",
        repoRelativePath = "models/bpmn/order/process.bpmn",
        blobUrl = "https://gitlab.com/linked-archi/models/-/blob/8c44d1a4e9/models/bpmn/order/process.bpmn",
    )

    /**
     * The same file described as a **pulled** input: repository and content digest both known.
     *
     * Separate from [source] rather than folded into it, so the tests that predate the repository
     * dimension keep exercising the case where it is absent — five of the six converters convert a file
     * committed beside the model outside CI, and there the repository is genuinely unknown.
     */
    private val pulled = source.copy(
        repoUrl = "https://gitlab.com/linked-archi/models",
        contentSha256 = "4c294617b60715c1d218e61164a3abd4808a4284cbc30e6728a01ad9aada4481",
    )

    private fun emit(
        commit: ConversionProvenance.SourceCommit? = null,
        image: ConversionProvenance.ConverterImage = this.image,
        generated: IRI = viewIri,
        startedAt: String? = "2026-08-01T09:14:22Z",
        endedAt: String? = "2026-08-01T09:14:25Z",
        jobUrl: String? = null,
        source: ConversionProvenance.SourceRef = this.source,
    ): Model = ConversionProvenance.emit(
        graph = graph,
        baseIri = base,
        modelIri = modelIri,
        generated = generated,
        source = source,
        run = ConversionProvenance.Run(
            image = image,
            startedAt = startedAt,
            endedAt = endedAt,
            commit = commit,
            jobUrl = jobUrl,
        ),
    )

    private fun Model.subjectsOfType(type: IRI): Set<IRI> =
        filter(null, RDF.TYPE, type).subjects().filterIsInstance<IRI>().toSet()

    private fun Model.oneObject(subject: IRI, predicate: IRI): String? =
        filter(subject, predicate, null).objects().singleOrNull()?.stringValue()

    private val dctSource: IRI = vf.createIRI("http://purl.org/dc/terms/source")
    private val schemaNameIri: IRI = vf.createIRI("https://schema.org/name")
    private val schemaUrlIri: IRI = vf.createIRI("https://schema.org/url")

    /**
     * The provenance node namespace, which is base-scoped rather than graph-scoped.
     *
     * These tests used to name nodes as fragments of [graph]. They are now shared across every model and
     * run, so they hang off [base] — and the tests derive them through [ConversionProvenance.Nodes]
     * rather than spelling them out, so an IRI shape change shows up as a behaviour failure rather than
     * as forty string mismatches.
     */
    private val nodes = ConversionProvenance.Nodes(base)

    /**
     * The run activity, found rather than reconstructed.
     *
     * The run node is keyed on what distinguishes one run from another — the job URL, else the start time
     * and image — so a test that varies any of those cannot also spell the IRI out without restating the
     * keying rule in every assertion. It is the only activity that `prov:used` anything; a commit activity
     * does not. The keying itself is asserted directly, in its own tests below.
     */
    private fun Model.runActivity(): IRI =
        filter(null, PROV.USED, null).subjects().filterIsInstance<IRI>().distinct().single()

    /** The agent, likewise found: one `prov:SoftwareAgent` per description. */
    private fun Model.agentNode(): IRI =
        filter(null, RDF.TYPE, PROV.SOFTWARE_AGENT).subjects().filterIsInstance<IRI>().single()

    // ── Everything lands in the provenance graph ─────────────────────────────

    @Test
    fun `every statement is written into the provenance graph`() {
        val model = emit(commit)
        assertTrue(model.isNotEmpty())
        assertTrue(
            model.all { it.context == graph },
            "provenance must not leak outside its named graph",
        )
    }

    /**
     * The minting policy, which is now **one base-scoped namespace** rather than fragments of the
     * per-model provenance graph.
     *
     * ADR 0008 §2 originally required the latter, on the premise that provenance is not accumulated
     * across runs. The aggregating consumer these graphs are published for breaks that premise, and a
     * graph-scoped node made a file read by two models into two unrelated entities. What survives of the
     * original intent is the part that mattered: **one namespace, so a caller never has to know a second
     * IRI scheme.**
     *
     * Minting and referencing stay distinct. A repository URL and a blob URL are IRIs the *source*
     * supplied; this unit copies them in order to say something about them, and typing a node you
     * reference is what stops the reference dangling. Satisfying the letter of a "nothing outside the
     * namespace" rule would mean pointing `prov:alternateOf` at an untyped node — worse output for a
     * tidier test. So the allowlist is exactly the values the fixture handed in.
     */
    @Test
    fun `every minted node lives in one base-scoped namespace, so there is one minting policy`() {
        val prefix = "${base}provenance/"
        val supplied = setOfNotNull(
            modelIri.stringValue(),
            viewIri.stringValue(),
            source.repoUrl,
            source.blobUrl,
        )
        val minted = emit(commit).subjects().filterIsInstance<IRI>()
            .filterNot { it.stringValue() in supplied }
        assertTrue(minted.isNotEmpty())
        assertTrue(
            minted.all { it.stringValue().startsWith(prefix) },
            "expected only nodes under $prefix, got $minted",
        )
        // And none of them is a fragment of the graph any more, which is the change.
        assertTrue(
            minted.none { it.stringValue().startsWith(graph.stringValue()) },
            "a provenance node must not be namespaced by the model that emitted it: $minted",
        )
    }

    @Test
    fun `one file at one commit is one node, whichever model read it`() {
        // The defect a per-model fragment guaranteed: two models reading the same file minted two
        // unrelated entities for it, so an aggregate could not ask "everything derived from this file".
        val other = vf.createIRI("https://example.org/la/backstage/service-catalog/graph/provenance")
        val fromOne = ConversionProvenance.emit(
            graph = graph, baseIri = base, modelIri = modelIri,
            source = source, run = ConversionProvenance.Run(image = image, commit = commit),
        )
        val fromAnother = ConversionProvenance.emit(
            graph = other, baseIri = base, modelIri = vf.createIRI("https://example.org/la/backstage/service-catalog"),
            source = source, run = ConversionProvenance.Run(image = image, commit = commit),
        )
        // A source file is `prov:Entity` + `schema:name`: the type alone also matches the upstream blob,
        // and `schema:name` alone also matches the repository, the author and the agent.
        fun sourceEntity(m: Model) = m.subjectsOfType(PROV.ENTITY)
            .single { m.contains(it, schemaNameIri, null) }

        assertEquals(sourceEntity(fromOne), sourceEntity(fromAnother))
        // The statements still land in each model's own graph, so a model's description stays whole.
        assertTrue(fromOne.all { it.context == graph })
        assertTrue(fromAnother.all { it.context == other })
    }

    @Test
    fun `two runs are two activities, so merging their descriptions does not fuse them`() {
        // `#run` was a constant fragment, so a merge produced one activity carrying two start times, two
        // end times and two job URLs — the ambiguity ADR 0008 removes from `dct:created`, one level up.
        val first = emit(commit, jobUrl = "https://gitlab.com/g/p/-/jobs/1", startedAt = "2026-08-01T09:00:00Z")
        val second = emit(commit, jobUrl = "https://gitlab.com/g/p/-/jobs/2", startedAt = "2026-08-02T09:00:00Z")
        assertTrue(first.runActivity() != second.runActivity(), "two jobs are two runs")

        val merged = org.eclipse.rdf4j.model.impl.LinkedHashModel().apply { addAll(first); addAll(second) }
        merged.filter(null, RDF.TYPE, PROV.ACTIVITY).subjects().forEach { activity ->
            assertTrue(
                merged.filter(activity, PROV.STARTED_AT_TIME, null).objects().size <= 1,
                "$activity carries more than one start time after a merge",
            )
        }
    }

    @Test
    fun `one run converting several models is one activity`() {
        // The other half: `dct:identifier` carrying the job URL used to be the only way to *infer* that
        // three models' descriptions referred to one run. Now they name it.
        val run = ConversionProvenance.Run(image = image, startedAt = "2026-08-01T09:00:00Z", jobUrl = "https://gitlab.com/g/p/-/jobs/1")
        val a = ConversionProvenance.emit(graph = graph, baseIri = base, modelIri = modelIri, source = source, run = run)
        val b = ConversionProvenance.emit(
            graph = vf.createIRI("https://example.org/la/bpmn/other/graph/provenance"),
            baseIri = base, modelIri = vf.createIRI("https://example.org/la/bpmn/other"), source = source, run = run,
        )
        assertEquals(a.runActivity(), b.runActivity())
        assertEquals(a.agentNode(), b.agentNode(), "one image is one agent")
    }

    @Test
    fun `a referenced repository or blob is described but never minted`() {
        val model = emit(commit, source = pulled)
        // Both appear as subjects, because a reference nothing types is a dangling node.
        assertEquals(PROV.ENTITY, model.filter(vf.createIRI(pulled.blobUrl!!), RDF.TYPE, null).objects().single())
        assertTrue(model.contains(vf.createIRI(pulled.repoUrl!!), RDF.TYPE, PROV.COLLECTION))
        // And neither was invented here: both are exactly the strings the source handed in.
        assertEquals(
            "https://gitlab.com/linked-archi/models",
            pulled.repoUrl,
            "the repository IRI must be the source's own value, not a composed one",
        )
    }

    // ── The run ──────────────────────────────────────────────────────────────

    @Test
    fun `the run is an activity carrying its start and end`() {
        val model = emit()
        assertEquals(setOf(model.runActivity()), model.subjectsOfType(PROV.ACTIVITY))
        assertEquals("2026-08-01T09:14:22Z", model.oneObject(model.runActivity(), PROV.STARTED_AT_TIME))
        assertEquals("2026-08-01T09:14:25Z", model.oneObject(model.runActivity(), PROV.ENDED_AT_TIME))
    }

    @Test
    fun `run times are typed as xsd dateTime`() {
        val model = emit()
        val started = model.filter(model.runActivity(), PROV.STARTED_AT_TIME, null).objects().single()
        assertEquals(XSD.DATETIME, (started as org.eclipse.rdf4j.model.Literal).datatype)
    }

    @Test
    fun `an unparseable timestamp is left untyped rather than published as a false dateTime`() {
        val model = emit(startedAt = "last Tuesday", endedAt = null)
        val started = model.filter(model.runActivity(), PROV.STARTED_AT_TIME, null).objects().single()
        assertEquals(XSD.STRING, (started as org.eclipse.rdf4j.model.Literal).datatype)
    }

    @Test
    fun `omitting the times omits them rather than inventing a clock reading`() {
        val model = emit(startedAt = null, endedAt = null)
        assertNull(model.oneObject(model.runActivity(), PROV.STARTED_AT_TIME))
        assertNull(model.oneObject(model.runActivity(), PROV.ENDED_AT_TIME))
        assertNull(model.oneObject(modelIri, PROV.GENERATED_AT_TIME))
    }

    @Test
    fun `the model carries generatedAtTime so a consumer need not traverse to the activity`() {
        val model = emit()
        assertEquals("2026-08-01T09:14:25Z", model.oneObject(modelIri, PROV.GENERATED_AT_TIME))
        assertEquals(
            model.oneObject(model.runActivity(), PROV.ENDED_AT_TIME),
            model.oneObject(modelIri, PROV.GENERATED_AT_TIME),
            "the shortcut must agree with the activity it summarises",
        )
    }

    @Test
    fun `a job url is recorded so two models describing one run are correlatable`() {
        val model = emit(jobUrl = "https://gitlab.com/g/p/-/jobs/9182734")
        assertEquals(
            "https://gitlab.com/g/p/-/jobs/9182734",
            model.oneObject(model.runActivity(), vf.createIRI("http://purl.org/dc/terms/identifier")),
        )
    }

    // ── The agent is the image ───────────────────────────────────────────────

    @Test
    fun `the agent is the image, named by the entrypoint that ran`() {
        val model = emit()
        val agent = model.agentNode()
        assertTrue(model.contains(agent, RDF.TYPE, PROV.SOFTWARE_AGENT))
        assertEquals("bpmn2linkedarchi", model.oneObject(agent, vf.createIRI("https://schema.org/name")))
        assertEquals("1.4.0", model.oneObject(agent, vf.createIRI("https://schema.org/softwareVersion")))
        assertEquals(
            "registry.gitlab.com/linked-archi/converters@sha256:89ab",
            model.oneObject(agent, vf.createIRI("http://purl.org/dc/terms/identifier")),
        )
        assertTrue(model.contains(model.runActivity(), PROV.WAS_ASSOCIATED_WITH, agent))
    }

    @Test
    fun `the converter revision is the agent's url, not a second identifier`() {
        val model = emit()
        val dctIdentifier = vf.createIRI("http://purl.org/dc/terms/identifier")
        assertEquals(
            1,
            model.filter(model.agentNode(), dctIdentifier, null).size,
            "two identifiers on one subject is the ambiguity this design removes",
        )
        assertEquals(
            "https://gitlab.com/linked-archi/converters/-/commit/b28afe4",
            model.oneObject(model.agentNode(), schemaUrlIri),
        )
        // `rdfs:seeAlso` said only "related information". `schema:url` says this is the agent's page.
        assertTrue(model.filter(model.agentNode(), RDFS.SEEALSO, null).isEmpty())
    }

    @Test
    fun `an unidentifiable image makes no claim, but still reports its version`() {
        val model = emit(image = ConversionProvenance.ConverterImage("bpmn2linkedarchi", version = "1.4.0"))
        val agent = model.agentNode()
        assertNull(model.oneObject(agent, vf.createIRI("http://purl.org/dc/terms/identifier")))
        assertNull(model.oneObject(agent, schemaUrlIri))
        assertEquals("1.4.0", model.oneObject(agent, vf.createIRI("https://schema.org/softwareVersion")))
    }

    // ── Derivation from the source at its commit ─────────────────────────────

    @Test
    fun `the generated view is derived from the source and generated by the run`() {
        val model = emit(commit)
        val source = model.filter(model.runActivity(), PROV.USED, null).objects().single()
        assertTrue(model.contains(viewIri, PROV.WAS_GENERATED_BY, model.runActivity()))
        assertTrue(model.contains(viewIri, PROV.WAS_DERIVED_FROM, source))
    }

    @Test
    fun `the source entity carries the commit and the repo-relative path`() {
        val model = emit(commit)
        // The path, not the name: two files called alike in different directories must not collapse
        // into one entity carrying both paths.
        val source = nodes.source(this.source, commit.sha)
        assertTrue(model.contains(source, RDF.TYPE, PROV.ENTITY), "expected $source in ${model.subjects()}")
        assertEquals("models/bpmn/order/process.bpmn", model.oneObject(source, schemaNameIri))
        assertEquals(commit.sha, model.oneObject(source, vf.createIRI("http://purl.org/dc/terms/identifier")))
    }

    @Test
    fun `the source entity's path and its IRI always describe the same file`() {
        // The defect this guards against looked correct at a glance: the IRI was minted per file and
        // the payload was read off the run, so a 36-file conversion produced 36 correctly-named
        // entities that all reported the first file's path. Asserting the two agree is the check that
        // was missing; asserting it per file is what makes it a check rather than a coincidence.
        val files = listOf(
            ConversionProvenance.SourceRef("a.bpmn", "catalogs/one/a.bpmn"),
            ConversionProvenance.SourceRef("b.bpmn", "catalogs/two/b.bpmn"),
            ConversionProvenance.SourceRef("c.bpmn", "catalogs/three/c.bpmn"),
        )
        val merged = org.eclipse.rdf4j.model.impl.LinkedHashModel()
        files.forEach { merged.addAll(emit(commit, source = it)) }

        val entities = merged.subjectsOfType(PROV.ENTITY)
        // Restricted to the source entities: `schema:name` also labels the repository, the commit
        // author and the converter agent, so an unrestricted filter would count those too.
        val paths = entities.mapNotNull { merged.oneObject(it, schemaNameIri) }.toSet()
        assertEquals(files.size, entities.size, "one source entity per file, got $entities")
        assertEquals(
            entities.size,
            paths.size,
            "as many distinct paths as entities, or some entity is describing another's file: $paths",
        )
        // And each entity reports its own file rather than merely a distinct one.
        files.forEach { ref ->
            val entity = ConversionProvenance.sourceEntityIri(base, ref, commit.sha)
            assertEquals(
                ref.repoRelativePath,
                merged.oneObject(entity, schemaNameIri),
                "$entity must report the file its IRI is minted from",
            )
        }
    }

    @Test
    fun `two files sharing a name are two entities, because the path is the identity`() {
        // 44 repositories each publishing `catalog-info.yaml` is the ordinary case for a pulled
        // catalog. Keyed on the name, all 44 would be one entity carrying 44 `dct:source` values.
        val a = emit(commit, source = ConversionProvenance.SourceRef("catalog-info.yaml", "catalogs/one/catalog-info.yaml"))
        val b = emit(commit, source = ConversionProvenance.SourceRef("catalog-info.yaml", "catalogs/two/catalog-info.yaml"))
        assertTrue(
            a.subjectsOfType(PROV.ENTITY).single() != b.subjectsOfType(PROV.ENTITY).single(),
            "same name, different directories: these are two files",
        )
    }

    // ── The repository dimension ─────────────────────────────────────────────

    /** A pulled descriptor: its own repository and its own commit, the way a source map supplies it. */
    private fun descriptor(repo: String, sha: String) = ConversionProvenance.SourceRef(
        fileName = "catalog-info.yaml",
        // The path *inside its own repository*, which for a Backstage descriptor is this same string in
        // every repository — so `dct:source` cannot discriminate and the repository must.
        repoRelativePath = "catalog-info.yaml",
        repoUrl = "https://gitlab.com/linked-archi/$repo",
        commit = commit.copy(sha = sha),
    )

    @Test
    fun `two same-named descriptors from different repositories each report their own repository`() {
        val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
        val orders = descriptor("order-service", "4f2c1ab8e0d1c2b3a4958677889900aabbccddee")
        val payments = descriptor("payment-service", "9b7d31e5aa02f4c8b1e6d90a7c3f25b8e04d1a66")

        val merged = org.eclipse.rdf4j.model.impl.LinkedHashModel()
        merged.addAll(emit(commit, source = orders))
        merged.addAll(emit(commit, source = payments))

        assertEquals(2, merged.filter(null, dctIsPartOf, null).subjects().size, "two files, two entities")
        listOf(orders, payments).forEach { ref ->
            val entity = ConversionProvenance.sourceEntityIri(base, ref, ref.commit!!.sha)
            assertEquals(
                ref.repoUrl,
                merged.oneObject(entity, dctIsPartOf),
                "$entity must report the repository it was read from",
            )
        }
    }

    /**
     * The conflation the repository-in-the-IRI fixes, kept as a test because it is the case that made
     * asserting the repository in triples insufficient on its own.
     *
     * While the entity was keyed on the path and the commit only, two descriptors from different
     * repositories sharing a path collided whenever their commits shared a short sha — and the single
     * surviving node then carried two `dct:isPartOf` values, saying a file is part of two repositories.
     * A false statement, not an ambiguous one. Keying the IRI on the repository is what makes it
     * unavailable rather than merely unlikely.
     */
    @Test
    fun `same path and same commit in two repositories are still two entities`() {
        val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
        val sha = "4f2c1ab8e0d1c2b3a4958677889900aabbccddee"
        val orders = descriptor("order-service", sha)
        val payments = descriptor("payment-service", sha)
        val merged = org.eclipse.rdf4j.model.impl.LinkedHashModel()
        merged.addAll(emit(commit, source = orders))
        merged.addAll(emit(commit, source = payments))

        assertEquals(2, merged.filter(null, dctIsPartOf, null).subjects().size)
        // And no node claims two repositories, which is the statement that used to be false.
        merged.filter(null, dctIsPartOf, null).subjects().forEach { entity ->
            assertEquals(
                1,
                merged.filter(entity, dctIsPartOf, null).objects().size,
                "$entity must be part of exactly one repository",
            )
        }
    }

    @Test
    fun `the repository is a collection carrying its project path`() {
        val model = emit(commit, source = pulled)
        val repository = vf.createIRI(pulled.repoUrl!!)
        assertTrue(model.contains(repository, RDF.TYPE, PROV.COLLECTION))
        // Scheme and host stripped, which is generic URL handling rather than forge knowledge.
        assertEquals("linked-archi/models", model.oneObject(repository, vf.createIRI("https://schema.org/name")))
    }

    @Test
    fun `a repository is not typed as an entity, so enumerating source files still works`() {
        // `?s a prov:Entity` is how a consumer lists the files a graph was built from. PROV-O makes
        // Collection a subclass of Entity, so the repository is still an entity to a reasoner without
        // being one to that query.
        val model = emit(commit, source = pulled)
        val repository = vf.createIRI(pulled.repoUrl!!)
        assertFalse(model.contains(repository, RDF.TYPE, PROV.ENTITY))
    }

    @Test
    fun `no repository is stated when the run does not know one`() {
        // Five of the six converters convert a file committed beside the model, and outside CI there is
        // no forge to name. Silence rather than a guessed or empty value.
        val model = emit(commit)
        assertTrue(
            model.filter(null, vf.createIRI("http://purl.org/dc/terms/isPartOf"), null).isEmpty(),
            "a run with no repository must not assert one",
        )
        assertTrue(model.subjectsOfType(PROV.COLLECTION).isEmpty())
    }

    @Test
    fun `a repository value that is not an http URL is not made a subject`() {
        // A source map's `repo:` is whatever the puller wrote. An scp-style remote would either throw
        // in the value factory or publish a node nothing can dereference, so it is left unstated.
        val model = emit(commit, source = source.copy(repoUrl = "git@gitlab.com:linked-archi/models.git"))
        assertTrue(
            model.filter(null, vf.createIRI("http://purl.org/dc/terms/isPartOf"), null).isEmpty(),
            "an unusable repository value must be dropped, not published",
        )
    }

    // ── The upstream file, and the bytes ─────────────────────────────────────

    @Test
    fun `the blob URL is asserted as the same document, not merely seen also`() {
        val model = emit(commit)
        val entity = ConversionProvenance.sourceEntityIri(base, source, commit.sha)
        val blob = vf.createIRI(source.blobUrl!!)
        assertTrue(model.contains(entity, PROV.ALTERNATE_OF, blob), "expected prov:alternateOf $blob")
        // Typed, because prov:alternateOf has prov:Entity at both ends.
        assertTrue(model.contains(blob, RDF.TYPE, PROV.ENTITY))
        // And *not* also under `rdfs:seeAlso`. A second link to the same blob under a predicate that
        // asserts no relationship added a statement that said nothing; `prov:alternateOf` above and
        // `dct:source` below are the two that do.
        assertTrue(
            model.filter(entity, RDFS.SEEALSO, null).isEmpty(),
            "the source entity must not link the blob under a predicate that asserts nothing",
        )
    }

    @Test
    fun `the source entity carries no dct source, because it is the file rather than derived from it`() {
        // It began as `dct:source "catalog-info.yaml"` — the same string for every descriptor in a pulled
        // catalog, identifying nothing. Pointing it at the blob instead would have said the file was
        // derived from itself: `prov:alternateOf` already says the two IRIs denote one document. The
        // derivation belongs to the *output*, and `prov:wasDerivedFrom` carries it there.
        val model = emit(commit)
        val entity = ConversionProvenance.sourceEntityIri(base, source, commit.sha)
        assertTrue(model.filter(entity, dctSource, null).isEmpty())
        assertTrue(model.contains(viewIri, PROV.WAS_DERIVED_FROM, entity), "the output names the source")
    }

    @Test
    fun `a source file is enumerable as prov Entity plus schema name, the blob having only a type`() {
        // What replaced `dct:source` as the discriminator, now that it is gone from this node.
        val model = emit(commit)
        val entity = ConversionProvenance.sourceEntityIri(base, source, commit.sha)
        val blob = vf.createIRI(source.blobUrl!!)
        assertEquals(
            setOf(entity),
            model.subjectsOfType(PROV.ENTITY).filter { model.contains(it, schemaNameIri, null) }.toSet(),
        )
        assertTrue(model.contains(blob, RDF.TYPE, PROV.ENTITY))
        assertTrue(model.filter(blob, schemaNameIri, null).isEmpty(), "the blob must stay unlabelled")
    }

    @Test
    fun `the identifying path stays a statement, so no consumer parses it back out of the blob URL`() {
        val model = emit(commit, source = pulled)
        val entity = ConversionProvenance.sourceEntityIri(base, pulled, commit.sha)
        // The value `dct:source` used to carry, under a predicate that describes it.
        assertEquals("models/bpmn/order/process.bpmn", model.oneObject(entity, schemaNameIri))
    }

    @Test
    fun `no alternate is asserted when the commit tracks no publishable path`() {
        // `GitProvenance.locate` leaves `blobUrl` null when the commit does not track the file, so a
        // URL that would 404 by construction is never claimed to be the same document.
        val model = emit(commit, source = ConversionProvenance.SourceRef("stray.bpmn", "stray.bpmn"))
        assertTrue(model.filter(null, PROV.ALTERNATE_OF, null).isEmpty())
        assertTrue(model.filter(null, RDFS.SEEALSO, null).objects().none { it.stringValue().contains("/-/blob/") })
    }

    @Test
    fun `the content digest is emitted under schema sha256, leaving dct identifier to the commit`() {
        val model = emit(commit, source = pulled)
        val entity = ConversionProvenance.sourceEntityIri(base, pulled, commit.sha)
        assertEquals(pulled.contentSha256, model.oneObject(entity, vf.createIRI("https://schema.org/sha256")))
        // Two identifiers on one subject is the ambiguity ADR 0008 removed; the commit keeps the term.
        assertEquals(commit.sha, model.oneObject(entity, vf.createIRI("http://purl.org/dc/terms/identifier")))
    }

    @Test
    fun `no digest is claimed when nobody recorded one`() {
        val model = emit(commit)
        assertTrue(model.filter(null, vf.createIRI("https://schema.org/sha256"), null).isEmpty())
    }

    // ── Qualified derivation ─────────────────────────────────────────────────

    private val run = ConversionProvenance.Run(
        image = image, startedAt = "2026-08-01T09:14:22Z", commit = commit, jobUrl = "https://gitlab.com/g/p/-/jobs/1",
    )

    private fun derivations(vararg concepts: String): Model = ConversionProvenance.emitDerivations(
        graph = graph, baseIri = base, source = source, run = run,
        derived = concepts.map { vf.createIRI("https://example.org/la/bpmn/order-domain/element/$it") },
    )

    @Test
    fun `a derived concept carries both the plain and the qualified form`() {
        val model = derivations("a")
        val concept = vf.createIRI("https://example.org/la/bpmn/order-domain/element/a")
        val entity = nodes.source(source, commit.sha)

        assertTrue(model.contains(concept, PROV.WAS_DERIVED_FROM, entity), "the unqualified form stays")
        val derivation = model.filter(concept, PROV.QUALIFIED_DERIVATION, null).objects().single() as IRI
        assertTrue(model.contains(derivation, RDF.TYPE, PROV.DERIVATION))
        // The qualified node names the same source the unqualified predicate does — the invariant that
        // makes the two forms agree rather than describe different things.
        assertEquals(entity, model.filter(derivation, PROV.ENTITY_PROP, null).objects().single())
        assertEquals(nodes.run(run), model.filter(derivation, PROV.HAD_ACTIVITY, null).objects().single())
    }

    @Test
    fun `one derivation node serves every concept from one file`() {
        // Not a blank node per concept: a Derivation names no derived entity, so sharing is what the
        // record says rather than an approximation — and a 500-entity catalog would otherwise carry 500.
        val model = derivations("a", "b", "c")
        assertEquals(
            1,
            model.filter(null, RDF.TYPE, PROV.DERIVATION).subjects().size,
            "three concepts from one file in one run is one derivation",
        )
        assertEquals(3, model.filter(null, PROV.QUALIFIED_DERIVATION, null).subjects().size)
    }

    @Test
    fun `the derivation node is an IRI, so two runs' descriptions of it can merge`() {
        // A blank node is relabelled on every parse, so two runs could never be seen to describe one
        // derivation — which is the entire reason for wanting the qualified form in an aggregate.
        val derivation = derivations("a").filter(null, RDF.TYPE, PROV.DERIVATION).subjects().single()
        assertTrue(derivation is IRI, "a blank node cannot survive a merge")
        assertTrue(derivation.stringValue().startsWith("${base}provenance/derivation/"))
    }

    @Test
    fun `two runs deriving one file produce two derivations, distinguishable by activity`() {
        val later = run.copy(jobUrl = "https://gitlab.com/g/p/-/jobs/2")
        val merged = org.eclipse.rdf4j.model.impl.LinkedHashModel().apply {
            addAll(derivations("a"))
            addAll(ConversionProvenance.emitDerivations(
                graph = graph, baseIri = base, source = source, run = later,
                derived = listOf(vf.createIRI("https://example.org/la/bpmn/order-domain/element/a")),
            ))
        }
        val byActivity = merged.filter(null, PROV.HAD_ACTIVITY, null).objects()
        assertEquals(2, merged.filter(null, RDF.TYPE, PROV.DERIVATION).subjects().size)
        assertEquals(2, byActivity.size, "each derivation names the run that made it")
        // The source entity is unchanged across runs, which is what makes the pair comparable at all.
        assertEquals(1, merged.filter(null, PROV.ENTITY_PROP, null).objects().size)
    }

    @Test
    fun `nothing derived means no derivation node`() {
        assertTrue(derivations().isEmpty(), "an empty set must not mint a node nothing points at")
    }

    @Test
    fun `the qualified derivation uses PROV properties, not PROV classes, as predicates`() {
        // This caught a real defect: `PROV.ENTITY` is `prov:Entity`, the class, and `PROV.ENTITY_PROP` is
        // `prov:entity`, the property. The first emitted a class IRI in the predicate position — valid
        // RDF, silently meaningless, and invisible to any test that reached for the same constant it was
        // written with. Asserting the IRI string is what makes the two impossible to confuse.
        val model = derivations("a")
        val predicates = model.predicates().map { it.stringValue() }.toSet()
        assertTrue(
            "http://www.w3.org/ns/prov#entity" in predicates,
            "expected the lowercase property prov:entity, got $predicates",
        )
        assertFalse(
            "http://www.w3.org/ns/prov#Entity" in predicates,
            "prov:Entity is a class and must never appear as a predicate",
        )
    }

    @Test
    fun `no usage or generation is emitted, so the derivation stays imprecise by choice`() {
        // Both would make this a precise-1 derivation under PROV-CONSTRAINTS, with ordering obligations,
        // and `hadGeneration` is per-derived-entity so it would forfeit the shared node.
        val model = derivations("a", "b")
        assertTrue(model.filter(null, PROV.HAD_USAGE, null).isEmpty())
        assertTrue(model.filter(null, PROV.HAD_GENERATION, null).isEmpty())
    }

    @Test
    fun `the commit is an activity attributed to its author by name only`() {
        val model = emit(commit)
        val commitNode = nodes.commit(commit.sha)
        assertTrue(model.contains(commitNode, RDF.TYPE, PROV.ACTIVITY))
        assertEquals("2026-07-30T12:01:02Z", model.oneObject(commitNode, PROV.ENDED_AT_TIME))

        val author = model.filter(commitNode, PROV.WAS_ASSOCIATED_WITH, null).objects().single() as IRI
        assertTrue(model.contains(author, RDF.TYPE, PROV.PERSON))
        assertEquals("A. Author", model.oneObject(author, vf.createIRI("https://schema.org/name")))
    }

    @Test
    fun `the author's name and address are split, and the address is what identifies them`() {
        // End to end, because the split happens in GitProvenance and the emission here, so neither unit
        // alone can show the two halves reach the right fields.
        val detected = GitProvenance.detect(
            File("/repo/models/bpmn/order/process.bpmn"),
            mapOf(
                "CI_COMMIT_SHA" to commit.sha,
                "CI_COMMIT_AUTHOR" to "A. Author <author@example.org>",
                "CI_PROJECT_DIR" to "/repo",
            ),
        ) { _, _ -> null }
        val model = emit(detected)
        val author = model.subjectsOfType(PROV.PERSON).single()

        // The address identifies, so it keys the node and is published for others to join on.
        assertEquals("person/author%40example.org", author.stringValue().substringAfter("/provenance/"))
        assertEquals("author@example.org", model.oneObject(author, vf.createIRI("https://schema.org/email")))
        // The name describes. Read off the person node specifically: `schema:name` also labels the
        // converter agent and the source file.
        assertEquals("A. Author", model.oneObject(author, schemaNameIri))
        // And neither half leaked into the other's field.
        assertFalse(model.oneObject(author, schemaNameIri)!!.contains("@"))
    }

    @Test
    fun `one person keeps one IRI when they change their display name`() {
        // The defect this fixes: keyed on the name, every author who ever adjusted `user.name` became
        // several people, and no query could gather their commits.
        fun personOf(name: String) = emit(commit.copy(authorName = name, authorEmail = "author@example.org"))
            .subjectsOfType(PROV.PERSON).single()

        assertEquals(personOf("A. Author"), personOf("Alice Author"))
    }

    @Test
    fun `an address differing only in case is one person`() {
        fun emitted(email: String): Pair<IRI, String> {
            val model = emit(commit.copy(authorEmail = email))
            val person = model.subjectsOfType(PROV.PERSON).single()
            return person to model.oneObject(person, vf.createIRI("https://schema.org/email"))!!
        }

        assertEquals(emitted("Author@Example.org"), emitted("author@example.org"))
        assertNotEquals(
            emitted("a+b@example.org").first,
            emitted("a-b@example.org").first,
            "replacing punctuation must not collapse distinct addresses",
        )
    }

    @Test
    fun `with no address the person is still keyed on the name, as before`() {
        // A local `git log` on a repo with no `user.email`, or a source map written before addresses were
        // recorded. The node is a digest of the name, which is what it has always been.
        val model = emit(commit.copy(authorName = "A. Author", authorEmail = null))
        val author = model.subjectsOfType(PROV.PERSON).single()
        assertEquals("A. Author", model.oneObject(author, schemaNameIri))
        assertNull(model.oneObject(author, vf.createIRI("https://schema.org/email")))
        assertFalse(author.stringValue().contains("@"), "no address means no address in the IRI")
    }

    @Test
    fun `an address with no name still identifies a person`() {
        val model = emit(commit.copy(authorName = null, authorEmail = "author@example.org"))
        val author = model.subjectsOfType(PROV.PERSON).single()
        assertEquals("author@example.org", model.oneObject(author, vf.createIRI("https://schema.org/email")))
        assertNull(model.oneObject(author, schemaNameIri), "no name to state, so none is stated")
    }

    @Test
    fun `without a commit the source is still described, from the file name`() {
        // No commit means no repository was located, which is what `GitProvenance.locate` returns a
        // name-only ref for.
        val model = emit(commit = null, source = ConversionProvenance.SourceRef("process.bpmn"))
        val source = nodes.source(ConversionProvenance.SourceRef("process.bpmn"), null)
        assertTrue(model.contains(source, RDF.TYPE, PROV.ENTITY))
        assertEquals("process.bpmn", model.oneObject(source, schemaNameIri))
        assertTrue(model.subjectsOfType(PROV.ACTIVITY).none { it.stringValue().contains("/provenance/commit/") })
        assertTrue(model.subjectsOfType(PROV.PERSON).isEmpty())
    }

    @Test
    fun `two files at one commit get one source entity each`() {
        val run = ConversionProvenance.Run(image = image, commit = commit)
        val a = ConversionProvenance.emit(
            graph = graph, baseIri = base, modelIri = modelIri, generated = viewIri,
            source = ConversionProvenance.SourceRef("order.bpmn", "models/order.bpmn"), run = run,
        )
        val b = ConversionProvenance.emit(
            graph = graph, baseIri = base, modelIri = modelIri, generated = viewIri,
            source = ConversionProvenance.SourceRef("invoice.bpmn", "models/invoice.bpmn"), run = run,
        )
        val entityOf = { m: Model -> m.subjectsOfType(PROV.ENTITY).single() }
        assertTrue(
            entityOf(a) != entityOf(b),
            "one entity for both files would claim every view came from the same source",
        )
    }

    @Test
    fun `the blob url is the file's, not the run's`() {
        val model = emit(commit)
        assertEquals(source.blobUrl, model.oneObject(nodes.source(source, commit.sha), PROV.ALTERNATE_OF))
    }

    @Test
    fun `a source with no blob url is described by its path, with nothing linked`() {
        // `GitProvenance.locate` leaves `blobUrl` null when the commit does not track the file, so no URL
        // is constructed that would 404 — and with no blob there is no alternate to assert.
        val stray = ConversionProvenance.SourceRef("stray.bpmn", "stray.bpmn")
        val model = emit(commit, source = stray)
        val entity = nodes.source(stray, commit.sha)
        assertEquals("stray.bpmn", model.oneObject(entity, schemaNameIri))
        assertNull(model.oneObject(entity, PROV.ALTERNATE_OF))
        assertNull(model.oneObject(entity, RDFS.SEEALSO))
    }

    @Test
    fun `a model with no named view is itself the generated resource`() {
        val model = emit(generated = modelIri)
        assertTrue(model.contains(modelIri, PROV.WAS_GENERATED_BY, model.runActivity()))
    }

    // ── Each graph, as a bundle ──────────────────────────────────────────────

    private val gSemantic = vf.createIRI("https://example.org/la/bpmn/order-domain/graph/semantic")
    private val gViews = vf.createIRI("https://example.org/la/bpmn/order-domain/graph/views")
    private val gModel = vf.createIRI("https://example.org/la/bpmn/order-domain/graph/model")

    /** The index the run was given, as a located input — the curated graph's only source. */
    private val index = ConversionProvenance.SourceRef(
        fileName = "diagram-index.yaml",
        repoRelativePath = "models/bpmn/diagram-index.yaml",
    )

    private fun bundles(
        vararg entries: Pair<IRI, ConversionProvenance.Content>,
        run: ConversionProvenance.Run = this.run,
    ): Model = ConversionProvenance.emitBundles(
        graph = graph, baseIri = base, bundles = entries.toMap(), run = run,
    )

    @Test
    fun `every graph a conversion wrote says which run generated it and when`() {
        val model = bundles(
            gSemantic to ConversionProvenance.Content.Lifted(listOf(source)),
            gViews to ConversionProvenance.Content.Lifted(listOf(source)),
            gModel to ConversionProvenance.Content.Curated,
            run = run.copy(endedAt = "2026-08-01T09:14:25Z"),
        )
        for (g in listOf(gSemantic, gViews, gModel)) {
            assertTrue(model.contains(g, RDF.TYPE, PROV.BUNDLE), "$g must be a prov:Bundle")
            assertEquals(nodes.run(run), model.filter(g, PROV.WAS_GENERATED_BY, null).objects().single())
            assertEquals("2026-08-01T09:14:25Z", model.oneObject(g, PROV.GENERATED_AT_TIME))
        }
        assertTrue(model.all { it.context == graph }, "bundle descriptions belong in the provenance graph")
    }

    @Test
    fun `a bundle is not also typed prov Entity, which is how one reaches a run's inputs`() {
        // PROV-O makes Bundle a subclass of Entity, so the second type adds nothing a reasoner needs and
        // would put every named graph into `?s a prov:Entity` — the query that enumerates source files.
        val model = bundles(gSemantic to ConversionProvenance.Content.Lifted(listOf(source)))
        assertFalse(
            model.contains(gSemantic, RDF.TYPE, PROV.ENTITY),
            "a graph is not an input and must not appear among them",
        )
    }

    @Test
    fun `a lifted graph is derived from the inputs it holds the facts of`() {
        // The whole point of the split: one `GRAPH` clause answers "everything this file produced",
        // so the per-concept `prov:wasDerivedFrom` is recoverable rather than load-bearing.
        val other = ConversionProvenance.SourceRef("invoice.bpmn", "models/bpmn/invoice.bpmn")
        val model = bundles(
            gSemantic to ConversionProvenance.Content.Lifted(listOf(source)),
            gViews to ConversionProvenance.Content.Lifted(listOf(source, other)),
        )
        assertEquals(
            setOf(nodes.source(source, commit.sha)),
            model.filter(gSemantic, PROV.WAS_DERIVED_FROM, null).objects().toSet(),
        )
        assertEquals(
            setOf(nodes.source(source, commit.sha), nodes.source(other, commit.sha)),
            model.filter(gViews, PROV.WAS_DERIVED_FROM, null).objects().toSet(),
        )
    }

    @Test
    fun `a per-source graph states which input it holds the facts of`() {
        val perSource = vf.createIRI(
            "${base}bpmn/order-domain/${IriMinting.GraphSuffix.SEMANTIC}/" +
                ConversionProvenance.Nodes(base).sourcePath(pulled)
        )
        val model = bundles(perSource to ConversionProvenance.Content.Lifted(listOf(pulled)))
        // Stated outright rather than left to be parsed out of the graph IRI, which is what makes the
        // link usable: the graph is named after the file and the entity after the file at a commit, so
        // one cannot be computed from the other.
        assertEquals(
            nodes.source(pulled, commit.sha),
            model.filter(perSource, PROV.WAS_DERIVED_FROM, null).objects().single(),
        )
    }

    @Test
    fun `a per-source graph is named after the file, not after the file at a commit`() {
        // A named graph holds the current facts from a file and a later run replaces it. Keyed on the
        // commit as well, a re-pull that moved one file's commit would write a second graph beside the
        // first, and a union query would return that file's facts once per revision it was read at —
        // the same fault that keeps runs out of graph IRIs.
        val nodes = ConversionProvenance.Nodes(base)
        val later = pulled.copy(commit = commit.copy(sha = "ffffffffffffffffffffffffffffffffffffffff"))

        assertEquals(
            nodes.sourcePath(pulled), nodes.sourcePath(later),
            "the same file at two commits is one graph, replaced in place",
        )
        assertTrue(
            nodes.source(pulled, commit.sha) != nodes.source(later, later.commit!!.sha),
            "the entity, unlike the graph, is the file at a revision and must differ",
        )
        assertFalse(
            nodes.sourcePath(pulled).contains(commit.sha.take(12)),
            "a revision has no business in a graph name: ${nodes.sourcePath(pulled)}",
        )
    }

    @Test
    fun `the curated graph is derived from the diagram index, described alongside it`() {
        // The index is the one input a conversion reads without lifting anything out of it, so nothing
        // else describes it. Left undescribed, the derivation would point at a bare IRI.
        val model = bundles(gModel to ConversionProvenance.Content.Curated, run = run.copy(index = index))
        val entity = nodes.source(index, commit.sha)
        assertTrue(model.contains(gModel, PROV.WAS_DERIVED_FROM, entity))
        assertTrue(model.contains(entity, RDF.TYPE, PROV.ENTITY))
        assertEquals("models/bpmn/diagram-index.yaml", model.oneObject(entity, schemaNameIri))
        assertTrue(model.contains(nodes.run(run), PROV.USED, entity), "the run did read the index")
    }

    @Test
    fun `with no index the curated graph is derived from nothing rather than from the inputs`() {
        // Its content is the model resource and the folders, which come from `--model-id` and the
        // converter's own layout. Deriving it from the diagram file would name an input it is not in.
        val model = bundles(gModel to ConversionProvenance.Content.Curated)
        assertTrue(model.contains(gModel, RDF.TYPE, PROV.BUNDLE))
        assertTrue(
            model.filter(gModel, PROV.WAS_DERIVED_FROM, null).isEmpty(),
            "no index means no source, and a graph generated by the run is still worth stating",
        )
    }

    @Test
    fun `no graphs means no statements`() {
        assertTrue(bundles().isEmpty(), "an empty set must not mint a run node nothing points at")
    }

    @Test
    fun `the bundle description names the same run the inputs are attributed to`() {
        // Merged into one description, the two halves have to agree on the activity or neither
        // "which run made this graph" nor "which run read this file" can be joined to the other.
        val merged = org.eclipse.rdf4j.model.impl.LinkedHashModel().apply {
            addAll(ConversionProvenance.emit(
                graph = graph, baseIri = base, modelIri = modelIri, generated = viewIri,
                source = source, run = run,
            ))
            addAll(bundles(gSemantic to ConversionProvenance.Content.Lifted(listOf(source))))
        }
        assertEquals(
            merged.filter(viewIri, PROV.WAS_GENERATED_BY, null).objects().single(),
            merged.filter(gSemantic, PROV.WAS_GENERATED_BY, null).objects().single(),
        )
        assertEquals(1, merged.subjectsOfType(PROV.ACTIVITY).count { it.stringValue().contains("/provenance/run/") })
    }

    // ── The namespaces an emitter has to register ────────────────────────────

    @Test
    fun `the prefixes this unit needs are published for emitters to register`() {
        assertEquals(PROV.NAMESPACE, ConversionProvenance.NAMESPACES["prov"])
        assertNotNull(ConversionProvenance.NAMESPACES["dct"])
        assertNotNull(ConversionProvenance.NAMESPACES["schema"])
    }
}

/**
 * Unit tests for finding the commit a source file was read at.
 *
 * The environment and the git invocation are both injected, which is the property that makes this
 * testable without a pipeline or a repository.
 */
class GitProvenanceTest {

    private val file = File("/repo/models/bpmn/order/process.bpmn")

    private val ciEnv = mapOf(
        "CI_COMMIT_SHA" to "8c44d1a4e9f0112233445566778899aabbccddee",
        "CI_COMMIT_TIMESTAMP" to "2026-07-30T12:01:02Z",
        "CI_COMMIT_AUTHOR" to "A. Author <author@example.org>",
        "CI_PROJECT_URL" to "https://gitlab.com/linked-archi/models",
        "CI_PROJECT_DIR" to "/repo",
    )

    /** A runner that fails every call, standing in for "no git, or not a repository". */
    private val noGit: (File, Array<out String>) -> String? = { _, _ -> null }

    /** A runner that answers the tracked-file check and nothing else. */
    private val tracked: (File, Array<out String>) -> String? = { _, args ->
        if (args.firstOrNull() == "ls-files") args.last() else null
    }

    @Test
    fun `CI variables give the commit and the browsable commit url`() {
        val commit = GitProvenance.detect(file, ciEnv, noGit)
        assertNotNull(commit)
        assertEquals("8c44d1a4e9f0112233445566778899aabbccddee", commit.sha)
        assertEquals("2026-07-30T12:01:02Z", commit.committedAt)
        assertEquals(
            "https://gitlab.com/linked-archi/models/-/commit/8c44d1a4e9f0112233445566778899aabbccddee",
            commit.commitUrl,
        )
        // The repository and the forge are retained so a per-file path can be derived; the path
        // itself is not, because this record describes the run and a run reads many files.
        assertEquals("/repo", commit.repoRoot)
        assertEquals("https://gitlab.com/linked-archi/models", commit.projectUrl)
    }

    @Test
    fun `locate gives the path and the blob url, per file`() {
        val commit = GitProvenance.detect(file, ciEnv, noGit)
        val ref = GitProvenance.locate(file, commit, tracked)
        assertEquals("process.bpmn", ref.fileName)
        assertEquals("models/bpmn/order/process.bpmn", ref.repoRelativePath)
        assertEquals(
            "https://gitlab.com/linked-archi/models/-/blob/8c44d1a4e9f0112233445566778899aabbccddee/models/bpmn/order/process.bpmn",
            ref.blobUrl,
        )
    }

    @Test
    fun `GitHub Actions gives commit, encoded source and run links`() {
        val env = mapOf(
            "GITHUB_ACTIONS" to "true",
            "GITHUB_SERVER_URL" to "https://github.com",
            "GITHUB_REPOSITORY" to "example-org/models",
            "GITHUB_WORKSPACE" to "/repo",
            "GITHUB_SHA" to "aabbccdd",
            "GITHUB_RUN_ID" to "1234",
        )
        val source = File("/repo/models/Order #1.bpmn")
        val commit = assertNotNull(GitProvenance.detect(source, env, noGit))

        assertEquals("https://github.com/example-org/models/commit/aabbccdd", commit.commitUrl)
        assertEquals("models/Order #1.bpmn", GitProvenance.locate(source, commit, tracked).repoRelativePath)
        assertEquals(
            "https://github.com/example-org/models/blob/aabbccdd/models/Order%20%231.bpmn",
            GitProvenance.locate(source, commit, tracked).blobUrl,
        )
        assertEquals("https://github.com/example-org/models/actions/runs/1234", GitProvenance.jobUrl(env))

        val differentCheckout = GitProvenance.detect(source, env) { _, args ->
            if (args.toList() == listOf("rev-parse", "HEAD")) "11223344" else null
        }
        assertEquals("11223344", differentCheckout?.sha)
        assertNull(differentCheckout?.commitUrl)
    }

    @Test
    fun `two files of one run locate independently`() {
        // The defect: one commit record held one path, and every file of the run reported it.
        val commit = GitProvenance.detect(file, ciEnv, noGit)
        val other = File("/repo/models/bpmn/invoice/invoice.bpmn")
        assertEquals(
            "models/bpmn/invoice/invoice.bpmn",
            GitProvenance.locate(other, commit, tracked).repoRelativePath,
        )
        assertEquals(
            "models/bpmn/order/process.bpmn",
            GitProvenance.locate(file, commit, tracked).repoRelativePath,
        )
    }

    @Test
    fun `a path the commit does not track gets no blob url`() {
        // A pipeline that pulls its inputs into a gitignored working tree and converts them there
        // produces paths that never existed at any commit. Composing a URL from the recorded sha
        // yields a link that 404s by construction, which is worse than no link.
        val commit = GitProvenance.detect(file, ciEnv, noGit)
        val ref = GitProvenance.locate(file, commit, noGit)
        assertEquals("models/bpmn/order/process.bpmn", ref.repoRelativePath)
        assertNull(ref.blobUrl, "an untracked or ignored path must not be published as a forge URL")
    }

    @Test
    fun `the CI author is split into the name that describes and the address that identifies`() {
        val author = GitProvenance.detect(file, ciEnv, noGit)
        assertEquals("A. Author", author?.authorName)
        assertEquals("author@example.org", author?.authorEmail)
    }

    @Test
    fun `outside CI the commit comes from git`() {
        val gitAnswers: (File, Array<out String>) -> String? = { _, args ->
            when (args.toList()) {
                listOf("rev-parse", "HEAD") -> "aabbccdd11223344"
                listOf("rev-parse", "--show-toplevel") -> "/repo"
                listOf("log", "-1", "--format=%cI") -> "2026-07-30T12:01:02+02:00"
                listOf("log", "-1", "--format=%an") -> "Local Author"
                listOf("log", "-1", "--format=%ae") -> "local.author@example.org"
                else -> null
            }
        }
        val commit = GitProvenance.detect(file, emptyMap(), gitAnswers)
        assertNotNull(commit)
        assertEquals("aabbccdd11223344", commit.sha)
        assertEquals("/repo", commit.repoRoot)
        assertEquals("Local Author", commit.authorName)
        assertEquals("local.author@example.org", commit.authorEmail)
        assertEquals(
            "models/bpmn/order/process.bpmn",
            GitProvenance.locate(file, commit, tracked).repoRelativePath,
        )
    }

    @Test
    fun `a local run states the commit without pretending to know where it is published`() {
        val gitAnswers: (File, Array<out String>) -> String? = { _, args ->
            if (args.toList() == listOf("rev-parse", "HEAD")) "aabbccdd" else null
        }
        val commit = GitProvenance.detect(file, emptyMap(), gitAnswers)
        assertNotNull(commit)
        assertNull(commit.commitUrl)
        assertNull(GitProvenance.locate(file, commit, tracked).blobUrl)
    }

    @Test
    fun `no commit anywhere yields nothing rather than a guess`() {
        assertNull(GitProvenance.detect(file, emptyMap(), noGit))
    }

    @Test
    fun `a file outside the repository root is named but not placed`() {
        val outside = File("/elsewhere/stray.bpmn")
        val commit = GitProvenance.detect(file, ciEnv, noGit)
        val ref = GitProvenance.locate(outside, commit, tracked)
        assertEquals("stray.bpmn", ref.fileName)
        // Null rather than the bare name. A name presented as a repository path composes into a forge
        // URL pointing at the repository root, which is a confident link to the wrong thing.
        assertNull(ref.repoRelativePath)
        assertNull(ref.blobUrl)
        // It is still identified, by the only thing known about it.
        assertEquals("stray.bpmn", ref.identity)
    }

    @Test
    fun `with no commit at all a file is identified by its name`() {
        val ref = GitProvenance.locate(file, commit = null)
        assertEquals("process.bpmn", ref.identity)
        assertNull(ref.repoRelativePath)
        assertNull(ref.blobUrl)
    }

    /**
     * A repository reached through a symlink is still the repository.
     *
     * The root and the file arrive from different places — the root from `CI_PROJECT_DIR` or
     * `git rev-parse --show-toplevel`, the file from the command line — so they need not spell the same
     * directory the same way. A lexical prefix test then reports the file as outside the repository, and
     * the run silently states neither a path nor a repository nor a blob URL: `--git-provenance` was
     * asked for and produced a bare filename.
     *
     * Uses real directories because the defect is in path resolution, which a fabricated path cannot
     * exercise — `toRealPath` needs something on disk to resolve.
     */
    @Test
    fun `a repository root reached through a symlink still places the file`(@TempDir tmp: File) {
        val real = File(tmp, "real-checkout").apply { mkdirs() }
        File(real, "models/bpmn").mkdirs()
        val input = File(real, "models/bpmn/process.bpmn").apply { writeText("<x/>") }

        val link = File(tmp, "link-to-checkout")
        java.nio.file.Files.createSymbolicLink(link.toPath(), real.toPath())

        // The run located the root through the symlink; the file was given by its real path.
        val commit = ConversionProvenance.SourceCommit(
            sha = "8c44d1a4e9f0112233445566778899aabbccddee",
            repoRoot = link.absolutePath,
            projectUrl = "https://gitlab.com/linked-archi/models",
        )
        val ref = GitProvenance.locate(input, commit, tracked)

        assertEquals("models/bpmn/process.bpmn", ref.repoRelativePath)
        assertEquals("https://gitlab.com/linked-archi/models", ref.repoUrl)
        assertEquals(
            "https://gitlab.com/linked-archi/models/-/blob/8c44d1a4e9f0112233445566778899aabbccddee/models/bpmn/process.bpmn",
            ref.blobUrl,
        )
    }

    @Test
    fun `a file genuinely outside a symlinked root is still not placed`() {
        // The resolution must not turn the containment test into a rubber stamp: an unrelated directory
        // stays unrelated after both sides are resolved.
        val tmp = java.nio.file.Files.createTempDirectory("git-prov").toFile()
        val real = File(tmp, "checkout").apply { mkdirs() }
        val outside = File(tmp, "elsewhere").apply { mkdirs() }
        val stray = File(outside, "stray.bpmn").apply { writeText("<x/>") }

        val commit = ConversionProvenance.SourceCommit(
            sha = "8c44d1a4e9f0112233445566778899aabbccddee",
            repoRoot = real.absolutePath,
            projectUrl = "https://gitlab.com/linked-archi/models",
        )
        val ref = GitProvenance.locate(stray, commit, tracked)

        assertNull(ref.repoRelativePath)
        assertNull(ref.blobUrl)
        assertEquals("stray.bpmn", ref.identity)
        tmp.deleteRecursively()
    }

    @Test
    fun `a blank CI variable counts as absent`() {
        val blank = ciEnv + ("CI_COMMIT_SHA" to "   ")
        assertNull(GitProvenance.detect(file, blank, noGit))
    }

    @Test
    fun `the job url is read for correlating one run across models`() {
        assertEquals(
            "https://gitlab.com/g/p/-/jobs/1",
            GitProvenance.jobUrl(mapOf("CI_JOB_URL" to "https://gitlab.com/g/p/-/jobs/1")),
        )
        assertNull(GitProvenance.jobUrl(emptyMap()))
    }
}

/**
 * Unit tests for working out which build is running.
 *
 * The precedence is the point: what the caller says outranks anything baked in, because the digest
 * cannot be baked at build time.
 */
class ImageIdentityTest {

    private fun resolve(
        explicit: String? = null,
        env: Map<String, String> = emptyMap(),
    ) = ImageIdentity.resolve("bpmn2linkedarchi", explicit, env, version = "1.4.0")

    @Test
    fun `an explicit reference wins over everything`() {
        val env = mapOf(
            ImageIdentity.ENV_OVERRIDE to "from-env",
            "CI_JOB_IMAGE" to "from-ci",
            ImageIdentity.ENV_BAKED to "from-build",
        )
        assertEquals("explicit", resolve("explicit", env).reference)
    }

    @Test
    fun `the environment override outranks the CI job image`() {
        val env = mapOf(ImageIdentity.ENV_OVERRIDE to "from-env", "CI_JOB_IMAGE" to "from-ci")
        assertEquals("from-env", resolve(env = env).reference)
    }

    @Test
    fun `the CI job image outranks the baked-in reference, because it can carry a digest`() {
        val env = mapOf("CI_JOB_IMAGE" to "registry/img@sha256:89ab", ImageIdentity.ENV_BAKED to "registry/img:tag")
        assertEquals("registry/img@sha256:89ab", resolve(env = env).reference)
    }

    @Test
    fun `the baked-in reference is the last resort`() {
        assertEquals("registry/img:tag", resolve(env = mapOf(ImageIdentity.ENV_BAKED to "registry/img:tag")).reference)
    }

    @Test
    fun `nothing known means no image claim, not a guess`() {
        val image = resolve()
        assertNull(image.reference)
        assertEquals("1.4.0", image.version)
        assertEquals("bpmn2linkedarchi", image.entrypoint)
    }

    @Test
    fun `a blank value counts as absent`() {
        val env = mapOf(ImageIdentity.ENV_OVERRIDE to "  ", "CI_JOB_IMAGE" to "from-ci")
        assertEquals("from-ci", resolve(env = env).reference)
    }

    @Test
    fun `a ready-made revision url is used as given`() {
        val env = mapOf(ImageIdentity.ENV_REVISION_URL to "https://gitlab.com/g/p/-/commit/b28afe4")
        val image = resolve(env = env)
        assertEquals("https://gitlab.com/g/p/-/commit/b28afe4", image.revisionUrl)
        assertNull(image.reference)
    }

    @Test
    fun `a GitHub image resolves to the GitHub commit route`() {
        val env = mapOf(
            ImageIdentity.ENV_REVISION to "b28afe4",
            ImageIdentity.ENV_SOURCE_URL to "https://github.com/example-org/converters/",
        )
        assertEquals("https://github.com/example-org/converters/commit/b28afe4", resolve(env = env).revisionUrl)
    }

    @Test
    fun `a revision url is composed from the sha and the project, so unpinned runs identify their code`() {
        val env = mapOf(
            ImageIdentity.ENV_REVISION to "b28afe4",
            ImageIdentity.ENV_SOURCE_URL to "https://gitlab.com/g/p/",
        )
        assertEquals("https://gitlab.com/g/p/-/commit/b28afe4", resolve(env = env).revisionUrl)
    }

    @Test
    fun `an image built with no build args claims no revision url rather than a link to nothing`() {
        // A plain `docker build` leaves the ARGs empty. Composing regardless would publish
        // ".../-/commit/" as the agent's `schema:url` — a dangling link asserted as fact.
        val empty = mapOf(ImageIdentity.ENV_REVISION to "", ImageIdentity.ENV_SOURCE_URL to "")
        assertNull(resolve(env = empty).revisionUrl)
        // Half the information is still not a URL.
        assertNull(resolve(env = mapOf(ImageIdentity.ENV_REVISION to "b28afe4")).revisionUrl)
        assertNull(resolve(env = mapOf(ImageIdentity.ENV_SOURCE_URL to "https://gitlab.com/g/p")).revisionUrl)
    }
}
