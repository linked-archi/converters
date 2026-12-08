package archi.linked.converter.plantuml

import archi.linked.converter.core.ModelMetadata
import archi.linked.converter.plantuml.svg.LayoutEngine
import archi.linked.converter.plantuml.svg.PumlSvgRenderer
import archi.linked.converter.svg.BaseRenderCommand
import picocli.CommandLine.Command
import picocli.CommandLine.Option
import java.io.File

@Command(
    name = "render",
    mixinStandardHelpOptions = true,
    description = ["Render one or more PlantUML files to SVG diagrams."]
)
class RenderCommand : BaseRenderCommand() {

    @Option(
        names = ["--layout"],
        defaultValue = "AUTO",
        description = [
            "Layout engine for diagram types that need one (class, component, use case, state):",
            "  AUTO    - Graphviz dot when available, else the bundled Smetana engine (default)",
            "  DOT     - require the Graphviz dot binary",
            "  SMETANA - always use the bundled pure-Java engine (no external dependency)"
        ]
    )
    var layout: LayoutEngine = LayoutEngine.AUTO

    override val notation = "plantuml"

    private val renderer = PumlSvgRenderer()

    /** `'!la-model:` / `'!la-view:` header comments, read exactly as `convert` reads them. */
    override fun identityDeclaredIn(input: File): Pair<String?, String?> =
        InFileIdentity.read(input).let { it.modelId to it.viewId }

    override fun renderOne(
        input: File,
        output: File,
        elementBaseIri: String?,
        metadata: ModelMetadata?
    ) {
        // PlantUML owns the drawing, so index metadata is not rendered into the SVG
        // (unlike BPMN); it only selects the file and names the output.
        renderer.render(input, output, elementBaseIri, layout)
    }
}
