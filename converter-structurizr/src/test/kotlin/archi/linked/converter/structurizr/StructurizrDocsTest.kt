package archi.linked.converter.structurizr

import archi.linked.converter.core.ConversionProvenance
import archi.linked.converter.core.ConversionVerifier
import org.eclipse.rdf4j.model.IRI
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
 * `url`, `perspectives`, `!docs` and `!adrs` reach the graph, in terms already published.
 *
 * All four were parsed by nothing and emitted by nothing, which cost more than the count suggests. A
 * workspace's `!docs` is the prose that explains why the boxes are arranged as they are, and its
 * `!adrs` are the decisions that put them there — so a converted workspace kept the diagram and lost
 * the argument. `url` is the link back to whatever the team actually reads, and a perspective is the
 * one place a security or performance judgement about an element is written down.
 *
 * None of it needed a new term. `schema:url` is what the LeanIX converter already uses; a perspective
 * is structurally a `schema:PropertyValue`; a documentation section is a `schema:CreativeWork` the
 * element is `schema:subjectOf`; and an ADR is an `ad:Decision` from the published `arch-decision`
 * ontology, whose five `ad:DecisionState` individuals are exactly the five statuses Structurizr writes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StructurizrDocsTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val ad = StructurizrVocabulary.NS_ARCH_DECISION
    private val schema = "https://schema.org/"
    private val dct = "http://purl.org/dc/terms/"
    private val skos = "http://www.w3.org/2004/02/skos/core#"
    private val base = "https://test.linked.archi/"
    private val modelId = "sundeals"

    private lateinit var model: Model

    /**
     * The same conversion with run provenance opted in.
     *
     * Separate because the ADR derivation only exists when the source entity does, and that entity is
     * minted by `ConversionProvenance` under `runProvenance`. Both outcomes are asserted.
     */
    private lateinit var withProvenance: Model
    private lateinit var parsed: StructurizrModel
    private val reports = mutableListOf<String>()

    @BeforeAll
    fun convert() {
        val fixture = File(javaClass.classLoader.getResource("workspace-docs.json")!!.toURI())
        parsed = StructurizrParser { reports.add(it) }.parse(fixture, modelId)
        model = LinkedArchiEmitter { reports.add(it) }.emit(
            parsed,
            ConversionOptions(inputFile = fixture, baseIri = base, modelId = modelId),
        )
        withProvenance = LinkedArchiEmitter().emit(
            parsed,
            ConversionOptions(
                inputFile = fixture, baseIri = base, modelId = modelId,
                runProvenance = ConversionProvenance.Run(
                    image = ConversionProvenance.ConverterImage("structurizr2linkedarchi"),
                ),
            ),
        )
    }

    private fun element(id: String) = vf.createIRI("${base}c4/$modelId/element/$id")
    private fun relationship(id: String) = vf.createIRI("${base}c4/$modelId/relationship/$id")
    private fun decision(id: String) = vf.createIRI("${base}c4/$modelId/decision/$id")
    /** A section with no file of its own, named by its position under its owner. */
    private fun doc(owner: String, n: Int) =
        vf.createIRI("${base}c4/$modelId/documentation/$owner/$n")
    /** A section named by its file (DD-41), so a section added before it does not rename it. */
    private fun doc(owner: String, file: String) =
        vf.createIRI("${base}c4/$modelId/documentation/$owner/$file")

    private fun s(local: String) = vf.createIRI(schema, local)
    private fun a(local: String) = vf.createIRI(ad, local)

    // ── url ───────────────────────────────────────────────────────────────────────

    /** `schema:url`, typed `xsd:anyURI` — the predicate and datatype LeanIX already uses. */
    @Test
    fun `url is emitted as schema url on elements and relationships`() {
        assertTrue(
            model.contains(
                element("2"), s("url"),
                vf.createLiteral("https://wiki.example.org/systems/sun-deals", XSD.ANYURI),
            ),
            "was ${model.filter(element("2"), s("url"), null).objects()}",
        )
        assertTrue(
            model.contains(
                element("1"), s("url"),
                vf.createLiteral("https://wiki.example.org/personas/traveller", XSD.ANYURI),
            ),
            "a person carries one too — `url` is declared on Structurizr's ModelItem",
        )
        assertTrue(
            model.contains(
                relationship("40"), s("url"),
                vf.createLiteral("https://wiki.example.org/integrations/offer-read", XSD.ANYURI),
            ),
            "and so does a relationship",
        )
    }

    /** An element with no `url` gets none — no empty literal, no placeholder. */
    @Test
    fun `an element without a url has no triple`() {
        assertTrue(model.filter(element("4"), s("url"), null).isEmpty())
    }

    // ── perspectives ──────────────────────────────────────────────────────────────

    /**
     * A perspective keeps all three of its parts.
     *
     * Name, value and description are each the author's own words, and dropping any one of them would
     * make the annotation unreadable: "High" says nothing without "Security", and neither says why.
     */
    @Test
    fun `a perspective keeps its name, value and description`() {
        val nodes = model.filter(element("2"), s("additionalProperty"), null).objects()
        val security = nodes.single { n ->
            model.contains(n as org.eclipse.rdf4j.model.Resource, s("name"), vf.createLiteral("Security"))
        } as org.eclipse.rdf4j.model.Resource

        assertTrue(model.contains(security, RDF.TYPE, s("PropertyValue")))
        assertTrue(model.contains(security, s("value"), vf.createLiteral("High")))
        assertTrue(
            model.contains(
                security, s("description"),
                vf.createLiteral("Handles cardholder data end to end."),
            ),
        )
    }

    /**
     * Perspectives are distinguishable from workspace property pairs, which share the predicate.
     *
     * `schema:additionalProperty` is right for both — schema.org defines it as an additional
     * characteristic of the entity — but a consumer asking "what perspectives does this carry" needs
     * to select them, and the only honest discriminator is one the converter states itself.
     */
    @Test
    fun `a perspective is marked with a propertyID`() {
        val perspectives = model.filter(null, s("propertyID"), null)
            .filter { it.`object`.stringValue() == StructurizrVocabulary.PERSPECTIVE_PROPERTY_ID }
            .map { it.subject }

        assertEquals(3, perspectives.size, "two on the system, one on the relationship")
        assertTrue(
            perspectives.all { model.contains(it, RDF.TYPE, s("PropertyValue")) },
        )
    }

    /** A perspective with no value still arrives — the value is optional in the DSL. */
    @Test
    fun `a perspective without a value keeps its description`() {
        val nodes = model.filter(element("2"), s("additionalProperty"), null).objects()
        val availability = nodes.single { n ->
            model.contains(
                n as org.eclipse.rdf4j.model.Resource, s("name"), vf.createLiteral("Availability"),
            )
        } as org.eclipse.rdf4j.model.Resource

        assertTrue(model.filter(availability, s("value"), null).isEmpty())
        assertTrue(
            model.contains(
                availability, s("description"),
                vf.createLiteral("Revenue stops when this is down."),
            ),
        )
    }

    /** A relationship can be annotated too, not just an element. */
    @Test
    fun `a relationship carries its perspectives`() {
        val nodes = model.filter(relationship("40"), s("additionalProperty"), null).objects()
        assertEquals(1, nodes.size)
        val node = nodes.single() as org.eclipse.rdf4j.model.Resource
        assertTrue(model.contains(node, s("name"), vf.createLiteral("Performance")))
        assertTrue(model.contains(node, s("value"), vf.createLiteral("Critical")))
    }

    // ── documentation, from `!docs` ────────────────────────────────────────────────

    /**
     * A workspace's own documentation hangs off the model, not off an arbitrary element.
     *
     * `schema:subjectOf` is schema.org's "a CreativeWork about this Thing", which is what the
     * relationship between a model and its overview is.
     */
    @Test
    fun `workspace documentation is attached to the model`() {
        val modelIri = vf.createIRI("${base}c4/$modelId/model")
        val docs = model.filter(modelIri, s("subjectOf"), null).objects()
        assertEquals(2, docs.size, "was $docs")

        val first = doc(LinkedArchiEmitter.WORKSPACE_DOC_OWNER, "01-overview.md")
        assertTrue(model.contains(modelIri, s("subjectOf"), first))
        assertTrue(model.contains(first, RDF.TYPE, s("CreativeWork")))
        assertTrue(
            model.contains(
                first, s("text"), vf.createLiteral("# Sun Deals\n\nThe landscape overview."),
            ),
        )
    }

    /** The media type is a real one, not Structurizr's enum name. */
    @Test
    fun `a section records its media type`() {
        assertTrue(
            model.contains(
                doc(LinkedArchiEmitter.WORKSPACE_DOC_OWNER, "01-overview.md"),
                s("encodingFormat"), vf.createLiteral("text/markdown"),
            ),
        )
        assertTrue(
            model.contains(
                doc(LinkedArchiEmitter.WORKSPACE_DOC_OWNER, "02-constraints.adoc"),
                s("encodingFormat"), vf.createLiteral("text/asciidoc"),
            ),
            "AsciiDoc too, was ${model.filter(doc(LinkedArchiEmitter.WORKSPACE_DOC_OWNER, "02-constraints.adoc"), s("encodingFormat"), null).objects()}",
        )
    }

    /** Order survives, because prose is a sequence and a set of triples is not. */
    @Test
    fun `sections keep the order the author gave them`() {
        assertTrue(
            model.contains(
                doc(LinkedArchiEmitter.WORKSPACE_DOC_OWNER, "01-overview.md"),
                s("position"), vf.createLiteral("1", XSD.INTEGER),
            ),
        )
        assertTrue(
            model.contains(
                doc(LinkedArchiEmitter.WORKSPACE_DOC_OWNER, "02-constraints.adoc"),
                s("position"), vf.createLiteral("2", XSD.INTEGER),
            ),
        )
        assertTrue(
            model.contains(
                doc(LinkedArchiEmitter.WORKSPACE_DOC_OWNER, "02-constraints.adoc"),
                s("name"), vf.createLiteral("02-constraints.adoc"),
            ),
            "and the filename it came from",
        )
    }

    /** An element's own `!docs` attaches to that element. */
    @Test
    fun `element documentation is attached to the element`() {
        val docs = model.filter(element("2"), s("subjectOf"), null).objects()
        assertEquals(1, docs.size, "was $docs")
        assertEquals(doc("2", 1), docs.single())
        assertTrue(
            model.contains(
                doc("2", 1), s("text"),
                vf.createLiteral("## Sun Deals\n\nHow the platform hangs together."),
            ),
        )
    }

    /** Embedded images are left out, and the run says so. */
    @Test
    fun `base64 images are skipped and reported`() {
        assertTrue(
            model.filter(null, RDF.TYPE, s("ImageObject")).isEmpty(),
            "no image resources",
        )
        assertTrue(
            reports.any { it.contains("image(s) were not emitted") && it.contains("base64") },
            "the report should say what was left out and why, was $reports",
        )
    }

    // ── decisions, from `!adrs` ───────────────────────────────────────────────────

    /** An ADR is an `ad:Decision`, and an `arch:Element` because the ontology says so. */
    @Test
    fun `a decision is emitted as ad Decision`() {
        assertTrue(model.contains(decision("1"), RDF.TYPE, a("Decision")))
        assertTrue(
            model.contains(decision("1"), RDF.TYPE, vf.createIRI(arch, "Element")),
            "ad:Decision is rdfs:subClassOf arch:Element, stated rather than left to a reasoner",
        )
        assertTrue(model.contains(decision("1"), RDF.TYPE, vf.createIRI(arch, "ModelConcept")))
    }

    /** Decisions get their own IRI segment, so an ADR id cannot collide with an element id. */
    @Test
    fun `a decision has its own path segment`() {
        assertEquals("${base}c4/$modelId/decision/1", decision("1").stringValue())
        assertTrue(
            model.filter(element("1"), RDF.TYPE, a("Decision")).isEmpty(),
            "element 1 is a person, and ADR 1 is a decision — different subjects",
        )
    }

    /** Title, date and identifier survive on the decision itself: the id an ADR has in the workspace, said once (ADR 0012). */
    @Test
    fun `a decision keeps its title, date and identifier`() {
        assertTrue(
            model.contains(
                decision("1"), vf.createIRI(skos, "prefLabel"),
                vf.createLiteral("Use a micro-frontend for the offer UI", "en"),
            ),
        )
        assertTrue(
            model.contains(
                decision("1"), vf.createIRI(dct, "date"),
                vf.createLiteral("2026-03-04T00:00Z", XSD.DATETIME),
            ),
            "was ${model.filter(decision("1"), vf.createIRI(dct, "date"), null).objects()}",
        )
        assertTrue(model.contains(decision("1"), vf.createIRI(dct, "identifier"), vf.createLiteral("1")))
        assertTrue(
            model.filter(decision("1"), vf.createIRI(skos, "notation"), null).isEmpty(),
            "the id is an identifier, and not a notation beside it",
        )
    }

    /**
     * The ADR body becomes the rationale document the published shapes ask for.
     *
     * `adsh:AcceptedDecisionRationaleShape` requires an accepted decision to record why the choice was
     * made. A prose ADR *is* that record, and `ad:justificationDocument` ranges over
     * `schema:CreativeWork` — which is already how this converter represents authored prose, and the
     * only one of the two rationale properties with somewhere to put the media type.
     */
    @Test
    fun `the ADR body is emitted as its rationale document`() {
        val rationale = vf.createIRI("${base}c4/$modelId/decision/1/rationale")
        assertTrue(
            model.contains(decision("1"), a("justificationDocument"), rationale),
            "was ${model.filter(decision("1"), a("justificationDocument"), null).objects()}",
        )
        assertTrue(model.contains(rationale, RDF.TYPE, s("CreativeWork")))
        assertTrue(
            model.contains(
                rationale, s("text"),
                vf.createLiteral("## Context\n\nThe offer UI is owned by two teams."),
            ),
        )
        assertTrue(model.contains(rationale, s("encodingFormat"), vf.createLiteral("text/markdown")))
        assertTrue(
            model.filter(decision("1"), s("text"), null).isEmpty(),
            "the prose lives on the document, not duplicated onto the decision",
        )
    }

    /** Every accepted decision has a rationale, which is what the shape checks. */
    @Test
    fun `every accepted decision records a rationale`() {
        val accepted = model.filter(null, a("decisionState"), a("Accepted")).subjects()
        assertTrue(accepted.isNotEmpty())
        for (d in accepted) {
            assertTrue(
                model.filter(d, a("justificationDocument"), null).isNotEmpty() ||
                    model.filter(d, a("justification"), null).isNotEmpty(),
                "$d is Accepted with no recorded rationale",
            )
        }
    }

    /** The five Structurizr statuses are the five published states, one to one. */
    @Test
    fun `a recognised status becomes a published decision state`() {
        assertTrue(model.contains(decision("1"), a("decisionState"), a("Superseded")))
        assertTrue(model.contains(decision("3"), a("decisionState"), a("Accepted")))
        assertTrue(model.contains(decision("20"), a("decisionState"), a("Accepted")))
    }

    /**
     * An unrecognised status is reported and left off rather than minted.
     *
     * `adsh:` constrains `ad:decisionState` with `sh:in` over the five published individuals, so an
     * invented `ad:UnderReview` would turn correct input into a validation failure. The token stays on
     * `dct:type` so nothing is lost.
     */
    @Test
    fun `an unrecognised status is kept on dct type and reported`() {
        assertTrue(
            model.filter(decision("9"), a("decisionState"), null).isEmpty(),
            "was ${model.filter(decision("9"), a("decisionState"), null).objects()}",
        )
        assertTrue(
            model.contains(decision("9"), vf.createIRI(dct, "type"), vf.createLiteral("Under Review")),
        )
        assertTrue(
            reports.any { it.contains("'Under Review'") && it.contains("ad:decisionState") },
            "was $reports",
        )
    }

    /** A recognised status keeps the author's spelling too. */
    @Test
    fun `a recognised status also keeps its token`() {
        assertTrue(
            model.contains(decision("3"), vf.createIRI(dct, "type"), vf.createLiteral("Accepted")),
        )
    }

    /** An element-level ADR says which element it is about; a workspace-level one does not. */
    @Test
    fun `an element level decision relates to its element`() {
        assertTrue(
            model.contains(decision("20"), a("relatedConcept"), element("2")),
            "was ${model.filter(decision("20"), a("relatedConcept"), null).objects()}",
        )
        assertTrue(
            model.filter(decision("1"), a("relatedConcept"), null).isEmpty(),
            "a workspace-level ADR has no element to name",
        )
    }

    /**
     * The supersede links are the specific published properties, not just the generic one.
     *
     * `ad:supersededBy`'s own scope note asks for the replacement to be its own assertion rather than
     * left inside the status line, which is what makes reading Structurizr's link description worth
     * doing. Both specific properties are `rdfs:subPropertyOf ad:relatedDecision`, so the general fact
     * still holds.
     */
    @Test
    fun `decision links resolve to the specific supersede properties`() {
        assertTrue(
            model.contains(decision("1"), a("supersededBy"), decision("3")),
            "was ${model.filter(decision("1"), null, null).map { it.predicate.localName }}",
        )
        assertTrue(model.contains(decision("3"), a("replaces"), decision("1")))
        assertTrue(
            model.contains(decision("3"), a("relatedDecision"), decision("9")),
            "an unrecognised phrasing falls to the general property rather than being dropped",
        )
    }

    /** Decisions are listed in the Elements folder, keeping that invariant true. */
    @Test
    fun `decisions are folder members`() {
        val folder = vf.createIRI("${base}c4/$modelId/folder/Elements")
        val listed = model.filter(folder, vf.createIRI("https://schema.org/itemListElement"), null)
            .objects()
            .flatMap { model.filter(it as org.eclipse.rdf4j.model.Resource, vf.createIRI("https://schema.org/item"), null).objects() }
        assertTrue(listed.contains(decision("1")), "was $listed")
    }

    /**
     * Each lifted ADR says which source it came out of, in the provenance graph.
     *
     * A decision record is an artifact in its own right, so where it came from is a fact about it and
     * not only about the model. It goes in the **provenance** graph deliberately:
     * `arch-decision-shapes` 0.2.0 keeps the lift marker out of
     * `adsh:AcceptedDecisionSelectionShape`'s condition precisely because a validator run over the
     * semantic graph cannot see it, so conformance never depends on how a consumer assembled the graph.
     * Emitting it into the semantic graph would undo that.
     */
    /**
     * The `prov:Entity` describing the source file.
     *
     * Both `schema:name` and `a prov:Entity` are needed to pin it: the repository and the commit author
     * also carry `schema:name`, and the upstream blob is also a `prov:Entity`, so neither condition alone
     * selects one subject. `dct:source` is no longer a candidate — it is on the model, naming the file
     * that was converted, and not on the source entity at all.
     */
    private fun sourceEntity(): IRI = withProvenance
        .filter(null, vf.createIRI("https://schema.org/name"), vf.createLiteral("workspace-docs.json"))
        .subjects().filterIsInstance<IRI>()
        .single { withProvenance.contains(it, RDF.TYPE, vf.createIRI("http://www.w3.org/ns/prov#Entity")) }

    @Test
    fun `each decision is derived from the source file, in the provenance graph`() {
        val provGraph = vf.createIRI("${base}c4/$modelId/graph/provenance")
        // Found by the fact only a source file carries, rather than spelled out: a source node lives in
        // the base-scoped provenance namespace and is keyed on repository, commit and path, so restating
        // the shape here would duplicate the minting rule in a test that is not about it.
        val source = sourceEntity()
        val derivedFrom = vf.createIRI("http://www.w3.org/ns/prov#wasDerivedFrom")

        for (id in listOf("1", "3", "9", "20")) {
            assertTrue(
                withProvenance.contains(decision(id), derivedFrom, source, provGraph),
                "decision $id: was ${withProvenance.filter(decision(id), derivedFrom, null).objects()}",
            )
        }
        assertTrue(
            withProvenance.filter(
                null, derivedFrom, null, vf.createIRI("${base}c4/$modelId/graph/semantic"),
            ).isEmpty(),
            "nothing in the semantic graph, or the shape's reasoning breaks",
        )
    }

    /** The derivation names the entity the provenance graph already describes, not a parallel one. */
    @Test
    fun `the derivation target is the source entity provenance already describes`() {
        val source = sourceEntity()

        assertTrue(
            withProvenance.contains(source, RDF.TYPE, vf.createIRI("http://www.w3.org/ns/prov#Entity")),
            "was ${withProvenance.filter(source, RDF.TYPE, null).objects()}",
        )
        assertTrue(
            withProvenance.contains(
                source, vf.createIRI("https://schema.org/name"), vf.createLiteral("workspace-docs.json"),
            ),
        )
        // And the model, not the source entity, is what `dct:source` describes.
        assertTrue(withProvenance.filter(source, vf.createIRI(dct, "source"), null).isEmpty())
    }

    /**
     * With no run provenance, no derivation — rather than a link to a node nothing describes.
     *
     * The source `prov:Entity` is minted by `ConversionProvenance`, which only runs when the caller
     * opted into provenance. Emitting the derivation regardless would leave `prov:wasDerivedFrom`
     * pointing at an untyped, unnamed IRI.
     */
    @Test
    fun `no derivation is emitted when the run describes no provenance`() {
        val derivedFrom = vf.createIRI("http://www.w3.org/ns/prov#wasDerivedFrom")
        assertTrue(
            model.filter(decision("1"), derivedFrom, null).isEmpty(),
            "was ${model.filter(decision("1"), derivedFrom, null).objects()}",
        )
    }

    /** The `ad` prefix is registered, so the output reads as decision vocabulary rather than raw IRIs. */
    @Test
    fun `the arch-decision prefix is registered`() {
        assertTrue(
            model.namespaces.any { it.prefix == "ad" && it.name == ad },
            "was ${model.namespaces.map { it.prefix }}",
        )
    }

    // ── invariants ────────────────────────────────────────────────────────────────

    @Test
    fun `relationship endpoints all resolve`() {
        val issues = ConversionVerifier.checkRelationshipsHaveEndpoints(model, arch)
        assertTrue(issues.isEmpty(), "Missing endpoints: ${issues.joinToString("; ")}")
    }

    @Test
    fun `no generated IRIs`() {
        val issues = ConversionVerifier.checkNoGeneratedIris(model)
        assertTrue(issues.isEmpty(), "Found _gen_ IRIs: $issues")
    }
}
