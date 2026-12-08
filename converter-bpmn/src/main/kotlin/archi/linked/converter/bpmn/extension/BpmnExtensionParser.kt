package archi.linked.converter.bpmn.extension

import archi.linked.converter.core.extension.ExtensionValue
import archi.linked.converter.core.extension.LinkDirection
import archi.linked.converter.core.extension.Resolution
import archi.linked.converter.core.extension.ValueResolver

import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Reads foreign data out of `bpmn:extensionElements`.
 *
 * `extensionElements` is BPMN's own extension point, so a tool that round-trips a file preserves
 * whatever sits inside it, and it hangs off the element it describes rather than off a detached
 * node at `definitions` level. Both properties are why it is the carrier for custom data here.
 *
 * This runs over the DOM rather than joining the CMOF StAX parse, because the two need opposite
 * things from the document: the CMOF parse maps what the BPMN metamodel *knows*, and deliberately
 * ignores every namespace it does not, which is exactly the data wanted here. Keeping them apart
 * leaves the CMOF path unchanged and its type resolution untouched.
 *
 * ## The element name is the predicate
 *
 * A foreign child's own qualified name becomes the predicate, so there is nothing to configure and
 * no vocabulary to adopt:
 *
 * ```xml
 * <bpmn:extensionElements>
 *   <am:realizes rdf:resource="kg:CAP-MasterDataManagement"/>
 *   <x:costCentre>CC-4711</x:costCentre>
 * </bpmn:extensionElements>
 * ```
 *
 * Whether it becomes a link or a literal follows from the object, not from the name:
 *
 * - `rdf:resource` names a resource explicitly — always a link
 * - text that names a resource anyway (a declared CURIE, an absolute IRI) — a link
 * - any other text — a literal
 * - element children or attributes — a group node of literals
 * - nothing at all — skipped, there is no value to record
 */
object BpmnExtensionParser {

    private const val XMLNS_NS = "http://www.w3.org/2000/xmlns/"
    private const val XSI_NS = "http://www.w3.org/2001/XMLSchema-instance"
    private const val RDF_NS = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"

    /** Attributes that say something about the mapping rather than carrying data of their own. */
    private val CONTROL_ATTRIBUTES = setOf("resource", "direction")

    /**
     * Namespaces whose extension children are left alone because they are already mapped.
     *
     * `dc:` and `dcterms:` children of `extensionElements` are how a BPMN file carries its own
     * title, author and dates, and the emitter reads them into the provenance graph. Mapping them
     * a second time would state the same fact twice under two vocabularies.
     */
    private val ALREADY_MAPPED_NAMESPACES = setOf(
        "http://purl.org/dc/elements/1.1/",
        "http://purl.org/dc/terms/",
    )

    /**
     * Foreign extension data in [document].
     *
     * @param isBpmnNamespace whether a namespace URI belongs to BPMN itself, and is therefore the
     *   CMOF parse's business rather than this one's
     * @param warn reports data that cannot be mapped, and data authored against the superseded
     *   wrapper shape
     */
    fun parse(
        document: Document,
        isBpmnNamespace: (String?) -> Boolean,
        warn: (String) -> Unit,
    ): BpmnExtensions {
        val links = mutableMapOf<String, MutableList<ExtensionLink>>()
        val properties = mutableMapOf<String, MutableList<ExtensionNode>>()

        for (extensionElements in extensionElementsIn(document, isBpmnNamespace)) {
            val owner = extensionElements.parentNode as? Element ?: continue
            val foreign = childElements(extensionElements).filter { child ->
                !isBpmnNamespace(child.namespaceURI) &&
                    child.namespaceURI != null &&
                    child.namespaceURI !in ALREADY_MAPPED_NAMESPACES
            }
            if (foreign.isEmpty()) continue

            // Everything downstream is keyed by the owner's id, because that is what the emitter
            // mints IRIs from. Extension data on an element without one has nothing to attach to,
            // and is reported rather than dropped quietly.
            val ownerId = owner.getAttribute("id").trim()
            if (ownerId.isEmpty()) {
                warn(
                    "Ignored ${foreign.size} extension element(s) on <${owner.nodeName}>: the " +
                        "element has no id, so there is no IRI to attach them to. Give it an id " +
                        "in the BPMN file."
                )
                continue
            }

            for (child in foreign) {
                if (isSupersededWrapper(child)) {
                    warn(supersededWrapperMessage(child, ownerId))
                    continue
                }
                val link = asLink(child, warn)
                if (link != null) links.getOrPut(ownerId) { mutableListOf() }.add(link)
                else asNode(child)?.let { properties.getOrPut(ownerId) { mutableListOf() }.add(it) }
            }
        }

        return BpmnExtensions(links = links, properties = properties)
    }

    /**
     * Whether [element] is authored against the superseded `type` + `target` wrapper.
     *
     * That shape put the predicate in a `type` attribute, where XML does not resolve prefixes, and
     * wrapped it in a carrier element whose own name was ignored. Mapping it now would produce a
     * predicate from the carrier's name and literals called `type` and `target` — junk that looks
     * like data. Detecting it costs a few lines and turns a silent wrong answer into an instruction.
     */
    private fun isSupersededWrapper(element: Element): Boolean =
        attributeValue(element, "type") != null &&
            (attributeValue(element, "target") != null ||
                childElements(element).any { it.localName == "target" })

