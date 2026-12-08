package archi.linked.converter.bpmn.svg

import org.camunda.bpm.model.bpmn.instance.BaseElement

/**
 * Renders a single BPMN shape into an SVG StringBuilder.
 * x/y are already offset to canvas coordinates; w/h are the shape dimensions.
 */
fun interface ShapeRenderer {
    fun render(svg: StringBuilder, x: Double, y: Double, w: Double, h: Double, elem: BaseElement?)
}
