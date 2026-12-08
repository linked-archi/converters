package archi.linked.leanix.pull

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Reading a workspace's own schema, from a captured introspection response.
 *
 * The fixture is shaped to include the things that trip a naive reader: a type that does not implement the
 * fact sheet interface, one of introspection's own `__`-prefixed types that does, wrapped scalar types
 * (`ID!`, `[String]`), object-valued fields that need a sub-selection, and a relation field a tenant added.
 *
 * `Application` declares `category` and the other two do not, which is the real shape of this: whether a type
 * has a subtype field at all is a per-workspace fact, and Application's subtypes are optional upstream.
 */
class SchemaIntrospectionTest {

    private fun response(): JsonObject {
        val url = javaClass.classLoader.getResource("introspection-response.json")
        assertNotNull(url, "introspection-response.json should be on the test classpath")
        return Gson().fromJson(File(url.toURI()).readText(), JsonObject::class.java)
    }

    private fun types() = SchemaIntrospection.factSheetTypes(response())

    @Test
    fun `only object types implementing the fact sheet interface count`() {
        val names = types().map { it.name }
        assertEquals(listOf("Application", "BusinessCapability", "ProductFamily"), names)
        assertFalse("Tag" in names, "Tag does not implement BaseFactSheet")
        assertFalse(
            names.any { it.startsWith("__") },
            "introspection's own types are excluded even when the fixture makes one implement the interface",
        )
    }

    @Test
    fun `a tenant's own type and relation are found, which is the point`() {
        // The built-in configuration knows nothing about ProductFamily. Introspection is how it is found.
        val custom = types().single { it.name == "ProductFamily" }
        assertEquals(listOf("relProductFamilyToApplication"), custom.relationFields)
        assertEquals(listOf("id", "strategicImportance"), custom.scalarFields)
    }

    @Test
    fun `relation fields are separated from scalar fields`() {
        val application = types().single { it.name == "Application" }

        assertEquals(
            listOf(
                "relApplicationToBusinessCapability",
                "relApplicationToITComponent",
                "relApplicationToOwningTeam",
                "relToChild",
                "relToParent",
            ),
            application.relationFields,
            "sorted, and including the hierarchy pair",
        )
        assertTrue(
            "relApplicationToOwningTeam" in application.relationFields,
            "a relation the documented metamodel does not have is exactly what this is for",
        )
    }

    @Test
    fun `wrapped scalars are scalars, and object-valued fields are not`() {
        val application = types().single { it.name == "Application" }

        // id is ID!, alternatives is [String] — both requestable as a bare name.
        assertTrue("id" in application.scalarFields)
        assertTrue("alternatives" in application.scalarFields)
        assertTrue("functionalSuitability" in application.scalarFields, "an enum is requestable too")
        // completion is an object: requesting it bare would be an invalid query, so it is not offered as a
        // scalar field. The pull has its own `completion: true` switch for it.
        assertFalse("completion" in application.scalarFields)
        assertFalse("lifecycle" in application.scalarFields)
    }

    @Test
    fun `a lifecycle field is reported as such`() {
        assertTrue(types().single { it.name == "Application" }.hasLifecycle)
        assertFalse(types().single { it.name == "BusinessCapability" }.hasLifecycle)
    }

    @Test
    fun `a subtype field is found from the schema rather than assumed`() {
        // The whole reason this is introspected: Application's subtypes are optional upstream and off by
        // default, so whether the field is there is a per-workspace fact rather than something to hardcode.
        assertEquals("category", types().single { it.name == "Application" }.subTypeField)
        assertNull(types().single { it.name == "BusinessCapability" }.subTypeField)
        assertNull(types().single { it.name == "ProductFamily" }.subTypeField)
    }

    @Test
    fun `a response with no schema is refused rather than read as empty`() {
        val failure = runCatching {
            SchemaIntrospection.factSheetTypes(Gson().fromJson("""{"nope": true}""", JsonObject::class.java))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("introspection"), "the message says what it looked for")
    }

    // ── Generated configuration ─────────────────────────────────────────────────

    private fun tempDir(): File =
        Files.createTempDirectory("leanix-introspect").toFile().apply { deleteOnExit() }

    @Test
    fun `the generated configuration is valid input to the pull`() {
        val file = File(tempDir(), "leanix-pull.yml")
        assertTrue(ConfigWriter.writeIfAbsent(file, types(), workspace = "acme"))

        // The real assertion: what was written parses back as a configuration the pull can use.
        val config = PullConfig.loadOrDefaults(file).validated()
        assertEquals(
            listOf("Application", "BusinessCapability", "ProductFamily"),
            config.types.map { it.name },
        )
        val application = config.types.single { it.name == "Application" }
        assertTrue(application.lifecycle)
        assertTrue("relApplicationToOwningTeam" in application.relations)
        assertTrue(
            application.fields.isEmpty(),
            "no scalar field is selected: requesting every one would pull data nobody chose",
        )
        assertTrue(
            file.readText().contains("# available: alternatives, functionalSuitability"),
            "the available fields are offered as a comment, so choosing is deleting a '#'",
        )
        assertFalse(
            file.readText().contains("# available: alternatives, displayName"),
            "a field already requested at base level is not offered again as a choice",
        )
        // The one scalar the writer selects rather than merely offers. Leaving it out would flatten every
        // subtype in the workspace into its parent type, which is a different order of loss from leaving an
        // attribute behind — and offering it under `# available:` too would invite asking for the same value
        // twice, once as a type and once as an opaque string.
        assertEquals("category", application.subTypeField)
        assertTrue(file.readText().contains("    subType: category"))
        assertFalse(
            file.readText().contains("category, functionalSuitability"),
            "the subtype field is not also offered as a choosable field",
        )
        assertNull(
            config.types.single { it.name == "BusinessCapability" }.subTypeField,
            "a type whose schema has no such field gets no subType: line, and so no failing query",
        )
    }

    @Test
    fun `a query built from the generated configuration includes the tenant's own relation`() {
        val file = File(tempDir(), "leanix-pull.yml")
        ConfigWriter.writeIfAbsent(file, types(), workspace = "acme")
        val config = PullConfig.loadOrDefaults(file).validated()

        val query = FactSheetQuery.of(config, config.types.single { it.name == "ProductFamily" })
        assertTrue(query.contains("... on ProductFamily {"))
        assertTrue(query.contains("relProductFamilyToApplication"))
    }

    @Test
    fun `writing can be narrowed to chosen types, and refuses a type the schema lacks`() {
        val dir = tempDir()
        val file = File(dir, "narrow.yml")
        ConfigWriter.writeIfAbsent(file, types(), workspace = "acme", selected = listOf("Application"))
        val config = PullConfig.loadOrDefaults(file)
        assertEquals(listOf("Application"), config.types.map { it.name })

        val failure = runCatching {
            ConfigWriter.writeIfAbsent(File(dir, "bad.yml"), types(), "acme", listOf("Nonexistent"))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure.message!!.contains("Application"), "the message lists what the schema does have")
    }

    @Test
    fun `an existing configuration is never overwritten`() {
        val file = File(tempDir(), "leanix-pull.yml").apply { writeText("# hand-edited\n") }
        assertFalse(ConfigWriter.writeIfAbsent(file, types(), workspace = "acme"))
        assertEquals("# hand-edited\n", file.readText())
    }
}