    private fun supersededWrapperMessage(element: Element, ownerId: String): String {
        val type = attributeValue(element, "type") ?: "…"
        val target = attributeValue(element, "target")
            ?: childElements(element).firstOrNull { it.localName == "target" }?.textContent?.trim()
            ?: "…"
        val suggested = type.ifEmpty { "…" }
        return "Skipped <${element.nodeName} type=\"$type\"> on '$ownerId': the predicate is the " +
            "element name, not a type attribute. Write it as " +
            "<$suggested rdf:resource=\"$target\"/>, declaring a prefix for " +
            "'${type.substringBefore(':')}' if it has one."
    }

    /**
     * [element] as a link, or null when its object is a literal rather than a resource.
     *
     * `rdf:resource` is the RDF/XML convention and says "this is a reference" outright. Text is
     * accepted too when it names a resource anyway, because an author who writes
     * `<am:realizes>kg:CAP-1</am:realizes>` plainly means a link and having that silently become a
     * string is the defect this mapping exists to remove.
     */
    private fun asLink(element: Element, warn: (String) -> Unit): ExtensionLink? {
        val explicit = rdfResource(element)
        val target = when {
            explicit != null -> value(explicit, element)
            childElements(element).isNotEmpty() -> return null
            else -> {
                val text = element.textContent?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                value(text, element).takeIf { ValueResolver.namesResource(it) } ?: return null
            }
        }

        if (explicit != null && childElements(element).isNotEmpty()) warn(
            "<${element.nodeName}> on rdf:resource=\"${explicit}\" also has child elements, which " +
                "were ignored: a link's object is the resource it names."
        )

        val rawDirection = attributeValue(element, "direction")
        return ExtensionLink(
            predicate = nameOf(element),
            target = target,
            // An unrecognised direction is not a reason to drop the link: the relation itself is
            // still well formed. The raw value travels with it so emission can report it and read
            // it as Forward.
            direction = LinkDirection.parseOrNull(rawDirection) ?: LinkDirection.FORWARD,
            rawDirection = rawDirection,
        )
    }

    /**
     * [element] and its descendants as literal-valued data, or null when it carries nothing.
     *
     * An empty element with no attributes and no text is dropped rather than emitted: there is no
     * value to record, and a predicate pointing at an empty string would claim there is.
     */
    private fun asNode(element: Element): ExtensionNode? {
        val children = childElements(element).mapNotNull { asNode(it) }
        val attributes = dataAttributes(element)
        val text = if (childElements(element).isEmpty()) {
            element.textContent?.trim()?.takeIf { it.isNotEmpty() }
        } else null
        if (children.isEmpty() && attributes.isEmpty() && text == null) return null
        return ExtensionNode(
            predicate = nameOf(element),
            text = text,
            attributes = attributes,
            children = children,
        )
    }

    /** The element's qualified name, which is the predicate it becomes. */
    private fun nameOf(element: Element) = ExtensionName(
        namespace = element.namespaceURI ?: "",
        name = element.localName ?: element.nodeName,
        authored = element.nodeName,
    )

    /**
     * [raw] with its prefix resolved in [scope]'s namespace context.
     *
     * `lookupNamespaceURI` walks up the tree, so a prefix declared anywhere above the value
     * resolves — normally on `bpmn:definitions`, but a declaration on the annotated element or on
     * the extension child itself works the same way, which is what XML scoping means everywhere
     * else in the document.
     */
    private fun value(raw: String, scope: Element): ExtensionValue =
        ExtensionValue.of(raw) { prefix -> scope.lookupNamespaceURI(prefix) }

    /** Every `bpmn:extensionElements` in the document, in document order. */
    private fun extensionElementsIn(document: Document, isBpmnNamespace: (String?) -> Boolean): List<Element> {
        val all = document.getElementsByTagNameNS("*", "extensionElements")
        return (0 until all.length)
            .mapNotNull { all.item(it) as? Element }
            .filter { isBpmnNamespace(it.namespaceURI) }
    }

    private fun childElements(element: Element): List<Element> {
        val nodes = element.childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    /** The `rdf:resource` attribute, accepted in the RDF namespace or unprefixed. */
    private fun rdfResource(element: Element): String? =
        element.getAttributeNS(RDF_NS, "resource")?.trim()?.takeIf { it.isNotEmpty() }
            ?: element.getAttribute("resource").trim().takeIf { it.isNotEmpty() }

    /** Attribute [name] in any namespace, ignoring the prefix the author happened to use. */
    private fun attributeValue(element: Element, name: String): String? {
        val attrs = element.attributes
        return (0 until attrs.length)
            .mapNotNull { attrs.item(it) }
            .firstOrNull { (it.localName ?: it.nodeName) == name }
            ?.nodeValue?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Attributes carrying data, as predicates and values.
     *
     * An unprefixed attribute has no namespace in XML, and `level` on its own is not a predicate,
     * so it is read against the namespace of the element it qualifies.
     */
    private fun dataAttributes(element: Element): List<ExtensionAttribute> {
        val ownerNamespace = element.namespaceURI ?: ""
        val attrs = element.attributes
        return (0 until attrs.length)
            .mapNotNull { attrs.item(it) }
            .filterNot { it.namespaceURI == XMLNS_NS || it.nodeName == "xmlns" || it.prefix == "xmlns" }
            .filterNot { it.namespaceURI == XSI_NS || it.namespaceURI == RDF_NS }
            .mapNotNull { attr ->
                val local = attr.localName ?: attr.nodeName
                if (attr.prefix == null && local in CONTROL_ATTRIBUTES) return@mapNotNull null
                val value = attr.nodeValue?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                ExtensionAttribute(
                    predicate = ExtensionName(
                        namespace = attr.namespaceURI ?: ownerNamespace,
                        name = local,
                        authored = attr.nodeName,
                    ),
                    value = value,
                )
            }
    }
}
