package archi.linked.converter.plantuml

import archi.linked.converter.core.Conformance
import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.core.extension.ExtensionAssertion
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A view says what kind of diagram it is with `arch:viewConformsToViewpoint`, and a model says what
 * language it is in with `arch:modelConformsToMetamodel` — ADR 0006.
 *
 * This replaced `uml:diagramType "SEQUENCE"`: an undeclared predicate in the published `uml:`
 * namespace, carrying a Kotlin enum name as a plain string. Nothing upstream declared it, so no shape
 * could constrain it, and the value had no label, no definition and no way to tell a typo from a new
 * kind of diagram.
 *
 * **Why the detection is pinned per kind.** `PlantUmlParser.detectEntityDiagramType` matches substrings
 * against PlantUML's *own* diagram class simple names and falls back to `DiagramType.CLASS`, so a
 * rename inside the PlantUML library silently reclassifies diagrams and the failure mode is
 * "everything becomes a class diagram" rather than an error. While the kind only produced a string
 * nobody read, that was a latent risk. It now produces a conformance claim that SHACL acts on, so each
 * kind gets a test that fails when the library moves under us.
 */
class ViewpointConformanceTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/g/"
    private val arch = "https://meta.linked.archi/core#"
    private val umlvp = Conformance.ViewpointNamespaces.UML

    private fun convert(
        source: String,
        viewAssertions: List<ExtensionAssertion> = emptyList(),
        prefixes: Map<String, String> = emptyMap(),
        emitExtensionData: Boolean = false,
    ): Model {
        val model = PlantUmlParser().parseSource(source, modelId = "m", sourceFile = "d.puml")
        return LinkedArchiEmitter().emit(
            model,
            ConversionOptions(
                inputFile = File("d.puml"),
                baseIri = base,
                modelId = "m",
                emitExtensionData = emitExtensionData,
                metadata = ModelMetadata(
                    modelId = "m",
                    fileName = "d.puml",
                    viewAssertions = viewAssertions,
                    prefixes = prefixes,
                ),
            ),
        )
    }

    /** Every `arch:viewConformsToViewpoint` object in the graph. */
    private fun viewpoints(graph: Model): List<String> =
        graph.filter(null, vf.createIRI(arch, "viewConformsToViewpoint"), null)
            .map { it.`object`.stringValue() }

    /** Every `arch:modelConformsToMetamodel` object in the graph. */
    private fun metamodels(graph: Model): List<String> =
        graph.filter(null, vf.createIRI(arch, "modelConformsToMetamodel"), null)
            .map { it.`object`.stringValue() }

    // ── The mapping, one case per kind PlantUML can express ──────────────────────

    /**
     * A diagram kind, the source that produces it, and the viewpoint it must resolve to.
     *
     * Each source is the minimum that makes PlantUML pick that diagram class and populate it with the
     * leaves the detection reads. Held as data rather than as a `@CsvSource` because the sources are
     * multi-line and CSV escaping of newlines obscures what is being tested.
     */
    private data class Case(
        val kind: DiagramType,
        val viewpointLocalName: String,
        val source: String,
    )

    private val cases = listOf(
        Case(DiagramType.CLASS, "ClassDiagram", "class Order\nclass Line\nOrder *-- Line"),
        Case(DiagramType.COMPONENT, "ComponentDiagram", "[Payments] --> [Ledger]"),
        Case(DiagramType.USECASE, "UseCaseDiagram", "actor User\nUser --> (Checkout)"),
        Case(DiagramType.DEPLOYMENT, "DeploymentDiagram", "node Server\nartifact App\nServer --> App"),
        Case(DiagramType.STATE, "StateMachineDiagram", "[*] --> Idle\nIdle --> [*]"),
        Case(
            DiagramType.SEQUENCE,
            "SequenceDiagram",
            "participant ClientApp\nparticipant OrderService\nClientApp -> OrderService: create order",
        ),
    )

    private fun Case.puml() = "@startuml\n$source\n@enduml"

    /**
     * Each diagram kind is detected, and resolves to the viewpoint UML 2.5.1 names for it.
     *
     * Both halves are asserted in one test on purpose: the detection and the mapping are separately
     * capable of being wrong, and a failure needs to say which. `DiagramType` is checked first so a
     * PlantUML change that reclassifies a diagram reports as a detection failure rather than as a
     * mysteriously missing triple.
     *
     * These six are the kinds PlantUML can express. The other eight of UML's fourteen are left to the
     * author's own `'!la-view-link` rather than guessed at.
     */
    @Test
    fun `each diagram kind is detected and maps to its published viewpoint`() {
        for (case in cases) {
            assertEquals(
                case.kind,
                PlantUmlParser().parseSource(case.puml(), modelId = "m", sourceFile = "d.puml").diagramType,
                "detection changed for ${case.kind}: PlantUML resolved a different DiagramType",
            )
            assertEquals(
                listOf(umlvp + case.viewpointLocalName),
                viewpoints(convert(case.puml())),
                "${case.kind} should conform to exactly one viewpoint, ${case.viewpointLocalName}",
            )
        }
    }

    /**
     * A component diagram is not a class diagram, and a deployment diagram is not a component diagram.
     *
     * The regression this whole test class exists for. PlantUML serves component, use case *and*
     * deployment diagrams from one `DescriptionDiagram` class, and the detection used to match
     * substrings against the class name for `Component`, `UseCase` and `Deploy` — none of which appear
     * in it. All four branches were dead and everything fell through `else` to `CLASS`, so a component
     * diagram, a use case diagram and a deployment diagram all reported `CLASS`.
     *
     * Invisible while the kind was a string nobody read. Now it would be a false
     * `arch:viewConformsToViewpoint umlvp:ClassDiagram` that SHACL acts on and a consumer believes.
     */
    @Test
    fun `a DescriptionDiagram is not silently reported as a class diagram`() {
        val misreadable = cases.filter {
            it.kind in setOf(DiagramType.COMPONENT, DiagramType.USECASE, DiagramType.DEPLOYMENT)
        }
        assertEquals(3, misreadable.size, "the three DescriptionDiagram kinds should all be covered")
        for (case in misreadable) {
            val actual = PlantUmlParser()
                .parseSource(case.puml(), modelId = "m", sourceFile = "d.puml").diagramType
            assertEquals(case.kind, actual, "${case.kind} was misdetected as $actual")
            assertTrue(
                viewpoints(convert(case.puml())).none { it == "${umlvp}ClassDiagram" },
                "${case.kind} must not claim conformance to the class-diagram viewpoint",
            )
        }
    }

    /**
     * `DiagramType.UNKNOWN` emits nothing rather than a viewpoint named after it.
     *
     * Asserted against the mapping directly: `detectEntityDiagramType` falls back to `CLASS` and the
     * sequence path hard-codes `SEQUENCE`, so no source text reaches `UNKNOWN` today. The enum member
     * exists and something must say what it means, which is that absence is the answer — `"UNKNOWN"`
     * was a value a consumer could match on, and it meant "the detector did not recognise this".
     */
    @Test
    fun `an unrecognised diagram kind claims no viewpoint`() {
        assertNull(UmlTypeDefaults.viewpointIri(DiagramType.UNKNOWN, umlvp))
    }

    /** Every other member does resolve, so a kind added to the enum cannot be silently unmapped. */
    @Test
    fun `every diagram kind but UNKNOWN resolves to a viewpoint`() {
        val unmapped = DiagramType.entries
            .filter { it != DiagramType.UNKNOWN }
            .filter { UmlTypeDefaults.viewpointIri(it, umlvp) == null }
        assertTrue(unmapped.isEmpty(), "no viewpoint mapped for $unmapped")
    }

    // ── The old predicate is gone ────────────────────────────────────────────────

    /**
     * `uml:diagramType` is not emitted any more, in any form.
     *
     * Checked as an absent predicate rather than an absent triple: the point is that the converter no
     * longer mints a term into the published UML namespace that the UML ontology does not declare.
     */
    @Test
    fun `the undeclared diagramType predicate is no longer emitted`() {
        val graph = convert("@startuml\nclass Order\n@enduml")
        val diagramType = vf.createIRI(UmlTypeDefaults.UML_NS, "diagramType")
        assertTrue(
            graph.filter(null, diagramType, null).isEmpty(),
            "uml:diagramType is undeclared upstream and must not be emitted",
        )
    }

    // ── The model's language ─────────────────────────────────────────────────────

    /** The model conforms to UML 2.5.1 — PlantUML is a syntax, and UML is what its output is typed in. */
    @Test
    fun `the model conforms to the UML metamodel`() {
        val graph = convert("@startuml\nclass Order\n@enduml")
        assertEquals(listOf(Conformance.Metamodels.UML2), metamodels(graph))
        assertEquals(
            "https://meta.linked.archi/uml/metamodel#UML2",
            Conformance.Metamodels.UML2,
            "the metamodel IRI is published upstream and is not ours to change",
        )
    }

    // ── Precedence: a declared viewpoint beats a detected one ────────────────────

    /**
     * An author's own `arch:viewConformsToViewpoint` suppresses the detected one.
     *
     * Not a nicety. Both land on the same predicate and `archimate3.2-viewpoint-shapes.ttl` constrains
     * it with `sh:maxCount 1`, so emitting both would give the view two viewpoints and turn the
     * author's annotation into a validation failure. Only the declared triple should be in the graph,
     * and it is written by the extension-data route rather than by the conformance code under test.
     */
    @Test
    fun `a declared viewpoint suppresses the detected one`() {
        val graph = convert(
            source = "@startuml\nclass Order\n@enduml",
            viewAssertions = listOf(
                ExtensionAssertion.of(
                    subject = "view",
                    predicate = "arch:viewConformsToViewpoint",
                    target = "archvp:Roadmap",
                    origin = "diagram-index.yaml",
                )
            ),
            prefixes = mapOf(
                "arch" to arch,
                "archvp" to Conformance.ViewpointNamespaces.CORE,
            ),
            emitExtensionData = true,
        )
        assertEquals(
            listOf("${Conformance.ViewpointNamespaces.CORE}Roadmap"),
            viewpoints(graph),
            "the author's viewpoint should be the only one — the detected ClassDiagram is suppressed",
        )
    }

    /**
     * Without `--emit-extension-data` the annotation is read and ignored, so the detected value stands.
     *
     * Suppressing on account of an annotation that is not going to be written would leave the view with
     * no viewpoint at all — worse than the value the parser could infer.
     */
    @Test
    fun `a declared viewpoint that will not be emitted does not suppress the detected one`() {
        val graph = convert(
            source = "@startuml\nclass Order\n@enduml",
            viewAssertions = listOf(
                ExtensionAssertion.of(
                    subject = "view",
                    predicate = "arch:viewConformsToViewpoint",
                    target = "archvp:Roadmap",
                    origin = "diagram-index.yaml",
                )
            ),
            prefixes = mapOf("arch" to arch, "archvp" to Conformance.ViewpointNamespaces.CORE),
            emitExtensionData = false,
        )
        assertEquals(listOf("${umlvp}ClassDiagram"), viewpoints(graph))
    }

    /**
     * A declaration written as an absolute IRI suppresses just as a CURIE does.
     *
     * The two forms name the same predicate, so matching only the prefixed spelling would emit both
     * viewpoints for an author who wrote the IRI out in full — the failure the `sh:maxCount 1` case
     * above describes, reached by a different route.
     */
    @Test
    fun `an absolute-IRI declaration also suppresses the detected viewpoint`() {
        val graph = convert(
            source = "@startuml\nclass Order\n@enduml",
            viewAssertions = listOf(
                ExtensionAssertion.of(
                    subject = "view",
                    predicate = "${arch}viewConformsToViewpoint",
                    target = "${umlvp}CommunicationDiagram",
                    origin = "d.puml:3",
                )
            ),
            emitExtensionData = true,
        )
        assertEquals(listOf("${umlvp}CommunicationDiagram"), viewpoints(graph))
    }

    /**
     * An unrelated view-level annotation leaves the detected viewpoint alone.
     *
     * The guard against a suppression rule that fires on any annotation rather than on this predicate.
     */
    @Test
    fun `an unrelated view annotation does not suppress the viewpoint`() {
        val graph = convert(
            source = "@startuml\nclass Order\n@enduml",
            viewAssertions = listOf(
                ExtensionAssertion.of(
                    subject = "view",
                    predicate = "arch:architectureState",
                    target = "arch:Target",
                    origin = "diagram-index.yaml",
                )
            ),
            prefixes = mapOf("arch" to arch),
            emitExtensionData = true,
        )
        assertTrue(
            viewpoints(graph).contains("${umlvp}ClassDiagram"),
            "an architectureState annotation says nothing about the viewpoint",
        )
    }
}
