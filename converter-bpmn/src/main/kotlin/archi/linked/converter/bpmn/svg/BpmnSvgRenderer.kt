package archi.linked.converter.bpmn.svg

import org.camunda.bpm.model.bpmn.Bpmn
import org.camunda.bpm.model.bpmn.instance.FlowElement
import org.camunda.bpm.model.bpmn.instance.Lane
import org.camunda.bpm.model.bpmn.instance.Participant
import org.camunda.bpm.model.bpmn.instance.SequenceFlow
import org.camunda.bpm.model.bpmn.instance.SubProcess
import org.camunda.bpm.model.bpmn.instance.bpmndi.BpmnDiagram
import org.camunda.bpm.model.bpmn.instance.bpmndi.BpmnEdge
import org.camunda.bpm.model.bpmn.instance.bpmndi.BpmnShape
import java.io.File
import kotlin.math.max
import kotlin.math.min

// ModelMetadata is defined in the app module; use a simple data holder here
data class SvgModelMetadata(
    val title: String? = null,
    val author: String? = null,
    val version: String? = null,
    val created: String? = null,
    val modified: String? = null,
    val description: String? = null,
) {
    /** Returns null if all fields are null (nothing to show). */
    fun takeIfAny(): SvgModelMetadata? =
        if (title == null && author == null && version == null &&
            created == null && modified == null && description == null) null else this

    /** Overlay [override] on top of this — non-null fields in [override] win. */
    fun mergeWith(override: SvgModelMetadata) = SvgModelMetadata(
        title       = override.title       ?: title,
        author      = override.author      ?: author,
        version     = override.version     ?: version,
        created     = override.created     ?: created,
        modified    = override.modified    ?: modified,
        description = override.description ?: description,
    ).takeIfAny()
}

/**
 * Renders a BPMN 2.0 XML file to SVG.
 *
 * Shape rendering is fully delegated to a [ShapeRendererRegistry], so any element
 * type can be overridden without touching this class.  Pass a custom registry to
 * the constructor, or use the default one ([defaultShapeRendererRegistry]).
 */
