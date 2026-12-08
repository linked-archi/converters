package archi.linked.converter.backstage

import archi.linked.converter.core.TypeMapping
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.XSD
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * Custom `spec` fields — the house fields Backstage
 * [permits but advises against](https://github.com/backstage/backstage/blob/master/docs/features/software-catalog/extending-the-model.md#adding-new-fields-to-the-spec-object-of-an-existing-kind).
 *
 * They are read only where `spec-relations:` declares them, so these tests are as much about what is
 * *not* emitted — no guessed predicate, no invented `bs:` class, nothing but a report for an
 * undeclared key — as about what is.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackstageCustomSpecFieldTest {

    private val vf = SimpleValueFactory.getInstance()
    private val BS_NS = "https://meta.linked.archi/backstage/onto#"
    private val ARCH_NS = "https://meta.linked.archi/core#"
    private val VOCAB = "https://vocab.example.org/arch#"
    private val baseIri = "https://test.linked.archi/"
    private val modelId = "custom"

    private fun bs(local: String) = vf.createIRI(BS_NS, local)
    private fun arch(local: String) = vf.createIRI(ARCH_NS, local)
    private fun vocab(local: String) = vf.createIRI(VOCAB, local)

    private fun elementIri(kind: String, name: String, namespace: String = "default") =
        vf.createIRI("${baseIri}backstage/$modelId/element/$kind/$namespace/$name")

    /**
     * Declares six of the catalog's house fields and leaves `costCentre` undeclared.
     *
     * `deployedTo` and `externalRef` get a predicate but no class, so they stay direct triples.
     * `maintainedBy` and `hostedAt` get both. `runsOn` gets neither, and `nested` is declared only so
     * a nested mapping can be seen being refused.
     */
    private val typeMapping = TypeMapping(
        namespaces = mapOf("example" to "https://vocab.example.org/id/"),
        specRelations = mapOf(
            "deployedTo" to "Resource",
            "maintainedBy" to "Group",
            "hostedAt" to "Resource",
            "externalRef" to "Resource",
            "runsOn" to "Resource",
            "nested" to "Resource",
            // Declared Resource, but the catalog writes `group:` in the value.
            "escalatesTo" to "Resource",
            // Declared and never used by the catalog: must stay silent.
            "decommissionedBy" to "Group",
            // Also declared as a literal below: ambiguous.
            "bothWays" to "Resource",
        ),
        specLiterals = setOf(
            "tier", "replicas", "availability", "criticalRegion", "quotedVersion", "reviewedOn",
            "accountIds", "emptyLiteral", "bothWays",
        ),
        predicates = mapOf(
            "deployedTo" to "${VOCAB}deployedTo",
            "maintainedBy" to "${VOCAB}maintainedBy",
            "hostedAt" to "${VOCAB}hostedAt",
            "externalRef" to "${VOCAB}externalRef",
            "escalatesTo" to "${VOCAB}escalatesTo",
            "tier" to "${VOCAB}tier",
            "replicas" to "${VOCAB}replicas",
            "availability" to "${VOCAB}availability",
            "criticalRegion" to "${VOCAB}criticalRegion",
            "quotedVersion" to "${VOCAB}quotedVersion",
            "reviewedOn" to "${VOCAB}reviewedOn",
            "accountIds" to "${VOCAB}accountIds",
            "emptyLiteral" to "${VOCAB}emptyLiteral",
            "bothWays" to "${VOCAB}bothWays",
        ),
        relationships = mapOf(
            "maintainedBy" to "${VOCAB}Maintenance",
            "hostedAt" to "${VOCAB}Hosting",
        ),
    )

    /** One conversion: the graph it produced and everything it reported to the author. */
    private data class Run(val graph: Model, val messages: List<String>)

    private lateinit var file: File
    private lateinit var run: Run

    private fun convert(emitDirectRelTriples: Boolean = false): Run {
        val reported = mutableListOf<String>()
        val emitter = LinkedArchiEmitter(report = { reported += it })
        val model = BackstageParser().parse(file, modelId)
        val graph = emitter.emit(
            model,
            ConversionOptions(
                inputFile = file,
                baseIri = baseIri,
                modelId = modelId,
                typeMapping = typeMapping,
                emitDirectRelTriples = emitDirectRelTriples,
            ),
        )
        return Run(graph, reported)
    }

    /** The single relationship resource typed with [classIri]. */
    private fun relationshipOf(classIri: IRI) = run.graph.filter(null, RDF.TYPE, classIri).subjects().single()

    @BeforeAll
    fun setUp() {
        file = File(javaClass.classLoader.getResource("custom-spec-catalog.yaml")!!.toURI())
        run = convert()
    }

    // ── Reading the field ──

    @Test
    fun `a multi-valued field yields one statement per value`() {
        val source = elementIri("component", "order-service")
        assertTrue(
            run.graph.contains(source, vocab("deployedTo"), elementIri("resource", "aws-account-012345678901")),
            "first deployedTo value should reach its Resource",
        )
        assertTrue(
            run.graph.contains(source, vocab("deployedTo"), elementIri("resource", "aws-account-109876543210")),
            "second deployedTo value should reach its Resource",
        )
        assertEquals(2, run.graph.filter(source, vocab("deployedTo"), null).size, "two values, two statements")
    }

    @Test
    fun `a bare reference takes the declared default kind`() {
        // 'team-platform' carries no kind, and resolves as a Group because spec-relations said Group —
        // the part the descriptor format plays for spec.owner.
        assertTrue(
            run.graph.contains(relationshipOf(vocab("Maintenance")), arch("target"), elementIri("group", "team-platform")),
            "a bare reference should resolve against the declared default kind",
        )
    }

    @Test
    fun `a kind written into the value overrides the declared default`() {
        // 'escalatesTo' is declared with default kind Resource, and the catalog writes
        // 'group:default/team-platform'. The value wins, so the target is the Group that exists rather
        // than a Resource of that name which does not — the kind being part of the identity.
        val source = elementIri("component", "order-service")
        assertTrue(
            run.graph.contains(source, vocab("escalatesTo"), elementIri("group", "team-platform")),
            "the kind stated in the value should decide the target",
        )
        assertFalse(
            run.graph.contains(source, vocab("escalatesTo"), elementIri("resource", "team-platform")),
            "the declared default must not override a kind the value states",
        )
    }

    @Test
    fun `an absolute IRI value points outside the catalog`() {
        assertTrue(
            run.graph.contains(
                relationshipOf(vocab("Hosting")),
                arch("target"),
                vf.createIRI("https://k8s.example.com/clusters/prod"),
            ),
            "an absolute IRI should become the target as written",
        )
    }

    @Test
    fun `a CURIE value resolves against the declared namespaces`() {
        assertTrue(
            run.graph.contains(
                elementIri("component", "order-service"),
                vocab("externalRef"),
                vf.createIRI("https://vocab.example.org/id/prod-cluster"),
            ),
            "example:prod-cluster should resolve through namespaces:",
        )
    }

    @Test
    fun `an external target is slugged into the relationship id`() {
        val rel = relationshipOf(vocab("Hosting"))
        assertTrue(
            rel.stringValue().contains("k8s.example.com-clusters-prod"),
            "the relationship id should carry a readable slug of the external target, got $rel",
        )
    }

    // ── A qualified relationship only where a class is declared ──

    @Test
    fun `a field with no declared class emits no qualified relationship`() {
        val qualified = run.graph
            .filter(null, RDF.TYPE, arch("QualifiedRelationship"))
            .subjects()
            .filter { it.stringValue().contains("deployedTo") }
        assertTrue(qualified.isEmpty(), "deployedTo declares no class, so it should stay a direct triple: $qualified")
    }

    @Test
    fun `a field with a declared class emits a qualified relationship carrying it`() {
        val rel = relationshipOf(vocab("Maintenance"))
        assertTrue(
            run.graph.contains(rel, RDF.TYPE, arch("QualifiedRelationship")),
            "a declared class should produce a qualified relationship",
        )
        assertTrue(
            run.graph.contains(rel, arch("source"), elementIri("component", "order-service")),
            "and it should carry its source",
        )
    }

    @Test
    fun `no class is ever invented in the Backstage namespace`() {
        for (local in listOf("DeployedTo", "MaintainedBy", "HostedAt", "ExternalRef", "RunsOn", "Nested")) {
            assertTrue(
                run.graph.filter(null, RDF.TYPE, bs(local)).isEmpty(),
                "bs:$local must not be minted: bs: is a published namespace this converter does not own",
            )
        }
    }

    @Test
    fun `the shortcut of a qualified custom edge follows the direct-triples flag`() {
        val source = elementIri("component", "order-service")
        assertFalse(
            run.graph.contains(source, vocab("maintainedBy"), elementIri("group", "team-platform")),
            "with the flag off, a qualified custom edge should not also write the shortcut",
        )
        assertTrue(
            convert(emitDirectRelTriples = true).graph
                .contains(source, vocab("maintainedBy"), elementIri("group", "team-platform")),
            "with the flag on, the shortcut should appear",
        )
    }

    @Test
    fun `a field with no class writes its direct triple regardless of the flag`() {
        // The direct triple is the statement's only form here, so it is not a shortcut to opt into.
        assertTrue(
            run.graph.contains(
                elementIri("component", "order-service"),
                vocab("deployedTo"),
                elementIri("resource", "aws-account-012345678901"),
            ),
        )
    }

    // ── What is reported ──

    @Test
    fun `an undeclared custom field is reported and not read`() {
        assertTrue(
            run.messages.any { it.contains("costCentre") && it.contains("were not read") },
            "an undeclared spec key should be reported: ${run.messages}",
        )
        assertTrue(
            run.graph.filter(null, vocab("costCentre"), null).isEmpty(),
            "an undeclared key must not be guessed onto a predicate",
        )
    }

    @Test
    fun `spec dependencyOf is converted, with its endpoints swapped onto the canonical direction`() {
        // 'order-service' declares dependencyOf: [component:default/legacy-host], which means
        // legacy-host depends on order-service — so the edge runs from legacy-host, not from the entity
        // that wrote the field.
        val edge = run.graph.filter(null, RDF.TYPE, bs("Dependency")).subjects()
            .single { s -> run.graph.contains(s, arch("source"), elementIri("component", "legacy-host")) }
        assertTrue(
            run.graph.contains(edge, arch("target"), elementIri("component", "order-service")),
            "the declaring entity should be the target of a normalised dependencyOf",
        )
    }

    @Test
    fun `one dependency stated from both ends becomes one relationship`() {
        // order-service says dependsOn the resource; the resource says dependencyOf the component. The
        // swap is what makes both compose the same notation, so they merge onto one IRI instead of
        // becoming two edges pointing opposite ways.
        val edges = run.graph.filter(null, arch("source"), elementIri("component", "order-service"))
            .subjects()
            .filter { run.graph.contains(it, arch("target"), elementIri("resource", "aws-account-012345678901")) }
        assertEquals(1, edges.size, "the two spellings should merge onto one relationship: $edges")
    }

    @Test
    fun `a normalised dependencyOf onto a Resource still carries bs ResourceUsage`() {
        // The ResourceUsage subproperty is decided by the target's kind, and after the swap the target is
        // the entity that declared the field — so a Resource declaring dependencyOf keeps it.
        val edge = run.graph.filter(null, arch("target"), elementIri("resource", "aws-account-012345678901"))
            .subjects()
            .single { run.graph.contains(it, RDF.TYPE, bs("Dependency")) }
        assertTrue(
            run.graph.contains(edge, RDF.TYPE, bs("ResourceUsage")),
            "a Resource-targeted dependency should also be typed bs:ResourceUsage",
        )
    }

    @Test
    fun `one report covers a house field and a field documented for another kind`() {
        // 'costCentre' is invented here; 'presence' is a Location's field, which a Component does not
        // have, so on this Component it is a house field too. Both are unread for the same reason and
        // fixed the same way, so they share one message — no hardcoded list of upstream field names
        // decides the wording.
        val message = run.messages.single { it.contains("reached no predicate and were not read") }
        assertTrue(message.contains("costCentre"), "the house field should be listed: $message")
        assertTrue(message.contains("presence"), "so should the other kind's field: $message")
        assertTrue(
            message.contains("spec-relations:") && message.contains("spec-literals:"),
            "and the remedy should name both declarations: $message",
        )
        assertTrue(
            message.contains("a Template's execution detail"),
            "the message should say what the other population is, without listing its fields: $message",
        )
    }

    @Test
    fun `a declared field with no predicate is reported`() {
        assertTrue(
            run.messages.any { it.contains("runsOn") && it.contains("no predicate") },
            "a declared field that reached no predicate should be reported: ${run.messages}",
        )
    }

    @Test
    fun `a nested mapping value is reported rather than stringified`() {
        assertTrue(
            run.messages.any { it.contains("nested") && it.contains("nested mapping") },
            "a nested mapping should be reported: ${run.messages}",
        )
        assertTrue(
            run.graph.filter(null, null, vf.createLiteral("{region=eu-central-1}")).isEmpty(),
            "a YAML node's toString() must never reach the graph",
        )
    }

    @Test
    fun `a declared field the catalog does not use is silent`() {
        assertTrue(
            run.messages.none { it.contains("decommissionedBy") },
            "a declaration describes the schema, not every entity: ${run.messages}",
        )
    }

    // ── Documented fields are untouched ──

    @Test
    fun `documented relations still emit their published class`() {
        assertTrue(
            run.graph.filter(null, RDF.TYPE, bs("Ownership")).subjects().isNotEmpty(),
            "spec.owner should still produce bs:Ownership",
        )
    }

    // ── Literal-valued fields, and the datatype YAML decided ──

    /** The single object of [predicate] on the order-service entity. */
    private fun literalOf(predicate: String) = run.graph
        .filter(elementIri("component", "order-service"), vocab(predicate), null)
        .objects()
        .single() as org.eclipse.rdf4j.model.Literal

    @Test
    fun `a string stays a plain string literal`() {
        val tier = literalOf("tier")
        assertEquals("gold", tier.stringValue())
        assertEquals(XSD.STRING, tier.datatype)
    }

    @Test
    fun `an integer becomes xsd integer, not the narrower xsd int`() {
        val replicas = literalOf("replicas")
        assertEquals("3", replicas.stringValue())
        assertEquals(XSD.INTEGER, replicas.datatype)
    }

    @Test
    fun `a decimal becomes xsd double`() {
        val availability = literalOf("availability")
        assertEquals(XSD.DOUBLE, availability.datatype)
        assertEquals(99.95, availability.doubleValue())
    }

    @Test
    fun `YAML 1_1 reads an unquoted no as a boolean, and the datatype follows`() {
        // The Norway problem, preserved rather than papered over: the catalog said `no`, and YAML
        // resolved it to false before this converter saw it. Quoting is the author's remedy.
        val critical = literalOf("criticalRegion")
        assertEquals(XSD.BOOLEAN, critical.datatype)
        assertFalse(critical.booleanValue())
    }

    @Test
    fun `quoting keeps a numeric-looking value a string`() {
        val version = literalOf("quotedVersion")
        assertEquals(XSD.STRING, version.datatype)
        assertEquals("1.0", version.stringValue())
    }

    @Test
    fun `a date becomes xsd dateTime, normalised to UTC`() {
        val reviewed = literalOf("reviewedOn")
        assertEquals(XSD.DATETIME, reviewed.datatype)
        assertTrue(
            reviewed.stringValue().startsWith("2024-01-15T") && reviewed.stringValue().endsWith("Z"),
            "a date should normalise to a UTC dateTime, got ${reviewed.stringValue()}",
        )
    }

    @Test
    fun `a multi-valued literal field yields one triple per item`() {
        val ids = run.graph
            .filter(elementIri("component", "order-service"), vocab("accountIds"), null)
            .objects()
            .map { it.stringValue() }
        assertEquals(listOf("012345678901", "109876543210"), ids.sorted())
        // Leading zeros are why these are strings in the catalog and must stay strings here.
        assertTrue(
            run.graph.filter(null, vocab("accountIds"), null).objects()
                .all { (it as org.eclipse.rdf4j.model.Literal).datatype == XSD.STRING },
        )
    }

    @Test
    fun `a literal field emits no relationship`() {
        assertTrue(
            run.graph.filter(null, RDF.TYPE, arch("QualifiedRelationship")).subjects()
                .none { it.stringValue().contains("tier") },
            "a literal field is a property of the entity, not an edge",
        )
    }

    @Test
    fun `a literal field is not reported as undeclared`() {
        assertTrue(
            run.messages.none { it.contains("not read") && it.contains("tier") },
            "spec-literals: is a declaration too: ${run.messages}",
        )
    }

    @Test
    fun `a field declared as both a relation and a literal is reported and skipped`() {
        assertTrue(
            run.messages.any { it.contains("bothWays") && it.contains("declared both") },
            "an ambiguous declaration should be reported: ${run.messages}",
        )
        assertTrue(
            run.graph.filter(null, vocab("bothWays"), null).isEmpty(),
            "and nothing should be emitted for it",
        )
    }

    @Test
    fun `a declared literal field with an empty value is reported`() {
        assertTrue(
            run.messages.any { it.contains("emptyLiteral") && it.contains("no readable value") },
            "an empty declared field should be reported: ${run.messages}",
        )
    }

    @Test
    fun `spec-relations is read from a type-mapping file`() {
        val yaml = File.createTempFile("type-mapping", ".yml").apply {
            writeText("spec-relations:\n  deployedTo: Resource\n")
            deleteOnExit()
        }
        assertEquals("Resource", TypeMapping.loadOrEmpty(yaml).specRelationKind("deployedTo"))
    }

    @Test
    fun `spec-literals is read from a type-mapping file`() {
        val yaml = File.createTempFile("type-mapping", ".yml").apply {
            writeText("spec-literals:\n  - tier\n  - replicas\n")
            deleteOnExit()
        }
        val mapping = TypeMapping.loadOrEmpty(yaml)
        assertTrue(mapping.isSpecLiteral("tier"))
        assertTrue(mapping.isSpecLiteral("replicas"))
        assertFalse(mapping.isSpecLiteral("deployedTo"))
    }
}
