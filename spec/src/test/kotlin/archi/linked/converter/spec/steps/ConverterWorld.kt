package archi.linked.converter.spec.steps

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Statement
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import java.io.File
import java.nio.file.Files

/**
 * State shared by the steps of one scenario: a scratch workspace, and the result of the last
 * command run in it.
 *
 * Cucumber creates a fresh instance per scenario, so nothing leaks between scenarios.
 */
class ConverterWorld {

    /** Base IRI used by every scenario, so expected IRIs in the features stay short. */
    val baseIri = "https://example.org/la/"

    val workspace: File = Files.createTempDirectory("la-spec").toFile()

    var lastExitCode: Int = -1
        private set
    var lastOutput: String = ""
        private set

    /** The RDF the last `convert` wrote, empty when it wrote nothing. */
    var graph: Model = LinkedHashModel()
        private set

    fun writeFile(relativePath: String, content: String): File {
        val file = File(workspace, relativePath)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return file
    }

    /**
     * Runs a converter jar as a subprocess.
     *
     * @param notation `bpmn`, `plantuml`, `backstage` or `leanix` — picks the jar
     * @param args the CLI arguments, with workspace-relative paths already resolved
     */
    fun run(notation: String, args: List<String>) {
        val jar = jarFor(notation)
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val builder = ProcessBuilder(listOf(java, "-jar", jar.absolutePath) + args)
            .directory(workspace)
            .redirectErrorStream(true)
        withoutAmbientProvenance(builder)
        val process = builder.start()
        lastOutput = process.inputStream.bufferedReader().readText()
        lastExitCode = process.waitFor()
    }

    /**
     * Removes the variables the converters read for provenance from the subprocess environment.
     *
     * A `ProcessBuilder` inherits the environment of whatever launched it, and the converters read
     * `CI_*` and `LA_*` to work out which commit and which container image a run should attribute
     * itself to. Left alone, that makes the outcome of a scenario depend on the machine: this suite
     * runs in CI under `image: gradle:9-jdk25`, so `CI_JOB_IMAGE` is set there and every run would
     * claim to have been performed by the *build* image — passing locally and failing in the
     * pipeline, for a reason nothing in the feature file mentions.
     *
     * A specification states what the CLI does given its inputs, so the environment is an input it
     * has to control rather than inherit. Scenarios that want these facts set them deliberately,
     * through flags such as `--image-ref`. See ADR 0008.
     */
    private fun withoutAmbientProvenance(builder: ProcessBuilder) {
        builder.environment().keys.removeIf { it.startsWith("CI_") || it.startsWith("LA_") || it.startsWith("GITHUB_") }
    }

    /** Loads the TriG/Turtle file the last run was asked to write, if it exists. */
    fun loadGraph(relativePath: String) {
        val file = File(workspace, relativePath)
        graph = if (file.exists() && file.length() > 0) {
            file.inputStream().use { Rio.parse(it, baseIri, formatOf(file)) }
        } else {
            LinkedHashModel()
        }
    }

    fun iri(path: String): IRI = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        .createIRI(baseIri + path.removePrefix("/"))

    /** Subjects in the graph typed as [type], regardless of named graph. */
    fun subjectsTyped(type: IRI): Set<IRI> =
        graph.filter(null, RDF.TYPE, type).subjects().filterIsInstance<IRI>().toSet()

    /**
     * The predicates by which something points *at* [resource], ignoring the ones that say what it is
     * rather than where it sits.
     *
     * `arch:target` is excluded because it runs the other way — from the relationship to its far end —
     * and `rdf:reifies` because its subject is the relationship itself, so counting either would make
     * every relationship look reachable while nothing led to it from an element.
     */
    fun inboundPredicatesOf(resource: IRI): Set<IRI> =
        graph.filter(null, null, resource)
            .map { it.predicate }
            .filterNot { it == archTarget || it == rdfReifies }
            .toSet()

    private val archTarget: IRI = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        .createIRI("https://meta.linked.archi/core#target")

    private val rdfReifies: IRI = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        .createIRI(RDF.NAMESPACE, "reifies")

    fun statementsAbout(subject: IRI): List<Statement> = graph.filter(subject, null, null).toList()

    /**
     * A provenance node, found by the role it plays rather than by its address.
     *
     * The same reasoning as [relationshipNoted]. A provenance node's IRI carries a digest — of the CI
     * job or the start time for a run, of the image reference for an agent, of the repository, commit
     * and path for a source — so it is not something a scenario can write down or a reader can check.
     * [ADR 0008 §3](../../../../../../../../docs/architecture/decisions/0008-provenance-prov-o-and-source-commit.md)
     * says these IRIs are opaque and that identity travels in triples, so a specification that pinned
     * one would be asserting the very thing the ADR tells consumers not to rely on.
     *
     * Each role is identified by the triple only it has:
     *
     * - the **run** is the activity that `prov:used` an input; a commit activity does not
     * - the **agent** is the one `prov:SoftwareAgent`
     * - the **source** is the entity carrying `schema:name` that something *other than a named graph* was
     *   derived from. The upstream blob is a `prov:Entity` too but carries no name; the repository and the
     *   commit author are named but are not `prov:Entity`; and the diagram index is a named entity that
     *   only the curated graph derives from, since it produces no concept of its own.
     */
    fun provenanceRun(): IRI = soleProvNode("conversion run") {
        graph.filter(null, PROV.USED, null).subjects().filterIsInstance<IRI>().distinct()
    }

