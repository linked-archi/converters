package archi.linked.converter.plantuml

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A state diagram converts to a state machine, not to classes joined by associations.
 *
 * Three things were wrong at once and only one of them was visible.
 *
 * Every **simple** state came out `uml:Class`, because a state is a leaf and the leaf mapping had no
 * `LeafType.STATE` branch. Only *composite* states were right, being groups. Nothing reported it:
 * `uml:Class` is a `Classifier`, so it satisfied the association shapes the transitions were checked
 * against.
 *
 * Every **transition** came out `uml:Association`. PlantUML reports `-->` in a state diagram with no
 * decoration and a normal line — indistinguishable from a plain class-diagram association — so the
 * only thing that could tell them apart was the diagram kind, which the parser knew and did not use.
 *
 * And **`[*]`** was dropped entirely, because its display is empty, then reappeared as a relationship
 * endpoint through the emitter's fallback: an IRI with no type on it. That was the visible part, the
 * six shape violations that started this.
 */
class StateDiagramTest {

    private val vf = SimpleValueFactory.getInstance()
    private val uml = "https://meta.linked.archi/uml/onto#"
    private val base = "https://example.org/g/"

    /** A machine with a nested region, so both `[*]` pairs are exercised. */
    private val source = """
        @startuml
        [*] --> Idle
        Idle --> Running: start
        state Running {
          [*] --> Warming
          Warming --> Hot: heat
          Hot --> [*]
        }
        Running --> [*]: done
        @enduml
    """.trimIndent()

    private fun parse(src: String = source) =
        PlantUmlParser().parseSource(src, modelId = "order-domain", sourceFile = "machine.puml")

    private fun emit(src: String = source): Model {
        val model = parse(src)
        return LinkedArchiEmitter().emit(
            model,
            ConversionOptions(
                inputFile = File("machine.puml"),
                baseIri = base,
                modelId = "order-domain",
            ),
        )
    }

    private fun Model.typesOf(path: String): List<String> =
        filter(vf.createIRI("${base}plantuml/order-domain/$path"), RDF.TYPE, null)
            .objects().filterIsInstance<IRI>().map { it.stringValue() }

    private fun uml(local: String) = "$uml$local"

    // ── It is recognised as a state diagram at all ───────────────────────────

    @Test
    fun `a state diagram is recognised as one`() {
        assertEquals(DiagramType.STATE, parse().diagramType)
    }

    // ── States ───────────────────────────────────────────────────────────────

    @Test
    fun `a simple state is a State and not a Class`() {
        val model = emit()
        for (state in listOf("Idle", "Warming", "Hot")) {
            assertTrue(
                uml("State") in model.typesOf("element/$state"),
                "$state should be uml:State, was ${model.typesOf("element/$state")}",
            )
            assertTrue(
                uml("Class") !in model.typesOf("element/$state"),
                "$state must no longer be uml:Class",
            )
        }
    }

    @Test
    fun `a composite state is a State`() {
        assertTrue(uml("State") in emit().typesOf("element/Running"))
    }

    // ── The two ends of `[*]` ────────────────────────────────────────────────

    @Test
    fun `the initial pseudostate is a Pseudostate with its kind`() {
        val model = emit()
        assertTrue(uml("Pseudostate") in model.typesOf("element/start"))

        val kind = model.filter(
            vf.createIRI("${base}plantuml/order-domain/element/start"),
            vf.createIRI(uml, "pseudostateKind"),
            null,
        ).objects().map { it.stringValue() }
        assertEquals(listOf(uml("InitialPseudostate")), kind)
    }

    @Test
    fun `the final vertex is a FinalState rather than a Pseudostate`() {
        // UML draws the distinction and PlantUML reports it: the initial one is a transient vertex the
        // machine passes through, the final one is a State it rests in. So `[*]` is two different
        // things depending on which end of the transition it is, and neither has to be guessed from
        // the direction — CIRCLE_START and CIRCLE_END say which.
        val model = emit()
        assertTrue(uml("FinalState") in model.typesOf("element/end"))
        assertTrue(uml("Pseudostate") !in model.typesOf("element/end"))
    }

