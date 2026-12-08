package archi.linked.converter.structurizr

import archi.linked.converter.core.ConversionVerifier
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.XSD
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A workspace's deployment model reaches the graph, in the classes the published extension declares.
 *
 * The parser read only *top-level* `deploymentNodes`, with no recursion and no relationships, so a
 * workspace that models its infrastructure — the ordinary case for anything deployed — contributed one
 * flat element per root and lost everything beneath it. `children`, `infrastructureNodes` and
 * `containerInstances` are each one level below a node that was being read.
 *
 * What did arrive was mistyped: a deployment node came out as `c4:SoftwareSystem` and an infrastructure
 * node as `c4:Container`, under a comment reading `// fallback`. `https://meta.linked.archi/c4/structurizr#`
 * has declared both classes all along, and the C4 ontology's own description points at it.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StructurizrDeploymentTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val c4 = StructurizrVocabulary.NS_C4
    private val structurizr = StructurizrVocabulary.NS_STRUCTURIZR
    private val base = "https://test.linked.archi/"
    private val modelId = "sundeals"

    private lateinit var model: Model
    private lateinit var parsed: StructurizrModel
    private val reports = mutableListOf<String>()

    @BeforeAll
    fun convert() {
        val fixture = File(javaClass.classLoader.getResource("workspace-properties.json")!!.toURI())
        parsed = StructurizrParser { reports.add(it) }.parse(fixture, modelId)
        model = LinkedArchiEmitter { reports.add(it) }.emit(
            parsed,
            ConversionOptions(
                inputFile = fixture, baseIri = base, modelId = modelId,
                emitDirectRelTriples = true,
            ),
        )
    }

    private fun element(id: String) = vf.createIRI("${base}c4/$modelId/element/$id")
    private fun relationship(id: String) = vf.createIRI("${base}c4/$modelId/relationship/$id")

    /** The whole tree is walked, not just its roots. */
    @Test
    fun `nested deployment nodes and infrastructure nodes are parsed`() {
        assertEquals(
            listOf("20", "21", "26"),
            parsed.elements.filter { it.type == C4ElementType.DEPLOYMENT_NODE }.map { it.id }.sorted(),
            "the root, its two children — only the root was read before",
        )
        assertEquals(
            listOf("22"),
            parsed.elements.filter { it.type == C4ElementType.INFRASTRUCTURE_NODE }.map { it.id },
        )
    }

    /** Both classes are the published ones, not the C4 stand-ins they used to borrow. */
    @Test
    fun `deployment and infrastructure nodes carry their published classes`() {
        assertTrue(
            model.contains(element("21"), RDF.TYPE, vf.createIRI(structurizr, "DeploymentNode")),
            "was ${model.filter(element("21"), RDF.TYPE, null).objects()}",
        )
        assertTrue(
            model.contains(element("22"), RDF.TYPE, vf.createIRI(structurizr, "InfrastructureNode")),
            "was ${model.filter(element("22"), RDF.TYPE, null).objects()}",
        )
        assertTrue(
            model.filter(element("21"), RDF.TYPE, vf.createIRI(c4, "SoftwareSystem")).isEmpty(),
            "a deployment node is not a software system",
        )
    }

    /**
     * Nesting uses the generic core property, because the extension publishes none.
     *
     * Not `c4:hasContainer`, which every non-C4 child used to fall through to — that says the child is
     * a `c4:Container`, which a deployment node is not. Not `dct:isPartOf` either: this project already
     * uses that for folder and model membership, so a consumer could not tell "sits in the Elements
     * folder" from "is nested inside this cluster".
     */
    @Test
    fun `deployment node nesting is expressed as arch hasPart`() {
        assertTrue(
            model.contains(element("20"), vf.createIRI(arch, "hasPart"), element("21")),
            "the region should be part of the cloud",
        )
        assertTrue(
            model.contains(element("21"), vf.createIRI(arch, "hasPart"), element("22")),
            "the router should be part of the region",
        )
        assertTrue(
            model.filter(element("20"), vf.createIRI(c4, "hasContainer"), null).isEmpty(),
            "and not misdescribed as C4 containment",
        )
    }

    /**
     * A container instance is emitted as the relationship it stands for.
     *
     * The published extension declares no `ContainerInstance` class. It declares
     * `structurizr:Deployment`, from `c4:Container` to `structurizr:DeploymentNode`, and
     * `structsh:DeploymentShape` constrains both endpoints to exactly that — so the instance's own id
     * becomes the relationship, its `containerId` the source, and the node it sits in the target.
     */
    @Test
    fun `a container instance becomes a structurizr Deployment relationship`() {
        val deployment = relationship("23")

        assertTrue(
            model.contains(deployment, RDF.TYPE, vf.createIRI(structurizr, "Deployment")),
            "was ${model.filter(deployment, RDF.TYPE, null).objects()}",
        )
        assertTrue(
            model.contains(deployment, vf.createIRI(arch, "source"), element("3")),
            "source is the container the instance names",
        )
        assertTrue(
            model.contains(deployment, vf.createIRI(arch, "target"), element("21")),
            "target is the node it runs on",
        )
    }

    /** The shortcut triple names the deployment, not a use. */
    @Test
    fun `the direct triple for a deployment is structurizr deployedOn`() {
        assertTrue(
            model.contains(element("3"), vf.createIRI(structurizr, "deployedOn"), element("21")),
        )
        assertTrue(
            model.filter(element("3"), vf.createIRI(c4, "uses"), element("21")).isEmpty(),
            "a container does not *use* the node it runs on",
        )
    }

    /**
     * A relationship drawn between two instances lands on the containers instead.
     *
     * Structurizr draws deployment-view relationships between instances, so their endpoints are
     * instance ids. An instance is a relationship here, so left alone `arch:source` would point at a
     * `structurizr:Deployment` rather than an `arch:Element` — which the core endpoint contract rejects
     * and no "what talks to what" query would follow. Redirecting loses which instance and keeps what.
     */
    @Test
    fun `instance endpoints are redirected onto the containers they instantiate`() {
        val instanceToInstance = relationship("42")

        assertTrue(
            model.contains(instanceToInstance, vf.createIRI(arch, "source"), element("3")),
            "was ${model.filter(instanceToInstance, vf.createIRI(arch, "source"), null).objects()}",
        )
        assertTrue(
            model.contains(instanceToInstance, vf.createIRI(arch, "target"), element("4")),
            "was ${model.filter(instanceToInstance, vf.createIRI(arch, "target"), null).objects()}",
        )
    }

    /** Every endpoint resolves to an element, which is the contract the core shapes check. */
    @Test
    fun `relationship endpoints all resolve`() {
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(model, arch)
        assertTrue(issues.isEmpty(), "Missing endpoints: ${issues.joinToString("; ")}")
    }

    /** The two published datatype properties of the extension, both previously unread. */
    @Test
    fun `environment and instances are emitted`() {
        assertEquals(
            listOf("Production"),
            model.filter(element("21"), vf.createIRI(structurizr, "environment"), null)
                .map { it.`object`.stringValue() },
        )
        assertTrue(
            model.contains(
                element("21"),
                vf.createIRI(structurizr, "instances"),
                vf.createLiteral("3", XSD.INTEGER),
            ),
            "was ${model.filter(element("21"), vf.createIRI(structurizr, "instances"), null).objects()}",
        )
    }

    /**
     * A non-integer replica count is left out rather than emitted as something the shapes reject.
     *
     * `structurizr:instances` is `xsd:integer` upstream, and a workspace can legitimately write
     * `"instances": "auto"`. Emitting that as an integer literal would be malformed; emitting it as a
     * string would claim the wrong datatype. Same call the LeanIX converter makes with a lifecycle
     * phase the ontology declares no stage for.
     */
    @Test
    fun `a non-integer instance count is not emitted`() {
        assertTrue(
            model.filter(element("26"), vf.createIRI(structurizr, "instances"), null).isEmpty(),
            "was ${model.filter(element("26"), vf.createIRI(structurizr, "instances"), null).objects()}",
        )
    }

    /**
     * `Container Instance` is Structurizr's own tag, so it is not republished as a keyword.
     *
     * It was absent from the structural set until now only because instances never reached the emitter.
     * Publishing it would restate the `structurizr:Deployment` the instance is already emitted as.
     */
    @Test
    fun `the automatic instance tag is not published as a keyword`() {
        val keywords = model.filter(null, vf.createIRI("https://schema.org/keywords"), null)
            .map { it.`object`.stringValue() }
            .distinct()
            .sorted()
        assertEquals(listOf("Database", "Revenue Critical", "Synchronous"), keywords)
        assertEquals(
            emptyList(),
            LinkedArchiEmitter.authoredTags(listOf("Container Instance", "Software System Instance")),
        )
    }

    /**
     * A software system instance is left out, and the run says so.
     *
     * `structurizr:Deployment` constrains `arch:source` to `c4:Container` and `structsh:DeploymentShape`
     * enforces it, so emitting one would make correct input produce a graph that fails its own
     * validation. A silent omission is indistinguishable from a workspace that had none, which is what
     * the report is for. The fix is upstream — see `todo/UPSTREAM-ISSUES-meta.md`.
     */
    @Test
    fun `a software system instance is reported rather than emitted`() {
        assertTrue(
            parsed.relationships.none { it.id == "25" },
            "was ${parsed.relationships.map { it.id }}",
        )
        assertTrue(
            reports.any { it.contains("softwareSystemInstance") && it.contains("c4:Container") },
            "the report should say what cannot express it, was $reports",
        )
    }

    /** The deployment view still resolves its nodes, now that the elements behind them exist. */
    @Test
    fun `the deployment view references the nodes it draws`() {
        val view = vf.createIRI("${base}c4/$modelId/view/Deployment")
        val nodes = model.filter(null, vf.createIRI("https://meta.linked.archi/core-vis#view"), view)
            .subjects()
        assertEquals(3, nodes.size, "the cloud, the region and the router")
    }

    /** No `_gen_` IRIs crept in with the new subjects. */
    @Test
    fun `no generated IRIs`() {
        val issues = ConversionVerifier.checkNoGeneratedIris(model)
        assertTrue(issues.isEmpty(), "Found _gen_ IRIs: $issues")
    }
}
