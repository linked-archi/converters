package archi.linked.converter.backstage

import archi.linked.converter.core.ArchitectureState
import archi.linked.converter.core.ConversionProvenance
import archi.linked.converter.core.GitProvenance
import archi.linked.converter.core.IriMinting
import archi.linked.converter.core.ModelMetadata
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A model built from several catalog files holds each file's facts in its own named graph.
 *
 * This is what makes "everything this descriptor produced" a single `GRAPH` clause, and what makes a
 * fact two descriptors both assert attributable to each of them. Neither is answerable from one
 * per-model graph: a fact in it names no source, and a fact restated by two files is one triple.
 *
 * The curated content — the `arch:Model` resource, its folders and their ordering — stays in
 * `graph/model`, because it is not lifted from any file. What the *index* declares is lifted from the
 * index, so it lands in the graph named after the index like any other input's facts.
 */
class BackstageSourceGraphTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "catalog"

    private val gModel = vf.createIRI("${baseIri}backstage/$modelId/${IriMinting.GraphSuffix.MODEL}")
    private val gSemantic = vf.createIRI("${baseIri}backstage/$modelId/${IriMinting.GraphSuffix.SEMANTIC}")
    private val provGraph = vf.createIRI("${baseIri}backstage/$modelId/${IriMinting.GraphSuffix.PROVENANCE}")

    private val commit = ConversionProvenance.SourceCommit(
        sha = "4f2c1ab000000000000000000000000000000000",
        repoRoot = null,
    )

    private val run = ConversionProvenance.Run(
        image = ConversionProvenance.ConverterImage("backstage2linkedarchi"),
        commit = commit,
    )

    @TempDir
    lateinit var dir: File

    private fun catalog(name: String, body: String): File =
        File(dir, name).apply { parentFile.mkdirs(); writeText(body.trimIndent()) }

    private fun component(name: String) = """
        apiVersion: backstage.io/v1alpha1
        kind: Component
        metadata:
          name: $name
        spec:
          type: service
    """

    private fun emit(
        model: BackstageModel,
        inputFile: File,
        severalInputs: Boolean = false,
        metadata: ModelMetadata? = null,
        run: ConversionProvenance.Run? = this.run,
    ): Model = LinkedArchiEmitter().emit(
        model,
        ConversionOptions(
            inputFile = inputFile, baseIri = baseIri, modelId = modelId,
            runProvenance = run, severalInputs = severalInputs, metadata = metadata,
        ),
    )

    /**
     * The graph a file's facts belong in, derived the way the emitter derives it.
     *
     * Built through [ConversionProvenance.Nodes.sourcePath] and [IriMinting.GraphSuffix] rather than
     * spelled out, so a change to either shape fails as a behaviour mismatch rather than as a string
     * comparison in every assertion.
     */
    private fun semanticGraphOf(file: File): IRI = vf.createIRI(
        "${baseIri}backstage/$modelId/${IriMinting.GraphSuffix.SEMANTIC}/" +
            ConversionProvenance.Nodes(baseIri).sourcePath(located(file))
    )

    private fun located(file: File) = GitProvenance.locate(file.absoluteFile, commit)

    private fun sourceEntity(file: File): IRI =
        ConversionProvenance.sourceEntityIri(baseIri, located(file), commit.sha)

    private fun element(name: String): IRI =
        vf.createIRI("${baseIri}backstage/$modelId/element/component/default/$name")

    /**
     * The graphs [subject] is described in, provenance aside.
     *
     * The provenance graph is excluded because a concept is a subject there too — it carries
     * `prov:wasDerivedFrom` and `prov:qualifiedDerivation` — and that is not what these tests are
     * about. Where the concept's *facts* live is.
     */
    private fun Model.graphsOf(subject: IRI): Set<IRI> =
        filter(subject, null, null).contexts().filterIsInstance<IRI>().toSet() - provGraph

    // ── The partition itself ─────────────────────────────────────────────────

    @Test
    fun `in directory mode each file's facts land in a graph named after that file`() {
        val a = catalog("a.yaml", component("alpha-service"))
        val b = catalog("b.yaml", component("beta-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir)

        assertEquals(setOf(semanticGraphOf(a), gModel), rdf.graphsOf(element("alpha-service")))
        assertEquals(setOf(semanticGraphOf(b), gModel), rdf.graphsOf(element("beta-service")))
        assertFalse(
            gSemantic in rdf.contexts(),
            "a partitioned conversion must not also write the unpartitioned graph",
        )
    }

    @Test
    fun `everything one file produced is reachable from one graph`() {
        // The query the split exists for: no join, no per-concept predicate, one GRAPH clause.
        val a = catalog("a.yaml", component("alpha-service"))
        catalog("b.yaml", component("beta-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir)

        val subjects = rdf.filter(null, null, null, semanticGraphOf(a)).subjects()
        assertTrue(element("alpha-service") in subjects)
        assertFalse(element("beta-service") in subjects, "another file's facts must not be in this graph")
    }

    @Test
    fun `a single-file conversion keeps the bare semantic graph`() {
        // Partitioning one input would name a graph after the only file there is, and make every
        // downstream query learn a name to reach facts that have nowhere else to be.
        val only = catalog("only.yaml", component("alpha-service"))
        val rdf = emit(BackstageParser().parse(only, modelId), only)

        assertEquals(setOf(gSemantic, gModel), rdf.graphsOf(element("alpha-service")))
    }

    @Test
    fun `the command can say a model spans several files even when a call sees one`() {
        // The index-driven and file-list modes convert one file per call, so the emitter cannot see
        // that the model has other files. Without being told, both would write to one shared graph.
        val one = catalog("one.yaml", component("alpha-service"))
        val rdf = emit(BackstageParser().parse(one, modelId), one, severalInputs = true)

        assertEquals(setOf(semanticGraphOf(one), gModel), rdf.graphsOf(element("alpha-service")))
    }

    @Test
    fun `the curated model stays in one graph, having no source to be partitioned by`() {
        catalog("a.yaml", component("alpha-service"))
        catalog("b.yaml", component("beta-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir)

        val modelIri = vf.createIRI("${baseIri}backstage/$modelId/model")
        assertEquals(
            setOf(gModel),
            rdf.filter(modelIri, RDF.TYPE, null).contexts().filterIsInstance<IRI>().toSet(),
        )
        assertTrue(
            rdf.filter(null, RDF.TYPE, vf.createIRI("https://schema.org/ListItem")).contexts()
                .all { it == gModel },
            "folder ordering is curation and belongs with the folders",
        )
    }

    @Test
    fun `each concept still says which model it belongs to, from inside its own graph`() {
        // The partition is only usable if the pieces can be reassembled, and `arch:inModel` is what
        // does it. Written per concept, so it travels in the graph the concept is in.
        val a = catalog("a.yaml", component("alpha-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir, severalInputs = true)
        val inModel = vf.createIRI("${ConversionOptions(inputFile = a, baseIri = baseIri, modelId = modelId).nsCore}inModel")

        assertTrue(
            rdf.contains(
                element("alpha-service"), inModel,
                vf.createIRI("${baseIri}backstage/$modelId/model"), semanticGraphOf(a),
            ),
        )
    }

    // ── What the index declares ──────────────────────────────────────────────

    @Test
    fun `what the index declares lands in the graph named after the index`() {
        // The index is an input like any other. It is simply the one whose facts are about the model
        // rather than about an entity, which is why they have no descriptor to belong to.
        val indexFile = catalog("catalog-index.yaml", "model:\n  id: catalog\n")
        catalog("a.yaml", component("alpha-service"))
        catalog("b.yaml", component("beta-service"))

        val rdf = emit(
            BackstageParser().parseDirectory(dir, modelId), dir,
            metadata = ModelMetadata(
                modelId = modelId, fileName = "a.yaml",
                modelArchitectureState = ArchitectureState.BASELINE,
            ),
            run = run.copy(index = located(indexFile)),
        )

        val state = vf.createIRI("https://meta.linked.archi/core#architectureState")
        assertEquals(
            setOf(semanticGraphOf(indexFile)),
            rdf.filter(null, state, null).contexts().filterIsInstance<IRI>().toSet(),
        )
    }

    @Test
    fun `with no index the model-level facts fall back to the unpartitioned graph`() {
        // Nothing to name a graph after. The bare graph says less than a wrong name would.
        catalog("a.yaml", component("alpha-service"))
        catalog("b.yaml", component("beta-service"))
        val rdf = emit(
            BackstageParser().parseDirectory(dir, modelId), dir,
            metadata = ModelMetadata(
                modelId = modelId, fileName = "a.yaml",
                modelArchitectureState = ArchitectureState.BASELINE,
            ),
        )

        val state = vf.createIRI("https://meta.linked.archi/core#architectureState")
        assertEquals(setOf(gSemantic), rdf.filter(null, state, null).contexts().filterIsInstance<IRI>().toSet())
    }

    // ── Each graph, described ────────────────────────────────────────────────

    @Test
    fun `each per-source graph is described as a bundle derived from its own input`() {
        val a = catalog("a.yaml", component("alpha-service"))
        val b = catalog("b.yaml", component("beta-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir)

        for (file in listOf(a, b)) {
            val g = semanticGraphOf(file)
            assertTrue(rdf.contains(g, RDF.TYPE, PROV.BUNDLE, provGraph), "$g must be described")
            assertEquals(
                setOf(sourceEntity(file)),
                rdf.filter(g, PROV.WAS_DERIVED_FROM, null).objects().toSet(),
                "$g must be derived from its own input and no other",
            )
        }
    }

    @Test
    fun `a graph named after one file is never derived from another`() {
        // The failure mode the per-graph description replaces: one bundle claiming derivation from every
        // input, which says no more than the model's own `prov:wasDerivedFrom` already did.
        val a = catalog("a.yaml", component("alpha-service"))
        val b = catalog("b.yaml", component("beta-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir)

        assertFalse(rdf.contains(semanticGraphOf(a), PROV.WAS_DERIVED_FROM, sourceEntity(b)))
    }

    @Test
    fun `a graph name carries no commit, so a re-pull replaces it rather than adding to it`() {
        // With the commit in the name, a descriptor whose commit moved would get a second graph beside
        // the first, and a union query would return its facts once per revision it was ever read at.
        val a = catalog("a.yaml", component("alpha-service"))
        catalog("b.yaml", component("beta-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir)

        val g = semanticGraphOf(a).stringValue()
        assertTrue(g in rdf.contexts().map { it.stringValue() }, "expected $g among ${rdf.contexts()}")
        assertFalse(g.contains(commit.sha.take(12)), "a revision has no business in a graph name: $g")
        // The link to the entity is stated instead, which is what a consumer follows.
        assertTrue(rdf.contains(semanticGraphOf(a), PROV.WAS_DERIVED_FROM, sourceEntity(a), provGraph))
    }

    // ── When nothing distinguishes two inputs ────────────────────────────────

    @Test
    fun `two files with one name share a graph, and the run says so rather than merging quietly`() {
        // A graph is named after the input's identity: its repository path where one is known, else its
        // bare filename. With neither --git-provenance nor --source-map, a catalog pulled from two
        // repositories has two descriptors both called catalog-info.yaml — and they land in one graph.
        // Nothing false is published, since the graph is derived from both, but the precision the split
        // exists for is gone, and the caller is the only one who can fix it.
        val reported = mutableListOf<String>()
        File(dir, "a").mkdirs()
        File(dir, "b").mkdirs()
        catalog("a/catalog-info.yaml", component("alpha-service"))
        catalog("b/catalog-info.yaml", component("beta-service"))

        val rdf = LinkedArchiEmitter(report = { reported += it }).emit(
            BackstageParser().parseDirectory(dir, modelId),
            ConversionOptions(
                inputFile = dir, baseIri = baseIri, modelId = modelId, runProvenance = run,
            ),
        )

        val shared = vf.createIRI(
            "${baseIri}backstage/$modelId/${IriMinting.GraphSuffix.SEMANTIC}/catalog-info-yaml"
        )
        assertEquals(setOf(shared, gModel), rdf.graphsOf(element("alpha-service")))
        assertEquals(setOf(shared, gModel), rdf.graphsOf(element("beta-service")))
        assertEquals(
            1,
            reported.count { it.contains("share one semantic graph") },
            "expected exactly one report, got $reported",
        )
        assertTrue(reported.any { it.contains("--git-provenance auto") && it.contains("--source-map") })
    }

    @Test
    fun `distinct file names raise nothing`() {
        val reported = mutableListOf<String>()
        catalog("a.yaml", component("alpha-service"))
        catalog("b.yaml", component("beta-service"))

        LinkedArchiEmitter(report = { reported += it }).emit(
            BackstageParser().parseDirectory(dir, modelId),
            ConversionOptions(
                inputFile = dir, baseIri = baseIri, modelId = modelId, runProvenance = run,
            ),
        )

        assertTrue(reported.none { it.contains("share one semantic graph") }, "got $reported")
    }

    @Test
    fun `no run described means no bundles, since there is no activity to name`() {
        catalog("a.yaml", component("alpha-service"))
        catalog("b.yaml", component("beta-service"))
        val rdf = emit(BackstageParser().parseDirectory(dir, modelId), dir, run = null)

        assertTrue(rdf.filter(null, RDF.TYPE, PROV.BUNDLE).isEmpty())
    }
}
