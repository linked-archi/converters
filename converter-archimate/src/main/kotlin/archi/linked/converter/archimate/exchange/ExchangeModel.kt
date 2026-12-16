package archi.linked.converter.archimate.exchange

data class LangString(
    val value: String,
    val lang: String? = null
)

/**
 * A property: the definition it names, its key and what it says.
 *
 * A file may give one property several `<value>`s — a text in each language, or texts that are no
 * translations. [value], [lang] and [currency] are the last's, which names the property's pair, as it did
 * when the last was the only one kept; [values] is every one, in the file's order, where there are
 * several. [said] is what to write either way.
 */
data class ExchangePropertyValue(
    val propertyDefinitionRef: String? = null,
    val key: String? = null,
    val value: String? = null,
    /** The language of [value] (`xml:lang`), where the file gives it one. */
    val lang: String? = null,
    /** The currency of [value], where the file writes it as an amount with its unit. */
    val currency: String? = null,
    val values: List<ExchangeValue> = emptyList(),
) {
    /** Each value the property says: [values], or the one it has. */
    val said: List<ExchangeValue>
        get() = values.ifEmpty { listOfNotNull(value?.let { ExchangeValue(it, lang, currency) }) }
}

/**
 * One `<value>` of a property: its text, trimmed, its language where the file gives it one, and its
 * currency where it is an amount written with its unit — the `unit` and `value` fields of a value whose
 * definition is a `currency`, when [value] is the amount.
 */
data class ExchangeValue(
    val value: String,
    val lang: String? = null,
    val currency: String? = null,
)

/**
 * A concept's `<name>`s and `<documentation>`s are kept one a language: the first with text in each, in the
 * file's order, a text with no `xml:lang` counting as a language of its own. `name` and `documentation` are the
 * first of each; `names` and `documentations` are all of them.
 */
data class ExchangeElement(
    val id: String,
    val type: String?, // local name (no prefix) as given by xsi:type
    val name: LangString? = null,
    val documentation: LangString? = null,
    val properties: List<ExchangePropertyValue> = emptyList(),
    val names: List<LangString> = listOfNotNull(name),
    val documentations: List<LangString> = listOfNotNull(documentation),
)

data class ExchangeRelationship(
    val id: String,
    val type: String?, // local name (no prefix) as given by xsi:type
    val source: String,
    val target: String,
    val name: LangString? = null,
    val documentation: LangString? = null,
    val properties: List<ExchangePropertyValue> = emptyList(),
    /** Access relationship: accessType attribute (Read, Write, ReadWrite, Access) */
    val accessType: String? = null,
    /** Influence relationship: modifier attribute (++, +, 0, -, --) */
    val modifier: String? = null,
    val names: List<LangString> = listOfNotNull(name),
    val documentations: List<LangString> = listOfNotNull(documentation),
)

data class ExchangeView(
    val id: String,
    val type: String?,
    val name: LangString? = null,
    val documentation: LangString? = null,
    val properties: List<ExchangePropertyValue> = emptyList(),
    val nodes: List<ExchangeViewNode> = emptyList(),
    val connections: List<ExchangeViewConnection> = emptyList(),
    /**
     * The `viewpoint` attribute exactly as written — `"Application Cooperation"`, `"Layered"`.
     *
     * Read but never previously read: the attribute is in every Exchange file Archi exports and the
     * converter parsed it nowhere, so the one thing an ArchiMate view says about its own kind was
     * dropped. It becomes `arch:viewConformsToViewpoint` — see ADR 0006 — and stays in its authored
     * spelling here so the emitter can report the value it failed to resolve.
     */
    val viewpoint: String? = null,
    val names: List<LangString> = listOfNotNull(name),
    val documentations: List<LangString> = listOfNotNull(documentation),
)

/**
 * A node's or a connection's `<style>`. Colours are CSS colour strings as core-vis 0.7 has them —
 * `#rrggbb`, or `#rrggbbaa` when the file's alpha (a percentage) says the colour is not opaque.
 */
