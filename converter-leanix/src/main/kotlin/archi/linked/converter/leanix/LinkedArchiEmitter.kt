package archi.linked.converter.leanix

import archi.linked.converter.core.BaseLinkedArchiEmitter
import archi.linked.converter.core.IriMinting
import archi.linked.converter.core.IriSegment
import archi.linked.converter.core.LinkedArchiVocab
import archi.linked.converter.core.PartIri
import archi.linked.converter.core.ShapeRegistry
import archi.linked.converter.core.Succession
import archi.linked.converter.core.extension.AnnotationSubjects
import archi.linked.converter.core.extension.ExtensionAssertionEmitter
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.util.ModelBuilder
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.model.vocabulary.XSD

/**
 * Emits Linked.Archi RDF from a [LeanIxModel], aligned to a published LeanIX Meta Model vocabulary.
 *
 * ## Everything typed here is declared upstream
 *
 * Classes and relationships come from [LeanIxVocabulary], which transcribes the published documents.
 * Nothing is minted into `lmm:` — a fact sheet type the ontology does not declare gets `lmm:FactSheet`
 * and a warning, not an invented subclass, because `lmm:` is a published namespace this converter reads
 * rather than owns.
 *
 * ## Which vocabulary, though
 *
 * Both LeanIX meta models are live, so [ConversionOptions.metaModel] decides: `lmm:` v4 by default, `lmm3:`
 * v3 for a workspace that has not migrated. It moves three things together — the fact sheet class namespace,
 * the `arch:Metamodel` the model conforms to, and whether relationships reach a class at all — and
 * [LeanIxMetaModel] holds the reasoning for each. The attribute terms below are v4's either way.
 *
 * ## Attributes
 *
 * The ontology now declares the attribute set every workspace has, so almost nothing needs a fallback.
 * Where a term was already published elsewhere the ontology deliberately does not shadow it, and neither
 * does this:
 *
 * | LeanIX | Emitted as |
 * |---|---|
 * | fact sheet id | `skos:notation` |
 * | display name | `skos:prefLabel` (language-tagged, as `lmmsh:LeanIXFactSheetLabelShape` requires) |
 * | name, when it differs | `skos:altLabel` |
 * | description | `skos:definition` |
 * | fact sheet type name | `dct:type`, verbatim |
 * | fact sheet subtype | `rdf:type` — an `lmm:` class where one is declared, else mapped or minted; plus the token itself behind `--ns-vocab` |
 * | created / updated | `dct:created` / `dct:modified` |
 * | fact sheet URL | `schema:url` |
 * | `status` | `lmm:factSheetStatus` → `lmm:StatusActive` and friends |
 * | `completion` | `lmm:completion`, an `xsd:decimal` in 0..1 |
 * | `lifecycle.asString` | `ap:atLifecycleStage` → `ap:Active` and friends |
 * | dated phases | `lmm:hasLifecyclePhase` → `lmm:LifecyclePhase` |
 * | subscriptions | `lmm:hasSubscription` → `lmm:Subscription` |
 * | tags | `lmm:hasTag` → `lmm:Tag`, plus `schema:keywords` on the fact sheet |
 * | relation validity dates | `schema:validFrom` / `schema:validThrough` |
 *
 * **Workspace-defined fields are the one exception**, and the ontology says so explicitly: they are
 * per-tenant by definition, so there is nothing to declare. They remain behind `--ns-vocab`.
 *
 * Two details the shapes make load-bearing rather than cosmetic. `lmm:completion` must be an
 * `xsd:decimal` — a `double` fails `sh:datatype` — so it is emitted from a `BigDecimal`. And a
 * `lmm:LifecyclePhase` must carry **both** a stage and a start date, so a phase missing either is
 * skipped rather than emitted half-formed.
 */
