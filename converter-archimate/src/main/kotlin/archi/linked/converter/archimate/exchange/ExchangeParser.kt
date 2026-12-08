package archi.linked.converter.archimate.exchange

import java.io.InputStream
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
 *   Pass 1 ([parsePropertyDefinitions]): builds a map of propertyDefinition id -> name.
 *          Required because <propertyDefinitions> appears AFTER <elements> in the Exchange
 *          XML, so a single-pass stream would not have key names when parsing properties.
 *   Pass 2 ([parseModel]): parses elements, relationships, and views using the resolved map
 *          to look up property keys from their propertyDefinitionRef.
 */
object ExchangeParser {

    private const val XSI_NS = "http://www.w3.org/2001/XMLSchema-instance"
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"

    /**
     * What the element holding the folder tree is called, in either version of the format.
     *
     * 3.x calls it `organizations`; ArchiMate 2.1 calls it `organization`. Both spellings must be
     * recognised for the same reason [refAttr] accepts both attribute spellings — the canonical
     * ArchiSurance model is a 2.1 document, and a document whose folder tree is not recognised is
     * indistinguishable from one that has no folders.
     */
    private val ORGANIZATION_ELEMENTS = setOf("organizations", "organization")

    private enum class Section { NONE, ELEMENTS, RELATIONSHIPS, VIEWS }

    fun parse(input: InputStream, includeViews: Boolean = false): ExchangeModel {
        val bytes = input.readBytes()
        val propDefNames = parsePropertyDefinitions(bytes.inputStream())
        val model = parseModel(bytes.inputStream(), includeViews, propDefNames)
        val (folders, folderTree) = parseFolders(bytes.inputStream())
        return model.copy(folders = folders, folderTree = folderTree)
    }

