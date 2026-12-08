package archi.linked.converter.structurizr

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.ValueFactory

/**
 * The terms `structurizr2linkedarchi` emits, and the rules for the ones it has to mint.
 *
 * Two published namespaces, split the way the documents themselves are split:
 *
 * - `c4:` ([NS_C4]) is the abstract C4 model — `c4:Person`, `c4:SoftwareSystem`, `c4:Container`,
 *   `c4:Component`, `c4:Using`. Notation-independent, and deliberately silent about tooling.
 * - `structurizr:` ([NS_STRUCTURIZR]) is Structurizr's deployment extension, which imports C4 and
 *   adds what C4 leaves out: `structurizr:DeploymentNode`, `structurizr:InfrastructureNode`,
 *   `structurizr:Deployment`, `structurizr:instances`, `structurizr:environment`. The C4 ontology's
 *   own description names this document and says why the split exists.
 *
 * Before this existed, every term was a `vf.createIRI(C4_NS, …)` call inline in the emitter, and the
 * deployment half was not emitted at all: a deployment node came out as `c4:SoftwareSystem` under a
 * comment reading `// fallback`, which is what an untyped element looks like once a converter has run
 * out of vocabulary. The extension ontology was published the whole time.
 *
 * ## Workspace properties
 *
 * A Structurizr `properties` map is an arbitrary `Map<String, String>`, so most of what an author
 * writes there has no published term and cannot have one — the keys are chosen per organisation.
 * [propertyPredicate] settles where each key goes, and the order matters because the earlier cases
 * are the ones that carry meaning beyond "some string an author attached":
 *
 * | Key | Emitted as | Requires |
 * |-----|-----------|----------|
 * | `structurizr.dsl.identifier` | `dct:identifier`, and optionally the IRI segment | — |
 * | `@id` | `owl:sameAs <nsGlobalId + value>` | `--ns-global-id` |
 * | `@type` | an extra `rdf:type` | — |
 * | `prefix:local` | `<namespace(prefix)>local` | prefix in `--type-mapping` |
 * | `:local` | `vocab:local` | `--ns-vocab` |
 * | anything else | `vocab:key` | `--ns-vocab` |
 * | anything else | `schema:additionalProperty` pair, `{subject}/property/{digest}` | — |
 *
 * The dispatch is the ArchiMate converter's, which had the only implementation of this in the
 * project, with one deliberate difference: a plain key becomes `vocab:key` when `--ns-vocab` is set,
 * rather than going straight to the pair form. ArchiMate reserves direct predicates for keys
 * written `:likeThis` because an Archi model's property keys are free text an author types into a
 * dialogue, often with spaces. A Structurizr workspace's keys come from DSL source or an export
 * script, so `architect` and `leanIXUrl` are already identifier-shaped and asking an author to
 * rewrite them as `:architect` would be a tax with nothing behind it.
 *
 * Nothing is dropped either way. Without `--ns-vocab` a plain key still reaches the graph through
 * `schema:additionalProperty`, so the choice is between a queryable predicate and a reified pair —
 * not between keeping the value and losing it. That is the difference from the LeanIX converter,
 * where a workspace-defined field genuinely is dropped without a namespace: there the values arrive
 * from a tenant's own schema with no key to reify.
 */
