package archi.linked.converter.core.extension

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.util.ModelBuilder

/**
 * Turns [ExtensionAssertion]s into triples on the elements they are about.
 *
 * One place, whichever route the assertions arrived by, so prefix resolution and direction mean the
 * same thing in a PlantUML comment as in a diagram index entry. A route's job is to say what the
 * author wrote and where they wrote it; everything from there is here.
 *
 * The BPMN converter does not use this for its own in-file route, because a BPMN extension element
 * carries its predicate as an XML qualified name that the XML parser has already resolved — there
 * is no CURIE to resolve and no prefix table to consult. It does use this for index-declared
 * assertions, like every other converter.
 */
class ExtensionAssertionEmitter(
    /** Prefix to namespace, from wherever the route declares them. */
    private val prefixes: Map<String, String>,
    /** Base for a target written as a bare name, from `--ns-global-id`. */
    private val nsGlobalId: String?,
    private val warn: (String) -> Unit,
    private val vf: ValueFactory = SimpleValueFactory.getInstance(),
) {

    /**
     * Emits [assertions] into [into], in the [graph] named graph.
     *
     * @param subjectFor the IRI for an element as the author referred to it, or null when no such
     *   element exists in this model
     * @return how many statements were written
     */
    fun emit(
        assertions: List<ExtensionAssertion>,
        graph: IRI,
        subjectFor: (String) -> IRI?,
        into: ModelBuilder,
    ): Int {
        var written = 0
        for (assertion in assertions) {
            val subject = subjectFor(assertion.subject)
            if (subject == null) {
                // An annotation naming an element that is not there is almost always a rename that
                // left it behind, which is the failure mode of every route that refers to an
                // element rather than containing it.
                warn(
                    "${assertion.origin}: no element '${assertion.subject}' in this model, so " +
                        "<${assertion.predicate}> was not attached to anything. Check the name " +
                        "against the diagram."
                )
                continue
            }
            written += emitOne(subject, assertion, into, graph)
        }
        return written
    }

    /**
     * Emits [assertions] that are all about [subject], whatever they name as their subject string.
     *
     * For statements about a resource the converter already has in hand — the view, the model —
     * rather than about an element that has to be found by name. There is nothing to look up and so
     * nothing to fail to look up: the "no element of that name" warning cannot fire here, which is
     * the whole difference between the two entry points.
     *
     * @return how many statements were written
     */
    fun emitAbout(
        assertions: List<ExtensionAssertion>,
        graph: IRI,
        subject: IRI,
        into: ModelBuilder,
    ): Int = emit(assertions, graph, { subject }, into)

    private fun emitOne(
        subject: IRI,
        assertion: ExtensionAssertion,
        into: ModelBuilder,
        graph: IRI,
    ): Int {
        assertion.rawDirection?.let { raw ->
            warn(
                "${assertion.origin}: direction '$raw' on <${assertion.predicate}> is not one of " +
                    "${LinkDirection.ACCEPTED}. Read as Forward."
            )
        }

        // A predicate must be an IRI, so an unresolvable one has no fallback: emitting the
        // statement without its relation would assert something the author never wrote.
        val predicate = when (val resolved = resolve(assertion.predicate)) {
            is Resolution.AsIri -> vf.createIRI(resolved.iri)
            is Resolution.Unresolvable -> {
                warn(
                    "${assertion.origin}: skipped '${assertion.predicate}' on " +
                        "'${assertion.subject}' — ${resolved.reason}."
                )
                return 0
            }
        }

        if (assertion.objectIsLiteral) {
            into.namedGraph(graph).subject(subject).add(predicate, vf.createLiteral(assertion.target))
            return 1
        }

        return when (val target = resolve(assertion.target)) {
            is Resolution.AsIri -> {
                val objectIri = vf.createIRI(target.iri)
                var written = 0
                if (assertion.direction != LinkDirection.BACKWARD) {
                    into.namedGraph(graph).subject(subject).add(predicate, objectIri); written++
                }
                if (assertion.direction != LinkDirection.FORWARD) {
                    into.namedGraph(graph).subject(objectIri).add(predicate, subject); written++
                }
                written
            }
            is Resolution.Unresolvable -> {
                // Kept as a literal so nothing authored is lost, but it is a string where a
                // reference was intended, so it is reported rather than left to be discovered by a
                // query that silently matches nothing.
                warn(
                    "${assertion.origin}: '${target.raw}' on '${assertion.subject}' is not a " +
                        "resolvable IRI — ${target.reason}. Kept as a literal, so it is not a link " +
                        "in the graph."
                )
                if (assertion.direction != LinkDirection.FORWARD) warn(
                    "${assertion.origin}: only the forward triple was written for " +
                        "<${assertion.predicate}>: its target is a literal, and a literal cannot " +
                        "be the subject of the inverse."
                )
                into.namedGraph(graph).subject(subject).add(predicate, vf.createLiteral(target.raw))
                1
            }
        }
    }

    private fun resolve(raw: String): Resolution =
        ValueResolver.resolve(ExtensionValue.of(raw) { prefixes[it] }, nsGlobalId, "--ns-global-id")
}
