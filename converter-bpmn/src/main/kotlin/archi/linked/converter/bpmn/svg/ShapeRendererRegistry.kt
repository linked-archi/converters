package archi.linked.converter.bpmn.svg

import org.camunda.bpm.model.bpmn.instance.BaseElement
import kotlin.reflect.KClass

/**
 * Maps BPMN element types to [ShapeRenderer] implementations.
 * Lookup walks the class hierarchy so a renderer registered for [Task] also
 * matches [UserTask], [ServiceTask], etc., unless a more specific entry exists.
 *
 * Use [register] to override any mapping, or build a fresh instance via [Builder].
 */
class ShapeRendererRegistry private constructor(
    private val map: Map<KClass<out BaseElement>, ShapeRenderer>,
    val fallback: ShapeRenderer
) {
    fun resolve(elem: BaseElement?): ShapeRenderer {
        if (elem == null) return fallback
        var klass: Class<*>? = elem.javaClass
        while (klass != null) {
            val renderer = map[klass.kotlin]
            if (renderer != null) return renderer
            klass = klass.superclass
        }
        // also check interfaces
        for (iface in elem.javaClass.interfaces) {
            val renderer = map[iface.kotlin]
            if (renderer != null) return renderer
        }
        return fallback
    }

    fun register(klass: KClass<out BaseElement>, renderer: ShapeRenderer): ShapeRendererRegistry {
        return ShapeRendererRegistry(map + (klass to renderer), fallback)
    }

    class Builder {
        private val map = mutableMapOf<KClass<out BaseElement>, ShapeRenderer>()
        private var fallback: ShapeRenderer = ShapeRenderer { svg, x, y, w, h, _ ->
            svg.appendLine("""<rect x="$x" y="$y" width="$w" height="$h" fill="#f0f0f0" stroke="#999" stroke-width="1"/>""")
        }

        fun register(klass: KClass<out BaseElement>, renderer: ShapeRenderer) = apply {
            map[klass] = renderer
        }

        fun fallback(renderer: ShapeRenderer) = apply { fallback = renderer }

        fun build() = ShapeRendererRegistry(map.toMap(), fallback)
    }
}
