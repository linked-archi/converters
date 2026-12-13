package archi.linked.converter.backstage

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.IriSegment
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A relationship's IRI is derived from what the edge is, not from where it appeared.
 *
 * The id used to be `rel-N` from a counter local to `emit`. The counter is per **call** and the IRI
 * namespace is per **model**, so an index-driven run — one call per file, all contributing to one
 * model — restarted at `rel-1` for every file and the first relationship of each collided. Two
 * distinct edges became one resource carrying two `arch:source` values, which asserts an edge nobody
 * wrote.
 *
 * The scheme is [ADR 0005](../../../../../../../../docs/architecture/decisions/0005-plantuml-relationship-identity.md),
 * already settled for PlantUML and applied here to the triple Backstage identifies a relation by:
 * type, source, target.
 */
class BackstageRelationshipIdentityTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val archSource = vf.createIRI("https://meta.linked.archi/core#source")
    private val archTarget = vf.createIRI("https://meta.linked.archi/core#target")
    private val qualifiedRelationship =
        vf.createIRI("https://meta.linked.archi/core#QualifiedRelationship")

    @TempDir
    lateinit var dir: File

    private fun catalog(name: String, body: String): File =
        File(dir, name).apply { writeText(body.trimIndent()) }

    private fun ownedBy(component: String, group: String) = """
        apiVersion: backstage.io/v1alpha1
        kind: Component
        metadata:
          name: $component
        spec:
          type: service
          owner: $group
    """

    /** Converts each file as its own input, all into [modelId] — what an index-driven run does. */
    private fun convertSharingOneModel(modelId: String, vararg files: File): Model {
        val parser = BackstageParser()
        val emitter = LinkedArchiEmitter()
        val merged = LinkedHashModel()
        for (file in files) {
            merged.addAll(
                emitter.emit(
                    parser.parse(file, modelId),
                    ConversionOptions(inputFile = file, baseIri = baseIri, modelId = modelId),
                )
            )
        }
        return merged
    }

    private fun relationship(modelId: String, notation: String): IRI =
        vf.createIRI("${baseIri}backstage/$modelId/relationship/$notation")

    private fun Model.relationships(): Set<IRI> =
        filter(null, RDF.TYPE, qualifiedRelationship).subjects().filterIsInstance<IRI>().toSet()

    // ── The collision ────────────────────────────────────────────────────────

    @Test
    fun `two files in one model produce two distinct relationships`() {
        val rdf = convertSharingOneModel(
            "shared",
            catalog("a.yaml", ownedBy("alpha-service", "team-alpha")),
            catalog("b.yaml", ownedBy("beta-service", "team-beta")),
        )

        assertEquals(2, rdf.relationships().size, "was ${rdf.relationships()}")
        // And each has exactly one of each endpoint, which is what a collision destroys.
        for (rel in rdf.relationships()) {
            assertEquals(1, rdf.filter(rel, archSource, null).size, "$rel arch:source")
            assertEquals(1, rdf.filter(rel, archTarget, null).size, "$rel arch:target")
        }
    }

    @Test
    fun `the run contract check passes, where the counter scheme failed it`() {
        val rdf = convertSharingOneModel(
            "shared",
            catalog("a.yaml", ownedBy("alpha-service", "team-alpha")),
            catalog("b.yaml", ownedBy("beta-service", "team-beta")),
        )
        assertEquals(
            emptyList(),
            ConversionVerifier.checkRelationshipsHaveEndpoints(rdf, "https://meta.linked.archi/core#"),
        )
    }

    // ── The id is the edge ───────────────────────────────────────────────────

    @Test
    fun `the id is the type and the two endpoint references`() {
        val rdf = convertSharingOneModel("shared", catalog("a.yaml", ownedBy("alpha-service", "team-alpha")))
        assertTrue(
            rdf.contains(
                relationship("shared", "ownedBy--component-default-alpha-service--group-default-team-alpha"),
                RDF.TYPE,
                qualifiedRelationship,
            ),
            "was ${rdf.relationships()}",
        )
    }

    @Test
    fun `the composed form is published as skos notation`() {
        val rdf = convertSharingOneModel("shared", catalog("a.yaml", ownedBy("alpha-service", "team-alpha")))
        val rel = rdf.relationships().single()
        assertEquals(
            "ownedBy--component-default-alpha-service--group-default-team-alpha",
            rdf.filter(rel, SKOS.NOTATION, null).objects().single().stringValue(),
        )
    }

    /**
     * What identifies an entity, and what names a relation (ADR 0012).
     *
     * `metadata.name` is the identifier the catalog gives an entity: a `dcterms:identifier`, said once.
     * A relation has none, so the name composed for it stays a `skos:notation` and is no identifier.
     */
    @Test
    fun `an entity's name is its identifier, and a relation's composed name is not one`() {
        val rdf = convertSharingOneModel("shared", catalog("a.yaml", ownedBy("alpha-service", "team-alpha")))
        val entity = rdf.filter(null, DCTERMS.IDENTIFIER, vf.createLiteral("alpha-service")).subjects().single()
        assertTrue(entity.stringValue().startsWith("${baseIri}backstage/shared/element/"), "was $entity")
        assertTrue(rdf.filter(entity, SKOS.NOTATION, null).isEmpty(), "a name is said once")

        val rel = rdf.relationships().single()
        assertTrue(rdf.filter(rel, DCTERMS.IDENTIFIER, null).isEmpty(), "a composed name is not an identifier")
        assertTrue(
            rdf.filter(null, DCTERMS.IDENTIFIER, null).subjects().none { it.stringValue().contains("/relationship/") },
        )
    }

    @Test
    fun `an id does not depend on the order files are converted in`() {
        val a = catalog("a.yaml", ownedBy("alpha-service", "team-alpha"))
        val b = catalog("b.yaml", ownedBy("beta-service", "team-beta"))

        val forwards = convertSharingOneModel("shared", a, b).relationships()
        val backwards = convertSharingOneModel("shared", b, a).relationships()
        assertEquals(forwards, backwards, "inserting or reordering a file must not move an IRI")
    }

    @Test
    fun `the same edge declared in two files is one relationship`() {
        // Backstage identifies a relation by source, type and target, so two files asserting the same
        // edge are asserting one thing. This is the property that makes one PlantUML arrow drawn in
        // two views one relationship, reached the same way.
        val rdf = convertSharingOneModel(
            "shared",
            catalog("a.yaml", ownedBy("alpha-service", "team-alpha")),
            catalog("b.yaml", ownedBy("alpha-service", "team-alpha")),
        )
        assertEquals(1, rdf.relationships().size, "was ${rdf.relationships()}")
    }

    @Test
    fun `two edge types between one pair stay two relationships`() {
        // The type is part of the id, so a dependency and an ownership between the same pair do not
        // merge — the fault ADR 0005 rejected option A for leaving in place.
        val rdf = convertSharingOneModel(
            "shared",
            catalog(
                "a.yaml",
                """
                apiVersion: backstage.io/v1alpha1
                kind: Component
                metadata:
                  name: alpha-service
                spec:
                  type: service
                  subcomponentOf: beta-service
                  dependsOn: [component:default/beta-service]
                """,
            ),
        )
        assertEquals(2, rdf.relationships().size, "was ${rdf.relationships()}")
    }

    // ── Length ───────────────────────────────────────────────────────────────

    @Test
    fun `a notation past the filesystem limit is bounded, and stays unique`() {
        // Backstage caps a name at 63 characters, so three maximum-length parts compose past 255
        // bytes even though ordinary input lands near eighty.
        val long = "a".repeat(63)
        val rdf = convertSharingOneModel(
            "shared",
            catalog("a.yaml", ownedBy(long, "b".repeat(63))),
            catalog("b.yaml", ownedBy(long, "c".repeat(63))),
        )

        val rels = rdf.relationships()
        assertEquals(2, rels.size, "distinct edges must stay distinct once bounded")
        for (rel in rels) {
            assertTrue(
                IriSegment.fits(rel.localName),
                "a path segment becomes a filename: ${rel.localName.length} chars",
            )
        }
    }
}