    private fun parseFolders(input: InputStream): Pair<Map<String, String>, List<ExchangeFolder>> {
        val factory = XMLInputFactory.newInstance().applySecureDefaults()
        val reader = factory.createXMLEventReader(input)
        val result = mutableMapOf<String, String>()
        var inOrganizations = false
        val pathStack = ArrayDeque<String>()          // label path for flat string
        // Each entry: (label, mutableChildren, mutableMemberRefs)
        val folderStack = ArrayDeque<Triple<String, MutableList<ExchangeFolder>, MutableList<String>>>()
        val roots = mutableListOf<ExchangeFolder>()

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
                            val ref = refAttr(s, "identifierRef")
                            if (ref != null) {
                                if (pathStack.isNotEmpty()) result[ref] = pathStack.joinToString("/")
                                folderStack.lastOrNull()?.third?.add(ref)
                                pathStack.addLast("")
                                folderStack.addLast(Triple("", mutableListOf(), mutableListOf()))
                            } else {
                                val label = readItemLabel(reader)
                                pathStack.addLast(label)
                                folderStack.addLast(Triple(label, mutableListOf(), mutableListOf()))
                            }
                        }
                    }
                }
                ev.isEndElement -> {
                    val e = ev.asEndElement()
                    when (e.name.localPart) {
                        in ORGANIZATION_ELEMENTS -> inOrganizations = false
                        "item" -> if (inOrganizations && pathStack.isNotEmpty()) {
                            pathStack.removeLast()
                            val (label, children, members) = folderStack.removeLast()
                            if (label.isNotEmpty()) {
                                val slug = pathStack.joinToString("--") { it.slugify() } +
                                    (if (pathStack.isEmpty()) "" else "--") + label.slugify()
                                val folder = ExchangeFolder(id = slug, name = label, children = children, memberRefs = members)
                                if (folderStack.isEmpty()) roots.add(folder)
                                else folderStack.last().second.add(folder)
                            }
                        }
                    }
                }
            }
        }
        return result to roots
    }

    private fun String.slugify(): String =
        trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

    private fun readItemLabel(reader: XMLEventReader): String {
        // Peek ahead for a <label> child before any nested <item>
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            if (ev.isStartElement && ev.asStartElement().name.localPart == "label") {
                return readSimpleText(reader, "label").trim()
            }
            // If we hit a nested item or end of this item without finding a label, stop
            if (ev.isStartElement && ev.asStartElement().name.localPart == "item") return ""
            if (ev.isEndElement && ev.asEndElement().name.localPart == "item") return ""
        }
        return ""
    }

    private fun parsePropertyDefinitions(input: InputStream): Map<String, String> {
        val factory = XMLInputFactory.newInstance().applySecureDefaults()
        val reader = factory.createXMLEventReader(input)
        val map = mutableMapOf<String, String>()
        while (reader.hasNext()) {
            val ev = reader.nextEvent()
            if (ev.isStartElement && ev.asStartElement().name.localPart == "propertyDefinition") {
                val start = ev.asStartElement()
                val id = attr(start, "identifier") ?: attr(start, "id")
                if (id != null) {
                    val name = parsePropertyDefinitionName(reader)
                    if (name != null) map[id] = name
                }
            }
        }
        return map
    }

    private fun parseModel(input: InputStream, includeViews: Boolean, propDefNames: Map<String, String>): ExchangeModel {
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

    private fun parseElement(reader: XMLEventReader, start: StartElement, propDefNames: Map<String, String>): ExchangeElement {
        val id = requireAttr(start, "identifier", fallback = "id")
        val type = xsiTypeLocal(start)

        var name: LangString? = null
        var documentation: LangString? = null
        val properties = mutableListOf<ExchangePropertyValue>()

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "name", "label" -> name = parseLangString(reader, s, s.name.localPart)
                        "documentation" -> documentation = parseLangString(reader, s, "documentation")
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
            name = name,
            documentation = documentation,
            properties = properties
        )
    }

    private fun parseRelationship(reader: XMLEventReader, start: StartElement, propDefNames: Map<String, String>): ExchangeRelationship {
        val id = requireAttr(start, "identifier", fallback = "id")
        val type = xsiTypeLocal(start)

        val source = refAttr(start, "source", "sourceRef", "sourceElementRef")
            ?: error("Relationship $id is missing source attribute (source|sourceRef|sourceElementRef)")
        val target = refAttr(start, "target", "targetRef", "targetElementRef")
            ?: error("Relationship $id is missing target attribute (target|targetRef|targetElementRef)")

        // Relationship-specific attributes
        val accessType = attr(start, "accessType")
        val modifier = attr(start, "modifier")

        var name: LangString? = null
        var documentation: LangString? = null
        val properties = mutableListOf<ExchangePropertyValue>()

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "name", "label" -> name = parseLangString(reader, s, s.name.localPart)
                        "documentation" -> documentation = parseLangString(reader, s, "documentation")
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
            name = name,
            documentation = documentation,
            properties = properties,
            accessType = accessType,
            modifier = modifier
        )
    }

    private fun parseView(reader: XMLEventReader, start: StartElement, propDefNames: Map<String, String>): ExchangeView {
        val id = requireAttr(start, "identifier", fallback = "id")
        val type = xsiTypeLocal(start)

        var name: LangString? = null
        var documentation: LangString? = null
        val properties = mutableListOf<ExchangePropertyValue>()
        val nodes = mutableListOf<ExchangeViewNode>()
        val connections = mutableListOf<ExchangeViewConnection>()

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "name", "label" -> name = parseLangString(reader, s, s.name.localPart)
                        "documentation" -> documentation = parseLangString(reader, s, "documentation")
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
            name = name,
            documentation = documentation,
            properties = properties,
            nodes = nodes,
            connections = connections,
            viewpoint = attr(start, "viewpoint"),
        )
    }

    /**
     * A view node and, after it, every node nested in it, each knowing the node it is nested in
     * ([ExchangeViewNode.parentId]). The exchange format nests a node as a child `<node>` of its
     * container; its bounds stay in the view's coordinates.
     */
    private fun parseViewNodeRecursive(reader: XMLEventReader, start: StartElement, parentId: String? = null): List<ExchangeViewNode> {
        val result = mutableListOf<ExchangeViewNode>()
        
        val id = requireAttr(start, "identifier", fallback = "id")
        val elementRef = refAttr(start, "elementRef", "element", "ref")
        // Container (a visual group), Label (a note, or a reference to another view) or Element.
        val type = xsiTypeLocal(start)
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
                        // A group's name, a note's text; nested nodes read their own.
                        "label" -> label = parseLangString(reader, s, "label")
                        "style" -> style = parseStyle(reader, s)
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
        
        // Add the main node first
        result.add(
            0,
            ExchangeViewNode(
                id = id, elementRef = elementRef, x = x, y = y, w = w, h = h, style = style, parentId = parentId,
                type = type, label = label, viewRef = viewRef,
            ),
        )
        return result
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

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    when (s.name.localPart) {
                        "bendpoint" -> {
                            val bx = attr(s, "x")?.toIntOrNull()
                            val by = attr(s, "y")?.toIntOrNull()
                            if (bx != null && by != null) bendpoints.add(bx to by)
                        }
                        "style" -> style = parseStyle(reader, s)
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
            style = style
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

    private fun parseProperty(reader: XMLEventReader, start: StartElement, propDefNames: Map<String, String>): ExchangePropertyValue {
        val propertyDefinitionRef = refAttr(start, "propertyDefinitionRef", "propertyDefinition", "propertyDefinitionId")
        val key = attr(start, "key") ?: attr(start, "name")
            ?: propertyDefinitionRef?.let { propDefNames[it] }
        var value: String? = attr(start, "value")

        val startLocal = start.name.localPart

        loop@ while (reader.hasNext()) {
            val ev = reader.nextEvent()
            when {
                ev.isStartElement -> {
                    val s = ev.asStartElement()
                    if (s.name.localPart == "value") {
                        value = readSimpleText(reader, "value").trimOrNull()
                    }
                }

                ev.isCharacters -> {
                    // Some tools put the value as text directly inside <property>...</property>
                    if (value == null) {
                        val txt = ev.asCharacters().data
                        if (!txt.isNullOrBlank()) value = txt.trim()
                    }
                }

                ev.isEndElement -> {
                    val end = ev.asEndElement()
                    if (end.name.localPart == startLocal) break@loop
                }
            }
        }

        return ExchangePropertyValue(propertyDefinitionRef = propertyDefinitionRef, key = key, value = value?.trimOrNull())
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