data class ExchangeStyle(
    val fillColor: String? = null,
    val lineColor: String? = null,
    val fontName: String? = null,
    val fontSize: Int? = null,
    val fontColor: String? = null,
    /** `<style lineWidth>`: the width of the node's outline or the connection's line. */
    val lineWidth: Int? = null,
    /** The font's `style` as core-vis's `fontStyle`: `bold`, `italic`, `underline`, in that order; null for plain. */
    val fontStyle: String? = null,
)

data class ExchangeViewNode(
    val id: String,
    val elementRef: String?,
    val x: Int? = null,
    val y: Int? = null,
    val w: Int? = null,
    val h: Int? = null,
    val style: ExchangeStyle? = null,
    /** The node this one is nested in on the view — its `<node>` parent in the file — or null at the top. */
    val parentId: String? = null,
    /**
     * What the node is: `Element` for an element's, `Container` for a visual group, `Label` for a note
     * or a reference to another view — the two that draw no element. A 3.x file says so in the node's
     * `xsi:type`, whose local name this is; a node that says none is read as ArchiMate 2.1 writes one
     * (`ExchangeParser.nodeKind`).
     */
    val type: String? = null,
    /** A group's name or a note's text: the node's first `<label>` with text. An element's node has none. */
    val label: LangString? = null,
    /**
     * The view this node opens: its `<viewRef ref>`, which a `Label` node carries when it is a reference to
     * another view. The format allows several on any node, as drill-downs; the first is kept.
     */
    val viewRef: String? = null,
)

data class ExchangeViewConnection(
    val id: String,
    val relationshipRef: String?,
    val sourceNodeRef: String? = null,
    val targetNodeRef: String? = null,
    val bendpoints: List<Pair<Int, Int>> = emptyList(),
    val style: ExchangeStyle? = null,
    /** What the line says: its first `<label>` with text. Written for a line that draws no relationship. */
    val label: LangString? = null,
    /** Where the line leaves its source, when the file says: its `<sourceAttachment x y>`. */
    val sourceAttachment: Pair<Int, Int>? = null,
    /** Where the line reaches its target, when the file says: its `<targetAttachment x y>`. */
    val targetAttachment: Pair<Int, Int>? = null,
)

data class ExchangeFolder(
    val id: String,           // minted slug, e.g. "strategy--to-capabilities"; `untitled`, `untitled-2` for a folder with no name
    /** Its first label that says something; empty for a folder with no name. */
    val name: String,
    val children: List<ExchangeFolder> = emptyList(),
    val memberRefs: List<String> = emptyList(),  // ordered element/relationship/view ids
    /** The `xml:lang` of the `<label>` the folder is named by, when the file gives one. */
    val nameLang: String? = null,
    /** Its other `<label>`s, each a name in a language the ones before it are not in, in the file's order. */
    val otherNames: List<LangString> = emptyList(),
    /** The folder's own identifier, when the file gives its `<item>` one. */
    val identifier: String? = null,
)

data class ExchangeModel(
    val modelId: String? = null,
    val name: LangString? = null,
    val elements: List<ExchangeElement> = emptyList(),
    val relationships: List<ExchangeRelationship> = emptyList(),
    val views: List<ExchangeView> = emptyList(),
    /** Maps element/relationship/view id → slash-separated folder path, e.g. "Strategy/TO Capabilities" */
    val folders: Map<String, String> = emptyMap(),
    /** Root-level folder nodes forming the full organisation tree */
    val folderTree: List<ExchangeFolder> = emptyList(),
    /** The model's own `<name>`s, one a language, as a concept's are. */
    val names: List<LangString> = listOfNotNull(name),
    /** The model's own `<documentation>`s, one a language. */
    val documentations: List<LangString> = emptyList(),
    /** The model's own properties: those of the `<properties>` straight in `<model>`. */
    val properties: List<ExchangePropertyValue> = emptyList(),
)
