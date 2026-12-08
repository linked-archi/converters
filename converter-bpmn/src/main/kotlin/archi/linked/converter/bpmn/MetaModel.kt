package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

enum class TypeKind { CLASS, PRIMITIVE, ENUM, EXTERNAL }

data class MetaProperty(
    val name: String,
    val typeName: String,
    val typeKind: TypeKind,
    val lower: Int,
    val upper: Int?, // null => unbounded
    val isComposite: Boolean
)

data class MetaClass(
    val name: String,
    val superNames: List<String>,
    val isAbstract: Boolean,
    val properties: List<MetaProperty>
)

data class MetaEnum(
    val name: String,
    val literals: List<String>
)

data class MetaPackage(
    val key: String,
    val baseIri: String,
    val classes: Map<String, MetaClass>,
    val enums: Map<String, MetaEnum>,
    /** Names of types declared as `cmof:DataType` (e.g. Bounds, Point, Font). */
    val dataTypeNames: Set<String> = emptySet()
)

class MetaModel private constructor(
    private val vf: ValueFactory,
    val packages: Map<String, MetaPackage>,
    private val classToPkgKey: Map<String, String>,
    private val subclassClosure: Map<String, Set<String>>,
    private val directSupers: Map<String, Set<String>>,
    private val xmlNsToPkgKey: Map<String, String>,
    /** Aggregated set of DataType names across all packages (Bounds, Point, Font, …). */
    private val dataTypeNames: Set<String>
) {

    companion object {
        /**
         * Published Linked.Archi BPMN suite ontology namespaces.
         * These match the ontologies hosted on https://meta.linked.archi:
         * - bpmn/onto# — BPMN 2.0.2 core semantic classes (Process, Task, Event, Gateway, etc.)
         * - bpmn/di# — BPMN Diagram Interchange (BPMNDiagram, BPMNShape, BPMNEdge)
         * - bpmn/di-core# — OMG DI abstract classes (Diagram, Shape, Edge, Label)
         * - bpmn/dc# — OMG DC datatypes (Bounds, Point, Font)
         * - bpmn/infra# — BPMN Infrastructure (Definitions, Import)
         */
        const val BPMN_BASE = "https://meta.linked.archi/bpmn/onto#"
        const val BPMNDI_BASE = "https://meta.linked.archi/bpmn/di#"
        const val DI_BASE = "https://meta.linked.archi/bpmn/di-core#"
        const val DC_BASE = "https://meta.linked.archi/bpmn/dc#"
        const val INFRA_BASE = "https://meta.linked.archi/bpmn/infra#"

        /** The suite ontology, which imports all five: what a converted model declares it uses. */
        const val SUITE_IRI = "https://meta.linked.archi/bpmn/suite#"

        // Common BPMN XML namespace URIs (MODEL + DI/DC)
        private val XML_NS_TO_KEY = mapOf(
            // BPMN semantic model
            "http://www.omg.org/spec/BPMN/20100524/MODEL" to "bpmn",
            "http://www.omg.org/spec/BPMN/20100524/MODEL#" to "bpmn",
            // Some tools use 20100501 or omit the trailing segment; accept best-effort
            "http://www.omg.org/spec/BPMN/20100501/MODEL" to "bpmn",
            // BPMN DI
            "http://www.omg.org/spec/BPMN/20100524/DI" to "bpmndi",
            "http://www.omg.org/spec/BPMN/20100524/DI#" to "bpmndi",
            // OMG DD DI/DC
            "http://www.omg.org/spec/DD/20100524/DI" to "di",
            "http://www.omg.org/spec/DD/20100524/DI#" to "di",
            "http://www.omg.org/spec/DD/20100524/DC" to "dc",
            "http://www.omg.org/spec/DD/20100524/DC#" to "dc"
        )

        private val KNOWN_PRIMITIVES = setOf("String", "Boolean", "Integer", "Real", "UnlimitedNatural", "Natural")

        /** The relationship classes whose ends are `sourceRef` and `targetRef`; see [relationshipEnds]. */
        private val REF_RELATIONSHIPS = listOf("SequenceFlow", "MessageFlow", "Association", "DataAssociation", "ConversationLink")

        /**
         * The direct predicate and the qualified property `bpmn/onto` publishes for each connector a
         * diagram draws between two elements, by the local name of its class: the `arch:unqualifiedForm`
         * of `linkedarchi-bpmn-onto.ttl`, held here as a table, as the other converters hold theirs. The
         * data associations share one predicate, their direction telling an input from an output. A
         * BPMN `Relationship`, with several sources and targets, has none.
         */
        val PUBLISHED_FORMS: Map<String, Pair<String, String>> = mapOf(
            "SequenceFlow" to ("sequenceFlow" to "qualifiedSequenceFlow"),
            "MessageFlow" to ("messageFlow" to "qualifiedMessageFlow"),
            "Association" to ("association" to "qualifiedAssociation"),
            "ConversationLink" to ("conversationLink" to "qualifiedConversationLink"),
            "DataAssociation" to ("dataAssociation" to "qualifiedDataAssociation"),
            "DataInputAssociation" to ("dataAssociation" to "qualifiedDataInputAssociation"),
            "DataOutputAssociation" to ("dataAssociation" to "qualifiedDataOutputAssociation"),
        )

        /** The `xsd:IDREF` references of Semantic.xsd, by the CMOF class and property that model them. */
        private val SAME_DOCUMENT_REFERENCES = mapOf(
            "SequenceFlow" to setOf("sourceRef", "targetRef"),
            "DataAssociation" to setOf("sourceRef", "targetRef"),
            "Lane" to setOf("flowNodeRefs"),
            "DataObjectReference" to setOf("dataObjectRef"),
            "Activity" to setOf("default"),
            "ExclusiveGateway" to setOf("default"),
            "InclusiveGateway" to setOf("default"),
            "ComplexGateway" to setOf("default"),
            "InputSet" to setOf("dataInputRefs", "optionalInputRefs", "whileExecutingInputRefs", "outputSetRefs"),
            "OutputSet" to setOf("dataOutputRefs", "optionalOutputRefs", "whileExecutingOutputRefs", "inputSetRefs"),
            "InputOutputBinding" to setOf("inputDataRef", "outputDataRef"),
        )

        /** `cmof.xml#Element`, MOF's root class: the type of a property whose value may be any element. */
        const val MOF_ELEMENT = "Element"

        fun loadDefault(): MetaModel {
            val vf = SimpleValueFactory.getInstance()

            val sources = listOf(
                CmofSource("bpmn", BPMN_BASE, "specs/omg/BPMN20.cmof"),
                CmofSource("bpmndi", BPMNDI_BASE, "specs/omg/BPMNDI.cmof"),
                CmofSource("di", DI_BASE, "specs/omg/DI.cmof"),
                CmofSource("dc", DC_BASE, "specs/omg/DC.cmof"),
                CmofSource("infra", INFRA_BASE, "specs/omg/Infrastructure.cmof")
            )

            val packages = sources.associate { src ->
                val pkg = CmofParser.parse(src.key, src.baseIri, resourceAsStream(src.resourcePath))
                src.key to pkg
            }

            // Global class->package resolution (resolve duplicates deterministically)
            val allClassToPkgs = mutableMapOf<String, MutableSet<String>>()
            for ((key, pkg) in packages) {
                for (c in pkg.classes.keys) {
                    allClassToPkgs.getOrPut(c) { mutableSetOf() }.add(key)
                }
                for (e in pkg.enums.keys) {
                    // enums are also "types" in property signatures
                    allClassToPkgs.getOrPut(e) { mutableSetOf() }.add(key)
                }
            }

            fun pickPreferred(pkgs: Set<String>): String {
                // Prefer infra for Definitions/Import to match the modular spec split.
                if ("infra" in pkgs) return "infra"
                // Otherwise, arbitrary but stable order
                val order = listOf("bpmn", "bpmndi", "di", "dc")
                return order.firstOrNull { it in pkgs } ?: pkgs.first()
            }

            val classToPkgKey = allClassToPkgs.mapValues { (_, pkgs) -> pickPreferred(pkgs) }

            // Precompute subclass closure for fast subtype checks.
            val (closure, directSupers) = computeSubclassClosure(packages, classToPkgKey)

            val allDataTypeNames = packages.values.flatMap { it.dataTypeNames }.toSet()

            // Resolve EXTERNAL types that refer to classes/enums in other packages.
            // The per-package CmofParser only resolves types within its own package;
            // cross-package references (e.g. BPMNShape.bpmnElement → bpmn:BaseElement)
            // remain EXTERNAL until this global pass promotes them to CLASS or ENUM.
            val allClassNames = packages.values.flatMap { it.classes.keys }.toSet()
            val allEnumNames = packages.values.flatMap { it.enums.keys }.toSet()
            val resolvedPackages = packages.mapValues { (_, pkg) ->
                val resolvedClasses = pkg.classes.mapValues { (_, cls) ->
                    val resolvedProps = cls.properties.map { p ->
                        when {
                            p.typeKind == TypeKind.EXTERNAL && p.typeName in allClassNames -> p.copy(typeKind = TypeKind.CLASS)
                            p.typeKind == TypeKind.EXTERNAL && p.typeName in allEnumNames -> p.copy(typeKind = TypeKind.ENUM)
                            else -> p
                        }
                    }
                    cls.copy(properties = resolvedProps)
                }
                pkg.copy(classes = resolvedClasses)
            }

            return MetaModel(
                vf = vf,
                packages = resolvedPackages,
                classToPkgKey = classToPkgKey,
                subclassClosure = closure,
                directSupers = directSupers,
                xmlNsToPkgKey = XML_NS_TO_KEY,
                dataTypeNames = allDataTypeNames
            )
        }

        private fun resourceAsStream(path: String): InputStream =
            MetaModel::class.java.classLoader.getResourceAsStream(path)
                ?: error("Required resource not found on classpath: $path")

        private fun computeSubclassClosure(
            packages: Map<String, MetaPackage>,
            classToPkgKey: Map<String, String>
        ): Pair<Map<String, Set<String>>, Map<String, Set<String>>> {
            // Build edges: class -> direct superclasses
            val edges = mutableMapOf<String, Set<String>>()
            for ((pkgKey, pkg) in packages) {
                for ((_, cls) in pkg.classes) {
                    val supers = cls.superNames.filter { it.isNotBlank() }
                    edges[cls.name] = supers.toSet()
                }
            }

            // DFS memoization
            val memo = mutableMapOf<String, Set<String>>()

            fun dfs(c: String, visiting: MutableSet<String>): Set<String> {
                memo[c]?.let { return it }
                if (!visiting.add(c)) {
                    // Cycle guard; return empty set (should not happen in BPMN metamodel).
                    return emptySet()
                }
                val direct = edges[c].orEmpty()
                val all = mutableSetOf<String>()
                for (s in direct) {
                    all.add(s)
                    all.addAll(dfs(s, visiting))
                }
                visiting.remove(c)
                val res = all.toSet()
                memo[c] = res
                return res
            }

            for (c in edges.keys) {
                dfs(c, mutableSetOf())
            }

            return Pair(memo, edges)
        }
    }

    fun packageKeyForXmlNamespace(nsUri: String?): String? {
        if (nsUri == null) return null
        return xmlNsToPkgKey[nsUri]
    }

    fun classIri(pkgKey: String, className: String): IRI =
        vf.createIRI(packages[pkgKey]?.baseIri ?: error("Unknown package key: $pkgKey"), className)

    fun propertyIri(pkgKey: String, propName: String): IRI =
        vf.createIRI(packages[pkgKey]?.baseIri ?: error("Unknown package key: $pkgKey"), propName)

    fun resolvePackageForClass(className: String): String? = classToPkgKey[className]

    fun resolveClassIri(className: String): IRI {
        val pkgKey = resolvePackageForClass(className) ?: error("Unknown class: $className")
        return classIri(pkgKey, className)
    }

    fun findClass(pkgKey: String, className: String): MetaClass? =
        packages[pkgKey]?.classes?.get(className)

    fun isSubclassOf(sub: String, sup: String): Boolean {
        if (sub == sup) return true
        // MOF's root class, which the CMOF names as the type of a property that may point at
        // anything (Relationship.sources/targets). Every class is one.
        if (sup == MOF_ELEMENT) return true
        val supers = subclassClosure[sub] ?: return false
        return sup in supers
    }

    /**
     * The properties holding a relationship's two ends, for a class published as an
     * `arch:QualifiedRelationship`; null for any other class.
     *
     * The flows and associations name their ends `sourceRef` and `targetRef`. `Relationship` — BPMN's
     * link between arbitrary elements, which `bpmn/onto` also declares a qualified relationship — names
     * them `sources` and `targets`, and allows several of each.
     */
    fun relationshipEnds(className: String): Pair<String, String>? = when {
        REF_RELATIONSHIPS.any { isSubclassOf(className, it) } -> "sourceRef" to "targetRef"
        isSubclassOf(className, "Relationship") -> "sources" to "targets"
        else -> null
    }

    /**
     * Whether [className]'s [propName] is a reference the XML schema types `xsd:IDREF`, which
     * "can only reference an element within the same file" (BPMN 2.0.2 §15.3.2). The CMOF does not
     * say which references those are; the schema does, and these are all of them that the CMOF also
     * models as references. Every other reference is an `xsd:QName`, which can name an element of an
     * imported file.
     */
    fun isSameDocumentReference(className: String, propName: String): Boolean =
        SAME_DOCUMENT_REFERENCES.any { (owner, props) -> propName in props && isSubclassOf(className, owner) }

    /**
     * Find a property definition on the class or its supertypes. Returns null if unknown.
     * Walks the full cross-package superclass chain.
     */
    fun findProperty(pkgKey: String, className: String, propName: String): MetaProperty? {
        val cls = findClass(pkgKey, className) ?: return null
        cls.properties.firstOrNull { it.name == propName }?.let { return it }
        for (sup in cls.superNames) {
            val supPkg = resolvePackageForClass(sup) ?: pkgKey
            val found = findProperty(supPkg, sup, propName)
            if (found != null) return found
        }
        return null
    }

    /**
     * Check if [name] refers to a CMOF DataType (not a Class) in the given package.
     * DataType names are tracked by [CmofParser] from `cmof:DataType` declarations.
     */
    fun isDataType(pkgKey: String, name: String): Boolean {
        val pkg = packages[pkgKey] ?: return false
        pkg.classes[name] ?: return false
        return name in dataTypeNames
    }

    /**
     * Find a property on [className] (or supertypes) whose range type matches [typeName].
     * Used to resolve DataType child elements back to the owning property
     * (e.g. `<dc:Bounds>` inside `BPMNShape` → `Shape.bounds`).
     */
    fun findPropertyByType(pkgKey: String, className: String, typeName: String): MetaProperty? {
        val cls = findClass(pkgKey, className) ?: return null
        cls.properties.firstOrNull { it.typeName == typeName }?.let { return it }
        for (sup in cls.superNames) {
            val supPkg = resolvePackageForClass(sup) ?: pkgKey
            val found = findPropertyByType(supPkg, sup, typeName)
            if (found != null) return found
        }
        return null
    }

    /**
     * Resolve which package owns a property (walks up the superclass chain).
     * Returns the package key of the class that directly declares [propName],
     * so that property IRIs are minted in the correct namespace.
     */
    fun resolvePropertyPackage(pkgKey: String, className: String, propName: String): String? {
        val cls = findClass(pkgKey, className) ?: return null
        if (cls.properties.any { it.name == propName }) return pkgKey
        for (sup in cls.superNames) {
            val supPkg = resolvePackageForClass(sup) ?: pkgKey
            val found = resolvePropertyPackage(supPkg, sup, propName)
            if (found != null) return found
        }
        return null
    }

    /**
     * Find a containment (composite) property on [parentClass] (or its supertypes)
     * whose range is a supertype of [childClass].
     * Returns the closest match (minimal inheritance distance).
     * Walks the full superclass chain so inherited containments are found
     * (e.g. `Plane.planeElement` is found when the parent is `BPMNPlane`).
     */
    fun findContainmentProperty(parentPkg: String, parentClass: String, childClass: String): MetaProperty? {
        return findContainmentPropertyRecursive(parentPkg, parentClass, childClass, mutableSetOf())
    }

    private fun findContainmentPropertyRecursive(parentPkg: String, parentClass: String, childClass: String, visited: MutableSet<String>): MetaProperty? {
        if (!visited.add(parentClass)) return null
        val parent = findClass(parentPkg, parentClass) ?: return null
        val candidates = parent.properties
            .filter { it.isComposite && it.typeKind == TypeKind.CLASS }
            .filter { isSubclassOf(childClass, it.typeName) }

        if (candidates.isNotEmpty()) {
            return candidates.minWith(compareBy<MetaProperty>({ distance(childClass, it.typeName) }, { it.name }))
        }

        // Walk up superclass chain
        for (sup in parent.superNames) {
            val supPkg = resolvePackageForClass(sup) ?: parentPkg
            val found = findContainmentPropertyRecursive(supPkg, sup, childClass, visited)
            if (found != null) return found
        }
        return null
    }

    private fun distance(child: String, sup: String): Int {
        if (child == sup) return 0
        val visited = mutableSetOf<String>()
        var frontier = setOf(child)
        var d = 0
        while (frontier.isNotEmpty() && d < 100) {
            if (sup in frontier) return d
            val next = mutableSetOf<String>()
            for (c in frontier) {
                if (!visited.add(c)) continue
                val supers = directSupers[c].orEmpty()
                next.addAll(supers)
            }
            frontier = next
            d++
        }
        return 999
    }
}

