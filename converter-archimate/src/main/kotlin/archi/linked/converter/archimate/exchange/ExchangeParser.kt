package archi.linked.converter.archimate.exchange

import java.io.InputStream
import java.text.Normalizer
import javax.xml.namespace.QName
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLEventReader
import javax.xml.stream.events.EndElement
import javax.xml.stream.events.StartElement
import javax.xml.stream.events.XMLEvent

/**
 * Parses an ArchiMate Model Exchange Format XML file into an [ExchangeModel].
 *
 * Two-pass strategy:
 *   Pass 1 ([parsePropertyDefinitions]): builds a map of propertyDefinition id -> name, and notes
 *          which definitions are a `currency`.
 *          Required because <propertyDefinitions> appears AFTER <elements> in the Exchange
 *          XML, so a single-pass stream would not have key names when parsing properties.
 *   Pass 2 ([parseModel]): parses elements, relationships, and views using the resolved map
 *          to look up property keys from their propertyDefinitionRef.
 */
object ExchangeParser {

    private const val XSI_NS = "http://www.w3.org/2001/XMLSchema-instance"
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"

    /** How ArchiMate 2.1 marks a view node that is a visual group: `type="group"`, exactly so. */
    private const val GROUP_MARK = "group"

    /**
     * What the element holding the folder tree is called, in either version of the format.
     *
     * 3.x calls it `organizations`; ArchiMate 2.1 calls it `organization`. Both spellings must be
     * recognised for the same reason [refAttr] accepts both attribute spellings — the canonical
     * ArchiSurance model is a 2.1 document, and a document whose folder tree is not recognised is
     * indistinguishable from one that has no folders.
     */
    private val ORGANIZATION_ELEMENTS = setOf("organizations", "organization")

    /**
     * Matches each run of characters that becomes one hyphen in a folder's path. The path is the end of the folder's
     * IRI and its `skos:notation`.
     *
     * The letters and digits of every script stay, and so do the marks that belong to a letter, such as an accent.
     * If only the letters a to z stayed, *Métier* would be `m-tier`, and all folders side by side with Greek names
     * would have the same path and become one folder. A mark after a replaced character goes with it.
     *
     * la-gram names the folders of an Exchange file by the same rule, so that importing a file and converting it give
     * a folder the same IRI. A change here needs the same change there.
     */
    private val NOT_IN_FOLDER_PATH = Regex("""(?:[^\p{L}\p{Mn}\p{Mc}\p{N}]\p{M}*)+""")

    /**
     * Matches the variation selectors: invisible characters that choose between two drawings of the character before
     * them. An IRI cannot have those from U+E0100 on (RFC 3987).
     */
    private val VARIATION_SELECTORS = Regex("""[\x{FE00}-\x{FE0F}\x{E0100}-\x{E01EF}]""")

    private enum class Section { NONE, ELEMENTS, RELATIONSHIPS, VIEWS }

    fun parse(input: InputStream, includeViews: Boolean = false): ExchangeModel {
        val bytes = input.readBytes()
        val propDefNames = parsePropertyDefinitions(bytes.inputStream())
        val model = parseModel(bytes.inputStream(), includeViews, propDefNames)
        val own = parseModelOwn(bytes.inputStream(), propDefNames)
        val (folders, folderTree) = parseFolders(bytes.inputStream())
        return model.copy(
            folders = folders,
            folderTree = folderTree,
            // Where `<model>` has no `<name>` of its own, the name read before stays.
            names = own.names.ifEmpty { listOfNotNull(model.name) },
            documentations = own.documentations,
            properties = own.properties,
        )
    }

    /**
     * Texts of one kind, one a language: the first with text in each language, in the file's order. A text with
     * no `xml:lang` counts as a language of its own; one that says nothing is none.
     *
     * A file may give a name once for each language. Keeping the last of them, as the parser did, kept one
     * language and dropped the others without a word.
     */
    private class LangTexts {
        private val seen = HashSet<String>()
        val texts = mutableListOf<LangString>()
        fun add(text: LangString) {
            if (text.value.isEmpty() || !seen.add(text.lang?.lowercase() ?: "")) return
            texts.add(text)
        }
    }

    private class ModelOwn(val names: List<LangString>, val documentations: List<LangString>, val properties: List<ExchangePropertyValue>)