    @Test
    fun `both ends of every region are emitted as typed elements`() {
        // The defect that produced the original shape violations: these were dropped as elements and
        // then minted as untyped endpoints. An endpoint with no rdf:type satisfies neither
        // uml:Classifier nor arch:ModelConcept.
        val model = emit()
        for (vertex in listOf("start", "end", "start_Running", "end_Running")) {
            assertTrue(
                model.typesOf("element/$vertex").isNotEmpty(),
                "element/$vertex must be typed, not merely referenced",
            )
            assertTrue("https://meta.linked.archi/core#ModelConcept" in model.typesOf("element/$vertex"))
        }
    }

    @Test
    fun `a nested region gets its own vertices rather than sharing them`() {
        // PlantUML scopes the quark name to the region (`*start*Running`), so the ids stay distinct.
        // Sharing them would merge the machine's outer start with the region's.
        val ids = parse().elements.map { it.id }
        assertTrue(ids.containsAll(listOf("start", "end", "start_Running", "end_Running")), "$ids")
    }

    @Test
    fun `an unnamed vertex still carries a label`() {
        // uml:Pseudostate and uml:FinalState are both uml:Vertex, so both uml:NamedElement, and
        // umlsh:NamedElementShape requires a skos:prefLabel on every one of those. PlantUML gives
        // `[*]` no name, so a readable one is supplied — a description, not an identifier: the id
        // comes from the region-scoped quark instead.
        val byId = parse().elements.associateBy { it.id }
        assertEquals("initial", byId["start"]?.name)
        assertEquals("final", byId["end"]?.name)
        assertEquals("initial", byId["start_Running"]?.name)
    }

    // ── Transitions ──────────────────────────────────────────────────────────

    /**
     * The relationship path for the arrow whose composed name is [notation].
     *
     * Resolved rather than written out because a relationship id is the composed form *bounded* — a
     * digest is appended, since the composed form has no length limit and a filename does. Hard-coding
     * a digest here would assert nothing a reader could check; the bounding itself is specified in
     * `RelationshipIdentityTest`.
     */
    private fun relPath(notation: String): String =
        "relationship/" + parse().relationships.first { it.notation == notation }.id

    @Test
    fun `a transition is a Transition and not an Association`() {
        val model = emit()
        val transition = relPath("Idle__Running__start")
        assertTrue(uml("Transition") in model.typesOf(transition), "${model.typesOf(transition)}")
        assertTrue(uml("Association") !in model.typesOf(transition))
    }

    @Test
    fun `no relationship in a state diagram is an Association`() {
        val model = emit()
        val associations = model.filter(null, RDF.TYPE, vf.createIRI(uml, "Association")).subjects()
        assertEquals(emptySet(), associations.toSet())
    }

    @Test
    fun `a transition is still a qualified relationship with both ends`() {
        // uml:Transition is declared rdfs:subClassOf arch:QualifiedRelationship upstream, so the
        // alignment survives the retyping — which is what keeps core-shapes applicable.
        val model = emit()
        val transition = relPath("start__Idle__transition")
        assertTrue("https://meta.linked.archi/core#QualifiedRelationship" in model.typesOf(transition))
        assertEquals(
            listOf("${base}plantuml/order-domain/element/start"),
            model.filter(
                vf.createIRI("${base}plantuml/order-domain/$transition"),
                vf.createIRI("https://meta.linked.archi/core#", "source"),
                null,
            ).objects().map { it.stringValue() },
        )
    }

    @Test
    fun `an unlabelled transition is keyed on its kind`() {
        assertEquals(
            listOf(
                "start__Idle__transition",
                "Idle__Running__start",
                "start_Running__Warming__transition",
                "Warming__Hot__heat",
                "Hot__end_Running__transition",
                "Running__end__done",
            ),
            parse().relationships.map { it.notation },
        )
    }

    // ── A class diagram must be untouched by all of this ─────────────────────

    @Test
    fun `a class diagram still produces classes and associations`() {
        val classes = PlantUmlParser().parseSource(
            "@startuml\nclass Alpha\nclass Beta\nAlpha --> Beta: owns\n@enduml\n",
            modelId = "shop",
            sourceFile = "classes.puml",
        )
        assertEquals(DiagramType.CLASS, classes.diagramType)
        assertEquals(listOf(RelType.ASSOCIATION), classes.relationships.map { it.relType })
        assertEquals(listOf("class", "class"), classes.elements.map { it.keyword })
    }
}