class BpmnSvgRenderer(
    private val registry: ShapeRendererRegistry = defaultShapeRendererRegistry()
) {

    fun render(input: File, output: File, elementBaseIri: String? = null, metadata: SvgModelMetadata? = null) {
        try {
            // Read metadata embedded in the BPMN file, then overlay with any externally supplied values
            val bpmnMeta = BpmnMetadataReader.read(input)
            val effectiveMeta = if (metadata != null) bpmnMeta.mergeWith(metadata) else bpmnMeta.takeIfAny()

            val model = Bpmn.readModelFromFile(input)

            val mainPlane = model.getModelElementsByType(BpmnDiagram::class.java)
                .firstOrNull()?.bpmnPlane

            val shapes = mainPlane?.getChildElementsByType(BpmnShape::class.java) ?: emptyList()
            val edges  = mainPlane?.getChildElementsByType(BpmnEdge::class.java)  ?: emptyList()

            var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
            var hasValidBounds = false

            for (shape in shapes) {
                val b = shape.bounds
                if (b != null && b.width > 0 && b.height > 0) {
                    minX = min(minX, b.x); minY = min(minY, b.y)
                    maxX = max(maxX, b.x + b.width); maxY = max(maxY, b.y + b.height)
                    hasValidBounds = true
                }
            }
            if (!hasValidBounds) { minX = 0.0; minY = 0.0; maxX = 400.0; maxY = 200.0 }

            val padding = 20.0
            val metaRows = if (effectiveMeta != null) listOfNotNull(
                effectiveMeta.title, effectiveMeta.version, effectiveMeta.author,
                effectiveMeta.created, effectiveMeta.modified, effectiveMeta.description
            ).sumOf { wrapText(escapeXml(it), 220.0).size } else 0
            val metaBoxH = if (metaRows > 0) 6.0 + metaRows * 14.0 + 6.0 + padding else 0.0
            val svgWidth  = (maxX - minX + padding * 2).toInt()
            val svgHeight = (maxY - minY + padding * 2 + metaBoxH).toInt()
            val dx = padding - minX
            val dy = padding - minY + metaBoxH

            val svg = buildString {
                appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
                appendLine("""<svg width="$svgWidth" height="$svgHeight" viewBox="0 0 $svgWidth $svgHeight" xmlns="http://www.w3.org/2000/svg">""")
                appendLine("""<defs>""")
                appendLine("""<marker id="arrowhead" markerWidth="10" markerHeight="7" refX="9" refY="3.5" orient="auto" markerUnits="strokeWidth">""")
                appendLine("""<polygon points="0 0, 10 3.5, 0 7" fill="#333"/>""")
                appendLine("""</marker>""")
                appendLine("""</defs>""")

                val (containers, regularShapes) = shapes.partition { s ->
                    s.bpmnElement is Participant || s.bpmnElement is Lane || s.bpmnElement is SubProcess
                }

                for (shape in containers) renderContainer(this, shape, dx, dy)
                for (edge  in edges)      renderEdge(this, edge, dx, dy)
                for (shape in regularShapes) renderShape(this, shape, dx, dy, elementBaseIri)
                if (effectiveMeta != null) renderMetadataBox(this, effectiveMeta)

                appendLine("</svg>")
            }

            output.parentFile?.mkdirs()
            output.writeText(svg)

        } catch (e: Exception) {
            // Write nothing on failure: the command reports the file as skipped, and a
            // leftover "Error: ..." SVG would look like a successful render to whatever
            // consumes the output directory.
            output.delete()
            throw IllegalArgumentException(diagnose(e), e)
        }
    }

    /**
     * [failure] as a message that says what is actually wrong with the file.
     *
     * The Camunda model library reports a parse failure as `SAXException while parsing input
     * stream` and puts the detail — which prefix is unbound, on which line — in the cause. Only
     * the top-level message reaches the `[WARN] Skipped …` line, so on its own it names neither
     * the file's problem nor its location, and the commonest cause of it is invisible: an
     * undeclared prefix on a QName-typed value such as `<bpmn:source>tns:Foo</bpmn:source>`,
     * which `convert` accepts because it parses with StAX and never resolves the QName.
     *
     * Walking the cause chain puts the SAX detail in front of whoever has to fix the file.
     */
    private fun diagnose(failure: Exception): String {
        val chain = generateSequence<Throwable>(failure) { it.cause }
            .take(MAX_CAUSE_DEPTH)
            .mapNotNull { it.message?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .toList()
        return if (chain.isEmpty()) failure::class.java.simpleName else chain.joinToString(" — ")
    }

    private fun renderContainer(svg: StringBuilder, shape: BpmnShape, dx: Double, dy: Double) {
        val b = shape.bounds ?: return
        val x = b.x + dx; val y = b.y + dy; val w = b.width; val h = b.height
        val elem = shape.bpmnElement

        val (fill, stroke, strokeWidth) = when (elem) {
            is Participant -> Triple("none", "#333", "2")
            is Lane        -> Triple("none", "#333", "1")
            else           -> Triple("#f0f0f0", "#333", "1.5")   // SubProcess
        }
        svg.appendLine("""<rect x="$x" y="$y" width="$w" height="$h" fill="$fill" stroke="$stroke" stroke-width="$strokeWidth"/>""")

        val name = when (elem) {
            is Participant  -> elem.name
            is Lane         -> elem.name
            is FlowElement  -> elem.name
            else            -> null
        }
        name?.let {
            svg.appendLine("""<text x="${x + 10}" y="${y + 18}" font-family="Arial,sans-serif" font-size="11" fill="#333">${escapeXml(it)}</text>""")
        }
    }

    private fun renderMetadataBox(svg: StringBuilder, meta: SvgModelMetadata) {
        val rows = listOfNotNull(
            meta.title?.let       { "Title"    to it },
            meta.version?.let     { "Version"  to it },
            meta.author?.let      { "Author"   to it },
            meta.created?.let     { "Created"  to it },
            meta.modified?.let    { "Modified" to it },
            meta.description?.let { "Desc"     to it },
        )
        if (rows.isEmpty()) return

        val x = 10.0; val y = 10.0
        val pad = 6.0; val colW = 65.0; val valW = 220.0; val lineH = 14.0
        val boxW = pad + colW + valW + pad

        // pre-wrap all values so we know total height
        val wrapped = rows.map { (label, value) -> label to wrapText(escapeXml(value), valW) }
        val totalLines = wrapped.sumOf { it.second.size }
        val boxH = pad + totalLines * lineH + pad

        svg.appendLine("""<rect x="$x" y="$y" width="$boxW" height="$boxH" fill="#fffff0" stroke="#aaa" stroke-width="1" rx="3"/>""")
        var ty = y + pad + lineH - 2
        for ((label, lines) in wrapped) {
            svg.appendLine("""<text x="${x + pad}" y="$ty" font-family="Arial,sans-serif" font-size="10" font-weight="bold" fill="#555">${escapeXml(label)}</text>""")
            for (line in lines) {
                svg.appendLine("""<text x="${x + pad + colW}" y="$ty" font-family="Arial,sans-serif" font-size="10" fill="#333">$line</text>""")
                ty += lineH
            }
        }
    }

    private fun renderShape(svg: StringBuilder, shape: BpmnShape, dx: Double, dy: Double, elementBaseIri: String?) {
        val b = shape.bounds ?: return
        val x = b.x + dx; val y = b.y + dy; val w = b.width; val h = b.height
        val elem = shape.bpmnElement
        val href = elementBaseIri?.let { base ->
            elem?.getAttributeValue("id")?.let { id -> "$base${java.net.URLEncoder.encode(id, "UTF-8")}" }
        }
        if (href != null) svg.appendLine("""<a href="$href" target="_blank">""")
        registry.resolve(elem).render(svg, x, y, w, h, elem)
        if (href != null) svg.appendLine("</a>")
    }

    private fun renderEdge(svg: StringBuilder, edge: BpmnEdge, dx: Double, dy: Double) {
        val wps = edge.waypoints.toList()
        if (wps.size < 2) return
        val d = buildString {
            append("M ${wps[0].x + dx} ${wps[0].y + dy}")
            for (i in 1 until wps.size) append(" L ${wps[i].x + dx} ${wps[i].y + dy}")
        }
        svg.appendLine("""<path d="$d" fill="none" stroke="#333" stroke-width="1.5" marker-end="url(#arrowhead)"/>""")
        (edge.bpmnElement as? SequenceFlow)?.name?.let { name ->
            val mx = (wps[0].x + wps.last().x) / 2 + dx
            val my = (wps[0].y + wps.last().y) / 2 + dy - 5
            svg.appendLine("""<text x="$mx" y="$my" font-family="Arial,sans-serif" font-size="10" text-anchor="middle" fill="#333">${escapeXml(name)}</text>""")
        }
    }

    private companion object {
        /** Cause-chain depth reported, and the guard against a self-referencing cause. */
        const val MAX_CAUSE_DEPTH = 5
    }
}
