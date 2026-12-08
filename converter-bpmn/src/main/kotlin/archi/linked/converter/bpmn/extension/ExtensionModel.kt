package archi.linked.converter.bpmn.extension

import archi.linked.converter.core.extension.ExtensionValue
import archi.linked.converter.core.extension.LinkDirection

/**
 * Everything foreign found under `bpmn:extensionElements` in one BPMN document.
 *
 * Both maps are keyed by the `id` of the element the data annotates, because that is the only
 * handle the emitter has on it: the emitter works from the CMOF model, where an element is
 * identified by its BPMN id, and re-mints IRIs from that id.
 */
data class BpmnExtensions(
    /** Links to resources outside this file, by the BPMN id of the element they annotate. */
    val links: Map<String, List<ExtensionLink>> = emptyMap(),
    /** Literal-valued data, by the BPMN id of the element it annotates. */
    val properties: Map<String, List<ExtensionNode>> = emptyMap(),
) {
    val isEmpty: Boolean get() = links.isEmpty() && properties.isEmpty()

    companion object {
        val EMPTY = BpmnExtensions()
    }
}

/**
 * The XML name of an extension element, which *is* the predicate it becomes.
 *
 * This is the whole reason extension data needs no vocabulary of its own. XML resolves prefixes in
 * element **names** natively — it is the one place it does — so `<am:serves>` arrives from the
 * parser already carrying `https://meta.linked.archi/archimate3/onto#` as its namespace. Writing
 * the predicate as the element name therefore hands the resolution to the XML parser, where an
 * earlier design put it in a `type` attribute and had to re-implement it.
 *
 * @property namespace the element's XML namespace URI, which becomes the predicate namespace
 * @property name the element's local name, which becomes the predicate local name
 * @property authored the name as written, e.g. `am:serves`, used in diagnostics so a message
 *   quotes what the author will find when they open the file
 */
data class ExtensionName(
    val namespace: String,
    val name: String,
    val authored: String,
) {
    /** The predicate IRI this name denotes. */
    val iri: String get() = namespace + name

    /**
     * Whether [namespace] can carry a local name without running into it.
     *
     * An RDF namespace ends in `#` or `/`; an XML namespace has no such rule, so
     * `xmlns:t="http://example.org/schema/tags"` with `<t:owner>` would silently mint
     * `http://example.org/schema/tagsowner`. Reported rather than emitted.
     */
    val isDelimited: Boolean get() = namespace.endsWith("#") || namespace.endsWith("/")
}

/**
 * A relation from the annotated element to a resource outside this BPMN file.
 *
 * Recognised by the object being a *resource* rather than a literal: an explicit `rdf:resource`,
 * or text that names one — a CURIE whose prefix the document declares, or an absolute IRI. Text
 * that names nothing resolvable is data, not a link, and becomes an [ExtensionNode].
 */
data class ExtensionLink(
    /** The element name, which becomes the predicate. */
    val predicate: ExtensionName,
    /** What the relation points at, which becomes the object. */
    val target: ExtensionValue,
    val direction: LinkDirection,
    /**
     * The `direction` attribute exactly as written, or null when absent.
     *
     * Kept beside the parsed [direction] so a value this converter does not recognise can be
     * reported with the text the author wrote, rather than with the Forward it was read as.
     */
    val rawDirection: String? = null,
)

/**
 * Literal-valued extension data, for facts no published ontology has a term for.
 *
 * A leaf carries text, a group carries attributes and children. The distinction decides the
 * emitted shape: a leaf becomes one literal-valued predicate, a group becomes a node holding
 * its own predicates, so two groups on one element stay distinguishable.
 */
data class ExtensionNode(
    /** The element name, which becomes the predicate. */
    val predicate: ExtensionName,
    /** Text content, when this is a leaf. */
    val text: String? = null,
    val attributes: List<ExtensionAttribute> = emptyList(),
    val children: List<ExtensionNode> = emptyList(),
) {
    /**
     * True when this node's whole content is a single value, so it can be emitted as one
     * literal-valued predicate rather than as a node of its own.
     */
    val isLeaf: Boolean get() = children.isEmpty() && attributes.isEmpty()
}

/**
 * An attribute on an extension element, as a predicate and a literal.
 *
 * [predicate] resolves an unprefixed attribute against its owning element's namespace. XML gives
 * an unprefixed attribute no namespace at all, and `level` on its own is not a predicate, so the
 * element it qualifies is the only sensible place to read it from.
 */
data class ExtensionAttribute(
    val predicate: ExtensionName,
    val value: String,
)
