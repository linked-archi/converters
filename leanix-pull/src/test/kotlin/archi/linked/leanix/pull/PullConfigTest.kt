package archi.linked.leanix.pull

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PullConfigTest {

    private fun configFile(yaml: String): File =
        File.createTempFile("leanix-pull", ".yml").apply {
            writeText(yaml.trimIndent())
            deleteOnExit()
        }

    @Test
    fun `the built-in configuration covers the types an architecture graph starts from`() {
        val names = PullConfig.DEFAULTS.types.map { it.name }
        assertEquals(
            listOf("BusinessCapability", "Application", "Interface", "ITComponent"),
            names,
        )
    }

    @Test
    fun `selecting types narrows the configuration and keeps the order asked for`() {
        val config = PullConfig.DEFAULTS.onlyTypes(listOf("Interface", "Application")).validated()
        assertEquals(listOf("Interface", "Application"), config.types.map { it.name })
        assertTrue(
            config.types.first { it.name == "Application" }.relations.isNotEmpty(),
            "a narrowed type keeps the fields and relations the configuration gave it",
        )
    }

    @Test
    fun `a type nobody configured is still pullable, with the base fields alone`() {
        // A workspace with a custom type should not need a configuration file just to be tried.
        val config = PullConfig.DEFAULTS.onlyTypes(listOf("CustomFactSheetType")).validated()
        val type = config.types.single()
        assertEquals("CustomFactSheetType", type.name)
        assertTrue(type.fields.isEmpty())
        assertTrue(type.relations.isEmpty())
    }

    @Test
    fun `no type selected is refused, with the option that fixes it`() {
        val failure = runCatching { PullConfig(types = emptyList()).validated() }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("--type"))
    }

    @Test
    fun `a page size beyond the documented maximum is refused`() {
        val failure = runCatching {
            PullConfig.DEFAULTS.copy(pageSize = 5000).validated()
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("15,000"), "the message says where the limit comes from")
    }

    @Test
    fun `a name that is not a fact sheet type is refused`() {
        val failure = runCatching {
            PullConfig.DEFAULTS.onlyTypes(listOf("not a type")).validated()
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun `a configuration file replaces the defaults it names`() {
        val config = PullConfig.loadOrDefaults(
            configFile(
                """
                pageSize: 250
                tags: false
                types:
                  - name: Application
                    fields: [customField]
                    lifecycle: true
                    relations: [relApplicationToTeam]
                """,
            ),
        ).validated()

        assertEquals(250, config.pageSize)
        assertFalse(config.tags)
        val type = config.types.single()
        assertEquals("Application", type.name)
        assertEquals(listOf("customField"), type.fields)
        assertEquals(listOf("relApplicationToTeam"), type.relations)
        assertTrue(type.lifecycle)
    }

    @Test
    fun `an explicitly empty types list pulls nothing rather than silently defaulting`() {
        // Substituting four types for a file that deliberately lists none would pull data nobody chose.
        val config = PullConfig.loadOrDefaults(configFile("types: []"))
        assertTrue(config.types.isEmpty())
        assertTrue(runCatching { config.validated() }.isFailure)
    }

    @Test
    fun `a file with no types at all falls back to the defaults`() {
        val config = PullConfig.loadOrDefaults(configFile("pageSize: 100"))
        assertEquals(PullConfig.DEFAULTS.types, config.types)
        assertEquals(100, config.pageSize)
    }

    @Test
    fun `a types entry with no name says which key is missing`() {
        val failure = runCatching {
            PullConfig.loadOrDefaults(configFile("types:\n  - fields: [a]"))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("name:"))
    }

    // ── Subtypes ────────────────────────────────────────────────────────────────

    @Test
    fun `the defaults claim a subtype field for ITComponent only`() {
        val itComponent = PullConfig.DEFAULTS.types.single { it.name == "ITComponent" }

        // ITComponent's software / hardware / service are in the standard metamodel, so the field is known
        // to be there. Application's three subtypes are optional upstream and off by default, so claiming
        // `category` on it would risk failing the whole Application query for a workspace that never added
        // them — an expensive guess to bake into a default.
        assertEquals("category", itComponent.subTypeField)
        assertTrue(
            PullConfig.DEFAULTS.types.filter { it.name != "ITComponent" }.all { it.subTypeField == null },
        )
        // And it is no longer requested as an ordinary field: `category` was never an attribute, it is the
        // subtype, and as a field it reached the graph as a string nobody could query.
        assertFalse("category" in itComponent.fields)
    }

    @Test
    fun `subType names the field, and true is shorthand for the conventional one`() {
        val config = PullConfig.loadOrDefaults(
            configFile(
                """
                types:
                  - name: Application
                    subType: category
                  - name: ITComponent
                    subType: true
                  - name: Interface
                    subType: false
                  - name: Organization
                    subType: ourOwnCategoryField
                  - name: DataObject
                """,
            ),
        ).validated()

        fun subTypeOf(name: String) = config.types.single { it.name == name }.subTypeField

        assertEquals("category", subTypeOf("Application"))
        // `true` because it sits beside `lifecycle: true` and reads as the same kind of switch.
        assertEquals(PullConfig.DEFAULT_SUBTYPE_FIELD, subTypeOf("ITComponent"))
        assertNull(subTypeOf("Interface"), "false means none")
        assertEquals("ourOwnCategoryField", subTypeOf("Organization"), "a tenant can rename the field")
        assertNull(subTypeOf("DataObject"), "an absent key means none")
    }

    @Test
    fun `requestedFields adds the subtype field once, wherever it was named`() {
        val notListed = PullConfig.TypeSelection(
            name = "Application",
            fields = listOf("functionalSuitability"),
            subTypeField = "category",
        )
        assertEquals(listOf("functionalSuitability", "category"), notListed.requestedFields)

        val listedTwice = notListed.copy(fields = listOf("functionalSuitability", "category"))
        assertEquals(listOf("functionalSuitability", "category"), listedTwice.requestedFields)

        val none = PullConfig.TypeSelection(name = "DataObject", fields = listOf("a"))
        assertEquals(listOf("a"), none.requestedFields)
    }

    @Test
    fun `narrowing to a type keeps the subtype field it was configured with`() {
        // onlyTypes is what --type goes through, and a subtype dropped here would be silently absent from
        // the export with nothing failing to say so.
        val config = PullConfig.DEFAULTS.onlyTypes(listOf("ITComponent")).validated()
        assertEquals("category", config.types.single().subTypeField)
    }
}
