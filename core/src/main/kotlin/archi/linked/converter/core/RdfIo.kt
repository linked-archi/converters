package archi.linked.converter.core

import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.Resource
import org.eclipse.rdf4j.model.Statement
import org.eclipse.rdf4j.rio.Rio
import org.eclipse.rdf4j.rio.WriterConfig
import org.eclipse.rdf4j.rio.helpers.BasicWriterSettings
import org.eclipse.rdf4j.rio.helpers.JSONLDSettings
import java.io.File
import java.io.OutputStream

/**
 * Shared RDF I/O utilities for writing models to files or streams.
 *
 * Parser and writer factories are registered via the RDF4J service files bundled
 * in this module's `META-INF/services/` (merged into every converter's shadow JAR
 * by `mergeServiceFiles()`). No programmatic registration is required.
 */
object RdfIo {

    /**
     * Writes the RDF [model] to [output] file using the given [format].
     */
    fun write(model: Model, output: File, format: OutputFormat, prettyPrint: Boolean = false) {
        output.parentFile?.mkdirs()
        output.outputStream().buffered().use { out ->
            write(model, out, format, prettyPrint)
        }
    }

    /**
     * Writes every artifact in [specs] from the one [model].
     *
     * The model is built once and filtered per spec, which is the whole reason this exists: running
     * the converter once per artifact repeats the parse and the type mapping, and — more importantly —
     * gives each file its own `prov:generatedAtTime`, so several files from one publish disagree about
     * when they were made.
     *
     * @param nsCore core namespace in use, needed by the profiles that recognise `arch:View`
     * @param nsCoreVis likewise for `archvis:` geometry terms
     * @param report called once per artifact written, for the run log
     * @return each spec with the triple count actually written, in the order given
     */
    fun writeAll(
        model: Model,
        specs: List<OutputSpec>,
        // Defaulted because only some converters expose `--ns-core`; the rest have never allowed the
        // namespace to differ, so repeating the literal in each command would be duplication with no
        // corresponding freedom. Those that do expose it pass their own value.
        nsCore: String = ConversionOptions.NS_CORE_DEFAULT,
        nsCoreVis: String = ConversionOptions.NS_CORE_VIS_DEFAULT,
        prettyPrint: Boolean = false,
        report: (OutputSpec, Int) -> Unit = { _, _ -> },
    ): List<Pair<OutputSpec, Int>> {
        // Filtered results are cached by profile, so two artifacts differing only in serialization —
        // the common `.trig` plus `.ttl` pair — filter once rather than twice.
        val byProfile = mutableMapOf<ViewProfile, Model>()
        return specs.map { spec ->
            val filtered = byProfile.getOrPut(spec.profile) { spec.profile.apply(model, nsCore, nsCoreVis) }
            write(filtered, spec.file, spec.format, prettyPrint)
            report(spec, filtered.size)
            spec to filtered.size
        }
    }

    /**
     * Writes the RDF [model] to an [OutputStream] using the given [format].
     */
    fun write(model: Model, out: OutputStream, format: OutputFormat, prettyPrint: Boolean = false) {
        val wc = WriterConfig()
            .set(BasicWriterSettings.PRETTY_PRINT, prettyPrint)
            .set(BasicWriterSettings.INLINE_BLANK_NODES, false)
            .set(BasicWriterSettings.XSD_STRING_TO_PLAIN_LITERAL, true)
            .set(JSONLDSettings.COMPACT_ARRAYS, true)

        val writer = Rio.createWriter(format.rdfFormat, out)
        writer.writerConfig = wc
        writer.startRDF()
        model.namespaces.forEach { writer.handleNamespace(it.prefix, it.name) }
        groupedByGraph(model).forEach { writer.handleStatement(it) }
        writer.endRDF()
    }

    /**
     * [model]'s statements, gathered so all of one named graph's are consecutive.
     *
     * TriG opens a new `<graph> { … }` block whenever the context changes between consecutive
     * statements, and an emitter interleaves graphs as a matter of course: a concept's own facts go to
     * the semantic graph, its folder membership to the model graph, then the next concept does the same.
     * Written in model order that produces one block *per concept* — measured at 8 blocks for 3 entities,
     * and over a thousand on a real catalog. Every block repeats the full graph IRI, which inflates the
     * file, makes a diff unreadable, and invites the conclusion that the conversion emitted thousands of
     * graphs when it emitted six.
     *
     * Grouping is not sorting: within a graph the emitter's own order is preserved, and the graphs
     * themselves keep first-appearance order. So the output stays deterministic for an unchanged input,
     * which `--run-timestamp commit` depends on, and no statement moves between graphs.
     *
     * Applies to every format. A quad format gains the block structure; a flattening one is unaffected,
     * since it discards the context anyway and the relative order of its statements is unchanged.
     */
    private fun groupedByGraph(model: Model): List<Statement> {
        val byContext = LinkedHashMap<Resource?, MutableList<Statement>>()
        for (statement in model) byContext.getOrPut(statement.context) { mutableListOf() }.add(statement)
        return byContext.values.flatten()
    }
}
