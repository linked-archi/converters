package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Literal
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.OWL
import org.eclipse.rdf4j.model.vocabulary.RDF
import archi.linked.converter.core.IriSegment
import archi.linked.converter.core.PartIri
import archi.linked.converter.core.UriUtil
import java.net.URI
import java.nio.file.Path
import java.util.UUID
import javax.xml.XMLConstants
import javax.xml.namespace.NamespaceContext
import javax.xml.namespace.QName
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.events.Attribute
import javax.xml.stream.events.Characters
import javax.xml.stream.events.StartElement
/**
 * Converts a BPMN 2.0 XML file into a flat RDF [Model] using CMOF-derived types.
 *
 * Each XML element is mapped to an RDF resource with `rdf:type` from the v0.2 ontology.
 * Attributes become datatype or object properties depending on the CMOF metamodel.
 *
 * ## Element-to-triple mapping strategies
 *
 * ### 1. Normal elements → RDF resources
 * Every XML element with a known BPMN namespace is converted to an RDF resource.
 * If the element carries an `id` attribute the IRI is `{base}#{id}`; otherwise the
 * IRI is derived from the parent: `{parentIri}/{localName}` (with a `_N` counter
 * suffix when the same parent+localName appears more than once).  An element with no parent
 * either is `{base}#_gen_{digest}`, a digest of the file's name and the element's place in it,
 * so the same file gives it the same IRI in every run (DD-41).
 * The element's `rdf:type` is derived from the CMOF class name and the containment
 * property on the parent is looked up via the metamodel, in the package that declares it.
 * Two serialisation forms name the class indirectly: an `xsi:type` names the XSD type
 * (`tFormalExpression` → `FormalExpression`), and an element named for its parent's
 * composite property names the property (`<bpmn:ioSpecification>` is an
 * `InputOutputSpecification`). `<bpmn:extensionElements>` is not converted: the CMOF has no
 * such class, and the foreign data it holds is mapped by the emitter.
 *
 * ### 2. DataType child elements → blank-node-like resources
 * CMOF DataType values (e.g. `dc:Bounds`, `dc:Point`) that appear as child XML
 * elements are recognised in two ways:
 *  - The element name matches a known DataType directly (e.g. `<dc:Bounds>`).
 *  - The element name matches a property on the parent whose range is a DataType
 *    (e.g. `<di:waypoint>` maps to property `waypoint` with type `Point`).
 * These are still converted to RDF resources (with a minted IRI) and linked to the
 * parent via the appropriate property.
 *
 * ### 3. Text-reference child elements → object property triples
 * Some BPMN XML elements carry no `id` attribute and contain only a plain-text ID
 * that refers to another element defined elsewhere in the document.  The BPMN spec
 * uses this pattern for non-composite (cross-reference) associations:
 *
 *   - `<bpmn:flowNodeRef>Activity_1</bpmn:flowNodeRef>` — lists which flow nodes
 *     belong to a Lane (Lane.flowNodeRefs → FlowNode).
 *   - `<bpmn:incoming>Flow_1</bpmn:incoming>` — back-reference from a FlowNode to
 *     its incoming SequenceFlows (FlowNode.incoming → SequenceFlow).
 *   - `<bpmn:outgoing>Flow_2</bpmn:outgoing>` — same for outgoing flows.
 *   - `<bpmn:sourceRef>DataObj_1</bpmn:sourceRef>` — source of a DataAssociation.
 *   - `<bpmn:targetRef>DataObj_2</bpmn:targetRef>` — target of a DataAssociation.
 *   - `<bpmn:resourceRef>Res_1</bpmn:resourceRef>` — resource referenced by a
 *     ResourceRole.
 *
 * These elements must NOT be converted to new RDF resources.  Instead, the text
 * content is resolved to an IRI (`{base}#{textContent}`) and a single object
 * property triple is emitted on the parent:
 *
 *   `<parent-iri> bpmn:{propName} <referenced-iri>`
 *
 * Detection: an element is treated as a text reference when ALL of the following hold:
 *  a) It has no `id` attribute.
 *  b) The parent has a non-composite CLASS property whose name matches the element's
 *     local name (case-insensitive first-char normalisation applied). MOF's root class
 *     `Element` counts: it types `Relationship.sources/targets`, which may name anything.
 *  c) The element is not itself a known CMOF DataType.
 *
 * ### 4. References into other files
 * BPMN 2.0.2 §15.3.2: a reference typed `xsd:IDREF` can only name an element of the same
 * file; one typed `xsd:QName` can name an element of another, through the prefix of a
 * namespace the file imports (`<bpmn:import namespace="…">`, §15.3.1). So:
 *
 *  - an IDREF ([MetaModel.isSameDocumentReference]) always names this file;
 *  - a QName with no prefix, or one bound to this file's `targetNamespace`, names this file;
 *  - a QName whose prefix is bound to an imported namespace names the other file's element,
 *    and is kept as [importedElementIri] — `{namespace}#{id}` — for a join to resolve: it is
 *    neither checked nor dropped. Files of one model may share a namespace (every bpmn.io file
 *    has the same one), so where this file imports its own, an id it does not contain is taken
 *    to be the other file's rather than missing;
 *  - any other prefix, declared or not, names nothing this file can reach, and is reported.
 *
 * ## EventDefinition subtypes
 *
 * `EventDefinition` is the BPMN mechanism that gives an event shape its trigger
 * semantics.  A `StartEvent` or `CatchEvent` with no definition is a "none" event
 * (manual/untyped).  Adding a child `EventDefinition` element makes it typed:
 *
 *   - `MessageEventDefinition` — triggered by (or sends) a named message.  Carries
 *     `messageRef` → `Message` (name + optional data structure).  The most common
 *     integration pattern: "this process starts when an order arrives".
 *   - `TimerEventDefinition` — triggered by a time expression.  Carries `timeCycle`
 *     (recurring, e.g. cron), `timeDate` (specific instant), or `timeDuration`
 *     (delay).  Critical for SLA and scheduling modelling.
 *   - `ErrorEventDefinition` — catches or throws a named error.  Carries `errorRef`
 *     → `Error` with an error code.  Used for exception-handling paths.
 *   - `EscalationEventDefinition` — catches or throws an escalation (softer than
 *     error, does not abort the process).  Carries `escalationRef` → `Escalation`.
 *   - `SignalEventDefinition` — broadcast across process and pool boundaries.  Carries
 *     `signalRef` → `Signal`.  Unlike messages (point-to-point), signals fan out to
 *     all matching listeners.
 *   - `ConditionalEventDefinition` — triggered when a boolean condition becomes true.
 *     Carries a `condition` expression.
 *   - `CompensateEventDefinition` — triggers a compensation handler.  Carries
 *     `activityRef` pointing to the activity to compensate.
 *   - `LinkEventDefinition` — purely diagrammatic off-page connector matched by name.
 *     No semantic payload beyond the link name.
 *   - `CancelEventDefinition` — cancels a transaction sub-process.  No payload.
 *   - `TerminateEventDefinition` — terminates the entire process instance immediately.
 *     No payload.
 *
 * In the XML, definitions that carry no `id` (e.g. `<bpmn:messageEventDefinition />`) are
 * anonymous composites.  The converter mints their IRI as `{parentEventIri}/{localName}`
 * (e.g. `element/StartEvent_1/messageEventDefinition`), making them stable and
 * human-readable without requiring an explicit id in the source file.
 *
 * The payload-bearing definitions (`MessageEventDefinition`, `TimerEventDefinition`,
 * `ErrorEventDefinition`, `EscalationEventDefinition`, `SignalEventDefinition`) are
 * worth retaining as navigable knowledge-graph resources because their `*Ref`
 * properties link to reusable `Message`, `Error`, `Signal` elements that may be
 * shared across multiple events and processes — making them queryable integration
 * contracts.
 *
 * The marker-only definitions (`CancelEventDefinition`, `TerminateEventDefinition`,
 * `LinkEventDefinition`) carry no payload beyond what the event's `rdf:type` already
 * implies.  They are emitted for completeness but add limited standalone value.
 *
 * > **Mapping note:** the event trigger type conveyed by an `EventDefinition` can be
 * > surfaced as a human-readable label on the parent event using
 * > `https://meta.linked.archi/core#prefVisNotation` — e.g. annotating
 * > `StartEvent_1` with `arch:prefVisNotation "Message"` so that documentation
 * > renderers can display the trigger type without traversing the definition link.
 *
 * The resulting model is consumed by [LinkedArchiEmitter] which re-mints IRIs, splits
 * triples into named graphs, and maps BPMNDI to `archvis:` vocabulary.
 */
