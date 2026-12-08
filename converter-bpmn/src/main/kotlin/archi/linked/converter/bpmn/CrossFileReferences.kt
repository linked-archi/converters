package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Statement

/**
 * Joins the references between files converted in one run.
 *
 * A QName reference into an imported file is kept as [BpmnXmlToRdfConverter.importedElementIri] —
 * `{namespace}#{id}` — because a file converted on its own cannot know what IRI the other file's
 * element will have (BPMN 2.0.2 §15.3.1–15.3.2). When the run converts that file too, it can: the file
 * declares the namespace as its `targetNamespace`, and its emitter recorded the IRI of every id. So the
 * reference is replaced by that IRI, and the two files come out connected, as one model or as two.
 *
 * Only a reference whose file is in the run is joined; any other stays `{namespace}#{id}` for a later
 * join. Files may share a namespace — every file bpmn.io writes has the same one — so a reference is
 * joined only where exactly one file of the run defines its id under that namespace; where several do,
 * it is left as written and reported, since joining it to either would be a guess.
 */
object CrossFileReferences {

    /** One converted file: its `targetNamespace`, and the IRI its emitter gave each BPMN id. */
    data class ConvertedFile(val name: String, val targetNamespace: String?, val ids: Map<String, IRI>)

    /** The `targetNamespace` a converted file declared, as the CMOF layer recorded it on its `definitions`. */
    fun targetNamespaceOf(cmofModel: Model): String? =
        cmofModel.filter(null, TARGET_NAMESPACE, null).objects().firstOrNull()?.stringValue()?.trim()

    /** Joins every reference into a file of [files] in [model]; returns how many IRIs were joined. */
    fun resolve(model: Model, files: List<ConvertedFile>, baseIri: String, warn: (String) -> Unit): Int {
        val definedBy = mutableMapOf<IRI, MutableMap<IRI, String>>()
        for (file in files) {
            val namespace = file.targetNamespace ?: continue
            for ((id, iri) in file.ids) {
                val key = BpmnXmlToRdfConverter.importedElementIri(namespace, id, baseIri) ?: continue
                definedBy.getOrPut(key) { mutableMapOf() }[iri] = file.name
            }
        }
        if (definedBy.isEmpty()) return 0

        val referenced = model.flatMap { listOf(it.subject, it.`object`) }.filterIsInstance<IRI>().filter { it in definedBy }.toSet()
        val joined = mutableMapOf<IRI, IRI>()
        for (reference in referenced) {
            val candidates = definedBy.getValue(reference)
            if (candidates.size == 1) {
                joined[reference] = candidates.keys.single()
            } else {
                warn(
                    "<$reference> names an element that ${candidates.size} files of this run define " +
                        "under the same namespace (${candidates.values.sorted().joinToString(", ")}), so " +
                        "it was left as written: joining it to one would be a guess. Give the files " +
                        "distinct targetNamespaces."
                )
            }
        }
        if (joined.isEmpty()) return 0

        fun isJoined(value: Any): Boolean = value is IRI && value in joined
        val affected: List<Statement> = model.filter { isJoined(it.subject) || isJoined(it.`object`) }
        model.removeAll(affected.toSet())
        for (st in affected) {
            val subject = (st.subject as? IRI)?.let(joined::get) ?: st.subject
            val obj = (st.`object` as? IRI)?.let(joined::get) ?: st.`object`
            if (st.context == null) model.add(subject, st.predicate, obj) else model.add(subject, st.predicate, obj, st.context)
        }
        return joined.size
    }

    private val TARGET_NAMESPACE = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        .createIRI(MetaModel.INFRA_BASE, "targetNamespace")
}
