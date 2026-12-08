package archi.linked.converter.bpmn.extension

import archi.linked.converter.core.extension.ExtensionValue
import archi.linked.converter.core.extension.LinkDirection
import archi.linked.converter.core.extension.Resolution
import archi.linked.converter.core.extension.ValueResolver

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Document
import javax.xml.parsers.DocumentBuilderFactory

/** Parser and resolver cases that a realistic BPMN fixture cannot express cleanly. */
class BpmnExtensionParserTest {

    private val bpmnNs = "http://www.omg.org/spec/BPMN/20100524/MODEL"

    private fun parse(xml: String, warn: (String) -> Unit = {}): BpmnExtensions =
        BpmnExtensionParser.parse(dom(xml), { it == bpmnNs }, warn)

    private fun dom(xml: String): Document =
        DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(xml.byteInputStream())

    /**
     * A minimal document. `x:` is delimited with `#` because a predicate namespace has to be — an
     * undelimited one is its own case, covered in [BpmnExtensionDataTest].
     */
    private fun document(body: String) = """
        <bpmn:definitions xmlns:bpmn="$bpmnNs"
                          xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
                          xmlns:x="http://example.org/x#" id="Definitions_1">
          $body
        </bpmn:definitions>
    """.trimIndent()

    @Test
    fun `extension data on an element with no id is reported, because it has no subject`() {
        val warnings = mutableListOf<String>()
        val extensions = parse(
            document(
                """
                <bpmn:process>
                  <bpmn:extensionElements><x:owner>nobody</x:owner></bpmn:extensionElements>
                </bpmn:process>
                """
            ),
            warn = { warnings += it },
        )

        assertTrue(extensions.isEmpty, "there is no id to key the data by")
        assertTrue(
            warnings.single().contains("has no id"),
            "the author needs to know why it went nowhere, was $warnings",
        )
    }

    @Test
    fun `BPMN's own extension children are left to the CMOF parse`() {
        val extensions = parse(
            document(
                """
                <bpmn:process id="Process_1">
                  <bpmn:extensionElements>
                    <bpmn:documentation>not custom data</bpmn:documentation>
                  </bpmn:extensionElements>
                </bpmn:process>
                """
            )
        )
        assertTrue(extensions.isEmpty, "a BPMN-namespaced child is the metamodel's business")
    }

    @Test
    fun `the element's qualified name is the predicate, resolved by the XML parser`() {
        val extensions = parse(
            document(
                """
                <bpmn:process id="Process_1">
                  <bpmn:extensionElements>
                    <x:relatesTo rdf:resource="https://example.org/thing"/>
                  </bpmn:extensionElements>
                </bpmn:process>
                """
            )
        )

        val link = extensions.links.getValue("Process_1").single()
        assertEquals("http://example.org/x#", link.predicate.namespace)
        assertEquals("relatesTo", link.predicate.name)
        assertEquals("http://example.org/x#relatesTo", link.predicate.iri)
    }

    @Test
    fun `a prefix declared on the extension element itself is in scope`() {
        // XML scoping is not special-cased: a declaration anywhere above the value resolves it.
        val extensions = parse(
            document(
                """
                <bpmn:process id="Process_1">
                  <bpmn:extensionElements>
                    <x:relatesTo xmlns:local="https://example.org/local/" rdf:resource="local:Thing"/>
                  </bpmn:extensionElements>
                </bpmn:process>
                """
            )
        )

        val link = extensions.links.getValue("Process_1").single()
        assertEquals("https://example.org/local/", link.target.prefixNamespace)
    }

    @Test
    fun `nesting is preserved so a group's parts stay together`() {
        val extensions = parse(
            document(
                """
                <bpmn:process id="Process_1">
                  <bpmn:extensionElements>
                    <x:outer><x:inner><x:leaf>v</x:leaf></x:inner></x:outer>
                  </bpmn:extensionElements>
                </bpmn:process>
                """
            )
        )

        val outer = extensions.properties.getValue("Process_1").single()
        assertEquals("outer", outer.predicate.name)
        val inner = outer.children.single()
        assertEquals("inner", inner.predicate.name)
        assertEquals("v", inner.children.single().text)
    }

