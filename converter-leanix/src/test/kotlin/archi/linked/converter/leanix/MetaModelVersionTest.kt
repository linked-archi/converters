package archi.linked.converter.leanix

import archi.linked.converter.core.Conformance
import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Which published meta model a run targets, and what changes when it is v3.
 *
 * Both LeanIX meta models are live and both are published, so the version is an input rather than an
 * assumption. What the tests pin down is that choosing v3 changes three things together — the class
 * namespace, the metamodel a model conforms to, and whether relationships reach a class at all — and that
 * pointing the converter at the wrong one produces a message naming the right one rather than a pile of
 * "unknown type" warnings.
 */
class MetaModelVersionTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val modelId = "leanix-acme"
    private val lmm = LeanIxVocabulary.NS
    private val lmm3 = LeanIxVocabulary.NS_V3
    private val core = "https://meta.linked.archi/core#"
    private val dctType = vf.createIRI("http://purl.org/dc/terms/type")

    /**
     * A workspace still on v3: a `UserGroup` and a `Project`, the types v4 replaced, plus the pair of
     * records LeanIX writes for one application-to-IT-component edge.
     */
    private fun v3Export(): File = File.createTempFile("leanix-v3", ".json").apply {
        writeText(
            """
            {
              "leanixExport": "v1",
              "factSheetTypes": ["Application", "UserGroup", "Project", "ITComponent", "TechPlatform"],
              "factSheets": [
                { "id": "app-1", "type": "Application", "displayName": "Payments",
                  "status": "ACTIVE", "completion": 0.83,
                  "lifecycle": { "current": "active", "phases": [] },
                  "tags": [ { "name": "Cloud", "group": "Hosting" } ],
                  "relations": [
                    { "id": "r1", "type": "relApplicationToITComponent",
                      "targetId": "itc-1", "targetType": "ITComponent" },
                    { "id": "r2", "type": "relApplicationToOwningUserGroup",
                      "targetId": "ug-1", "targetType": "UserGroup" }
                  ] },
                { "id": "itc-1", "type": "ITComponent", "displayName": "PostgreSQL 16",
                  "relations": [
                    { "id": "r3", "type": "relITComponentToApplication",
                      "targetId": "app-1", "targetType": "Application" }
                  ] },
                { "id": "ug-1", "type": "UserGroup", "displayName": "Finance Users" },
                { "id": "prj-1", "type": "Project", "displayName": "CRM Replacement 2025" },
                { "id": "tp-1", "type": "TechPlatform", "displayName": "Integration Platform" }
              ]
            }
            """.trimIndent(),
        )
        deleteOnExit()
    }

    /** One fact sheet of a type only v4 declares. */
    private fun v4Export(): File = File.createTempFile("leanix-v4", ".json").apply {
        writeText(
            """
            {
              "leanixExport": "v1",
              "factSheets": [
                { "id": "org-1", "type": "Organization", "displayName": "Finance" }
              ]
            }
            """.trimIndent(),
        )
        deleteOnExit()
    }

    private fun convert(
        file: File,
        metaModel: LeanIxMetaModel,
        typeMapping: TypeMapping = TypeMapping.EMPTY,
        report: (String) -> Unit = {},
    ): Model = LinkedArchiEmitter(report).emit(
        LeanIxExportParser().parse(file, modelId),
        ConversionOptions(
            inputFile = file, baseIri = base, modelId = modelId,
            metaModel = metaModel, typeMapping = typeMapping,
            emitDirectRelTriples = true,
        ),
    )

    private fun element(id: String): IRI = vf.createIRI("${base}leanix/$modelId/element/$id")
    private fun modelIri(): IRI = vf.createIRI("${base}leanix/$modelId/model")
    private fun lmm(local: String): IRI = vf.createIRI(lmm, local)
    private fun lmm3(local: String): IRI = vf.createIRI(lmm3, local)
    private fun core(local: String): IRI = vf.createIRI(core, local)

    // ── The version is an input ─────────────────────────────────────────────────

    @Test
    fun `v4 is the default, because a workspace made in the last few years says nothing about it`() {
        assertEquals(LeanIxMetaModel.V4, LeanIxMetaModel.DEFAULT)
        assertEquals(LeanIxMetaModel.DEFAULT, ConversionOptions(File("x"), base, modelId).metaModel)
    }

    @Test
    fun `a token is read the way a pipeline variable is likely to carry it`() {
        assertEquals(LeanIxMetaModel.V4, LeanIxMetaModel.fromToken("v4"))
        assertEquals(LeanIxMetaModel.V4, LeanIxMetaModel.fromToken("V4"))
        assertEquals(LeanIxMetaModel.V4, LeanIxMetaModel.fromToken(" 4 "))
        assertEquals(LeanIxMetaModel.V3, LeanIxMetaModel.fromToken("v3"))
        assertEquals(LeanIxMetaModel.V3, LeanIxMetaModel.fromToken("3"))
        // Not silently defaulted: a typo in a pipeline should stop the run, not convert against v4.
        assertNull(LeanIxMetaModel.fromToken("v5"))
        assertNull(LeanIxMetaModel.fromToken("latest"))
    }

    // ── What v3 changes ─────────────────────────────────────────────────────────

    @Test
    fun `a v3 run conforms to the v3 metamodel, not to v4`() {
        val model = convert(v3Export(), LeanIxMetaModel.V3)

        assertTrue(
            model.contains(
                modelIri(), core("modelConformsToMetamodel"),
                vf.createIRI(Conformance.Metamodels.LEANIX_V3),
            ),
            "lmm3mm:LeanIXv3 exists precisely so v3-shaped data has something true to point at",
        )
        assertFalse(
            model.contains(
                modelIri(), core("modelConformsToMetamodel"),
                vf.createIRI(Conformance.Metamodels.LEANIX),
            ),
            "claiming v4 for a workspace with UserGroup and Project fact sheets is simply false",
        )
    }

    @Test
    fun `v3 fact sheets are typed in the v3 namespace, root included`() {
        val model = convert(v3Export(), LeanIxMetaModel.V3)

        assertTrue(model.contains(element("app-1"), RDF.TYPE, lmm3("Application")))
        assertTrue(model.contains(element("ug-1"), RDF.TYPE, lmm3("UserGroup")))
        assertTrue(model.contains(element("prj-1"), RDF.TYPE, lmm3("Project")))
        assertTrue(model.contains(element("tp-1"), RDF.TYPE, lmm3("TechPlatform")))

        // The root, which is what LeanIXFactSheetLabelShape targets — it names lmm3:FactSheet as well as
        // lmm:FactSheet, which is what makes a v3 export a supported input rather than an archived one.
        assertTrue(model.contains(element("app-1"), RDF.TYPE, lmm3("FactSheet")))
        assertFalse(
            model.contains(element("app-1"), RDF.TYPE, lmm("FactSheet")),
            "one root, in the namespace of the meta model in force",
        )
        assertFalse(model.contains(element("app-1"), RDF.TYPE, lmm("Application")))
    }

    @Test
    fun `the v3 class namespace is declared, so the output reads as v3`() {
        val model = convert(v3Export(), LeanIxMetaModel.V3)
        val prefixes = model.namespaces.associate { it.prefix to it.name }

        assertEquals(lmm3, prefixes[LeanIxVocabulary.PREFIX_V3])
        // lmm: stays too: the attribute terms are v4's whichever meta model the classes come from.
        assertEquals(lmm, prefixes[LeanIxVocabulary.PREFIX])
    }

    @Test
    fun `a v3 run emits no LeanIX relationship class, because v3 publishes none`() {
        val reported = mutableListOf<String>()
        val model = convert(v3Export(), LeanIxMetaModel.V3, report = { reported += it })

        val relationships = model.filter(null, RDF.TYPE, core("QualifiedRelationship")).subjects()
        assertTrue(relationships.isNotEmpty(), "the edges are still emitted")

        for (relationship in relationships) {
            val types = model.filter(relationship, RDF.TYPE, null).objects()
                .filterIsInstance<IRI>()
                .filter { it.namespace == lmm || it.namespace == lmm3 }
            assertTrue(
                types.isEmpty(),
                "borrowing lmm:Uses here would be a validation violation, not a richer graph: " +
                    "its endpoint shape wants an lmm:Application at the source and this one is an " +
                    "lmm3:Application. Got $types on $relationship",
            )
            assertTrue(
                model.filter(null, core("hasQualifiedRelationship"), relationship).isNotEmpty(),
                "so the generic route in is what carries it",
            )
        }
        assertEquals(
            1,
            reported.count { it.contains("Meta Model v3 publishes no relationships") },
            "said once for the run, not once per relation name: $reported",
        )
    }

    @Test
    fun `the two records LeanIX writes per edge still collapse to one relationship under v3`() {
        val model = convert(v3Export(), LeanIxMetaModel.V3)

        // relApplicationToITComponent and relITComponentToApplication are one edge. The v4 table is used
        // as a de-duplication and direction oracle whatever the meta model — it asserts nothing, and
        // ignoring it would double the edge.
        val betweenAppAndItc = model
            .filter(null, core("source"), element("app-1")).subjects()
            .filter { model.contains(it, core("target"), element("itc-1")) }
        assertEquals(1, betweenAppAndItc.size, "one relationship, not one per record: $betweenAppAndItc")

        val relationship = betweenAppAndItc.single()
        val declared = model.filter(relationship, dctType, null).objects().map { it.stringValue() }.toSet()
        assertEquals(
            setOf("relApplicationToITComponent", "relITComponentToApplication"),
            declared,
            "both field names survive on dct:type, since that is all a v3 workspace has to say what it is",
        )
    }

    @Test
    fun `no direct predicate is invented for a v3 relationship`() {
        val model = convert(v3Export(), LeanIxMetaModel.V3)

        // --emit-direct-rel-triples is on. Under v4 this would be app-1 lmm:uses itc-1; under v3 there
        // is no published predicate, so there is none to emit.
        assertFalse(model.contains(element("app-1"), lmm("uses"), element("itc-1")))
        assertTrue(
            model.filter(element("app-1"), null, element("itc-1")).isEmpty(),
            "and none in lmm3: either — v3 declares no properties at all",
        )
    }

    @Test
    fun `the hierarchy taxonomy is unaffected, because skos_broader is not a LeanIX term`() {
        val file = File.createTempFile("leanix-v3-hierarchy", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "ug-1", "type": "UserGroup", "displayName": "Finance",
                      "relations": [
                        { "id": "h1", "type": "relToChild", "targetId": "ug-2", "targetType": "UserGroup" }
                      ] },
                    { "id": "ug-2", "type": "UserGroup", "displayName": "Finance Germany" }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }
        val model = convert(file, LeanIxMetaModel.V3)

        assertTrue(
            model.contains(element("ug-2"), SKOS.BROADER, element("ug-1")),
            "the parent-child taxonomy is a SKOS statement, so it says the same thing in either version",
        )
    }

    @Test
    fun `attributes still land on the published lmm terms under v3`() {
        val model = convert(v3Export(), LeanIxMetaModel.V3)

        // Status, completion, lifecycle and tags are platform features rather than meta model versions, and
        // lmm: is the only place they are declared. arch:domainIncludes does not entail a type, so this does
        // not quietly make the fact sheet a v4 one — which the type assertions above already checked.
        assertTrue(model.contains(element("app-1"), lmm("factSheetStatus"), lmm("StatusActive")))
        assertTrue(model.filter(element("app-1"), lmm("completion"), null).isNotEmpty())
        assertTrue(model.filter(element("app-1"), lmm("hasTag"), null).isNotEmpty())
        assertTrue(
            model.contains(
                element("app-1"),
                vf.createIRI(LeanIxVocabulary.NS_ARCH_PROCESSES, "atLifecycleStage"),
                vf.createIRI(LeanIxVocabulary.NS_ARCH_PROCESSES, "Active"),
            ),
        )
    }

    // ── Pointing it at the wrong version ────────────────────────────────────────

    @Test
    fun `a v3 export converted as v4 is told which version it belongs to`() {
        val reported = mutableListOf<String>()
        convert(v3Export(), LeanIxMetaModel.V4, report = { reported += it })

        val userGroup = reported.single { it.contains("'UserGroup'") }
        assertTrue(
            userGroup.contains("--meta-model v3"),
            "a v3 type under v4 is the wrong version, not a custom type, and a --type-mapping entry " +
                "would be the wrong fix to reach for: $userGroup",
        )
        assertFalse(
            userGroup.contains("--type-mapping"),
            "so the mapping remedy is not offered: $userGroup",
        )
        assertTrue(reported.any { it.contains("'Project'") && it.contains("--meta-model v3") })
        assertTrue(reported.any { it.contains("'TechPlatform'") && it.contains("--meta-model v3") })
    }

    @Test
    fun `a v4 export converted as v3 is told the same, the other way round`() {
        val reported = mutableListOf<String>()
        convert(v4Export(), LeanIxMetaModel.V3, report = { reported += it })

        val organization = reported.single { it.contains("'Organization'") }
        assertTrue(organization.contains("--meta-model v4"), organization)
        assertTrue(
            organization.contains("lmm3:FactSheet only"),
            "and says what it settled for, in the prefix of the version that is in force: $organization",
        )
    }

    @Test
    fun `a genuinely custom type is still offered the mapping remedy`() {
        val file = File.createTempFile("leanix-custom", ".json").apply {
            writeText(
                """
                {
                  "leanixExport": "v1",
                  "factSheets": [
                    { "id": "x-1", "type": "CostCentre", "displayName": "CC-4711" }
                  ]
                }
                """.trimIndent(),
            )
            deleteOnExit()
        }
        val reported = mutableListOf<String>()
        convert(file, LeanIxMetaModel.V3, report = { reported += it })

        val message = reported.single { it.contains("'CostCentre'") }
        assertTrue(message.contains("--type-mapping"), message)
        assertFalse(message.contains("--meta-model"), "it is in neither version's class list: $message")
    }

    // ── The escape hatch still works ────────────────────────────────────────────

    @Test
    fun `a type mapping wins over the meta model, so a v3 workspace can point anywhere it likes`() {
        val mapping = File.createTempFile("leanix-mapping", ".yml").apply {
            writeText(
                """
                elements:
                  UserGroup: https://meta.linked.archi/leanix/onto#Organization
                relationships:
                  Uses: https://example.org/vocab#Uses
                """.trimIndent(),
            )
            deleteOnExit()
        }
        val model = convert(v3Export(), LeanIxMetaModel.V3, TypeMapping.loadOrEmpty(mapping))

        assertTrue(
            model.contains(element("ug-1"), RDF.TYPE, lmm("Organization")),
            "a workspace mid-migration can name the v4 class for a type it has already reworked",
        )
        assertTrue(
            model.contains(element("ug-1"), RDF.TYPE, lmm3("FactSheet")),
            "and the v3 root stays, since that is still what the export is",
        )

        val requiring = model
            .filter(null, core("source"), element("app-1")).subjects()
            .single { model.contains(it, core("target"), element("itc-1")) }
        assertTrue(
            model.contains(requiring, RDF.TYPE, vf.createIRI("https://example.org/vocab#Uses")),
            "and a relation reaches a class it was pointed at, which is the only way it can under v3",
        )
    }
}
