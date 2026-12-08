package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI

/**
 * The shapes a conversion names, so that two shapes of one view never get one IRI (DD-41).
 *
 * A shape is named in its view by the source's id for it, or, where the source gives none, by the
 * element or relationship it shows. Two drawings of one element in one view would then be one node, and
 * one of the two positions would be silently lost; the conversion fails instead and says which.
 *
 * One registry per conversion. A shape claimed again by the same source shape — a view emitted twice
 * from two input files that both hold it — is the same shape and is accepted.
 *
 * A shape's parts are joined to it with `-` ([PartIri]), so a shape whose id is another shape's id and a
 * part's name — node `n1-style` beside node `n1`, link `c1-point-0` beside link `c1` — would take the IRI
 * of that shape's part. The conversion fails then too, whether or not the other shape has that part, so
 * the name a shape gets does not depend on its neighbours' styles and routes.
 */
class ShapeRegistry {

    private val claimed = HashMap<String, String>()

    /** Claimed shapes whose name is another shape's part name, by that other shape's IRI. */
    private val partLike = HashMap<String, String>()

    /**
     * Claims [iri] for the source shape [source] names (its id in the source, or what it shows).
     *
     * @throws IllegalArgumentException when another source shape already has [iri], or [iri] is the IRI a
     *   part of another claimed shape is named by
     */
    fun claim(iri: IRI, source: String) {
        val name = iri.stringValue()
        val previous = claimed.putIfAbsent(name, source)
        require(previous == null || previous == source) {
            "Two shapes of one view get one IRI, $name: '$previous' and '$source'. " +
                "A shape is named in its view by what it shows, so a view may draw an element or a relationship once."
        }
        if (previous != null) return
        PartIri.shapeOwner(name)?.let { owner ->
            claimed[owner]?.let { other -> throw collision(name, source, owner, other) }
            partLike[owner] = name
        }
        partLike[name]?.let { part -> throw collision(part, claimed.getValue(part), name, source) }
    }

    private fun collision(part: String, partSource: String, owner: String, ownerSource: String) =
        IllegalArgumentException(
            "Shape '$partSource' gets $part, the IRI a part of shape '$ownerSource' ($owner) is named by. " +
                "After a view's '#', names are joined with '-', so a shape's id may not be another shape's id " +
                "followed by -style, -label, -points-{i} or -point-{i}."
        )
}