class LinkedArchiEmitter(
    /**
     * Reports what the author needs to act on, beside the log.
     *
     * A fact sheet type the ontology has no class for, a relation the mapping table does not know, an
     * index annotation matching two fact sheets — all are the author's to fix, in the pull configuration,
     * the type mapping or the index, and a run that only logs them has told nobody.
     */
    private val report: (String) -> Unit = {},
) : BaseLinkedArchiEmitter("leanix") {

    private val log = org.slf4j.LoggerFactory.getLogger(LinkedArchiEmitter::class.java)

    companion object {
        /** The published LeanIX Meta Model v4 ontology namespace. */
        const val LMM_NS = LeanIxVocabulary.NS

        /**
         * What can be the local part of an IRI: an XML NCName, near enough.
         *
         * The same regex the Backstage converter uses before minting a class for an unpublished kind, and
         * for the same reason — a subtype token comes from an admin screen, so it can contain a space, a
         * slash or nothing at all.
         */
        private val MINTABLE_LOCAL_NAME = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")
    }

    // ── Published terms this converter maps LeanIX attributes onto ──────────────
    //
    // Every one of these is already published somewhere, which is the point: the LeanIX v4 ontology
    // declares no datatype properties, so an attribute either reaches a term that already exists or it
    // goes to the author's own namespace. None of them is minted in `lmm:`.

    /** `dct:type` — the workspace's own type token, for a fact sheet and for a relation field name. */
    private val DCT_TYPE = vf.createIRI("http://purl.org/dc/terms/type")
    private val DCT_CREATED = vf.createIRI("http://purl.org/dc/terms/created")
    private val DCT_MODIFIED = vf.createIRI("http://purl.org/dc/terms/modified")

    /** `schema:url` — the fact sheet's page in the workspace. */
    private val SCHEMA_URL = vf.createIRI("https://schema.org/url")

    /** `schema:validFrom` / `schema:validThrough` — LeanIX's `activeFrom` / `activeUntil`, exactly. */
    private val SCHEMA_VALID_FROM = vf.createIRI("https://schema.org/validFrom")
    private val SCHEMA_VALID_THROUGH = vf.createIRI("https://schema.org/validThrough")

    /** `rdf:reifies` — the RDF 1.2 bridge from a relationship resource to its direct triple. */
    private val RDF_REIFIES = vf.createIRI(RDF.NAMESPACE, "reifies")

    /** `schema:email` — a stakeholder's address, so people join across notations on more than a label. */
    private val SCHEMA_EMAIL = vf.createIRI("https://schema.org/email")

    fun emit(model: LeanIxModel, opts: ConversionOptions): Model {
        // The model id, not nothing: several exports can be converted into one model, and folder
        // position counters have to continue across them or each file restarts at 1 and the model's
        // folders hold several members claiming the same `schema:position`.
        resetState(opts.modelId)

        val mint = IriMinting(vf, opts.baseIri, notationSlug, opts.modelId)
        val vocab = LinkedArchiVocab(vf, opts.nsCore, opts.nsCoreVis)

        val gSemantic = mint.semanticGraphIri()

        val gModel = mint.modelGraphIri()
        val gProv = mint.provenanceGraphIri()

        val mb = ModelBuilder()
        registerNamespaces(
            mb,
            archi.linked.converter.core.ConversionOptions(
                inputFile = opts.inputFile, baseIri = opts.baseIri, modelId = opts.modelId,
                nsCore = opts.nsCore, nsCoreVis = opts.nsCoreVis, typeMapping = opts.typeMapping,
            ),
        )
        // The attribute terms are v4's whichever meta model the fact sheet classes come from — status,
        // completion and tags are platform features, and lmm: is the only place they are declared — so
        // this prefix is always registered. Under --meta-model v3 the class namespace joins it.
        mb.setNamespace(LeanIxVocabulary.PREFIX, LMM_NS)
        if (opts.metaModel != LeanIxMetaModel.V4) {
            mb.setNamespace(opts.metaModel.prefix, opts.metaModel.ns)
        }
        // The lifecycle stages are individuals of the Architecture Processes extension, not of the LeanIX
        // ontology, so its prefix belongs in the output too — and its document has to be loaded to
        // validate against them.
        mb.setNamespace(LeanIxVocabulary.PREFIX_ARCH_PROCESSES, LeanIxVocabulary.NS_ARCH_PROCESSES)
        opts.nsVocab?.let { mb.setNamespace("vocab", it) }

        // ── Model ──
        mb.namedGraph(gModel).subject(mint.modelIri()).add(RDF.TYPE, vocab.model)
        emitModelIdentity(mb, mint, gModel, gProv)
        // The metamodel the workspace is actually shaped by. A v3 workspace claiming lmmmm:LeanIXv4 was
        // the bug this option exists to fix: the two manifests describe different fact sheet types, and
        // lmm3mm:LeanIXv3 exists precisely so v3-shaped data has something true to point at.
        mb.namedGraph(gModel).subject(mint.modelIri())
            .add(vocab.modelConformsToMetamodel, vf.createIRI(opts.metaModel.metamodelIri))

        // The workspace, on the model rather than on every fact sheet: it is one fact about the whole
        // export, and repeating it per element would say it thousands of times.
        model.workspace?.let { workspace ->
            mb.namedGraph(gModel).subject(mint.modelIri())
                .add(vocab.schemaName, vf.createLiteral(workspace.name))
            workspace.url?.let {
                mb.namedGraph(gModel).subject(mint.modelIri())
                    .add(SCHEMA_URL, vf.createLiteral(it, XSD.ANYURI))
            }
        }
        // Which fact sheet types were in scope, so a reader can tell "this workspace has no
        // ITComponents" from "ITComponents were not pulled" — a distinction nothing else carries.
        for (type in model.factSheetTypes) {
            mb.namedGraph(gModel).subject(mint.modelIri())
                .add(DCT_TYPE, vf.createLiteral(type))
        }

        // ── Folders ──
        val folders = emitStandardFolders(mb, gModel, vocab, mint, opts.modelId)

        // ── Elements ──
        val elementIriById = mutableMapOf<String, IRI>()
        val annotationAliases = mutableListOf<Pair<IRI, List<String>>>()
        val unknownTypes = mutableSetOf<String>()
        val unknownSubTypes = mutableSetOf<String>()
        val unknownTokens = mutableSetOf<String>()
        var droppedAttributes = 0
        var droppedSubTypes = 0
        val stakeholders = if (opts.emitStakeholders) {
            Stakeholders(mint, opts.labelLanguage)
        } else null

        for (sheet in model.factSheets) {
            val iri = mint.elementIri(sheet.id)
            elementIriById[sheet.id] = iri
            annotationAliases += iri to aliasesOf(sheet)

            // Every add() names its subject explicitly rather than using ModelBuilder's stateful
            // subject(...) chaining, because this block interleaves triples on the fact sheet with
            // triples on nodes for phases, subscriptions and field values. ModelBuilder tracks one
            // current subject, so the stateful form would misattribute whatever followed a node.
            mb.namedGraph(gSemantic)
            mb.add(iri, RDF.TYPE, vocab.element)
            mb.add(iri, RDF.TYPE, vocab.modelConcept)
            mb.add(iri, vocab.inModel, mint.modelIri())
            // The FactSheet root on every fact sheet, whatever its type: it is what the published label
            // shape targets, so a fact sheet without it is not validated at all. The root of the meta
            // model in force, not always v4's — `LeanIXFactSheetLabelShape` targets lmm3:FactSheet too,
            // which is what makes a v3 export a supported input rather than an archived one.
            mb.add(iri, RDF.TYPE, vf.createIRI(opts.metaModel.ns, LeanIxVocabulary.FACT_SHEET))
            elementClass(sheet, opts, unknownTypes)?.let { mb.add(iri, RDF.TYPE, it) }
            // The subtype's class as well as the type's, not instead of it. A Business Application is an
            // Application, the ontology's own subclass axiom says so, and asserting both means a query for
            // Applications still finds it without a reasoner. See subTypeClass.
            val subTypeIri = subTypeClass(sheet, opts, unknownSubTypes)
            subTypeIri?.let { mb.add(iri, RDF.TYPE, it) }


            if (opts.emitSkosLabels) {
                mb.add(iri, SKOS.PREF_LABEL, labelLiteral(sheet.label, opts.labelLanguage))
                // The other name, when the workspace has two and they differ. An alternate label is
                // exactly what skos:altLabel is for, and it keeps the source name findable.
                sheet.name?.takeIf { it != sheet.label }?.let {
                    mb.add(iri, SKOS.ALT_LABEL, labelLiteral(it, opts.labelLanguage))
                }
            }
            // The fact sheet id, not the name: the id is what the IRI was minted from and what a reader
            // needs to find the record in the workspace.
            if (opts.emitIdentifiers) mb.add(iri, DCTERMS.IDENTIFIER, vf.createLiteral(sheet.id))
            sheet.description?.let { mb.add(iri, SKOS.DEFINITION, vf.createLiteral(it)) }

            // The workspace's own type token, kept whether or not the ontology has a class for it.
            mb.add(iri, DCT_TYPE, vf.createLiteral(sheet.type))

            sheet.createdAt?.let { mb.add(iri, DCT_CREATED, dateTime(it)) }
            sheet.updatedAt?.let { mb.add(iri, DCT_MODIFIED, dateTime(it)) }
            factSheetUrl(opts, sheet)?.let { mb.add(iri, SCHEMA_URL, vf.createLiteral(it, XSD.ANYURI)) }

            emitPublishedAttributes(mb, iri, sheet, vocab, unknownTokens, stakeholders)
            droppedSubTypes += emitSubType(mb, iri, sheet, opts, classified = subTypeIri != null)
            droppedAttributes += emitWorkspaceFields(mb, iri, sheet, opts)

            emitFolderMember(mb, gModel, vocab, folders.elements, iri)
        }

        // ── Relationships ──
        val unresolved = mutableSetOf<String>()
        val unmappedRelations = mutableSetOf<String>()
        val retypedWithoutPredicate = mutableSetOf<String>()
        val crossTypeHierarchies = mutableSetOf<String>()
        val typeById = model.factSheets.associate { it.id to it.type }

        for (relation in model.relations) {
            if (relation.hierarchy) checkHierarchyTypes(relation, typeById, crossTypeHierarchies, opts)
            val relIri = mint.relationshipIri(relationshipSegment(relation))

            val srcIri = resolve(relation.sourceId, relation, elementIriById, mint, unresolved, opts)
            val tgtIri = resolve(relation.targetId, relation, elementIriById, mint, unresolved, opts)

            mb.namedGraph(gSemantic)
            mb.add(relIri, RDF.TYPE, vocab.qualifiedRelationship)
            mb.add(relIri, RDF.TYPE, vocab.modelConcept)
            mb.add(relIri, vocab.inModel, mint.modelIri())
            mb.add(relIri, vocab.source, srcIri)
            mb.add(relIri, vocab.target, tgtIri)

            // The published class, when the ontology has one. A type mapping overrides it — which is how
            // a workspace points its relations at another vocabulary — and an unmapped, unpublished
            // relation gets no subclass at all rather than an invented one.
            val mappedClass = relation.declaredTypes
                .firstNotNullOfOrNull { opts.typeMapping.relationshipClassIriOrNull(it) }
                ?: opts.typeMapping.relationshipClassIriOrNull(relation.canonicalType)
            // Under --meta-model v3 there is no published relationship to reach: v3 declares fact sheet
            // classes only. The v4 classes are deliberately not borrowed — every endpoint shape names a
            // v4 class at each end, so an lmm:Supports between two lmm3:Applications would be a
            // violation rather than a richer graph. See LeanIxMetaModel.
            val published = relation.published?.takeIf { opts.metaModel.declaresRelationships }
            when {
                mappedClass != null -> mb.add(relIri, RDF.TYPE, vf.createIRI(mappedClass))
                published != null ->
                    mb.add(relIri, RDF.TYPE, vf.createIRI(LMM_NS, published.qualifiedClass))
                !opts.metaModel.declaresRelationships -> reportOnce(unmappedRelations, "v3") {
                    "${opts.inputFile.name}: Meta Model v3 publishes no relationships, so every " +
                        "relationship in this run carries arch:QualifiedRelationship, the workspace's own " +
                        "field name on dct:type, and no LeanIX class. That is the whole of what v3 " +
                        "declares. Use --type-mapping under 'relationships:' to point them at a " +
                        "vocabulary you have chosen."
                }
                else -> reportOnce(unmappedRelations, relation.canonicalType) {
                    "${opts.inputFile.name}: relation '${relation.declaredTypes.joinToString("/")}' is " +
                        "not one the published LeanIX v4 ontology declares, so the relationship carries " +
                        "arch:QualifiedRelationship and no LeanIX class. Map it with --type-mapping " +
                        "under 'relationships:' keyed '${relation.canonicalType}'."
                }
            }

            // The hierarchy is also a taxonomy, so `child skos:broader parent` goes out alongside the
            // relationship resource. The ontology asks for it and is precise about why it is not a
            // substitute: skos:broader carries no resource, so it cannot be typed, annotated or validated.
            // Note it runs the opposite way to the resource, which is parent → child.
            if (relation.hierarchy) mb.add(tgtIri, SKOS.BROADER, srcIri)

            // What the workspace calls this edge, one value per field name it was read from — not the
            // canonical name, which may be a published class name the workspace never uses.
            relation.declaredTypes.forEach { mb.add(relIri, DCT_TYPE, vf.createLiteral(it)) }

            // Each id the workspace gave an edge this resource stands for: the source's identifiers (ADR 0012).
            if (opts.emitIdentifiers) {
                relation.leanixIds.forEach { mb.add(relIri, DCTERMS.IDENTIFIER, vf.createLiteral(it)) }
            }
            relation.description?.let { mb.add(relIri, SKOS.DEFINITION, vf.createLiteral(it)) }
            // schema:validFrom / schema:validThrough say exactly what LeanIX's activeFrom / activeUntil
            // say, and are published, so no lmm: term has to be invented for them.
            relation.activeFrom?.let { mb.add(relIri, SCHEMA_VALID_FROM, date(it)) }
            relation.activeUntil?.let { mb.add(relIri, SCHEMA_VALID_THROUGH, date(it)) }

            // A published predicate is only safe to reach for while the resource still carries the
            // published class it was declared against. `am:Serving` replaced `lmm:Uses` above —
            // a mapped class replaces rather than adds — so `lmm:qualifiedUses`, whose
            // `rdfs:range` names `lmm:Uses`, would no longer describe this resource. And
            // rdfs:range is an *entailment*, not a constraint: a reasoner would infer the LeanIX class
            // straight back onto a resource the mapping deliberately retyped, quietly undoing the
            // retyping. So where `relationships:` has spoken, only `qualifiedPredicates:` may supply
            // the predicate, and `arch:hasQualifiedRelationship` covers the gap when it does not.
            val publishedForPredicates = published?.takeIf { mappedClass == null }

            // The qualified predicate: the route from the source element to the relationship resource.
            // Core documents this as one of the three representations every relationship gets, with
            // arch:hasQualifiedRelationship as the fallback when the metamodel has no specific one.
            val mappedQualifiedPredicate = relationMapping(relation) { opts.typeMapping.qualifiedPredicateIri(it) }
            if (mappedClass != null && mappedQualifiedPredicate == null) {
                reportOnce(retypedWithoutPredicate, relation.canonicalType) {
                    "${opts.inputFile.name}: relation '${relation.declaredTypes.joinToString("/")}' is " +
                        "retyped by 'relationships:' to <$mappedClass>, but 'qualifiedPredicates:' names " +
                        "no predicate for it — so it carries arch:hasQualifiedRelationship. The published " +
                        "LeanIX predicate is not used here: its rdfs:range is the LeanIX class the " +
                        "retyping replaced, and a reasoner would infer that class back onto the " +
                        "relationship. Add the qualified form of <$mappedClass> under " +
                        "'qualifiedPredicates:' keyed '${relation.canonicalType}'."
                }
            }
            val qualifiedPredicate = mappedQualifiedPredicate?.let { vf.createIRI(it) }
                ?: publishedForPredicates?.let { vf.createIRI(LMM_NS, it.qualified) }
                ?: vocab.hasQualifiedRelationship
            mb.add(srcIri, qualifiedPredicate, relIri)

            if (opts.emitDirectRelTriples) {
                val predicate = relationMapping(relation) { opts.typeMapping.predicateIri(it) }
                    ?.let { vf.createIRI(it) }
                    ?: publishedForPredicates?.let { vf.createIRI(LMM_NS, it.unqualified) }
                // Hierarchy already has its direct triple in skos:broader, and an unpublished relation
                // has no predicate to use, so neither invents one. A retyped relation with no
                // `predicates:` entry gets none either, for the reason above: there is no unqualified
                // form of the mapped class that this converter is entitled to guess at. Unlike the
                // qualified route there is no generic core predicate to fall back on, so the direct
                // triple is simply absent — the relationship resource still carries the statement.
                predicate?.let {
                    mb.add(srcIri, it, tgtIri)
                    // RDF 1.2 bridge, as the ArchiMate converter emits it: rdf:reifies links the
                    // relationship resource to the direct triple it qualifies.
                    mb.add(relIri, RDF_REIFIES, vf.createTripleTerm(srcIri, it, tgtIri))
                }
            }

            emitFolderMember(mb, gModel, vocab, folders.relationships, relIri)
        }

        stakeholders?.let {
            log.info(
                "{}: minted {} arch:Stakeholder resource(s) from subscriber email addresses",
                opts.inputFile.name, it.size,
            )
        }

        // ── Views ──
        // Only from a diagram export. An inventory has no view — see emitViews.
        opts.diagrams?.let { emitViews(mb, it, opts, mint, vocab, folders, gSemantic, gModel, gProv, elementIriById) }

        if (droppedAttributes > 0) {
            val message = "${opts.inputFile.name}: $droppedAttributes workspace-defined field value(s) " +
                "were not emitted. These are the one attribute group the published ontology declares no " +
                "term for — they are defined per tenant, so there is no set to publish. Pass " +
                "--ns-vocab <your namespace> to emit them under a namespace you own."
            log.info(message)
            report(message)
        }

        // Counted separately from the attributes above, and worth its own line: a lost subtype is a lost
        // statement of *kind*, not a lost attribute. These are the fact sheets whose subtype reached
        // neither a class nor a literal, so nothing in the graph records that they are anything more
        // specific than their parent type.
        if (droppedSubTypes > 0) {
            val message = "${opts.inputFile.name}: $droppedSubTypes fact sheet(s) have a subtype that " +
                "reached neither a class nor a literal, so the graph says only what their parent type is. " +
                "Either map the subtype with --type-mapping under 'elements:', or pass " +
                "--ns-vocab <your namespace> — which both mints a class for it and keeps the token."
            log.info(message)
            report(message)
        }

        // ── Architecture state ──
        // Both levels land on the model: this converter declares no view, so there is nothing else for a
        // view-level value to attach to.
        emitArchitectureState(
            mb, gSemantic, vocab, mint.modelIri(),
            viewState = opts.metadata?.architectureState,
            modelState = opts.metadata?.modelArchitectureState,
        )

        // ── Extension data ──
        if (opts.emitExtensionData) {
            emitExtensionData(opts, annotationAliases, gSemantic, mint.modelIri(), mb)
        }

        // ── Provenance ──
        emitProvenance(
            mb, gProv, opts.baseIri, mint.modelIri(), vocab, opts.inputFile, opts.metadata,
            successorIri = Succession.successorIri(opts.metadata, opts.baseIri, notationSlug),
            runProvenance = opts.runProvenance,
            // The views graph is not described here. Its content comes from `--diagrams-export`, a
            // second file this conversion reads and which the diagram parser hands over by name only,
            // so there is no path to place it in a repository with. Deriving the views graph from the
            // fact sheet export instead would name the wrong input, which says something false where
            // saying nothing says less.
            liftedGraphs = listOf(gSemantic),
            curatedGraphs = listOf(gModel),
        )
        // When the workspace was read, which is not when it was converted. A pull can be hours or days
        // older than the conversion that published it, and a reader deciding whether the graph is current
        // needs the age of the *data*. `prov:generatedAtTime` on the source entity is the published way
        // to say that, so no lmm: term is invented for it either.
        model.exportedAt?.let {
            mb.namedGraph(gProv).subject(mint.modelIri())
                .add(vf.createIRI("http://www.w3.org/ns/prov#", "generatedAtTime"), dateTime(it))
        }

        return mb.build()
    }

    /**
     * The class for a fact sheet beyond `lmm:FactSheet`, or null when there is none to give it.
     *
     * A `--type-mapping` entry wins, then the published class when the v4 ontology declares one under the
     * workspace's own type name. Neither is a guess. An unrecognised type is **not** minted as
     * `lmm:Whatever`: that would put an undeclared term in a published namespace this converter does not
     * own. It is reported once, and the fact sheet keeps `lmm:FactSheet` — which is true, published, and
     * enough for `lmmsh:LeanIXFactSheetLabelShape` to apply — with the raw type name on `dct:type`.
     */
    private fun elementClass(
        sheet: LeanIxModel.FactSheet,
        opts: ConversionOptions,
        unknownTypes: MutableSet<String>,
    ): IRI? {
        opts.typeMapping.elementClassIriOrNull(sheet.type)?.let { return vf.createIRI(it) }

        val metaModel = opts.metaModel
        if (sheet.type in metaModel.factSheetTypes) {
            return vf.createIRI(metaModel.ns, sheet.type)
        }

        reportOnce(unknownTypes, sheet.type) {
            // A type the *other* meta model declares is almost never a custom type — it is this run
            // pointed at the wrong version. Saying so is the difference between a fixable message and one
            // that reads as a defect in the export.
            val hint = if (sheet.type in metaModel.other.factSheetTypes) {
                " It is a ${metaModel.other.token} fact sheet type, so this export probably belongs to " +
                    "Meta Model ${metaModel.other.token} — re-run with --meta-model ${metaModel.other.token}."
            } else {
                " If it is a renamed or custom type, map it with --type-mapping under 'elements:' keyed " +
                    "'${sheet.type}'."
            }
            "${opts.inputFile.name}: '${sheet.type}' is not a fact sheet type the published LeanIX " +
                "${metaModel.token} ontology declares, so its fact sheets are typed " +
                "${metaModel.prefix}:FactSheet only, with the name kept on dct:type.$hint"
        }
        return null
    }

    /**
     * The class for a fact sheet's **subtype**, or null when there is none to give it.
     *
     * ## Why a subtype gets its own class rather than a string
     *
     * A subtype is a statement of kind. `businessApplication` and `microservice` are not attributes an
     * Application happens to carry — they are what it *is*, and the published ontology agrees: it declares
     * `lmm:BusinessApplication rdfs:subClassOf lmm:Application` and eight more like it. Emitting the token
     * as a literal put that distinction somewhere no query could reach it and no shape could check it,
     * while the classes that exist for it went unused.
     *
     * The class is emitted **in addition to** the parent type's, never instead of it. `rdf:type
     * lmm:Application, lmm:BusinessApplication` is what the subclass axiom entails anyway, and asserting
     * both means a query for every Application finds this one without a reasoner in the loop — which is the
     * difference between the distinction being free to add and being a breaking change.
     *
     * ## Resolution order
     *
     * 1. `--type-mapping elements:` under `Type/subtype`, e.g. `ITComponent/service`. Qualified first
     *    because a bare subtype token is not unique across types — `service` is an ITComponent subtype in
     *    the standard metamodel, and nothing stops a workspace using the same word elsewhere.
     * 2. `--type-mapping elements:` under the bare token, tried as the workspace spells it and then
     *    capitalised, so both `businessApplication:` and `BusinessApplication:` are accepted keys.
     * 3. The published class, when the meta model in force declares one under the capitalised token. This
     *    is what reaches `lmm:BusinessApplication`, `lmm:Microservice`, `lmm:Process` and the rest — the
     *    classes the ontology has always had and nothing could previously produce.
     * 4. `--ns-vocab` plus the token, for a subtype nobody has mapped and the ontology does not declare.
     *    The Backstage converter does exactly this for an unpublished entity kind: a class in a namespace
     *    the author owns is a claim they can stand behind, where one in `lmm:` would not be.
     *
     * Failing all four the subtype is reported once and the token survives as a literal — see
     * [emitSubType], which is what makes an unmappable subtype lossless rather than merely unclassified.
     *
     * Nothing is minted in `lmm:`, the same rule [elementClass] follows: a workspace's own subtype is not
     * a term the published ontology declares, and putting one there would be undereferenceable and liable
     * to collide with a future upstream release.
     */
    private fun subTypeClass(
        sheet: LeanIxModel.FactSheet,
        opts: ConversionOptions,
        unknownSubTypes: MutableSet<String>,
    ): IRI? {
        val subType = sheet.subType?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val capitalised = subType.replaceFirstChar { it.uppercaseChar() }

        opts.typeMapping.elementClassIriOrNull("${sheet.type}/$subType")
            ?.let { return vf.createIRI(it) }
        opts.typeMapping.elementClassIriOrNull(subType)?.let { return vf.createIRI(it) }
        opts.typeMapping.elementClassIriOrNull(capitalised)?.let { return vf.createIRI(it) }

        val metaModel = opts.metaModel
        // v4: the type's own subtype, matched without case or punctuation (`saas` is `lmm:SaaS`).
        if (metaModel == LeanIxMetaModel.V4) {
            LeanIxVocabulary.subTypeClassFor(sheet.type, subType)?.let { return vf.createIRI(metaModel.ns, it) }
        }
        if (capitalised in metaModel.factSheetClasses) {
            return vf.createIRI(metaModel.ns, capitalised)
        }

        opts.nsVocab?.takeIf { isMintableLocalName(capitalised) }
            ?.let { return vf.createIRI(it, capitalised) }

        reportOnce(unknownSubTypes, "${sheet.type}/$subType") {
            "${opts.inputFile.name}: '${sheet.type}' fact sheets with subtype '$subType' reach no class: " +
                "the published LeanIX ${metaModel.token} ontology declares no " +
                "${metaModel.prefix}:$capitalised, and nothing mapped it. The token is kept, but it is a " +
                "string rather than a type. Map it with --type-mapping under 'elements:' keyed " +
                "'${sheet.type}/$subType' — or keyed '$subType' to map it wherever it appears — or pass " +
                "--ns-vocab <your namespace> to have a class minted for it there."
        }
        return null
    }

    /**
     * The raw subtype token, as a property, so the workspace's own word for the kind is never lost.
     *
     * Emitted **whether or not [subTypeClass] found a class**, which is the same bargain [elementClass]
     * already strikes with `dct:type`: the resolved class is this converter's reading of the token, and the
     * token is what the workspace actually said. When the two disagree — a mapping repointed it, or the
     * ontology spells it differently — the literal is the record of the input.
     *
     * Under `--ns-vocab` rather than `dct:type`, and that is the important part. A second `dct:type` beside
     * the parent type's would be two values under one predicate with nothing to tell them apart, which is
     * the collision the Structurizr converter's `dct:identifier` reasoning already rejected once. And
     * `schema:additionalType` is out for a different reason: schema.org declares it
     * `rdfs:subPropertyOf rdf:type`, so a literal there entails a literal in `rdf:type` position under any
     * reasoner that looks.
     *
     * @param classified whether [subTypeClass] found a class for this subtype. Only used to decide whether
     *   dropping the literal is worth reporting: a subtype that reached `rdf:type` is in the graph as a
     *   type, which is the better of the two routes, so nagging about the missing literal would be noise.
     *   A subtype that reached neither is genuinely lost, and that is worth a line.
     * @return 1 when the token was dropped **and** nothing else carried it, 0 otherwise — counted the way
     *   [emitWorkspaceFields] counts, so one run reports one total instead of a line per fact sheet
     */
    private fun emitSubType(
        mb: ModelBuilder,
        subject: IRI,
        sheet: LeanIxModel.FactSheet,
        opts: ConversionOptions,
        classified: Boolean,
    ): Int {
        val subType = sheet.subType?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
        val ns = opts.nsVocab ?: return if (classified) 0 else 1
        mb.add(subject, vf.createIRI(ns, LeanIxVocabulary.SUB_TYPE), vf.createLiteral(subType))
        return 0
    }

    /**
     * Whether [name] can be the local part of an IRI at all.
     *
     * The same guard and the same regex the Backstage converter applies before minting a class for an
     * unpublished kind. A subtype token is workspace data, so it can be anything a person typed into an
     * admin screen, and `vf.createIRI(ns, "two words")` produces an IRI no parser will read back.
     */
    private fun isMintableLocalName(name: String): Boolean = MINTABLE_LOCAL_NAME.matches(name)

    /**
     * The IRI path segment for a relationship.
     *
     * Content-addressed from the canonical relation name and the two fact sheet ids rather than from a
     * LeanIX relation id: LeanIX gives each side of an edge its own record with its own id, so an
     * id-derived IRI would mint two resources for one relationship. Same reasoning as ADR 0005.
     *
     * The composed form is used as-is because its inputs are bounded — a relation name is an identifier
     * and a fact sheet id is a 36-character UUID — so the segment lands near a hundred characters and
     * cannot grow with anything an author types. [IriSegment.bounded] is the guard for the case that
     * assumption is wrong, rather than applied unconditionally.
     *
     * The published relationship's name is used here even under `--meta-model v3`, where no `lmm:` class is
     * asserted. The segment is an identifier rather than a claim, and keeping it means an edge holds the
     * same IRI across a v3 → v4 migration — the one part of the graph that need not move when a workspace
     * upgrades. The same reasoning applies to *direction*: [LeanIxRelation] canonicalises with the v4
     * table whatever the meta model, because that is what collapses the two records LeanIX exports per
     * edge into one relationship. Using it as a de-duplication and direction oracle asserts nothing; only
     * the class emission is gated on the version.
     */
    private fun relationshipSegment(relation: LeanIxModel.Relation): String {
        val name = relation.published?.unqualified ?: relation.canonicalType
        val readable = "$name--${relation.sourceId}--${relation.targetId}"
        return if (IriSegment.fits(readable)) readable else IriSegment.bounded(readable)
    }

    /**
     * The workspace URL of a fact sheet, or null when no base is known.
     *
     * `{base}factsheet/{Type}/{id}` is the shape a LeanIX workspace uses. The base is configurable
     * because a tenant whose workspace sits on a path — `https://acme.leanix.net/acme/` — needs the path
     * included, and nothing in the export can tell whether it does.
     */
    private fun factSheetUrl(opts: ConversionOptions, sheet: LeanIxModel.FactSheet): String? {
        val base = opts.factSheetUrlBase?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val terminated = if (base.endsWith("/")) base else "$base/"
        return "${terminated}factsheet/${sheet.type}/${sheet.id}"
    }

    /**
     * The fact sheet attributes the ontology declares.
     *
     * Every value here lands on a published term. Three of them are **named individuals rather than
     * strings** — status, subscription type and lifecycle stage — which the shapes enforce with `sh:in`
     * and say so in their messages: *"A string literal such as `ACTIVE` does not satisfy this."* So an
     * unrecognised token is reported rather than passed through as a literal, because a literal would fail
     * validation while looking like data.
     */
    private fun emitPublishedAttributes(
        mb: ModelBuilder,
        subject: IRI,
        sheet: LeanIxModel.FactSheet,
        vocab: LinkedArchiVocab,
        unknownTokens: MutableSet<String>,
        stakeholders: Stakeholders?,
    ) {
        // ── status ──
        sheet.status?.let { token ->
            val individual = LeanIxVocabulary.STATUSES[token.uppercase()]
            if (individual == null) {
                reportOnce(unknownTokens, "status:$token") {
                    "'$token' is not a LeanIX fact sheet status. The published set is " +
                        "${LeanIxVocabulary.STATUSES.keys.joinToString(", ")}, and the shapes constrain " +
                        "lmm:factSheetStatus to the matching individuals, so the value was left out " +
                        "rather than emitted as a literal that would fail validation."
                }
            } else {
                mb.add(
                    subject,
                    vf.createIRI(LMM_NS, LeanIxVocabulary.FACT_SHEET_STATUS),
                    vf.createIRI(LMM_NS, individual),
                )
            }
        }

        // ── completion ──
        // xsd:decimal, not xsd:double: the shape constrains the datatype, and RDF4J maps a Kotlin Double
        // to xsd:double, which would fail it. BigDecimal gives xsd:decimal.
        sheet.completion?.let {
            mb.add(
                subject,
                vf.createIRI(LMM_NS, LeanIxVocabulary.COMPLETION),
                vf.createLiteral(java.math.BigDecimal.valueOf(it)),
            )
        }

        // ── lifecycle ──
        val atStage = vf.createIRI(LeanIxVocabulary.NS_ARCH_PROCESSES, LeanIxVocabulary.AT_LIFECYCLE_STAGE)
        sheet.lifecycle?.let { lifecycle ->
            lifecycle.current?.let { token ->
                stageIri(token, unknownTokens)?.let { mb.add(subject, atStage, it) }
            }
            for (phase in lifecycle.phases) {
                val stage = stageIri(phase.phase, unknownTokens) ?: continue
                // The shape requires both halves — a stage and the date it began — so a phase missing
                // either is skipped. A phase with no date is the fact sheet's *current* stage, which the
                // line above already emitted on the fact sheet itself.
                val startDate = phase.startDate?.takeIf { ISO_DATE.matches(it) } ?: continue
                // An IRI rather than a blank node, matching the ontology's own example
                // (`<…/element/app-1/phase/active>`), and derived from the element's IRI so it is stable
                // across runs: a re-conversion of an unchanged export produces the same phase resources.
                val node = vf.createIRI("${subject.stringValue()}/phase/${phase.phase}")
                mb.add(subject, vf.createIRI(LMM_NS, LeanIxVocabulary.HAS_LIFECYCLE_PHASE), node)
                mb.add(node, RDF.TYPE, vf.createIRI(LMM_NS, LeanIxVocabulary.LIFECYCLE_PHASE_CLASS))
                mb.add(node, atStage, stage)
                mb.add(node, vf.createIRI(LMM_NS, LeanIxVocabulary.PHASE_START), date(startDate))
            }
        }

        // ── tags ──
        // The node carries the name and the group, as the ontology asks, and the tag's own id as
        // skos:notation — "the same term a fact sheet's id uses", per its scope note.
        //
        // schema:keywords stays on the fact sheet alongside it. The ontology holds tagName in lmm:
        // because this project publishes no cross-notation keyword term, and says that when one arrives
        // tagName becomes a sub-property of it. Until then schema:keywords is what makes "everything
        // tagged Cloud" one query across PlantUML, Structurizr and LeanIX, so it is additive rather than
        // a duplicate to remove.
        for (tag in sheet.tags) {
            mb.add(subject, vocab.schemaKeywords, vf.createLiteral(tag.name))

            // Named after the fact sheet and the tag's own id — `{fact sheet}/tag/{digest}` (PartIri) —
            // so renaming a tag changes its name rather than its IRI; by its group and name when the
            // export gives no id.
            val node = tag.id?.let { PartIri.part(subject, "tag", it) }
                ?: PartIri.part(subject, "tag", null, tag.group, tag.name)
            mb.add(subject, vf.createIRI(LMM_NS, LeanIxVocabulary.HAS_TAG), node)
            mb.add(node, RDF.TYPE, vf.createIRI(LMM_NS, LeanIxVocabulary.TAG_CLASS))
            mb.add(node, vf.createIRI(LMM_NS, LeanIxVocabulary.TAG_NAME), vf.createLiteral(tag.name))
            tag.group?.let {
                mb.add(node, vf.createIRI(LMM_NS, LeanIxVocabulary.TAG_GROUP), vf.createLiteral(it))
            }
            tag.id?.let { mb.add(node, DCTERMS.IDENTIFIER, vf.createLiteral(it)) }
        }

        // ── subscriptions ──
        // The shapes require a subscription to identify its subscriber somehow: sh:or over lmm:subscriber
        // and lmm:subscriberEmail. The email always goes out, because it is what the workspace holds. The
        // stakeholder goes out only under --emit-stakeholders, because minting a resource for a person is a
        // disclosure decision rather than a modelling one — see ConversionOptions.emitStakeholders.
        for (subscription in sheet.subscriptions) {
            // Named after the fact sheet, the subscriber and the type — `{fact sheet}/subscription/{digest}`
            // (PartIri) — so a change of roles changes the roles rather than the IRI. The email is only
            // digested, together with the fact sheet, so the IRI neither spells it nor repeats one
            // segment across a person's fact sheets. Without an email, by the type and roles.
            val node = subscription.email?.let { PartIri.part(subject, "subscription", it, subscription.type) }
                ?: PartIri.part(subject, "subscription", null, subscription.type, *subscription.roles.toTypedArray())
            mb.add(subject, vf.createIRI(LMM_NS, LeanIxVocabulary.HAS_SUBSCRIPTION), node)
            mb.add(node, RDF.TYPE, vf.createIRI(LMM_NS, LeanIxVocabulary.SUBSCRIPTION_CLASS))
            subscription.email?.let {
                mb.add(node, vf.createIRI(LMM_NS, LeanIxVocabulary.SUBSCRIBER_EMAIL), vf.createLiteral(it))
            }

            val type = subscription.type?.let { token ->
                val individual = LeanIxVocabulary.SUBSCRIPTION_TYPES[token.uppercase()]
                if (individual == null) {
                    reportOnce(unknownTokens, "subscriptionType:$token") {
                        "'$token' is not a LeanIX subscription type. The published set is " +
                            "${LeanIxVocabulary.SUBSCRIPTION_TYPES.keys.joinToString(", ")}, so the value " +
                            "was left out rather than emitted as a literal the shapes would reject."
                    }
                    null
                } else {
                    mb.add(
                        node,
                        vf.createIRI(LMM_NS, LeanIxVocabulary.SUBSCRIPTION_TYPE),
                        vf.createIRI(LMM_NS, individual),
                    )
                    individual
                }
            }

            // Roles are workspace-defined strings, which is what the ontology declares them as.
            subscription.roles.forEach {
                mb.add(node, vf.createIRI(LMM_NS, LeanIxVocabulary.SUBSCRIPTION_ROLE), vf.createLiteral(it))
            }

            if (stakeholders != null) {
                val email = subscription.email
                if (email == null) {
                    // Nothing to identify the person by, so nothing to mint. The subscription still stands
                    // on its roles; it just has no subscriber resource.
                    reportOnce(unknownTokens, "stakeholder:no-email") {
                        "a subscription on ${sheet.id} names roles but no email, so no arch:Stakeholder " +
                            "could be minted for it — an export offers no other identity for a person."
                    }
                } else {
                    val stakeholder = stakeholders.iriFor(email, mb, vocab)
                    mb.add(node, vf.createIRI(LMM_NS, LeanIxVocabulary.SUBSCRIBER), stakeholder)
                    // The accountable subscriber answers for the fact sheet, which is what arch:conceptOwner
                    // means, and what the ontology names as its natural source. Responsible and Observer are
                    // not ownership: the first keeps the data accurate, the second only follows it.
                    if (type == LeanIxVocabulary.ACCOUNTABLE) {
                        mb.add(subject, vocab.conceptOwner, stakeholder)
                    }
                }
            }
        }
    }

    /**
     * Emits one `arch:View` per LeanIX diagram, with the fact sheets on its canvas as its nodes.
     *
     * ## Why only a diagram becomes a view
     *
     * A LeanIX **diagram is a view**; a fact sheet export is not. An inventory answers "what is in the
     * workspace" — a set of elements and the edges between them, with nothing said about what anybody
     * chose to show, to whom, or in what arrangement. A view minted for it would be a diagram nobody
     * drew, its membership would be "everything that was pulled", and its viewpoint would have to be
     * invented. So this runs only when a diagram export was supplied, and a conversion of the inventory
     * alone leaves the views graph absent rather than empty.
     *
     * ## Members, and deliberately no connectors
     *
     * A node per fact sheet the diagram references; **no `archvis:Link`**. A line between two boxes is
     * only meaningful as a *relationship*, and nothing in a LeanIX layout says which of the
     * relationships joining two fact sheets it stands for — an application and an interface can be joined
     * by `lmm:Provides` and `lmm:Consumes` at once, and choosing would put an arrow in the graph that nobody drew. A view
     * that says who is on it and stops there is the honest shape. Geometry is absent for the same
     * reason plus one of its own: coordinates are the part of a layout that moves when somebody nudges
     * a box. Structurizr's views carry none either.
     *
     * ## A member outside the pulled scope
     *
     * A diagram can show a fact sheet type the inventory pull did not include. The node is emitted
     * anyway, pointing at the IRI that fact sheet *would* have — the id is stable, so widening the pull
     * joins the two sides without moving an address — and it is reported, because until then the view
     * has a member nothing describes.
     */
    private fun emitViews(
        mb: ModelBuilder,
        diagrams: LeanIxDiagrams,
        opts: ConversionOptions,
        mint: IriMinting,
        vocab: LinkedArchiVocab,
        folders: StandardFolders,
        gSemantic: IRI,
        /** Where folder placement goes: a curation decision, so the curated graph rather than [gSemantic]. */
        gModel: IRI,
        gProv: IRI,
        elementIriById: Map<String, IRI>,
    ) {
        if (diagrams.isEmpty) {
            log.info("{}: the diagram export holds no diagrams, so no view was emitted", diagrams.sourceFile)
            return
        }

        mb.setNamespace(LeanIxVocabulary.PREFIX_VIEWPOINTS, opts.nsViewpoints)

        // The element index is keyed by the id exactly as the inventory spelled it; a diagram reference
        // has been lower-cased by the parser. Matching on the lower-cased form of both means a workspace
        // that upper-cases a UUID in one place and not the other still joins up.
        val elementsByLowerId = elementIriById.entries.associate { it.key.lowercase() to it.value }

        var nodeCount = 0
        var withoutMembers = 0
        val danglingMembers = mutableSetOf<String>()
        val unknownViewpoints = mutableSetOf<String>()
        val shapes = ShapeRegistry()

        for (diagram in diagrams.diagrams) {
            val viewIri = mint.viewIri(diagram.id)
            val entry = opts.diagramIndex.entryFor(diagram.id)
            // A node is named in its view after the fact sheet it shows (DD-41), so a view may draw
            // each once. The pull lists a diagram's fact sheets once each; an export that lists one
            // twice is refused rather than merged into one node.
            requireDrawnOnce(diagram.id, "fact sheet", diagram.factSheetIds, shapes) { mint.nodeIri(viewIri, it) }

            mb.namedGraph(gSemantic)
            // arch:View and arch:Diagram together, as every other converter emits them: the viewpoint
            // shapes target arch:View, and arch:Diagram is what says it is a picture rather than a table.
            mb.add(viewIri, RDF.TYPE, vocab.view)
            mb.add(viewIri, RDF.TYPE, vocab.diagram)
            mb.add(viewIri, vocab.inModel, mint.modelIri())
            mb.add(viewIri, vocab.dctIsPartOf, mint.modelIri())

            if (opts.emitSkosLabels) {
                // The index title wins over the workspace name, as it does in every other index — an
                // author renaming a diagram for publication should not have to rename it upstream.
                val label = entry?.title ?: diagram.name
                label?.let { mb.add(viewIri, SKOS.PREF_LABEL, labelLiteral(it, opts.labelLanguage)) }
            }
            if (opts.emitIdentifiers) mb.add(viewIri, DCTERMS.IDENTIFIER, vf.createLiteral(diagram.id))
            diagram.description?.let { mb.add(viewIri, SKOS.DEFINITION, vf.createLiteral(it)) }
            // Which editor drew it, kept verbatim as the workspace's own token — the same treatment a
            // fact sheet's type gets, and for the same reason: no published term claims it.
            diagram.diagramKind?.let { mb.add(viewIri, DCT_TYPE, vf.createLiteral(it)) }
            diagram.createdAt?.let { mb.add(viewIri, DCT_CREATED, dateTime(it)) }
            diagram.updatedAt?.let { mb.add(viewIri, DCT_MODIFIED, dateTime(it)) }
            diagram.url?.let { mb.add(viewIri, SCHEMA_URL, vf.createLiteral(it, XSD.ANYURI)) }

            viewpointIri(entry?.viewpoint, opts, diagram, unknownViewpoints)?.let {
                mb.add(viewIri, vocab.viewConformsToViewpoint, it)
            }

            emitFolderMember(mb, gModel, vocab, folders.views, viewIri)

            // The lifecycle state sits beside the other per-diagram editorial facts, in the provenance
            // graph — where every other converter puts adms:status. Only a declared state is emitted:
            // silence is not an author saying the diagram is finished.
            entry?.state?.let { state ->
                mb.namedGraph(gProv).subject(viewIri)
                    .add(vocab.admsStatusPredicate, vocab.admsStatus(state))
            }

            if (diagram.factSheetIds.isEmpty()) withoutMembers++

            for (factSheetId in diagram.factSheetIds) {
                val resolved = elementsByLowerId[factSheetId]
                val elementIri = resolved ?: run {
                    danglingMembers += factSheetId
                    mint.elementIri(factSheetId)
                }
                val nodeIri = mint.nodeIri(viewIri, factSheetId)
                mb.namedGraph(mint.viewsGraphIri())
                mb.add(nodeIri, RDF.TYPE, vocab.archNode)
                mb.add(nodeIri, vocab.archVisView, viewIri)
                mb.add(nodeIri, vocab.archElement, elementIri)
                nodeCount++

                // arch:inView beside the node, in the semantic graph — LeanIX views carry no authored
                // geometry, so the node layer is the first thing a geometry-free profile drops. See
                // DD-30.
                //
                // Only for a *resolved* fact sheet. A dangling member is an IRI this run minted for
                // something the inventory export does not contain, so nothing types it
                // arch:ModelConcept — and arch:inView declares that domain. The node above may point
                // at it because arch-vis:archElement makes no such claim; this may not. The warning
                // below is where a dangling member gets reported.
                if (resolved != null) {
                    mb.namedGraph(gSemantic)
                    mb.add(elementIri, vocab.inView, viewIri)
                    mb.namedGraph(mint.viewsGraphIri())
                }
            }
        }

        log.info(
            "{}: emitted {} view(s) with {} node(s)",
            diagrams.sourceFile, diagrams.diagrams.size, nodeCount,
        )

        if (withoutMembers > 0) {
            val message = "${diagrams.sourceFile}: $withoutMembers of ${diagrams.diagrams.size} " +
                "diagram(s) reference no fact sheet, so their views have no members. Either those " +
                "diagrams are empty, or the pull could not read their layout — 'leanix-pull " +
                "pull-diagrams --retain-state' says which."
            log.warn(message)
            report(message)
        }

        if (danglingMembers.isNotEmpty()) {
            val message = "${diagrams.sourceFile}: ${danglingMembers.size} fact sheet(s) shown on a " +
                "diagram are not in the inventory export, so their view nodes point at elements " +
                "nothing describes. Add their types to the fact sheet pull — the ids are stable, so " +
                "the nodes will join up without any IRI moving. First few: " +
                danglingMembers.take(3).joinToString(", ")
            log.warn(message)
            report(message)
        }

        val stale = opts.diagramIndex.idsNotIn(diagrams.diagrams.map { it.id }.toSet())
        if (stale.isNotEmpty()) {
            val message = "${diagrams.sourceFile}: the diagram index annotates ${stale.size} " +
                "diagram(s) the export does not contain, normally one somebody deleted in the " +
                "workspace. Nothing was emitted for them. First few: ${stale.take(3).joinToString(", ")}"
            log.warn(message)
            report(message)
        }
    }

    /**
     * The `arch:Viewpoint` a diagram conforms to, or null when nothing said.
     *
     * An absolute IRI is used as written — an author naming their own vocabulary has already made the
     * decision. A bare local name is resolved against [ConversionOptions.nsViewpoints] and, when that is
     * still the published catalogue, **checked against it**: an unrecognised name is refused rather than
     * minted, on the rule that governs every other term here — `lmmvp:` is a published namespace this
     * converter reads and does not own, so an undeclared term in it is one a reader cannot dereference.
     *
     * Nothing is inferred from the diagram's contents. It cannot be: `lmmvp:ApplicationPortfolio` and
     * `lmmvp:CapabilityMap` declare identical `arch:includesConcept` sets, so no examination of what is
     * on a canvas distinguishes them.
     */
    private fun viewpointIri(
        declared: String?,
        opts: ConversionOptions,
        diagram: LeanIxDiagrams.Diagram,
        unknownViewpoints: MutableSet<String>,
    ): IRI? {
        val text = declared?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.contains("://")) return vf.createIRI(text)

        if (opts.nsViewpoints == LeanIxVocabulary.NS_VIEWPOINTS &&
            text !in LeanIxVocabulary.VIEWPOINTS
        ) {
            reportOnce(unknownViewpoints, text) {
                "'$text' is not a viewpoint the published LeanIX catalogue declares, so diagram " +
                    "${diagram.describedAs} carries no arch:viewConformsToViewpoint. The published set " +
                    "is ${LeanIxVocabulary.VIEWPOINTS.joinToString(", ")}. For a viewpoint of your own, " +
                    "write its full IRI in the index, or point --ns-viewpoints at your namespace."
            }
            return null
        }
        return vf.createIRI(opts.nsViewpoints, text)
    }

    /**
     * Mints one `arch:Stakeholder` per subscriber, so a person subscribed to forty fact sheets is one
     * resource rather than forty.
     *
     * Identity is the email address, because it is the only stable handle an export carries — a subscription
     * node gives an address and no id this converter can rely on. Lower-cased, since the same person as
     * `Accountable@` and `accountable@` is one person, and two IRIs would defeat the point of minting them.
     *
     * The address ends up in the IRI, readable. Deliberate rather than careless: the graph already carries it
     * as `lmm:subscriberEmail`, so hashing the IRI would hide nothing while making the resource unrecognisable
     * — worth knowing that an IRI travels further than a literal, which is why the whole feature is opt-in.
     */
    private inner class Stakeholders(
        private val mint: IriMinting,
        private val labelLanguage: String,
    ) {
        private val byEmail = mutableMapOf<String, IRI>()

        /** How many distinct people were minted. */
        val size: Int get() = byEmail.size

        fun iriFor(email: String, mb: ModelBuilder, vocab: LinkedArchiVocab): IRI {
            val key = email.trim().lowercase()
            byEmail[key]?.let { return it }

            // `{ns}stakeholder/{slug}`: in the model's namespace, not under the model resource.
            val iri = mint.stakeholderIri(slug(key))
            byEmail[key] = iri
            mb.add(iri, RDF.TYPE, vocab.stakeholder)
            mb.add(iri, SKOS.PREF_LABEL, labelLiteral(email, labelLanguage))
            // A notation and not an identifier: the key is made here, from the address (ADR 0012).
            mb.add(iri, SKOS.NOTATION, vf.createLiteral(key))
            mb.add(iri, SCHEMA_EMAIL, vf.createLiteral(email))
            return iri
        }

        /** An email as an IRI path segment: recognisable, and free of anything needing escaping. */
        private fun slug(email: String): String =
            email.replace(Regex("[^a-z0-9._-]+"), "-").trim('-')
    }

    /**
     * The `ap:LifecycleStage` individual for a LeanIX phase token, or null when it is not one of the five.
     *
     * The stages belong to the Architecture Processes extension rather than to LeanIX, and the mapping is
     * read off the `skos:closeMatch` each stage carries to the LeanIX lifecycle documentation — which is
     * why `endOfLife` becomes `ap:Retired`.
     */
    private fun stageIri(token: String, unknownTokens: MutableSet<String>): IRI? {
        val local = LeanIxVocabulary.LIFECYCLE_STAGES[token]
            ?: LeanIxVocabulary.LIFECYCLE_STAGES.entries
                .firstOrNull { it.key.equals(token, ignoreCase = true) }?.value
        if (local == null) {
            reportOnce(unknownTokens, "lifecycle:$token") {
                "'$token' is not a LeanIX lifecycle phase. The published set is " +
                    "${LeanIxVocabulary.LIFECYCLE_STAGES.keys.joinToString(", ")}, mapped onto the five " +
                    "stages of ap:ApplicationLifecycle, so the value was left out rather than emitted as " +
                    "a literal the shapes would reject."
            }
            return null
        }
        return vf.createIRI(LeanIxVocabulary.NS_ARCH_PROCESSES, local)
    }

    /**
     * Workspace-defined fields — the one attribute group with no published term, by design.
     *
     * The ontology is explicit that they get none: they are defined per tenant, so there is no set to
     * declare. `--ns-vocab` puts them in a namespace the author owns; without it they are dropped, and the
     * count is returned so the run can say so once rather than per fact sheet.
     *
     * @return how many values were dropped for want of a namespace
     */
    private fun emitWorkspaceFields(
        mb: ModelBuilder,
        subject: IRI,
        sheet: LeanIxModel.FactSheet,
        opts: ConversionOptions,
    ): Int {
        val ns = opts.nsVocab
        if (ns == null) return sheet.fields.size
        for ((name, value) in sheet.fields) {
            mb.add(subject, vf.createIRI(ns, name), vf.createLiteral(value))
        }
        return 0
    }

    /**
     * The names an index annotation may refer to a fact sheet by.
     *
     * The id is the one an author is least likely to type and the one the IRI is minted from, so the
     * display name and the name are offered too. When a name matches two fact sheets — which happens,
     * since LeanIX does not require names to be unique — [AnnotationSubjects] refuses it and says so
     * rather than picking one.
     */
    private fun aliasesOf(sheet: LeanIxModel.FactSheet): List<String> =
        listOfNotNull(sheet.id, sheet.displayName, sheet.name).distinct()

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
        if (elementAssertions.isEmpty() && viewAssertions.isEmpty() && modelAssertions.isEmpty()) return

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
                        "'$ambiguous' matches ${matches.size} fact sheets " +
                            "(${matches.joinToString { it.localName }}), so the annotation was not " +
                            "attached. Use the fact sheet id, which is unique."
                    )
                }
            }, mb)
        }
        // Both levels are about the model: an inventory has no view.
        written += emitter.emitAbout(viewAssertions + modelAssertions, graph, modelIri, mb)

        log.info(
            "{}: mapped {} extension triple(s) from {} index assertion(s)",
            opts.inputFile.name, written,
            elementAssertions.size + viewAssertions.size + modelAssertions.size,
        )
    }

    /**
     * The IRI for [factSheetId].
     *
     * A relation can name a fact sheet the export does not contain, normally for a good reason: the pull
     * was scoped to a subset of types, so an application's link to an Organization points outside it. The
     * IRI that fact sheet *would* have is minted anyway, so the two sides join if a later pull widens the
     * scope — the id is stable, so the IRI is the same one.
     *
     * Until then the node carries no type, which the core shapes report and this warns about once per
     * missing fact sheet. That is the honest state of the graph: an edge whose far end nothing describes,
     * which is either a deliberate scope boundary or a fact sheet that was deleted.
     */
    private fun resolve(
        factSheetId: String,
        relation: LeanIxModel.Relation,
        elementIriById: Map<String, IRI>,
        mint: IriMinting,
        alreadyWarned: MutableSet<String>,
        opts: ConversionOptions,
    ): IRI {
        elementIriById[factSheetId]?.let { return it }

        if (alreadyWarned.add(factSheetId)) {
            // Only when the missing end is the one targetType describes. A canonicalised relation can be
            // reversed, so the source is as likely to be the absent fact sheet, and naming it with the
            // other end's type is worse than not naming it at all.
            val type = relation.targetType
                ?.takeIf { factSheetId == relation.targetId }
                ?.let { " (a $it)" }
                ?: ""
            val message = "${opts.inputFile.name}: '${relation.declaredTypes.first()}' names fact sheet " +
                "$factSheetId$type, which this export does not contain. The relationship points at " +
                "element/$factSheetId, a node nothing in model '${opts.modelId}' describes. Add the " +
                "type to the pull if it should be in scope."
            log.warn(message)
            report(message)
        }
        return mint.elementIri(factSheetId)
    }

    /**
     * Reports a hierarchy edge whose two ends are different fact sheet types.
     *
     * A LeanIX hierarchy never crosses types. `FactSheetHierarchyEndpointsShape` checks it for the published
     * types, by class — a `Team` under an `Organization` passes, being one — but a workspace's own renamed or
     * added type reaches no published class, and the rule is then about the workspace's type token, which
     * only this check has in front of it.
     *
     * A warning rather than a refusal. The edge is what the workspace exported, so dropping it would hide
     * data; what it usually means is a mapping table entry pointing at the wrong relationship, and naming
     * both types is what makes that findable. An end outside the pulled scope has no type to compare and is
     * skipped — it is already reported as a dangling endpoint.
     */
    /**
     * A `--type-mapping` value for [relation], looked up the way the mapping file documents.
     *
     * The declared field names first — `relApplicationToITComponent`, the spelling an author can see in
     * their export and in the LeanIX GraphQL schema — then the canonical name the converter resolved
     * from them, `Uses`. Both, because the mapping file promises both, and because
     * `relationships:` has always resolved that way: keying `qualifiedPredicates:` by the canonical
     * name used to match nothing while the same key under `relationships:` worked, which meant a
     * relation could be retyped by a mapping whose predicate entry was silently ignored.
     */
    private fun relationMapping(
        relation: LeanIxModel.Relation,
        lookup: (String) -> String?,
    ): String? = relation.declaredTypes.firstNotNullOfOrNull(lookup)
        ?: lookup(relation.canonicalType)

    private fun checkHierarchyTypes(
        relation: LeanIxModel.Relation,
        typeById: Map<String, String>,
        alreadyWarned: MutableSet<String>,
        opts: ConversionOptions,
    ) {
        val parentType = typeById[relation.sourceId] ?: return
        val childType = typeById[relation.targetId] ?: return
        if (parentType == childType) return

        val key = "$parentType->$childType"
        if (!alreadyWarned.add(key)) return

        val message = "${opts.inputFile.name}: a '${relation.declaredTypes.first()}' edge runs from a " +
            "$parentType to a $childType. A LeanIX hierarchy does not cross fact sheet types, so this is " +
            "either a relation that is not really a hierarchy — check the --type-mapping entry for it — or " +
            "an export that lost a type. Emitted as declared."
        log.warn(message)
        report(message)
    }

    /** Logs and reports [message] the first time [key] is seen. */
    private fun reportOnce(seen: MutableSet<String>, key: String, message: () -> String) {
        if (seen.add(key)) {
            val text = message()
            log.warn(text)
            report(text)
        }
    }

    /**
     * [text] as an `xsd:dateTime`, or a plain literal when it is not one.
     *
     * Typed so a query can order by it, and untyped when it cannot be: a value that is not a dateTime but
     * is labelled one is a SHACL violation and, worse, silently wrong in a comparison. LeanIX writes
     * ISO-8601 instants, so the fallback is for an export that has been hand-edited.
     */
    private fun dateTime(text: String) =
        if (ISO_DATE_TIME.matches(text)) vf.createLiteral(text, XSD.DATETIME)
        else vf.createLiteral(text)

    /** [text] as an `xsd:date`, or a plain literal when it is not one. See [dateTime]. */
    private fun date(text: String) =
        if (ISO_DATE.matches(text)) vf.createLiteral(text, XSD.DATE)
        else vf.createLiteral(text)
}

/** `2026-08-15` — an `xsd:date` without a time. */
private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/** `2026-08-15T09:12:00Z` and its offset and fractional-second forms. */
private val ISO_DATE_TIME = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})?$")
