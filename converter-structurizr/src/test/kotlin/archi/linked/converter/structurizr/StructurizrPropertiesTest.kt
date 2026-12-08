package archi.linked.converter.structurizr

import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.OWL
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A workspace `properties` map reaches the graph — it used to be discarded whole.
 *
 * The key `properties` did not appear anywhere in this module: not in the parser, not in the emitter,
 * not as a warning. So an author's owning architect, LeanIX fact sheet URL and service-catalogue link
 * were read out of the file by Gson and thrown away, and a run reported nothing to say so. These are
 * exactly the facts a cross-model graph exists to join on.
 *
 * The dispatch under test is the ArchiMate converter's, so an organisation converting both notations
 * gets one set of conventions. See the table in [StructurizrVocabulary].
 */
class StructurizrPropertiesTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://test.linked.archi/"
    private val modelId = "sundeals"
    private val vocabNs = "https://vocab.example.org/arch#"
    private val globalNs = "https://graph.example.org/id/"

    private val fixture =
        File(javaClass.classLoader.getResource("workspace-properties.json")!!.toURI())

    /** The software system, which carries one of every kind of key the dispatch handles. */
    private val system = vf.createIRI("${base}c4/$modelId/element/2")

    private fun convert(
        nsVocab: String? = vocabNs,
        nsGlobalId: String? = globalNs,
        typeMapping: TypeMapping = TypeMapping.EMPTY,
        iriFromDslIdentifier: Boolean = false,
        reports: MutableList<String> = mutableListOf(),
    ): Model {
        val parsed = StructurizrParser { reports.add(it) }.parse(fixture, modelId)
        return LinkedArchiEmitter { reports.add(it) }.emit(
            parsed,
            ConversionOptions(
                inputFile = fixture, baseIri = base, modelId = modelId,
                nsVocab = nsVocab, nsGlobalId = nsGlobalId,
                typeMapping = typeMapping,
                iriFromDslIdentifier = iriFromDslIdentifier,
            ),
        )
    }

    private fun Model.objectsOf(subject: Value, predicate: String): List<String> =
        filter(subject as org.eclipse.rdf4j.model.Resource, vf.createIRI(predicate), null)
            .map { it.`object`.stringValue() }
            .sorted()

    /** Every key an organisation invents becomes a predicate under the namespace it owns. */
    @Test
    fun `plain property keys are minted into the vocabulary namespace`() {
        val model = convert()

        assertEquals(listOf("Lead Architect"), model.objectsOf(system, "${vocabNs}architect"))
        assertEquals(listOf("Tech Lead"), model.objectsOf(system, "${vocabNs}techLead"))
        assertEquals(listOf("Security Manager"), model.objectsOf(system, "${vocabNs}ism"))
        assertEquals(listOf("Security Officer"), model.objectsOf(system, "${vocabNs}iso"))
        assertEquals(
            listOf("Product Owner, Delivery Lead"),
            model.objectsOf(system, "${vocabNs}product"),
            "a value with a comma is one value — only tags are comma-separated",
        )
        assertEquals(
            listOf("https://acme.leanix.net/Acme/factsheet/Application/00000000-0000-4000-8000-000000000000"),
            model.objectsOf(system, "${vocabNs}leanIXUrl"),
        )
        assertEquals(
            listOf("https://runway.example.org/catalog/default/domain/offers"),
            model.objectsOf(system, "${vocabNs}runwayUrl"),
        )
        assertEquals(
            listOf("https://source.example.org/platform/offers"),
            model.objectsOf(system, "${vocabNs}sourceRepoUrl"),
        )
    }

    /**
     * `:costCentre` and `costCentre` mean the same thing here.
     *
     * ArchiMate requires the leading colon because an Archi property key is free text an author types
     * into a dialogue, so a bare key cannot be assumed to be identifier-shaped. A Structurizr key comes
     * from DSL source or an export script, so both spellings are accepted and neither is a tax.
     */
    @Test
    fun `a colon-prefixed key is minted without the colon`() {
        val model = convert()
        assertEquals(listOf("CC-4711"), model.objectsOf(system, "${vocabNs}costCentre"))
        assertTrue(
            model.objectsOf(system, "$vocabNs:costCentre").isEmpty(),
            "the colon is a marker, not part of the local name",
        )
    }

    /** `structurizr.dsl.identifier` is the author's own name for the element, so it is published. */
    @Test
    fun `the DSL identifier is published as dct identifier`() {
        val model = convert()
        assertEquals(
            listOf("sundeals"),
            model.objectsOf(system, "http://purl.org/dc/terms/identifier"),
        )
    }

    /**
     * The DSL identifier is not a second `skos:notation`.
     *
     * Two values under one predicate on one subject with nothing to tell them apart is the collision
     * this project already had to unpick from `dct:created` and `dct:creator`. The notation keeps the
     * workspace's numeric id, which is what a Structurizr view refers to.
     */
    @Test
    fun `the DSL identifier does not collide with skos notation`() {
        val model = convert()
        assertEquals(
            listOf("2"),
            model.objectsOf(system, "http://www.w3.org/2004/02/skos/core#notation"),
        )
    }

    /** `@id` is what makes this system and its LeanIX fact sheet one subject. */
    @Test
    fun `an at-id property becomes owl sameAs against the global namespace`() {
        val model = convert()
        assertTrue(
            model.contains(system, OWL.SAMEAS, vf.createIRI("${globalNs}APP-0001")),
            "expected owl:sameAs <${globalNs}APP-0001>, had ${model.filter(system, OWL.SAMEAS, null)}",
        )
    }

    /**
     * With no base to resolve against, no `owl:sameAs` is invented — and the run says so.
     *
     * An IRI minted from a bare id and no namespace resolves nowhere, which is worse than an absent
     * triple: a consumer cannot tell it from a link that was meant. The value survives as a pair.
     */
    @Test
    fun `an at-id property without a base is reported rather than guessed`() {
        val reports = mutableListOf<String>()
        val model = convert(nsGlobalId = null, reports = reports)

        assertTrue(model.filter(system, OWL.SAMEAS, null).isEmpty(), "nothing to resolve against")
        assertTrue(
            reports.any { it.contains("--ns-global-id") },
            "the report should name the option that fixes it, was $reports",
        )
        assertTrue(
            model.additionalPropertyValues(system).containsKey("@id"),
            "the value should survive as a pair, was ${model.additionalPropertyValues(system)}",
        )
    }

    /** A prefixed key whose prefix the type mapping declares becomes that predicate directly. */
    @Test
    fun `a CURIE key resolves through the type mapping namespaces`() {
        val model = convert(
            typeMapping = TypeMapping(namespaces = mapOf("schema" to "https://schema.org/")),
        )
        assertEquals(
            listOf("Platform of the year"),
            model.objectsOf(system, "https://schema.org/award"),
        )
    }

    /**
     * An undeclared prefix is not guessed at.
     *
     * `unmapped:thing` could be any namespace, and minting it under the vocabulary namespace would
     * publish `vocab:thing` — a predicate the author did not write, silently dropping the half of the
     * key that said where the term lives.
     */
    @Test
    fun `an undeclared prefix falls back to a pair rather than being guessed`() {
        val reports = mutableListOf<String>()
        val model = convert(reports = reports)

        assertEquals(
            "dropped prefix",
            model.additionalPropertyValues(system)["unmapped:thing"],
            "was ${model.additionalPropertyValues(system)}",
        )
        assertTrue(
            model.objectsOf(system, "${vocabNs}thing").isEmpty(),
            "minting vocab:thing would drop the half of the key that said where the term lives",
        )
    }

    /**
     * Each reason a key ends up reified gets the remedy that actually fixes it.
     *
     * The three have nothing to do with one another, and one message covering all of them told most
     * readers to do the wrong thing: renaming `schema:award` fixes nothing, and `--ns-vocab` does not
     * reach it either. Here `--ns-vocab` *is* set, so the only keys left are the two the option cannot
     * help with — and neither should be blamed on it.
     */
    @Test
    fun `each fallback reason is reported with its own remedy`() {
        val reports = mutableListOf<String>()
        convert(reports = reports)

        val prefixReport = reports.single { it.contains("unmapped:thing") }
        assertTrue(
            prefixReport.contains("--type-mapping") && !prefixReport.contains("--ns-vocab"),
            "an undeclared prefix is fixed by declaring it, not by a vocabulary namespace: $prefixReport",
        )
        assertTrue(
            prefixReport.contains("schema:award"),
            "both undeclared-prefix keys belong in one message: $prefixReport",
        )

        val shapeReport = reports.single { it.contains("Business Owner") }
        assertTrue(
            shapeReport.contains("Rename") && !shapeReport.contains("--ns-vocab"),
            "a key with a space cannot be reached by any namespace: $shapeReport",
        )
    }

    /**
     * A key that cannot be a local name keeps its value.
     *
     * `"Business Owner"` is legal in a workspace and is not a legal IRI tail. The pair form carries the
     * key as a literal, so there is nothing to escape and nothing to lose — the cost is that it is not
     * queryable as a predicate, which is what the report is for.
     */
    @Test
    fun `a key with a space is carried as a pair and reported`() {
        val reports = mutableListOf<String>()
        val model = convert(reports = reports)

        assertEquals("Accountable Role", model.additionalPropertyValues(system)["Business Owner"])
        assertTrue(
            reports.any { it.contains("Business Owner") && it.contains("schema:additionalProperty") },
            "the report should name the key, was $reports",
        )
    }

    /** Without a namespace to mint into, nothing is dropped — it is reified instead. */
    @Test
    fun `without a vocabulary namespace every value still reaches the graph`() {
        val reports = mutableListOf<String>()
        val model = convert(nsVocab = null, reports = reports)

        val pairs = model.additionalPropertyValues(system)
        assertEquals("Lead Architect", pairs["architect"])
        assertEquals("Tech Lead", pairs["techLead"])
        assertEquals("CC-4711", pairs[":costCentre"])
        assertTrue(
            reports.any { it.contains("--ns-vocab") },
            "the report should name the option that promotes them, was $reports",
        )
        assertTrue(
            model.objectsOf(system, "${vocabNs}architect").isEmpty(),
            "no namespace was given, so nothing may be minted into one",
        )
    }

    /**
     * A pair is named under its subject and by what it says, not a blank node: a merge can match it,
     * and two conversions of one workspace name it the same.
     */
    @Test
    fun `a pair is named under its subject, the same in every run`() {
        val model = convert(nsVocab = null)
        val pairs = model.filter(system, vf.createIRI("https://schema.org/additionalProperty"), null).objects()
        assertTrue(pairs.isNotEmpty(), "the fixture has pairs without --ns-vocab")
        assertTrue(
            pairs.all { it is org.eclipse.rdf4j.model.IRI && it.stringValue().startsWith("${system.stringValue()}/property/") },
            "was $pairs",
        )
        assertEquals(pairs, convert(nsVocab = null).filter(system, vf.createIRI("https://schema.org/additionalProperty"), null).objects())
        assertEquals(emptyList(), archi.linked.converter.core.ConversionVerifier.checkNoBlankNodes(model))
    }

    /** Relationships and views carry properties too, not only elements. */
    @Test
    fun `properties on a relationship and on a view are emitted`() {
        val model = convert()
        val relationship = vf.createIRI("${base}c4/$modelId/relationship/41")
        val view = vf.createIRI("${base}c4/$modelId/view/Containers")

        assertEquals(listOf("99.9"), model.objectsOf(relationship, "${vocabNs}slo"))
        assertTrue(
            model.contains(relationship, OWL.SAMEAS, vf.createIRI("${globalNs}FLOW-12")),
            "a relationship can join the cross-model graph too",
        )
        assertEquals(
            listOf("Architecture Board"),
            model.objectsOf(view, "${vocabNs}reviewedBy"),
            "view-level properties were unread as well",
        )
    }

    /** `@type` adds a classification the workspace asserts on top of the C4 one. */
    @Test
    fun `an at-type property adds an extra rdf type`() {
        val model = convert(
            typeMapping = TypeMapping(namespaces = mapOf("acme" to "https://acme.example.org/onto#")),
        )
        assertTrue(
            model.contains(system, RDF.TYPE, vf.createIRI("https://acme.example.org/onto#RevenueSystem")),
            "was ${model.filter(system, RDF.TYPE, null).objects()}",
        )
        assertTrue(
            model.contains(system, RDF.TYPE, vf.createIRI(StructurizrVocabulary.NS_C4, "SoftwareSystem")),
            "the extra type is additional, not a replacement",
        )
    }

    /**
     * Every IRI moves together, or not at all.
     *
     * With `--iri-from-dsl-identifier` the element is addressed by the name its author wrote, and so is
     * every reference to it: a relationship endpoint minted from the numeric id while the element used
     * its identifier would be two IRIs for one thing with no triple joining them. That is why the
     * mapping is resolved for the whole model before anything is minted.
     */
    @Test
    fun `IRIs minted from the DSL identifier are used by references too`() {
        val model = convert(iriFromDslIdentifier = true)

        val byIdentifier = vf.createIRI("${base}c4/$modelId/element/sundeals")
        val byNumericId = vf.createIRI("${base}c4/$modelId/element/2")
        assertTrue(
            model.contains(byIdentifier, RDF.TYPE, vf.createIRI(StructurizrVocabulary.NS_C4, "SoftwareSystem")),
            "the element should be addressed by its DSL identifier",
        )
        assertFalse(
            model.contains(byNumericId, RDF.TYPE, null),
            "and not also by the export counter",
        )

        val relationship = vf.createIRI("${base}c4/$modelId/relationship/40")
        assertTrue(
            model.contains(relationship, vf.createIRI("https://meta.linked.archi/core#target"), byIdentifier),
            "the endpoint should follow, was ${model.filter(relationship, null, null)}",
        )
    }

    /** Off by default, because switching it on moves addresses — an ADR 0003 identity change. */
    @Test
    fun `the numeric id is still the default IRI segment`() {
        val model = convert()
        assertTrue(
            model.contains(
                vf.createIRI("${base}c4/$modelId/element/2"),
                RDF.TYPE,
                vf.createIRI(StructurizrVocabulary.NS_C4, "SoftwareSystem"),
            ),
        )
    }

    /** An element the DSL never named keeps its numeric id — a mixed model is the honest outcome. */
    @Test
    fun `an element with no DSL identifier keeps its numeric id`() {
        val model = convert(iriFromDslIdentifier = true)
        assertTrue(
            model.contains(
                vf.createIRI("${base}c4/$modelId/element/26"),
                RDF.TYPE,
                vf.createIRI(StructurizrVocabulary.NS_STRUCTURIZR, "DeploymentNode"),
            ),
            "the 'unbounded' node carries no properties, so there is no stable name to use",
        )
    }

    // ── One key, two spellings ───────────────────────────────────────────────
    //
    // `:gitUrl` and `gitUrl` both promote into the vocabulary namespace, so a workspace carrying
    // both used to produce `vocab:gitUrl "A", "B"` — one predicate, two values, nothing to say which
    // the author meant. That silently breaks the one-value-per-key rule the C4 authoring guide
    // states, and it is the same fault ADR 0008 removed from `dct:created`, reached another way.

    private val twoSpellings =
        File(javaClass.classLoader.getResource("workspace-key-spelled-twice.json")!!.toURI())

    private fun convertTwoSpellings(reports: MutableList<String> = mutableListOf()): Model {
        val parsed = StructurizrParser { reports.add(it) }.parse(twoSpellings, modelId)
        return LinkedArchiEmitter { reports.add(it) }.emit(
            parsed,
            ConversionOptions(
                inputFile = twoSpellings, baseIri = base, modelId = modelId, nsVocab = vocabNs,
            ),
        )
    }

    @Test
    fun `two spellings of one key do not share a predicate`() {
        val model = convertTwoSpellings()
        assertEquals(
            1,
            model.objectsOf(system, "${vocabNs}gitUrl").size,
            "a predicate holding two values says nothing about which the author meant, was " +
                "${model.objectsOf(system, "${vocabNs}gitUrl")}",
        )
    }

    @Test
    fun `the colon form keeps the predicate, since it is the one ArchiMate promotes too`() {
        val model = convertTwoSpellings()
        assertEquals(
            listOf("https://git.example.org/group/offers"),
            model.objectsOf(system, "${vocabNs}gitUrl"),
        )
    }

    @Test
    fun `the displaced spelling keeps its value, distinguishable by its own key`() {
        val model = convertTwoSpellings()
        assertEquals(
            "https://git.example.org/group/offers-legacy",
            model.additionalPropertyValues(system)["gitUrl"],
            "nothing is dropped, was ${model.additionalPropertyValues(system)}",
        )
    }

    @Test
    fun `the clash is reported, naming the displaced key and the remedy`() {
        val reports = mutableListOf<String>()
        convertTwoSpellings(reports)
        val clash = reports.singleOrNull { it.contains("second spelling") }
        assertTrue(clash != null, "the run must say a key was displaced, was $reports")
        assertTrue(clash.contains("gitUrl"), clash)
        assertTrue(clash.contains("Write each key one way"), clash)
    }

    @Test
    fun `a key with no rival is unaffected`() {
        val model = convertTwoSpellings()
        assertEquals(listOf("Lead Architect"), model.objectsOf(system, "${vocabNs}architect"))
        assertFalse(
            model.additionalPropertyValues(system).containsKey("architect"),
            "an uncontested key still promotes",
        )
    }

    /** Reads the `schema:additionalProperty` pairs on [subject] back into a key/value map. */
    private fun Model.additionalPropertyValues(subject: Value): Map<String, String> {
        val schemaName = vf.createIRI("https://schema.org/name")
        val schemaValue = vf.createIRI("https://schema.org/value")
        return filter(
            subject as org.eclipse.rdf4j.model.Resource,
            vf.createIRI("https://schema.org/additionalProperty"),
            null,
        ).objects().mapNotNull { pair ->
            val resource = pair as? org.eclipse.rdf4j.model.Resource ?: return@mapNotNull null
            val key = filter(resource, schemaName, null).firstOrNull()?.`object`?.stringValue()
            val value = filter(resource, schemaValue, null).firstOrNull()?.`object`?.stringValue()
            if (key != null && value != null) key to value else null
        }.toMap()
    }
}
