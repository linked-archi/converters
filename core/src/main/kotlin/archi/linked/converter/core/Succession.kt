package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory

/**
 * Emits the triples relating a retired diagram to the one that replaced it.
 *
 * Deliberately not [IdentityAliases], though the two look similar. An alias is the *same* resource
 * under a previously published name, so it carries `owl:sameAs`: the two IRIs denote one thing.
 * A successor is a *different* resource — a new diagram that supersedes an old one — so asserting
 * `owl:sameAs` would merge two diagrams that are not the same, and any reasoner would then collapse
 * their elements too. Only the replacement relation is emitted:
 *
 * ```trig
 * <…/view/order-flow-v1> dct:isReplacedBy <…/view/order-flow-v2> .
 * <…/view/order-flow-v2> dct:replaces     <…/view/order-flow-v1> .
 * ```
 *
 * See [ADR 0004](../../../../../../../docs/architecture/decisions/0004-lifecycle-states.md).
 */
object Succession {

    private val vf = SimpleValueFactory.getInstance()
    private val dctReplaces = vf.createIRI("http://purl.org/dc/terms/replaces")
    private val dctIsReplacedBy = vf.createIRI("http://purl.org/dc/terms/isReplacedBy")

    /**
     * The IRI of the successor [meta] declares, or null when it declares none.
     *
     * The level rule matches `formerIds:`: on a view entry the successor is another view of the
     * same model, in the flat schema it is another model. Minting the wrong level would produce a
     * reference to a resource that exists at neither.
     */
    fun successorIri(
        meta: ModelMetadata?,
        baseIri: String,
        notation: String,
    ): IRI? {
        val successor = meta?.supersededBy ?: return null
        return if (meta.viewId != null) {
            IriMinting(vf, baseIri, notation, meta.modelId).viewIri(successor)
        } else {
            IriMinting(vf, baseIri, notation, successor).modelIri()
        }
    }

    /**
     * @param graph the named graph to write into, normally the model's provenance graph
     * @param retired the diagram being replaced
     * @param successor the diagram to read instead
     */
    fun emit(graph: IRI, retired: IRI, successor: IRI): Model {
        val model = LinkedHashModel()
        if (retired == successor) return model
        model.add(retired, dctIsReplacedBy, successor, graph)
        model.add(successor, dctReplaces, retired, graph)
        return model
    }
}
