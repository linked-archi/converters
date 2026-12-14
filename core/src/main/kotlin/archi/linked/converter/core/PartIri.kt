package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.SimpleValueFactory

/**
 * IRIs for the nodes a converter writes as **parts of another resource** — a folder's list entries, a
 * placement's style, the cells and points of a line's route, a property pair, a tag — so that no
 * converter writes a blank node.
 *
 * ## Why not blank nodes
 *
 * A blank node has no name outside the file it is written in: a parser gives it a fresh label every
 * time, and two runs of the same conversion label it differently. That costs every consumer that
 * compares one version of a graph with another, which is most of them:
 *
 * - **Merging.** A three-way merge of two versions of a model matches triples, and a triple about a
 *   blank node matches nothing in the other version — it shows as removed on one side and added on the
 *   other, and the merge keeps both copies: two styles on one node, two entries for one folder member.
 *   la-gram asks before saving a model with blank nodes to Git for exactly this reason.
 * - **Collaboration.** A shared room synchronises a model triple by triple, keyed by the triples'
 *   text, and a blank node has no identity outside the store that minted it.
 * - **Diffs.** Two conversions of an unchanged source differed on every blank-node line, so committing
 *   generated graphs and reading `git diff` showed churn rather than change (ADR 0008, decision 7).
 * - **Addressing.** Nothing outside the file can point at a blank node: not an annotation, not a
 *   review comment, not an editor changing one style rather than copying it.
 *
 * ## The pattern
 *
 * A part is named under its **owner**, the resource it belongs to, by what makes it that part:
 *
 * ```
 * {owner}/{segment}/{key}      the owner is named by a path: an element, a folder, a relationship
 * {shape}-{segment}-{key}      the owner is a shape, named in its view's fragment: {view}#node-{id}
 * ```
 *
 * | Node | IRI | Keyed by |
 * |------|-----|----------|
 * | folder entry, `schema:ListItem` | `{folder}/item/{digest}` | the member it lists |
 * | style, `arch-vis:Style` | `{shape}-style` | nothing — a shape has one |
 * | route cell, the `rdf:List` of `arch-vis:points` | `{link}-points-{i}` | its position, from 0 |
 * | route point, `arch-vis:Point` | `{link}-point-{i}` | its position, from 0 |
 * | label of a shape, `arch-vis:LabelNode` | `{shape}-label` | nothing — a shape has one |
 * | property pair, `schema:PropertyValue` | `{owner}/property/{digest}` | what it says |
 * | any other part | `{owner}/{kind}/{digest}`, `{shape}-{kind}-{digest}` | its key in the source, else what it says |
 *
 * Under a path, slashes: the owner's IRI is already a path, so a part sits a level below its owner and
 * cannot take the IRI of a resource beside it.
 *
 * After the `#`, dashes. A Turtle prefixed name holds a `-` as it is and a `/` only as `\/`, so with a
 * prefix bound to `{view}#` a route point is `mv3ef7da72:link-c1-point-0`. Which shape a part belongs to
 * is read from the triples (`arch-vis:style`, `arch-vis:points`, `rdf:first`, `rdf:rest`,
 * `arch-vis:label`), not from its name. A dash can run a part into another shape's name — point 0 of link
 * `c1` is `#link-c1-point-0`, the IRI of a link whose id is `c1-point-0` — so [ShapeRegistry] fails a
 * conversion in which a shape's id would make it one.
 *
 * ## Why a digest, and what it is over
 *
 * A position would be shorter, but it is not what identifies most parts. Two branches that each add a
 * member to a folder would both write `item/5`, and a merge would give that one entry two members; a
 * value inserted before a property pair would renumber every pair after it. So a part with no position
 * of its own is keyed by **content** — the member a folder entry lists, the key and value of a pair —
 * and the same content gives the same IRI in every run.
 *
 * The digest is [IriSegment.digest] over the owner, the kind and the content, so a segment is not
 * shared between two owners: one person's subscriptions on two fact sheets do not carry one
 * recognisable segment. Two parts of one owner that say exactly the same thing get one IRI, which loses
 * nothing: as blank nodes they were redundant copies of one statement, and RDF does not tell them apart.
 *
 * Route cells and points are the exception: an `rdf:List` cell *is* a position, so it is keyed by one,
 * and a point is the point at that position.
 */
object PartIri {

    private val vf: ValueFactory = SimpleValueFactory.getInstance()