class BpmnXmlToRdfConverter(
    private val metaModel: MetaModel,
    private val vf: ValueFactory = SimpleValueFactory.getInstance(),
    /**
     * Where to report a reference the file gets wrong — see [checkReferences].
     *
     * Defaults to silence so a caller that only wants the triples is not obliged to care.
     */
    private val warn: (String) -> Unit = {},
) {

    /**
     * A cross-reference read out of the file, kept until the whole document has been seen.
     *
     * BPMN references are unordered: `<bpmn:flowNodeRef>Task_1</bpmn:flowNodeRef>` normally appears
     * in a `laneSet` *before* `Task_1` is declared. So nothing can be said about what a reference
     * points at until parsing finishes, which is why these are collected rather than checked in
     * place.
     *
     * @property declaredType the CMOF type the metamodel says the target must be
     * @property elsewhere the element of an imported file the reference names instead, should the id
     *   not be in this one — set only where this file imports its own namespace
     */
    private data class Reference(
        val subject: IRI,
        val predicate: IRI,
        val target: IRI,
        val propertyName: String,
        val declaredType: String,
        val elsewhere: IRI? = null,
    )

    /** The namespaces a QName reference can name: this file's own, and those it imports. */
    private class DocumentNamespaces(val baseIri: String) {
        /** `definitions@targetNamespace`. */
        var target: String? = null

        /** `import@namespace` of every `<bpmn:import>`, which precede everything they are used by. */
        val imported = mutableSetOf<String>()
    }

    /**
     * What a reference names: an element of this file by its [id], an element of an imported file
     * by its [imported] IRI, or — where this file imports its own namespace — the first, failing which
     * the second.
     */
    private class Target(val id: String?, val imported: IRI?)

    companion object {
        /**
         * The IRI an element of another BPMN file is referred to by: that file's namespace and the
         * element's id, which is what a QName reference to it is made of (BPMN 2.0.2 §15.3.2).
         * `#` joins them unless the namespace already ends in one or in `/`. A namespace that is not
         * an absolute IRI — the specification's own example in §15.3.1 uses `sample1.semantic1` — is
         * resolved against the base IRI, so the result is one. Null when the namespace cannot be read
         * as an IRI reference at all.
         *
         * A join resolves it through the other file's own `infra:targetNamespace`, recorded on its
         * `definitions`; a run converting both files does so itself (see [CrossFileReferences]).
         */
        fun importedElementIri(namespace: String, id: String, baseIri: String): IRI? {
            val ns = runCatching { URI(UriUtil.normalizeBase(baseIri)).resolve(namespace.trim()).toString() }
                .getOrNull() ?: return null
            val joiner = if (ns.endsWith("#") || ns.endsWith("/")) "" else "#"
            return runCatching { SimpleValueFactory.getInstance().createIRI("$ns$joiner$id") }.getOrNull()
        }
    }

    fun convert(
        xmlPath: Path,
        baseIri: String,
        includeDi: Boolean,
        emitOntologyImports: Boolean
    ): Model {
        val model = LinkedHashModel()

        // Every cross-reference the file states, checked once the whole document is in.
        val references = mutableListOf<Reference>()

        // Parent IRI -> the IRIs of what it contains, so a dropped resource takes its contents with it.
        val contents = mutableMapOf<IRI, MutableList<IRI>>()

        val base = baseIri.trim().removeSuffix("#")
        val modelIri = vf.createIRI(base)

        if (emitOntologyImports) {
            // The suite imports ontology is a convenient umbrella import
            model.add(modelIri, OWL.IMPORTS, vf.createIRI(MetaModel.SUITE_IRI))
        }

        val uriMinter = UriMinter(base, vf, xmlPath.fileName?.toString() ?: xmlPath.toString())

        val xmlInputFactory = XMLInputFactory.newFactory()
        val reader = xmlInputFactory.createXMLEventReader(xmlPath.toUri().toURL().openStream())

        val stack = ArrayDeque<ElementCtx>()

        // What a QName reference's prefix can name: this file, or a file it imports.
        val namespaces = DocumentNamespaces(baseIri)

        // Each element's place in the file, in document order: what an element with no id and nothing to
        // sit in is named by (UriMinter.mint).
        var elementOrdinal = 0

        while (reader.hasNext()) {
            val event = reader.nextEvent()

            when {
                event.isStartElement -> {
                    val se = event.asStartElement()
                    elementOrdinal++
                    val nsUri = se.name.namespaceURI
                    val pkgKey = metaModel.packageKeyForXmlNamespace(nsUri)

                    // Determine if element should be processed.
                    val process = pkgKey != null && (includeDi || pkgKey == "bpmn" || pkgKey == "infra")
                    if (!process) {
                        val parent = stack.lastOrNull { it.processed }
                        if (parent != null) parent.hasChild = true
                        stack.addLast(ElementCtx.ignored())
                        continue
                    }

                    if (pkgKey == "bpmn" && se.name.localPart == "definitions") {
                        namespaces.target = se.getAttributeByName(QName("targetNamespace"))?.value?.trim()
                    }
                    if (pkgKey == "bpmn" && se.name.localPart == "import") {
                        se.getAttributeByName(QName("namespace"))?.value?.trim()
                            ?.takeIf { it.isNotEmpty() }?.let { namespaces.imported += it }
                    }

                    // A container the XML schema needs and the CMOF does not have: it holds a tool's
                    // foreign extension data, which the emitter maps onto the element it hangs off.
                    // As a resource of its own it would be typed with a class no ontology declares.
                    if (pkgKey == "bpmn" && se.name.localPart == "extensionElements") {
                        stack.lastOrNull { it.processed }?.hasChild = true
                        stack.addLast(ElementCtx.ignored())
                        continue
                    }

                    val className = classNameFor(se, stack.lastOrNull { it.processed })
                    val effectivePkgKey = metaModel.resolvePackageForClass(className) ?: pkgKey

                    // Check if this element maps to a DataType (e.g. dc:Bounds, di:waypoint→Point)
                    val isDataType = metaModel.isDataType(effectivePkgKey, className)
                    // For elements like <di:waypoint>, the local name is a property name, not a class.
                    // Resolve the actual DataType name from the parent's property definition.
                    val dataTypeFromProperty = if (!isDataType) {
                        val parent = stack.lastOrNull { it.processed }
                        if (parent != null) {
                            val prop = metaModel.findProperty(parent.pkgKey, parent.className, se.name.localPart)
                            if (prop != null && metaModel.isDataType(metaModel.resolvePackageForClass(prop.typeName) ?: effectivePkgKey, prop.typeName))
                                prop
                            else null
                        } else null
                    } else null

                    val actualIsDataType = isDataType || dataTypeFromProperty != null
                    val actualClassName = if (dataTypeFromProperty != null) dataTypeFromProperty.typeName else className
                    val actualPkgKey = if (dataTypeFromProperty != null)
                        metaModel.resolvePackageForClass(actualClassName) ?: effectivePkgKey
                    else effectivePkgKey

                    val idAttr = se.getAttributeByName(QName("id"))?.value

                    // ── Text-reference detection ──────────────────────────────────────────────
                    // A text-reference element encodes a cross-reference as plain text content
                    // (e.g. `<bpmn:flowNodeRef>Activity_1</bpmn:flowNodeRef>`).  We detect it
                    // early so we can skip resource minting and rdf:type emission entirely.
                    //
                    // Conditions (all must hold):
                    //  • No `id` attribute — elements that own an id are always real resources.
                    //  • Not a DataType — DataTypes are handled by the DataType branch above.
                    //  • The parent has a non-composite CLASS property whose name matches this
                    //    element's local name — this is the property we will emit the triple on.
                    val parent = stack.lastOrNull { it.processed }
                    val textRefProp: MetaProperty? = if (idAttr == null && !actualIsDataType && parent != null) {
                        // The XML element name and the CMOF property name sometimes differ by
                        // plurality: `<bpmn:flowNodeRef>` maps to property `flowNodeRefs`.
                        // Try the exact local name first, then the pluralised form.
                        val localName = se.name.localPart
                        val prop = metaModel.findProperty(parent.pkgKey, parent.className, localName)
                            ?: metaModel.findProperty(parent.pkgKey, parent.className, localName + "s")
                        val isReference = prop != null &&
                            (prop.typeKind == TypeKind.CLASS || prop.typeName == MetaModel.MOF_ELEMENT)
                        if (isReference && !prop!!.isComposite) prop else null
                    } else null

                    if (textRefProp != null) {
                        // Push a lightweight sentinel so the text-accumulation and endElement
                        // handlers know what to do with the text content.
                        stack.addLast(ElementCtx.textRef(parent = parent!!, prop = textRefProp, ns = se.namespaceContext))
                        continue
                    }
                    // ─────────────────────────────────────────────────────────────────────────

                    val iri = if (idAttr != null && idAttr.isNotBlank()) {
                        uriMinter.forId(idAttr)
                    } else if (parent != null) {
                        // Derive a deterministic IRI from the parent + element local name so
                        // anonymous children (e.g. <bpmn:messageEventDefinition />) get a
                        // readable, stable IRI. A parent that has no id either is named by
                        // its place in the file, so it is stable too.
                        uriMinter.mintChild(parent.iri, se.name.localPart)
                    } else {
                        uriMinter.mint(elementOrdinal, se.name.localPart)
                    }

                    val ctx = ElementCtx(processed = true, pkgKey = actualPkgKey, className = actualClassName, iri = iri)
                    // Parent/containment
                    if (parent != null) {
                        parent.hasChild = true
                        contents.getOrPut(parent.iri) { mutableListOf() } += iri
                        if (actualIsDataType) {
                            // Link via property whose type matches the DataType, or by local name
                            val propName = if (dataTypeFromProperty != null) dataTypeFromProperty.name else {
                                val byType = metaModel.findPropertyByType(parent.pkgKey, parent.className, actualClassName)
                                byType?.name ?: se.name.localPart
                            }
                            val propPkg = metaModel.resolvePropertyPackage(parent.pkgKey, parent.className, propName) ?: parent.pkgKey
                            val pred = metaModel.propertyIri(propPkg, propName)
                            model.add(parent.iri, pred, iri as org.eclipse.rdf4j.model.Value)
                        } else {
                            val containment = metaModel.findContainmentProperty(parent.pkgKey, parent.className, actualClassName)
                            if (containment != null) {
                                // In the package that declares it, which for an inherited property is
                                // not the parent's: a BPMNPlane's planeElement is DI's Plane.planeElement.
                                val propPkg = metaModel.resolvePropertyPackage(parent.pkgKey, parent.className, containment.name)
                                    ?: parent.pkgKey
                                val pred = metaModel.propertyIri(propPkg, containment.name)
                                model.add(parent.iri, pred, iri as org.eclipse.rdf4j.model.Value)
                            }
                        }
                    }

                    // rdf:type
                    model.add(iri, RDF.TYPE, metaModel.classIri(actualPkgKey, actualClassName) as org.eclipse.rdf4j.model.Value)

                    // attributes
                    val attrIter = se.attributes
                    while (attrIter.hasNext()) {
                        val a = attrIter.next() as Attribute
                        val attrName = a.name.localPart
                        val attrValue = a.value

                        // Skip xsi noise: schemaLocation, and xsi:type, which classNameFor has read
                        if (attrName == "schemaLocation" || a.name.namespaceURI == XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI) continue

                        val propMeta = metaModel.findProperty(actualPkgKey, actualClassName, attrName)
                        val propPkg = metaModel.resolvePropertyPackage(actualPkgKey, actualClassName, attrName)
                            ?: undeclaredAttributePackage(actualPkgKey, attrName)
                        val pred = metaModel.propertyIri(propPkg, attrName)

                        if (propMeta != null && propMeta.typeKind == TypeKind.CLASS && !propMeta.isComposite) {
                            val target = resolveReference(
                                attrValue, se.namespaceContext, namespaces,
                                sameDocument = metaModel.isSameDocumentReference(actualClassName, attrName),
                            )
                            val obj = target.id?.let { uriMinter.forId(it) } ?: target.imported!!
                            model.add(iri, pred, obj as org.eclipse.rdf4j.model.Value)
                            if (target.id != null) {
                                references += Reference(iri, pred, obj, attrName, propMeta.typeName, target.imported)
                            }
                        } else {
                            val lit = literalFor(propMeta, attrValue)
                            model.add(iri, pred, lit as org.eclipse.rdf4j.model.Value)
                        }
                    }

                    stack.addLast(ctx)
                }

                event.isCharacters -> {
                    val ch = event as Characters
                    if (ch.isWhiteSpace) continue
                    val ctx = stack.lastOrNull()
                    if (ctx != null && ctx.processed) {
                        ctx.text.append(ch.data)
                    }
                }

                event.isEndElement -> {
                    val ctx = stack.removeLastOrNull()
                    if (ctx != null && ctx.processed) {
                        val text = ctx.text.toString().trim()

                        if (ctx.isTextRef) {
                            // ── Text-reference resolution ─────────────────────────────────────
                            // The text content is the `id` of the referenced element.  Resolve
                            // it to an IRI and emit the object property triple on the parent.
                            // Example:
                            //   <bpmn:lane id="Lane_1">                    (parent)
                            //     <bpmn:flowNodeRef>Activity_1</bpmn:flowNodeRef>
                            //   →  <lane/Lane_1> bpmn:flowNodeRefs <element/Activity_1>
                            if (text.isNotEmpty()) {
                                val target = resolveReference(
                                    text, ctx.textRefNs, namespaces,
                                    sameDocument = metaModel.isSameDocumentReference(
                                        ctx.textRefParent!!.className, ctx.textRefProp!!.name,
                                    ),
                                )
                                val referencedIri = target.id?.let { uriMinter.forId(it) } ?: target.imported!!
                                val propPkg = metaModel.resolvePropertyPackage(
                                    ctx.textRefParent.pkgKey,
                                    ctx.textRefParent.className,
                                    ctx.textRefProp.name
                                ) ?: ctx.textRefParent.pkgKey
                                val pred = metaModel.propertyIri(propPkg, ctx.textRefProp.name)
                                model.add(ctx.textRefParent.iri, pred, referencedIri as org.eclipse.rdf4j.model.Value)
                                if (target.id != null) {
                                    references += Reference(
                                        ctx.textRefParent.iri, pred, referencedIri,
                                        ctx.textRefProp.name, ctx.textRefProp.typeName, target.imported,
                                    )
                                }
                            }
                            // ─────────────────────────────────────────────────────────────────
                        } else if (text.isNotEmpty() && !ctx.hasChild) {
                            // Best-effort: attach to a "text-like" property if present
                            val textProp = listOf("text", "body", "value")
                                .firstOrNull { metaModel.findProperty(ctx.pkgKey, ctx.className, it) != null }
                            if (textProp != null) {
                                val pred = metaModel.propertyIri(ctx.pkgKey, textProp)
                                model.add(ctx.iri, pred, vf.createLiteral(text) as org.eclipse.rdf4j.model.Value)
                            }
                        }

                        if (!ctx.isTextRef) {
                            resolveImplicitDataAssociationEnd(ctx, stack, model)
                        }
                    }
                }
            }
        }

        checkReferences(model, references)
        dropIncompleteRelationships(model, contents)

        return model
    }

    /**
     * Drops every relationship that is left without exactly one source and one target.
     *
     * `bpmn/onto` declares the flows, associations and `Relationship` to be `arch:QualifiedRelationship`,
     * and core requires exactly one `arch:source` and one `arch:target` of each, which the emitter derives
     * from the ends read here. A flow whose `sourceRef` [checkReferences] has just dropped as pointing at
     * nothing would otherwise be published with one end; a `Relationship` with two `sources`, which BPMN
     * allows, would be published with two. Neither is a relationship core can hold, and keeping it makes
     * the whole file fail validation for one defect, so it is dropped and reported — as the ArchiMate
     * converter does with a relationship whose endpoint does not resolve.
     *
     * What goes with it: what it contains (a flow's `conditionExpression`), what depicts it (a
     * `BPMNEdge` drawing it, with its waypoints and label), and every reference to it (the `incoming` and
     * `outgoing` of the nodes it joined).
     */
    private fun dropIncompleteRelationships(model: Model, contents: Map<IRI, List<IRI>>) {
        val depicts = metaModel.propertyIri("bpmndi", "bpmnElement")

        fun drop(subject: IRI) {
            if (!model.contains(subject, null, null) && !model.contains(null, null, subject)) return
            val depictions = model.filter(null, depicts, subject).subjects().filterIsInstance<IRI>()
            model.remove(subject, null, null)
            model.remove(null, null, subject)
            contents[subject].orEmpty().forEach(::drop)
            depictions.forEach(::drop)
        }

        val incomplete = model.filter(null, RDF.TYPE, null).mapNotNull { st ->
            val subject = st.subject as? IRI ?: return@mapNotNull null
            val className = (st.`object` as? IRI)?.localName ?: return@mapNotNull null
            val (sourceProp, targetProp) = metaModel.relationshipEnds(className) ?: return@mapNotNull null
            val sources = model.filter(subject, metaModel.propertyIri("bpmn", sourceProp), null).size
            val targets = model.filter(subject, metaModel.propertyIri("bpmn", targetProp), null).size
            if (sources == 1 && targets == 1) null
            else Triple(subject, className, "${count(sources, sourceProp)} and ${count(targets, targetProp)}")
        }.distinctBy { it.first }

        for ((subject, className, ends) in incomplete) {
            drop(subject)
            warn(
                "<${subject.localName}> is a $className with $ends, so it was dropped, with its diagram " +
                    "edge and the references to it. A relationship is published with exactly one source " +
                    "and one target, and this one cannot be made into one."
            )
        }
    }

    private fun count(n: Int, property: String) = when (n) {
        0 -> "no $property"
        1 -> "one $property"
        else -> "$n $property"
    }

    /**
     * Checks every cross-reference the file states against what the metamodel expects of it, and
     * drops the ones that point at nothing.
     *
     * Two things can be wrong with a reference, and they need different handling.
     *
     * **It resolves to nothing.** `<bpmn:flowNodeRef>Task_9</bpmn:flowNodeRef>` where no `Task_9`
     * exists in the file. The reference is removed as well as reported, because keeping it is worse
     * than losing it: every IRI in this layer is minted as `{base}#{id}`, and the emitter re-mints
     * them into the model namespace from a table built out of the document's *subjects*. A target
     * that is never a subject is not in that table, so the raw `{base}#{id}` survived into the
     * output — a dangling edge, in a namespace the model does not own, which the emitter's own
     * comment says the re-minting exists to prevent.
     *
     * **It resolves to the wrong kind of thing.** A lane's `flowNodeRef` naming a
     * `dataObjectReference`: the CMOF declares `Lane::flowNodeRefs` to be `FlowNode`, and a data
     * object is not one. The reference is kept — it does resolve, and the author may have meant
     * something by it — but reported, because a consumer walking lane membership will find a member
     * that cannot be in a lane. This is the case the shapes report as "not a FlowNode", far
     * downstream and without naming the file.
     *
     * Warnings rather than failures: both are defects in the *file*, which its author can fix, and
     * neither prevents a usable graph being written. A conversion is not the place to refuse a model
     * someone is still working on.
     *
     * Only references **read from the file** are checked. The endpoint
     * [resolveImplicitDataAssociationEnd] infers is deliberately not collected, because it is not a
     * claim the file made: it points a `DataAssociation`'s `sourceRef` at the enclosing activity,
     * where the CMOF declares `ItemAwareElement`. That is a knowing departure — the activity is the
     * only endpoint available when a file declares no `ioSpecification` — and checking it here would
     * report our own inference as the author's mistake.
     */
    private fun checkReferences(model: org.eclipse.rdf4j.model.Model, references: List<Reference>) {
        if (references.isEmpty()) return

        val subjects = model.subjects()
        val dangling = mutableListOf<Reference>()

        for (ref in references) {
            if (ref.target !in subjects) {
                dangling += ref
                continue
            }
            val actualTypes = model.filter(ref.target, RDF.TYPE, null).objects()
                .filterIsInstance<IRI>()
                .map { it.localName }
            if (actualTypes.isEmpty()) continue
            if (actualTypes.none { metaModel.isSubclassOf(it, ref.declaredType) }) {
                warn(
                    "<${ref.subject.localName}> ${ref.propertyName} points at " +
                        "<${ref.target.localName}>, which is a ${actualTypes.joinToString("/")} " +
                        "rather than a ${ref.declaredType}. The reference is kept, but a consumer " +
                        "reading ${ref.propertyName} will find something that cannot be one."
                )
            }
        }

        for (ref in dangling) {
            model.remove(ref.subject, ref.predicate, ref.target)
            // Not here, but this file imports its own namespace: the id is another file's.
            if (ref.elsewhere != null) {
                model.add(ref.subject, ref.predicate, ref.elsewhere)
                continue
            }
            val prefixed = if (':' in ref.target.localName) " A prefixed id names an element of another " +
                "file only when its prefix is bound to a namespace a <bpmn:import> declares." else ""
            warn(
                "<${ref.subject.localName}> ${ref.propertyName} points at " +
                    "'${ref.target.localName}', which is not in this file. The reference was " +
                    "dropped — keeping it would publish an edge to an IRI nothing defines.$prefixed"
            )
        }
    }

    /**
     * Supplies the endpoint a data association leaves implicit: the activity that owns it.
     *
     * BPMN writes one end of a data association as a child element and leaves the other to
     * containment. A `dataOutputAssociation` nested in an activity names only where the data goes;
     * the source *is* the enclosing activity. A `dataInputAssociation` is the mirror — it names
     * where the data comes from, and the target is the activity.
     *
     * ```xml
     * <bpmn:userTask id="UserTask_5">
     *   <bpmn:dataOutputAssociation id="DataOutputAssociation_1">
     *     <bpmn:targetRef>DataObjectReference_1</bpmn:targetRef>   <!-- explicit -->
     *   </bpmn:dataOutputAssociation>                              <!-- source: the task -->
     * </bpmn:userTask>
     * ```
     *
     * Nothing in the metamodel expresses that, so the generic text-reference path resolved the
     * child and left the other end empty. `bpmn/onto` declares `DataAssociation` an
     * `arch:QualifiedRelationship`, and `core-shapes#QualifiedRelationshipShape` requires exactly
     * one `arch:source` and one `arch:target` — which the emitter derives from these very
     * predicates — so a data association was published as a relationship with one end missing.
     *
     * Resolved here rather than in the emitter for two reasons. The containment is a *parse* fact,
     * known at exactly this point and nowhere else without re-deriving it by inverting
     * `bpmn:dataOutputAssociations`; and doing it here makes the native BPMN layer state what the
     * specification leaves implicit, so the graph is complete before alignment rather than only
     * after it, and the emitter stays free of per-element knowledge.
     *
     * Called at the association's end element, after its children have been processed, so an
     * **explicit** ref is already in [model] and wins. That matters: the spec permits
     * `sourceRef` on a `dataOutputAssociation`, pointing at one of the activity's `DataOutput`s,
     * which is more precise than the activity itself. Only silence is filled.
     */
    private fun resolveImplicitDataAssociationEnd(
        ctx: ElementCtx,
        stack: ArrayDeque<ElementCtx>,
        model: org.eclipse.rdf4j.model.Model,
    ) {
        if (!metaModel.isSubclassOf(ctx.className, "DataAssociation")) return

        // Which end is implicit depends on the direction of the flow.
        val implicitProp = when {
            metaModel.isSubclassOf(ctx.className, "DataOutputAssociation") -> "sourceRef"
            metaModel.isSubclassOf(ctx.className, "DataInputAssociation") -> "targetRef"
            // A plain DataAssociation carries no direction, so there is nothing to infer.
            else -> return
        }

        // The owner is whatever encloses it, but only a flow node can be an endpoint. Anything
        // else and the file is not shaped the way the specification describes, so inventing an
        // endpoint would be worse than leaving the gap for validation to report.
        val owner = stack.lastOrNull { it.processed } ?: return
        if (!metaModel.isSubclassOf(owner.className, "FlowNode")) return

        val propPkg = metaModel.resolvePropertyPackage(ctx.pkgKey, ctx.className, implicitProp)
            ?: ctx.pkgKey
        val pred = metaModel.propertyIri(propPkg, implicitProp)
        if (model.contains(ctx.iri, pred, null)) return

        model.add(ctx.iri, pred, owner.iri as org.eclipse.rdf4j.model.Value)
    }

    /**
     * The CMOF class an element instantiates: usually its local name, capitalised. Two
     * serialisation forms name it indirectly.
     *
     * - `xsi:type` names the XSD type, which is `t` and the class name:
     *   `<bpmn:conditionExpression xsi:type="bpmn:tFormalExpression">` is a `FormalExpression`.
     * - An element named for its parent's composite property names the property, not the class:
     *   `<bpmn:ioSpecification>` is `Activity.ioSpecification`, an `InputOutputSpecification`.
     *   DataType-valued properties (`<di:waypoint>`) keep their own handling in [convert].
     */
    private fun classNameFor(se: StartElement, parent: ElementCtx?): String {
        se.getAttributeByName(QName(XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "type"))?.value
            ?.substringAfter(':')?.removePrefix("t")
            ?.takeIf { metaModel.resolvePackageForClass(it) != null }
            ?.let { return it }

        val byName = toClassName(se.name.localPart)
        if (parent == null || metaModel.resolvePackageForClass(byName) != null) return byName
        val prop = metaModel.findProperty(parent.pkgKey, parent.className, se.name.localPart) ?: return byName
        if (!prop.isComposite || prop.typeKind != TypeKind.CLASS) return byName
        val typePkg = metaModel.resolvePackageForClass(prop.typeName) ?: return byName
        return if (metaModel.isDataType(typePkg, prop.typeName)) byName else prop.typeName
    }

    /**
     * The package for an attribute the CMOF does not declare. `id` is the one that matters: the
     * CMOF leaves identity to XMI, while the XML schema gives elements an `id` attribute — on
     * `BaseElement` for the semantic model, and on `DiagramElement`, `Diagram` and `Style` for
     * DI. So it is `bpmn:id` or `di:id`; anything else stays in the element's own package.
     */
    private fun undeclaredAttributePackage(pkgKey: String, attrName: String): String = when {
        attrName != "id" -> pkgKey
        pkgKey == "bpmndi" || pkgKey == "di" || pkgKey == "dc" -> "di"
        else -> "bpmn"
    }

    /**
     * What a reference names — see "References into other files" in the class documentation.
     *
     * A reference that names nothing this file can reach keeps the text as written, prefix and all,
     * so it resolves to nothing and [checkReferences] reports it in the author's own terms.
     *
     * @param sameDocument the reference is an `xsd:IDREF`, which cannot leave the file. A prefix bound
     *   to this file's namespace is still accepted there, since it can only mean this file.
     */
    private fun resolveReference(
        raw: String,
        ns: NamespaceContext?,
        namespaces: DocumentNamespaces,
        sameDocument: Boolean,
    ): Target {
        val text = raw.trim()
        val prefix = text.substringBefore(':', missingDelimiterValue = "")
        if (prefix.isEmpty()) return Target(text, null)
        val namespace = ns?.getNamespaceURI(prefix)?.takeIf { it.isNotEmpty() } ?: return Target(text, null)
        val id = text.substringAfter(':')
        val ownNamespace = namespace == namespaces.target
        val imported = if (sameDocument || namespace !in namespaces.imported) null
            else importedElementIri(namespace, id, namespaces.baseIri)
        return when {
            ownNamespace -> Target(id, imported)
            imported != null -> Target(null, imported)
            else -> Target(text, null)
        }
    }

    private fun toClassName(localName: String): String {
        if (localName.isBlank()) return localName
        // If already looks like UpperCamel (contains uppercase beyond first), keep
        val hasUpper = localName.any { it.isUpperCase() }
        return if (hasUpper) {
            localName.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        } else {
            localName.replaceFirstChar { it.titlecase() }
        }
    }

    private fun literalFor(propMeta: MetaProperty?, raw: String): Literal {
        if (propMeta == null) return vf.createLiteral(raw)
        if (propMeta.typeKind == TypeKind.ENUM) return vf.createLiteral(raw)
        if (propMeta.typeKind != TypeKind.PRIMITIVE) return vf.createLiteral(raw)

        return when (propMeta.typeName) {
            "Boolean" -> vf.createLiteral(raw.toBooleanStrictOrNull() ?: false)
            "Integer" -> vf.createLiteral(raw.toLongOrNull() ?: 0L)
            "Real" -> vf.createLiteral(raw.toDoubleOrNull() ?: 0.0)
            "UnlimitedNatural", "Natural" -> vf.createLiteral(raw.toLongOrNull() ?: 0L)
            else -> vf.createLiteral(raw)
        }
    }

    private fun String.toBooleanStrictOrNull(): Boolean? {
        return when (this.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    /**
     * Parsing context pushed onto the stack for each XML element.
     *
     * Three kinds of context exist:
     *
     * 1. **Normal** (`processed = true`, `isTextRef = false`) — a real BPMN element
     *    that becomes an RDF resource.  [iri] is the minted or id-derived IRI.
     *
     * 2. **Text-reference** (`processed = true`, `isTextRef = true`) — a child element
     *    whose text content is a cross-reference ID (e.g. `<bpmn:flowNodeRef>`).  No
     *    RDF resource is created for this element itself; instead the text is resolved
     *    to an IRI and an object property triple is emitted on [textRefParent] using
     *    [textRefProp] at end-element time.  [iri] is a dummy placeholder.
     *
     * 3. **Ignored** (`processed = false`) — an element from an unknown or excluded
     *    namespace (e.g. DI elements when `includeDi = false`).  No triples are emitted.
     */
    private data class ElementCtx(
        val processed: Boolean,
        val pkgKey: String,
        val className: String,
        val iri: IRI,
        var hasChild: Boolean = false,
        val text: StringBuilder = StringBuilder(),
        /** True when this element is a text-reference (see class-level KDoc). */
        val isTextRef: Boolean = false,
        /** The parent context to emit the triple on; non-null iff [isTextRef]. */
        val textRefParent: ElementCtx? = null,
        /** The CMOF property to use for the triple; non-null iff [isTextRef]. */
        val textRefProp: MetaProperty? = null,
        /** The namespaces in scope at the reference, to resolve a QName prefix; set iff [isTextRef]. */
        val textRefNs: NamespaceContext? = null
    ) {
        companion object {
            private val DUMMY_IRI = SimpleValueFactory.getInstance().createIRI("urn:ignored:dummy")

            fun ignored(): ElementCtx =
                ElementCtx(processed = false, pkgKey = "", className = "", iri = SimpleValueFactory.getInstance().createIRI("urn:ignored:" + UUID.randomUUID()))

            /**
             * Creates a text-reference sentinel for [parent] and [prop].
             * The sentinel is `processed = true` so the Characters handler accumulates
             * text into it, but [isTextRef] = true so the endElement handler resolves
             * the text as a reference rather than emitting rdf:type.
             */
            fun textRef(parent: ElementCtx, prop: MetaProperty, ns: NamespaceContext): ElementCtx =
                ElementCtx(
                    processed = true,
                    pkgKey = parent.pkgKey,
                    className = parent.className,
                    iri = DUMMY_IRI,
                    isTextRef = true,
                    textRefParent = parent,
                    textRefProp = prop,
                    textRefNs = ns
                )
        }
    }
}

private class UriMinter(
    private val base: String,
    private val vf: ValueFactory,
    /** The file's name, which with an element's place names an element that has no id (DD-41). */
    private val fileName: String,
) {
    private val childCounters = mutableMapOf<String, Int>()

    fun forId(id: String): IRI = vf.createIRI("$base#${id.trim()}")

    /**
     * An element with no id and nothing to sit in, named by a digest of the file and its place in it —
     * its position in document order and its local name — so that converting the same file again gives
     * it the same IRI. A random UUID gave it a new one every run.
     */
    fun mint(ordinal: Int, localName: String): IRI =
        vf.createIRI("$base#_gen_${IriSegment.digest(PartIri.encode(fileName, ordinal.toString(), localName))}")

    /** Derives a deterministic child IRI: `{parentIri}/{localName}` or
     *  `{parentIri}/{localName}_N` when the same parent+localName appears multiple times. */
    fun mintChild(parentIri: IRI, localName: String): IRI {
        val key = "${parentIri.stringValue()}/$localName"
        val n = childCounters.merge(key, 1, Int::plus)!!
        val suffix = if (n == 1) localName else "${localName}_$n"
        return vf.createIRI("${parentIri.stringValue()}/$suffix")
    }
}
