package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory

/**
 * What every converter states about a model's identity (DD-41).
 *
 * - **Its namespace**, on the model in the model graph, with VANN, as every Linked.Archi tool states it:
 *   `vann:preferredNamespaceUri` and `vann:preferredNamespacePrefix`. A reader finds the model a resource
 *   is in by this namespace rather than by taking the IRI apart.
 * - **The IRI it had before DD-41**, `{base}{notation}/{modelId}`, aliased to `{ns}model` in the
 *   provenance graph on every run ([IdentityAliases], ADR 0003), so that a consumer holding the old IRI
 *   still reaches the model.
 */
object ModelIdentity {

    /** The prefix a model declares for its namespace: `m`, as la-gram's models do. */
    const val PREFIX = "m"

    /** The VANN vocabulary, which every converter binds to `vann:`. */
    const val VANN = "http://purl.org/vocab/vann/"

    private val vf = SimpleValueFactory.getInstance()
    private val vannUri = vf.createIRI(VANN, "preferredNamespaceUri")
    private val vannPrefix = vf.createIRI(VANN, "preferredNamespacePrefix")

    /** The VANN namespace of [model], `{ns}`, into [modelGraph]. */
    fun namespace(model: IRI, namespace: String, modelGraph: IRI): Model = LinkedHashModel().apply {
        add(model, vannUri, vf.createLiteral(namespace), modelGraph)
        add(model, vannPrefix, vf.createLiteral(PREFIX), modelGraph)
    }

    /** The namespace into [modelGraph], and the alias from [legacy] to [model] into [provenanceGraph]. */
    fun statements(model: IRI, namespace: String, legacy: IRI, modelGraph: IRI, provenanceGraph: IRI): Model =
        namespace(model, namespace, modelGraph).apply { addAll(IdentityAliases.emit(provenanceGraph, model, legacy)) }

    /** [statements] for the model [mint] names. */
    fun statements(mint: IriMinting, modelGraph: IRI, provenanceGraph: IRI): Model =
        statements(mint.modelIri(), mint.namespace(), mint.legacyModelIri(), modelGraph, provenanceGraph)
}
