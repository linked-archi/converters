package archi.linked.converter.archimate.rdf

import archi.linked.converter.core.ConversionProvenance
import archi.linked.converter.core.GitProvenance
import archi.linked.converter.core.IriMinting
import archi.linked.converter.core.PartIri
import archi.linked.converter.archimate.exchange.ExchangeFolder
import archi.linked.converter.archimate.exchange.ExchangeModel
import archi.linked.converter.archimate.exchange.ExchangePropertyValue
import archi.linked.converter.archimate.exchange.ExchangeRelationship
import archi.linked.converter.archimate.exchange.LangString
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.OWL
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.RDFS
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.SKOS
import org.eclipse.rdf4j.model.vocabulary.XSD
import org.eclipse.rdf4j.rio.Rio
import org.eclipse.rdf4j.rio.WriterConfig
import org.eclipse.rdf4j.rio.helpers.BasicWriterSettings
import org.eclipse.rdf4j.rio.helpers.JSONLDSettings
import org.slf4j.LoggerFactory
import java.io.OutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object LinkedArchiEmitter {

    private val log = LoggerFactory.getLogger(LinkedArchiEmitter::class.java)
    private val vf: ValueFactory = SimpleValueFactory.getInstance()

    init {
        // Ensure RDF writer factories are registered (shadow JAR service merging can be unreliable)
        val reg = org.eclipse.rdf4j.rio.RDFWriterRegistry.getInstance()
        reg.add(org.eclipse.rdf4j.rio.turtle.TurtleWriterFactory())
        reg.add(org.eclipse.rdf4j.rio.trig.TriGWriterFactory())
        reg.add(org.eclipse.rdf4j.rio.rdfxml.RDFXMLWriterFactory())
        reg.add(org.eclipse.rdf4j.rio.ntriples.NTriplesWriterFactory())
        reg.add(org.eclipse.rdf4j.rio.jsonld.JSONLDWriterFactory())
        reg.add(org.eclipse.rdf4j.rio.nquads.NQuadsWriterFactory())
    }
    
    // Cache frequently used IRIs to avoid repeated creation
    private val schemaOrgName = iri("https://schema.org/name")
    private val schemaOrgItemListElement = iri("https://schema.org/itemListElement")
    private val schemaOrgListItem = iri("https://schema.org/ListItem")
    private val schemaOrgPosition = iri("https://schema.org/position")
    private val schemaOrgItem = iri("https://schema.org/item")
    private val schemaOrgImage = iri("https://schema.org/image")
    private val schemaOrgAdditionalProperty = iri("https://schema.org/additionalProperty")
    private val schemaOrgPropertyValue = iri("https://schema.org/PropertyValue")
    private val schemaOrgPropertyId = iri("https://schema.org/propertyID")
    private val schemaOrgName2 = iri("https://schema.org/name")
    private val schemaOrgValue = iri("https://schema.org/value")
    private val schemaOrgMonetaryAmount = iri("https://schema.org/MonetaryAmount")
    private val schemaOrgCurrency = iri("https://schema.org/currency")

    /**
     * Everything a conversion produced: the graph, and the counts describing how it was built.
     *
     * Separated from writing so one conversion can be serialised several times — the `--output`
     * option is repeatable, and re-running the whole conversion per artifact would repeat the parse
     * and give each file its own `prov:generatedAtTime`.
     */
    data class Built(val model: Model, val stats: ConversionStats)

    /**
     * Builds the graph without writing it.
     *
     * [ConversionStats.serializationTimeMs] is zero here, since nothing has been serialised yet; the
     * caller fills it in once it knows how long its writes took.
     */
    fun build(exchange: ExchangeModel, config: ConverterConfig): Built {
        val built = buildInternal(exchange, config)
        return built
    }

    /**
     * Builds and writes in one step, for callers with a single destination.
     *
     * Kept as it was so existing callers and tests are unaffected.
     */
    fun write(exchange: ExchangeModel, config: ConverterConfig, out: OutputStream, format: org.eclipse.rdf4j.rio.RDFFormat): ConversionStats {
        val (model, stats) = buildInternal(exchange, config)

        val serializationStartTime = System.currentTimeMillis()
        val wc = WriterConfig()
            .set(BasicWriterSettings.PRETTY_PRINT, config.prettyPrint)
            .set(BasicWriterSettings.INLINE_BLANK_NODES, false)
            .set(BasicWriterSettings.XSD_STRING_TO_PLAIN_LITERAL, true)
            .set(JSONLDSettings.COMPACT_ARRAYS, true)
        val writer = Rio.createWriter(format, out)
        writer.writerConfig = wc
        Rio.write(model, writer)
        val serializationTimeMs = System.currentTimeMillis() - serializationStartTime

        return stats.copy(
            serializationTimeMs = serializationTimeMs,
            totalTimeMs = stats.totalTimeMs + serializationTimeMs,
        )
    }

    private fun buildInternal(exchange: ExchangeModel, config: ConverterConfig): Built {
        val totalStartTime = System.currentTimeMillis()
        
        val model = LinkedHashModel()

        // Namespaces/prefixes (for readability, especially in TriG/Turtle).
        // Type-mapping namespaces are registered first with auto-generated prefixes (m, m1, ...).
        // nsVocab is registered last so it wins over any auto-generated prefix pointing to the same IRI.
        model.setNamespace("arch", config.nsCore)
        model.setNamespace("am", config.nsArchimate)
        model.setNamespace("amvp", config.nsArchimateViewpoints)
        model.setNamespace("arch-vis", config.nsCoreVis)
        model.setNamespace("skos", SKOS.NAMESPACE)
        model.setNamespace("prov", PROV.NAMESPACE)
        // schema.org terms were already emitted here (names, folder membership) without a prefix,
        // and provenance adds more. One line makes all of them readable.
        model.setNamespace("schema", "https://schema.org/")
        model.setNamespace("owl", OWL.NAMESPACE)
        model.setNamespace("vann", archi.linked.converter.core.ModelIdentity.VANN)
        config.nsGlobalId?.let { model.setNamespace("global", it) }
        // Register namespaces from the type mapping file, skipping any that equal nsVocab
        // (nsVocab is registered below and must take precedence for prefix resolution).
        config.typeMapping.mappedNamespaces()
            .filter { (_, ns) -> ns != config.nsVocab }
            .forEach { (prefix, ns) -> model.setNamespace(prefix, ns) }
        // Register CURIE namespaces from the type mapping file
        config.typeMapping.namespaces.forEach { (prefix, ns) -> model.setNamespace(prefix, ns) }
        config.nsVocab?.let { model.setNamespace("vocab", it) }
        model.setNamespace("rdf", RDF.NAMESPACE)
        model.setNamespace("rdfs", RDFS.NAMESPACE)
        model.setNamespace("dcterms", DCTERMS.NAMESPACE)
        model.setNamespace("xsd", XSD.NAMESPACE)

        // The model namespace is `{base}{--path-model}/{modelId}/` (DD-41), `--path-model` defaulting to
        // `model` so that the element, relationship and view IRIs this converter has written keep their
        // form. IriMinting names the model, its namespace and its graphs; the kinds below are fixed. The
        // ids themselves are encoded as this converter always encoded them (`URLEncoder`), which la-gram's
        // Exchange import mirrors, so an import and a conversion of one file give the same local names.
        val mint = IriMinting(vf, config.base, config.pathModel, encodePathSegment(config.modelId))
        val ns = mint.namespace()
        val modelIri = mint.modelIri()
        fun elementIri(id: String): IRI = iri(ns + "element/" + encodePathSegment(id))
        fun relationshipIri(id: String): IRI = iri(ns + "relationship/" + encodePathSegment(id))
        fun viewIri(id: String): IRI = iri(ns + "view/" + encodePathSegment(id))
        fun folderIri(id: String): IRI = iri(ns + "folder/" + id)
        // A shape is named in its view, `{view}#node-{id}` or `{view}#link-{id}`, and its parts stay in
        // its fragment, joined with `-` (DD-41). Exchange ids are unique in a file; the registry fails the
        // conversion should two shapes ever get one IRI, or a shape a part's.
        val shapes = archi.linked.converter.core.ShapeRegistry()
        fun nodeIri(view: IRI, id: String): IRI = iri(view.stringValue() + "#node-" + encodePathSegment(id))
        fun linkIri(view: IRI, id: String): IRI = iri(view.stringValue() + "#link-" + encodePathSegment(id))

        val ctxSemantic = mint.semanticGraphIri()
        val ctxViews = mint.viewsGraphIri()
        val ctxProv = mint.provenanceGraphIri()
        // The curated model: the arch:Model resource, its folders and their ordering. None of it is
        // lifted from the exchange file's concepts, and separating it is what lets the semantic
        // graph be partitioned by input. See IriMinting.GraphSuffix.MODEL.
        val ctxModel = mint.modelGraphIri()

        // What the model *is*, not how the file came to be.
        //
        // These four went to `ctxProv` until the model graph existed, which made this converter the
        // only one of the six that did not state its own model resource outside provenance: a query
        // for `?m a arch:Model` returned nothing for ArchiMate and a result for every other notation.
        // The provenance graph keeps what is genuinely provenance: the source file, the run, and the
        // timestamps below.
        add(model, modelIri, RDF.TYPE, iri(config.nsCore, "Model"), ctxModel)
        // Its namespace on it, and the alias from the IRI it had before DD-41. See ModelIdentity.
        model.addAll(archi.linked.converter.core.ModelIdentity.statements(mint, ctxModel, ctxProv))
        // Which modelling language this model is expressed in. ArchiMate 3.2, matching the ontology
        // the element types resolve against (`config.nsArchimate`). See ADR 0006.
        //
        // Curated, so `ctxModel`: this is the converter stating which metamodel it typed the model in,
        // and the exchange file carries no such claim. The label and the notation follow it — the name
        // is the model's own, not a concept lifted out of the file — so a query for the model resource
        // reaches all four in one graph.
        add(
            model, modelIri, iri(config.nsCore, "modelConformsToMetamodel"),
            iri(archi.linked.converter.core.Conformance.Metamodels.ARCHIMATE_3_2), ctxModel,
        )
        // Its documentation and its properties are the model's own too, and are written beside its name: the
        // properties below, once what a run reports of them is in hand.
        addLabels(model, modelIri, exchange.names, ctxModel, config)
        addComments(model, modelIri, exchange.documentations, ctxModel, config)
        // `--model-id` names the model's IRI and is its notation. The identifier the file gives its model, where
        // it gives one, is its `dcterms:identifier`: what a file written from the graph identifies the model by.
        add(model, modelIri, SKOS.NOTATION, lit(config.modelId), ctxModel)
        exchange.modelId?.trim()?.takeIf { it.isNotEmpty() }?.let { add(model, modelIri, DCTERMS.IDENTIFIER, lit(it), ctxModel) }

        // `prov:generatedAtTime` has one source, never two. This converter has always emitted it
        // from the run timestamp; the full PROV description also carries it, derived from the run's
        // end time. Emitting both would put two values under one predicate on one subject — the
        // fault ADR 0008 removes elsewhere, so it is not introduced here.
        val runProvenance = config.runProvenance
        if (runProvenance == null) {
            add(model, modelIri, PROV.GENERATED_AT_TIME, litDateTime(config.runTimestamp.toString()), ctxProv)
        } else {
            // Until now this converter emitted no `dct:source`, `dct:created` or `dct:creator` at
            // all, so its provenance graph said far less than the others'. The PROV description is
            // where it catches up.
            // The model id is a poor stand-in for a file, but it is at least true of the thing
            // converted; the command supplies the real file whenever it supplies a run.
            val source = config.sourceFile
                ?.let { GitProvenance.locate(it, runProvenance.commit) }
                ?: ConversionProvenance.SourceRef(config.modelId)
            ConversionProvenance.emit(
                graph = ctxProv,
                // `config.base`, not the model IRI, so a provenance node is shared with every other
                // converter writing into the same graph. This emitter's paths are configurable while
                // the others' are not, and the base is the one part they all agree on.
                baseIri = config.base,
                modelIri = modelIri,
                source = source,
                run = runProvenance,
            ).forEach { st -> model.add(st.subject, st.predicate, st.`object`, ctxProv) }

            // Each graph this conversion wrote, as a `prov:Bundle`. The curated graph has no input
            // here: this converter takes no diagram index, so its model resource and folders come
            // from the exchange file's own structure and from `--model-id`, and it is described as
            // generated by the run and derived from nothing.
            ConversionProvenance.emitBundles(
                graph = ctxProv,
                baseIri = config.base,
                bundles = mapOf(
                    ctxSemantic to ConversionProvenance.Content.Lifted(listOf(source)),
                    ctxViews to ConversionProvenance.Content.Lifted(listOf(source)),
                    ctxModel to ConversionProvenance.Content.Curated,
                ),
                run = runProvenance,
            ).forEach { st -> model.add(st.subject, st.predicate, st.`object`, ctxProv) }
        }

        val archiUrlPred = config.nsVocab?.let { iri(it, "archiUrl") }
        val archiBase = config.archiBaseUrl?.trimEnd('/')
        val archiModelId = exchange.modelId ?: config.modelId

        // Indexing phase
        val indexingStartTime = System.currentTimeMillis()

        // Pre-index elements by Exchange identifier - use HashMap for better performance
        val elementIdToIri: Map<String, IRI> = HashMap<String, IRI>(exchange.elements.size).apply {
            for (e in exchange.elements) {
                put(e.id, elementIri(e.id))
            }
        }
        val relationshipIdToIri: Map<String, IRI> = exchange.relationships.associate { relationship ->
            relationship.id to relationshipIri(relationship.id)
        }
        // Unified id -> IRI covering elements, relationships, and views (for folder member resolution)
        val idToIri: Map<String, IRI> = HashMap<String, IRI>(
            exchange.elements.size + exchange.relationships.size + exchange.views.size
        ).apply {
            putAll(elementIdToIri)
            putAll(relationshipIdToIri)
            for (v in exchange.views) {
                put(v.id, viewIri(v.id))
            }
        }

        // Folder tree — emit arch:Folder nodes with schema:name, dcterms:isPartOf, schema:itemListElement
        // Two folders of one name side by side are one folder, which keeps the first identifier given.
        val identifiedFolders = mutableSetOf<IRI>()
        fun emitFolder(folder: ExchangeFolder, parentIri: IRI?) {
            val fIri = folderIri(folder.id)
            add(model, fIri, RDF.TYPE, iri(config.nsCore, "Folder"), ctxModel)
            // In the language its label is in, where the file says; plain text where it says none, as before. A folder
            // with no name has none: no label of its says anything.
            if (folder.name.isNotEmpty()) {
                model.add(fIri, schemaOrgName, folder.nameLang?.let { vf.createLiteral(folder.name, it) } ?: lit(folder.name), ctxModel)
            }
            // Each other label is a name of it too, in its language: the first names the IRI, none is dropped.
            for (other in folder.otherNames) {
                model.add(fIri, schemaOrgName, other.lang?.let { vf.createLiteral(other.value, it) } ?: lit(other.value), ctxModel)
            }
            add(model, fIri, SKOS.NOTATION, lit(folder.id), ctxModel)
            // Its notation is its path, which names its IRI; the identifier the file gives its `<item>` is its own.
            folder.identifier?.let { if (identifiedFolders.add(fIri)) add(model, fIri, DCTERMS.IDENTIFIER, lit(it), ctxModel) }
            parentIri?.let { add(model, fIri, DCTERMS.IS_PART_OF, it, ctxModel) }
                ?: add(model, fIri, DCTERMS.IS_PART_OF, modelIri, ctxModel)
            // Each entry is named after the member it lists (PartIri), so a member the organization
            // names twice is listed once, at its first position, rather than given two positions.
            var position = 1
            val listed = mutableSetOf<IRI>()
            fun list(memberIri: IRI) {
                if (!listed.add(memberIri)) return
                val liNode = PartIri.listItem(fIri, memberIri)
                model.add(fIri, schemaOrgItemListElement, liNode, ctxModel)
                model.add(liNode, RDF.TYPE, schemaOrgListItem, ctxModel)
                model.add(liNode, schemaOrgPosition, lit(position++), ctxModel)
                model.add(liNode, schemaOrgItem, memberIri, ctxModel)
            }
            for (childFolder in folder.children) list(folderIri(childFolder.id))
            for (ref in folder.memberRefs) {
                list(idToIri[ref] ?: elementIri(ref))
            }
            for (child in folder.children) emitFolder(child, fIri)
        }
        // Build a lookup: element/rel/view id -> folder IRI (for dcterms:isPartOf on members)
        val memberToFolderIri = mutableMapOf<String, IRI>()
        fun indexFolder(folder: ExchangeFolder) {
            val fIri = folderIri(folder.id)
            folder.memberRefs.forEach { memberToFolderIri[it] = fIri }
            folder.children.forEach { indexFolder(it) }
        }
        exchange.folderTree.forEach { indexFolder(it) }
        exchange.folderTree.forEach { emitFolder(it, null) }
        
        val indexingTimeMs = System.currentTimeMillis() - indexingStartTime

        // Elements processing
        val elementsStartTime = System.currentTimeMillis()
        val undefinedProperties = mutableSetOf<String>()
        // `@type` values that resolved to no class IRI. Kept apart from [undefinedProperties]
        // because the remedy differs: a key in there needs a namespace or a rename, while a `@type`
        // needs its *value* written as something resolvable.
        val unresolvedTypes = mutableSetOf<String>()
        // Keys declared under `object-properties:` whose value resolved to no IRI, as "key = value":
        // the value is the half that needs fixing, so the message has to carry it.
        val unresolvedObjectValues = mutableSetOf<String>()

        // Elements - use HashSet for better performance
        val emittedElements = HashSet<String>(exchange.elements.size)
        var propertiesEmitted = 0

        // The model's own properties, by the routes a concept's take.
        propertiesEmitted += exchange.properties.size
        emitProperties(model, modelIri, exchange.properties, ctxModel, config, undefinedProperties, unresolvedTypes, unresolvedObjectValues)
        for (e in exchange.elements) {
            val eIri = elementIdToIri.getValue(e.id)

            val typeIri = mapTypeIri(
                typeLocal = e.type,
                explicit = config.typeMapping.elements,
                defaultNamespace = config.nsArchimate,
                strict = config.strictTypeMapping,
                skipUnmapped = config.skipUnmapped,
                kind = "element"
            )
            if (typeIri == null && config.skipUnmapped) {
                log.debug("Skipping unmapped element: {} (type: {})", e.id, e.type)
                continue
            }

            emittedElements.add(e.id)
            if (config.emitCoreTriples) {
                add(model, eIri, RDF.TYPE, iri(config.nsCore, "Element"), ctxSemantic)
                add(model, eIri, RDF.TYPE, iri(config.nsCore, "ModelConcept"), ctxSemantic)
                add(model, eIri, iri(config.nsCore, "inModel"), modelIri, ctxSemantic)
            }
            typeIri?.let { add(model, eIri, RDF.TYPE, it, ctxSemantic) }

            // What the file identifies it by, as a statement of its own: not read out of its IRI.
            add(model, eIri, DCTERMS.IDENTIFIER, lit(e.id), ctxSemantic)
            addLabels(model, eIri, e.names, ctxSemantic, config)
            addComments(model, eIri, e.documentations, ctxSemantic, config)

            propertiesEmitted += e.properties.size
            emitProperties(model, eIri, e.properties, ctxSemantic, config, undefinedProperties, unresolvedTypes, unresolvedObjectValues)

            // link to model for convenience
            add(model, eIri, DCTERMS.IS_PART_OF, modelIri, ctxSemantic)
            archiBase?.let { base -> archiUrlPred?.let { add(model, eIri, it, lit("$base/$archiModelId/elements/${e.id}.html"), ctxSemantic) } }
            memberToFolderIri[e.id]?.let { add(model, eIri, DCTERMS.IS_PART_OF, it, ctxModel) }
        }
        
        val elementsTimeMs = System.currentTimeMillis() - elementsStartTime

        // Relationships processing
        val relationshipsStartTime = System.currentTimeMillis()

        // Relationships
        val relSource = if (config.emitCoreTriples) iri(config.nsCore, "source") else null
        val relTarget = if (config.emitCoreTriples) iri(config.nsCore, "target") else null
        var relationshipsEmitted = 0
        // Mirrors [emittedElements]. Needed by the view-connection loop, which asserts arch:inView on
        // the relationship resource and may only do so for one this run actually typed.
        val emittedRelationships = HashSet<String>(exchange.relationships.size)
        /** Relationship types retyped without a `qualifiedPredicates:` entry, warned about once each. */
        val retypedWithoutQualifiedPredicate = HashSet<String>()

        val relationshipsToEmit = eligibleRelationships(exchange.relationships, elementIdToIri.keys,
            relationshipIdToIri.keys, emittedElements, config)

        for ((relationship, typeIri) in relationshipsToEmit) {
            val rIri = relationshipIdToIri.getValue(relationship.id)
            val srcIri = elementIdToIri[relationship.source] ?: relationshipIdToIri[relationship.source]
                ?: elementIri(relationship.source)
            val tgtIri = elementIdToIri[relationship.target] ?: relationshipIdToIri[relationship.target]
                ?: elementIri(relationship.target)

            if (config.emitCoreTriples) {
                add(model, rIri, RDF.TYPE, iri(config.nsCore, "QualifiedRelationship"), ctxSemantic)
                add(model, rIri, RDF.TYPE, iri(config.nsCore, "ModelConcept"), ctxSemantic)
                add(model, rIri, iri(config.nsCore, "inModel"), modelIri, ctxSemantic)
            }
            typeIri?.let { add(model, rIri, RDF.TYPE, it, ctxSemantic) }

            relationshipsEmitted++
            emittedRelationships.add(relationship.id)
            add(model, rIri, DCTERMS.IDENTIFIER, lit(relationship.id), ctxSemantic)
            relSource?.let { add(model, rIri, it, srcIri, ctxSemantic) }
            relTarget?.let { add(model, rIri, it, tgtIri, ctxSemantic) }

            addLabels(model, rIri, relationship.names, ctxSemantic, config)
            addComments(model, rIri, relationship.documentations, ctxSemantic, config)

            // Relationship-specific attributes from Exchange XML. An access's `accessType` is its class
            // (`publishedClassName`), not a literal: the published vocabulary deprecates am:accessType.
            relationship.modifier?.let { add(model, rIri, iri(config.nsArchimate, "influenceStrength"), lit(it), ctxSemantic) }

            propertiesEmitted += relationship.properties.size
            emitProperties(model, rIri, relationship.properties, ctxSemantic, config, undefinedProperties, unresolvedTypes, unresolvedObjectValues)

            add(model, rIri, DCTERMS.IS_PART_OF, modelIri, ctxSemantic)
            archiBase?.let { base -> archiUrlPred?.let { add(model, rIri, it, lit("$base/$archiModelId/elements/${relationship.id}.html"), ctxSemantic) } }
            memberToFolderIri[relationship.id]?.let { add(model, rIri, DCTERMS.IS_PART_OF, it, ctxModel) }

            // Optional: the direct (subject, predicate, object) shortcut beside the qualified
            // resource. The predicate comes from `predicates:` where the operator declared one,
            // and otherwise from the published `arch:unqualifiedForm` for the relationship class.
            //
            // The fallback matters because the mapping used to be the only source: an ordinary run
            // passes TypeMapping.EMPTY, so the flag resolved nothing, wrote neither the shortcut nor
            // the bridge, and exited successfully. An operator who passed it to make traversal
            // queries work got an empty result at query time with nothing pointing at the cause.
            //
            // Resolved per relationship, not once per run, so a declared predicate overrides the
            // type it names and leaves every other type on its published form. Mapping `Serving`
            // used to silence the other ten.
            if (config.emitDirectRelationshipTriples) {
                val declared = mappingFor(config.typeMapping.predicates, relationship.type, "relationship")
                val pred = when {
                    !declared.isNullOrBlank() -> iri(declared)
                    else -> publishedUnqualifiedForm(relationship.type)?.let { iri(config.nsArchimate, it) }
                }
                if (pred != null) {
                    add(model, srcIri, pred, tgtIri, ctxSemantic)
                    // RDF 1.2 bridge: link the qualified relationship node to the direct triple
                    // via rdf:reifies <<( source predicate target )>>
                    val tripleTerm = vf.createTripleTerm(srcIri, pred, tgtIri)
                    add(model, rIri, iri(RDF.NAMESPACE, "reifies"), tripleTerm, ctxSemantic)
                }
            }
            // The qualified (source, qualifiedPredicate, relationshipNode) triple. Explicit
            // `qualifiedPredicates:` where the mapping declares one; else the type's own, which the
            // published ArchiMate ontology declares for all eleven (`qualifiedRealization`, …), as the
            // direct triple's predicate is resolved above; `arch:hasQualifiedRelationship` only for
            // a type with neither — core names that as the fallback for exactly this case. See
            // `docs/config/type-mapping.md` and the published core ontology's QualifiedRelationship
            // for the W3C qualified relation pattern this follows.
            //
            // The published predicate only while the resource keeps the published class: its
            // `rdfs:range` names that class, and range is an entailment — a reasoner would infer
            // `am:Serving` straight back onto a relationship `relationships:` retyped, undoing the
            // retyping. A retyped relationship with no `qualifiedPredicates:` entry takes the
            // fallback, and the run says which key to add (as the LeanIX converter does).
            //
            // Unconditional since the qualified-relations alignment. It used to sit behind
            // `--emit-qualified-rel-triples`, which left this the only converter whose relationship
            // resources were unreachable from their own endpoints by default: `arch:source` points out
            // of the resource and, without this, nothing pointed in — so "the relationships on this
            // element" meant scanning every `arch:source` in the graph instead of one hop. The flag is
            // still accepted so existing command lines keep working; it no longer changes the output.
            //
            // Gated on `emitCoreTriples` for the domain reason `arch:inModel` is: the fallback declares
            // `rdfs:domain arch:ModelConcept`, and asserting it on a subject this run has declined to
            // type would be a domain violation.
            if (config.emitCoreTriples) {
                val qualPredIri = mappingFor(config.typeMapping.qualifiedPredicates, relationship.type, "relationship")
                val typeName = relationship.type?.takeIf { it.isNotBlank() }?.let { ontologyTypeName(it, "relationship") }
                // The class this converter gives the type itself — an access's kind included — is not a retyping.
                val retyped = typeIri != null && typeIri != publishedClassName(relationship)?.let { iri(config.nsArchimate, it) }
                val published = typeName?.let { PUBLISHED_QUALIFIED_FORM[it] }
                if (retyped && qualPredIri.isNullOrBlank() && published != null && retypedWithoutQualifiedPredicate.add(typeName)) {
                    log.warn(
                        "Relationship type '{}' is retyped by 'relationships:' to <{}>, but 'qualifiedPredicates:' " +
                            "names no predicate for it — so it carries arch:hasQualifiedRelationship. The published " +
                            "<{}> is not used: its rdfs:range is the class the retyping replaced, and a reasoner would " +
                            "infer that class back. Add the qualified form of <{}> under 'qualifiedPredicates:' keyed '{}'.",
                        typeName, typeIri, config.nsArchimate + published, typeIri, typeName,
                    )
                }
                val qualPred = when {
                    !qualPredIri.isNullOrBlank() -> iri(qualPredIri)
                    !retyped && published != null -> iri(config.nsArchimate, published)
                    else -> iri(config.nsCore, "hasQualifiedRelationship")
                }
                add(model, srcIri, qualPred, rIri, ctxSemantic)
            }
        }
        
        val relationshipsTimeMs = System.currentTimeMillis() - relationshipsStartTime

        // Views processing
        val viewsStartTime = System.currentTimeMillis()

        // Views (best-effort; varies by tool/export)
        var viewsEmitted = 0
        var viewNodesEmitted = 0
        var viewConnectionsEmitted = 0
        /** Viewpoint names that did not resolve, and how many views used each. Reported once, below. */
        val unknownViewpoints = mutableMapOf<String, Int>()
        // The viewpoints of the model's own, by the name the format lists each under, with how many views name it.
        val ownViewpoints = linkedMapOf<String, Int>()
        fun ownViewpointIri(listed: String): IRI =
            iri(ns + "viewpoint/" + listed.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' } + "Viewpoint")
        if (config.includeViews && exchange.views.isNotEmpty()) {
            // What a node's viewRef may name. Every view parsed is emitted, so a viewRef naming none of
            // these names no view in the file: a dangling reference, not a view this run left out.
            val viewIds: Set<String> = exchange.views.mapTo(HashSet()) { it.id }
            for (v in exchange.views) {
                viewsEmitted++
                val vIri = viewIri(v.id)

                // The view *resource* belongs to the semantic graph; only its geometry belongs to
                // the views graph. A diagram is a model concept — it has a type, a name, a
                // viewpoint it conforms to, and a place in the folder tree — and none of that is
                // presentational. What is presentational is where the boxes sit, and that is what
                // `ctxViews` below carries.
                //
                // This converter used to put the whole view here into `ctxViews`, alone among the
                // six: PlantUML, Structurizr and LeanIX have always put the view resource in the
                // semantic graph. The split had two visible costs. A query for the model's diagrams
                // scoped to the semantic graph found none, and a consumer dropping the views graph
                // to shed geometry — the one thing the graph split is actually good for — lost the
                // diagrams themselves along with it. It also cut one fact in half: the view's
                // `dct:isPartOf` pointed at a folder from `ctxViews` while the folder's reciprocal
                // `schema:itemListElement` was emitted into `ctxSemantic` by `emitFolder` above, so
                // neither graph held the whole containment.
                if (config.emitCoreTriples) {
                    add(model, vIri, RDF.TYPE, iri(config.nsCore, "View"), ctxSemantic)
                    add(model, vIri, RDF.TYPE, iri(config.nsCore, "ModelConcept"), ctxSemantic)
                    add(model, vIri, iri(config.nsCore, "inModel"), modelIri, ctxSemantic)
                }

                mapTypeIri(
                    typeLocal = v.type,
                    explicit = config.typeMapping.views,
                    defaultNamespace = config.nsCore,
                    strict = false,
                    skipUnmapped = false,
                    kind = "view"
                )?.let { add(model, vIri, RDF.TYPE, it, ctxSemantic) }

                add(model, vIri, DCTERMS.IDENTIFIER, lit(v.id), ctxSemantic)

                // The `viewpoint` attribute, which every Archi export carries and this converter
                // ignored entirely. `arch:Diagram` alongside `arch:View` for the same reason the other
                // converters emit both — the viewpoint shapes check a view's type against the
                // viewpoint's `arch:viewType`, and that is `arch:Diagram`. See ADR 0006.
                if (config.emitCoreTriples) {
                    // Unconditional: an Archi view is a diagram whether or not it declares a
                    // viewpoint. Only the conformance claim depends on the attribute being there.
                    add(model, vIri, RDF.TYPE, iri(config.nsCore, "Diagram"), ctxSemantic)
                    val viewpoint = archimateViewpointIri(v.viewpoint, config.nsArchimateViewpoints)
                    val listed = if (viewpoint == null) listedViewpointName(v.viewpoint) else null
                    when {
                        viewpoint != null ->
                            add(model, vIri, iri(config.nsCore, "viewConformsToViewpoint"), iri(viewpoint), ctxSemantic)
                        // A name the exchange format lists and ArchiMate 3.2 has no viewpoint of: the view
                        // conforms to a viewpoint of the model's own, which has that name and says nothing
                        // else. Stated once, beside the views that name it. See LISTED_VIEWPOINTS.
                        listed != null -> {
                            val own = ownViewpointIri(listed)
                            if (ownViewpoints.merge(listed, 1, Int::plus) == 1) {
                                add(model, own, RDF.TYPE, iri(config.nsCore, "Viewpoint"), ctxSemantic)
                                add(model, own, SKOS.PREF_LABEL, vf.createLiteral(listed, "en"), ctxSemantic)
                            }
                            add(model, vIri, iri(config.nsCore, "viewConformsToViewpoint"), own, ctxSemantic)
                        }
                        else -> v.viewpoint?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            unknownViewpoints.merge(it, 1, Int::plus)
                        }
                    }
                }

                addLabels(model, vIri, v.names, ctxSemantic, config)
                addComments(model, vIri, v.documentations, ctxSemantic, config)
                add(model, vIri, DCTERMS.IS_PART_OF, modelIri, ctxSemantic)
                archiBase?.let { base ->
                    // Where to look at the diagram, not how it is drawn: a link and a rendered
                    // image are facts about the diagram as a published document, so they sit with
                    // the rest of it rather than with the bounds.
                    archiUrlPred?.let { add(model, vIri, it, lit("$base/index.html?view=${v.id}"), ctxSemantic) }
                    add(model, vIri, schemaOrgImage, lit("$base/$archiModelId/images/${v.id}.png"), ctxSemantic)
                }
                memberToFolderIri[v.id]?.let { add(model, vIri, DCTERMS.IS_PART_OF, it, ctxModel) }
                propertiesEmitted += v.properties.size
                emitProperties(model, vIri, v.properties, ctxSemantic, config, undefinedProperties, unresolvedTypes, unresolvedObjectValues)

                // When skipUnmapped is set, skip view nodes whose elementRef points to an element
                // that was not emitted — mirrors the dangling-reference guard on relationships.
                val emittedViewNodes = mutableSetOf<String>()
                for (n in v.nodes) {
                    if (config.skipUnmapped && n.elementRef != null && !emittedElements.contains(n.elementRef)) {
                        log.debug("Skipping view node ${n.id}: element ref ${n.elementRef} was not emitted")
                        continue
                    }
                    if (config.skipNoElementRef && n.elementRef == null) {
                        log.debug("Skipping view node ${n.id}: no elementRef")
                        continue
                    }
                    emittedViewNodes.add(n.id)
                }
                // The nodes that hold a node: for each node emitted, the nearest node emitted around it.
                val parentOf = v.nodes.associate { it.id to it.parentId }
                fun containerOf(n: archi.linked.converter.archimate.exchange.ExchangeViewNode): String? {
                    var container = n.parentId
                    while (container != null && container !in emittedViewNodes) container = parentOf[container]
                    return container
                }
                val holders = v.nodes.filter { it.id in emittedViewNodes }.mapNotNullTo(HashSet()) { containerOf(it) }
                for (n in v.nodes) {
                    if (n.id !in emittedViewNodes) continue
                    viewNodesEmitted++
                    val nIri = nodeIri(vIri, n.id)
                    shapes.claim(nIri, "node ${n.id}")
                    // ArchNode when backed by an element. A node drawing no element is drawing only
                    // in core-vis: a visual group (the exchange format's Container) a ContainerNode,
                    // a note (its Label) a LabelNode no element's arch-vis:label points at — their
                    // <label> their skos:prefLabel, written whether or not visual triples are, being
                    // what they say rather than how they look. Any other a plain Node, as before. What a
                    // node is where the file says no xsi:type, as a 2.1 file does not, is the parser's
                    // to say (ExchangeParser.nodeKind).
                    //
                    // A Label with a viewRef (a reference to another view) is the appearance of the
                    // view it opens, as an ArchNode is an element's: a ViewReferenceNode, not a
                    // LabelNode (core-vis 0.9). A viewRef naming no view of this file is a dangling
                    // reference, warned of as a relationship's missing end is, and the Label stays a
                    // note. A viewRef on any other node, a drill-down, is not read.
                    //
                    // A Label that holds nodes is a group, a ContainerNode: the format lets a Container
                    // or an element's node hold nodes and no Label, and core-vis nests nothing in a
                    // LabelNode. A file that has one is read as the group it draws; its viewRef, if it
                    // has one, is then a drill-down like any other.
                    val isLabel = n.type.equals("Label", ignoreCase = true)
                    val holdsNodes = isLabel && n.elementRef == null && n.id in holders
                    val referencedView = n.viewRef?.takeIf { isLabel && n.elementRef == null && !holdsNodes }?.let { ref ->
                        if (ref in viewIds) ref else {
                            log.warn("View node {} in view {}: viewRef names no view in the file: {}", n.id, v.id, ref)
                            null
                        }
                    }
                    val nodeType = when {
                        n.elementRef != null -> "ArchNode"
                        n.type.equals("Container", ignoreCase = true) || holdsNodes -> "ContainerNode"
                        referencedView != null -> "ViewReferenceNode"
                        isLabel -> "LabelNode"
                        else -> "Node"
                    }
                    add(model, nIri, RDF.TYPE, iri(config.nsCoreVis, nodeType), ctxViews)
                    add(model, nIri, DCTERMS.IDENTIFIER, lit(n.id), ctxViews)
                    add(model, nIri, iri(config.nsCoreVis, "view"), vIri, ctxViews)
                    if (n.elementRef == null) n.label?.takeIf { it.value.isNotBlank() }?.let { addLabel(model, nIri, it, ctxViews, config) }

                    n.elementRef?.let { ref ->
                        val refIri = elementIdToIri[ref] ?: elementIri(ref)
                        add(model, nIri, iri(config.nsCoreVis, "archElement"), refIri, ctxViews)

                        // The same membership as a semantic statement, in ctxSemantic rather than
                        // ctxViews. ArchiMate is the notation with the richest geometry, and therefore
                        // the one where dropping it costs most: the views graph is around 80% of the
                        // output, so --views-profile no-views is a normal thing to publish, and it
                        // would otherwise take every "which diagram shows this" answer with it. It is
                        // also what the ArchiMate viewpoint conformance shapes read. See DD-30.
                        //
                        // Gated on emitCoreTriples because arch:inView declares rdfs:domain
                        // arch:ModelConcept, and this run only types elements that way under the same
                        // flag — asserting it otherwise would be a domain violation. Gated on
                        // emittedElements for the same reason, independently of skipUnmapped: the
                        // fallback IRI above may name an element nothing in this run described, and
                        // arch-vis:archElement can point at that where arch:inView may not.
                        //
                        // Drawing-only nodes — groups and notes, which reach here with a null
                        // elementRef and are typed ContainerNode or LabelNode rather than ArchNode —
                        // get nothing here, there being no concept to make the subject. A reference to
                        // another view gives the view it opens, below.
                        if (config.emitCoreTriples && emittedElements.contains(ref)) {
                            add(model, refIri, iri(config.nsCore, "inView"), vIri, ctxSemantic)
                        }
                    }
                    // A ViewReferenceNode's view: the one it stands for and opens, as an ArchNode's
                    // arch-vis:archElement is its element. Not geometry, so written whatever
                    // --skip-visual-triples says.
                    referencedView?.let { ref ->
                        val target = viewIri(ref)
                        add(model, nIri, iri(config.nsCoreVis, "referencesView"), target, ctxViews)
                        // The same presence as a semantic statement, as for an element's node above:
                        // arch:inView covers nested views (DD-30), and in ctxSemantic it survives
                        // --views-profile no-views, which keeps an index view's entries that way. A view
                        // referencing itself says nothing about what it presents.
                        if (config.emitCoreTriples && ref != v.id) {
                            add(model, target, iri(config.nsCore, "inView"), vIri, ctxSemantic)
                        }
                    }
                    n.x?.let { if (!config.skipVisualTriples) add(model, nIri, iri(config.nsCoreVis, "bounds-x"), litDouble(it), ctxViews) }
                    n.y?.let { if (!config.skipVisualTriples) add(model, nIri, iri(config.nsCoreVis, "bounds-y"), litDouble(it), ctxViews) }
                    n.w?.let { if (!config.skipVisualTriples) add(model, nIri, iri(config.nsCoreVis, "bounds-w"), litDouble(it), ctxViews) }
                    n.h?.let { if (!config.skipVisualTriples) add(model, nIri, iri(config.nsCoreVis, "bounds-h"), litDouble(it), ctxViews) }
                    if (!config.skipVisualTriples) n.style?.let { emitStyle(model, nIri, it, ctxViews, config) }
                }

                // Nesting: a node drawn inside another names it with arch-vis:inNode (core-vis 0.5),
                // its bounds staying in the view's coordinates, as the exchange format has them. The
                // container is the nearest one emitted — a group skipped above passes its children to
                // its own container. Without this, a reader draws them side by side, in no order, and
                // a container may cover what is in it.
                if (!config.skipVisualTriples) {
                    for (n in v.nodes) {
                        if (n.id !in emittedViewNodes) continue
                        val container = containerOf(n) ?: continue
                        val nIri = nodeIri(vIri, n.id)
                        val cIri = nodeIri(vIri, container)
                        add(model, nIri, iri(config.nsCoreVis, "inNode"), cIri, ctxViews)
                    }
                }

                // A connection may end on another connection: the relationship it draws has a
                // relationship as its source or target, and the exchange format points the end at that
                // relationship's connection. The end is then that connection's Link (core-vis 0.6), not
                // a node.
                val connectionIds = v.connections.map { it.id }.toSet()
                fun endIri(ref: String) = if (ref in connectionIds) linkIri(vIri, ref) else nodeIri(vIri, ref)
                // A connection's end on a node stands on the node's bounds; an end on a connection, or on a
                // node the file gives no size, has no box.
                val nodesById = v.nodes.associateBy { it.id }
                fun boxOf(ref: String?): LineEnds.Box? {
                    val n = ref?.takeIf { it !in connectionIds }?.let { nodesById[it] } ?: return null
                    val (x, y, w, h) = listOf(n.x, n.y, n.w, n.h)
                    return if (x != null && y != null && w != null && h != null && w > 0 && h > 0) LineEnds.Box(x, y, w, h) else null
                }
                // Which connections are emitted: with skipUnmapped, those whose ends are emitted —
                // an emitted node, or a connection emitted in turn — preventing dangling
                // arch-vis:source / arch-vis:target references.
                val emittedConnections = mutableSetOf<String>()
                if (config.skipUnmapped) {
                    fun emitted(ref: String?) = ref == null || ref in emittedViewNodes || ref in emittedConnections
                    do {
                        val grew = v.connections.filter {
                            it.id !in emittedConnections && emitted(it.sourceNodeRef) && emitted(it.targetNodeRef)
                        }
                        grew.forEach { emittedConnections.add(it.id) }
                    } while (grew.isNotEmpty())
                } else {
                    emittedConnections.addAll(connectionIds)
                }

                for (c in v.connections) {
                    if (c.id !in emittedConnections) {
                        log.debug("Skipping view connection ${c.id}: source or target was not emitted")
                        continue
                    }
                    viewConnectionsEmitted++
                    val cIri = linkIri(vIri, c.id)
                    shapes.claim(cIri, "connection ${c.id}")
                    add(model, cIri, RDF.TYPE, iri(config.nsCoreVis, "Link"), ctxViews)
                    add(model, cIri, DCTERMS.IDENTIFIER, lit(c.id), ctxViews)
                    add(model, cIri, iri(config.nsCoreVis, "view"), vIri, ctxViews)

                    c.relationshipRef?.let { rr ->
                        val rrIri = relationshipIri(rr)
                        add(model, cIri, iri(config.nsCoreVis, "archRelationship"), rrIri, ctxViews)

                        // Directly on the relationship, which is already a resource with arch:source
                        // and arch:target — the domain is arch:ModelConcept, which a
                        // QualifiedRelationship is, so no reification. Gated exactly as the node case
                        // above: only a relationship this run typed may carry it.
                        //
                        // A connection with no relationshipRef is a plain line — a note connector or a
                        // diagram-only association: a Link with no arch-vis:archRelationship, which
                        // stands for no relationship in core-vis — and gets nothing.
                        if (config.emitCoreTriples && emittedRelationships.contains(rr)) {
                            add(model, rrIri, iri(config.nsCore, "inView"), vIri, ctxSemantic)
                        }
                    }
                    c.sourceNodeRef?.let { add(model, cIri, iri(config.nsCoreVis, "source"), endIri(it), ctxViews) }
                    c.targetNodeRef?.let { add(model, cIri, iri(config.nsCoreVis, "target"), endIri(it), ctxViews) }
                    // What a line that draws no relationship says: its <label>, its skos:prefLabel, as a
                    // note's is — what it says rather than how it looks, so written whether or not visual
                    // triples are. A relationship's line is drawn with its relationship's name.
                    if (c.relationshipRef == null) c.label?.let { addLabel(model, cIri, it, ctxViews, config) }
                    if (!config.skipVisualTriples) c.style?.let { emitStyle(model, cIri, it, ctxViews, config) }
                    // The route, an RDF list of arch-vis:Point instances — the cells and the points both
                    // named after the connection and their position (PartIri): the bendpoints, with the
                    // connection's ends unless --no-emit-line-ends — where the file gives them
                    // (<sourceAttachment>, <targetAttachment>), there; else placed where its neighbouring
                    // points put them (LineEnds). An end on a connection has none unless the file gives it: a
                    // reader docks it on that line.
                    val bends = c.bendpoints.map { (px, py) -> LineEnds.Point(px, py) }
                    val given = LineEnds.Ends(
                        c.sourceAttachment?.let { (px, py) -> LineEnds.Point(px, py) },
                        c.targetAttachment?.let { (px, py) -> LineEnds.Point(px, py) },
                    )
                    val route = if (config.emitLineEnds) LineEnds.route(boxOf(c.sourceNodeRef), boxOf(c.targetNodeRef), bends, given) else bends
                    if (!config.skipVisualTriples && route.isNotEmpty()) {
                        val pointIris = route.mapIndexed { i, p ->
                            val pIri = PartIri.routePoint(cIri, i)
                            add(model, pIri, RDF.TYPE, iri(config.nsCoreVis, "Point"), ctxViews)
                            add(model, pIri, iri(config.nsCoreVis, "point-x"), litDouble(p.x), ctxViews)
                            add(model, pIri, iri(config.nsCoreVis, "point-y"), litDouble(p.y), ctxViews)
                            pIri
                        }
                        // Build RDF list head and link via arch-vis:points
                        var listNode: org.eclipse.rdf4j.model.Value = RDF.NIL
                        for ((i, pIri) in pointIris.withIndex().reversed()) {
                            val cell = PartIri.routeCell(cIri, i)
                            model.add(cell, RDF.FIRST, pIri, ctxViews)
                            model.add(cell, RDF.REST, listNode, ctxViews)
                            listNode = cell
                        }
                        add(model, cIri, iri(config.nsCoreVis, "points"), listNode, ctxViews)
                    }
                }
            }
        }
        
        val viewsTimeMs = System.currentTimeMillis() - viewsStartTime

        // One line for the viewpoints of the model's own, and one for every viewpoint name that did not
        // resolve, rather than one per view.
        reportOwnViewpoints(ownViewpoints)
        reportUnknownViewpoints(unknownViewpoints)

        // Last act before serialising: check the contract this converter is answerable for, while
        // the model it just built is still in hand. Cheap here — the whole graph is already
        // materialised for `Rio.write` below, so nothing is buffered for the sake of the check.
        archi.linked.converter.core.ConversionVerifier.reportOwnContract(
            model, config.modelId, config.nsCore, config.nsCoreVis,
        ) { msg ->
            log.warn(msg)
            System.err.println("[WARN] $msg")
        }

        // Serialization is the caller's, so it is not timed here.
        val serializationTimeMs = 0L
        val totalTimeMs = System.currentTimeMillis() - totalStartTime

        val stats = ConversionStats(
            elementsInput = exchange.elements.size,
            elementsEmitted = emittedElements.size,
            relationshipsInput = exchange.relationships.size,
            relationshipsEmitted = relationshipsEmitted,
            propertiesEmitted = propertiesEmitted,
            viewsEmitted = viewsEmitted,
            viewNodesEmitted = viewNodesEmitted,
            viewConnectionsEmitted = viewConnectionsEmitted,
            totalTriples = model.size,
            indexingTimeMs = indexingTimeMs,
            elementsTimeMs = elementsTimeMs,
            relationshipsTimeMs = relationshipsTimeMs,
            viewsTimeMs = viewsTimeMs,
            serializationTimeMs = serializationTimeMs,
            totalTimeMs = totalTimeMs,
            undefinedProperties = undefinedProperties.toSet(),
            unresolvedTypes = unresolvedTypes.toSet(),
            unresolvedObjectValues = unresolvedObjectValues.toSet()
        )
        return Built(model, stats)
    }

    private fun emitStyle(model: Model, subject: IRI, style: archi.linked.converter.archimate.exchange.ExchangeStyle, ctx: IRI, config: ConverterConfig) {
        // The placement's own, named after it: `{node}-style`, `{connection}-style` (PartIri).
        val b = PartIri.style(subject)
        add(model, subject, iri(config.nsCoreVis, "style"), b, ctx)
        model.add(b, RDF.TYPE, iri(config.nsCoreVis, "Style"), ctx)
        style.fillColor?.let { model.add(b, iri(config.nsCoreVis, "fillColor"), lit(it), ctx) }
        style.lineColor?.let { model.add(b, iri(config.nsCoreVis, "lineColor"), lit(it), ctx) }
        style.fontName?.let { model.add(b, iri(config.nsCoreVis, "fontName"), lit(it), ctx) }
        // xsd:integer, as core-vis-shapes checks — not the xsd:int a Kotlin Int would make.
        style.fontSize?.let { model.add(b, iri(config.nsCoreVis, "fontSize"), vf.createLiteral(it.toString(), XSD.INTEGER), ctx) }
        style.fontStyle?.let { model.add(b, iri(config.nsCoreVis, "fontStyle"), lit(it), ctx) }
        style.fontColor?.let { model.add(b, iri(config.nsCoreVis, "fontColor"), lit(it), ctx) }
        style.lineWidth?.let { model.add(b, iri(config.nsCoreVis, "lineWidth"), vf.createLiteral(it.toString(), XSD.INTEGER), ctx) }
    }

    private fun emitProperties(
        model: Model,
        subject: IRI,
        props: List<ExchangePropertyValue>,
        ctx: IRI,
        config: ConverterConfig,
        undefinedProperties: MutableSet<String>,
        unresolvedTypes: MutableSet<String>,
        unresolvedObjectValues: MutableSet<String>,
    ) {
        if (props.isEmpty()) return

        for (p in props) {
            val key = p.key
            // "@id" property: links this element to its canonical IRI in the global cross-model graph
            // via owl:sameAs when --ns-global-id is configured.
            if (key == "@id" && config.nsGlobalId != null && !p.value.isNullOrBlank()) {
                val globalIri = if (p.value.startsWith("http://") || p.value.startsWith("https://")) {
                    p.value
                } else {
                    config.nsGlobalId + p.value
                }
                add(model, subject, OWL.SAMEAS, iri(globalIri), ctx)
            // "@type" property: adds extra rdf:type triples for additional classification
            } else if (key == "@type" && !p.value.isNullOrBlank()) {
                val typeIri = valueAsIri(p.value, config)
                if (typeIri != null) {
                    add(model, subject, RDF.TYPE, typeIri, ctx)
                } else {
                    // A value that resolves to no class IRI: a bare local name with no --ns-vocab, or
                    // a prefixed one whose prefix nothing declares. The pair form keeps the value, as
                    // it does for every other key.
                    //
                    // This branch used to be absent, so `@type` was the one key that could be lost
                    // entirely — no rdf:type, no pair, and no message. An author writing
                    // `@type: ManagedService` and converting without --ns-vocab contributed nothing
                    // and was told nothing, which is indistinguishable from not having written it.
                    unresolvedTypes.add(p.value)
                    pair(model, subject, p, ctx)
                }
            // A key declared under `object-properties:` in --type-mapping: its value names another
            // resource, so it is emitted as a link rather than as a literal. This is the only route by
            // which an ArchiMate property can populate a published owl:ObjectProperty — see
            // TypeMapping.objectProperties for why it is declared rather than read off an ontology.
            } else if (key != null && config.typeMapping.isObjectProperty(key) && !p.value.isNullOrBlank()) {
                val predicate = promotedPredicate(key, config)
                val target = valueAsIri(p.value, config)
                when {
                    // The key could not become a predicate at all: same situation, and same remedy, as
                    // any other unpromotable key.
                    predicate == null -> {
                        undefinedProperties.add(key)
                        pair(model, subject, p, ctx)
                    }
                    // A declared object property whose value resolves to nothing. Emitting the value as
                    // a literal would satisfy the shape of the triple and contradict the property's
                    // range; minting an IRI from an unresolvable string would publish a link to
                    // nowhere. So the value keeps its key and travels as a pair, and the run says so.
                    target == null -> {
                        unresolvedObjectValues.add("$key = ${p.value}")
                        pair(model, subject, p, ctx)
                    }
                    else -> add(model, subject, predicate, target, ctx)
                }
            // CURIE-prefixed keys (e.g. "schema:name") with namespace mapping.
            // When a namespace mapping exists for the prefix, emit as a direct predicate.
            } else if (key != null && key.contains(":") && !key.startsWith(":")) {
                val parts = key.split(":", limit = 2)
                if (parts.size == 2) {
                    val prefix = parts[0]
                    val localName = parts[1]
                    val namespace = config.typeMapping.namespaces[prefix]
                    if (namespace != null) {
                        p.value?.let { add(model, subject, iri(namespace, localName), lit(it), ctx) }
                    } else {
                        // No mapping found, treat as regular property and track as undefined
                        undefinedProperties.add(key)
                        pair(model, subject, p, ctx)
                    }
                }
            // Colon-prefixed keys (e.g. ":leanixUrl") signal custom vocabulary terms.
            // When nsVocab is configured, emit as a direct predicate <nsVocab><localName>
            // instead of the generic blank-node ext:PropertyValue structure.
            } else if (key != null && key.startsWith(":") && config.nsVocab != null) {
                val localName = key.removePrefix(":")
                p.value?.let { add(model, subject, iri(config.nsVocab, localName), lit(it), ctx) }
            } else {
                // Track undefined properties that fall back to schema:additionalProperty
                key?.let { undefinedProperties.add(it) }
                pair(model, subject, p, ctx)
            }
        }
    }

    /**
     * A property *value* as an IRI, or null when nothing can resolve it.
     *
     * Three forms, none of them a guess:
     *
     * | Value | Resolves to |
     * |---|---|
     * | `https://…` | itself |
     * | `prefix:local` | `namespaces[prefix]` from `--type-mapping`, falling back to `--ns-vocab` |
     * | `local` | `--ns-vocab` |
     *
     * This is the resolution `@type` has always performed, extracted so the `object-properties:` route
     * uses the same one. Two copies would drift, and the whole point of both routes is that a value
     * resolves the same way whichever predicate it is going to hang from.
     *
     * A declared prefix beats the `--ns-vocab` fallback, for the reason the extension-data rules give:
     * the author's own declaration is better evidence than a default.
     */
    private fun valueAsIri(value: String, config: ConverterConfig): IRI? = when {
        value.startsWith("http://") || value.startsWith("https://") -> iri(value)
        value.contains(":") -> {
            val (prefix, localName) = value.split(":", limit = 2)
            (config.typeMapping.namespaces[prefix] ?: config.nsVocab)?.let { iri(it, localName) }
        }
        else -> config.nsVocab?.let { iri(it, value) }
    }

    /**
     * The predicate a property *key* promotes to, or null when no namespace can reach it.
     *
     * The same two rules the promoting branches of [emitProperties] apply — a prefixed key resolves
     * through `namespaces:`, a `:`-prefixed key through `--ns-vocab` — read here so the
     * `object-properties:` route promotes a key exactly as the literal routes do. A plain key is null:
     * ArchiMate reserves direct predicates for keys written `:likeThis`, because an Archi property key
     * is free text an author types into a dialogue.
     */
    private fun promotedPredicate(key: String, config: ConverterConfig): IRI? = when {
        key.contains(":") && !key.startsWith(":") -> {
            val (prefix, localName) = key.split(":", limit = 2)
            config.typeMapping.namespaces[prefix]?.let { iri(it, localName) }
        }
        key.startsWith(":") -> config.nsVocab?.let { iri(it, key.removePrefix(":")) }
        else -> null
    }

    /**
     * The generic form: a `schema:PropertyValue` carrying the key and the value, named after its
     * subject and what it says — `{subject}/property/{digest}` (PartIri).
     *
     * The floor under every other route, so no property is ever dropped for want of a namespace. Not
     * queryable as a predicate, which is the cost, and why the run reports which keys ended up here.
     *
     * Extracted because it was written out three times and the third copy was missing: `@type` had no
     * fallback at all, so a value that resolved to no class IRI was discarded. One function means a
     * new route cannot forget the floor.
     */
    private fun pair(model: Model, subject: IRI, p: ExchangePropertyValue, ctx: IRI) {
        // Named by the property's last value, with its language where it has one: the pair a file that
        // gives the property one value has always had.
        val b = PartIri.propertyValue(subject, p.propertyDefinitionRef, p.key, p.value, language = p.lang)
        model.add(subject, schemaOrgAdditionalProperty, b, ctx)
        model.add(b, RDF.TYPE, schemaOrgPropertyValue, ctx)
        p.propertyDefinitionRef?.let { model.add(b, schemaOrgPropertyId, lit(it), ctx) }
        p.key?.let { model.add(b, schemaOrgName2, lit(it), ctx) }
        // Each value the file gives the property is a `schema:value` of the one pair: a text in its
        // language, and an amount in a currency as a part of the pair that holds both.
        for (said in p.said) {
            val currency = said.currency
            if (currency == null) {
                model.add(b, schemaOrgValue, said.lang?.let { vf.createLiteral(said.value, it) } ?: lit(said.value), ctx)
            } else {
                val amount = PartIri.propertyAmount(b, said.value, currency)
                model.add(b, schemaOrgValue, amount, ctx)
                model.add(amount, RDF.TYPE, schemaOrgMonetaryAmount, ctx)
                model.add(amount, schemaOrgValue, lit(said.value), ctx)
                model.add(amount, schemaOrgCurrency, lit(currency), ctx)
            }
        }
    }

    /**
     * Translates an Exchange XML `xsi:type` into the name the Linked.Archi ArchiMate
     * ontology uses.
     *
     * Exchange spells relationships with a `Relationship` suffix (`ServingRelationship`)
     * while the ontology — and therefore every type-mapping file — names the type `Serving`.
     * Where the two spell a type differently ([EXCHANGE_TYPE_ALIASES]) the ontology's name is used.
     * All mapping lookups go through this so a single naming convention applies everywhere.
     */
    private fun ontologyTypeName(typeLocal: String, kind: String): String {
        val name = if (kind == "relationship") typeLocal.removeSuffix("Relationship") else typeLocal
        return EXCHANGE_TYPE_ALIASES[name] ?: name
    }

    /**
     * The unqualified predicate the published ArchiMate ontology declares for a relationship
     * class, or `null` where it declares none.
     *
     * `arch:unqualifiedForm` in `archimate3.2-onto.ttl` states this for all eleven relationship
     * classes — `am:Serving arch:unqualifiedForm am:serves` and so on. Held here as a table rather
     * than read from the ontology at conversion time, which is what LeanIX and Backstage do for
     * their own vocabularies: a converter that had to load a published document to emit a
     * relationship would fail closed on a dataset with no network.
     *
     * Nothing checks this against the ontology automatically: the repository has no local copy of
     * the published vocabulary and no test may reach the network, so a comparison would only run
     * where someone happens to have a `linked-archi-meta` checkout. Re-check it by hand when the
     * vocabulary changes — `grep 'arch:unqualifiedForm' archimate3.2-onto.ttl`, and read the
     * declarations whose subject is a class rather than a qualified predicate.
     */
    private fun publishedUnqualifiedForm(typeLocal: String?): String? {
        if (typeLocal.isNullOrBlank()) return null
        return PUBLISHED_UNQUALIFIED_FORM[ontologyTypeName(typeLocal, "relationship")]
    }

    /**
     * Resolves a type-mapping table entry for [typeLocal], preferring the ontology name and
     * accepting the raw Exchange name as a fallback so mappings written against the XML
     * type keep working.
     */
    private fun mappingFor(table: Map<String, String>, typeLocal: String?, kind: String): String? {
        if (typeLocal.isNullOrBlank()) return null
        table[ontologyTypeName(typeLocal, kind)]?.takeIf { it.isNotBlank() }?.let { return it }
        return table[typeLocal]?.takeIf { it.isNotBlank() }
    }

    /**
     * The published class of an Exchange relationship: its type's ontology name and, for an access,
     * the kind its `accessType` attribute states — `am:ReadAccess`, `am:WriteAccess` (the format's
     * default, when the attribute is absent), `am:ReadWriteAccess`, or `am:Access` for
     * `accessType="Access"`, an access of no stated kind. The kinds are subclasses of `am:Access`, so a
     * query for access still finds them all; one for reads finds the reads. A value the format does not
     * define is reported by the caller and leaves `am:Access`.
     */
    private fun publishedClassName(relationship: ExchangeRelationship): String? {
        val typeName = relationship.type?.takeIf { it.isNotBlank() }?.let { ontologyTypeName(it, "relationship") } ?: return null
        if (typeName != "Access") return typeName
        return ACCESS_KINDS[accessKey(relationship.accessType)] ?: "Access"
    }

    /** `accessType` as [ACCESS_KINDS] keys it: lower-case, the format's default (`Write`) when absent. */
    private fun accessKey(accessType: String?): String = accessType?.trim()?.lowercase()?.ifEmpty { null } ?: "write"

    private fun eligibleRelationships(
        relationships: List<ExchangeRelationship>,
        elementIds: Set<String>,
        relationshipIds: Set<String>,
        emittedElements: Set<String>,
        config: ConverterConfig,
    ): List<Pair<ExchangeRelationship, IRI?>> {
        /** `accessType` values the format does not define, and how many relationships used each. */
        val unknownAccessTypes = linkedMapOf<String, Int>()
        val candidates = relationships.mapNotNull { relationship ->
            if (config.validateRefs) {
                val missingSource = relationship.source !in elementIds && relationship.source !in relationshipIds
                val missingTarget = relationship.target !in elementIds && relationship.target !in relationshipIds
                if (missingSource) log.warn("Skipping relationship {}: source not found: {}", relationship.id, relationship.source)
                if (missingTarget) log.warn("Skipping relationship {}: target not found: {}", relationship.id, relationship.target)
                if (missingSource || missingTarget) return@mapNotNull null
            }
            if (config.skipUnmapped) {
                val sourceSkipped = if (relationship.source in elementIds) relationship.source !in emittedElements
                    else relationship.source !in relationshipIds
                val targetSkipped = if (relationship.target in elementIds) relationship.target !in emittedElements
                    else relationship.target !in relationshipIds
                if (sourceSkipped || targetSkipped) {
                    log.debug("Skipping relationship {}: source or target was not emitted", relationship.id)
                    return@mapNotNull null
                }
            }
            val mapped = mapTypeIri(relationship.type, config.typeMapping.relationships, config.nsArchimate,
                config.strictTypeMapping, config.skipUnmapped, "relationship")
            if (mapped == null && config.skipUnmapped) {
                log.debug("Skipping unmapped relationship: {} (type: {})", relationship.id, relationship.type)
                return@mapNotNull null
            }
            // An access takes the class of its kind, unless `relationships:` names a class for it.
            val declared = mappingFor(config.typeMapping.relationships, relationship.type, "relationship")
            val type = if (mapped != null && declared.isNullOrBlank()) {
                val own = publishedClassName(relationship)
                if (own == "Access" && accessKey(relationship.accessType) !in ACCESS_KINDS) unknownAccessTypes.merge(relationship.accessType!!, 1, Int::plus)
                own?.let { iri(config.nsArchimate, it) } ?: mapped
            } else mapped
            relationship to type
        }
        if (unknownAccessTypes.isNotEmpty()) {
            log.warn(
                "Typed am:Access, an access of no stated kind: {} relationship(s) whose accessType is not one the " +
                    "exchange format defines (Access, Read, Write, ReadWrite): {}",
                unknownAccessTypes.values.sum(),
                unknownAccessTypes.entries.joinToString(", ") { (value, count) -> "'$value' ($count)" },
            )
        }
        val eligibleIds = candidates.mapTo(HashSet()) { it.first.id }
        val dependents = mutableMapOf<String, MutableSet<String>>()
        for ((relationship, _) in candidates) {
            for (endpoint in listOf(relationship.source, relationship.target)) {
                if (endpoint !in elementIds && endpoint in relationshipIds) {
                    dependents.getOrPut(endpoint) { mutableSetOf() }.add(relationship.id)
                }
            }
        }
        val removed = ArrayDeque(relationshipIds.filter { it !in eligibleIds })
        while (removed.isNotEmpty()) {
            for (dependent in dependents[removed.removeFirst()].orEmpty()) {
                if (eligibleIds.remove(dependent)) {
                    log.warn("Skipping relationship {}: referenced relationship was not emitted", dependent)
                    removed.addLast(dependent)
                }
            }
        }
        return candidates.filter { it.first.id in eligibleIds }
    }

    private fun mapTypeIri(
        typeLocal: String?,
        explicit: Map<String, String>,
        defaultNamespace: String,
        strict: Boolean,
        skipUnmapped: Boolean,
        kind: String
    ): IRI? {
        if (typeLocal.isNullOrBlank()) {
            if (strict) error("Missing xsi:type for $kind")
            return null
        }

        val mapped = mappingFor(explicit, typeLocal, kind)
        if (!mapped.isNullOrBlank()) return iri(mapped)

        if (skipUnmapped) return null
        if (strict) error("No mapping for $kind type '$typeLocal' and strict mapping is enabled.")
        return iri(defaultNamespace + ontologyTypeName(typeLocal, kind))
    }

    private fun addLabel(model: Model, subj: IRI, ls: LangString, ctx: IRI, config: ConverterConfig) {
        model.add(subj, SKOS.PREF_LABEL, lit(ls.value, ls.lang, config.labelLanguage), ctx)
    }

    /** A concept's names, its `skos:prefLabel`: one a language ([addTexts]). */
    private fun addLabels(model: Model, subj: IRI, names: List<LangString>, ctx: IRI, config: ConverterConfig) =
        addTexts(model, subj, SKOS.PREF_LABEL, names, ctx, config)

    /** A concept's documentation, its `skos:definition`: one a language ([addTexts]). */
    private fun addComments(model: Model, subj: IRI, documentations: List<LangString>, ctx: IRI, config: ConverterConfig) =
        addTexts(model, subj, SKOS.DEFINITION, documentations, ctx, config)

    /**
     * Each text in its language, one a language: the first, in the file's order. A text with no `xml:lang` is in
     * `--label-language`, so one after it that says that language outright is the second in it and is left out
     * — `skos:prefLabel` takes one value a language. A text that says nothing is none: an empty `<name>` is how a
     * file writes an element that has no name, and an empty label names nothing.
     */
    private fun addTexts(model: Model, subj: IRI, predicate: IRI, texts: List<LangString>, ctx: IRI, config: ConverterConfig) {
        val languages = HashSet<String>()
        for (text in texts) {
            if (text.value.isBlank()) continue
            val literal = lit(text.value, text.lang, config.labelLanguage)
            if (languages.add(literal.language.orElse("").lowercase())) model.add(subj, predicate, literal, ctx)
        }
    }

    private fun add(model: Model, s: IRI, p: IRI, o: org.eclipse.rdf4j.model.Value, ctx: IRI) {
        model.add(s, p, o, ctx)
    }

    private fun iri(iri: String): IRI = vf.createIRI(iri)

    private fun iri(namespace: String, local: String): IRI = vf.createIRI(namespace, local)

    private fun lit(v: String): Literal = vf.createLiteral(v)

    private fun lit(v: Int): Literal = vf.createLiteral(v)

    private fun litDouble(v: Int): Literal = vf.createLiteral(v.toDouble())
    private fun litDouble(v: Double): Literal = vf.createLiteral(v)

    /**
     * Language-tagged literal for `skos:prefLabel`/`skos:definition`. [lang] is the source
     * Exchange XML's `xml:lang` on the `<name>`/`<documentation>` element, and wins when present.
     * When it is absent, [fallback] (`--label-language`, default `en`) is used instead of falling
     * back to a plain `xsd:string` — SHACL's naming shapes require `rdf:langString`, so an
     * untagged literal fails validation rather than merely omitting a nice-to-have.
     */
    private fun lit(v: String, lang: String?, fallback: String): Literal =
        vf.createLiteral(v, if (lang.isNullOrBlank()) fallback else lang)

    private fun litDateTime(isoOffset: String): Literal =
        vf.createLiteral(isoOffset, XSD.DATETIME)

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw, StandardCharsets.UTF_8)
            .replace("+", "%20")

    /**
     * The `amvp:` individual for a `viewpoint` attribute value, or null when there is nothing to claim.
     *
     * A **table**, not a derived slug, so only a viewpoint the published catalogue defines is ever
     * claimed: the twenty-five ArchiMate 3.2 viewpoints of `archimate3/viewpoints`, each named after the
     * specification's name with `Viewpoint` — `"Information Structure"` is
     * `amvp:InformationStructureViewpoint`, `"Implementation and Deployment"`
     * `amvp:ImplementationAndDeploymentViewpoint`. A slug would mint an IRI for any value, an ArchiMate
     * 2.x name included, that nothing defines.
     *
     * The keys are normalised — lower-cased, non-alphanumerics dropped — because the attribute's
     * spelling varies between tools and specification versions: Archi writes
     * `viewpoint="Application Cooperation"`, older exports write `application_cooperation`, and the
     * ArchiMate 3.2 specification writes "Application Cooperation Viewpoint". A trailing "viewpoint"
     * word is dropped for the same reason. Only the shape of the name is normalised, never the name
     * itself.
     *
     * A value this table does not know returns null. One the exchange format lists all the same is a
     * viewpoint of the model's own ([listedViewpointName]); any other is reported by the caller rather
     * than guessed at. That is the honest outcome — such a name is more likely a value from a newer
     * ArchiMate version than a typo, and asserting the wrong viewpoint is worse than asserting none.
     */
    private fun archimateViewpointIri(viewpoint: String?, ns: String): String? =
        viewpointKey(viewpoint)?.let { ARCHIMATE_VIEWPOINTS[it] }?.let { ns + it }

    /** A `viewpoint` attribute value as the tables key it; null for one that says nothing. */
    private fun viewpointKey(viewpoint: String?): String? =
        viewpoint?.lowercase()?.filter { it.isLetterOrDigit() }?.removeSuffix("viewpoint")?.takeIf { it.isNotEmpty() }

    /**
     * The name the exchange format lists a `viewpoint` attribute value under, where ArchiMate 3.2 has no
     * viewpoint of that name ([LISTED_VIEWPOINTS]); null for any other value. Read as
     * [archimateViewpointIri] reads one: by its letters and digits, in any case, a trailing "viewpoint"
     * word dropped.
     */
    private fun listedViewpointName(viewpoint: String?): String? =
        viewpointKey(viewpoint)?.let { LISTED_VIEWPOINTS[it] }

    /** One line for the viewpoints of the model's own a run wrote, with how many views name each. */
    private fun reportOwnViewpoints(own: Map<String, Int>) {
        if (own.isEmpty()) return
        log.info(
            "{} view(s) name a viewpoint the exchange format lists and ArchiMate 3.2 does not have. Each " +
                "conforms to a viewpoint of the model's own, viewpoint/<Name>Viewpoint in the model's " +
                "namespace, which has that name and says nothing else: {}",
            own.values.sum(),
            own.entries.sortedByDescending { it.value }
                .joinToString(", ") { (name, count) -> "'$name' ($count view${if (count == 1) "" else "s"})" },
        )
    }

    /**
     * One warning for every viewpoint name that did not resolve, with how many views used each.
     *
     * Aggregated rather than reported per view, because the values repeat: a real model exported from
     * an ArchiMate 2.x-era tool gave five distinct names ArchiMate 3.2 does not have across 65 views, 50
     * of them `Introductory`. Sixty-five identical lines say no more than five counted ones and bury
     * everything else in the log.
     *
     * What reaches here is a name neither ArchiMate 3.2 nor the exchange format's lists have. Guessing a
     * viewpoint for it would put one in the graph that nothing defines, so the value is dropped and the
     * author told.
     */
    private fun reportUnknownViewpoints(unknown: Map<String, Int>) {
        if (unknown.isEmpty()) return
        val summary = unknown.entries
            .sortedByDescending { it.value }
            .joinToString(", ") { (name, count) -> "'$name' ($count view${if (count == 1) "" else "s"})" }
        log.warn(
            "No arch:viewConformsToViewpoint emitted for {} view(s): the viewpoint name is neither one of " +
                "ArchiMate 3.2's {} nor one the exchange format lists. Unrecognised: {}. The value is " +
                "dropped rather than guessed at. ArchiMate 3.2's names: {}. Kept as a viewpoint of the " +
                "model's own: {}",
            unknown.values.sum(),
            ARCHIMATE_VIEWPOINTS.size,
            summary,
            ARCHIMATE_VIEWPOINTS.values.sorted().joinToString(", "),
            LISTED_VIEWPOINTS.values.joinToString(", "),
        )
    }

    /**
     * The published unqualified form of each ArchiMate relationship class.
     *
     * Read out of `arch:unqualifiedForm` in `archimate3.2-onto.ttl`, which declares it on all
     * eleven relationship classes and on each qualified predicate. Only the class entries are
     * needed here: the class is what an Exchange relationship carries, once `ontologyTypeName` has
     * dropped the `Relationship` suffix.
     *
     * This is a fact about the published vocabulary, not a default this converter chose, so it is
     * not a place to invent an entry: an entry the ontology does not declare would emit a predicate
     * no consumer can resolve. `ArchiMateDirectRelTriplesTest` asserts every relationship in its
     * fixture resolves through this table, which catches a deletion but not an addition upstream.
     */
    private val PUBLISHED_UNQUALIFIED_FORM: Map<String, String> = mapOf(
            "Composition" to "composedOf",
            "Aggregation" to "aggregates",
            "Assignment" to "assignedTo",
            "Realization" to "realizes",
            "Serving" to "serves",
            "Access" to "accesses",
            "Influence" to "influences",
            "Triggering" to "triggers",
            "Flow" to "flowsTo",
            "Specialization" to "specializes",
            "Association" to "associatedWith",
    )

    /**
     * The published qualified predicate of each ArchiMate relationship class: the property that
     * leads from a relationship's source to its resource.
     *
     * Read out of `archimate3.2-onto.ttl`, where each `:qualified…` property declares the class as
     * its `rdfs:range` and the same `arch:unqualifiedForm` as the class — see
     * [PUBLISHED_UNQUALIFIED_FORM], whose rule this follows: a fact about the published vocabulary,
     * not a place to invent an entry. `ArchiMateQualifiedPredicateTest` asserts every relationship
     * in its fixture resolves through this table.
     */
    private val PUBLISHED_QUALIFIED_FORM: Map<String, String> = mapOf(
            "Composition" to "qualifiedComposition",
            "Aggregation" to "qualifiedAggregation",
            "Assignment" to "qualifiedAssignment",
            "Realization" to "qualifiedRealization",
            "Serving" to "qualifiedServing",
            "Access" to "qualifiedAccess",
            "Influence" to "qualifiedInfluence",
            "Triggering" to "qualifiedTriggering",
            "Flow" to "qualifiedFlow",
            "Specialization" to "qualifiedSpecialization",
            "Association" to "qualifiedAssociation",
    )

    /**
     * ArchiMate 3.2's twenty-three viewpoints, keyed by normalised name.
     *
     * Local names taken verbatim from the published `archimate3.2-viewpoints.ttl`. The `VP` suffixes
     * are upstream's and are not a pattern to extend — check the published document before adding
     * an entry.
     */
    /**
     * Exchange type names the published ArchiMate 3.2 ontology spells differently, and the class each is.
     *
     * The 3.x format's junctions are `AndJunction` and `OrJunction`; the ontology's classes are
     * `Junction_And` and `Junction_Or`. A 2.1 file (`archimate_v2p1.xsd`, which the parser also reads)
     * names the types ArchiMate 3.0 renamed by their old names: its `Junction` is an and junction, its
     * relationships are spelled the British way, and its technology layer is the infrastructure layer.
     * Each is a class of the published ontology; a name it does not declare would be emitted as a class
     * no consumer can resolve.
     */
    private val EXCHANGE_TYPE_ALIASES: Map<String, String> = mapOf(
            "AndJunction" to "Junction_And",
            "OrJunction" to "Junction_Or",
            "Junction" to "Junction_And",
            "UsedBy" to "Serving",
            "Realisation" to "Realization",
            "Specialisation" to "Specialization",
            "InfrastructureService" to "TechnologyService",
            "InfrastructureFunction" to "TechnologyFunction",
            "InfrastructureInterface" to "TechnologyInterface",
            "Network" to "CommunicationNetwork",
            "CommunicationPath" to "Path",
    )

    /** The kinds of access, keyed by the exchange format's `accessType` values in lower case. */
    private val ACCESS_KINDS: Map<String, String> = mapOf(
            "read" to "ReadAccess",
            "write" to "WriteAccess",
            "readwrite" to "ReadWriteAccess",
            "access" to "Access",
    )

    /**
     * The viewpoint names the exchange format lists that ArchiMate 3.2 has no viewpoint of, keyed as
     * [ARCHIMATE_VIEWPOINTS] is, each as the format lists it.
     *
     * The 3.x format's list (its `ViewpointsEnum`) keeps three of ArchiMate 3.0's that 3.2 no longer
     * has. ArchiMate 2.1's (the `viewpointsEnum` of `archimate_v2p1.xsd`) has eight more, which 3.0
     * removed or renamed; a 2.1 file names them, as the Open Group's ArchiSurance and ArchiMetal case
     * studies do.
     *
     * A view that names one conforms to a viewpoint of the model's own, in the model's namespace —
     * `{model}/viewpoint/IntroductoryViewpoint`, an `arch:Viewpoint` with the name as its
     * `skos:prefLabel` — rather than to none. Nothing is translated across specification versions:
     * `Infrastructure` is not read as 3.2's Technology viewpoint, which would be this converter's
     * judgement presented as the author's statement. The viewpoint is the one the file names, and
     * nothing is claimed of it but its name: no concepts it allows, no purpose, and so nothing a
     * conformance shape can find a view to break.
     *
     * Before, such a name was dropped with a warning, and a 2.1 model's views — most of which name one
     * of these — said nothing of their kind.
     */
    private val LISTED_VIEWPOINTS: Map<String, String> = listOf(
            // The 3.x format's, of ArchiMate 3.0.
            "Application Platform", "Goal Contribution", "Principles",
            // ArchiMate 2.1's.
            "Introductory", "Actor Co-operation", "Business Function", "Business Process", "Application Behavior",
            "Infrastructure", "Infrastructure Usage", "Landscape Map",
    ).associateBy { it.lowercase().filter { c -> c.isLetterOrDigit() } }

    private val ARCHIMATE_VIEWPOINTS: Map<String, String> = mapOf(
            "organization" to "OrganizationViewpoint",
            "applicationstructure" to "ApplicationStructureViewpoint",
            "informationstructure" to "InformationStructureViewpoint",
            "technology" to "TechnologyViewpoint",
            "layered" to "LayeredViewpoint",
            "physical" to "PhysicalViewpoint",
            "product" to "ProductViewpoint",
            "applicationusage" to "ApplicationUsageViewpoint",
            "technologyusage" to "TechnologyUsageViewpoint",
            "businessprocesscooperation" to "BusinessProcessCooperationViewpoint",
            "applicationcooperation" to "ApplicationCooperationViewpoint",
            "servicerealization" to "ServiceRealizationViewpoint",
            "implementationanddeployment" to "ImplementationAndDeploymentViewpoint",
            "stakeholder" to "StakeholderViewpoint",
            "goalrealization" to "GoalRealizationViewpoint",
            "requirementsrealization" to "RequirementsRealizationViewpoint",
            "motivation" to "MotivationViewpoint",
            "strategy" to "StrategyViewpoint",
            "capabilitymap" to "CapabilityMapViewpoint",
            "valuestream" to "ValueStreamViewpoint",
            "outcomerealization" to "OutcomeRealizationViewpoint",
            "resourcemap" to "ResourceMapViewpoint",
            "project" to "ProjectViewpoint",
            "migration" to "MigrationViewpoint",
            "implementationandmigration" to "ImplementationAndMigrationViewpoint",
    )
}