    fun provenanceAgent(): IRI = soleProvNode("software agent") {
        graph.filter(null, RDF.TYPE, PROV.SOFTWARE_AGENT).subjects().filterIsInstance<IRI>().distinct()
    }

    fun provenanceSource(): IRI = soleProvNode("source entity") {
        graph.filter(null, RDF.TYPE, PROV.ENTITY).subjects().filterIsInstance<IRI>()
            .filter { graph.contains(it, schemaNameIri, null) }
            .filter { entity -> derivedResourcesOf(entity).any { !graph.contains(it, RDF.TYPE, PROV.BUNDLE) } }
            .distinct()
    }

    /** What the graph says was derived from [entity] — concepts, views, models and named graphs alike. */
    private fun derivedResourcesOf(entity: IRI): List<IRI> =
        graph.filter(null, PROV.WAS_DERIVED_FROM, entity).subjects().filterIsInstance<IRI>()

    /** The named graphs the output describes as `prov:Bundle`, with what each was derived from. */
    fun bundleSources(): Map<String, Set<String>> =
        graph.filter(null, RDF.TYPE, PROV.BUNDLE).subjects().filterIsInstance<IRI>().associate { bundle ->
            bundle.stringValue() to graph.filter(bundle, PROV.WAS_DERIVED_FROM, null)
                .objects().map { it.stringValue() }.toSet()
        }

    private val schemaNameIri: IRI = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        .createIRI("https://schema.org/name")

    private fun soleProvNode(role: String, find: () -> List<IRI>): IRI {
        val matches = find()
        require(matches.size == 1) {
            "Expected exactly one $role in the provenance graph, found ${matches.size}: $matches"
        }
        return matches.single()
    }

    /**
     * The relationship whose `skos:notation` is [notation].
     *
     * Relationship IRIs are the one kind a converter has to *synthesise*, and the synthesised segment
     * is bounded — truncated with a digest appended, because a name composed from two endpoint ids and
     * a label has no length limit while a filename does. So the local name is no longer something a
     * specification can sensibly write down, and it never should have been: naming the arrow is what
     * the scenario means, and `skos:notation` is where the composed name is published.
     *
     * Fails if the notation matches nothing, or more than one thing.
     */
    fun relationshipNoted(notation: String): IRI = relationshipSaying(SKOS.NOTATION, "skos:notation", notation)

    /**
     * The relationship whose `dcterms:identifier` is [identifier].
     *
     * For a source that identifies its relationships itself — a LeanIX relation has an id — where
     * [relationshipNoted] is for one that does not, and gets a composed name. The identifier is what
     * the source gives; the notation is what a converter composes (ADR 0012).
     *
     * Fails if the identifier matches nothing, or more than one thing.
     */
    fun relationshipIdentified(identifier: String): IRI = relationshipSaying(DCTERMS.IDENTIFIER, "dcterms:identifier", identifier)

    private fun relationshipSaying(predicate: IRI, term: String, value: String): IRI {
        val matches = graph.filter(null, predicate, null)
            .filter { it.`object`.stringValue() == value }
            .map { it.subject }
            .filterIsInstance<IRI>()
            .filter { it.stringValue().contains("/relationship/") }
            .distinct()
        require(matches.size == 1) {
            val available = graph.filter(null, predicate, null)
                .filter { (it.subject as? IRI)?.stringValue()?.contains("/relationship/") == true }
                .map { it.`object`.stringValue() }.sorted()
            "Expected exactly one relationship with $term '$value', found ${matches.size}. " +
                "Available: $available"
        }
        return matches.single()
    }

    /** Distinct named graph (context) IRIs present in the output. */
    fun namedGraphs(): Set<String> =
        graph.contexts().filterNotNull().map { it.stringValue() }.toSet()

    fun outputFileExists(relativePath: String): Boolean = File(workspace, relativePath).exists()

    fun filesIn(relativeDir: String): List<String> =
        File(workspace, relativeDir).walkTopDown().filter { it.isFile }
            .map { it.relativeTo(File(workspace, relativeDir)).path }
            .sorted().toList()

    fun cleanUp() = workspace.deleteRecursively()

    private fun formatOf(file: File): RDFFormat =
        if (file.extension.equals("trig", ignoreCase = true)) RDFFormat.TRIG else RDFFormat.TURTLE

    private fun jarFor(notation: String): File {
        val root = File(System.getProperty("spec.jarDir") ?: "..")
        val jar = when (notation) {
            "bpmn" -> File(root, "converter-bpmn/build/libs/bpmn2linkedarchi.jar")
            "plantuml" -> File(root, "converter-plantuml/build/libs/plantuml2linkedarchi.jar")
            "backstage" -> File(root, "converter-backstage/build/libs/backstage2linkedarchi.jar")
            "leanix" -> File(root, "converter-leanix/build/libs/leanix2linkedarchi.jar")
            else -> error("No jar known for notation '$notation'")
        }
        check(jar.exists()) {
            "Converter jar not found: ${jar.absolutePath}. Run ./gradlew :converter-$notation:shadowJar"
        }
        return jar
    }
}
