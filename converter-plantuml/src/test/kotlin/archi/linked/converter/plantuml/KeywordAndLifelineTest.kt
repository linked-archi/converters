package archi.linked.converter.plantuml

import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the PlantUML keyword becomes, and what a sequence participant is typed as — ADR 0007.
 *
 * Two defects fixed together, because the same field caused both.
 *
 * **`uml:stereotype` was an undeclared predicate that lied about its own meaning.** Nothing in
 * `linked-archi-meta` declares it, so no shape could constrain it — and UML *does* publish a stereotype
 * mechanism (`uml:Profile`, `uml:Stereotype`, `uml:ProfileApplication`), so the name implied a profile
 * application that was not happening. The values are PlantUML's own `LeafType` / `ParticipantType`
 * constants; a user-written `<<stereotype>>`, which would be a real UML stereotype, is not read at all.
 *
 * **A sequence diagram produced three unrelated metaclasses on one lifeline axis.** The keyword was
 * resolved through a class-diagram table, so `participant` became `uml:Lifeline`, `actor` became
 * `uml:Actor`, and `database` became `uml:Node` — a *deployment* metaclass. UML 2.5.1 §17.3: every
 * participant in an Interaction is a `Lifeline`.
 */
class KeywordAndLifelineTest {

    private val vf = SimpleValueFactory.getInstance()
    private val uml = UmlTypeDefaults.UML_NS
    private val base = "https://example.org/g/"

    private fun convert(body: String): Model {
        val source = "@startuml\n$body\n@enduml"
        val parsed = PlantUmlParser().parseSource(source, modelId = "m", sourceFile = "d.puml")
        return LinkedArchiEmitter().emit(
            parsed,
            ConversionOptions(inputFile = File("d.puml"), baseIri = base, modelId = "m"),
        )
    }

    private fun keywords(graph: Model): List<String> =
        graph.filter(null, vf.createIRI("https://schema.org/keywords"), null)
            .map { it.`object`.stringValue() }
            .sorted()

    /** The class an element with this display name was typed with, minus the two core types. */
    private fun umlTypeOf(graph: Model, name: String): String? =
        graph.filter(vf.createIRI("${base}plantuml/m/element/$name"), RDF.TYPE, null)
            .map { it.`object`.stringValue() }
            .singleOrNull { it.startsWith(uml) }
            ?.removePrefix(uml)

    // ── The undeclared predicate is gone ─────────────────────────────────────────

    /**
     * `uml:stereotype` is not emitted for any keyword, including the ones whose value survives.
     *
     * Asserted as an absent *predicate*: the point is that the converter no longer mints a term into
     * the published `uml:` namespace that the UML ontology does not declare.
     */
    @Test
    fun `the undeclared stereotype predicate is no longer emitted`() {
        val graph = convert("class Order\nboundary Ui\nactor User\nUser --> (Checkout)")
        assertTrue(
            graph.filter(null, vf.createIRI(uml, "stereotype"), null).isEmpty(),
            "uml:stereotype is undeclared upstream and must not be emitted",
        )
    }

    // ── The keyword survives only where it adds something ────────────────────────

    /**
     * A keyword that names its own class is dropped rather than restated in a weaker form.
     *
     * `class` → `uml:Class`, `interface` → `uml:Interface`, `package` → `uml:Package`. Publishing these
     * as keywords would duplicate `rdf:type` as an unconstrained string.
     */
    @Test
    fun `a keyword that names its own class is not published`() {
        val graph = convert("class Order\ninterface Payable\npackage Domain {\n  class Line\n}")
        assertEquals(emptyList(), keywords(graph))
    }

    /**
     * A keyword the class cannot express is published.
     *
     * `boundary`, `control`, `entity`, `collections` and `queue` all resolve to `uml:Class`, so the
     * keyword is the only record that the author drew a robustness or collection stereotype.
     */
    @Test
    fun `a keyword the class cannot express is published`() {
        val graph = convert("boundary Ui\ncontrol Coordinator\nentity Order\nqueue Inbox")
        assertEquals(listOf("boundary", "control", "entity", "queue"), keywords(graph))
    }

    /** `enum` is an abbreviation of `uml:Enumeration`, so it restates its class and is dropped. */
    @Test
    fun `an abbreviated keyword is not published`() {
        val graph = convert("enum Status")
        assertEquals("Enumeration", umlTypeOf(graph, "Status"))
        assertEquals(emptyList(), keywords(graph))
    }

    /** `participant` is PlantUML's default, so `uml:Lifeline` already says everything it says. */
    @Test
    fun `the default participant keyword is not published`() {
        val graph = convert("participant Web\nWeb -> Web: ping")
        assertEquals("Lifeline", umlTypeOf(graph, "Web"))
        assertEquals(emptyList(), keywords(graph))
    }

    // ── `abstract` becomes a real UML attribute ──────────────────────────────────

    /**
     * `abstract class Foo` publishes `uml:isAbstract true`, not a keyword string.
     *
     * The class is `uml:Class` whether or not the author wrote `abstract`, so the old
     * `uml:stereotype "abstract"` was the sole record of it — reachable only by a consumer who knew
     * PlantUML's keyword vocabulary. `uml:isAbstract` is published upstream and maps to UML 2.5.1 §9.2
     * `Classifier::isAbstract`.
     */
    @Test
    fun `the abstract keyword becomes uml isAbstract`() {
        val graph = convert("abstract class Shape\nclass Circle\nShape <|-- Circle")
        assertEquals("Class", umlTypeOf(graph, "Shape"))
        val isAbstract = graph.filter(null, vf.createIRI(uml, "isAbstract"), null)
        assertEquals(1, isAbstract.size, "only the abstract class should carry it")
        assertEquals("true", isAbstract.single().`object`.stringValue())
        assertEquals(
            "${base}plantuml/m/element/Shape",
            isAbstract.single().subject.stringValue(),
        )
        assertTrue(keywords(graph).isEmpty(), "isAbstract carries it, so no keyword is published")
    }

