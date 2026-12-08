package archi.linked.converter.backstage

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * [BackstageEntityRef] reads the reference forms Backstage allows and turns each into the one triplet
 * it names — and into the one IRI path that triplet mints.
 *
 * @see <a href="https://backstage.io/docs/features/software-catalog/references">Backstage — entity
 *      references</a>
 */
class BackstageEntityRefTest {

    @Test
    fun `a bare name takes the field's kind and the referring entity's namespace`() {
        val ref = BackstageEntityRef.parse("team-payments", defaultKind = "Group")!!
        assertEquals("Group:default/team-payments", ref.ref)
        assertEquals("group/default/team-payments", ref.elementPath)
    }

    @Test
    fun `an omitted namespace comes from the referring entity, not a hardcoded default`() {
        val ref = BackstageEntityRef.parse("team-payments", defaultKind = "Group", defaultNamespace = "payments")!!
        assertEquals("group/payments/team-payments", ref.elementPath)
    }

    @Test
    fun `every way of writing one reference mints one path`() {
        val forms = listOf(
            BackstageEntityRef.parse("payment-db", defaultKind = "Resource"),
            BackstageEntityRef.parse("default/payment-db", defaultKind = "Resource"),
            BackstageEntityRef.parse("Resource:payment-db", defaultKind = "Component"),
            BackstageEntityRef.parse("resource:default/payment-db", defaultKind = "Component"),
            BackstageEntityRef.parse("RESOURCE:DEFAULT/payment-db", defaultKind = "Component"),
        )
        assertTrue(forms.all { it != null })
        assertEquals(
            setOf("resource/default/payment-db"),
            forms.map { it!!.elementPath }.toSet(),
            "the casing an author typed is not part of what a reference means",
        )
    }

    @Test
    fun `the kind is part of the path, because a name is unique only within a kind`() {
        val component = BackstageEntityRef("Component", "default", "payments-service")
        val api = BackstageEntityRef("API", "default", "payments-service")
        assertNotEquals(component.elementPath, api.elementPath)
        assertEquals("component/default/payments-service", component.elementPath)
        assertEquals("api/default/payments-service", api.elementPath)
    }

    @Test
    fun `a path splits back into the reference it was minted from`() {
        // Neither ':' nor '/' is legal in a kind, a namespace or a name, so three segments are
        // unambiguous even for a name carrying the '-', '_' and '.' Backstage allows.
        val ref = BackstageEntityRef("Component", "default", "order.service_v2-beta")
        val parts = ref.elementPath.split('/')
        assertEquals(listOf("component", "default", "order.service_v2-beta"), parts)
    }

    @Test
    fun `a name containing a colon keeps it, since only the first colon separates the kind`() {
        val ref = BackstageEntityRef.parse("component:default/odd:name", defaultKind = "Component")!!
        assertEquals("odd:name", ref.name)
    }

    @Test
    fun `an empty or incomplete reference is refused rather than guessed at`() {
        assertNull(BackstageEntityRef.parse("", defaultKind = "Group"))
        assertNull(BackstageEntityRef.parse("   ", defaultKind = "Group"))
        assertNull(BackstageEntityRef.parse(":default/name", defaultKind = "Group"))
        assertNull(BackstageEntityRef.parse("component:/name", defaultKind = "Group"))
        assertNull(BackstageEntityRef.parse("component:default/", defaultKind = "Group"))
    }

    @Test
    fun `an entity mints the same path as a reference naming it`() {
        val entity = BackstageEntity(kind = "Component", name = "payment-api", namespace = "default", title = null,
            description = null, type = null, lifecycle = null, owner = null, system = null, domain = null)
        val reference = BackstageEntityRef.parse("component:default/payment-api", defaultKind = "Resource")!!
        assertEquals(BackstageEntityRef.of(entity).elementPath, reference.elementPath)
        assertEquals(BackstageEntityRef.of(entity).key, reference.key)
    }
}