    @Test
    fun `xmlns declarations are not mistaken for extension attributes`() {
        val extensions = parse(
            document(
                """
                <bpmn:process id="Process_1">
                  <bpmn:extensionElements>
                    <x:tag xmlns:extra="http://example.org/extra" kind="a">v</x:tag>
                  </bpmn:extensionElements>
                </bpmn:process>
                """
            )
        )

        val tag = extensions.properties.getValue("Process_1").single()
        assertEquals(listOf("kind" to "a"), tag.attributes.map { it.predicate.name to it.value })
        assertEquals(
            listOf("http://example.org/x#"),
            tag.attributes.map { it.predicate.namespace },
            "an unprefixed attribute takes the namespace of the element it qualifies",
        )
    }

    @Test
    fun `text that names nothing resolvable is data rather than a link`() {
        val extensions = parse(
            document(
                """
                <bpmn:process id="Process_1">
                  <bpmn:extensionElements>
                    <x:costCentre>CC-4711</x:costCentre>
                  </bpmn:extensionElements>
                </bpmn:process>
                """
            )
        )

        assertTrue(extensions.links.isEmpty(), "a bare value is not a reference")
        assertEquals("CC-4711", extensions.properties.getValue("Process_1").single().text)
    }

    @Test
    fun `the superseded type and target wrapper is reported rather than mapped`() {
        val warnings = mutableListOf<String>()
        val extensions = parse(
            document(
                """
                <bpmn:process id="Process_1">
                  <bpmn:extensionElements>
                    <x:link type="x:rel" target="https://example.org/thing"/>
                  </bpmn:extensionElements>
                </bpmn:process>
                """
            ),
            warn = { warnings += it },
        )

        assertTrue(extensions.isEmpty, "the carrier element must not become a predicate")
        assertTrue(
            warnings.single().contains("the predicate is the element name"),
            "should say what to write instead, was $warnings",
        )
    }

    // ─── Value resolution precedence ──────────────────────────────────────────

    @Test
    fun `a declared prefix wins over reading the value as an absolute IRI`() {
        // Both are shaped `prefix:rest`, and the document's own declaration is the better guide.
        val value = ExtensionValue.of("doi:10.1000/x") { if (it == "doi") "https://example.org/doi/" else null }
        assertEquals(
            Resolution.AsIri("https://example.org/doi/10.1000/x"),
            ValueResolver.resolve(value, null, "--ns-global-id"),
        )
    }

    @Test
    fun `an http value is an absolute IRI, not a CURIE with an undeclared prefix`() {
        val value = ExtensionValue.of("https://example.org/thing") { null }
        assertEquals(
            Resolution.AsIri("https://example.org/thing"),
            ValueResolver.resolve(value, null, "--ns-global-id"),
        )
    }

    @Test
    fun `an undeclared prefix is unresolvable rather than an IRI that resolves nowhere`() {
        val value = ExtensionValue.of("lx:APP-1") { null }
        val resolution = ValueResolver.resolve(value, "https://example.org/base/", "--ns-global-id")
        assertTrue(resolution is Resolution.Unresolvable, "was $resolution")
        assertTrue((resolution as Resolution.Unresolvable).reason.contains("xmlns:lx"), "should say how to fix it")
    }

    @Test
    fun `a bare name has no prefix to resolve`() {
        val value = ExtensionValue.of("CAP-1") { error("should not be consulted") }
        assertNull(value.prefix)
        assertEquals(
            Resolution.AsIri("https://example.org/g/CAP-1"),
            ValueResolver.resolve(value, "https://example.org/g/", "--ns-global-id"),
        )
    }

    @Test
    fun `an empty value is unresolvable`() {
        val resolution = ValueResolver.resolve(ExtensionValue.of("  ") { null }, "https://example.org/", "--ns-global-id")
        assertTrue(resolution is Resolution.Unresolvable, "was $resolution")
    }

    @Test
    fun `an absent direction means Forward, and so does None`() {
        assertEquals(LinkDirection.FORWARD, LinkDirection.parseOrNull(null))
        assertEquals(LinkDirection.FORWARD, LinkDirection.parseOrNull("None"))
        assertEquals(LinkDirection.BOTH, LinkDirection.parseOrNull("both"))
        assertNull(LinkDirection.parseOrNull("sideways"))
    }
}