class StructurizrVocabulary(
    vf: ValueFactory,
    nsC4: String = NS_C4,
    nsStructurizr: String = NS_STRUCTURIZR,
) {

    // ── C4: the abstract model ───────────────────────────────────────────────────

    val person: IRI = vf.createIRI(nsC4, "Person")
    val softwareSystem: IRI = vf.createIRI(nsC4, "SoftwareSystem")
    val container: IRI = vf.createIRI(nsC4, "Container")
    val component: IRI = vf.createIRI(nsC4, "Component")

    val using: IRI = vf.createIRI(nsC4, "Using")
    val uses: IRI = vf.createIRI(nsC4, "uses")

    /**
     * `c4:qualifiedUsing` — from the source element to the [using] resource that describes the edge.
     *
     * Published alongside [uses] with `arch:unqualifiedForm c4:uses`, and the counterpart to
     * `arch:source` on the resource: without it a consumer holding an element has no hop to the
     * relationships leaving it, only a scan of every `arch:source` in the graph.
     */
    val qualifiedUsing: IRI = vf.createIRI(nsC4, "qualifiedUsing")

    val technology: IRI = vf.createIRI(nsC4, "technology")
    val hasContainer: IRI = vf.createIRI(nsC4, "hasContainer")
    val hasComponent: IRI = vf.createIRI(nsC4, "hasComponent")

    // ── Structurizr: the deployment extension ────────────────────────────────────

    val deploymentNode: IRI = vf.createIRI(nsStructurizr, "DeploymentNode")
    val infrastructureNode: IRI = vf.createIRI(nsStructurizr, "InfrastructureNode")

    /**
     * `structurizr:Deployment` — a container deployed on a deployment node.
     *
     * This is what a workspace's `containerInstances` become. Structurizr writes an instance as an
     * element with its own id and a `containerId` pointing at the container it instantiates, but the
     * published extension declares no `ContainerInstance` class — it declares this relationship, from
     * `c4:Container` to `structurizr:DeploymentNode`, and `structsh:DeploymentShape` constrains both
     * endpoints to exactly that. So an instance is emitted as the relationship it stands for rather
     * than as an element of a class nothing publishes.
     */
    val deployment: IRI = vf.createIRI(nsStructurizr, "Deployment")

    /** The unqualified form of [deployment], for `--emit-direct-rel-triples`. */
    val deployedOn: IRI = vf.createIRI(nsStructurizr, "deployedOn")

    /**
     * `structurizr:qualifiedDeployment` — from the deployed container to its [deployment] resource.
     *
     * The deployment counterpart of [qualifiedUsing], published in the extension with
     * `arch:unqualifiedForm structurizr:deployedOn`. Kept distinct from [qualifiedUsing] for the same
     * reason the unqualified forms are: one predicate for both would say a container *uses* the node
     * it runs on.
     */
    val qualifiedDeployment: IRI = vf.createIRI(nsStructurizr, "qualifiedDeployment")

    /** `structurizr:instances` — replica count on a deployment node, `xsd:integer`. */
    val instances: IRI = vf.createIRI(nsStructurizr, "instances")

    /** `structurizr:environment` — the deployment environment a node belongs to, `xsd:string`. */
    val environment: IRI = vf.createIRI(nsStructurizr, "environment")

    // ── External ─────────────────────────────────────────────────────────────────

    /**
     * `dct:identifier` — the name the author gave the element in the DSL.
     *
     * Not a second `skos:notation`. The notation carries the workspace's numeric id, and two values
     * under one predicate on one subject with nothing to tell them apart is the collision this
     * project has already had to unpick from `dct:created` and `dct:creator`. `dct:identifier` is
     * also the predicate the Backstage converter aligned `bs:entityRef` to, for the same reason: it
     * is the stable name a human and a cross-source join both use.
     */
    val dctIdentifier: IRI = vf.createIRI("http://purl.org/dc/terms/identifier")

    /**
     * `dct:type` — a custom element's own `metadata` token, kept whether or not a class was found.
     *
     * The same treatment the LeanIX converter gives a fact sheet type its ontology does not declare:
     * the author wrote `element "Amazon S3" "Infrastructure"` and `Infrastructure` is the only
     * statement of kind in the file, so losing it would make the element indistinguishable from every
     * other custom element in the graph. Kept as a literal rather than resolved to an IRI because
     * nothing declares what the token means — `--type-mapping` is how a user says.
     *
     * Not `skos:notation`, which carries the workspace's numeric id, and not `c4:technology`, which is
     * C4's term for how a container is built rather than what an out-of-model element is.
     */
    val dctType: IRI = vf.createIRI("http://purl.org/dc/terms/type")

    val schemaAdditionalProperty: IRI = vf.createIRI("https://schema.org/additionalProperty")
    val schemaPropertyValue: IRI = vf.createIRI("https://schema.org/PropertyValue")
    val schemaName: IRI = vf.createIRI("https://schema.org/name")
    val schemaValue: IRI = vf.createIRI("https://schema.org/value")

    /**
     * `schema:url` — a link to a page about the subject, from the DSL's `url` keyword.
     *
     * The predicate the LeanIX converter already uses for a fact sheet's page in its workspace, with
     * the same `xsd:anyURI` literal. Structurizr allows one `url` per model item, so there is no
     * multiplicity to resolve.
     */
    val schemaUrl: IRI = vf.createIRI("https://schema.org/url")

    /**
     * `schema:propertyID` — which kind of annotation a [schemaPropertyValue] node is.
     *
     * Set to [PERSPECTIVE_PROPERTY_ID] on a perspective, so perspectives are selectable without
     * inventing a predicate for them. The ArchiMate converter already puts this property on the same
     * kind of node, for the property-definition reference an Archi model carries.
     */
    val schemaPropertyId: IRI = vf.createIRI("https://schema.org/propertyID")

    /** `schema:description` — a perspective's description, beside its name and value. */
    val schemaDescription: IRI = vf.createIRI("https://schema.org/description")

    // ── Documentation: `!docs` ───────────────────────────────────────────────────

    /**
     * `schema:subjectOf` — links an element to a document *about* it.
     *
     * schema.org defines it as "a CreativeWork or Event about this Thing", which is what a
     * documentation section is: authored prose whose subject is the element it hangs off. It is the
     * inverse of `schema:about`, so a consumer can traverse either way.
     *
     * Not `skos:definition`, which already carries the element's one-line `description`. Two values
     * under one predicate on one subject with nothing to tell them apart is a collision this project
     * has had to unpick before, and a page of Markdown is not a definition.
     */
    val schemaSubjectOf: IRI = vf.createIRI("https://schema.org/subjectOf")

    /** `schema:CreativeWork` — the class of one documentation section. */
    val schemaCreativeWork: IRI = vf.createIRI("https://schema.org/CreativeWork")

    /** `schema:text` — a section's or decision's content, as the author wrote it. */
    val schemaText: IRI = vf.createIRI("https://schema.org/text")

    /**
     * `schema:encodingFormat` — the media type of authored content.
     *
     * `text/markdown` is registered by RFC 7763; `text/asciidoc` is unregistered but conventional and
     * is what AsciiDoc tooling uses. The alternative is republishing Structurizr's own enum name,
     * which says nothing to a consumer that has not read its documentation.
     */
    val schemaEncodingFormat: IRI = vf.createIRI("https://schema.org/encodingFormat")

    /** `schema:position` — the order the author gave a section, which prose depends on. */
    val schemaPosition: IRI = vf.createIRI("https://schema.org/position")

    // ── Decisions: `!adrs` ───────────────────────────────────────────────────────

    /**
     * `ad:Decision` — an architecture decision record, from `documentation.decisions[]`.
     *
     * From the published `arch-decision` ontology, which this project already registers as an asset.
     * It is the one Structurizr construct that needed no design work: `ad:Decision` is
     * `rdfs:subClassOf arch:Element`, `ad:decisionState` ranges over exactly the five states
     * Structurizr writes, and `ad:relatedConcept` ranges over `arch:ModelConcept` — so "which
     * decisions affect this container" is answerable in published terms alone.
     *
     * Note what this makes this converter: the first to emit `ad:` subjects rather than merely link to
     * them. `PublishedAssets.ARCH_DECISION_ONTOLOGY` records that the converters "only ever link to
     * one", which held while `!adrs` was unread — a Structurizr workspace carries the records inline,
     * so a converted one now holds them.
     */
    val decision: IRI = vf.createIRI(NS_ARCH_DECISION, "Decision")

    /** `ad:decisionState` — the record's current state, one of [DECISION_STATES]. */
    val decisionStatePredicate: IRI = vf.createIRI(NS_ARCH_DECISION, "decisionState")

    /** `ad:relatedConcept` — the model concept a decision is about. Range `arch:ModelConcept`. */
    val relatedConcept: IRI = vf.createIRI(NS_ARCH_DECISION, "relatedConcept")

    /** `ad:relatedDecision` — the general link between two decisions, superproperty of the two below. */
    val relatedDecision: IRI = vf.createIRI(NS_ARCH_DECISION, "relatedDecision")

    /** `ad:supersededBy` — pairs with the `ad:Superseded` state. */
    val supersededBy: IRI = vf.createIRI(NS_ARCH_DECISION, "supersededBy")

    /** `ad:replaces` — the inverse of [supersededBy]. */
    val replaces: IRI = vf.createIRI(NS_ARCH_DECISION, "replaces")

    /**
     * `ad:justificationDocument` — the document recording why a decision was made.
     *
     * Range `schema:CreativeWork`, which is what a Structurizr ADR's body becomes. The sibling
     * `ad:justification` takes rationale prose as a bare `xsd:string`, with nowhere to record that the
     * prose is Markdown; a document can carry `schema:encodingFormat`, so the reference form is the one
     * that keeps everything the workspace said.
     */
    val justificationDocument: IRI = vf.createIRI(NS_ARCH_DECISION, "justificationDocument")

    /** `dct:date` — the date an ADR carries. */
    val dctDate: IRI = vf.createIRI("http://purl.org/dc/terms/date")

    /**
     * The five published `ad:DecisionState` individuals, by the workspace token that names each.
     *
     * Built eagerly like every other term here, so the whole vocabulary this class stands for exists
     * as soon as it is constructed.
     */
    private val decisionStates: Map<String, IRI> =
        DECISION_STATES.mapValues { (_, local) -> vf.createIRI(NS_ARCH_DECISION, local) }

    /** The `ad:DecisionState` individual for a workspace's status token, or null if unrecognised. */
    fun decisionStateIri(token: String): IRI? = decisionStates[token.trim().lowercase()]

    companion object {
        const val NS_C4 = "https://meta.linked.archi/c4/onto#"
        const val NS_STRUCTURIZR = "https://meta.linked.archi/c4/structurizr#"

        /** The published architecture decision ontology — `ad:Decision` and its state vocabulary. */
        const val NS_ARCH_DECISION = "https://meta.linked.archi/arch-decision#"

        const val PREFIX_C4 = "c4"
        const val PREFIX_STRUCTURIZR = "structurizr"
        const val PREFIX_ARCH_DECISION = "ad"

        /**
         * `schema:propertyID` marking a [schemaPropertyValue] node as a perspective.
         *
         * A perspective and a workspace property both land under `schema:additionalProperty`, which is
         * right — schema.org defines it as "an additional characteristic of the entity", and both are
         * that. But a consumer asking "what perspectives does this element carry" needs to tell them
         * apart, and the only honest discriminator is one the converter states itself. Namespaced with
         * the tool's name so it cannot collide with an author's own property key.
         */
        const val PERSPECTIVE_PROPERTY_ID = "structurizr.perspective"

        /**
         * Structurizr's ADR status tokens, mapped onto the published `ad:DecisionState` individuals.
         *
         * A one-to-one transcription rather than an interpretation: Structurizr's own ADR tooling uses
         * Proposed, Accepted, Superseded, Deprecated and Rejected, and `arch-decision` declares an
         * individual for each of exactly those five. Matched case-insensitively because the status is a
         * free-text field in the workspace schema and an author writing `accepted` means the same
         * thing.
         *
         * A token outside the set is **not** mapped. The published shapes constrain `ad:decisionState`
         * with `sh:in` over the five, so minting `ad:Whatever` would produce a violation from correct
         * input; the raw token is kept on `dct:type` instead and the run says so.
         */
        val DECISION_STATES = mapOf(
            "proposed" to "Proposed",
            "accepted" to "Accepted",
            "superseded" to "Superseded",
            "deprecated" to "Deprecated",
            "rejected" to "Rejected",
        )

        /** Media type for a documentation `format`, or null when the workspace named none we know. */
        fun mediaType(format: String?): String? = when (format?.trim()?.lowercase()) {
            "markdown" -> "text/markdown"
            "asciidoc" -> "text/asciidoc"
            else -> null
        }

        /**
         * The property key Structurizr writes the DSL identifier into.
         *
         * Every element exported from a `.dsl` carries it, and it is the only name in the workspace an
         * author actually chose: the `id` beside it is a counter the tool assigns, which shifts when
         * elements are added or reordered. Reserved rather than passed through the generic route
         * because it identifies the element instead of describing it — and because the dots would make
         * `vocab:structurizr.dsl.identifier` an IRI no Turtle serialiser can abbreviate.
         *
         * See `--iri-from-dsl-identifier` for using it as the IRI segment.
         */
        const val DSL_IDENTIFIER = "structurizr.dsl.identifier"

        /** The key that links an element to the cross-model graph, given `--ns-global-id`. */
        const val GLOBAL_ID = "@id"

        /** The key that adds an extra `rdf:type`. */
        const val EXTRA_TYPE = "@type"

        /**
         * Keys handled by name rather than by the generic property route.
         *
         * Exposed so the emitter and its tests agree on one list — a key that is both reserved and
         * emitted generically would appear twice in the output under two predicates.
         */
        val RESERVED_KEYS = setOf(DSL_IDENTIFIER, GLOBAL_ID, EXTRA_TYPE)

        /**
         * Keys that can be a local name in an IRI without escaping or breaking abbreviation.
         *
         * Structurizr places no constraint on a property key, so `"Business Owner"` and `"owner/2"`
         * are both legal in a workspace and neither can be the tail of an IRI: the first is not a
         * legal IRI at all, the second silently moves the boundary between namespace and local name.
         * A key that does not match falls through to the `schema:additionalProperty` form, which
         * carries the key as a literal and so has nothing to escape.
         *
         * Deliberately narrower than the IRI grammar allows. A dot is legal in a local name but
         * cannot be abbreviated in Turtle, which would turn one awkward key into a wall of full IRIs
         * in otherwise readable output.
         */
        private val MINTABLE_KEY = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")

        /** Whether [key] can be minted onto a namespace as a local name — see [MINTABLE_KEY]. */
        fun isMintableKey(key: String): Boolean = MINTABLE_KEY.matches(key)
    }
}
