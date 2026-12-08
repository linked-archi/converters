package archi.linked.converter.backstage

/**
 * A Backstage entity reference, resolved to the kind/namespace/name triplet that identifies an
 * entity in the catalog.
 *
 * Backstage lets an author write the same reference several ways, because kind and namespace are
 * often deducible. The string form is `[<kind>:][<namespace>/]<name>`, so all four of these name the
 * one entity, and the field the reference sits in supplies whatever was left out:
 *
 * ```yaml
 * spec:
 *   owner: team-payments                      # kind and namespace from the field's defaults
 *   system: default/payment-gateway           # namespace written out
 *   dependsOn:
 *     - resource:default/payment-db           # fully qualified, lowercase kind
 *     - Resource:default/payment-db           # the same reference, kind as the catalog spells it
 * ```
 *
 * Parsing them into a triplet is what makes a reference comparable to the entity it names. Comparing
 * the written strings does not: `resource:default/payment-db` and the `Resource:default/payment-db`
 * built from the entity's own `kind:` field are the same reference typed with different capitals, and
 * a converter that treats them as two things emits a relationship pointing at a node no entity
 * describes.
 *
 * The resolved triplet is also what the element IRI is minted from, in full — see [elementPath]. The
 * reference *is* the identity Backstage circulates, so it is the whole of what the address is built
 * from and the whole of what a lookup compares on.
 *
 * @see <a href="https://backstage.io/docs/features/software-catalog/references">Backstage — entity
 *      references</a>
 */
data class BackstageEntityRef(
    val kind: String,
    val namespace: String,
    val name: String,
) {

    /** The reference written out in full, as `kind:namespace/name`. */
    val ref: String get() = "$kind:$namespace/$name"

    /**
     * The identity of the referenced entity, for comparison.
     *
     * Lowercased throughout: Backstage compares the triplet case-insensitively, so the casing an
     * author happened to type is not part of what a reference means.
     */
    val key: String get() = ref.lowercase()

    /**
     * The IRI path this reference mints to — the entity reference itself, as a path:
     * `component/default/payments-service`.
     *
     * It is [key] with the `:` turned into a `/`, and that is the whole definition. Minting from the
     * same value that resolution compares on is what keeps the two from drifting: a reference and the
     * entity it names cannot mint different IRIs, because there is one function and it is this one.
     *
     * **The kind is part of the identity, not decoration.** A Backstage name is unique per kind
     * within a namespace, so `Component:default/payments-service` and `API:default/payments-service`
     * are two entities — a very common pairing, since a component and the API it provides are
     * usually named alike. An id built from namespace and name alone gives them one IRI, which then
     * carries both `bs:Component` and `bs:API`, both `spec.type` vocabularies, and every
     * relationship of both entities.
     *
     * **Three segments rather than one, because a name can contain the separator.** Backstage allows
     * `-`, `_` and `.` inside a name, so `component--default--pay--ments` cannot be split back into a
     * triplet — a consumer cannot tell a separator from a character of the name. Neither `:` nor `/`
     * is legal in a kind, a namespace or a name, so this form parses back deterministically, and no
     * percent-encoding is needed to put it in a path. Consumers that turn a path into a filesystem
     * layout get one directory level per component of the reference; see
     * [IRI path shape](../../../../../../../docs/architecture/iri-path-shape.md).
     *
     * **Lowercased, like [key] and for the same reason.** The specification compares references
     * case-insensitively, and mixed case is legal in a name, so `MyService` and `myservice` are one
     * entity and must not become two IRIs. The case the author typed is retained in `bs:kind`,
     * `bs:name` and `bs:entityRef` rather than in the address — the same split PlantUML makes when it
     * lower-cases a label into an ID and leaves `skos:prefLabel` alone.
     */
    val elementPath: String get() = key.replace(':', '/')

    companion object {

        /** The namespace Backstage assumes when a reference or an entity omits one. */
        const val DEFAULT_NAMESPACE = "default"

        /** The reference that names [entity] itself. */
        fun of(entity: BackstageEntity): BackstageEntityRef =
            BackstageEntityRef(entity.kind, entity.namespace, entity.name)

        /**
         * Reads a string reference, filling in what it omits.
         *
         * @param raw the reference as written in the catalog, in any of the forms above.
         * @param defaultKind the kind to assume when the reference omits it — the field's documented
         *   default, e.g. `Group` for `spec.owner`.
         * @param defaultNamespace the namespace to assume when the reference omits it. Backstage
         *   defaults this to the *referring* entity's namespace, which is [DEFAULT_NAMESPACE] for
         *   most catalogs.
         * @return the resolved triplet, or `null` if the reference is empty or has an empty part.
         */
        fun parse(
            raw: String,
            defaultKind: String,
            defaultNamespace: String = DEFAULT_NAMESPACE,
        ): BackstageEntityRef? {
            val text = raw.trim()
            if (text.isEmpty()) return null

            // Split on the first colon only: the kind cannot contain one, a name can.
            val colon = text.indexOf(':')
            val kind = if (colon >= 0) text.substring(0, colon).trim() else defaultKind
            val rest = if (colon >= 0) text.substring(colon + 1).trim() else text

            val slash = rest.indexOf('/')
            val namespace = if (slash >= 0) rest.substring(0, slash).trim() else defaultNamespace
            val name = if (slash >= 0) rest.substring(slash + 1).trim() else rest

            if (kind.isEmpty() || namespace.isEmpty() || name.isEmpty()) return null
            return BackstageEntityRef(kind, namespace, name)
        }
    }
}
