package archi.linked.converter.backstage

import archi.linked.converter.core.ConversionProvenance
import archi.linked.converter.core.SourceMap
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.RDFS
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * With `--source-map`, provenance names the repository a descriptor came from.
 *
 * Without it, `--git-provenance` describes the repository doing the converting. That is correct for five
 * of the six converters, whose input is committed beside the model, and never correct for a pulled
 * catalog: a descriptor fetched from another repository is attributed to this pipeline's checkout, and
 * the recorded path and forge URL name a file this repository has never held.
 *
 * The map is written by `backstage-pull`, which is the only thing that can know: a fetch at a ref
 * resolves to a commit, and that fact exists only at the moment of the request.
 */
class BackstageSourceMapTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "service-catalog"
    private val provGraph = vf.createIRI("${baseIri}backstage/$modelId/graph/provenance")
    private val dctSource = vf.createIRI("http://purl.org/dc/terms/source")
    private val dctIdentifier = vf.createIRI("http://purl.org/dc/terms/identifier")

    private val upstreamCommit = "4f2c1ab8e0d1c2b3a4958677889900aabbccddee"

    /**
     * A run whose own commit is a *different* repository's — the pipeline that does the converting.
     * Every assertion below is that this commit does not end up describing a pulled descriptor.
     */
    private val run = ConversionProvenance.Run(
        image = ConversionProvenance.ConverterImage("backstage2linkedarchi"),
        commit = ConversionProvenance.SourceCommit(
            sha = "9999999999999999999999999999999999999999",
            repoRoot = null,
            projectUrl = "https://git.example.org/group/models-backstage",
        ),
    )

    @TempDir
    lateinit var dir: File

    private fun descriptor(name: String, entity: String): File =
        File(dir, name).apply {
            parentFile.mkdirs()
            writeText(
                """
                apiVersion: backstage.io/v1alpha1
                kind: Component
                metadata:
                  name: $entity
                spec:
                  type: service
                """.trimIndent()
            )
        }

    private fun sourceMap(vararg entries: SourceMap.Entry): SourceMap {
        val file = File(dir, "catalog-sources.yaml")
        file.writeText(
            buildString {
                appendLine("${SourceMap.FORMAT_KEY}: \"${SourceMap.FORMAT_VERSION}\"")
                appendLine("catalogs:")
                for (e in entries) {
                    appendLine("  - file: \"${e.file}\"")
                    appendLine("    repo: \"${e.repo}\"")
                    appendLine("    ref: \"${e.ref}\"")
                    appendLine("    commit: \"${e.commit}\"")
                    appendLine("    path: \"${e.path}\"")
                    e.blobUrl?.let { appendLine("    blobUrl: \"$it\"") }
                    e.contentSha256?.let { appendLine("    contentSha256: \"$it\"") }
                    e.committedAt?.let { appendLine("    committedAt: \"$it\"") }
                    e.authorName?.let { appendLine("    authorName: \"$it\"") }
                }
            }
        )
        return SourceMap.load(file)
    }

    private fun entry(
        file: String,
        repo: String = "https://git.example.org/group/order-service",
        commit: String = upstreamCommit,
        path: String = "catalog-info.yaml",
        contentSha256: String? = "4c294617b60715c1d218e61164a3abd4808a4284cbc30e6728a01ad9aada4481",
    ) = SourceMap.Entry(
        file = file,
        repo = repo,
        ref = "main",
        commit = commit,
        path = path,
        blobUrl = "$repo/-/blob/$commit/$path",
        contentSha256 = contentSha256,
        committedAt = "2026-07-30T12:01:02Z",
        authorName = "Lead Architect",
    )

    private fun convert(
        input: File,
        map: SourceMap,
        reports: MutableList<String> = mutableListOf(),
    ): Model {
        val model = if (input.isDirectory) BackstageParser().parseDirectory(input, modelId)
                    else BackstageParser().parse(input, modelId)
        return LinkedArchiEmitter { reports.add(it) }.emit(
            model,
            ConversionOptions(
                inputFile = input, baseIri = baseIri, modelId = modelId,
                runProvenance = run, sourceMap = map,
            ),
        )
    }

    /**
     * The source **file** entities, selected by the predicate that only a file carries.
     *
     * Not "everything typed `prov:Entity`", which this used to be. The provenance graph now also
     * describes the upstream blob each descriptor is `prov:alternateOf`, and that is an entity too — so
     * the type alone stopped identifying source files. `schema:name` is what a file has and a blob does
     * not; the repository and the author have one but are not `prov:Entity`.
     */
    private fun Model.sourceEntities(): Set<IRI> =
        filter(null, RDF.TYPE, PROV.ENTITY).subjects().filterIsInstance<IRI>()
            .filter { contains(it, schemaNameIri, null) }
            .toSet()

    private val schemaNameIri: IRI = vf.createIRI("https://schema.org/name")

    private fun Model.one(subject: IRI, predicate: IRI): String? =
        filter(subject, predicate, null).objects().singleOrNull()?.stringValue()

    // ── What the map supplies ───────────────────────────────────────────────

    @Test
    fun `the identifying path is the one inside the upstream repository`() {
        val file = descriptor("orders/order-service.yaml", "order-service")
        val rdf = convert(file, sourceMap(entry("orders/order-service.yaml")))

        val source = rdf.sourceEntities().single()
        // Not "orders/order-service.yaml", which is where the pull happened to put it, and not a path
        // in the converting repository either. Under `schema:name`; `dct:source` carries the blob IRI
        // whenever the map supplies enough to build one, which for a pulled descriptor it does.
        assertEquals("catalog-info.yaml", rdf.one(source, schemaNameIri))
    }

    @Test
    fun `the commit is the upstream one, not the converting repository's`() {
        val file = descriptor("orders/order-service.yaml", "order-service")
        val rdf = convert(file, sourceMap(entry("orders/order-service.yaml")))

        val source = rdf.sourceEntities().single()
        assertEquals(upstreamCommit, rdf.one(source, dctIdentifier))
        assertTrue(
            rdf.none { it.`object`.stringValue().contains(run.commit!!.sha) },
            "the converting repository's commit must not describe a pulled descriptor",
        )
    }

    @Test
    fun `the upstream repository is asserted, so the descriptor is identifiable without parsing a URL`() {
        // `dct:source` is "catalog-info.yaml" for every descriptor in a pulled catalog, so on its own it
        // identifies nothing. Repository plus path plus commit is the identity, and this is the triple
        // that used to be missing — the repository was recoverable only from an `rdfs:seeAlso` URL,
        // which asserts no relationship.
        val file = descriptor("orders/order-service.yaml", "order-service")
        val rdf = convert(file, sourceMap(entry("orders/order-service.yaml")))
        val source = rdf.sourceEntities().single()

        val repository = vf.createIRI("https://git.example.org/group/order-service")
        assertEquals(repository.stringValue(), rdf.one(source, vf.createIRI("http://purl.org/dc/terms/isPartOf")))
        assertTrue(rdf.contains(repository, RDF.TYPE, PROV.COLLECTION), "the repository must be described")
        assertEquals("group/order-service", rdf.one(repository, vf.createIRI("https://schema.org/name")))
    }

    @Test
    fun `the descriptor is stated to be the same document as the upstream blob`() {
        val file = descriptor("orders/order-service.yaml", "order-service")
        val rdf = convert(file, sourceMap(entry("orders/order-service.yaml")))
        val source = rdf.sourceEntities().single()

        val blob = vf.createIRI(
            "https://git.example.org/group/order-service/-/blob/$upstreamCommit/catalog-info.yaml"
        )
        assertTrue(rdf.contains(source, PROV.ALTERNATE_OF, blob), "expected prov:alternateOf $blob")
        assertTrue(rdf.contains(blob, RDF.TYPE, PROV.ENTITY), "the alternate must not be a dangling node")
    }

    @Test
    fun `the content digest the pull recorded reaches the graph`() {
        val file = descriptor("orders/order-service.yaml", "order-service")
        val rdf = convert(file, sourceMap(entry("orders/order-service.yaml")))
        val source = rdf.sourceEntities().single()

        assertEquals(
            "4c294617b60715c1d218e61164a3abd4808a4284cbc30e6728a01ad9aada4481",
            rdf.one(source, vf.createIRI("https://schema.org/sha256")),
        )
        // And the commit keeps `dct:identifier` — two identifiers on one subject is the ambiguity
        // ADR 0008 removed from the diagram.
        assertEquals(upstreamCommit, rdf.one(source, dctIdentifier))
    }

    @Test
    fun `every element resolves to its own repository through the provenance graph`() {
        // The outcome, not the triples: from a concept, one hop to its source and one more to the
        // repository it came from. This is the query the downstream report could not write.
        descriptor("orders/order-service.yaml", "order-service")
        descriptor("payments/payment-service.yaml", "payment-service")
        val rdf = convert(
            dir,
            sourceMap(
                entry(
                    "orders/order-service.yaml",
                    repo = "https://git.example.org/group/order-service",
                    commit = "1111111111111111111111111111111111111111",
                ),
                entry(
                    "payments/payment-service.yaml",
                    repo = "https://git.example.org/group/payment-service",
                    commit = "2222222222222222222222222222222222222222",
                ),
            ),
        )

        val dctIsPartOf = vf.createIRI("http://purl.org/dc/terms/isPartOf")
        fun repositoryOf(name: String): String? {
            val element = vf.createIRI("${baseIri}backstage/$modelId/element/component/default/$name")
            val source = rdf.filter(element, PROV.WAS_DERIVED_FROM, null).objects().single() as IRI
            return rdf.one(source, dctIsPartOf)
        }

        assertEquals("https://git.example.org/group/order-service", repositoryOf("order-service"))
        assertEquals("https://git.example.org/group/payment-service", repositoryOf("payment-service"))
    }

    @Test
    fun `the blob url points into the upstream repository`() {
        val file = descriptor("orders/order-service.yaml", "order-service")
        val rdf = convert(file, sourceMap(entry("orders/order-service.yaml")))

        // On `prov:alternateOf`, which states that the proxy and the blob are the same document. Not on
        // `rdfs:seeAlso`, which asserted nothing, and not on `dct:source`, which would have said the file
        // was derived from itself.
        val source = rdf.sourceEntities().single()
        val blob = "https://git.example.org/group/order-service/-/blob/$upstreamCommit/catalog-info.yaml"
        assertEquals(blob, rdf.one(source, PROV.ALTERNATE_OF))
        assertTrue(rdf.filter(source, RDFS.SEEALSO, null).isEmpty())
        assertTrue(rdf.filter(source, dctSource, null).isEmpty())
        // The derivation is on the output. The model names the blob, since the map supplied one.
        assertEquals(blob, rdf.one(vf.createIRI("${baseIri}backstage/$modelId/model"), dctSource))
    }

    @Test
    fun `the commit activity and its author come from the map`() {
        val file = descriptor("orders/order-service.yaml", "order-service")
        val rdf = convert(file, sourceMap(entry("orders/order-service.yaml")))

        // The commit node lives in the base-scoped provenance namespace, not as a fragment of this
        // model's graph — one commit is one node however many models were built from it.
        val commitNode = ConversionProvenance.Nodes(baseIri).commit(upstreamCommit)
        assertTrue(rdf.contains(commitNode, RDF.TYPE, PROV.ACTIVITY), "was ${rdf.subjects()}")
        assertEquals("2026-07-30T12:01:02Z", rdf.one(commitNode, PROV.ENDED_AT_TIME))
        val author = rdf.filter(commitNode, PROV.WAS_ASSOCIATED_WITH, null).objects().single() as IRI
        assertEquals("Lead Architect", rdf.one(author, vf.createIRI("https://schema.org/name")))
    }

    // ── Several repositories in one model ───────────────────────────────────

    @Test
    fun `each descriptor gets its own repository and its own commit`() {
        // The case the whole mechanism exists for: one model, many source repositories, and no single
        // commit that describes them all.
        descriptor("orders/order-service.yaml", "order-service")
        descriptor("payments/payment-service.yaml", "payment-service")
        val map = sourceMap(
            entry(
                "orders/order-service.yaml",
                repo = "https://git.example.org/group/order-service",
                commit = "1111111111111111111111111111111111111111",
            ),
            entry(
                "payments/payment-service.yaml",
                repo = "https://git.example.org/group/payment-service",
                commit = "2222222222222222222222222222222222222222",
            ),
        )

        val rdf = convert(dir, map)

        val byCommit = rdf.sourceEntities().associateWith { rdf.one(it, dctIdentifier) }
        assertEquals(
            setOf("1111111111111111111111111111111111111111", "2222222222222222222222222222222222222222"),
            byCommit.values.toSet(),
        )
        val blobs = rdf.filter(null, PROV.ALTERNATE_OF, null).objects().map { it.stringValue() }
        assertTrue(blobs.any { it.contains("group/order-service/-/blob/1111111111") }, "was $blobs")
        assertTrue(blobs.any { it.contains("group/payment-service/-/blob/2222222222") }, "was $blobs")
    }

    @Test
    fun `an entity is derived from the entity describing its own upstream file`() {
        descriptor("orders/order-service.yaml", "order-service")
        descriptor("payments/payment-service.yaml", "payment-service")
        val rdf = convert(
            dir,
            sourceMap(
                entry("orders/order-service.yaml", commit = "1111111111111111111111111111111111111111"),
                entry(
                    "payments/payment-service.yaml",
                    repo = "https://git.example.org/group/payment-service",
                    commit = "2222222222222222222222222222222222222222",
                ),
            ),
        )

        fun originCommitOf(name: String): String? {
            val element = vf.createIRI("${baseIri}backstage/$modelId/element/component/default/$name")
            val source = rdf.filter(element, PROV.WAS_DERIVED_FROM, null).objects().single() as IRI
            return rdf.one(source, dctIdentifier)
        }
        assertEquals("1111111111111111111111111111111111111111", originCommitOf("order-service"))
        assertEquals("2222222222222222222222222222222222222222", originCommitOf("payment-service"))
    }

    // ── Falling back ────────────────────────────────────────────────────────

    @Test
    fun `a file the map does not mention falls back, and the run says so`() {
        // A catalog may mix pulled descriptors with committed ones, and the fallback is right for the
        // committed half. What must not happen is silence: a map that has drifted from the manifest
        // would otherwise attribute the very files it exists to describe to the wrong repository.
        descriptor("orders/order-service.yaml", "order-service")
        descriptor("orders/unmapped.yaml", "unmapped-service")
        val reports = mutableListOf<String>()

        convert(dir, sourceMap(entry("orders/order-service.yaml")), reports)

        val message = reports.singleOrNull { it.contains("not in the source map") }
        assertNotNull(message, "was $reports")
        assertTrue(message.contains("unmapped.yaml"), message)
        assertTrue(!message.contains("order-service.yaml"), "the mapped file is not a problem: $message")
    }

    @Test
    fun `with no map at all nothing is reported`() {
        descriptor("orders/order-service.yaml", "order-service")
        val reports = mutableListOf<String>()
        convert(dir, SourceMap.empty(), reports)
        assertTrue(reports.none { it.contains("source map") }, "was $reports")
    }
}
