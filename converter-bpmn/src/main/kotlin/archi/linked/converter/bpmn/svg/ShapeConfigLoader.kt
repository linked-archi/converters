package archi.linked.converter.bpmn.svg

import org.camunda.bpm.model.bpmn.instance.*
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.io.FileInputStream

/**
 * Loads a YAML shape-config file and returns a [ShapeRendererRegistry] with
 * any overrides applied on top of [defaultShapeRendererRegistry].
 *
 * YAML structure:
 * ```yaml
 * shapes:
 *   UserTask:
 *     fill: "#ddeeff"
 *     stroke: "#333"
 *     strokeWidth: 1.5
 *     icon: |
 *       <circle cx="8" cy="5" r="3.5" fill="none" stroke="#555" stroke-width="1.2"/>
 *       <path d="M1 15 Q8 9 15 15" fill="none" stroke="#555" stroke-width="1.2"/>
 * ```
 *
 * The `icon` SVG is rendered in a 16×16 space at the top-left of the shape.
 * Coordinates in the SVG snippet should be in the 0–16 range.
 * Omit `icon` (or set to `~`) to render no icon.
 */
object ShapeConfigLoader {

    private val TYPE_MAP: Map<String, Class<out BaseElement>> = mapOf(
        "StartEvent"             to StartEvent::class.java,
        "EndEvent"               to EndEvent::class.java,
        "IntermediateCatchEvent" to IntermediateCatchEvent::class.java,
        "IntermediateThrowEvent" to IntermediateThrowEvent::class.java,
        "Task"                   to Task::class.java,
        "UserTask"               to UserTask::class.java,
        "ServiceTask"            to ServiceTask::class.java,
        "ManualTask"             to ManualTask::class.java,
        "ScriptTask"             to ScriptTask::class.java,
        "SendTask"               to SendTask::class.java,
        "ReceiveTask"            to ReceiveTask::class.java,
        "BusinessRuleTask"       to BusinessRuleTask::class.java,
        "CallActivity"           to CallActivity::class.java,
        "SubProcess"             to SubProcess::class.java,
        "ExclusiveGateway"       to ExclusiveGateway::class.java,
        "ParallelGateway"        to ParallelGateway::class.java,
        "InclusiveGateway"       to InclusiveGateway::class.java,
        "ComplexGateway"         to ComplexGateway::class.java,
        "EventBasedGateway"      to EventBasedGateway::class.java,
    )

    fun load(file: File): ShapeRendererRegistry {
        require(file.exists()) { "Shape config file not found: ${file.absolutePath}" }
        val root = FileInputStream(file).use { Yaml().load<Any>(it) }
        val shapes = (root as? Map<*, *>)?.get("shapes") as? Map<*, *>
            ?: return defaultShapeRendererRegistry()

        var registry = defaultShapeRendererRegistry()

        for ((key, value) in shapes) {
            val typeName = key?.toString() ?: continue
            val props    = value as? Map<*, *> ?: continue
            val klass    = TYPE_MAP[typeName] ?: continue

            val fill        = props["fill"]?.toString()
            val stroke      = props["stroke"]?.toString()
            val strokeWidth = props["strokeWidth"]?.toString()?.toDoubleOrNull()
            val iconSvg     = props["icon"]?.toString()?.trim()?.takeIf { it.isNotBlank() }

            registry = registry.register(klass.kotlin, styledRenderer(fill, stroke, strokeWidth, iconSvg, klass))
        }

        return registry
    }

    private fun styledRenderer(
        fill: String?, stroke: String?, strokeWidth: Double?,
        iconSvg: String?, klass: Class<out BaseElement>
    ) = ShapeRenderer { svg, x, y, w, h, elem ->
        val f  = fill        ?: "#ddeeff"
        val s  = stroke      ?: "#333"
        val sw = strokeWidth ?: 1.5

        when {
            Event::class.java.isAssignableFrom(klass) -> {
                val cx = x + w / 2; val cy = y + h / 2; val r = w / 2
                val strokeW = if (EndEvent::class.java.isAssignableFrom(klass)) sw.coerceAtLeast(3.0) else sw
                svg.appendLine("""<circle cx="$cx" cy="$cy" r="$r" fill="$f" stroke="$s" stroke-width="$strokeW"/>""")
                if (IntermediateCatchEvent::class.java.isAssignableFrom(klass) ||
                    IntermediateThrowEvent::class.java.isAssignableFrom(klass)) {
                    svg.appendLine("""<circle cx="$cx" cy="$cy" r="${r - 3}" fill="none" stroke="$s" stroke-width="$sw"/>""")
                }
                val eventDef = when (elem) {
                    is CatchEvent -> elem.eventDefinitions.firstOrNull()
                    is ThrowEvent -> elem.eventDefinitions.firstOrNull()
                    else -> null
                }
                renderEventMarker(svg, cx, cy, r, eventDef, EndEvent::class.java.isAssignableFrom(klass))
                renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
            }
            Gateway::class.java.isAssignableFrom(klass) -> {
                val cx = x + w / 2; val cy = y + h / 2
                svg.appendLine("""<polygon points="$cx,$y ${x+w},$cy $cx,${y+h} $x,$cy" fill="$f" stroke="$s" stroke-width="$sw"/>""")
                renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
            }
            else -> {
                svg.appendLine("""<rect x="$x" y="$y" width="$w" height="$h" rx="3" fill="$f" stroke="$s" stroke-width="$sw"/>""")
                if (iconSvg != null) {
                    svg.appendLine("""<g transform="translate(${x + 4},${y + 4})">""")
                    svg.appendLine(iconSvg)
                    svg.appendLine("</g>")
                }
                renderInlineLabel(svg, (elem as? FlowElement)?.name, x, y, w, h)
            }
        }
    }
}
