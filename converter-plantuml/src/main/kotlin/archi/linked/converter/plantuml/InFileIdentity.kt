package archi.linked.converter.plantuml

import java.io.File

/**
 * Model and view IDs declared inside a `.puml` source file.
 *
 * A PlantUML source carries no identifier of its own, so the identity has to be written by the
 * author. It is declared in PlantUML comment lines, which every renderer ignores and no tool
 * rewrites:
 *
 * ```plantuml
 * '!la-model: order-domain
 * '!la-view: order-flow
 * @startuml
 * ```
 *
 * The comment form was chosen over the name following `@startuml` because PlantUML gives that
 * name its own meaning — it sets the output filename — and most sources omit it.
 *
 * It was also chosen over PlantUML's own preprocessor variables (`!$view = "order-flow"`,
 * without the leading `'`). A variable is live syntax: the preprocessor evaluates it before
 * layout, so it occupies a name a diagram's own `!if defined($x)` or styling logic might already
 * use, and it exists to parameterize the diagram, not to describe the file. A comment is inert to
 * every renderer and cannot collide with anything the diagram does, in any diagram, ever — the
 * same property that ruled out `[[url]]` and `$tags` for extension data (see CHANGELOG).
 *
 * Only the lines before `@startuml` are read, so a declaration cannot be hidden inside the
 * diagram body, and both fields are optional: a file may declare its view, its model, both, or
 * neither.
 */
data class InFileIdentity(val modelId: String?, val viewId: String?) {

    val isEmpty: Boolean get() = modelId == null && viewId == null

    companion object {
        private val MODEL = Regex("""^\s*'\s*!la-model\s*:\s*(\S+)\s*$""")
        private val VIEW = Regex("""^\s*'\s*!la-view\s*:\s*(\S+)\s*$""")

        val NONE = InFileIdentity(null, null)

        fun read(file: File): InFileIdentity =
            if (file.isFile) parse(file.useLines { lines -> lines.take(HEADER_LINES).toList() })
            else NONE

        /** Reads the declarations from the header lines of [lines]. */
        fun parse(lines: List<String>): InFileIdentity {
            var modelId: String? = null
            var viewId: String? = null
            for (line in lines) {
                if (line.trimStart().startsWith("@startuml")) break
                MODEL.matchEntire(line)?.let { modelId = it.groupValues[1] }
                VIEW.matchEntire(line)?.let { viewId = it.groupValues[1] }
            }
            return InFileIdentity(modelId, viewId)
        }

        /**
         * How far into the file to look for declarations. A header is a header; scanning the
         * whole file would let an identity be declared next to the shapes it identifies.
         */
        private const val HEADER_LINES = 20
    }
}
