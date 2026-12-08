package archi.linked.converter.bpmn

import archi.linked.converter.bpmn.svg.BpmnSvgRenderer
import archi.linked.converter.bpmn.svg.ShapeConfigLoader
import archi.linked.converter.bpmn.svg.ShapeRendererRegistry
import archi.linked.converter.bpmn.svg.SvgModelMetadata
import archi.linked.converter.bpmn.svg.defaultShapeRendererRegistry
import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.svg.BaseRenderCommand
import picocli.CommandLine.Command
import picocli.CommandLine.Option
import java.io.File

@Command(
    name = "render",
    mixinStandardHelpOptions = true,
    description = ["Render one or more BPMN 2.0 XML files to SVG diagrams (from BPMNDI geometry)."]
)
class RenderCommand : BaseRenderCommand() {

    @Option(
        names = ["--shape-config"],
        description = ["YAML file mapping BPMN element types to style overrides (fill, stroke, strokeWidth, icon)."]
    )
    var shapeConfig: File? = null

    override val notation = "bpmn"

    private lateinit var renderer: BpmnSvgRenderer

    override fun prepare() {
        val registry: ShapeRendererRegistry =
            shapeConfig?.let { ShapeConfigLoader.load(it) } ?: defaultShapeRendererRegistry()
        renderer = BpmnSvgRenderer(registry)
    }

    override fun renderOne(
        input: File,
        output: File,
        elementBaseIri: String?,
        metadata: ModelMetadata?
    ) {
        // Index metadata is overlaid on whatever the BPMN file itself declares.
        renderer.render(input, output, elementBaseIri, metadata?.toSvgMetadata())
    }
}

private fun ModelMetadata.toSvgMetadata() = SvgModelMetadata(
    title = title, author = author, version = version,
    created = created, modified = modified, description = description
)
