package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory

/**
 * Emits the triples relating a superseded IRI to the one that replaced it.
 *
 * A consumer holding a previously published IRI has no way to reach the current resource unless
 * the graph says the two are the same. These triples say it in both directions:
 * `dct:replaces` from the current resource, `owl:sameAs` and `dct:isReplacedBy` from the
 * superseded one.
 *
 * An alias resolves to the current resource and is never minted for new content, so it points
 * backwards only. See
 * [ADR 0003](../../../../../../../docs/architecture/decisions/0003-identity-change.md).
 */
object IdentityAliases {

    private val vf = SimpleValueFactory.getInstance()
    private val dctReplaces = vf.createIRI("http://purl.org/dc/terms/replaces")
    private val dctIsReplacedBy = vf.createIRI("http://purl.org/dc/terms/isReplacedBy")
    private val owlSameAs = vf.createIRI("http://www.w3.org/2002/07/owl#sameAs")

    /**
     * @param graph the named graph to write into, normally the model's provenance graph
     * @param current the IRI in use now
     * @param superseded the IRI previously published for the same resource
     */
    fun emit(graph: IRI, current: IRI, superseded: IRI): Model {
        val model = LinkedHashModel()
        if (current == superseded) return model
        model.add(current, dctReplaces, superseded, graph)
        model.add(superseded, owlSameAs, current, graph)
        model.add(superseded, dctIsReplacedBy, current, graph)
        return model
    }
}
