package archi.linked.converter.backstage

import archi.linked.converter.core.*
import archi.linked.converter.core.extension.AnnotationSubjects
import archi.linked.converter.core.extension.ExtensionAssertionEmitter
import archi.linked.converter.core.extension.ExtensionValue
import archi.linked.converter.core.extension.Resolution
import archi.linked.converter.core.extension.ValueResolver
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.util.ModelBuilder
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.model.vocabulary.XSD

/**
 * Emits Linked.Archi RDF from a [BackstageModel].
 *
 * Types align to https://meta.linked.archi/backstage/onto# (0.4.0), with the classes for Template (0.5.0)
 * and Location (0.6.0):
 * - bs:Component, bs:System, bs:API, bs:Resource, bs:Domain, bs:Group, bs:User, bs:Template and
 *   bs:Location, one class per kind the descriptor format documents
 * - bs:Ownership, bs:SystemMembership, bs:APIProvision, bs:APIConsumption, bs:ResourceUsage,
 *   bs:DomainMembership, bs:GroupMembership, bs:GroupParentage, bs:ComponentComposition,
 *   bs:DomainHierarchy, bs:Dependency, bs:TechDocsDelegation
 *
 * Those relationship classes relate the kinds above. A relationship with an end that has no
 * Backstage class is one of the core's instead: `arch:DependsOn` for `dependsOn`, `arch:Association`
 * for the rest. See the relationship loop in [emit].
 *
 * The entity reference — kind, namespace and name — is both the element IRI and four retained
 * literals: `bs:kind`, `bs:namespace`, `bs:name` and the compact `bs:entityRef`. See
 * [BackstageEntityRef.elementPath] for why the kind belongs in the address.
 *
 * `spec.type` and `spec.lifecycle` are minted as named individuals of the ontology's per-kind
 * vocabularies (`bs:ComponentType`, `bs:LifecycleState`, …) rather than plain string literals — see
 * [BackstageWellKnown]. The ontology's naming rule (`bssh:BackstageElementLabelShape`) requires a
 * language-tagged `skos:prefLabel` on every element class; `bs:name` is retained alongside it,
 * unabridged, per the "retained source data" pattern documented on the ontology's `:name` property.
 */