    /**
     * What `<model>` says of itself: the `<name>`s, the `<documentation>`s and the `<properties>` that are its
     * own children. Read by depth, in a pass of its own: [parseModel] takes the first `<name>` it meets outside
     * the three sections, which is the model's only where the model has one.
     */
    private fun parseModelOwn(input: InputStream, propDefNames: PropertyDefinitions): ModelOwn {
        val factory = XMLInputFactory.newInstance().applySecureDefaults()
        val reader = factory.createXMLEventReader(input)
        val names = LangTexts()
        val documentations = LangTexts()
        val properties = mutableListOf<ExchangePropertyValue>()
        var depth = 0
        var inOwnProperties = false
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    depth++
                    val local = s.name.localPart
                    // Each reader below reads to its element's end, so the depth is taken back here.
                    when {
                        depth == 2 && local == "name" -> { names.add(parseLangString(reader, s, local)); depth-- }
                        depth == 2 && local == "documentation" -> { documentations.add(parseLangString(reader, s, local)); depth-- }
                        depth == 2 && local == "properties" -> inOwnProperties = true
                        depth == 3 && inOwnProperties && local == "property" -> {
                            properties.add(parseProperty(reader, s, propDefNames))
                            depth--
                        }
                    }
                }
                ev.isEndElement -> {
                    if (depth == 2) inOwnProperties = false
                    depth--
                }
            }
        }
        return ModelOwn(names.texts, documentations.texts, properties)
    }

    /**
     * The folder tree of `<organizations>` (`<organization>` in 2.1), and each member's folder path by label.
     *
     * An item that names something (`identifierRef`) lists it in the folder it is in, and holds nothing itself:
     * what is inside it — some tools list an element's parts under it — is read as listed beside it, to any
     * depth: an item that names something in that folder too, a folder a folder of it, as la-gram's import
     * reads them. At the top, where such an item is in no folder, neither is what it names nor what the items
     * under it name. Any other item is a folder, named by its first `<label>` that says
     * something, each of its other labels another name of it, the first in each language. One no label of which
     * says something — some tools write their folders so, every label empty — is a folder with no name: what it
     * holds stays in it, and its part of the path is its place among the folders with no name beside it,
     * `untitled`, then `untitled-2`, as la-gram's import names it.
     *
     * Read without looking ahead: an item's labels come before its items, so a folder's name is known when its
     * first item starts. Looking ahead for a label took the next `<item>` with it where there was none, and the
     * folders after such an item left their parent.
     */
    private fun parseFolders(input: InputStream): Pair<Map<String, String>, List<ExchangeFolder>> {
        val factory = XMLInputFactory.newInstance().applySecureDefaults()
        val reader = factory.createXMLEventReader(input)
        val result = mutableMapOf<String, String>()
        var inOrganizations = false
        // Each `<item>` open: a folder being read, else one that names something (null), which holds nothing:
        // what is inside it belongs to the folder around it.
        val open = ArrayDeque<OpenFolder?>()
        val roots = mutableListOf<ExchangeFolder>()
        // How many folders with no name the top has had so far.
        var untitledAtTop = 0
        /** The folders open, outermost first, each with its part of the path settled. */
        fun folders(): List<OpenFolder> = open.filterNotNull()
        /** A folder's part of the path: its name's, else, the first time it is asked, its place among the folders with no name beside it. */
        fun settle(folder: OpenFolder, parent: OpenFolder?) {
            if (folder.segment != null) return
            val name = folder.names.texts.firstOrNull()?.value
            folder.segment = if (name != null) name.slugify() else untitled(if (parent != null) ++parent.untitled else ++untitledAtTop)
        }

        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        // `organizations` in 3.x, `organization` in 2.1. The same version rename
                        // that moved the reference attributes — see [refAttr] — and the same silent
                        // failure: matching only the plural left `inOrganizations` false for a 2.1
                        // document, so every `<item>` below was skipped and the model produced no
                        // folders whatsoever. The ArchiSurance model The Open Group publishes has a
                        // 317-item organization tree and yielded none of it.
                        in ORGANIZATION_ELEMENTS -> inOrganizations = true
                        "item" -> if (inOrganizations) {
                            // The folder it is in: the nearest around it, past each item that names something.
                            // It has its name by now: its labels come before its items.
                            val parents = folders()
                            val within = parents.lastOrNull()
                            if (within != null) settle(within, parents.getOrNull(parents.size - 2))
                            val ref = refAttr(s, "identifierRef")
                            if (ref != null) {
                                if (within != null) {
                                    within.members.add(ref)
                                    result[ref] = parents.joinToString("/") { it.names.texts.firstOrNull()?.value ?: "" }
                                }
                                open.addLast(null)
                            } else {
                                open.addLast(OpenFolder(attr(s, "identifier")?.trim()?.takeIf { it.isNotEmpty() }))
                            }
                        }
                        // A label of the folder open here: its name, or another name of it, in its language. One
                        // that says nothing is none.
                        "label" -> if (inOrganizations) {
                            val text = parseLangString(reader, s, "label")
                            open.lastOrNull()?.takeIf { it.segment == null || it.named }?.names?.add(text)
                        }
                    }
                }
                ev.isEndElement -> {
                    val e = ev.asEndElement()
                    when (e.name.localPart) {
                        in ORGANIZATION_ELEMENTS -> inOrganizations = false
                        "item" -> if (inOrganizations && open.isNotEmpty()) {
                            val folder = open.removeLast() ?: continue
                            val parents = folders()
                            settle(folder, parents.lastOrNull())
                            val name = folder.names.texts.firstOrNull()
                            val built = ExchangeFolder(
                                id = (parents.map { it.segment!! } + folder.segment!!).joinToString("--"),
                                name = name?.value ?: "",
                                children = folder.children,
                                memberRefs = folder.members,
                                nameLang = name?.lang,
                                otherNames = folder.names.texts.drop(1),
                                identifier = folder.identifier,
                            )
                            if (parents.isEmpty()) roots.add(built) else parents.last().children.add(built)
                        }
                    }
                }
            }
        }
        return result to roots
    }

    /**
     * A folder being read: its labels that say something, one a language, the first naming it; its identifier;
     * what it holds so far; its part of the path, once settled; and how many folders with no name it holds.
     */
    private class OpenFolder(val identifier: String? = null) {
        val children = mutableListOf<ExchangeFolder>()
        val members = mutableListOf<String>()
        val names = LangTexts()
        var segment: String? = null
        var untitled = 0
        /** Whether a label named it before its part of the path was settled. */
        val named: Boolean get() = names.texts.isNotEmpty()
    }

    /** The part of the path of the [n]th folder with no name beside others: `untitled`, `untitled-2`. */
    private fun untitled(n: Int): String = if (n == 1) "untitled" else "untitled-$n"

    private fun String.slugify(): String =
        replace(VARIATION_SELECTORS, "")
            // Write Σ as σ first. In lower case it would be ς at the end of a word, and la-gram, which runs on
            // JavaScript, does not always agree with Java on where a word ends.
            .replace('Σ', 'σ').lowercase().replace(NOT_IN_FOLDER_PATH, "-").trim('-')
            // Write é as one character, even if the file has it as an e with an accent after it.
            .let { Normalizer.normalize(it, Normalizer.Form.NFC) }

    /**
     * What a property needs of the property definitions: each one's name, by its identifier, and which
     * are a `currency` — a value of one written as a `unit` and a `value` field is an amount in that
     * currency ([parseProperty]).
     */
    private class PropertyDefinitions(val names: Map<String, String>, val currencies: Set<String>)

    private fun parsePropertyDefinitions(input: InputStream): PropertyDefinitions {
        val factory = XMLInputFactory.newInstance().applySecureDefaults()
        val reader = factory.createXMLEventReader(input)
        val map = mutableMapOf<String, String>()
        val currencies = mutableSetOf<String>()
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            if (ev.isStartElement && ev.asStartElement().name.localPart == "propertyDefinition") {
                val start = ev.asStartElement()
                val id = attr(start, "identifier") ?: attr(start, "id")
                if (id != null) {
                    if (attr(start, "type") == "currency") currencies.add(id)
                    val name = parsePropertyDefinitionName(reader)
                    if (name != null) map[id] = name
                }
            }
        }
        return PropertyDefinitions(map, currencies)
    }

    private fun parseModel(input: InputStream, includeViews: Boolean, propDefNames: PropertyDefinitions): ExchangeModel {
        val factory = XMLInputFactory.newInstance().applySecureDefaults()
        val reader = factory.createXMLEventReader(input)

        var section = Section.NONE
        var modelId: String? = null
        var modelName: LangString? = null

        val elements = mutableListOf<ExchangeElement>()
        val relationships = mutableListOf<ExchangeRelationship>()
        val views = mutableListOf<ExchangeView>()

        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val start = ev.asStartElement()
                    when (start.name.localPart) {
                        "model" -> {
                            modelId = attr(start, "identifier") ?: attr(start, "id")
                        }

                        "elements" -> section = Section.ELEMENTS
                        "relationships" -> section = Section.RELATIONSHIPS

                        "views", "diagrams" -> section = if (includeViews) Section.VIEWS else Section.NONE

                        "name", "label" -> {
                            if (section == Section.NONE && modelName == null) {
                                modelName = parseLangString(reader, start, start.name.localPart)
                            }
                        }

                        "element" -> {
                            if (section == Section.ELEMENTS) {
                                elements.add(parseElement(reader, start, propDefNames))
                            }
                        }

                        "relationship" -> {
                            if (section == Section.RELATIONSHIPS) {
                                relationships.add(parseRelationship(reader, start, propDefNames))
                            }
                        }

                        "view", "diagram" -> {
                            if (section == Section.VIEWS && includeViews) {
                                views.add(parseView(reader, start, propDefNames))
                            }
                        }
                    }
                }

                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    when (end.name.localPart) {
                        "elements", "relationships", "views", "diagrams" -> section = Section.NONE
                    }
                }
            }
        }

        return ExchangeModel(
            modelId = modelId,
            name = modelName,
            elements = elements,
            relationships = relationships,
            views = views
        )
    }

    private fun parseElement(reader: XMLEventReader, start: StartElement, propDefNames: PropertyDefinitions): ExchangeElement {
        val id = requireAttr(start, "identifier", fallback = "id")
        val type = xsiTypeLocal(start)

        val names = LangTexts()
        val documentations = LangTexts()
        val properties = mutableListOf<ExchangePropertyValue>()

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "name", "label" -> names.add(parseLangString(reader, s, s.name.localPart))
                        "documentation" -> documentations.add(parseLangString(reader, s, "documentation"))
                        "property" -> properties.add(parseProperty(reader, s, propDefNames))
                    }
                }

                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == "element") break@loop
                }
            }
        }

        return ExchangeElement(
            id = id,
            type = type,
            name = names.texts.firstOrNull(),
            documentation = documentations.texts.firstOrNull(),
            properties = properties,
            names = names.texts,
            documentations = documentations.texts,
        )
    }

    private fun parseRelationship(reader: XMLEventReader, start: StartElement, propDefNames: PropertyDefinitions): ExchangeRelationship {
        val id = requireAttr(start, "identifier", fallback = "id")
        val type = xsiTypeLocal(start)

        val source = refAttr(start, "source", "sourceRef", "sourceElementRef")
            ?: error("Relationship $id is missing source attribute (source|sourceRef|sourceElementRef)")
        val target = refAttr(start, "target", "targetRef", "targetElementRef")
            ?: error("Relationship $id is missing target attribute (target|targetRef|targetElementRef)")

        // Relationship-specific attributes
        val accessType = attr(start, "accessType")
        val modifier = attr(start, "modifier")

        val names = LangTexts()
        val documentations = LangTexts()
        val properties = mutableListOf<ExchangePropertyValue>()

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "name", "label" -> names.add(parseLangString(reader, s, s.name.localPart))
                        "documentation" -> documentations.add(parseLangString(reader, s, "documentation"))
                        "property" -> properties.add(parseProperty(reader, s, propDefNames))
                    }
                }

                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == "relationship") break@loop
                }
            }
        }

        return ExchangeRelationship(
            id = id,
            type = type,
            source = source,
            target = target,
            name = names.texts.firstOrNull(),
            documentation = documentations.texts.firstOrNull(),
            properties = properties,
            accessType = accessType,
            modifier = modifier,
            names = names.texts,
            documentations = documentations.texts,
        )
    }

    private fun parseView(reader: XMLEventReader, start: StartElement, propDefNames: PropertyDefinitions): ExchangeView {
        val id = requireAttr(start, "identifier", fallback = "id")
        val type = xsiTypeLocal(start)

        val names = LangTexts()
        val documentations = LangTexts()
        val properties = mutableListOf<ExchangePropertyValue>()
        val nodes = mutableListOf<ExchangeViewNode>()
        val connections = mutableListOf<ExchangeViewConnection>()

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "name", "label" -> names.add(parseLangString(reader, s, s.name.localPart))
                        "documentation" -> documentations.add(parseLangString(reader, s, "documentation"))
                        "property" -> properties.add(parseProperty(reader, s, propDefNames))
                        "node", "element" -> {
                            val parsedNodes = parseViewNodeRecursive(reader, s)
                            nodes.addAll(parsedNodes)
                        }
                        "connection", "relationship" -> connections.add(parseViewConnection(reader, s))
                    }
                }

                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == start.name.localPart) break@loop
                }
            }
        }

        return ExchangeView(
            id = id,
            type = type,
            name = names.texts.firstOrNull(),
            documentation = documentations.texts.firstOrNull(),
            properties = properties,
            nodes = nodes,
            connections = connections,
            viewpoint = attr(start, "viewpoint"),
            names = names.texts,
            documentations = documentations.texts,
        )
    }

    /**
     * A view node and, after it, every node nested in it, each knowing the node it is nested in
     * ([ExchangeViewNode.parentId]). The exchange format nests a node as a child `<node>` of its
     * container; its bounds stay in the view's coordinates.
     *
     * What the node is ([ExchangeViewNode.type]) is its `xsi:type` where it says one, as a 3.x file
     * does: `Element`, `Container` (a visual group) or `Label` (a note, or a reference to another
     * view). A node that says none is read as ArchiMate 2.1 (`archimate_v2p1.xsd`) writes one — see
     * [nodeKind].
     *
     * Its fill colour is its `<style>`'s. Some tools write a 2.1 file's straight in the node, a
     * `<fillColor>` with no `<style>` around it, which the 2.1 schema has no place for: read as the
     * node's fill where its `<style>` gives none, the first where it has several.
     */
    private fun parseViewNodeRecursive(reader: XMLEventReader, start: StartElement, parentId: String? = null): List<ExchangeViewNode> {
        val result = mutableListOf<ExchangeViewNode>()
        
        val id = requireAttr(start, "identifier", fallback = "id")
        val elementRef = refAttr(start, "elementRef", "element", "ref")
        val saidType = xsiTypeLocal(start)
        // ArchiMate 2.1's mark of a group, `type="group"`: a plain attribute, where 3.x writes an xsi:type.
        val markedType = attr(start, "type")
        var ownFill: String? = null
        var label: LangString? = null
        var viewRef: String? = null
        var x: Int? = attr(start, "x")?.toIntOrNull()
        var y: Int? = attr(start, "y")?.toIntOrNull()
        var w: Int? = attr(start, "w")?.toIntOrNull()
        var h: Int? = attr(start, "h")?.toIntOrNull()
        var style: ExchangeStyle? = null

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "bounds" -> {
                            x = x ?: attr(s, "x")?.toIntOrNull()
                            y = y ?: attr(s, "y")?.toIntOrNull()
                            w = w ?: attr(s, "width")?.toIntOrNull()
                            h = h ?: attr(s, "height")?.toIntOrNull()
                            skipToEnd(reader, "bounds")
                        }
                        // A group's name, a note's text: its first label with text. Nested nodes read their own.
                        "label" -> parseLangString(reader, s, "label").let { if (label == null && it.value.isNotEmpty()) label = it }
                        "style" -> style = parseStyle(reader, s)
                        // A fill colour straight in the node: a `<style>`'s own is read by parseStyle.
                        "fillColor" -> ownFill = ownFill ?: cssColour(attr(s, "r"), attr(s, "g"), attr(s, "b"), attr(s, "a"))
                        // The view the node opens, when it is a reference to another view.
                        "viewRef" -> viewRef = viewRef ?: attr(s, "ref")
                        "node" -> {
                            // Recursively parse nested nodes, which are nested in this one
                            val nestedNodes = parseViewNodeRecursive(reader, s, parentId = id)
                            result.addAll(nestedNodes)
                        }
                    }
                }
                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == start.name.localPart) break@loop
                }
            }
        }
        val look = when {
            ownFill == null || style?.fillColor != null -> style
            else -> style?.copy(fillColor = ownFill) ?: ExchangeStyle(fillColor = ownFill)
        }

        // Add the main node first
        result.add(
            0,
            ExchangeViewNode(
                id = id, elementRef = elementRef, x = x, y = y, w = w, h = h, style = look, parentId = parentId,
                type = nodeKind(saidType, markedType, namesElement = elementRef != null, holdsNodes = result.isNotEmpty()),
                label = label, viewRef = viewRef,
            ),
        )
        return result
    }

    /**
     * What a view node is: its `xsi:type` where it says one, as a 3.x file does.
     *
     * A node that says none is read as ArchiMate 2.1 writes one, which has no `xsi:type` on a node. One
     * that names an element is that element's (`Element`). Of the others, a group (`Container`) is
     * marked one — `type="group"`, a plain attribute — or holds nodes, as only a group or an element's
     * node does; any other is a note (`Label`), its label its text.
     *
     * Before, such a node kept no type at all, and one that names no element was emitted as a plain
     * `arch-vis:Node`: a 2.1 view's groups and notes were drawn by no reader, where a 3.x file's are
     * a ContainerNode and a LabelNode.
     *
     * A plain `type` that is not the 2.1 mark is kept as it is said, on a node that says no `xsi:type`:
     * nothing tells what such a node is, and it stays a plain Node unless it names an element.
     */
    internal fun nodeKind(saidType: String?, markedType: String?, namesElement: Boolean, holdsNodes: Boolean): String? {
        val said = saidType ?: markedType
        return when {
            said != null && said != GROUP_MARK -> said
            namesElement -> "Element"
            said == GROUP_MARK || holdsNodes -> "Container"
            else -> "Label"
        }
    }

    private fun parseViewNode(reader: XMLEventReader, start: StartElement): ExchangeViewNode {
        val id = requireAttr(start, "identifier", fallback = "id")
        val elementRef = refAttr(start, "elementRef", "element", "ref")
        // Bounds may be inline attributes (Open Exchange) or a <bounds> child element (ArchiMate Exchange)
        var x: Int? = attr(start, "x")?.toIntOrNull()
        var y: Int? = attr(start, "y")?.toIntOrNull()
        var w: Int? = attr(start, "w")?.toIntOrNull()
        var h: Int? = attr(start, "h")?.toIntOrNull()
        var style: ExchangeStyle? = null
        val childNodes = mutableListOf<ExchangeViewNode>()

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "bounds" -> {
                            x = x ?: attr(s, "x")?.toIntOrNull()
                            y = y ?: attr(s, "y")?.toIntOrNull()
                            w = w ?: attr(s, "width")?.toIntOrNull()
                            h = h ?: attr(s, "height")?.toIntOrNull()
                            skipToEnd(reader, "bounds")
                        }
                        "style" -> style = parseStyle(reader, s)
                        "node" -> {
                            // Parse nested nodes recursively
                            val childNode = parseViewNode(reader, s)
                            childNodes.add(childNode)
                        }
                    }
                }
                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == start.name.localPart) break@loop
                }
            }
        }

        return ExchangeViewNode(id = id, elementRef = elementRef, x = x, y = y, w = w, h = h, style = style)
    }

    private fun parseViewConnection(reader: XMLEventReader, start: StartElement): ExchangeViewConnection {
        val id = requireAttr(start, "identifier", fallback = "id")
        val relationshipRef = refAttr(start, "relationshipRef", "relationship", "ref")
        val sourceNodeRef = refAttr(start, "source", "sourceRef")
        val targetNodeRef = refAttr(start, "target", "targetRef")
        val bendpoints = mutableListOf<Pair<Int, Int>>()
        var style: ExchangeStyle? = null
        var label: LangString? = null
        var sourceAttachment: Pair<Int, Int>? = null
        var targetAttachment: Pair<Int, Int>? = null
        fun point(s: StartElement): Pair<Int, Int>? {
            val px = attr(s, "x")?.toIntOrNull()
            val py = attr(s, "y")?.toIntOrNull()
            return if (px != null && py != null) px to py else null
        }

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "bendpoint" -> point(s)?.let { bendpoints.add(it) }
                        "style" -> style = parseStyle(reader, s)
                        // What the line says: its first label with text.
                        "label" -> parseLangString(reader, s, "label").let { if (label == null && it.value.isNotEmpty()) label = it }
                        // Its ends, where the file gives them: the first of each.
                        "sourceAttachment" -> sourceAttachment = sourceAttachment ?: point(s)
                        "targetAttachment" -> targetAttachment = targetAttachment ?: point(s)
                    }
                }
                ev.isEndElement -> {
                    if (ev.asEndElement().name.localPart == start.name.localPart) break@loop
                }
            }
        }

        return ExchangeViewConnection(
            id = id,
            relationshipRef = relationshipRef,
            sourceNodeRef = sourceNodeRef,
            targetNodeRef = targetNodeRef,
            bendpoints = bendpoints,
            style = style,
            label = label,
            sourceAttachment = sourceAttachment,
            targetAttachment = targetAttachment,
        )
    }

    private fun parseStyle(reader: XMLEventReader, start: StartElement): ExchangeStyle {
        var fillColor: String? = null
        var lineColor: String? = null
        var fontName: String? = null
        var fontSize: Int? = null
        var fontColor: String? = null
        var fontStyle: String? = null
        val lineWidth = attr(start, "lineWidth")?.trim()?.toIntOrNull()?.takeIf { it >= 1 }
        fun rgba(s: StartElement): String? = cssColour(attr(s, "r"), attr(s, "g"), attr(s, "b"), attr(s, "a"))
        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "fillColor" -> fillColor = rgba(s)
                        "lineColor" -> lineColor = rgba(s)
                        "font" -> {
                            fontName = attr(s, "name")
                            fontSize = attr(s, "size")?.toIntOrNull()
                            fontStyle = fontStyleOf(attr(s, "style"))
                        }
                        "color" -> fontColor = rgba(s)
                    }
                }
                ev.isEndElement -> {
                    if (ev.asEndElement().name.localPart == "style") break@loop
                }
            }
        }
        return ExchangeStyle(fillColor, lineColor, fontName, fontSize, fontColor, lineWidth, fontStyle)
    }

    /**
     * An exchange colour as CSS has it, as core-vis 0.7 says a colour is: `#rrggbb`, or `#rrggbbaa`
     * when its alpha — the format's percentage, 0 transparent to 100 opaque, opaque when absent — says
     * it is not opaque. Before, the alpha was written as it is (`rgba(r,g,b,100)`, `255` when absent),
     * which CSS reads as opaque whatever it is. Null for a colour missing a channel or out of range.
     */
    internal fun cssColour(r: String?, g: String?, b: String?, a: String?): String? {
        val rgb = listOf(r, g, b).map { it?.trim()?.toIntOrNull()?.takeIf { v -> v in 0..255 } ?: return null }
        val alpha = a?.trim()?.toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 100.0
        val hex = rgb.joinToString("", "#") { "%02x".format(it) }
        return if (alpha >= 100.0) hex else hex + "%02x".format(Math.round(alpha / 100.0 * 255).toInt())
    }

    /** A font's `style` — the format's list of plain, bold, italic, underline — as core-vis's fontStyle. */
    internal fun fontStyleOf(style: String?): String? {
        val words = style?.lowercase()?.split(Regex("\\s+"))?.toSet() ?: return null
        return listOf("bold", "italic", "underline").filter { it in words }.joinToString(" ").ifEmpty { null }
    }

    /**
     * A property with each `<value>` it has that says something, once: a text in each language, or texts
     * that are no translations. The last names the property's pair, as it did when it was the only one
     * kept, and one that says the same text in the same language as one before it is left out.
     *
     * A value may be written as fields. The `unit` and the `value` field of a value whose definition is a
     * `currency` are an amount in that currency, which has no language. Any other fields — a structure's
     * — have no text of their own: as one, their texts in the file's order with `, ` between them,
     * whatever the file's layout puts there.
     *
     * With no `<value>` at all the value is the `value` attribute, else the text written straight in
     * `<property>`, as some tools write one.
     */
    private fun parseProperty(reader: XMLEventReader, start: StartElement, propDefNames: PropertyDefinitions): ExchangePropertyValue {
        val propertyDefinitionRef = refAttr(start, "propertyDefinitionRef", "propertyDefinition", "propertyDefinitionId")
        val key = attr(start, "key") ?: attr(start, "name")
            ?: propertyDefinitionRef?.let { propDefNames.names[it] }
        val isCurrency = propertyDefinitionRef != null && propertyDefinitionRef in propDefNames.currencies
        val attribute: String? = attr(start, "value")
        var own: String? = null
        var hasValues = false
        val said = mutableListOf<ExchangeValue>()
        val seen = HashSet<List<String>>()

        val startLocal = start.name.localPart

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    if (s.name.localPart == "value") {
                        hasValues = true
                        val language = s.getAttributeByName(QName(XML_NS, "lang"))?.value?.trimOrNull()
                        val read = readValue(reader)
                        val amount = if (isCurrency) amountOf(read.fields) else null
                        val text = when {
                            amount != null -> amount.first
                            read.fields.isNotEmpty() -> read.fields.map { it.second }.filter { it.isNotEmpty() }.joinToString(", ")
                            else -> read.text
                        }.trimOrNull() ?: continue@loop
                        val lang = if (amount != null) null else language
                        if (seen.add(listOf(text, lang?.lowercase() ?: "", amount?.second ?: ""))) {
                            said.add(ExchangeValue(text, lang, amount?.second))
                        }
                    }
                }

                ev.isCharacters -> {
                    // Some tools put the value as text directly inside <property>...</property>
                    if (own == null) {
                        val txt = ev.asCharacters().data
                        if (!txt.isNullOrBlank()) own = txt.trim()
                    }
                }

                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == startLocal) break@loop
                }
            }
        }

        val last = said.lastOrNull() ?: (attribute ?: own)?.takeUnless { hasValues }?.let { ExchangeValue(it) }
        return ExchangePropertyValue(
            propertyDefinitionRef = propertyDefinitionRef,
            key = key,
            value = last?.value,
            lang = last?.lang,
            currency = last?.currency,
            values = if (said.size > 1) said else emptyList(),
        )
    }

    /** What a `<value>` holds: all its text, and each `<field fieldRef>` that is its child with that field's text, trimmed. */
    private class ValueRead(val text: String, val fields: List<Pair<String, String>>)

    /** Reads a `<value>` to its end. */
    private fun readValue(reader: XMLEventReader): ValueRead {
        val text = StringBuilder()
        val fields = mutableListOf<Pair<String, String>>()
        var depth = 0
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    val field = if (depth == 0 && s.name.localPart == "field") attr(s, "fieldRef") else null
                    if (field != null) {
                        val said = readSimpleText(reader, "field")
                        text.append(said)
                        fields.add(field to said.trim())
                    } else {
                        depth++
                    }
                }
                ev.isCharacters -> text.append(ev.asCharacters().data)
                ev.isEndElement -> if (depth == 0) break else depth--
            }
        }
        return ValueRead(text.toString(), fields)
    }

    /**
     * A value's fields as an amount and its currency: a `value` and a `unit` field that each say
     * something, and no other. Any other fields are not an amount.
     */
    private fun amountOf(fields: List<Pair<String, String>>): Pair<String, String>? {
        if (fields.size != 2) return null
        val currency = fields.firstOrNull { it.first == "unit" }?.second?.trimOrNull() ?: return null
        val amount = fields.firstOrNull { it.first == "value" }?.second?.trimOrNull() ?: return null
        return amount to currency
    }

    private fun parsePropertyDefinitionName(reader: XMLEventReader): String? {
        var name: String? = null
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    if (s.name.localPart == "name") name = readSimpleText(reader, "name").trimOrNull()
                }
                ev.isEndElement -> {
                    if (ev.asEndElement().name.localPart == "propertyDefinition") break
                }
            }
        }
        return name
    }

    private fun parseLangString(reader: XMLEventReader, start: StartElement, elementLocalName: String): LangString {
        val lang = start.getAttributeByName(QName(XML_NS, "lang"))?.value
        val text = readSimpleText(reader, elementLocalName)
        return LangString(text.trim(), lang?.trimOrNull())
    }

    private fun readSimpleText(reader: XMLEventReader, endLocalName: String): String {
        val sb = StringBuilder()
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isCharacters -> sb.append(ev.asCharacters().data)
                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == endLocalName) break
                }
                ev.isStartElement -> {
                    // ignore nested markup, but do not skip its end (we let the loop consume events)
                }
            }
        }
        return sb.toString()
    }

    private fun skipToEnd(reader: XMLEventReader, endLocalName: String) {
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            if (ev.isEndElement) {
                val end = ev.asEndElement()
                if (end.name.localPart == endLocalName) return
            }
        }
    }

    private fun XMLInputFactory.applySecureDefaults(): XMLInputFactory {
        // Prevent XXE / external entity expansion. Not all implementations support all properties.
        runCatching { setProperty(XMLInputFactory.SUPPORT_DTD, false) }
        runCatching { setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false) }
        runCatching { setProperty("javax.xml.stream.isSupportingExternalEntities", false) }
        runCatching { setProperty("javax.xml.stream.supportDTD", false) }
        return this
    }

    private fun xsiTypeLocal(start: StartElement): String? =
        start.getAttributeByName(QName(XSI_NS, "type"))?.value
            ?.let { v -> if (v.contains(':')) v.substringAfter(':') else v }
            ?.trimOrNull()

    private fun attr(start: StartElement, name: String): String? =
        start.getAttributeByName(QName(name))?.value?.trimOrNull()

    /**
     * A cross-reference attribute, read under either spelling the Open Exchange format has used.
     *
     * The format renamed its reference attributes between versions. ArchiMate 2.1
     * (`archimate_v2p1.xsd`) spells them lowercase — `elementref`, `relationshipref`,
     * `identifierref` — and 3.x spells them camelCase. Both are current in the wild, and the
     * canonical ArchiSurance model The Open Group publishes is a 2.1 file.
     *
     * Reading only the 3.x spelling silently discarded three things from every 2.1 document, none
     * of which produced a warning because a missing optional attribute is indistinguishable from an
     * absent one:
     *
     *  - **Element references on view nodes.** A node reached [ExchangeViewNode] with a null
     *    `elementRef`, so it was typed `arch-vis:Node` rather than `ArchNode`, carried no
     *    `archvis:archElement`, and got no `arch:inView`. Every node in a view became layout-only.
     *  - **Relationship references on view connections**, with the matching effect on
     *    `archvis:archRelationship`.
     *  - **The whole organization tree.** Folder membership is carried by `identifierRef` on
     *    `<item>`, so a 2.1 model produced no `arch:Folder` at all.
     *
     * Derived from the attribute name rather than a hand-kept alias table: [canonical] lowercased
     * *is* the historical spelling, so a reference attribute added later needs no entry here. Only
     * the exact name and its all-lowercase form are tried — this is a version alias, not a licence
     * to match attributes case-insensitively, which would let `Type` satisfy `type` and hide a real
     * difference between two documents.
     */
    private fun refAttr(start: StartElement, canonical: String, vararg fallbacks: String): String? =
        attr(start, canonical)
            ?: attr(start, canonical.lowercase()).takeIf { canonical != canonical.lowercase() }
            ?: fallbacks.firstNotNullOfOrNull { attr(start, it) }

    private fun requireAttr(start: StartElement, primary: String, fallback: String? = null): String {
        val v = attr(start, primary) ?: (fallback?.let { attr(start, it) })
        require(!v.isNullOrBlank()) { "Missing attribute '$primary' on <${start.name.localPart}>" }
        return v!!
    }

    private fun XMLEvent.asEndElement(): EndElement = this as EndElement
}

private fun String.trimOrNull(): String? = this.trim().takeIf { it.isNotEmpty() }
