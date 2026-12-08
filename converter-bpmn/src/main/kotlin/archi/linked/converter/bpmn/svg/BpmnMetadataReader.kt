package archi.linked.converter.bpmn.svg

import org.w3c.dom.Document
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import java.io.File

/**
 * Reads dc: / dcterms: metadata from extensionElements in a BPMN file.
 * Searches on <definitions> first, then on the first <process> element,
 * since camunda's parser rejects unknown namespace elements at definitions level.
 */
object BpmnMetadataReader {

    private const val DC      = "http://purl.org/dc/elements/1.1/"
    private const val DCTERMS = "http://purl.org/dc/terms/"

    fun read(file: File): SvgModelMetadata = try {
        val doc: Document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)

        val defs = doc.documentElement
        val searchRoots = listOf(defs) + defs.childElements().filter { it.localName == "process" }
        val ext = searchRoots.firstNotNullOfOrNull { root ->
            root.childElements().firstOrNull { it.localName == "extensionElements" }
        } ?: return SvgModelMetadata()

        fun text(ns: String, local: String): String? =
            ext.childElements().firstOrNull { it.namespaceURI == ns && it.localName == local }
                ?.textContent?.trim()?.takeIf { it.isNotEmpty() }

        val docText = defs.childElements()
            .firstOrNull { it.localName == "documentation" }
            ?.textContent?.trim()?.takeIf { it.isNotEmpty() }

        SvgModelMetadata(
            title       = text(DC, "title"),
            author      = text(DC, "creator"),
            description = text(DC, "description") ?: docText,
            version     = text(DCTERMS, "version"),
            created     = text(DCTERMS, "created"),
            modified    = text(DCTERMS, "modified"),
        )
    } catch (_: Exception) { SvgModelMetadata() }

    private fun Element.childElements(): List<Element> {
        val list = mutableListOf<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element) list += n
        }
        return list
    }
}