    /** The entry of [folder]'s `schema:itemListElement` that lists [member]. */
    fun listItem(folder: IRI, member: IRI): IRI = part(folder, "item", member.stringValue())

    /** The `arch-vis:style` of a node or a link. */
    fun style(placement: IRI): IRI = under(placement, "style")

    /** The cell at [index], from 0, of the `rdf:List` that is [link]'s `arch-vis:points`. */
    fun routeCell(link: IRI, index: Int): IRI = under(link, "points", index.toString())

    /** The `arch-vis:Point` at [index], from 0, of [link]'s route. */
    fun routePoint(link: IRI, index: Int): IRI = under(link, "point", index.toString())

    /** The `arch-vis:LabelNode` a node's or a line's label is drawn as: BPMN's `BPMNLabel`. */
    fun label(shape: IRI): IRI = under(shape, "label")

    /**
     * A `schema:PropertyValue` on [owner] — through `schema:additionalProperty` — keyed by everything it
     * carries, in the order schema.org lists them.
     *
     * One function for every converter that writes the pair, so a pair is named the same way whichever
     * wrote it.
     *
     * A [language] the value is written in is part of what the pair says, after the rest and in lower
     * case, as a literal carries it: the same text in two languages is two pairs. A value in no language
     * is keyed without one, so a pair that had none keeps its IRI; a pair with no value has no language.
     */
    fun propertyValue(
        owner: IRI,
        propertyId: String?,
        name: String?,
        value: String?,
        description: String? = null,
        language: String? = null,
    ): IRI {
        val tag = if (value == null) null else language?.trim()?.lowercase()?.ifEmpty { null }
        return part(owner, "property", propertyId, name, value, description, *listOfNotNull(tag).toTypedArray())
    }

    /**
     * The part of the pair [pair] that holds a value of it that is an amount in a currency — a
     * `schema:MonetaryAmount` —: `{pair}/value/{digest}`, keyed by the amount and the currency. The
     * segment `value` is the property it hangs on, as `property` is the pair's.
     */
    fun propertyAmount(pair: IRI, amount: String, currency: String): IRI = part(pair, "value", amount, currency)

    /**
     * A part of [owner] of the given [kind], keyed by [key].
     *
     * Pass the part's own identifier when the source gives it one — a tag's id — so that changing what
     * the part says changes its values rather than its IRI; otherwise everything it says, absent values
     * included, so different parts never share an IRI.
     *
     * @param kind a path segment naming what the part is (`link`, `tag`, `subscription`): letters,
     *   digits and `-` only, since it is written into the IRI as it is
     */
    fun part(owner: IRI, kind: String, vararg key: String?): IRI {
        require(KIND.matches(kind)) { "A part's kind is a plain path segment, was '$kind'" }
        val digest = IriSegment.digest(encode(owner.stringValue(), kind, *key))
        return under(owner, kind, digest)
    }

    /**
     * The shape [iri] would be a part of, were it one: [iri] less a part's name — `-style`, `-label`,
     * `-points-{i}` or `-point-{i}` — when it is in a fragment; else null. [ShapeRegistry] uses it to keep a
     * shape's name from being another shape's part.
     */
    fun shapeOwner(iri: String): String? = SHAPE_PART.matchEntire(iri)?.groupValues?.get(1)

    /** [segments] under [owner]: each after a `/` below a path, after a `-` in a shape's fragment. */
    private fun under(owner: IRI, vararg segments: String): IRI {
        val name = owner.stringValue()
        val separator = if ('#' in name) "-" else "/"
        return vf.createIRI(name + segments.joinToString("") { separator + it })
    }

    private val SHAPE_PART = Regex("(.*#.*)-(?:style|label|points-[0-9]+|point-[0-9]+)")

    /**
     * [parts] as one string from which they could be read back: each as its length, `:`, itself and
     * `;`, and an absent one as `-;`.
     *
     * What [part] digests, so that no two different keys give one input — `("ab", "c")` and
     * `("a", "bc")`, or a missing value and an empty one. Public for a key that is itself a structure,
     * a nested group, which can encode its parts and pass the result as one.
     */
    fun encode(vararg parts: String?): String = buildString {
        for (p in parts) if (p == null) append("-;") else append(p.length).append(':').append(p).append(';')
    }

    private val KIND = Regex("[A-Za-z0-9-]+")
}
