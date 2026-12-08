package archi.linked.converter.backstage

import archi.linked.converter.core.ConversionProvenance
import archi.linked.converter.core.GitProvenance
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each entity and relationship records which catalog file it came from.
 *
 * `dct:source` on the model answers "which files was this built from" and cannot answer "which file is
 * this entity from". For the two input modes this converter is built for — an index selecting many
 * files into one model, and a directory walk — that second question is the one a consumer has, since a
 * catalog entry pulled from another repository is only traceable per entity.
 *
 * Directory mode is the case that needed the parser changed: it merges every file into one model, so
 * `BackstageModel.sourceFile` names the directory and the origin of an individual entity was not
 * recoverable at all.
 */
class BackstageConceptOriginTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "catalog"
    private val provGraph = vf.createIRI("${baseIri}backstage/$modelId/graph/provenance")

    /** A run with a commit, since the derivation target is only minted when one is described. */
    private val run = ConversionProvenance.Run(
        image = ConversionProvenance.ConverterImage("backstage2linkedarchi"),
        commit = ConversionProvenance.SourceCommit(
            sha = "4f2c1ab000000000000000000000000000000000",
            repoRoot = null,
        ),
    )

    @TempDir
    lateinit var dir: File

    private fun catalog(name: String, entity: String): File =
        File(dir, name).apply { parentFile.mkdirs(); writeText(entity.trimIndent()) }

    private fun component(name: String, owner: String? = null) = """
        apiVersion: backstage.io/v1alpha1
        kind: Component
        metadata:
          name: $name
        spec:
          type: service
        ${if (owner != null) "  owner: $owner" else ""}
    """

    private fun emit(model: BackstageModel, inputFile: File, withProvenance: Boolean = true): Model =
        LinkedArchiEmitter().emit(
            model,
            ConversionOptions(
                inputFile = inputFile, baseIri = baseIri, modelId = modelId,
                runProvenance = if (withProvenance) run else null,
            ),
        )

    private fun element(kind: String, name: String) =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/default/$name")

    /**
     * The `prov:Entity` [file] is described by, derived exactly as the emitter derives it.
     *
     * Keyed on the base rather than the provenance graph: a source node is shared across every model and
     * run, so it is not a fragment of the graph that happens to mention it.
     */
    private fun sourceEntity(file: File): IRI = ConversionProvenance.sourceEntityIri(
        baseIri, GitProvenance.locate(file.absoluteFile, run.commit), run.commit?.sha,
    )

    private fun Model.derivationsOf(subject: IRI): List<String> =
        filter(subject, PROV.WAS_DERIVED_FROM, null).objects().map { it.stringValue() }.sorted()

    // ── Directory mode: many files, one model ────────────────────────────────

    @Test
    fun `in directory mode each entity is derived from its own file`() {
        val a = catalog("a.yaml", component("alpha-service"))
        val b = catalog("b.yaml", component("beta-service"))
        val model = BackstageParser().parseDirectory(dir, modelId)

        val rdf = emit(model, dir)

        assertEquals(
            listOf(sourceEntity(a).stringValue()),
            rdf.derivationsOf(element("component", "alpha-service")),
        )
        assertEquals(
            listOf(sourceEntity(b).stringValue()),
            rdf.derivationsOf(element("component", "beta-service")),
        )
    }

    @Test
    fun `the directory itself is not described as a source file`() {
        catalog("a.yaml", component("alpha-service"))
        val model = BackstageParser().parseDirectory(dir, modelId)

        val rdf = emit(model, dir)

        // `opts.inputFile` is the directory here. A directory is not something a conversion read, so
        // describing it as a prov:Entity would attach a dct:source and a blob URL to it.
        val described = rdf.filter(null, RDF.TYPE, PROV.ENTITY).subjects().map { it.stringValue() }
        assertEquals(listOf(sourceEntity(File(dir, "a.yaml")).stringValue()), described.sorted())
    }

    @Test
    fun `one prov Entity per file, however many entities it holds`() {
        catalog(
            "many.yaml",
            """
            apiVersion: backstage.io/v1alpha1
            kind: Component
            metadata:
              name: one
            ---
            apiVersion: backstage.io/v1alpha1
            kind: Component
            metadata:
              name: two
            """,
        )
        val model = BackstageParser().parseDirectory(dir, modelId)
        assertEquals(2, model.entities.size)

        val rdf = emit(model, dir)

        assertEquals(1, rdf.filter(null, RDF.TYPE, PROV.ENTITY).subjects().size)
        // Both entities point at it.
        assertEquals(
            rdf.derivationsOf(element("component", "one")),
            rdf.derivationsOf(element("component", "two")),
        )
    }

    @Test
    fun `a relationship records the file its spec field was written in`() {
        val a = catalog("a.yaml", component("alpha-service", owner = "team-payments"))
        val model = BackstageParser().parseDirectory(dir, modelId)

        val rdf = emit(model, dir)

        // The id is derived from the edge's type and endpoints, per ADR 0005.
        val relationship = vf.createIRI(
            "${baseIri}backstage/$modelId/relationship/" +
                "ownedBy--component-default-alpha-service--group-default-team-payments"
        )
        assertTrue(
            rdf.contains(relationship, RDF.TYPE, vf.createIRI("https://meta.linked.archi/core#QualifiedRelationship")),
            "expected a relationship to have been minted, subjects were ${rdf.subjects()}",
        )
        assertEquals(listOf(sourceEntity(a).stringValue()), rdf.derivationsOf(relationship))
    }

    // ── Single-file mode is unchanged ────────────────────────────────────────

    @Test
    fun `in single-file mode the entity is derived from that file`() {
        val a = catalog("a.yaml", component("alpha-service"))
        val model = BackstageParser().parse(a, modelId)

        val rdf = emit(model, a)

        assertEquals(
            listOf(sourceEntity(a).stringValue()),
            rdf.derivationsOf(element("component", "alpha-service")),
        )
        assertEquals(1, rdf.filter(null, RDF.TYPE, PROV.ENTITY).subjects().size)
    }

    // ── Nothing is emitted that would dangle ────────────────────────────────

    @Test
    fun `without a described run no derivation is emitted`() {
        // ConversionProvenance mints the target only when a run is described, so an unconditional
        // link would point at a node nothing types or names.
        val a = catalog("a.yaml", component("alpha-service"))
        val model = BackstageParser().parse(a, modelId)

        val rdf = emit(model, a, withProvenance = false)

        assertTrue(rdf.derivationsOf(element("component", "alpha-service")).isEmpty())
        assertTrue(rdf.filter(null, RDF.TYPE, PROV.ENTITY).isEmpty())
    }

    @Test
    fun `every derivation target is a described prov Entity`() {
        catalog("a.yaml", component("alpha-service", owner = "team-payments"))
        catalog("b.yaml", component("beta-service"))
        val model = BackstageParser().parseDirectory(dir, modelId)

        val rdf = emit(model, dir)

        val described = rdf.filter(null, RDF.TYPE, PROV.ENTITY).subjects().toSet()
        val targets = rdf.filter(null, PROV.WAS_DERIVED_FROM, null).objects().toSet()
        assertTrue(targets.isNotEmpty())
        assertTrue(
            described.containsAll(targets),
            "a derivation must not point at an undescribed node: ${targets - described}",
        )
    }

    @Test
    fun `derivations are written into the provenance graph`() {
        catalog("a.yaml", component("alpha-service"))
        val model = BackstageParser().parseDirectory(dir, modelId)

        val rdf = emit(model, dir)

        val contexts = rdf.filter(null, PROV.WAS_DERIVED_FROM, null).contexts()
        assertEquals(setOf(provGraph), contexts.toSet())
    }
}
