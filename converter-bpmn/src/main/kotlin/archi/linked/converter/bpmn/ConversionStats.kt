package archi.linked.converter.bpmn

data class ConversionStats(
    val filesConverted: Int = 0,
    val filesSkipped: Int = 0,
    val elements: Int = 0,
    val relationships: Int = 0,
    val diagrams: Int = 0,
    val shapes: Int = 0,
    val edges: Int = 0,
    val labels: Int = 0,
    val folders: Int = 0,
    val totalTriples: Int = 0,
    val parseTimeMs: Long = 0,
    val emitTimeMs: Long = 0,
    val serializationTimeMs: Long = 0,
    val totalTimeMs: Long = 0,
    val perFile: List<FileStats> = emptyList()
) {
    data class FileStats(
        val fileName: String,
        val modelId: String,
        val elements: Int,
        val relationships: Int,
        val diagrams: Int,
        val shapes: Int,
        val edges: Int,
        val labels: Int,
        val triples: Int
    )

    operator fun plus(other: ConversionStats) = ConversionStats(
        filesConverted = filesConverted + other.filesConverted,
        filesSkipped = filesSkipped + other.filesSkipped,
        elements = elements + other.elements,
        relationships = relationships + other.relationships,
        diagrams = diagrams + other.diagrams,
        shapes = shapes + other.shapes,
        edges = edges + other.edges,
        labels = labels + other.labels,
        folders = folders + other.folders,
        parseTimeMs = parseTimeMs + other.parseTimeMs,
        emitTimeMs = emitTimeMs + other.emitTimeMs,
        totalTriples = totalTriples + other.totalTriples,
        perFile = perFile + other.perFile
    )
}
