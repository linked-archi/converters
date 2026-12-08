package archi.linked.converter.core

import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The self-check a converter runs on its own output before writing.
 *
 * It answers a narrow question — is what I just built structurally complete — and it exists because
 * SHACL answers a wider one too late. The shapes cover the same endpoint rule and more, but they run
 * against a merged graph with the ontology loaded, by which point "which file caused this" is a
 * search. These run in the process that made the triples.
 *
 * The boundary is the interesting part: [ConversionVerifier.checkOwnContract] must fire only on
 * things no legitimate input can cause, or it becomes noise that gets switched off.
 */
class ConversionVerifierContractTest {

    private val vf = SimpleValueFactory.getInstance()
    private val core = ConversionOptions.NS_CORE_DEFAULT
    private val vis = ConversionOptions.NS_CORE_VIS_DEFAULT

    private fun iri(s: String) = vf.createIRI(s)
    private fun arch(local: String) = vf.createIRI(core, local)
    private fun archvis(local: String) = vf.createIRI(vis, local)

    private val rel = iri("https://example.org/g/plantuml/m/relationship/A__B__call")
    private val a = iri("https://example.org/g/plantuml/m/element/A")
    private val b = iri("https://example.org/g/plantuml/m/element/B")

    private fun modelWith(build: LinkedHashModel.() -> Unit) = LinkedHashModel().apply(build)

    // ── What it must catch ───────────────────────────────────────────────────

    @Test
    fun `a relationship missing an endpoint is reported`() {
        val model = modelWith {
            add(rel, RDF.TYPE, arch("QualifiedRelationship"))
            add(rel, arch("target"), b)
        }
        val issues = ConversionVerifier.checkOwnContract(model, core, vis)
        assertEquals(1, issues.size, "$issues")
        assertTrue(issues.single().contains("missing arch:source"), issues.single())
    }

    @Test
    fun `a view node with no view is reported`() {
        val node = iri("https://example.org/g/plantuml/m/view/v1/node/A")
        val model = modelWith { add(node, RDF.TYPE, archvis("ArchNode")) }
        assertTrue(
            ConversionVerifier.checkOwnContract(model, core, vis)
                .any { it.contains("missing archvis:view") },
        )
    }

    @Test
    fun `a view link missing an end is reported`() {
        val link = iri("https://example.org/g/plantuml/m/view/v1/link/A__B__call")
        val model = modelWith {
            add(link, RDF.TYPE, archvis("Link"))
            add(link, archvis("source"), a)
        }
        assertTrue(
            ConversionVerifier.checkOwnContract(model, core, vis)
                .any { it.contains("missing archvis:target") },
        )
    }

    @Test
    fun `a blank node is reported, wherever it is`() {
        // Every node a converter writes has an IRI (PartIri); one without is a converter defect.
        val style = vf.createBNode()
        val node = iri("https://example.org/g/plantuml/m/view/v1/node/A")
        val model = modelWith {
            add(node, RDF.TYPE, archvis("ArchNode"))
            add(node, archvis("view"), iri("https://example.org/g/plantuml/m/view/v1"))
            add(node, archvis("style"), style)
            add(style, RDF.TYPE, archvis("Style"))
        }
        val issues = ConversionVerifier.checkOwnContract(model, core, vis)
        assertEquals(2, issues.size, "the statement naming it and the one about it: $issues")
        assertTrue(issues.all { it.contains("blank node") }, "$issues")

        val inTripleTerm = modelWith {
            add(rel, RDF.REIFIES, vf.createTripleTerm(vf.createBNode(), arch("serves"), b))
        }
        assertEquals(1, ConversionVerifier.checkNoBlankNodes(inTripleTerm).size, "a triple term is looked inside")
    }

    @Test
    fun `a complete graph is silent`() {
        val model = modelWith {
            add(rel, RDF.TYPE, arch("QualifiedRelationship"))
            add(rel, arch("source"), a)
            add(rel, arch("target"), b)
        }
        assertEquals(emptyList(), ConversionVerifier.checkOwnContract(model, core, vis))
    }

    // ── What it must NOT catch ───────────────────────────────────────────────

    @Test
    fun `a generated IRI is not part of the contract`() {
        // BPMN mints these legitimately for elements a file left unidentified, so warning on every
        // run would train people to ignore the warning. Still available as its own check.
        val gen = iri("https://example.org/g/bpmn/m/element/_gen_abc123")
        val model = modelWith {
            add(gen, RDF.TYPE, arch("Element"))
            add(rel, RDF.TYPE, arch("QualifiedRelationship"))
            add(rel, arch("source"), a)
            add(rel, arch("target"), b)
        }
        assertEquals(emptyList(), ConversionVerifier.checkOwnContract(model, core, vis))
        assertTrue(ConversionVerifier.checkNoGeneratedIris(model).isNotEmpty(), "still checkable")
    }

    @Test
    fun `an empty diagram is not part of the contract`() {
        // An author can legitimately publish a diagram with nothing on it. That is their business.
        val diagram = iri("https://example.org/g/plantuml/m/view/empty")
        val model = modelWith { add(diagram, RDF.TYPE, arch("Diagram")) }
        assertEquals(emptyList(), ConversionVerifier.checkOwnContract(model, core, vis))
        assertTrue(ConversionVerifier.checkAllDiagramsHaveNodes(model, core, vis).isNotEmpty())
    }

    // ── Reporting ────────────────────────────────────────────────────────────

    @Test
    fun `the report names the source and does not fail the run`() {
        val model = modelWith {
            add(rel, RDF.TYPE, arch("QualifiedRelationship"))
            add(rel, arch("target"), b)
        }
        val warnings = mutableListOf<String>()
        val issues = ConversionVerifier.reportOwnContract(model, "orders.bpmn", core, vis) {
            warnings += it
        }

        assertEquals(1, issues.size)
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("orders.bpmn"), warnings.single())
        // Worded so a reader knows it is ours to fix, not theirs.
        assertTrue(warnings.single().contains("converter defect"), warnings.single())
    }

    @Test
    fun `a clean model produces no warning at all`() {
        val model = modelWith {
            add(rel, RDF.TYPE, arch("QualifiedRelationship"))
            add(rel, arch("source"), a)
            add(rel, arch("target"), b)
        }
        val warnings = mutableListOf<String>()
        ConversionVerifier.reportOwnContract(model, "orders.bpmn", core, vis) { warnings += it }
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `a flood of issues is truncated so the warning stays readable`() {
        val model = modelWith {
            repeat(25) { n ->
                val r = iri("https://example.org/g/plantuml/m/relationship/r$n")
                add(r, RDF.TYPE, arch("QualifiedRelationship"))
            }
        }
        val warnings = mutableListOf<String>()
        val issues = ConversionVerifier.reportOwnContract(model, "big.puml", core, vis) { warnings += it }

        assertEquals(50, issues.size, "25 relationships, each missing both ends")
        assertTrue(warnings.single().contains("and 40 more"), warnings.single())
    }
}
