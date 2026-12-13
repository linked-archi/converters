package archi.linked.converter.leanix

import archi.linked.converter.core.ConversionVerifier
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.model.vocabulary.XSD
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Conversion of the sample export, end to end, against the **published** LeanIX Meta Model v4 vocabulary.
 *
 * The fixture is a small workspace shaped to exercise the cases that are easy to get wrong: an edge
 * exported from both ends, a hierarchy the ontology does not model, a relation leaving the pulled scope,
 * a fact sheet type the ontology does not declare, and attributes with no published term.
 *
 * It carries three subtypes, one per outcome the resolution can reach: `businessApplication` on the
 * payments gateway, which the ontology declares a class for; `middleware` on the IT component, a subtype
 * a workspace defined for itself, which it does not; and `legacy monolith` on the ledger, which is not a legal IRI local name and so cannot be minted
 * from either.
 */
class LeanIxConverterTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val modelId = "leanix-acme"
    private val lmm = LeanIxVocabulary.NS
    private val ap = LeanIxVocabulary.NS_ARCH_PROCESSES
    private val core = "https://meta.linked.archi/core#"
    private val dct = "http://purl.org/dc/terms/"
    private val schema = "https://schema.org/"

    private val app1 = "a1000000-0000-4000-8000-000000000001"
    private val app2 = "a1000000-0000-4000-8000-000000000002"
    private val bc1 = "b1000000-0000-4000-8000-000000000001"
    private val bc2 = "b1000000-0000-4000-8000-000000000002"
    private val itc1 = "c1000000-0000-4000-8000-000000000001"
    private val iface1 = "f1000000-0000-4000-8000-000000000001"
    private val platform1 = "p1000000-0000-4000-8000-000000000001"
    private val userGroup = "u1000000-0000-4000-8000-000000000001"

    private fun exportFile(): File {
        val url = javaClass.classLoader.getResource("sample-export.json")
        assertNotNull(url, "sample-export.json should be on the test classpath")
        return File(url.toURI())
    }

    private fun parse(): LeanIxModel = LeanIxExportParser().parse(exportFile(), modelId)

    private fun convert(
        typeMapping: TypeMapping = TypeMapping.EMPTY,
        nsVocab: String? = null,
        emitDirectRelTriples: Boolean = false,
        factSheetUrlBase: String? = "https://acme.leanix.net/acme/",
        report: (String) -> Unit = {},
    ): Model = LinkedArchiEmitter(report).emit(
        parse(),
        ConversionOptions(
            inputFile = exportFile(),
            baseIri = base,
            modelId = modelId,
            typeMapping = typeMapping,
            nsVocab = nsVocab,
            emitDirectRelTriples = emitDirectRelTriples,
            factSheetUrlBase = factSheetUrlBase,
        ),
    )

    private fun element(id: String): IRI = vf.createIRI("${base}leanix/$modelId/element/$id")
    private fun lmm(local: String): IRI = vf.createIRI(lmm, local)
    private fun core(local: String): IRI = vf.createIRI(core, local)

    // ── Parsing and canonicalisation ────────────────────────────────────────────

    @Test
    fun `parses every fact sheet and canonicalises the relations`() {
        val model = parse()

        assertEquals(7, model.factSheets.size)
        assertEquals("acme", model.workspace?.name)
        assertEquals("2026-08-15T09:12:00Z", model.exportedAt)
        // Eleven relations are declared across the fact sheets; four are the far side of an edge already
        // declared elsewhere, so seven remain.
        assertEquals(7, model.relations.size)
    }

    @Test
    fun `two differently named fields describing one ownership edge become one relation`() {
        // relApplicationToInterface says the application has the interface;
        // relInterfaceToProviderApplication says the interface is provided by that application. One fact,
        // and the published ontology has one relationship for it — which the old name-derived scheme could
        // not see, because the two names are not each other's mirror.
        val model = parse()

        val ownership = model.relations.single { it.published?.qualifiedClass == "Provides" }
        assertEquals(app1, ownership.sourceId)
        assertEquals(iface1, ownership.targetId)
        assertEquals(
            listOf("relApplicationToInterface", "relInterfaceToProviderApplication"),
            ownership.declaredTypes,
        )
        assertEquals(listOf("r-app1-iface1", "r-iface1-provider-app1"), ownership.leanixIds)
    }

    @Test
    fun `the published ontology decides direction, so both sides of an edge agree`() {
        val model = parse()

        // lmm:uses also runs Organization → Application: this is the Application → ITComponent edge.
        val requiring = model.relations.single { it.published?.qualifiedClass == "Uses" && it.targetId == itc1 }
        assertEquals("Uses", requiring.canonicalType)
        // lmm:uses runs Application → ITComponent, whichever end the field was read from.
        assertEquals(app1, requiring.sourceId)
        assertEquals(itc1, requiring.targetId)
        assertEquals(
            listOf("relApplicationToITComponent", "relITComponentToApplication"),
            requiring.declaredTypes,
            "both field names are kept, because both are what someone would search LeanIX for",
        )
        assertEquals(listOf("r-app1-itc1", "r-itc1-app1"), requiring.leanixIds)

        val supporting = model.relations.single { it.published?.qualifiedClass == "Supports" }
        assertEquals(app1, supporting.sourceId, "lmm:supports runs Application → BusinessCapability")
        assertEquals(bc1, supporting.targetId)
    }

    @Test
    fun `the hierarchy is a published relationship`() {
        val model = parse()
        val hierarchy = model.relations.single { it.hierarchy }

        assertEquals("FactSheetHierarchy", hierarchy.published?.qualifiedClass)
        assertEquals("parentOf", hierarchy.published?.unqualified)
        assertEquals(bc1, hierarchy.sourceId, "canonical direction is parent to child")
        assertEquals(bc2, hierarchy.targetId)
        assertEquals(listOf("relToChild", "relToParent"), hierarchy.declaredTypes)
    }

    @Test
    fun `providing an interface and consuming one are different relationships`() {
        // The ontology declares both, so consumption is no longer forced onto ownership — which would have
        // asserted that every consumer owns the interface.
        val model = parse()

        val provider = model.relations.single { "relInterfaceToProviderApplication" in it.declaredTypes }
        assertEquals("Provides", provider.published?.qualifiedClass)
        assertEquals(app1, provider.sourceId, "provision runs Application → Interface")
        assertEquals(iface1, provider.targetId)

        val consumer = model.relations.single { "relInterfaceToConsumerApplication" in it.declaredTypes }
        assertEquals("Consumes", consumer.published?.qualifiedClass)
        assertEquals("consumes", consumer.published?.unqualified)
        assertEquals(app2, consumer.sourceId, "consumption also runs Application → Interface")
        assertEquals(iface1, consumer.targetId)
    }

    @Test
    fun `a platform runs an application, as SAP's diagram draws it`() {
        val model = parse()

        val platformEdge = model.relations.single { "relPlatformToApplication" in it.declaredTypes }
        assertEquals("Runs", platformEdge.published?.qualifiedClass)
        // The field reads Platform → Application, and so does the published relationship.
        assertEquals(platform1, platformEdge.sourceId)
        assertEquals(app1, platformEdge.targetId)

        val rdf = convert()
        val relationship = rdf.filter(null, RDF.TYPE, lmm("Runs")).subjects().single()
        assertTrue(rdf.contains(relationship, core("source"), element(platform1)))
        assertTrue(rdf.contains(relationship, core("target"), element(app1)))
        assertTrue(rdf.contains(element(platform1), lmm("qualifiedRuns"), relationship))
        assertTrue(rdf.contains(element(platform1), RDF.TYPE, lmm("Platform")))
    }

    @Test
    fun `a relation a tenant invented falls back and is reported`() {
        // Every relationship the documented metamodel has is now published, so the fallback path is only
        // reached by a workspace's own relation — which is exactly what it is for.
        val reported = mutableListOf<String>()
        val file = File.createTempFile("leanix-custom-rel", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "app-x", "type": "Application", "displayName": "Alpha", "relations": [
                      { "id": "r-x", "type": "relApplicationToRiskAssessment", "targetId": "risk-1" }
                    ] }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }

        val model = LeanIxExportParser().parse(file, modelId)
        val relation = model.relations.single()
        assertEquals(null, relation.published)
        assertEquals("relApplicationToRiskAssessment", relation.canonicalType, "the mirror rule decides")

        val rdf = LinkedArchiEmitter { reported += it }.emit(
            model,
            ConversionOptions(inputFile = file, baseIri = base, modelId = modelId),
        )
        val relationship = rdf
            .filter(null, vf.createIRI(dct, "type"), vf.createLiteral("relApplicationToRiskAssessment"))
            .subjects().single()
        assertTrue(rdf.contains(relationship, RDF.TYPE, core("QualifiedRelationship")))
        assertTrue(
            rdf.filter(relationship, RDF.TYPE, null).objects().none { it.stringValue().startsWith(lmm) },
            "no LeanIX class is invented for it",
        )
        assertTrue(
            rdf.contains(element("app-x"), core("hasQualifiedRelationship"), relationship),
            "core's generic qualified predicate is the fallback",
        )
        assertTrue(
            reported.any { it.contains("relApplicationToRiskAssessment") && it.contains("--type-mapping") },
            "reported so the author can map it: $reported",
        )
    }

    @Test
    fun `a hierarchy crossing fact sheet types is reported, since no shape can check it`() {
        // FactSheetHierarchyEndpointsShape checks the published types by class; a renamed or added type
        // reaches none, so the rule is also about the workspace's own type token, which only the export
        // carries.
        val reported = mutableListOf<String>()
        val file = File.createTempFile("leanix-cross-hierarchy", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "bc-1", "type": "BusinessCapability", "displayName": "Orders", "relations": [
                      { "id": "r-1", "type": "relToChild", "targetId": "app-1" }
                    ] },
                    { "id": "app-1", "type": "Application", "displayName": "Gateway" }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }

        val rdf = LinkedArchiEmitter { reported += it }.emit(
            LeanIxExportParser().parse(file, modelId),
            ConversionOptions(inputFile = file, baseIri = base, modelId = modelId),
        )

        assertTrue(
            reported.any { it.contains("BusinessCapability") && it.contains("Application") },
            "both types are named, which is what makes the mapping bug findable: $reported",
        )
        assertTrue(
            rdf.contains(null, RDF.TYPE, lmm("FactSheetHierarchy")),
            "still emitted as declared — dropping it would hide what the workspace exported",
        )
    }

    @Test
    fun `a hierarchy within one fact sheet type is not reported`() {
        // The check reads the type token (dct:type), not the class: two Organizations stay quiet whatever
        // subtypes they carry.
        val reported = mutableListOf<String>()
        val file = File.createTempFile("leanix-same-type", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "o-1", "type": "Organization", "displayName": "Finance", "relations": [
                      { "id": "r-1", "type": "relToChild", "targetId": "o-2" }
                    ] },
                    { "id": "o-2", "type": "Organization", "displayName": "Accounting" }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }

        LinkedArchiEmitter { reported += it }.emit(
            LeanIxExportParser().parse(file, modelId),
            ConversionOptions(inputFile = file, baseIri = base, modelId = modelId),
        )

        assertTrue(reported.isEmpty(), "a same-type hierarchy is silent: $reported")
    }

    @Test
    fun `a self-relation and a relation with no target are refused, not emitted`() {
        val reported = mutableListOf<String>()
        val file = File.createTempFile("leanix-broken", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "one", "type": "Application", "relations": [
                      { "type": "relApplicationToITComponent", "targetId": "one" },
                      { "type": "relApplicationToITComponent" }
                    ] }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }

        val model = LeanIxExportParser { reported += it }.parse(file, modelId)

        assertEquals(1, model.factSheets.size)
        assertTrue(model.relations.isEmpty())
        assertEquals(2, reported.size, "both are reported rather than dropped silently")
        assertTrue(reported.any { it.contains("to itself") })
        assertTrue(reported.any { it.contains("no targetId") })
    }

    @Test
    fun `an export from a newer format version is refused`() {
        val file = File.createTempFile("leanix-future", ".json").apply {
            writeText("""{ "leanixExport": "v2", "factSheets": [] }""")
            deleteOnExit()
        }
        val failure = runCatching { LeanIxExportParser().parse(file, modelId) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("v2"))
    }

    // ── Elements ────────────────────────────────────────────────────────────────

    @Test
    fun `a fact sheet is an arch Element, an lmm FactSheet and its published class`() {
        val model = convert()
        val payments = element(app1)

        assertTrue(model.contains(payments, RDF.TYPE, core("Element")))
        assertTrue(model.contains(payments, RDF.TYPE, core("ModelConcept")))
        assertTrue(
            model.contains(payments, RDF.TYPE, lmm("FactSheet")),
            "lmm:FactSheet is what the published naming shape targets",
        )
        assertTrue(model.contains(payments, RDF.TYPE, lmm("Application")))
    }

    @Test
    fun `the naming rule the published shape enforces is satisfied`() {
        val model = convert()
        // lmmsh:LeanIXFactSheetLabelShape requires a language-tagged skos:prefLabel on every fact sheet.
        val factSheets = model.filter(null, RDF.TYPE, lmm("FactSheet")).subjects()
        assertEquals(7, factSheets.size)
        for (sheet in factSheets) {
            val labels = model.filter(sheet, SKOS.PREF_LABEL, null).objects()
            assertEquals(1, labels.size, "$sheet should carry exactly one prefLabel")
            assertEquals(
                RDF.LANGSTRING,
                (labels.single() as org.eclipse.rdf4j.model.Literal).datatype,
                "the shape requires rdf:langString",
            )
        }
    }

    @Test
    fun `attributes reach published terms rather than invented ones`() {
        val model = convert()
        val payments = element(app1)

        // The fact sheet's id is the identifier its source gives it, said once (ADR 0012).
        assertTrue(model.contains(payments, DCTERMS.IDENTIFIER, vf.createLiteral(app1)))
        assertTrue(model.filter(payments, SKOS.NOTATION, null).isEmpty(), "an id is not a notation beside its identifier")
        assertTrue(model.contains(payments, SKOS.PREF_LABEL, vf.createLiteral("Payments Gateway", "en")))
        assertTrue(
            model.contains(payments, SKOS.ALT_LABEL, vf.createLiteral("payments-gateway", "en")),
            "the workspace's other name is an alternate label",
        )
        assertTrue(model.contains(payments, vf.createIRI(dct, "type"), vf.createLiteral("Application")))
        assertTrue(
            model.contains(
                payments,
                vf.createIRI(dct, "created"),
                vf.createLiteral("2020-06-02T09:30:00Z", XSD.DATETIME),
            ),
        )
        assertTrue(model.contains(payments, vf.createIRI(dct, "modified"), null))
        assertTrue(
            model.contains(
                payments,
                vf.createIRI(schema, "url"),
                vf.createLiteral("https://acme.leanix.net/acme/factsheet/Application/$app1", XSD.ANYURI),
            ),
        )
        assertEquals(
            setOf("Cloud", "PCI"),
            model.filter(payments, vf.createIRI(schema, "keywords"), null).objects()
                .map { it.stringValue() }.toSet(),
        )
    }

    @Test
    fun `nothing is minted into the published lmm or ap namespaces beyond what they declare`() {
        val model = convert(nsVocab = "https://example.org/vocab#", emitDirectRelTriples = true)

        val declaredLmm = LeanIxVocabulary.FACT_SHEET_CLASSES +
            LeanIxVocabulary.FACT_SHEET +
            LeanIxVocabulary.RELATIONSHIPS.flatMap {
                listOf(it.qualifiedClass, it.unqualified, it.qualified)
            } +
            LeanIxVocabulary.STATUSES.values +
            LeanIxVocabulary.SUBSCRIPTION_TYPES.values +
            setOf(
                LeanIxVocabulary.COMPLETION, LeanIxVocabulary.FACT_SHEET_STATUS,
                LeanIxVocabulary.LIFECYCLE_PHASE_CLASS, LeanIxVocabulary.HAS_LIFECYCLE_PHASE,
                LeanIxVocabulary.PHASE_START,
                LeanIxVocabulary.SUBSCRIPTION_CLASS, LeanIxVocabulary.HAS_SUBSCRIPTION,
                LeanIxVocabulary.SUBSCRIBER_EMAIL, LeanIxVocabulary.SUBSCRIPTION_TYPE,
                LeanIxVocabulary.SUBSCRIPTION_ROLE,
                LeanIxVocabulary.TAG_CLASS, LeanIxVocabulary.HAS_TAG,
                LeanIxVocabulary.TAG_NAME, LeanIxVocabulary.TAG_GROUP,
            )
        val declaredAp = LeanIxVocabulary.LIFECYCLE_STAGES.values + LeanIxVocabulary.AT_LIFECYCLE_STAGE

        fun localNamesIn(namespace: String) =
            (model.predicates() + model.objects().filterIsInstance<IRI>() +
                model.subjects().filterIsInstance<IRI>())
                .filter { it.namespace == namespace }
                .map { it.localName }
                .toSet()

        val usedLmm = localNamesIn(lmm)
        val usedAp = localNamesIn(ap)

        assertTrue(usedLmm.isNotEmpty(), "the published vocabulary should actually be used")
        assertTrue(usedAp.isNotEmpty(), "lifecycle stages come from arch-processes")
        assertTrue(
            usedLmm.all { it in declaredLmm },
            "not declared by the published LeanIX ontology: ${usedLmm - declaredLmm}",
        )
        assertTrue(
            usedAp.all { it in declaredAp },
            "not declared by arch-processes: ${usedAp - declaredAp}",
        )
    }

    @Test
    fun `a fact sheet type the ontology does not declare keeps FactSheet and is reported`() {
        val reported = mutableListOf<String>()
        val file = File.createTempFile("leanix-custom", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "x1", "type": "ProductFamily", "displayName": "Cards" }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }
        val model = LinkedArchiEmitter { reported += it }.emit(
            LeanIxExportParser().parse(file, modelId),
            ConversionOptions(inputFile = file, baseIri = base, modelId = modelId),
        )

        val custom = element("x1")
        assertTrue(model.contains(custom, RDF.TYPE, lmm("FactSheet")))
        assertFalse(
            model.contains(custom, RDF.TYPE, lmm("ProductFamily")),
            "an undeclared term must not be minted inside a published namespace",
        )
        assertTrue(
            model.contains(custom, vf.createIRI(dct, "type"), vf.createLiteral("ProductFamily")),
            "the workspace's own type token is kept",
        )
        assertTrue(reported.any { it.contains("ProductFamily") && it.contains("--type-mapping") })
    }

    // ── Relationships ───────────────────────────────────────────────────────────

    @Test
    fun `a relationship carries the published class, both endpoints and the qualified predicate`() {
        val model = convert()

        val requiring = model.filter(null, RDF.TYPE, lmm("Uses")).subjects()
            .single { model.contains(it, core("target"), element(itc1)) }
        assertTrue(model.contains(requiring, RDF.TYPE, core("QualifiedRelationship")))
        assertTrue(model.contains(requiring, core("source"), element(app1)))
        assertTrue(model.contains(requiring, core("target"), element(itc1)))
        // The qualified predicate is the route from the source element to the relationship resource,
        // which core documents as one of the three representations every relationship gets.
        assertTrue(model.contains(element(app1), lmm("qualifiedUses"), requiring))
        assertTrue(
            model.contains(
                requiring,
                vf.createIRI(schema, "validFrom"),
                vf.createLiteral("2021-04-01", XSD.DATE),
            ),
        )
        assertTrue(
            model.contains(
                requiring,
                vf.createIRI(schema, "validThrough"),
                vf.createLiteral("2027-12-31", XSD.DATE),
            ),
        )
    }

    @Test
    fun `the hierarchy is typed, and skos broader goes out alongside it`() {
        val model = convert()

        val hierarchy = model.filter(null, RDF.TYPE, lmm("FactSheetHierarchy")).subjects().single()
        assertTrue(model.contains(hierarchy, core("source"), element(bc1)))
        assertTrue(model.contains(hierarchy, core("target"), element(bc2)))
        assertTrue(
            model.contains(element(bc1), lmm("qualifiedFactSheetHierarchy"), hierarchy),
            "the published qualified predicate, not core's generic fallback",
        )
        // Additive, as the ontology asks: skos:broader carries no resource, so it cannot be typed,
        // annotated or validated — but it gives a taxonomy consumer the tree for free. Note it runs the
        // opposite way to the resource, which is parent → child.
        assertTrue(model.contains(element(bc2), SKOS.BROADER, element(bc1)))
    }

    @Test
    fun `a relation leaving the pulled scope still mints the IRI its fact sheet would have`() {
        val reported = mutableListOf<String>()
        val model = convert(report = { reported += it })

        val group = element(userGroup)
        assertTrue(model.contains(null, core("target"), group) || model.contains(null, core("source"), group))
        assertFalse(
            model.contains(group, RDF.TYPE, core("Element")),
            "nothing describes it, and pretending otherwise would invent a fact sheet",
        )
        assertEquals(1, reported.count { it.contains(userGroup) }, "reported once, not once per triple")
    }

    @Test
    fun `direct triples use the published unqualified predicate and are bridged with rdf reifies`() {
        assertTrue(convert().filter(element(app1), lmm("uses"), null).isEmpty())

        val model = convert(emitDirectRelTriples = true)
        assertTrue(model.contains(element(app1), lmm("uses"), element(itc1)))

        val requiring = model.filter(null, RDF.TYPE, lmm("Uses")).subjects()
            .single { model.contains(it, core("target"), element(itc1)) }
        assertTrue(
            model.contains(requiring, vf.createIRI(RDF.NAMESPACE, "reifies"), null),
            "RDF 1.2 bridge from the relationship resource to the direct triple",
        )
    }

    // ── Attributes with no published term ───────────────────────────────────────

    @Test
    fun `status and completion use the published terms, not strings`() {
        val model = convert()
        val payments = element(app1)

        // A string literal would fail LeanIXFactSheetAttributeShape, which constrains the value with
        // sh:in over the three individuals and says so in its message.
        assertTrue(model.contains(payments, lmm("factSheetStatus"), lmm("StatusActive")))
        assertTrue(
            model.filter(payments, lmm("factSheetStatus"), null).objects().none { it.isLiteral },
        )
        // xsd:decimal, not xsd:double: the shape constrains the datatype, and a Kotlin Double gives
        // xsd:double, which fails it.
        assertTrue(
            model.contains(
                payments,
                lmm("completion"),
                vf.createLiteral(java.math.BigDecimal.valueOf(0.83)),
            ),
        )
        assertEquals(
            XSD.DECIMAL,
            (model.filter(payments, lmm("completion"), null).objects().single() as Literal).datatype,
        )
    }

    @Test
    fun `lifecycle stages are arch-processes individuals, and a phase needs both halves`() {
        val model = convert()
        val payments = element(app1)
        val atStage = vf.createIRI(ap, "atLifecycleStage")

        // The stages belong to the Architecture Processes extension, which is why validating this output
        // needs that document loaded.
        assertTrue(model.contains(payments, atStage, vf.createIRI(ap, "Active")))

        val phases = model.filter(payments, lmm("hasLifecyclePhase"), null).objects()
        assertEquals(3, phases.size)
        val active = phases.single { it.stringValue().endsWith("/phase/active") } as Resource
        assertTrue(model.contains(active, RDF.TYPE, lmm("LifecyclePhase")))
        assertTrue(model.contains(active, atStage, vf.createIRI(ap, "Active")))
        assertTrue(
            model.contains(active, lmm("phaseStart"), vf.createLiteral("2021-04-01", XSD.DATE)),
            "the shape requires a stage and a date; either alone says nothing a roadmap can use",
        )

        // endOfLife maps to ap:Retired — read off the stage's own skos:closeMatch to the LeanIX docs,
        // not guessed from the name.
        val ledger = element(app2)
        assertTrue(model.contains(ledger, atStage, vf.createIRI(ap, "PhaseOut")))
    }

    @Test
    fun `a phase missing a stage or a date is skipped rather than emitted half-formed`() {
        val reported = mutableListOf<String>()
        val file = File.createTempFile("leanix-phases", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "one", "type": "Application", "displayName": "One",
                      "lifecycle": { "current": "wobbling", "phases": [
                        { "phase": "active" },
                        { "phase": "unheardOf", "startDate": "2021-01-01" },
                        { "phase": "plan", "startDate": "2020-01-01" }
                      ] } }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }
        val model = LinkedArchiEmitter { reported += it }.emit(
            LeanIxExportParser().parse(file, modelId),
            ConversionOptions(inputFile = file, baseIri = base, modelId = modelId),
        )

        val phases = model.filter(element("one"), lmm("hasLifecyclePhase"), null).objects()
        assertEquals(1, phases.size, "only the phase with both a known stage and a date survives")
        assertTrue(phases.single().stringValue().endsWith("/phase/plan"))
        // An unrecognised token is reported rather than passed through: a literal would fail the shape
        // while looking like data.
        assertTrue(reported.any { it.contains("wobbling") })
        assertTrue(reported.any { it.contains("unheardOf") })
    }

    @Test
    fun `subscriptions and tags use the published nodes`() {
        val model = convert()
        val payments = element(app1)

        val subscriptions = model.filter(payments, lmm("hasSubscription"), null).objects()
        assertEquals(2, subscriptions.size)
        val responsible = subscriptions.single { node ->
            model.contains(node as Resource, lmm("subscriptionType"), lmm("Responsible"))
        } as Resource
        assertTrue(model.contains(responsible, RDF.TYPE, lmm("Subscription")))
        assertTrue(
            model.contains(responsible, lmm("subscriberEmail"), vf.createLiteral("accountable@example.org")),
            "an export has no stable identity to mint an arch:Stakeholder from, and the ontology names " +
                "the email a legitimate fallback",
        )
        assertTrue(model.contains(responsible, lmm("subscriptionRole"), vf.createLiteral("Application Owner")))

        val tags = model.filter(payments, lmm("hasTag"), null).objects()
        assertEquals(2, tags.size)
        val cloud = tags.single { node ->
            model.contains(node as Resource, lmm("tagName"), vf.createLiteral("Cloud"))
        } as Resource
        assertTrue(model.contains(cloud, RDF.TYPE, lmm("Tag")))
        assertTrue(model.contains(cloud, lmm("tagGroup"), vf.createLiteral("Hosting")))
        assertTrue(model.contains(cloud, DCTERMS.IDENTIFIER, vf.createLiteral("t-cloud")))
        assertTrue(model.filter(cloud, SKOS.NOTATION, null).isEmpty())
        // Each node named under its fact sheet, not a blank node, so a re-conversion or a merge
        // recognises it: a tag by its id, a subscription by its subscriber and type.
        assertTrue(
            (subscriptions + tags).all { it is IRI },
            "the nodes should have IRIs, were ${subscriptions + tags}",
        )
        assertTrue(cloud.stringValue().startsWith("${payments.stringValue()}/tag/"), "was $cloud")
        assertTrue(responsible.stringValue().startsWith("${payments.stringValue()}/subscription/"), "was $responsible")
        val again = convert()
        val cloudAgain = again.filter(payments, lmm("hasTag"), null).objects()
            .single { again.contains(it as Resource, lmm("tagName"), vf.createLiteral("Cloud")) }
        assertEquals(cloud, cloudAgain, "a second conversion names the tag the same")
        // schema:keywords stays alongside, so "everything tagged Cloud" is one cross-notation query.
        assertEquals(
            setOf("Cloud", "PCI"),
            model.filter(payments, vf.createIRI(schema, "keywords"), null).objects()
                .map { it.stringValue() }.toSet(),
        )
    }

    @Test
    fun `workspace-defined fields are the one group still needing a namespace`() {
        val reported = mutableListOf<String>()
        val withoutVocab = convert(report = { reported += it })

        assertTrue(
            withoutVocab.predicates().none { it.localName == "functionalSuitability" },
            "a per-tenant field name is not a published term and must not be invented",
        )
        assertTrue(
            reported.any { it.contains("workspace-defined field") && it.contains("--ns-vocab") },
            "the run says what it dropped and how to keep it: $reported",
        )

        val vocab = "https://example.org/vocab#"
        val withVocab = convert(nsVocab = vocab)
        assertTrue(
            withVocab.contains(
                element(app1),
                vf.createIRI(vocab, "functionalSuitability"),
                vf.createLiteral("adequate"),
            ),
        )
        // And everything else still lands on published terms, whether or not --ns-vocab is given.
        assertTrue(withVocab.contains(element(app1), lmm("factSheetStatus"), lmm("StatusActive")))
    }

    // ── Subtypes ────────────────────────────────────────────────────────────────

    @Test
    fun `a subtype the ontology declares is emitted as a class, alongside its parent`() {
        val model = convert()
        val payments = element(app1)

        // Both, not just the narrower one. The subclass axiom entails lmm:Application anyway, so
        // asserting it is what lets a query for every application find this fact sheet with no reasoner
        // in the loop — which is the difference between adding the distinction and breaking every
        // existing query.
        assertTrue(model.contains(payments, RDF.TYPE, lmm("BusinessApplication")))
        assertTrue(model.contains(payments, RDF.TYPE, lmm("Application")))
        assertTrue(model.contains(payments, RDF.TYPE, lmm("FactSheet")))

        // dct:type stays the parent, and stays single-valued. Two type tokens under one predicate with
        // nothing to tell them apart is the collision this project has unpicked once already, so the
        // subtype token goes on its own predicate.
        assertEquals(
            listOf("Application"),
            model.filter(payments, vf.createIRI(dct, "type"), null).objects().map { it.stringValue() },
        )
    }

    @Test
    fun `the raw subtype token is kept as a property under --ns-vocab`() {
        val vocab = "https://example.org/vocab#"
        val model = convert(nsVocab = vocab)

        // Emitted even though this subtype also reached a published class: the class is this converter's
        // reading of the token, the literal is what the workspace actually said.
        assertTrue(
            model.contains(
                element(app1),
                vf.createIRI(vocab, LeanIxVocabulary.SUB_TYPE),
                vf.createLiteral("businessApplication"),
            ),
        )
        // Named for the meaning, not for the `category` column it arrived in — a tenant can rename that
        // field, and the triple would then say something different about the same thing.
        assertEquals("subType", LeanIxVocabulary.SUB_TYPE)
    }

    @Test
    fun `a subtype the ontology has no class for is minted under --ns-vocab`() {
        val vocab = "https://example.org/vocab#"
        val reported = mutableListOf<String>()
        val model = convert(nsVocab = vocab, report = { reported += it })
        val component = element(itc1)

        // A workspace can add subtypes of its own, and lmm: declares a class only for those LeanIX ships.
        // Capitalised, because a class name is not a field value.
        assertTrue(model.contains(component, RDF.TYPE, vf.createIRI(vocab, "Middleware")))
        assertTrue(model.contains(component, RDF.TYPE, lmm("ITComponent")))
        assertTrue(
            model.predicates().none { it.stringValue() == "${lmm}Middleware" },
            "nothing is minted in the published namespace this converter reads rather than owns",
        )
        assertFalse(
            reported.any { it.contains("'middleware'") },
            "a minted class is a resolution, not a gap to report: $reported",
        )
    }

    @Test
    fun `a subtype that reaches no class at all is reported once, with the three ways out`() {
        val reported = mutableListOf<String>()
        val model = convert(report = { reported += it })

        // Without --ns-vocab there is nowhere to mint, and lmm: declares no Middleware.
        assertTrue(model.contains(element(itc1), RDF.TYPE, lmm("ITComponent")))
        assertTrue(
            model.filter(element(itc1), RDF.TYPE, null).objects().none { it.stringValue().endsWith("Middleware") },
        )

        val message = reported.single { it.contains("subtype 'middleware'") }
        // Every remedy the resolution actually offers, so the message is fixable rather than merely true.
        assertTrue(message.contains("'ITComponent/middleware'"), message)
        assertTrue(message.contains("--ns-vocab"), message)
        assertTrue(message.contains("lmm:Middleware") || message.contains("no lmm:Middleware"), message)

        // And a run-level count, so a large export reports once rather than per fact sheet.
        assertTrue(
            reported.any { it.contains("reached neither a class nor a literal") },
            "the run says how many fact sheets lost their subtype: $reported",
        )
    }

    @Test
    fun `a subtype value finds its published class however LeanIX spells it`() {
        // LeanIX writes subtype values lower camel; the classes are upper camel, acronyms kept.
        assertEquals("Software", LeanIxVocabulary.subTypeClassFor("ITComponent", "software"))
        assertEquals("SaaS", LeanIxVocabulary.subTypeClassFor("ITComponent", "saas"))
        assertEquals("AIModel", LeanIxVocabulary.subTypeClassFor("ITComponent", "aiModel"))
        assertEquals("AIAgent", LeanIxVocabulary.subTypeClassFor("Application", "aiAgent"))
        assertEquals("MCPServer", LeanIxVocabulary.subTypeClassFor("Interface", "mcpServer"))
        assertEquals("LogicalInterface", LeanIxVocabulary.subTypeClassFor("Interface", "logicalInterface"))
        assertEquals("Project", LeanIxVocabulary.subTypeClassFor("Initiative", "project"))
        assertEquals("BusinessUnit", LeanIxVocabulary.subTypeClassFor("Organization", "businessUnit"))
        // Labelled Business Product; the class keeps the name Product.
        assertEquals("Product", LeanIxVocabulary.subTypeClassFor("BusinessContext", "businessProduct"))
        assertEquals("Product", LeanIxVocabulary.subTypeClassFor("BusinessContext", "product"))

        // A subtype belongs to its own type only.
        assertNull(LeanIxVocabulary.subTypeClassFor("Application", "software"))
        assertNull(LeanIxVocabulary.subTypeClassFor("ITComponent", "middleware"))
        assertNull(LeanIxVocabulary.subTypeClassFor("Objective", "project"))
    }

    @Test
    fun `a subtype mapping wins over the published class, qualified key first`() {
        val model = convert(
            typeMapping = TypeMapping(
                elements = mapOf(
                    // Qualified: nothing stops a workspace using the same word under another type
                    // meaning something else.
                    "ITComponent/middleware" to "https://example.org/am#SystemSoftware",
                    // Bare, and spelled as LeanIX spells it — lower camel.
                    "businessApplication" to "https://example.org/house#CoreBusinessApp",
                ),
            ),
        )

        assertTrue(
            model.contains(element(itc1), RDF.TYPE, vf.createIRI("https://example.org/am#SystemSoftware")),
        )
        assertTrue(
            model.contains(element(app1), RDF.TYPE, vf.createIRI("https://example.org/house#CoreBusinessApp")),
        )
        assertFalse(
            model.contains(element(app1), RDF.TYPE, lmm("BusinessApplication")),
            "a mapped class replaces the published one, as it does for a fact sheet type",
        )
        // The parent's class is untouched by a subtype mapping: the two are resolved separately.
        assertTrue(model.contains(element(app1), RDF.TYPE, lmm("Application")))
    }

    @Test
    fun `a bare subtype key is accepted capitalised as well as as-authored`() {
        // So the same file can key `BusinessApplication` — which is how the ontology and this project's
        // own mapping examples spell a class — without knowing LeanIX writes the value lower camel.
        val model = convert(
            typeMapping = TypeMapping(
                elements = mapOf("BusinessApplication" to "https://example.org/house#CoreBusinessApp"),
            ),
        )
        assertTrue(
            model.contains(element(app1), RDF.TYPE, vf.createIRI("https://example.org/house#CoreBusinessApp")),
        )
    }

    @Test
    fun `a subtype that cannot be an IRI local name stays a literal and is never minted`() {
        val vocab = "https://example.org/vocab#"
        val reported = mutableListOf<String>()
        val model = convert(nsVocab = vocab, report = { reported += it })
        val ledger = element(app2)

        // A subtype token comes from an admin screen, so it can contain a space. Minting from it would
        // produce an IRI no parser reads back.
        assertTrue(
            model.filter(ledger, RDF.TYPE, null).objects().none { it.stringValue().contains(vocab) },
            "no class is minted from a token that is not a legal local name",
        )
        // The property route still carries it, which is the point of having two routes.
        assertTrue(
            model.contains(
                ledger,
                vf.createIRI(vocab, LeanIxVocabulary.SUB_TYPE),
                vf.createLiteral("legacy monolith"),
            ),
        )
        assertTrue(model.contains(ledger, RDF.TYPE, lmm("Application")))
        assertTrue(reported.any { it.contains("subtype 'legacy monolith'") }, "$reported")
    }

    @Test
    fun `a fact sheet with no subtype is untouched`() {
        val vocab = "https://example.org/vocab#"
        val model = convert(nsVocab = vocab)
        val capability = element(bc1)

        assertNull(parse().factSheets.single { it.id == bc1 }.subType)
        assertTrue(
            model.filter(capability, vf.createIRI(vocab, LeanIxVocabulary.SUB_TYPE), null).isEmpty(),
            "an absent subtype states nothing rather than an empty string",
        )
        assertEquals(
            setOf(lmm("FactSheet"), lmm("BusinessCapability"), core("Element"), core("ModelConcept")),
            model.filter(capability, RDF.TYPE, null).objects().toSet(),
            "exactly the classes it had before subtypes existed",
        )
    }

    // ── Model, conformance, mapping, stability ──────────────────────────────────

    @Test
    fun `the model conforms to the published v4 metamodel individual`() {
        val model = convert()
        val modelIri = vf.createIRI("${base}leanix/$modelId/model")

        assertTrue(model.contains(modelIri, RDF.TYPE, core("Model")))
        assertTrue(
            model.contains(
                modelIri,
                core("modelConformsToMetamodel"),
                vf.createIRI("https://meta.linked.archi/leanix/metamodel#LeanIXv4"),
            ),
            "the individual the published manifest actually declares",
        )
        assertTrue(model.contains(modelIri, vf.createIRI(schema, "name"), vf.createLiteral("acme")))
        assertEquals(
            setOf("BusinessCapability", "Application", "Interface", "ITComponent", "Platform"),
            model.filter(modelIri, vf.createIRI(dct, "type"), null).objects()
                .map { it.stringValue() }.toSet(),
            "which types were pulled, so an absent type is not read as an empty workspace",
        )
    }

    @Test
    fun `a type mapping repoints element and relationship classes`() {
        val model = convert(
            typeMapping = TypeMapping(
                elements = mapOf("Application" to "https://example.org/am#ApplicationComponent"),
                relationships = mapOf("relApplicationToITComponent" to "https://example.org/am#Serving"),
            ),
        )

        assertTrue(
            model.contains(element(app1), RDF.TYPE, vf.createIRI("https://example.org/am#ApplicationComponent")),
        )
        assertFalse(
            model.contains(element(app1), RDF.TYPE, lmm("Application")),
            "the mapping replaces the published class rather than adding to it",
        )
        assertTrue(
            model.contains(element(app1), RDF.TYPE, lmm("FactSheet")),
            "but lmm:FactSheet stays, so the naming shape still applies",
        )
        assertTrue(model.contains(null, RDF.TYPE, vf.createIRI("https://example.org/am#Serving")))
    }

    @Test
    fun `the converter satisfies the contract it is answerable for`() {
        val issues = ConversionVerifier.checkOwnContract(convert())
        assertTrue(issues.isEmpty(), "structural issues: $issues")
    }

    @Test
    fun `converting the same export twice produces the same triples`() {
        fun identityStatements(model: Model) =
            model.filter { it.subject is IRI && it.`object` is IRI }.map { it.toString() }.sorted()

        val first = identityStatements(convert())
        val second = identityStatements(convert())

        assertTrue(first.isNotEmpty())
        assertEquals(first, second)
    }
}
