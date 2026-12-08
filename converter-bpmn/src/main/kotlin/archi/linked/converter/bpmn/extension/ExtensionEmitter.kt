package archi.linked.converter.bpmn.extension

import archi.linked.converter.core.PartIri
import archi.linked.converter.core.extension.ExtensionValue
import archi.linked.converter.core.extension.LinkDirection
import archi.linked.converter.core.extension.Resolution
import archi.linked.converter.core.extension.ValueResolver

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.util.ModelBuilder

/**
 * Writes parsed [BpmnExtensions] onto the elements they annotate.
 *
 * Every predicate comes from the extension element's own name, so this class configures nothing:
 * `<am:realizes rdf:resource="kg:CAP-1"/>` on a process becomes one triple.
 *
 * ```turtle
 * <…/element/Process_1> am:realizes <https://example.org/graph/CAP-1> .
 * ```
 *
 * A link is emitted **flattened** rather than as a node of its own, because the triple is what a
 * query would have to reconstruct anyway, and because it covers identity without a special case: a
 * link named `owl:sameAs` *is* an `owl:sameAs` triple. That matters because most cross-model links
 * are typed relations (`am:realizes`, `arch:refines`) that identity alone cannot express.
 *
 * Literal-valued data is emitted the same way, for facts no published ontology has a term for: a
 * leaf becomes one literal-valued predicate, a group becomes a node of its own carrying its own
 * predicates so two groups on one element stay distinguishable — `{element}/extension/{digest}`,
 * named after what it holds.
 */
