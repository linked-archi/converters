package archi.linked.converter.plantuml.svg

/**
 * Which layout engine PlantUML should use for diagram types that need one.
 *
 * Sequence, activity, mindmap, gantt, JSON and WBS diagrams are laid out by
 * PlantUML itself and ignore this setting. Class, component, use case, state and
 * deployment diagrams go through Graphviz's dot algorithm — either the real
 * `dot` binary or [SMETANA], the pure-Java port bundled in the PlantUML JAR.
 */
enum class LayoutEngine {
    /** Use `dot` when available, otherwise fall back to Smetana with a warning. */
    AUTO,

    /** Require the Graphviz `dot` binary; fail if it is missing. */
    DOT,

    /**
     * Always use the bundled Smetana engine — no external dependency, and the same
     * layout on every machine. Complex diagrams may lay out less well than with
     * real Graphviz.
     */
    SMETANA
}
