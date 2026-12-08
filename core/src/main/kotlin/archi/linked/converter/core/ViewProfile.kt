package archi.linked.converter.core

import org.eclipse.rdf4j.model.BNode
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.Value
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.vocabulary.RDF

/**
 * How much of a model's diagrams an output artifact carries.
 *
 * Geometry is the bulk of a converted model — for a real ArchiMate model around three quarters of
 * the triples — and a consumer that only asks "what talks to what" pays for all of it on every load.
 * A TriG consumer can shed it after loading with `DROP GRAPH <…/graph/views>`. Turtle has no graph
 * boundaries, so for those consumers the cut has to happen when the file is written, which is what
 * these profiles are for.
 *
 * Applied to the **built model**, not to what the emitters produce. One parse yields every artifact,
 * so each file is a filtered view of one graph rather than the result of a second conversion. That
 * matters beyond speed: re-running the converter per artifact stamps each file with its own
 * `prov:generatedAtTime`, so three files from one publish claim three different generation times.
 *
 * The cut is only well defined because the semantic/views boundary is now the same in every
 * converter. Before it was aligned, "drop the views graph" kept the diagrams for PlantUML and LeanIX,
 * removed them for ArchiMate, and removed half of each for BPMN — one rule with four behaviours.
 */
enum class ViewProfile(
    /** The token as written in an `--output` spec. */
    val id: String,
    /** One line for `--help`. */
    val description: String,
) {

    /** Everything the conversion produced. */
    FULL(
        "full",
        "Everything: model content, diagrams and their geometry.",
    ),

    /**
     * Diagrams and their membership, without coordinates or styling.
     *
     * Answers "what is drawn on which diagram" but not "where". Keeps `archvis:ArchNode`,
     * `archvis:Link` and their `archvis:view` / `archElement` / `archRelationship` links; drops
     * bounds, bendpoints and styles. The generalisation of ArchiMate's `--skip-visual-triples`.
     */
    NO_GEOMETRY(
        "no-geometry",
        "Diagrams and what is on them, without coordinates, bendpoints or styling.",
    ),

    /**
     * The views graph removed entirely; the `arch:View` resources stay.
     *
     * The diagrams remain nameable — type, label, viewpoint, folder — but nothing says what is on
     * them. Useful for a catalogue that lists diagrams and links out to a renderer, rather than
     * drawing them itself.
     */
    NO_VIEWS(
        "no-views",
        "Which diagrams exist, with no record of their contents.",
    ),

    /**
     * No diagrams at all: the views graph and every `arch:View` are removed.
     *
     * The architecture on its own — elements, relationships, folders and provenance. Equivalent to
     * converting with `--no-include-views` (or `--no-include-di`), but produced from the same parse
     * as every other artifact, so it agrees with them about when it was made.
     */
    NO_DIAGRAMS(
        "no-diagrams",
        "The architecture only: elements, relationships, folders, provenance.",
    ),

    ;

    /** Whether this profile changes anything, so callers can skip the copy. */
    val isFiltering: Boolean get() = this != FULL

    /**
     * [model] reduced to what this profile carries.
     *
     * Returns [model] itself for [FULL]. Otherwise builds a new model, leaving the caller's copy
     * untouched so several artifacts can be written from one conversion.
     *
     * @param nsCore the core namespace in use, since `--ns-core` is configurable and [NO_DIAGRAMS]
     *   has to recognise `arch:View`
     * @param nsCoreVis likewise for the `archvis:` terms
     */
    fun apply(model: Model, nsCore: String, nsCoreVis: String): Model {
        if (!isFiltering) return model

        val out = LinkedHashModel(model)
        model.namespaces.forEach { out.setNamespace(it) }

        val viewsGraphs = viewsContextsOf(model)

        when (this) {
            FULL -> Unit

            NO_GEOMETRY -> {
                // Remove the geometry predicates wherever they appear, then the resources that
                // existed only to carry them: the Style and Point nodes, and the rdf:List cells
                // threading the bendpoints together. Those are reached from `style` and `points`
                // rather than matched by name, since the list cells have no type.
                val carriers = mutableSetOf<Value>()
                for (p in setOf(iri(nsCoreVis, "style"), iri(nsCoreVis, "points"))) {
                    out.filter(null, p, null).forEach { carriers.add(it.`object`) }
                }
                // Removed wherever they appear rather than only inside the views graph. Geometry has
                // no business in the semantic graph — the boundary tests assert as much — so the two
                // are equivalent today, and the unscoped form still means "no geometry anywhere" if a
                // converter ever regresses.
                geometryPredicates(nsCoreVis).forEach { p -> out.remove(null, p, null) }
                carriers.filterIsInstance<Resource>().forEach { removeClosure(out, it) }
                // The closure walk follows blank nodes and a list's own cells, not every IRI, so a
                // Style or Point that is no list member and was reached by neither is swept by type.
                for (t in setOf(iri(nsCoreVis, "Point"), iri(nsCoreVis, "Style"))) {
                    out.filter(null, RDF.TYPE, t).subjects().toSet().forEach { removeClosure(out, it) }
                }
            }

            NO_VIEWS -> removeContexts(out, viewsGraphs)

            NO_DIAGRAMS -> {
                removeContexts(out, viewsGraphs)
                // Every diagram, and the folder entries that list it. The `arch:View` type is the
                // marker: `arch:Diagram` sits beside it on the same subject, so matching one is
                // enough, and matching on the type rather than the IRI shape keeps this working for
                // ArchiMate, whose view IRIs are configurable.
                val views = out.filter(null, RDF.TYPE, iri(nsCore, "View")).subjects().toSet()
                views.forEach { view ->
                    removeMembershipOf(out, view)
                    out.remove(view, null, null)
                    out.remove(null, null, view)
                }
            }
        }

        return out
    }

    private fun iri(ns: String, local: String) = SimpleValueFactoryHolder.vf.createIRI(ns, local)

    private fun geometryPredicates(nsCoreVis: String): Set<org.eclipse.rdf4j.model.IRI> = setOf(
        "bounds-x", "bounds-y", "bounds-w", "bounds-h",
        "points", "point-x", "point-y",
        "style", "fillColor", "lineColor", "fontName", "fontSize", "fontColor",
        // core-vis 0.7's
        "lineWidth", "fontStyle", "gradient", "iconColor", "textAlignment", "textPosition",
    ).map { iri(nsCoreVis, it) }.toSet()

    /**
     * Removes [subject] and, recursively, any blank node it points at and the rest of a list it is a
     * cell of.
     *
     * Style and Point nodes and rdf:List cells are only ever reachable from the resource that owns
     * them, so removing the owner's statements without them would leave the model carrying
     * unreferenced fragments — triples no query can reach and no reader can explain.
     */
    private fun removeClosure(model: Model, subject: Resource, seen: MutableSet<Resource> = mutableSetOf()) {
        if (!seen.add(subject)) return
        // Blank nodes, and a list cell's `rdf:first` and `rdf:rest` — a route's point and its next
        // cell, which the converters name with IRIs (PartIri). Not every IRI: following those would
        // walk out of the fragment being removed and into the model proper — a Point's `rdf:type
        // archvis:Point` would take the class with it, and an `archvis:archElement` the element. A
        // blank node cannot be referred to from anywhere else, and a route's cells and points are
        // referred to only by the route, so removing them is safe.
        val nested = model.filter(subject, null, null)
            .filter { it.`object` is BNode || (it.predicate in LIST_STRUCTURE && it.`object` != RDF.NIL) }
            .mapNotNull { it.`object` as? Resource }
            .toSet()
        model.remove(subject, null, null)
        model.remove(null, null, subject)
        nested.forEach { removeClosure(model, it, seen) }
    }

    /**
     * Removes the ordered folder entries that list [member].
     *
     * Folder membership is stated from both ends — the member's `dct:isPartOf` and the folder's
     * `schema:itemListElement` → `schema:ListItem` → `schema:item`. Dropping the member without its
     * list item would leave a folder listing a resource that is no longer there, which is exactly the
     * half-a-fact state the graph alignment work removed.
     */
    private fun removeMembershipOf(model: Model, member: Resource) {
        val schemaItem = SimpleValueFactoryHolder.vf.createIRI("https://schema.org/item")
        val listItems = model.filter(null, schemaItem, member).subjects().toSet()
        listItems.forEach { li ->
            model.remove(null, null, li)
            model.remove(li, null, null)
        }
    }

    private fun removeContexts(model: Model, contexts: Set<Resource>) {
        if (contexts.isEmpty()) return
        contexts.forEach { model.clear(it) }
    }

    companion object {

        /** What links an `rdf:List` cell to its member and to the next cell. */
        private val LIST_STRUCTURE = setOf(RDF.FIRST, RDF.REST)

        /** Accepted tokens, for `--help` and error messages. */
        val accepted: String get() = entries.joinToString(", ") { it.id }

        /** Collapses case and `_`/space where the canonical token has `-`, as the other enums do. */
        private fun normalise(raw: String): String =
            raw.trim().lowercase().replace(Regex("[\\s_]+"), "-")

        /** [raw] as a profile, or null when it names none. */
        fun fromString(raw: String): ViewProfile? {
            val n = normalise(raw)
            return entries.firstOrNull { it.id == n }
        }

        /**
         * The contexts holding diagram geometry, found by the graph suffix rather than by
         * enumerating models.
         *
         * One output can hold several models — BPMN and PlantUML both convert a directory into one
         * graph per model — so there is no single views graph to name. Matching
         * [IriMinting.GraphSuffix.VIEWS] finds all of them, including ArchiMate's, whose model IRI
         * does not follow `{notation}/{modelId}`.
         */
        fun viewsContextsOf(model: Model): Set<Resource> {
            val suffix = "/" + IriMinting.GraphSuffix.VIEWS
            return model.contexts().filterNotNull()
                .filter { it.stringValue().endsWith(suffix) }
                .toSet()
        }
    }
}

/** One shared value factory, so the filters do not each create their own. */
internal object SimpleValueFactoryHolder {
    val vf = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()!!
}