class ExtensionEmitter(
    /** Base for `rdf:resource` values written without a prefix, from `--ns-global-id`. */
    private val nsGlobalId: String?,
    private val warn: (String) -> Unit,
    private val vf: ValueFactory = SimpleValueFactory.getInstance(),
) {

    /** Namespaces already reported as undelimited, so one bad declaration warns once. */
    private val reportedNamespaces = mutableSetOf<String>()

    /**
     * Emits [extensions] into [into], in the [graph] named graph.
     *
     * @param iriFor the IRI minted for a BPMN id, or null when this document emitted no element
     *   under that id
     * @return how many statements were written, for reporting
     */
    fun emit(
        extensions: BpmnExtensions,
        graph: IRI,
        iriFor: (String) -> IRI?,
        into: ModelBuilder,
    ): Int {
        var written = 0
        val sink = Sink(into, graph)

        for ((ownerId, links) in extensions.links) {
            val subject = iriFor(ownerId) ?: run { warnUnknownOwner(ownerId, links.size, "link"); continue }
            for (link in links) written += emitLink(subject, link, sink)
        }

        for ((ownerId, nodes) in extensions.properties) {
            val subject = iriFor(ownerId) ?: run { warnUnknownOwner(ownerId, nodes.size, "property"); continue }
            for (node in nodes) written += emitNode(subject, node, sink)
        }

        return written
    }

    /** Emits one link, honouring its direction, and returns how many statements that took. */
    private fun emitLink(subject: IRI, link: ExtensionLink, sink: Sink): Int {
        link.rawDirection?.let { raw ->
            if (LinkDirection.parseOrNull(raw) == null) warn(
                "<${link.predicate.authored}> on '${subject.localName}' declares direction '$raw', " +
                    "which is not one of ${LinkDirection.ACCEPTED}. Read as Forward."
            )
        }

        val predicate = predicateOf(link.predicate, subject) ?: return 0

        return when (val target = ValueResolver.resolve(link.target, nsGlobalId, "--ns-global-id")) {
            is Resolution.AsIri -> {
                val objectIri = vf.createIRI(target.iri)
                var written = 0
                if (link.direction != LinkDirection.BACKWARD) {
                    sink.add(subject, predicate, objectIri); written++
                }
                if (link.direction != LinkDirection.FORWARD) {
                    sink.add(objectIri, predicate, subject); written++
                }
                written
            }
            is Resolution.Unresolvable -> {
                // The value is kept as a literal so nothing authored is lost, but it is a string
                // where a reference was intended, so it is reported rather than left to be
                // discovered by a query that silently matches nothing.
                warn(
                    "<${link.predicate.authored}> on '${subject.localName}' points at " +
                        "'${target.raw}', which is not a resolvable IRI — ${target.reason}. " +
                        "Kept as a literal, so it is not a link in the graph."
                )
                if (link.direction != LinkDirection.FORWARD) warn(
                    "Only the forward triple was written for <${link.predicate.authored}> on " +
                        "'${subject.localName}': its target is a literal, and a literal cannot be " +
                        "the subject of the inverse."
                )
                sink.add(subject, predicate, vf.createLiteral(target.raw))
                1
            }
        }
    }

    /** Emits one data node under [subject]. */
    private fun emitNode(subject: IRI, node: ExtensionNode, sink: Sink): Int {
        val predicate = predicateOf(node.predicate, subject) ?: return 0

        if (node.isLeaf) {
            val text = node.text ?: return 0
            sink.add(subject, predicate, vf.createLiteral(text))
            return 1
        }

        // Named after its subject and everything it holds — `{subject}/extension/{digest}`, a group
        // inside it under the group (PartIri) — so a re-conversion names it the same, and two groups
        // on one element are two resources unless they say the same thing.
        val group = PartIri.part(subject, "extension", fingerprint(node))
        sink.add(subject, predicate, group)
        var written = 1
        // Text alongside children is mixed content. It is rare in extension data and there is no
        // predicate to hang it on, so it is left out rather than guessed at.
        node.attributes.forEach { attribute ->
            predicateOf(attribute.predicate, subject)?.let {
                sink.add(group, it, vf.createLiteral(attribute.value))
                written++
            }
        }
        node.children.forEach { child -> written += emitNode(group, child, sink) }
        return written
    }

    /**
     * What [node] says, as one key: its name, its text, its attributes and its children, in document
     * order — the counts marking where each list ends, so no two different groups give one key.
     */
    private fun fingerprint(node: ExtensionNode): String = PartIri.encode(
        node.predicate.iri,
        node.text,
        node.attributes.size.toString(),
        *node.attributes.flatMap { listOf(it.predicate.iri, it.value) }.toTypedArray(),
        node.children.size.toString(),
        *node.children.map { fingerprint(it) }.toTypedArray(),
    )

    /**
     * [name] as a predicate IRI, or null when its namespace would run into the local name.
     *
     * An XML namespace has no obligation to end in `#` or `/`, and one that does not would mint
     * `http://example.org/schema/tagsowner` from `<t:owner>` — an IRI that looks plausible and
     * denotes nothing anyone intended. Refused rather than emitted, with the fix named.
     */
    private fun predicateOf(name: ExtensionName, subject: Resource): IRI? {
        if (name.isDelimited) return vf.createIRI(name.iri)
        if (reportedNamespaces.add(name.namespace)) warn(
            "Skipped <${name.authored}> on '${(subject as? IRI)?.localName ?: subject}': its " +
                "namespace '${name.namespace}' does not end in '#' or '/', so the predicate would " +
                "read '${name.iri}'. End the xmlns declaration with '#' or '/'."
        )
        return null
    }

    private fun warnUnknownOwner(ownerId: String, count: Int, kind: String) {
        warn(
            "Ignored $count extension $kind(s) on '$ownerId': no element with that id was emitted " +
                "from this file, so there is no subject to attach them to."
        )
    }

    /** Narrows [ModelBuilder] to the one call this class makes, so the graph is set once. */
    private class Sink(private val builder: ModelBuilder, private val graph: IRI) {
        fun add(subject: Resource, predicate: IRI, value: org.eclipse.rdf4j.model.Value) {
            builder.namedGraph(graph).subject(subject).add(predicate, value)
        }
    }
}