class LinkedArchiEmitter(
    /**
     * Reports data the author needs to see, on top of the log.
     *
     * Extension mapping can only warn about what it could not map — a prefix nobody declared, an
     * annotation naming an entity that is not in the catalog — and those are the author's to fix. A
     * run that logs them to a file nobody reads has told no one.
     */
    private val report: (String) -> Unit = {},
) : BaseLinkedArchiEmitter("backstage") {

    private val log = org.slf4j.LoggerFactory.getLogger(LinkedArchiEmitter::class.java)

    companion object {
        const val BS_NS = "https://meta.linked.archi/backstage/onto#"
    }

    private val KIND_TO_CLASS = mapOf(
        "Component" to "${BS_NS}Component",
        "System"    to "${BS_NS}System",
        "API"       to "${BS_NS}API",
        "Resource"  to "${BS_NS}Resource",
        "Domain"    to "${BS_NS}Domain",
        "Group"     to "${BS_NS}Group",
        "User"      to "${BS_NS}User",
        "Template"  to "${BS_NS}Template",
        "Location"  to "${BS_NS}Location",
    )

    private val REL_TYPE_TO_CLASS = mapOf(
        "ownedBy"           to "${BS_NS}Ownership",
        "partOfSystem"      to "${BS_NS}SystemMembership",
        "providesAPI"       to "${BS_NS}APIProvision",
        "consumesAPI"       to "${BS_NS}APIConsumption",
        "dependsOn"         to "${BS_NS}Dependency",
        "usesResource"      to "${BS_NS}ResourceUsage",
        "belongsToDomain"   to "${BS_NS}DomainMembership",
        "memberOf"          to "${BS_NS}GroupMembership",
        "childOf"           to "${BS_NS}GroupParentage",
        "subcomponentOf"    to "${BS_NS}ComponentComposition",
        "subdomainOf"       to "${BS_NS}DomainHierarchy",
        "techdocsDelegatedTo" to "${BS_NS}TechDocsDelegation",
    )

    /** Direct-triple predicate for `--emit-direct-rel-triples`, one per relationship type. */
    private val REL_TYPE_TO_PREDICATE = mapOf(
        "ownedBy" to "ownedBy", "partOfSystem" to "partOfSystem", "providesAPI" to "providesAPI",
        "consumesAPI" to "consumesAPI", "dependsOn" to "dependsOn", "usesResource" to "usesResource",
        "belongsToDomain" to "belongsToDomain", "memberOf" to "memberOf", "childOf" to "childOf",
        "subcomponentOf" to "subcomponentOf", "subdomainOf" to "subdomainOf",
        "techdocsDelegatedTo" to "techdocsDelegatedTo",
    )

    /**
     * Qualified predicate from the source entity to the relationship resource, one per type.
     *
     * Every one of these is published in the Backstage ontology carrying
     * `arch:unqualifiedForm` back to its entry in [REL_TYPE_TO_PREDICATE], so the pair is a lookup
     * rather than a derivation. Written out rather than composed on purpose: each is named after its
     * relationship class (`Ownership` → `qualifiedOwnership`), not the type key, and composing one would
     * give the next relationship whose published name breaks a pattern a predicate the ontology never
     * declared.
     */
    private val REL_TYPE_TO_QUALIFIED_PREDICATE = mapOf(
        "ownedBy"             to "qualifiedOwnership",
        "partOfSystem"        to "qualifiedSystemMembership",
        "providesAPI"         to "qualifiedAPIProvision",
        "consumesAPI"         to "qualifiedAPIConsumption",
        "dependsOn"           to "qualifiedDependency",
        "usesResource"        to "qualifiedResourceUsage",
        "belongsToDomain"     to "qualifiedDomainMembership",
        "memberOf"            to "qualifiedGroupMembership",
        "childOf"             to "qualifiedGroupParentage",
        "subcomponentOf"      to "qualifiedComponentComposition",
        "subdomainOf"         to "qualifiedDomainHierarchy",
        "techdocsDelegatedTo" to "qualifiedTechDocsDelegation",
    )

    /**
     * Local names that can be the tail of an IRI without escaping or breaking abbreviation.
     *
     * Deliberately the Structurizr converter's rule, so an organisation converting both gets one
     * answer to "can this key become a predicate".
     */
    private val MINTABLE_LOCAL_NAME = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")

    /**
     * Why an annotation reached no predicate, bucketed by the remedy that applies.
     *
     * Bucketed by remedy rather than counted together, for the reason the Structurizr converter
     * buckets property keys: one message covering all three would tell most readers to do the wrong
     * thing, since `--ns-vocab` cannot reach a prefixed key and no namespace can reach a key whose
     * tail is not a local name.
     */
    private enum class AnnotationGap {
        /** An unprefixed key, and no `--ns-vocab` to mint it into. */
        NO_VOCAB_NAMESPACE,

        /** A prefixed key whose prefix no `--type-mapping` declares a namespace for. */
        UNDECLARED_PREFIX,

        /** A key whose tail cannot be a local name in an IRI — a dot, a space, a second slash. */
        NOT_A_LOCAL_NAME,
    }

    /** Annotation keys that reached no predicate, by reason, for the end-of-run report. */
    private val unreachableAnnotations = linkedMapOf<AnnotationGap, MutableSet<String>>()

    /**
     * Custom `spec` keys a descriptor carried that `spec-relations:` does not declare.
     *
     * Reported rather than dropped in silence, for the reason the annotation report exists: a key the
     * converter discarded and a key the catalog never carried look identical in the output, and that
     * is the failure hardest to notice in a graph. Backstage
     * [permits a house field in `spec`](https://github.com/backstage/backstage/blob/master/docs/features/software-catalog/extending-the-model.md#adding-new-fields-to-the-spec-object-of-an-existing-kind),
     * so a real catalog has these and the author needs to know they went nowhere.
     */
    private val undeclaredSpecFields = linkedSetOf<String>()

    /** Declared custom `spec` keys whose value yielded nothing usable — empty, or a nested mapping. */
    private val unusableSpecFields = linkedSetOf<String>()



    /**
     * Custom `spec` keys declared as both a relation and a literal.
     *
     * Skipped rather than resolved by precedence. The two declarations say incompatible things about
     * the same key — an edge to another resource, or a value on this one — and picking one would make
     * the graph depend on a rule nobody reading the configuration can see.
     */
    private val ambiguousSpecFields = linkedSetOf<String>()

    /** Declared custom `spec` keys that reached no predicate, so their statement was not written. */
    private val unreachableSpecFields = linkedSetOf<String>()

    /** `metadata.labels` keys that reached no predicate. */
    private val unreachableLabels = linkedSetOf<String>()

    /** House `metadata` keys no `metadata-literals:` declares. */
    private val undeclaredMetadataFields = linkedSetOf<String>()

    /** Declared house `metadata` keys whose value held nothing readable. */
    private val unusableMetadataFields = linkedSetOf<String>()

    /** Declared house `metadata` keys that reached no predicate. */
    private val unreachableMetadataFields = linkedSetOf<String>()

    /**
     * Entity kinds the published ontology has no class for, and no configuration named one for.
     *
     * Only a kind an organisation invented lands here: the ontology publishes a class for each kind the
     * descriptor format documents.
     *
     * The entity still converts — `arch:Element`, `arch:ModelConcept`, its labels, its identity fields
     * and every relation its `spec` states — it simply carries no notation class, which is the honest
     * output. Minting a `bs:` class for the kind was the alternative, and it would fabricate a term in a
     * namespace this converter reads and does not own. Its relations are the core's, as for any entity
     * with no Backstage class: see [acrossLanguages].
     */
    private val unclassifiedKinds = linkedSetOf<String>()

    /** `spec.type`, lifecycle and visibility values the ontology does not name, left out for want of `--ns-vocab`. */
    private val unnamedTokens = linkedSetOf<String>()

    /** How many `status.items` were dropped for want of a namespace to put them under. */
    private var statusWithoutNamespace = 0

    /**
     * Relationships written as one of the core's types because an end has no Backstage class, counted by
     * relation type, for the end-of-run report.
     */
    private val acrossLanguages = linkedMapOf<String, Int>()

    /** The kinds of the ends that put those relationships outside Backstage, for the same report. */
    private val kindsOutsideBackstage = linkedSetOf<String>()

    /**
     * Input files a non-empty source map did not mention, for the end-of-run report.
     *
     * Worth saying out loud: a map that has drifted from the manifest — a descriptor added to the pull
     * but the map not regenerated — otherwise produces provenance naming the converting repository for
     * exactly the files whose provenance the map exists to supply.
     */
    private val unmappedSources = linkedSetOf<String>()

    fun emit(model: BackstageModel, opts: ConversionOptions): Model {
        // The model id, not nothing: an index-driven run converts several catalog files into one
        // model, and folder position counters have to continue across them. Without it every file
        // restarted at 1 and the model's Elements folder held several members claiming the same
        // `schema:position`.
        resetState(opts.modelId)
        unreachableAnnotations.clear()
        undeclaredSpecFields.clear()
        unusableSpecFields.clear()
        unreachableSpecFields.clear()
        ambiguousSpecFields.clear()
        unreachableLabels.clear()
        undeclaredMetadataFields.clear()
        unusableMetadataFields.clear()
        unreachableMetadataFields.clear()
        unclassifiedKinds.clear()
        unnamedTokens.clear()
        statusWithoutNamespace = 0
        acrossLanguages.clear()
        kindsOutsideBackstage.clear()
        unmappedSources.clear()

        val mint = IriMinting(vf, opts.baseIri, notationSlug, opts.modelId)
        val vocab = LinkedArchiVocab(vf, opts.nsCore, opts.nsCoreVis)

        val gSemantic = mint.semanticGraphIri()

        val gModel = mint.modelGraphIri()
        // No views graph: a Backstage catalog is a set of entity descriptors with no diagrams and
        // no geometry, so there is nothing presentational to put in one. The IRI used to be minted
        // here and never written to, which left a reader of this emitter looking for the view
        // emission that does not exist. An empty named graph is not emitted either way — RDF has no
        // way to state that a graph exists but is empty — so dropping the local changes no output.
        val gProv = mint.provenanceGraphIri()

        val mb = ModelBuilder()
        registerNamespaces(mb, archi.linked.converter.core.ConversionOptions(
            inputFile = opts.inputFile, baseIri = opts.baseIri, modelId = opts.modelId,
            nsCore = opts.nsCore, nsCoreVis = opts.nsCoreVis, typeMapping = opts.typeMapping
        ))
        mb.setNamespace("bs", BS_NS)

        // ── Model ──
        // A catalog has no views, so the model is all there is to say this about — and it is the half
        // that makes "which of these are Backstage catalogs" answerable in a merged graph. Typed here
        // as well, for the same reason Structurizr's now is: the metamodel link needs a subject that
        // declares what it is. See ADR 0006.
        mb.namedGraph(gModel).subject(mint.modelIri()).add(RDF.TYPE, vocab.model)
        emitModelIdentity(mb, mint, gModel, gProv)
        mb.namedGraph(gModel).subject(mint.modelIri())
            .add(vocab.modelConformsToMetamodel, vf.createIRI(Conformance.Metamodels.BACKSTAGE))

        // ── Folders ──
        val folders = emitStandardFolders(mb, gModel, vocab, mint, opts.modelId)

        // ── Which graph holds which facts ──
        // One semantic graph per input file, named after that input. It makes "everything this
        // descriptor produced" a single GRAPH clause, and it makes a fact that two descriptors both
        // assert attributable to each of them — neither of which a per-model graph can do, because a
        // fact in it has no source at all and a fact restated by two files is one triple.
        //
        // Only where there is more than one input. A conversion reading a single file keeps the bare
        // `graph/semantic`: partitioning one input would name a graph after the only file there is,
        // and every downstream query would have to know the name to reach the facts.
        // Either this call holds several files — a directory input — or the command said the model is
        // built from several calls of one file each, which is what the index-driven and file-list modes
        // do and what no emitter can see from inside one call.
        val inputs = (model.entities.mapNotNull { it.sourceFile } + model.relationships.mapNotNull { it.sourceFile })
            .map { it.absoluteFile }
            .distinct()
        val partitioned = opts.severalInputs || inputs.size > 1

        // Located once per file. `locateSource` may fork `git ls-files` to decide whether a blob URL is
        // publishable, and this is now consulted once per concept rather than once per file, so a
        // 500-entity catalog would otherwise pay for that 500 times to reach the same answer.
        val refByFile = mutableMapOf<java.io.File, ConversionProvenance.SourceRef>()
        fun refOf(file: java.io.File): ConversionProvenance.SourceRef =
            refByFile.getOrPut(file.absoluteFile) { locateSource(file, opts) }

        // Named after the file, and deliberately not after the file at a commit: a later run replaces
        // this graph, so keying it on the commit would leave a re-pull writing a second graph beside the
        // first and a union query returning that file's facts once per revision it was ever read at.
        // See ConversionProvenance.Nodes.sourcePath.
        fun graphFor(ref: ConversionProvenance.SourceRef): IRI =
            mint.semanticGraphIri(ConversionProvenance.Nodes(opts.baseIri).sourcePath(ref))

        val graphByFile = mutableMapOf<java.io.File, IRI>()
        fun semanticGraphOf(file: java.io.File?): IRI {
            if (!partitioned || file == null) return gSemantic
            val graph = graphByFile.getOrPut(file.absoluteFile) { graphFor(refOf(file)) }
            // Outside the memo, so a *second* file arriving at the same graph is seen. See
            // noteGraphIdentity: with no repository path known, two files called catalog-info.yaml
            // are one graph, and that is worth saying out loud.
            noteGraphIdentity(opts.modelId, graph, file)
            return graph
        }

        // What the index declares — architecture state, extension assertions — is lifted from the
        // index, so it belongs in the graph named after the index and not in any descriptor's. The
        // index is an input like any other; it is simply the one whose facts are about the model.
        val gIndex = opts.runProvenance?.index?.takeIf { partitioned }?.let(::graphFor) ?: gSemantic

        // ── Elements ──
        // Keyed by BackstageEntityRef.key, so a reference finds the entity it names however the
        // author capitalised it.
        val entityIriByRef = mutableMapOf<String, IRI>()
        // The names an index annotation may refer to an entity by, collected as we mint.
        val annotationAliases = mutableListOf<Pair<IRI, List<String>>>()
        // Which file each concept came from, collected here and emitted with the provenance graph
        // below. Collected rather than written inline because these triples belong to a different
        // named graph than the loops are writing, and ModelBuilder tracks one graph at a time.
        val originOf = mutableListOf<Pair<IRI, java.io.File>>()
        // The class each entity was given, `null` for none, and its kind: what decides whether a
        // relationship can be Backstage's.
        val classOfIri = mutableMapOf<IRI, IRI?>()
        val kindOfIri = mutableMapOf<IRI, String>()
        for (entity in model.entities) {
            val selfRef = BackstageEntityRef.of(entity)
            val elemId = selfRef.elementPath
            val iri = mint.elementIri(elemId)
            entityIriByRef[selfRef.key] = iri
            annotationAliases += iri to entityAliases(entity, elemId, selfRef.ref)
            entity.sourceFile?.let { originOf += iri to it.absoluteFile }

            // No class is invented in bs: for a kind the ontology does not publish — the rule every
            // other term here follows. `--type-mapping elements:` names one, or `--ns-vocab` mints it
            // under a namespace the reader owns; failing both the entity carries no notation class and
            // the run says so. Only a kind an organisation invented reaches this.
            val typeIri = opts.typeMapping.elementClassIriOrNull(entity.kind.lowercase())?.let { vf.createIRI(it) }
                ?: KIND_TO_CLASS[entity.kind]?.let { vf.createIRI(it) }
                ?: opts.nsVocab?.takeIf { isMintableLocalName(entity.kind) }?.let { vf.createIRI(it, entity.kind) }
                ?: run { unclassifiedKinds += entity.kind; null }
            classOfIri[iri] = typeIri
            kindOfIri[iri] = entity.kind

            // Every add() below names its subject explicitly (mb.add(subject, predicate, object))
            // rather than using ModelBuilder's stateful subject(...)/add(predicate, object) chaining.
            // This block interleaves triples on the entity itself with triples on auxiliary
            // subjects — vocabulary individuals, link nodes — and ModelBuilder tracks only one
            // "current subject" at a time, so switching to mint an individual's rdf:type and then
            // resuming the entity's own triples would silently misattribute them under the stateful
            // form.
            // The graph this entity's facts belong in, selected once for the whole block. The helper
            // calls at the end of it — annotations, labels, custom fields, status — write through bare
            // `mb.add`, so they inherit this context; a `namedGraph` switch anywhere below would
            // silently redirect them.
            mb.namedGraph(semanticGraphOf(entity.sourceFile))
            mb.add(iri, RDF.TYPE, vocab.element)
            mb.add(iri, RDF.TYPE, vocab.modelConcept)
            mb.add(iri, vocab.inModel, mint.modelIri())
            typeIri?.let { mb.add(iri, RDF.TYPE, it) }

            if (opts.emitSkosLabels) {
                val label = entity.title ?: entity.name
                mb.add(iri, SKOS.PREF_LABEL, labelLiteral(label, opts.labelLanguage))
            }
            // The entity's metadata.name: the identifier its source gives it (ADR 0012).
            if (opts.emitIdentifiers) mb.add(iri, DCTERMS.IDENTIFIER, vf.createLiteral(entity.name))
            entity.description?.let { mb.add(iri, SKOS.DEFINITION, vf.createLiteral(it)) }

            // ── Entity identity fields (retained source data, per DD-24: skos:prefLabel is the
            // canonical label, bs:name/bs:title are kept verbatim alongside it) ──
            mb.add(iri, vf.createIRI(BS_NS, "name"), vf.createLiteral(entity.name))
            mb.add(iri, vf.createIRI(BS_NS, "namespace"), vf.createLiteral(entity.namespace))
            // bs:kind is the descriptor's token, in the case the descriptor wrote it, and is
            // deliberately not derived from rdf:type — the ontology keeps the two apart because
            // rdf:type is a modelling decision an adopter may revise while the kind is what the
            // catalog said. bs:entityRef is the compact form Backstage itself circulates, and the one
            // stable cross-source join key (unlike bs:uid, which identifies a registration). Both are
            // the case the source used; only the IRI is folded. bssh:EntityRefConsistencyShape checks
            // the two against bs:namespace and bs:name.
            mb.add(iri, vf.createIRI(BS_NS, "kind"), vf.createLiteral(entity.kind))
            mb.add(iri, vf.createIRI(BS_NS, "entityRef"), vf.createLiteral(selfRef.ref))
            entity.title?.let { mb.add(iri, vf.createIRI(BS_NS, "title"), vf.createLiteral(it)) }
            entity.uid?.let { mb.add(iri, vf.createIRI(BS_NS, "uid"), vf.createLiteral(it)) }
            entity.etag?.let { mb.add(iri, vf.createIRI(BS_NS, "etag"), vf.createLiteral(it)) }
            for (tag in entity.tags) mb.add(iri, vf.createIRI(BS_NS, "tag"), vf.createLiteral(tag))

            // A token the ontology names resolves to its individual. Any other is the organisation's
            // own value — every one of these vocabularies is open — and, like every other term this
            // converter does not own, it is not invented in bs:. Under --ns-vocab it is minted there,
            // typed with the vocabulary's class and carrying the token as its notation, the way the
            // published individuals carry theirs; without it the value is left out and reported.
            fun wellKnown(token: String, resolved: Pair<String, String?>): IRI? {
                val (local, classLocal) = resolved
                if (classLocal == null) return vf.createIRI(BS_NS, local)
                val vocabNs = opts.nsVocab?.takeIf { isMintableLocalName(local) }
                if (vocabNs == null) {
                    unnamedTokens += "$classLocal '${token.trim()}'"
                    return null
                }
                val individual = vf.createIRI(vocabNs, local)
                mb.add(individual, RDF.TYPE, vf.createIRI(BS_NS, classLocal))
                mb.add(individual, SKOS.NOTATION, vf.createLiteral(token.trim()))
                return individual
            }

            // ── spec.lifecycle → bs:lifecycleState (named individual). bs:lifecycle (a plain
            // string) is deprecated per bssh:DeprecatedLifecyclePropertyShape and no longer emitted. ──
            entity.lifecycle?.let { token ->
                wellKnown(token, BackstageWellKnown.lifecycleState(token))
                    ?.let { mb.add(iri, vf.createIRI(BS_NS, "lifecycleState"), it) }
            }

            // ── spec.type → the per-kind vocabulary (bs:componentType, bs:apiType, …) ──
            // A template's type is the type of component it creates, so the ontology gives Template
            // `bs:componentType` rather than a vocabulary of its own.
            entity.type?.let { token ->
                val property = when (entity.kind) {
                    "Component" -> "componentType" to BackstageWellKnown::componentType
                    "Template"  -> "componentType" to BackstageWellKnown::componentType
                    "Location"  -> "locationType" to BackstageWellKnown::locationType
                    "API"       -> "apiType" to BackstageWellKnown::apiType
                    "Resource"  -> "resourceType" to BackstageWellKnown::resourceType
                    "Group"     -> "groupType" to BackstageWellKnown::groupType
                    "System"    -> "systemType" to BackstageWellKnown::systemType
                    "Domain"    -> "domainType" to BackstageWellKnown::domainType
                    else -> null
                }
                property?.let { (predicateLocal, resolver) ->
                    wellKnown(token, resolver(token))?.let { mb.add(iri, vf.createIRI(BS_NS, predicateLocal), it) }
                }
            }

            // ── spec.visibility → bs:apiVisibility (API only) ──
            entity.visibility?.let { token ->
                wellKnown(token, BackstageWellKnown.apiVisibility(token))
                    ?.let { mb.add(iri, vf.createIRI(BS_NS, "apiVisibility"), it) }
            }

            // ── A Location's spec.target and spec.targets → bs:locationTarget, one value per target ──
            for (target in entity.locationTargets) {
                mb.add(iri, vf.createIRI(BS_NS, "locationTarget"), vf.createLiteral(target))
            }

            // ── A Location's spec.presence → bs:locationPresence (named individual) ──
            entity.presence?.let { token ->
                wellKnown(token, BackstageWellKnown.locationPresence(token))
                    ?.let { mb.add(iri, vf.createIRI(BS_NS, "locationPresence"), it) }
            }

            // ── spec.definition (API) — carried verbatim, per the ontology's own scope note ──
            entity.definition?.let { mb.add(iri, vf.createIRI(BS_NS, "definition"), vf.createLiteral(it)) }

            // ── spec.profile (User / Group) — flattened onto the entity, not reified ──
            entity.profile?.let { p ->
                p.displayName?.let { mb.add(iri, vf.createIRI(BS_NS, "displayName"), vf.createLiteral(it)) }
                p.email?.let { mb.add(iri, vf.createIRI(BS_NS, "email"), vf.createLiteral(it)) }
                p.picture?.let { mb.add(iri, vf.createIRI(BS_NS, "picture"), vf.createLiteral(it, XSD.ANYURI)) }
            }

            // ── metadata.links — bs:Link is a node of its own per link, not arch:Element, named after
            // the entity and what the link says: `{entity}/link/{digest}` (PartIri) ──
            for (link in entity.links) {
                val linkNode = PartIri.part(iri, "link", link.url, link.title, link.icon, link.type)
                mb.add(iri, vf.createIRI(BS_NS, "hasLink"), linkNode)
                mb.add(linkNode, RDF.TYPE, vf.createIRI(BS_NS, "Link"))
                mb.add(linkNode, vf.createIRI(BS_NS, "linkUrl"), vf.createLiteral(link.url, XSD.ANYURI))
                link.title?.let { mb.add(linkNode, vf.createIRI(BS_NS, "linkTitle"), vf.createLiteral(it)) }
                link.icon?.let { mb.add(linkNode, vf.createIRI(BS_NS, "linkIcon"), vf.createLiteral(it)) }
                link.type?.let { mb.add(linkNode, vf.createIRI(BS_NS, "linkType"), vf.createLiteral(it)) }
            }

            // ── Well-known catalog-provenance annotations, lifted to named bs: properties ──
            emitAnnotations(mb, iri, entity.annotations, opts)

            // ── metadata.labels, one predicate per key ──
            emitLabels(mb, iri, entity.labels, opts)

            // ── Custom spec fields declared as literals, beside the annotations for the same reason:
            // both are properties of the entity rather than edges from it. ──
            emitCustomSpecLiterals(mb, iri, entity, opts)

            // ── House metadata keys, on the same terms as house spec fields ──
            emitCustomMetadataLiterals(mb, iri, entity, opts)

            // ── status.items, from a catalog API dump ──
            emitStatusItems(mb, iri, entity, opts)

            emitFolderMember(mb, gModel, vocab, folders.elements, iri)
        }

        // ── Relationships ──
        // One warning per reference, not per relationship that carries it.
        val unresolved = mutableSetOf<String>()
        // Declared custom spec fields join the documented ones here rather than being emitted by a
        // path of their own, so they get the same id minting, endpoint resolution, folder membership
        // and provenance — none of which would stay in step if there were two implementations.
        for (rel in model.relationships + customSpecRelations(model, opts)) {
            val srcIri = resolve(rel.source, rel, entityIriByRef, mint, unresolved, opts)
            val tgtIri = resolveTarget(rel, entityIriByRef, mint, unresolved, opts)

            // No class, no qualified relationship. A house field has no published class, and one is
            // not invented: `bs:` is a document this converter reads and does not own, so the old
            // `bs:{Type}` fallback would have dressed `deployedTo` up as part of the Backstage
            // ontology. Where `relationships:` declares nothing, the direct triple is the whole of
            // what the author stated, and it is emitted unconditionally — it is the only form the
            // statement has, not a shortcut alongside a richer one, so `--emit-direct-rel-triples`
            // does not gate it.
            val mappedRelType = opts.typeMapping.relationshipClassIriOrNull(rel.type)?.let { vf.createIRI(it) }

            // An end with no Backstage class (a kind the ontology does not publish, or one that
            // `elements:` or `--ns-vocab` gave a class in another namespace) puts the relationship
            // outside what the bs: relationship classes relate: their shapes list the published kinds. Such a relationship is one of the core's instead (meta's DD-40): Depends On for a
            // dependency, since `bs:dependsOn` is a subproperty of `arch:dependsOn` (DD-44), and otherwise
            // Association, which claims no more than that the two have to do with each other. An end the
            // catalog does not declare, or an IRI outside it, is not judged, and a `relationships:`
            // mapping still decides.
            val outsideBackstage = { end: IRI -> end in classOfIri && classOfIri[end]?.namespace != BS_NS }
            val core = if (mappedRelType == null && rel.type in REL_TYPE_TO_CLASS &&
                (outsideBackstage(srcIri) || outsideBackstage(tgtIri))
            ) coreRelationship(rel.type, vocab) else null
            if (core != null) {
                acrossLanguages.merge(rel.type, 1, Int::plus)
                listOf(srcIri, tgtIri).filter(outsideBackstage).mapNotNullTo(kindsOutsideBackstage) { kindOfIri[it] }
            }

            val relTypeIri = mappedRelType
                ?: core?.type
                ?: REL_TYPE_TO_CLASS[rel.type]?.let { vf.createIRI(it) }

            if (relTypeIri == null) {
                mb.namedGraph(semanticGraphOf(rel.sourceFile))
                directPredicateIri(rel.type, opts, reportWhenMissing = true)
                    ?.let { mb.add(srcIri, it, tgtIri) }
                continue
            }

            val notation = relationshipNotation(rel)
            val iri = mint.relationshipIri(relationshipSegment(notation))
            rel.sourceFile?.let { originOf += iri to it.absoluteFile }

            // The declaring file's graph. A relationship IRI is content-addressed, so two descriptors
            // declaring the same edge mint one resource — and with the graphs partitioned it is written
            // into both of theirs, which is the point: each file did assert it.
            mb.namedGraph(semanticGraphOf(rel.sourceFile))
            mb.add(iri, RDF.TYPE, vocab.qualifiedRelationship)
            mb.add(iri, RDF.TYPE, vocab.modelConcept)
            mb.add(iri, vocab.inModel, mint.modelIri())
            mb.add(iri, RDF.TYPE, relTypeIri)
            mb.add(iri, vocab.source, srcIri)
            mb.add(iri, vocab.target, tgtIri)

            // dependsOn's resource-facing subproperty: a Resource-targeted edge additionally carries
            // bs:usesResource, per the ontology's guidance that new lifts emit :dependsOn and MAY
            // type resource-targeted edges with this property. The endpoint kind, not the relation's
            // own type string, decides it — a rel.type of "dependsOn" whose target turned out to be a
            // Component stays a plain dependsOn edge.
            if (core == null && rel.type == "dependsOn" && entityKindOf(tgtIri, entityIriByRef, model) == "Resource") {
                mb.add(iri, RDF.TYPE, vf.createIRI(BS_NS, "ResourceUsage"))
            }

            // The composed form, not the segment: it is the way back from an id to the edge, and it
            // survives untruncated even where the segment was bounded. ADR 0005. A notation and not an
            // identifier: Backstage gives a relation no identifier, and this name is composed here (ADR 0012).
            if (opts.emitIdentifiers) mb.add(iri, SKOS.NOTATION, vf.createLiteral(notation))

            // techdocsEntityPath — an attribute of the delegation edge, not of either entity.
            rel.attributes["techdocsEntityPath"]?.let {
                mb.add(iri, vf.createIRI(BS_NS, "techdocsEntityPath"), vf.createLiteral(it))
            }

            // The qualified predicate: `{source} bs:qualifiedDependency {relationship}`. Ungated,
            // because the resource above is where the edge's own facts live — its class, its notation,
            // `techdocsEntityPath`, its provenance — and without this nothing points at it from either
            // endpoint, so all of that was reachable only by scanning `arch:source`.
            //
            // `arch:hasQualifiedRelationship` is the fallback core names for a type the metamodel maps
            // no specific predicate for. It applies to a declared `relationships:` override, where the
            // author has given the edge a class of their own and there is no published `bs:qualified*`
            // to reach for.
            //
            // A core type has its own, and a `qualifiedPredicates:` entry for the Backstage relation is
            // not one for the core type written in its place.
            val qualPred = core?.qualified
                ?: opts.typeMapping.qualifiedPredicateIri(rel.type)?.let { vf.createIRI(it) }
                ?: REL_TYPE_TO_QUALIFIED_PREDICATE[rel.type]?.let { vf.createIRI(BS_NS, it) }
                ?: vocab.hasQualifiedRelationship
            mb.add(srcIri, qualPred, iri)

            // Direct triple using the ontology predicate. A shortcut here, since the qualified
            // relationship above already carries the statement — hence the flag, and hence no report
            // when a custom field has no predicate declared: nothing was lost.
            if (opts.emitDirectRelTriples) {
                (core?.direct ?: directPredicateIri(rel.type, opts, reportWhenMissing = false))
                    ?.let {
                        mb.add(srcIri, it, tgtIri)
                        // RDF 1.2 bridge back to the resource, as ArchiMate and LeanIX emit it, so the
                        // shortcut and the resource are one statement rather than two unrelated ones.
                        mb.add(iri, vocab.rdfReifies, vf.createTripleTerm(srcIri, it, tgtIri))
                    }
            }

            emitFolderMember(mb, gModel, vocab, folders.relationships, iri)
        }

        // ── Architecture state ──
        // A catalog file is one model and this converter declares no view, so both levels land on
        // the model — the same collapse the flat index schema makes for every entry-level field.
        emitArchitectureState(
            mb, gIndex, vocab, mint.modelIri(),
            viewState = opts.metadata?.architectureState,
            modelState = opts.metadata?.modelArchitectureState,
        )

        // ── Extension data ──
        // Index-only: a Backstage catalog file is somebody else's schema, and inventing an
        // extension point in it would be a claim on a format this converter does not own.
        if (opts.emitExtensionData) {
            emitExtensionData(opts, annotationAliases, gIndex, mint.modelIri(), mb)
        }

        // ── Provenance ──
        // The files actually read, which is not `opts.inputFile` when that is a directory. In
        // single-file mode this is exactly `[opts.inputFile]`, so the description is unchanged.
        val sourceFiles = originOf.map { it.second }.distinct()
        emitProvenance(
            mb, gProv, opts.baseIri, mint.modelIri(), vocab, opts.inputFile, opts.metadata,
            provSources = sourceFiles,
            locateSource = { file -> refOf(file) },
            successorIri = Succession.successorIri(opts.metadata, opts.baseIri, notationSlug),
            runProvenance = opts.runProvenance,
            // No views graph here: a catalog has no diagrams, so there is none to describe.
            //
            // The semantic graphs are described below rather than here when they are partitioned. This
            // parameter derives each graph it is given from *every* input, which is right for one graph
            // holding everything and wrong for a graph holding one file's facts.
            liftedGraphs = if (partitioned) emptyList() else listOf(gSemantic),
            curatedGraphs = listOf(gModel),
        )
        if (partitioned) emitSemanticBundles(mb, gProv, gIndex, graphByFile, ::refOf, opts)
        emitConceptOrigins(mb, gProv, originOf, opts)

        reportUnreachableAnnotations(opts)
        reportSpecFieldGaps(opts)
        reportMetadataGaps(opts)
        reportAcrossLanguages(opts)
        reportUnmappedSources()

        return mb.build()
    }

    /**
     * Where [file] came from: what the source map says, or what git says about the working tree.
     *
     * The map wins, and it is the only route that can be right for a pulled catalog. `--git-provenance`
     * asks git about the directory the file is sitting in, which for a descriptor fetched from another
     * repository is this pipeline's own checkout — so it records a path this repository has never held
     * and composes a forge URL that 404s by construction.
     *
     * A file the map does not mention falls back rather than failing. A catalog may legitimately mix
     * pulled descriptors with committed ones, and the fallback is correct for the committed half. The
     * run says which files it fell back on, once, so a map that has gone stale is visible rather than
     * silently ignored.
     */
    private fun locateSource(file: java.io.File, opts: ConversionOptions): ConversionProvenance.SourceRef {
        opts.sourceMap.entryFor(file)?.let { return it.sourceRef(file.name) }
        if (!opts.sourceMap.isEmpty) unmappedSources.add(file.name)
        return GitProvenance.locate(file, opts.runProvenance?.commit)
    }

    /**
     * The readable form a relationship's IRI is derived from: its type and its two endpoints.
     *
     * Content-addressed rather than positional, per
     * [ADR 0005](../../../../../../../docs/architecture/decisions/0005-plantuml-relationship-identity.md).
     * This used to be `rel-N` from a counter local to [emit], and the counter is per **call** while the
     * IRI namespace is per **model** — so an index-driven run, where each file is its own call,
     * restarted at `rel-1` per file and the first relationship of every file collided on one IRI. The
     * result was a single resource carrying two `arch:source` values, asserting an edge nobody wrote.
     *
     * Type, source and target are exactly the triple Backstage's own relation model identifies an edge
     * by, so two files declaring the same edge now mint one resource and merge — which is correct, and
     * is the same property that makes one PlantUML arrow drawn in two views one relationship.
     *
     * The endpoint paths are already lower-cased, since [BackstageEntityRef.elementPath] is built from
     * the case-insensitive comparison key. `/` becomes `-` because this is one path segment.
     *
     * A residual ambiguity is accepted rather than engineered away: `ns=default, name=a-b` and
     * `ns=default-a, name=b` slug alike, so two edges could in principle compose the same notation.
     * Reaching it needs a namespace that is a prefix of another endpoint's name, both edges sharing a
     * type and their other endpoint, and it would be caught rather than silent —
     * `ConversionVerifier.checkRelationshipsHaveEndpoints` reports a relationship with two
     * `arch:source` values, which is exactly what a collision produces.
     */
    private fun relationshipNotation(rel: BackstageRelation): String =
        "${rel.type}--${endpointSlug(rel.source)}--${endpointSlug(rel.target)}"

    /** An entity reference as one path segment: `component-default-order-service`. */
    private fun endpointSlug(ref: BackstageEntityRef): String = ref.elementPath.replace('/', '-')

    /** Either kind of endpoint as one path segment. */
    private fun endpointSlug(endpoint: RelationEndpoint): String = when (endpoint) {
        is RelationEndpoint.Entity -> endpointSlug(endpoint.ref)
        is RelationEndpoint.External -> externalSlug(endpoint.iri)
    }

    /**
     * An IRI outside the catalog as one path segment: `k8s.example.com-clusters-prod`.
     *
     * Only the authority and path are kept, because the scheme is the same for every target in
     * practice and spending segment budget on `https` buys no legibility. Length is not this
     * function's problem — [relationshipSegment] bounds the composed notation, and it is the composed
     * form that has to fit.
     *
     * Lower-cased, like the entity form, so the two endpoint kinds slug consistently. An IRI is
     * case-sensitive and this is a *slug*, not the IRI: the target itself is written untouched as the
     * `arch:target`, and nothing reads the identity back out of the segment.
     */
    private fun externalSlug(iri: String): String =
        iri.substringAfter("://")
            .lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-')
            .ifEmpty { "external" }

    /**
     * The IRI path segment for [notation], bounded only when it has to be.
     *
     * Used as composed in the normal case, because the inputs are bounded: Backstage caps
     * `metadata.name` and `metadata.namespace` at 63 characters each and a kind comes from a fixed
     * vocabulary, so a segment lands near eighty characters and cannot grow with prose. That is the
     * LeanIX converter's reasoning rather than PlantUML's, whose inputs include an author's free-text
     * label and so are bounded unconditionally.
     *
     * The guard still matters: three maximum-length parts compose past 255 bytes, and a path segment
     * becomes a filename wherever the graph is written as documents.
     */
    private fun relationshipSegment(notation: String): String =
        if (IriSegment.fits(notation)) notation else IriSegment.bounded(notation)

    /**
     * Points each entity and relationship at the `prov:Entity` for the catalog file it came from.
     *
     * `dct:source` on the model answers "which files was this built from". It cannot answer "which
     * file is this entity from", and for the index-driven and directory modes this converter exists to
     * serve — one model, many files — that is the question a consumer actually has. A catalog entry
     * pulled from another repository is only traceable back to it per entity.
     *
     * Into the **provenance** graph, per ADR 0008, and with `prov:wasDerivedFrom` rather than a
     * `dct:source` of its own: the target is a resource that already carries the path, the commit and
     * the blob URL, so repeating the path on every entity would put the same fact in two places and
     * let them disagree. It also needs no new term.
     *
     * Only under `--git-provenance` and friends, because [ConversionProvenance] mints the target only
     * when a run is described. Emitting unconditionally would aim `prov:wasDerivedFrom` at a node
     * nothing types or names — the same rule the Structurizr converter applies to a lifted ADR.
     *
     * Both the unqualified form and `prov:qualifiedDerivation` are emitted, the latter carrying which
     * *run* the derivation went through. That is not recoverable from the unqualified form — PROV derives
     * `prov:used` and `prov:wasGeneratedBy` *from* a derivation, not the reverse — and it is the question
     * an aggregate of several runs actually poses. See [ConversionProvenance.emitDerivations].
     */
    private fun emitConceptOrigins(
        mb: ModelBuilder,
        graph: IRI,
        originOf: List<Pair<IRI, java.io.File>>,
        opts: ConversionOptions,
    ) {
        val run = opts.runProvenance ?: return
        if (originOf.isEmpty()) return

        // Grouped by file, and located once per file rather than once per concept: locating a file may
        // run `git ls-files` to decide whether a blob URL is publishable, and a 500-entity catalog would
        // otherwise pay for that 500 times to reach the same answer. Grouping is also what lets one
        // derivation node serve every concept from a file.
        originOf.groupBy({ it.second }, { it.first }).forEach { (file, concepts) ->
            ConversionProvenance.emitDerivations(
                graph = graph,
                baseIri = opts.baseIri,
                derived = concepts,
                source = locateSource(file, opts),
                run = run,
            ).forEach { st ->
                mb.namedGraph(graph).subject(st.subject).add(st.predicate, st.`object`)
            }
        }
    }

    /**
     * Describes each per-source semantic graph as a `prov:Bundle` derived from the one input it holds.
     *
     * Written here rather than through `emitProvenance`'s `liftedGraphs`, which derives every graph it is
     * given from every input the conversion read. That is right for one graph holding everything and
     * wrong for a partition, where the whole point is that each graph names a single file.
     *
     * Only graphs that were actually written are described. A named graph selected but never added to —
     * the unclassified-relationship branch selects one before discovering it has no predicate to emit —
     * would otherwise be published as a bundle a consumer cannot find, and RDF has no way to say a graph
     * exists but is empty.
     *
     * @param indexGraph the graph holding what the diagram index declares, which is an input like any
     *   other and the only one whose facts are about the model rather than about an entity
     * @param graphByFile the graph chosen for each input, in the order the conversion first needed one
     */
    private fun emitSemanticBundles(
        mb: ModelBuilder,
        graph: IRI,
        indexGraph: IRI,
        graphByFile: Map<java.io.File, IRI>,
        refOf: (java.io.File) -> ConversionProvenance.SourceRef,
        opts: ConversionOptions,
    ) {
        val run = opts.runProvenance ?: return

        // `build()` hands back the model under construction rather than a copy, so this reads what has
        // been written so far and leaves the builder usable.
        val written = mb.build().contexts().toSet()
        val bundles = buildMap<IRI, ConversionProvenance.Content> {
            graphByFile.forEach { (file, semanticGraph) ->
                if (semanticGraph in written) {
                    put(semanticGraph, ConversionProvenance.Content.Lifted(listOf(refOf(file))))
                }
            }
            run.index?.takeIf { indexGraph in written }?.let { index ->
                put(indexGraph, ConversionProvenance.Content.Lifted(listOf(index)))
            }
        }

        ConversionProvenance.emitBundles(
            graph = graph,
            baseIri = opts.baseIri,
            bundles = bundles,
            run = run,
        ).forEach { st ->
            mb.namedGraph(graph).subject(st.subject).add(st.predicate, st.`object`)
        }
    }

    /**
     * Lifts well-known `metadata.annotations` entries onto named `bs:` properties.
     *
     * Unrecognised keys are left unmapped rather than guessed at: the descriptor format explicitly
     * leaves the annotation vocabulary open-ended, and this converter only lifts the keys the
     * ontology has minted a home for — see [BackstageWellKnown.SIMPLE_ANNOTATION_PROPERTIES].
     * `backstage.io/techdocs-entity` and its `-path` companion are excluded here because they become
     * a relationship (`bs:TechDocsDelegation`), not an entity property — handled in
     * [BackstageParser]. `backstage.io/orphan` and `gocd.org/pipelines` get their own conversion
     * rather than a straight string copy: an absent orphan marker must lift to no triple at all
     * (never `false`), and pipelines is comma-separated into one triple per name.
     */
    private fun emitAnnotations(
        mb: ModelBuilder,
        subject: IRI,
        annotations: Map<String, String>,
        opts: ConversionOptions,
    ) {
        for ((key, value) in annotations) {
            when (key) {
                BackstageWellKnown.ORPHAN_ANNOTATION -> {
                    // The annotation is either absent or the exact string "true" — never "false" —
                    // so any other value is left unmapped rather than coerced.
                    if (value == "true") mb.add(subject, vf.createIRI(BS_NS, "orphan"), vf.createLiteral(true))
                }
                BackstageWellKnown.GOCD_PIPELINES_ANNOTATION -> {
                    value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { pipeline ->
                        mb.add(subject, vf.createIRI(BS_NS, "gocdPipeline"), vf.createLiteral(pipeline))
                    }
                }
                BackstageWellKnown.TECHDOCS_ENTITY_ANNOTATION, BackstageWellKnown.TECHDOCS_ENTITY_PATH_ANNOTATION -> {
                    // Handled as a relationship by BackstageParser; not an entity property.
                }
                "backstage.io/view-url", "backstage.io/edit-url" -> {
                    BackstageWellKnown.SIMPLE_ANNOTATION_PROPERTIES[key]?.let { local ->
                        mb.add(subject, vf.createIRI(BS_NS, local), vf.createLiteral(value, XSD.ANYURI))
                    }
                }
                else -> {
                    val local = BackstageWellKnown.SIMPLE_ANNOTATION_PROPERTIES[key]
                    if (local != null) {
                        mb.add(subject, vf.createIRI(BS_NS, local), vf.createLiteral(value))
                    } else {
                        emitUnmappedAnnotation(mb, subject, key, value, opts)
                    }
                }
            }
        }
    }

    /**
     * An annotation the published ontology has no term for, under a namespace the user owns.
     *
     * These used to reach the graph as nothing: an unrecognised key was dropped with no log line, so
     * a catalog that declared its repository and a catalog that declared nothing produced the same
     * triples. That is indistinguishable from a missing mapping table entry, and it is how three
     * repository slugs were read out of a real catalog and lost.
     *
     * Two routes, and neither guesses:
     *
     * 1. **A declared prefix.** `gitlab.com/project-slug` becomes `<ns>project-slug` when
     *    `--type-mapping` declares a namespace for `gitlab.com`. This is the route for a prefixed
     *    key, and it is the only one, because the prefix is the half of the key that says whose
     *    `project-slug` it is.
     * 2. **`--ns-vocab`, for an unprefixed key.** `costCentre` becomes `vocab:costCentre`.
     *
     * A prefixed key is deliberately *not* minted onto `--ns-vocab` by dropping its prefix.
     * `github.com/project-slug` and `gitlab.com/project-slug` would both become `vocab:project-slug`
     * — one predicate holding two values that mean different things, which is the fault removed from
     * the Structurizr converter in this same change.
     *
     * Nothing is invented in `bs:` either. That namespace is a published document this converter
     * reads and does not own, so `bs:gitlabProjectSlug` would look like part of the Backstage
     * ontology while nothing declared its meaning. The term is asked for upstream instead — see
     * `todo/UPSTREAM-REQUEST-backstage-annotations.md`.
     */
    private fun emitUnmappedAnnotation(
        mb: ModelBuilder,
        subject: IRI,
        key: String,
        value: String,
        opts: ConversionOptions,
    ) {
        val prefix = key.substringBefore('/', missingDelimiterValue = "")
        val local = if (prefix.isEmpty()) key else key.substringAfter('/')

        if (!isMintableLocalName(local)) {
            unreachableAnnotations.getOrPut(AnnotationGap.NOT_A_LOCAL_NAME) { linkedSetOf() }.add(key)
            return
        }
        val namespace = if (prefix.isEmpty()) opts.nsVocab else opts.typeMapping.namespaces[prefix]
        if (namespace == null) {
            val gap = if (prefix.isEmpty()) AnnotationGap.NO_VOCAB_NAMESPACE
                      else AnnotationGap.UNDECLARED_PREFIX
            unreachableAnnotations.getOrPut(gap) { linkedSetOf() }.add(key)
            return
        }
        mb.add(subject, vf.createIRI(namespace, local), vf.createLiteral(value))
    }

    /**
     * Whether [name] can be the tail of an IRI without escaping or breaking abbreviation.
     *
     * The same rule the Structurizr converter applies to a property key, for the same reason: a dot
     * is legal in a local name but cannot be abbreviated in Turtle, and a space or a slash is not
     * legal at all.
     */
    private fun isMintableLocalName(name: String): Boolean = MINTABLE_LOCAL_NAME.matches(name)

    /**
     * Says once per run which annotation keys reached no predicate, and what would reach them.
     *
     * Grouped by key rather than by entity: a catalog where forty components all carry the same house
     * annotation has one thing to fix and would otherwise be told about it forty times.
     *
     * This report is the substance of the change, more than `--ns-vocab` is. An unrecognised key used
     * to vanish with no log line, so a value that never arrived and a value the catalog never carried
     * looked identical from the output — which is how a repository slug present on three entities was
     * read out of a real catalog, dropped, and then diagnosed as a missing mapping table entry.
     */
    private fun reportUnreachableAnnotations(opts: ConversionOptions) {
        val file = opts.inputFile.name
        for ((gap, keys) in unreachableAnnotations) {
            if (keys.isEmpty()) continue
            val listed = keys.sorted().joinToString(", ")
            report(
                when (gap) {
                    AnnotationGap.NO_VOCAB_NAMESPACE ->
                        "$file: ${keys.size} annotation(s) have no published bs: term and reached no " +
                            "predicate: $listed. Pass --ns-vocab <your namespace> to publish them " +
                            "under a namespace you own."

                    AnnotationGap.UNDECLARED_PREFIX ->
                        "$file: ${keys.size} annotation(s) are prefixed with a vendor nothing " +
                            "declares a namespace for, so they reached no predicate: $listed. " +
                            "Declare the prefix under 'namespaces:' in --type-mapping — e.g. " +
                            "'gitlab.com: https://vocab.example.org/gitlab#'. The prefix is not " +
                            "dropped and the tail minted onto --ns-vocab instead, because that " +
                            "would put every vendor's 'project-slug' on one predicate."

                    AnnotationGap.NOT_A_LOCAL_NAME ->
                        "$file: ${keys.size} annotation(s) have a name that cannot be a local name " +
                            "in an IRI — a dot, a space or a second slash — so no namespace can " +
                            "reach them: $listed."
                }
            )
        }
    }

    /**
     * Which inputs each per-source semantic graph has been named for, per model.
     *
     * Instance state that survives a call, and per model rather than global. A model is converted one
     * file per call in the index-driven and file-list modes, so two of its files colliding on one graph
     * name is invisible from inside either call — which is exactly the collision worth reporting.
     */
    private val graphIdentities = linkedMapOf<String, MutableMap<IRI, MutableSet<String>>>()

    /**
     * Notes that [ref] was lifted into [graph], and says so once if something else was too.
     *
     * A graph is named after the input's identity — its repository path where one is known, else its
     * bare filename. Without `--git-provenance` and without `--source-map` only the filename is known,
     * and a catalog pulled from forty-four repositories calls forty-four descriptors `catalog-info.yaml`.
     * Those then share one graph.
     *
     * Nothing false is published when they do: the graph is described as derived from every input that
     * fed it, so the run still states which files those were. What is lost is the precision the split
     * exists for, and the fix is on the caller's side — which is why this is a diagnostic and not a
     * failure, and why it names the option that resolves it.
     */
    private fun noteGraphIdentity(modelId: String, graph: IRI, file: java.io.File) {
        val files = graphIdentities.getOrPut(modelId) { linkedMapOf() }.getOrPut(graph) { linkedSetOf() }
        // Keyed on the path, because the collision is precisely that two paths share one identity —
        // keying on the identity would be keying on the thing that already matches.
        val wasAlone = files.size == 1
        if (files.add(file.absolutePath) && wasAlone) {
            report(
                "${files.joinToString(", ")} share one semantic graph, because nothing distinguishes " +
                    "them but their file name: $graph. Their facts are still attributed to both files " +
                    "together, but not to one or the other. Re-run with --git-provenance auto, or with " +
                    "--source-map for descriptors pulled from elsewhere, so each file's repository " +
                    "path names its graph."
            )
        }
    }

    /** Says once per run which input files a non-empty source map did not describe. */
    private fun reportUnmappedSources() {
        if (unmappedSources.isEmpty()) return
        report(
            "${unmappedSources.size} input file(s) are not in the source map, so their provenance " +
                "describes this repository rather than the one they came from: " +
                "${unmappedSources.sorted().joinToString(", ")}. Re-run the pull that writes the map, " +
                "or drop --source-map if these files are committed here."
        )
    }

    /**
     * The `kind` of the entity [iri] mints for, or null if [iri] is not one of [model]'s own
     * entities — used only to decide whether a `dependsOn` edge additionally carries
     * `bs:usesResource`.
     */
    private fun entityKindOf(iri: IRI, entityIriByRef: Map<String, IRI>, model: BackstageModel): String? {
        val ref = entityIriByRef.entries.firstOrNull { it.value == iri }?.key ?: return null
        return model.entities.firstOrNull { BackstageEntityRef.of(it).key == ref }?.kind
    }

    /**
     * The names an index annotation may refer to [entity] by.
     *
     * A Backstage entity has several usable names and an author will reach for whichever they
     * already have in front of them:
     *
     * | | `kind: Component`, `namespace: default`, `name: order-service` |
     * |---|---|
     * | entity name | `order-service` |
     * | entity ref | `Component:default/order-service`, and the lowercase form Backstage prints |
     * | minted id | `component/default/order-service` |
     *
     * The ref is included in both casings because Backstage's own docs write it lowercase
     * (`component:default/order-service`) while the catalog file spells `kind` capitalised, so the
     * two are the same reference typed from two places. The bare name is included because within one
     * catalog it is usually unique — and when it is not, [AnnotationSubjects] refuses it rather than
     * picking one.
     *
     * The minted id is now the reference with `/` for `:`, so it differs from the lowercase ref by one
     * character. It stays in the list regardless: an author reading an IRI out of a published graph is
     * copying that form, not reconstructing the ref from it.
     */
    private fun entityAliases(
        entity: BackstageEntity,
        mintedId: String,
        selfRef: String,
    ): List<String> = listOf(
        entity.name,
        selfRef,
        selfRef.lowercase(),
        mintedId,
    )

    /**
     * Maps the index's `elements:`, `links:` and `data:` entries into the graph.
     *
     * The whole route is the index, because a Backstage catalog file is another product's schema.
     * BPMN has `extensionElements` and PlantUML has comments no renderer touches; a `.yaml` owned by
     * Backstage has neither, and adding a key to it would be a claim on a format this converter only
     * reads.
     *
     * There is no `arch:View` here — a catalog is not a diagram — so a view-level statement lands on
     * the model, the same collapse the flat index schema makes for every entry-level field.
     */
    private fun emitExtensionData(
        opts: ConversionOptions,
        annotationAliases: List<Pair<IRI, List<String>>>,
        graph: IRI,
        modelIri: IRI,
        mb: ModelBuilder,
    ) {
        val elementAssertions = opts.metadata?.assertions.orEmpty()
        val viewAssertions = opts.metadata?.viewAssertions.orEmpty()
        val modelAssertions = opts.metadata?.modelAssertions.orEmpty()
        if (elementAssertions.isEmpty() && viewAssertions.isEmpty() && modelAssertions.isEmpty()) {
            return
        }

        val warn: (String) -> Unit = { message ->
            val located = "${opts.inputFile.name}: $message"
            log.warn(located)
            report(located)
        }
        val emitter = ExtensionAssertionEmitter(
            prefixes = opts.metadata?.prefixes.orEmpty(),
            nsGlobalId = opts.nsGlobalId,
            warn = warn,
            vf = vf,
        )

        var written = 0
        if (elementAssertions.isNotEmpty()) {
            val subjects = AnnotationSubjects.of(annotationAliases)
            written += emitter.emit(elementAssertions, graph, { name ->
                subjects.resolve(name) { ambiguous, matches ->
                    warn(
                        "'$ambiguous' matches ${matches.size} entities " +
                            "(${matches.joinToString { it.localName }}), so the annotation was not " +
                            "attached. Use the entity ref — kind:namespace/name — which is unique."
                    )
                }
            }, mb)
        }
        // Both levels are about the model: see the note above.
        written += emitter.emitAbout(viewAssertions + modelAssertions, graph, modelIri, mb)

        log.info(
            "{}: mapped {} extension triple(s) from {} index assertion(s)",
            opts.inputFile.name, written,
            elementAssertions.size + viewAssertions.size + modelAssertions.size,
        )
    }

    /**
     * The IRI [ref] points at.
     *
     * An entity of this model is found by its triplet, so every way of writing the reference reaches
     * the same node. A reference to something the model does not hold — an entity that was renamed, a
     * `dependsOn` whose kind was left off, or a catalog split across repositories where each file is
     * converted as its own model — still mints the id that entity *would* have, so the two sides join
     * if the missing entity arrives in this model later.
     *
     * They do not join across models: IRIs carry the model id, so `group/default/team-payments` in
     * `payments-services` and the same entity in `platform-org` are two nodes. A cross-file reference
     * therefore needs the files converted into one model, not merely merged afterwards.
     *
     * Until then the node carries no type, which is a fact about the catalog rather than something to
     * paper over: `core-shapes` reports it, and so does the warning here, because a relationship whose
     * end nothing describes is usually a typo.
     */
    private fun resolve(
        ref: BackstageEntityRef,
        rel: BackstageRelation,
        entityIriByRef: Map<String, IRI>,
        mint: IriMinting,
        alreadyWarned: MutableSet<String>,
        opts: ConversionOptions,
    ): IRI {
        entityIriByRef[ref.key]?.let { return it }

        if (alreadyWarned.add(ref.key)) {
            val message = "${opts.inputFile.name}: '${rel.type}' on ${rel.source.ref} names " +
                "${ref.ref}, which model '${opts.modelId}' does not declare. The relationship " +
                "points at element/${ref.elementPath}, a node nothing in this model describes. If " +
                "that entity lives in another catalog file, convert the files into one model."
            log.warn(message)
            report(message)
        }
        return mint.elementIri(ref.elementPath)
    }

    /**
     * The IRI [rel]'s target points at.
     *
     * An entity target goes through [resolve], so a reference the catalog does not declare is warned
     * about and still mints the id that entity would have. An external target is already an IRI and
     * needs neither: nothing in this model claims to describe it, so there is no absence to report.
     */
    private fun resolveTarget(
        rel: BackstageRelation,
        entityIriByRef: Map<String, IRI>,
        mint: IriMinting,
        alreadyWarned: MutableSet<String>,
        opts: ConversionOptions,
    ): IRI = when (val target = rel.target) {
        is RelationEndpoint.Entity ->
            resolve(target.ref, rel, entityIriByRef, mint, alreadyWarned, opts)
        is RelationEndpoint.External -> vf.createIRI(target.iri)
    }

    /**
     * Relationships from the custom `spec` fields that `spec-relations:` declares.
     *
     * Backstage
     * [permits a house field in `spec`](https://github.com/backstage/backstage/blob/master/docs/features/software-catalog/extending-the-model.md#adding-new-fields-to-the-spec-object-of-an-existing-kind)
     * while advising against it, and real catalogs carry them — so they are read, but only where the
     * configuration says what one means. Three things are the author's to state and none is guessed:
     * that the field holds references at all (by appearing under `spec-relations:`), the kind a bare
     * reference defaults to (its value there), and the predicate to write (`predicates:`).
     *
     * A declared field a descriptor does not carry produces nothing and says nothing: the declaration
     * describes the catalog's schema, not every entity in it.
     */
    private fun customSpecRelations(
        model: BackstageModel,
        opts: ConversionOptions,
    ): List<BackstageRelation> {
        val relations = mutableListOf<BackstageRelation>()
        for (entity in model.entities) {
            val self = BackstageEntityRef.of(entity)
            for ((field, values) in entity.customSpecFields) {
                if (opts.typeMapping.isAmbiguousSpecField(field)) {
                    ambiguousSpecFields += field
                    continue
                }

                // This loop owns the reporting for both kinds of declared field, so it checks a
                // literal field's declaration and value before handing it over — otherwise an empty
                // 'spec-literals:' field would go unmentioned, [emitCustomSpecLiterals] having nothing
                // to emit and no bucket to put it in.
                val isLiteral = opts.typeMapping.isSpecLiteral(field)
                val defaultKind = opts.typeMapping.specRelationKind(field)
                if (!isLiteral && defaultKind == null) {
                    undeclaredSpecFields += field
                    continue
                }
                if (values.isEmpty()) {
                    unusableSpecFields += field
                    continue
                }
                // Declared as a literal: already emitted as a property of the entity.
                if (isLiteral || defaultKind == null) continue
                for (value in values) {
                    val raw = value.toString()
                    val target = specTarget(raw, defaultKind, self.namespace, opts)
                    if (target == null) {
                        val message = "${opts.inputFile.name}: ${self.ref} has a 'spec.$field' value " +
                            "that is not a readable reference: '$raw'. Ignored."
                        log.warn(message)
                        report(message)
                        continue
                    }
                    relations += BackstageRelation(
                        type = field,
                        source = self,
                        target = target,
                        sourceFile = entity.sourceFile,
                    )
                }
            }
        }
        return relations
    }

    /**
     * Custom `spec` fields declared under `spec-literals:`, as properties of [subject].
     *
     * The counterpart of [customSpecRelations]: same declaration mechanism, same predicate resolution,
     * but the value stays a value. A list yields one triple per item, so a multi-valued house field
     * behaves the same whether its values are references or literals.
     *
     * Reporting is left to [customSpecRelations], which walks the same fields and owns the three
     * buckets — an ambiguous declaration, an unreadable value, an undeclared key — so a field is
     * counted once rather than once per loop that looks at it.
     */
    private fun emitCustomSpecLiterals(
        mb: ModelBuilder,
        subject: IRI,
        entity: BackstageEntity,
        opts: ConversionOptions,
    ) {
        for ((field, values) in entity.customSpecFields) {
            if (!opts.typeMapping.isSpecLiteral(field)) continue
            if (opts.typeMapping.isAmbiguousSpecField(field)) continue
            if (values.isEmpty()) continue

            val predicate = directPredicateIri(field, opts, reportWhenMissing = true) ?: continue
            for (value in values) mb.add(subject, predicate, literalOf(value))
        }
    }

    /**
     * `metadata.labels`, one predicate per key.
     *
     * The ontology publishes [`bs:label`](https://meta.linked.archi/backstage/onto#label) as an
     * *abstract super-property* for an entity's labels, which is a statement about the shape of the
     * vocabulary rather than a predicate to write: a key/value pair cannot live on a super-property
     * without losing the key. Each label key therefore mints its own predicate, by the same two routes
     * an annotation with no published term takes — a prefixed key against `namespaces:`, a bare key
     * against `--ns-vocab` — so labels and annotations behave identically and a reader learns one rule.
     *
     * Values are always literals. Backstage borrows Kubernetes' label semantics and says outright that
     * both key and value are strings, so unlike a `spec` field there is nothing to declare and no
     * reference to resolve. The label prefix rules are the annotation rules too: `backstage.io/` is
     * reserved, a third-party key should carry the owning domain, and a bare key is local to one
     * instance.
     */
    private fun emitLabels(
        mb: ModelBuilder,
        subject: IRI,
        labels: Map<String, String>,
        opts: ConversionOptions,
    ) {
        for ((key, value) in labels) {
            val prefix = key.substringBefore('/', missingDelimiterValue = "")
            val local = if (prefix.isEmpty()) key else key.substringAfter('/')

            if (!isMintableLocalName(local)) {
                unreachableLabels += key
                continue
            }
            val namespace = if (prefix.isEmpty()) opts.nsVocab else opts.typeMapping.namespaces[prefix]
            if (namespace == null) {
                unreachableLabels += key
                continue
            }
            mb.add(subject, vf.createIRI(namespace, local), vf.createLiteral(value))
        }
    }

    /**
     * Custom `metadata` keys declared under `metadata-literals:`, as properties of [subject].
     *
     * The `metadata` counterpart of [emitCustomSpecLiterals], and deliberately its twin: same predicate
     * resolution, same datatype handling, same reporting. The only asymmetry is that there is no
     * relation form, `metadata` being where Backstage puts descriptive fields rather than references.
     */
    private fun emitCustomMetadataLiterals(
        mb: ModelBuilder,
        subject: IRI,
        entity: BackstageEntity,
        opts: ConversionOptions,
    ) {
        for ((field, values) in entity.customMetadataFields) {
            if (!opts.typeMapping.isMetadataLiteral(field)) {
                undeclaredMetadataFields += field
                continue
            }
            if (values.isEmpty()) {
                unusableMetadataFields += field
                continue
            }
            val predicate = metadataPredicateIri(field, opts) ?: continue
            for (value in values) mb.add(subject, predicate, literalOf(value))
        }
    }

    /**
     * `status.items`, one node per item, under a namespace the reader owns.
     *
     * A status item is a compound — which system reported it, at what level, saying what — so it cannot
     * be flattened onto the entity without losing which level belongs to which message. It becomes a node
     * of its own, the shape `metadata.links` already uses for the same reason.
     *
     * **No `bs:` term exists for any of this**, and none is invented. The ontology publishes nothing for
     * `status`, so the whole structure hangs off `--ns-vocab`; without one, the items are reported and
     * dropped. That gap is filed upstream — see `todo/UPSTREAM-REQUEST-backstage-kinds-and-status.md`.
     *
     * Only a catalog API dump carries this, so for an authored descriptor the loop does not run.
     */
    private fun emitStatusItems(
        mb: ModelBuilder,
        subject: IRI,
        entity: BackstageEntity,
        opts: ConversionOptions,
    ) {
        if (entity.statusItems.isEmpty()) return

        val vocabNs = opts.nsVocab
        if (vocabNs == null) {
            statusWithoutNamespace += entity.statusItems.size
            return
        }
        for (item in entity.statusItems) {
            // Named after the entity and what the item says: `{entity}/status/{digest}` (PartIri).
            val node = PartIri.part(subject, "status", item.type, item.level, item.message)
            mb.add(subject, vf.createIRI(vocabNs, "hasStatusItem"), node)
            item.type?.let { mb.add(node, vf.createIRI(vocabNs, "statusType"), vf.createLiteral(it)) }
            item.level?.let { mb.add(node, vf.createIRI(vocabNs, "statusLevel"), vf.createLiteral(it)) }
            item.message?.let { mb.add(node, vf.createIRI(vocabNs, "statusMessage"), vf.createLiteral(it)) }
        }
    }

    /**
     * The predicate for a declared house `metadata` key, or null when none can be reached.
     *
     * `predicates:` first, then `--ns-vocab` — the same order a house `spec` field follows, so one
     * configuration answers for both and neither invents a term in `bs:`.
     */
    private fun metadataPredicateIri(field: String, opts: ConversionOptions): IRI? {
        opts.typeMapping.predicateIri(field)?.let { return vf.createIRI(it) }
        val vocabNs = opts.nsVocab
        if (vocabNs != null && isMintableLocalName(field)) return vf.createIRI(vocabNs, field)
        unreachableMetadataFields += field
        return null
    }

    /**
     * [value] as an RDF literal, typed from what the YAML loader made of it.
     *
     * The catalog already stated the datatype by writing `42` rather than `"42"`, so nothing is
     * declared and nothing is guessed. An author who wants the string quotes it, which is also the
     * remedy for YAML 1.1 reading `yes`, `no`, `on` and `off` as booleans.
     *
     * `Integer` and `Long` become `xsd:integer` rather than RDF4J's narrower `xsd:int` / `xsd:long`,
     * because the width of the Java box is an artefact of the loader and not something the catalog
     * said. A date is normalised to UTC, so the same descriptor converts identically wherever it runs.
     */
    private fun literalOf(value: Any): org.eclipse.rdf4j.model.Literal = when (value) {
        is Boolean -> vf.createLiteral(value)
        is Int -> vf.createLiteral(java.math.BigInteger.valueOf(value.toLong()))
        is Long -> vf.createLiteral(java.math.BigInteger.valueOf(value))
        is java.math.BigInteger -> vf.createLiteral(value)
        is java.math.BigDecimal -> vf.createLiteral(value)
        is Double -> vf.createLiteral(value)
        is Float -> vf.createLiteral(value.toDouble())
        is java.util.Date -> vf.createLiteral(value.toInstant().toString(), XSD.DATETIME)
        else -> vf.createLiteral(value.toString())
    }

    /**
     * What one value of a custom `spec` field points at, or null when it reads as nothing.
     *
     * Resolved by [ValueResolver], the same three rules every extension route uses — a prefixed name
     * against `namespaces:`, then an absolute IRI — with one addition at the end that belongs to
     * Backstage: anything else is an **entity reference**. That order matters and is deliberate.
     *
     * A declared prefix wins, because the author's own declaration is better evidence than a guess,
     * which is the rule the rest of the codebase already follows. The consequence worth knowing is
     * that declaring a namespace prefix which happens to be a Backstage kind — `resource`, `user` —
     * takes that spelling away from the entity-reference reading in these fields. Nothing rejects it,
     * because a prefix like that is a mistake nobody makes twice and refusing the whole run over it
     * would be worse than the ambiguity.
     *
     * A bare name reaching the entity-reference branch is why `--ns-global-id` is not passed to the
     * resolver: it would claim `prod-cluster` for an IRI base and take the common case away from the
     * reading that is almost always meant in a catalog.
     */
    private fun specTarget(
        raw: String,
        defaultKind: String,
        defaultNamespace: String,
        opts: ConversionOptions,
    ): RelationEndpoint? {
        val value = ExtensionValue.of(raw) { opts.typeMapping.namespaces[it] }
        return when (val resolved = ValueResolver.resolve(value, null, "--ns-global-id")) {
            is Resolution.AsIri -> RelationEndpoint.External(resolved.iri)
            is Resolution.Unresolvable ->
                BackstageEntityRef.parse(raw, defaultKind, defaultNamespace)
                    ?.let { RelationEndpoint.Entity(it) }
        }
    }

    /**
     * The direct predicate for a relationship of [type], or null when there is none to write.
     *
     * A documented relation has one in the published ontology. A custom `spec` field does not, so the
     * predicate comes from `predicates:` keyed by the field name, or failing that from `--ns-vocab`
     * plus the field name — the same two routes an unmapped annotation takes, and for the same reason:
     * a term this converter does not own is never minted in `bs:`.
     *
     * @param reportWhenMissing whether a custom field reaching no predicate is worth reporting. It is
     *   when the direct triple is the statement's only form, and it is not when a qualified
     *   relationship already carries it and this would merely have been a shortcut.
     */
    private fun directPredicateIri(
        type: String,
        opts: ConversionOptions,
        reportWhenMissing: Boolean,
    ): IRI? {
        REL_TYPE_TO_PREDICATE[type]?.let { return vf.createIRI(BS_NS, it) }

        opts.typeMapping.predicateIri(type)?.let { return vf.createIRI(it) }

        val vocabNs = opts.nsVocab
        if (vocabNs != null && isMintableLocalName(type)) return vf.createIRI(vocabNs, type)

        if (reportWhenMissing) unreachableSpecFields += type
        return null
    }

    /** One of the core's relationship types: its class, its qualified predicate and its direct one. */
    private data class CoreRelationship(val type: IRI, val qualified: IRI, val direct: IRI)

    /**
     * The core's type for a Backstage relation of [type] with an end that has no Backstage class.
     *
     * Depends On for `dependsOn` and `usesResource`, the two relations whose predicates are
     * subproperties of `arch:dependsOn`. Association for the others: none of them is aligned with a
     * core relationship, and Association says no more than that the two have to do with each other.
     */
    private fun coreRelationship(type: String, vocab: LinkedArchiVocab): CoreRelationship =
        if (type == "dependsOn" || type == "usesResource") {
            CoreRelationship(vocab.dependsOnType, vocab.qualifiedDependsOn, vocab.dependsOn)
        } else {
            CoreRelationship(vocab.association, vocab.qualifiedAssociation, vocab.associatedWith)
        }

    /**
     * Says once per run which relationships were written as one of the core's types, an end having no
     * Backstage class, with the kinds at those ends and what keeps a Backstage class.
     */
    private fun reportAcrossLanguages(opts: ConversionOptions) {
        if (acrossLanguages.isEmpty()) return
        val total = acrossLanguages.values.sum()
        val byType = acrossLanguages.entries.joinToString(", ") { (type, n) -> "$type ($n)" }
        val message = "${opts.inputFile.name}: $total relationship(s) have an end with no Backstage class: " +
            "$byType. The bs: relationship classes relate the kinds the ontology publishes, and their " +
            "shapes say so, so these were written as the core's arch:DependsOn (dependsOn) or " +
            "arch:Association (any other relation). The kinds at those ends: " +
            "${kindsOutsideBackstage.sorted().joinToString(", ")}. Give such a kind a bs: class under " +
            "'elements:' in --type-mapping if it is one, or name a class under 'relationships:' for the " +
            "relation type, which then decides for every relationship of that type."
        log.warn(message)
        report(message)
    }

    /**
     * Says once per run what `metadata` and the entity kinds did not reach the graph, and why.
     *
     * Grouped by key like every other report here, since a catalog carrying one house label on forty
     * components has one thing to fix.
     */
    private fun reportMetadataGaps(opts: ConversionOptions) {
        val file = opts.inputFile.name

        if (unreachableLabels.isNotEmpty()) {
            val listed = unreachableLabels.sorted().joinToString(", ")
            val message = "$file: ${unreachableLabels.size} metadata label(s) reached no predicate: " +
                "$listed. A label key becomes a predicate the same way an annotation key does — declare " +
                "its prefix under 'namespaces:' in --type-mapping for a key like " +
                "'deployments.example.net/register-srv', or pass --ns-vocab <your namespace> for a " +
                "bare key. The ontology's bs:label is an abstract super-property and is not emitted."
            log.warn(message)
            report(message)
        }

        if (undeclaredMetadataFields.isNotEmpty()) {
            val listed = undeclaredMetadataFields.sorted().joinToString(", ")
            val message = "$file: ${undeclaredMetadataFields.size} metadata field(s) reached no " +
                "predicate and were not read: $listed. Backstage leaves the metadata object open for " +
                "extension but publishes no term for a house key, so each is read once declared under " +
                "'metadata-literals:' in --type-mapping, with a predicate under 'predicates:' or a " +
                "namespace via --ns-vocab. A key/value classifier usually belongs in metadata.labels " +
                "instead, which needs no declaration."
            log.warn(message)
            report(message)
        }

        if (unusableMetadataFields.isNotEmpty()) {
            val listed = unusableMetadataFields.sorted().joinToString(", ")
            val message = "$file: ${unusableMetadataFields.size} declared metadata field(s) held no " +
                "readable value — an empty value, or a nested mapping: $listed. Write a scalar or a " +
                "list of scalars."
            log.warn(message)
            report(message)
        }

        if (unreachableMetadataFields.isNotEmpty()) {
            val listed = unreachableMetadataFields.sorted().joinToString(", ")
            val message = "$file: ${unreachableMetadataFields.size} declared metadata field(s) reached " +
                "no predicate, so nothing was written for them: $listed. Give each an IRI under " +
                "'predicates:' in --type-mapping, or pass --ns-vocab <your namespace>."
            log.warn(message)
            report(message)
        }

        if (statusWithoutNamespace > 0) {
            val message = "$file: $statusWithoutNamespace status item(s) were not emitted. The published " +
                "ontology has no term for 'status', so this converter has nothing to map them onto and " +
                "will not invent one in bs:. Pass --ns-vocab <your namespace> to publish them as " +
                "hasStatusItem / statusType / statusLevel / statusMessage under a namespace you own."
            log.warn(message)
            report(message)
        }

        if (unclassifiedKinds.isNotEmpty()) {
            val listed = unclassifiedKinds.sorted().joinToString(", ")
            val message = "$file: ${unclassifiedKinds.size} entity kind(s) carry no notation class: " +
                "$listed. The ontology publishes a class for each kind Backstage documents — Component, " +
                "System, API, Resource, Domain, Group, User, Template and Location — and none for a house " +
                "kind. Nothing is invented in bs: for them. " +
                "These entities are still emitted as arch:Element with their labels, identity and " +
                "relations, a documented relation as one of the core's types — to type them, name a " +
                "class under 'elements:' in --type-mapping (keyed on the lowercased kind) or pass " +
                "--ns-vocab <your namespace>."
            log.warn(message)
            report(message)
        }

        if (unnamedTokens.isNotEmpty()) {
            val listed = unnamedTokens.joinToString(", ")
            val message = "$file: ${unnamedTokens.size} spec.type, lifecycle or visibility value(s) are " +
                "not ones the Backstage ontology names: $listed. Each of these vocabularies is open, so a " +
                "value of your own is legitimate, but it is your organisation's term and nothing is " +
                "invented in bs: for it, so it was left out. Pass --ns-vocab <your namespace> to have an " +
                "individual minted for each there."
            log.warn(message)
            report(message)
        }
    }

    /**
     * Says once per run which custom `spec` fields did not reach the graph, and what would reach them.
     *
     * Grouped by field rather than by entity, like the annotation report: a catalog where forty
     * components carry the same house field has one thing to fix, not forty.
     */
    private fun reportSpecFieldGaps(opts: ConversionOptions) {
        val file = opts.inputFile.name

        if (undeclaredSpecFields.isNotEmpty()) {
            val listed = undeclaredSpecFields.sorted().joinToString(", ")
            // Phrased to be true of every field that lands here, without a hardcoded list of which is
            // which: a key an organisation invented, and a documented key the published ontology leaves
            // out (a Template's execution detail), are unread for one reason — no term names them — and
            // are published by one remedy. See BackstageWellKnown for why no list exists.
            val message = "$file: ${undeclaredSpecFields.size} spec field(s) reached no predicate and " +
                "were not read: $listed. This converter reads the documented fields the ontology names " +
                "terms for; anything else — a field your organisation added, or a Template's " +
                "execution detail — has no published term, and this converter does not " +
                "invent one. To publish it, declare the key in --type-mapping: 'spec-relations:' with " +
                "the kind a bare reference defaults to (e.g. 'deployedTo: Resource') if its value names " +
                "another entity, or 'spec-literals:' if its value is a value, together with a predicate " +
                "under 'predicates:' or a namespace via --ns-vocab."
            log.warn(message)
            report(message)
        }

        if (unusableSpecFields.isNotEmpty()) {
            val listed = unusableSpecFields.sorted().joinToString(", ")
            val message = "$file: ${unusableSpecFields.size} declared custom spec field(s) held no " +
                "readable value — an empty value, or a nested mapping: $listed. Write a scalar or a " +
                "list of scalars."
            log.warn(message)
            report(message)
        }

        if (ambiguousSpecFields.isNotEmpty()) {
            val listed = ambiguousSpecFields.sorted().joinToString(", ")
            val message = "$file: ${ambiguousSpecFields.size} custom spec field(s) are declared both " +
                "under 'spec-relations:' and 'spec-literals:', so nothing was emitted for them: " +
                "$listed. A field's value is either a reference or a literal — remove whichever " +
                "declaration is wrong."
            log.warn(message)
            report(message)
        }

        if (unreachableSpecFields.isNotEmpty()) {
            val listed = unreachableSpecFields.sorted().joinToString(", ")
            val message = "$file: ${unreachableSpecFields.size} declared custom spec field(s) reached " +
                "no predicate, so nothing was written for them: $listed. Give each one an IRI under " +
                "'predicates:' in --type-mapping, or pass --ns-vocab <your namespace> to mint them " +
                "under a namespace you own."
            log.warn(message)
            report(message)
        }
    }
}