data class CmofSource(val key: String, val baseIri: String, val resourcePath: String)

/**
 * Minimal CMOF (XMI) reader tailored for OMG's BPMN20/BPMNDI/DI/DC machine-readable metamodel files.
 *
 * It is not a full MOF implementation; it covers the patterns used by the BPMN CMOF distributions.
 *
 * Handles two forms of superclass declaration:
 *  - Attribute form: `superClass="Foo Bar"` (space-separated, same package)
 *  - Element form: `<superClass href="OtherPkg.cmof#Foo"/>` (cross-package)
 *
 * Tracks `cmof:DataType` names separately so [MetaModel] can distinguish DataTypes
 * (Bounds, Point, Font) from Classes during XML conversion.
 */
object CmofParser {
    private const val XMI_NS = "http://schema.omg.org/spec/XMI/2.1"
    private const val CMOF_NS = "http://schema.omg.org/spec/MOF/2.0/cmof.xml"

    private val KNOWN_PRIMITIVES = setOf("String", "Boolean", "Integer", "Real", "UnlimitedNatural", "Natural")

    fun parse(pkgKey: String, baseIri: String, input: InputStream): MetaPackage {
        val dbf = DocumentBuilderFactory.newInstance()
        dbf.isNamespaceAware = true
        val doc = dbf.newDocumentBuilder().parse(input)
        val root = doc.documentElement

        val pkgEl: Element = if (root.localName == "Package") {
            root
        } else {
            // xmi:XMI wrapper
            val nodes = root.getElementsByTagNameNS(CMOF_NS, "Package")
            if (nodes.length == 0) error("No cmof:Package found in CMOF document for package=$pkgKey")
            nodes.item(0) as Element
        }

        // Enumerations first (so properties can resolve to ENUM kind)
        val enums = mutableMapOf<String, MetaEnum>()
        val classes = mutableMapOf<String, MetaClass>()
        val dataTypeNames = mutableSetOf<String>()

        val ownedMembers = pkgEl.getElementsByTagName("ownedMember")
        for (i in 0 until ownedMembers.length) {
            val m = ownedMembers.item(i) as? Element ?: continue
            val xmiType = m.getAttributeNS(XMI_NS, "type")
            val name = m.getAttribute("name")

            if (xmiType == "cmof:Enumeration") {
                val lits = mutableListOf<String>()
                val literals = m.getElementsByTagName("ownedLiteral")
                for (j in 0 until literals.length) {
                    val lit = literals.item(j) as? Element ?: continue
                    val litName = lit.getAttribute("name")
                    if (litName.isNotBlank()) lits.add(litName)
                }
                enums[name] = MetaEnum(name, lits)
            }
        }

        // Classes and DataTypes
        for (i in 0 until ownedMembers.length) {
            val m = ownedMembers.item(i) as? Element ?: continue
            val xmiType = m.getAttributeNS(XMI_NS, "type")
            val name = m.getAttribute("name")
            val isAbstract = m.getAttribute("isAbstract") == "true"

            if (xmiType == "cmof:Class" || xmiType == "cmof:DataType") {
                if (xmiType == "cmof:DataType") dataTypeNames.add(name)
                // Superclass names — two forms in CMOF:
                //  1. Attribute: superClass="Foo Bar" (space-separated, same package)
                //  2. Child element: <superClass href="OtherPkg.cmof#Foo"/> (cross-package)
                // The href fragment is the target's xmi:id, which is not always its name:
                // Infrastructure.cmof's Definitions points at "Semantic.cmof#Core-Foundation-BaseElement",
                // the id from the specification's package path. Class names never contain '-', so
                // the name is what follows the last one.
                val superNamesFromAttr = m.getAttribute("superClass")
                    .trim()
                    .split(Regex("\\s+"))
                    .filter { it.isNotBlank() }

                // Also collect <superClass href="OtherPkg.cmof#ClassName"/> child elements
                val superNamesFromElements = mutableListOf<String>()
                val childNodes = m.childNodes
                for (ci in 0 until childNodes.length) {
                    val child = childNodes.item(ci) as? Element ?: continue
                    if (child.localName == "superClass" || child.tagName == "superClass") {
                        val href = child.getAttribute("href")
                        if (href.isNotBlank() && href.contains("#")) {
                            superNamesFromElements.add(href.substringAfterLast("#").substringAfterLast("-"))
                        }
                    }
                }

                val superNames = (superNamesFromAttr + superNamesFromElements).distinct()

                val props = mutableListOf<MetaProperty>()
                val ownedAttrs = m.getElementsByTagName("ownedAttribute")
                for (j in 0 until ownedAttrs.length) {
                    val oa = ownedAttrs.item(j) as? Element ?: continue
                    val propName = oa.getAttribute("name")
                    if (propName.isBlank()) continue

                    val lower = oa.getAttribute("lower").toIntOrNull() ?: 1
                    val upperRaw = oa.getAttribute("upper")
                    val upper = when {
                        upperRaw.isBlank() -> 1
                        upperRaw == "*" -> null
                        else -> upperRaw.toIntOrNull()
                    }

                    val isComposite = oa.getAttribute("isComposite") == "true"

                    val typeAttr = oa.getAttribute("type")
                    val (typeName, typeKind) = if (typeAttr.isNotBlank()) {
                        if (typeAttr in KNOWN_PRIMITIVES) {
                            Pair(typeAttr, TypeKind.PRIMITIVE)
                        } else {
                            Pair(typeAttr, TypeKind.CLASS)
                        }
                    } else {
                        // nested <type href="...#String" />
                        val typeEls = oa.getElementsByTagName("type")
                        if (typeEls.length > 0) {
                            val tEl = typeEls.item(0) as Element
                            val href = tEl.getAttribute("href")
                            if (href.isNotBlank() && href.contains("#")) {
                                val frag = href.substringAfterLast("#")
                                if (frag in KNOWN_PRIMITIVES) Pair(frag, TypeKind.PRIMITIVE)
                                else Pair(frag, TypeKind.EXTERNAL)
                            } else {
                                Pair("Any", TypeKind.EXTERNAL)
                            }
                        } else {
                            Pair("Any", TypeKind.EXTERNAL)
                        }
                    }

                    val resolvedKind = when {
                        typeKind == TypeKind.CLASS && enums.containsKey(typeName) -> TypeKind.ENUM
                        else -> typeKind
                    }

                    props.add(
                        MetaProperty(
                            name = propName,
                            typeName = typeName,
                            typeKind = resolvedKind,
                            lower = lower,
                            upper = upper,
                            isComposite = isComposite
                        )
                    )
                }

                classes[name] = MetaClass(name, superNames, isAbstract, props)
            }
        }

                // Resolve "EXTERNAL" types that refer to known classes/enums within this package.
                // Cross-package externals are resolved later in MetaModel.loadDefault().
        val resolvedClasses = classes.mapValues { (_, cls) ->
            val resolvedProps = cls.properties.map { p ->
                if (p.typeKind == TypeKind.EXTERNAL && classes.containsKey(p.typeName)) {
                    p.copy(typeKind = TypeKind.CLASS)
                } else if (p.typeKind == TypeKind.EXTERNAL && enums.containsKey(p.typeName)) {
                    p.copy(typeKind = TypeKind.ENUM)
                } else {
                    p
                }
            }
            cls.copy(properties = resolvedProps)
        }

        return MetaPackage(
            key = pkgKey,
            baseIri = baseIri,
            classes = resolvedClasses,
            enums = enums,
            dataTypeNames = dataTypeNames
        )
    }
}
