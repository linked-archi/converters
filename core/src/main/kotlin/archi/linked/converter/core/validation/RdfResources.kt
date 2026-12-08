package archi.linked.converter.core.validation

import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.eclipse.rdf4j.rio.WriterConfig
import org.eclipse.rdf4j.rio.helpers.BasicWriterSettings
import java.io.File
import java.io.OutputStream

/**
 * Helpers for turning local files into [RdfInput] descriptors, plus shared format and
 * report utilities.
 *
 * Remote documents are not handled here: everything published on `meta.linked.archi` is
 * fetched through [AssetStore], which keeps downloads in one place and isolates them per
 * converter.
 */
object RdfResources {

    /** Infers an [RDFFormat] from a filename extension, defaulting to Turtle. */
    fun formatForName(name: String): RDFFormat = when (name.substringAfterLast('.', "").lowercase()) {
        "ttl", "turtle" -> RDFFormat.TURTLE
        "trig" -> RDFFormat.TRIG
        "jsonld", "json" -> RDFFormat.JSONLD
        "rdf", "rdfs", "owl", "xml" -> RDFFormat.RDFXML
        "nt" -> RDFFormat.NTRIPLES
        // N-Quads before the Turtle default, or a .nq file written by `convert` would be read as
        // Turtle here and fail as a parse error rather than being recognised.
        "nq" -> RDFFormat.NQUADS
        else -> RDFFormat.TURTLE
    }

    /** Resolves an [RDFFormat] from an explicit user string (e.g. "TURTLE"), or null if unknown. */
    fun formatFromString(s: String): RDFFormat? = when (s.trim().uppercase()) {
        "TURTLE", "TTL" -> RDFFormat.TURTLE
        "TRIG" -> RDFFormat.TRIG
        "JSONLD", "JSON-LD" -> RDFFormat.JSONLD
        "RDFXML", "RDF/XML", "RDF" -> RDFFormat.RDFXML
        "NTRIPLES", "N-TRIPLES", "NT" -> RDFFormat.NTRIPLES
        "NQUADS", "N-QUADS", "NQ" -> RDFFormat.NQUADS
        else -> null
    }

    /** A descriptor backed by a local file; format inferred from extension unless [format] is given. */
    fun fromFile(file: File, format: RDFFormat? = null): RdfInput {
        require(file.exists() && file.isFile) { "RDF file not found: ${file.absolutePath}" }
        return RdfInput(
            label = file.name,
            format = format ?: formatForName(file.name),
            open = { file.inputStream() }
        )
    }

    /**
     * Derives a collision-free file name from a document [url].
     *
     * The whole URL path is used, not just its last segment, because different documents
     * share a final segment (for example `/core` the ontology versus `/core-shapes`, and
     * `/archimate3/shapes` versus `/archimate3/onto`). Deriving the name from the full
     * path guarantees a shape set and an ontology never overwrite each other on disk,
     * which would otherwise silently validate data against the wrong graph.
     */
    fun cacheFileNameFor(url: String): String {
        val path = url.substringAfter("://", url)
            .substringAfter('/', "")
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
        val slug = path.ifEmpty { "resource" }.replace(Regex("[^A-Za-z0-9._-]+"), "-")
        return if (slug.contains('.')) slug else "$slug.ttl"
    }

    /** Serializes a SHACL validation report [model] as pretty-printed Turtle to [out]. */
    fun writeReport(model: Model, out: OutputStream) {
        val wc = WriterConfig().set(BasicWriterSettings.PRETTY_PRINT, true)
        val writer = Rio.createWriter(RDFFormat.TURTLE, out)
        writer.writerConfig = wc
        Rio.write(model, writer)
    }
}
