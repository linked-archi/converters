package archi.linked.converter.leanix

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Stakeholders and ownership, from LeanIX subscriptions.
 *
 * The ontology invites this explicitly — `lmm:subscriber` ranges over `arch:Stakeholder`, and `lmm:Accountable`
 * is named "the natural source for arch:conceptOwner". What the tests pin down is the part that is this
 * converter's decision rather than the ontology's: one resource per person, only the accountable one owns, and
 * none of it happens unless asked for.
 */
class StakeholderTest {

    private val vf = SimpleValueFactory.getInstance()
    private val base = "https://example.org/la/"
    private val modelId = "leanix-acme"
    private val lmm = LeanIxVocabulary.NS
    private val core = "https://meta.linked.archi/core#"

    /** Two fact sheets sharing one accountable subscriber, plus a responsible one and a role-only entry. */
    private fun export(): File = File.createTempFile("leanix-subscriptions", ".json").apply {
        writeText(
            """
            {
              "leanixExport": "v1",
              "factSheets": [
                { "id": "app-1", "type": "Application", "displayName": "Payments",
                  "subscriptions": [
                    { "email": "Accountable@example.org", "type": "ACCOUNTABLE", "roles": ["Application Owner"] },
                    { "email": "responsible@example.org", "type": "RESPONSIBLE", "roles": ["Technical Lead"] }
                  ] },
                { "id": "app-2", "type": "Application", "displayName": "Ledger",
                  "subscriptions": [
                    { "email": "accountable@example.org", "type": "ACCOUNTABLE", "roles": [] },
                    { "type": "OBSERVER", "roles": ["Auditor"] }
                  ] }
              ]
            }
            """.trimIndent(),
        )
        deleteOnExit()
    }

    private fun convert(emitStakeholders: Boolean, report: (String) -> Unit = {}): Model {
        val file = export()
        return LinkedArchiEmitter(report).emit(
            LeanIxExportParser().parse(file, modelId),
            ConversionOptions(
                inputFile = file, baseIri = base, modelId = modelId, emitStakeholders = emitStakeholders,
            ),
        )
    }

    private fun element(id: String): IRI = vf.createIRI("${base}leanix/$modelId/element/$id")
    private fun lmm(local: String): IRI = vf.createIRI(lmm, local)
    private fun core(local: String): IRI = vf.createIRI(core, local)

    @Test
    fun `nothing about people is emitted unless asked for`() {
        val model = convert(emitStakeholders = false)

        assertTrue(model.filter(null, RDF.TYPE, core("Stakeholder")).isEmpty())
        assertTrue(model.filter(null, core("conceptOwner"), null).isEmpty())
        assertTrue(model.filter(null, lmm("subscriber"), null).isEmpty())
        // The email is still there, because it is what the workspace holds and the shapes accept it as the
        // identification a subscription needs.
        assertTrue(
            model.contains(null, lmm("subscriberEmail"), vf.createLiteral("Accountable@example.org")),
        )
    }

    @Test
    fun `one resource per person, however the address was capitalised`() {
        val model = convert(emitStakeholders = true)

        val stakeholders = model.filter(null, RDF.TYPE, core("Stakeholder")).subjects()
        assertEquals(
            2,
            stakeholders.size,
            "two distinct people across three identified subscriptions: $stakeholders",
        )

        // The accountable subscriber appears as Accountable@ on one fact sheet and accountable@ on the
        // other. Two IRIs would defeat the point of minting them.
        val accountable = vf.createIRI("${base}leanix/$modelId/stakeholder/accountable-example.org")
        assertTrue(accountable in stakeholders)
        assertTrue(model.contains(accountable, SKOS.NOTATION, vf.createLiteral("accountable@example.org")))
        assertTrue(model.contains(accountable, vf.createIRI("https://schema.org/email"), null))
        assertTrue(
            model.filter(accountable, SKOS.PREF_LABEL, null).objects().isNotEmpty(),
            "a stakeholder carries a label, so it reads as something in a browser",
        )
    }

    @Test
    fun `only the accountable subscriber owns the fact sheet`() {
        val model = convert(emitStakeholders = true)
        val accountable = vf.createIRI("${base}leanix/$modelId/stakeholder/accountable-example.org")
        val responsible = vf.createIRI("${base}leanix/$modelId/stakeholder/responsible-example.org")

        // The accountable subscriber is accountable for both, so it owns both.
        assertTrue(model.contains(element("app-1"), core("conceptOwner"), accountable))
        assertTrue(model.contains(element("app-2"), core("conceptOwner"), accountable))
        // The responsible one keeps the data accurate rather than answering for the thing.
        assertFalse(model.contains(element("app-1"), core("conceptOwner"), responsible))
        assertTrue(
            model.contains(null, lmm("subscriber"), responsible),
            "but it is still the subscriber of its own subscription",
        )

        assertEquals(
            2,
            model.filter(null, core("conceptOwner"), null).size,
            "one owner per fact sheet, not one per subscription",
        )
    }

    @Test
    fun `a subscription with no email gets no stakeholder, and says so once`() {
        val reported = mutableListOf<String>()
        val model = convert(emitStakeholders = true, report = { reported += it })

        // The observer on app-2 has a role but no address, so there is nothing to identify a person by.
        val observerSubscriptions = model
            .filter(null, lmm("subscriptionType"), lmm("Observer"))
            .subjects()
        assertEquals(1, observerSubscriptions.size)
        assertTrue(
            model.filter(observerSubscriptions.single(), lmm("subscriber"), null).isEmpty(),
            "no subscriber resource without an identity to mint one from",
        )
        assertTrue(
            model.contains(observerSubscriptions.single(), lmm("subscriptionRole"), vf.createLiteral("Auditor")),
            "the subscription still stands on its roles",
        )
        assertEquals(
            1,
            reported.count { it.contains("no email") },
            "reported once for the run, not once per subscription: $reported",
        )
    }

    @Test
    fun `a stakeholder is not a fact sheet, so the LeanIX naming shape does not target it`() {
        val model = convert(emitStakeholders = true)
        val accountable = vf.createIRI("${base}leanix/$modelId/stakeholder/accountable-example.org")

        assertFalse(
            model.contains(accountable, RDF.TYPE, lmm("FactSheet")),
            "a person is not a fact sheet — typing them as one would put them in fact sheet counts",
        )
        assertFalse(model.contains(accountable, RDF.TYPE, lmm("Application")))
    }
}