    // ── Sequence participants are lifelines ──────────────────────────────────────

    /**
     * Every participant in a sequence diagram is `uml:Lifeline`, whatever shape was asked for.
     *
     * Before: `participant` → `uml:Lifeline`, `actor` → `uml:Actor`, `database` → `uml:Node`. Three
     * unrelated metaclasses on one lifeline axis, and `uml:Node` is a deployment metaclass that has no
     * business describing a message participant. `uml:Lifeline` is also `rdfs:subClassOf
     * uml:NamedElement` rather than a Classifier, so these were different branches of the hierarchy
     * satisfying different shapes, not two granularities of one idea.
     */
    @Test
    fun `every sequence participant is a lifeline`() {
        val graph = convert(
            """
            actor Customer
            participant Web_Shop
            database Order_DB
            boundary Api
            Customer -> Web_Shop: order
            Web_Shop -> Order_DB: save
            Web_Shop -> Api: call
            """.trimIndent()
        )
        for (name in listOf("Customer", "Web_Shop", "Order_DB", "Api")) {
            assertEquals("Lifeline", umlTypeOf(graph, name), "$name should be a uml:Lifeline")
        }
    }

    /**
     * The shape distinction is not lost — it moves to `schema:keywords`.
     *
     * UML's own home for what a lifeline stands for is `Lifeline::represents`, which needs a
     * `ConnectableElement` this converter does not synthesise, so the actor-ness is published as a
     * keyword rather than invented as a structure.
     */
    @Test
    fun `a sequence participant keeps its shape as a keyword`() {
        val graph = convert("actor Customer\ndatabase Order_DB\nCustomer -> Order_DB: read")
        assertEquals(listOf("actor", "database"), keywords(graph))
    }

    /**
     * A use case actor stays `uml:Actor` — only sequence diagrams are overridden.
     *
     * The reason the override takes the diagram kind rather than changing the mapping table: outside an
     * Interaction, `actor` genuinely is a `uml:Actor`, and there the keyword names its own class and is
     * dropped.
     */
    @Test
    fun `a use case actor is still an Actor`() {
        val graph = convert("actor User\nUser --> (Checkout)")
        assertEquals("Actor", umlTypeOf(graph, "User"))
        assertEquals(emptyList(), keywords(graph), "here 'actor' names its own class")
    }

    // ── Keywords PlantUML hides behind one LeafType ──────────────────────────────

    /**
     * `actor`, `node`, `artifact` and `database` resolve to their own classes, not to `uml:Component`.
     *
     * The third instance of one root cause. PlantUML reports every one of these as
     * `LeafType.DESCRIPTION` on a `DescriptionDiagram` and distinguishes them only by the `USymbol` it
     * draws, so mapping the leaf type alone made them all `component`. The consequence was that
     * `uml:Actor` was **never emitted from any diagram**: the `"actor"` entry in
     * `UmlTypeDefaults.ELEMENT_TYPES` was reachable only from a sequence participant, and those are
     * lifelines.
     *
     * Pinned per keyword because the detection reads PlantUML's internal symbol class names, so a
     * rename upstream should fail here rather than quietly relabel every actor as a component.
     */
    @Test
    fun `description-diagram symbols resolve to their own classes`() {
        val graph = convert(
            """
            actor User
            User --> (Checkout)
            node Server
            artifact App
            database Store
            component Svc
            """.trimIndent()
        )
        assertEquals("Actor", umlTypeOf(graph, "User"))
        assertEquals("UseCase", umlTypeOf(graph, "Checkout"))
        assertEquals("Node", umlTypeOf(graph, "Server"))
        assertEquals("Artifact", umlTypeOf(graph, "App"))
        assertEquals("Node", umlTypeOf(graph, "Store"))
        assertEquals("Component", umlTypeOf(graph, "Svc"))
    }

    /**
     * Only `database` publishes a keyword out of that set, and for the reason the rule gives.
     *
     * `actor`, `node`, `artifact` and `component` each name their own class. `database` resolves to
     * `uml:Node`, which does not say "database", so the keyword is the only record of it.
     */
    @Test
    fun `only the keyword that outlives its class is published`() {
        val graph = convert("actor User\nUser --> (Checkout)\nnode Server\nartifact App\ndatabase Store")
        assertEquals(listOf("database"), keywords(graph))
    }

    // ── The rule itself ──────────────────────────────────────────────────────────

    /** A null keyword publishes nothing rather than defaulting to something. */
    @Test
    fun `a missing keyword publishes nothing`() {
        assertNull(UmlTypeDefaults.publishableKeyword(null, "${uml}Class"))
    }

    /** The comparison ignores case, so `Class` and `class` are still one restatement. */
    @Test
    fun `the redundancy check ignores case`() {
        assertNull(UmlTypeDefaults.publishableKeyword("class", "${uml}Class"))
        assertNull(UmlTypeDefaults.publishableKeyword("Class", "${uml}Class"))
    }

    /**
     * A `--type-mapping` override still decides the class, and the keyword is compared against it.
     *
     * A consumer who maps `database` into their own vocabulary is making a deliberate statement, so the
     * diagram-kind default gives way — and if they map it to something named `Database`, the keyword
     * becomes a restatement and drops out on its own.
     */
    @Test
    fun `the redundancy check follows a type-mapping override`() {
        assertNull(UmlTypeDefaults.publishableKeyword("database", "https://example.org/v#Database"))
        assertEquals(
            "database",
            UmlTypeDefaults.publishableKeyword("database", "https://example.org/v#DataStore"),
        )
    }
}
