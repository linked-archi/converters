package archi.linked.converter.core.validation

import org.eclipse.rdf4j.common.exception.ValidationException
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.BooleanLiteral
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.RDF4J
import org.eclipse.rdf4j.model.vocabulary.SHACL
import org.eclipse.rdf4j.repository.RepositoryConnection
import org.eclipse.rdf4j.repository.RepositoryException
import org.eclipse.rdf4j.repository.sail.SailRepository
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.sail.memory.MemoryStore
import org.eclipse.rdf4j.sail.shacl.ShaclSail
import java.io.InputStream

/**
 * A lazily-openable RDF input (data, shapes or ontology) with its serialization format.
 *
 * [open] is a factory so the same descriptor can be consumed once by the validator
 * without the caller holding streams open.
 */
data class RdfInput(
    val label: String,
    val format: RDFFormat,
    val open: () -> InputStream
)

/**
 * Result of a SHACL validation run.
 *
 * @property conforms true when the data satisfies every shape.
 * @property report the SHACL validation report model (present only when [conforms] is false).
 * @property coverage how much of the shape graph actually applied to the data.
 */
data class ValidationOutcome(
    val conforms: Boolean,
    val report: Model? = null,
    val coverage: ShapeCoverage = ShapeCoverage.UNKNOWN
)

/**
 * How many of the shape graph's declared targets actually matched something in the data.
 *
 * This distinguishes a meaningful "conforms" from a **vacuous** pass, where the shapes
 * describe classes that never occur in the data (typically a namespace/version mismatch
 * between the shapes and the converter output). Without this, a validation run that
 * checked nothing at all is indistinguishable from one that checked everything.
 *
 * @property declaredTargetClasses distinct `sh:targetClass` values found in the shape graph.
 * @property matchedTargetClasses those target classes with at least one instance in the data.
 */
data class ShapeCoverage(
    val declaredTargetClasses: Int,
    val matchedTargetClasses: Int
) {
    companion object {
        /** Coverage could not be determined. */
        val UNKNOWN = ShapeCoverage(-1, -1)
    }

    val known: Boolean get() = declaredTargetClasses >= 0

    /**
     * True when the shape graph declared class targets but none of them matched the data,
     * meaning no constraint was actually exercised.
     */
    val vacuous: Boolean get() = known && declaredTargetClasses > 0 && matchedTargetClasses == 0

    /**
     * True when the shape graph contains no `sh:targetClass` at all.
     *
     * This is not necessarily an error — shapes may target via `sh:targetSubjectsOf`,
     * `sh:targetObjectsOf` or `sh:targetNode` — but it does mean class-based coverage
     * cannot be confirmed, and it is the signature of accidentally loading an ontology
     * (or any non-shape graph) as the shape graph.
     */
    val noClassTargets: Boolean get() = known && declaredTargetClasses == 0
}

/**
 * Shared SHACL validation engine used by every converter's `validate` subcommand.
 *
 * The engine is deliberately notation-agnostic: callers supply the data to check,
 * the SHACL shape graph(s) and any supporting ontologies (used for RDFS subclass
 * reasoning). Where those inputs come from — a local file, a bundled classpath
 * resource or a cached remote download — is the caller's concern (see [RdfResources]).
 */
object ShaclValidator {

    /**
     * Validates [data] against [shapes], optionally loading [ontologies] first so that
     * RDFS subclass reasoning can see the class hierarchy.
     *
     * @param rdfsReasoning enable `rdfs:subClassOf` reasoning in the SHACL sail.
     * @throws java.io.IOException / parse errors are propagated to the caller.
     */
    fun validate(
        data: RdfInput,
        shapes: List<RdfInput>,
        ontologies: List<RdfInput> = emptyList(),
        rdfsReasoning: Boolean = true,
        deactivatedShapes: Collection<IRI> = emptyList()
    ): ValidationOutcome {
        require(shapes.isNotEmpty()) { "At least one SHACL shapes source is required." }

        val shaclSail = ShaclSail(MemoryStore())
        shaclSail.isRdfsSubClassReasoning = rdfsReasoning
        val repo = SailRepository(shaclSail)
        repo.init()
        try {
            repo.connection.use { conn ->
                // 1. Load shapes into the dedicated SHACL shapes graph.
                conn.begin()
                for (s in shapes) {
                    s.open().use { ins -> conn.add(ins, "", s.format, RDF4J.SHACL_SHAPE_GRAPH) }
                }
                // Switch off individually excluded shapes using SHACL's own mechanism, so the
                // shape set stays intact and only the listed shapes stop being enforced.
                for (shape in deactivatedShapes) {
                    conn.add(shape, SHACL.DEACTIVATED, BooleanLiteral.TRUE, RDF4J.SHACL_SHAPE_GRAPH)
                }
                conn.commit()

                // Record which classes the shapes target, for the coverage check in step 3.
                // Deactivated shapes are skipped: they enforce nothing, so counting their
                // targets would overstate how much of the shape set actually applied.
                val targetClasses = mutableSetOf<IRI>()
                conn.getStatements(null, SHACL.TARGET_CLASS, null, false, RDF4J.SHACL_SHAPE_GRAPH).use { res ->
                    while (res.hasNext()) {
                        val st = res.next()
                        val obj = st.`object`
                        if (obj is IRI && st.subject !in deactivatedShapes) targetClasses.add(obj)
                    }
                }

                // 2. Load supporting ontologies (class hierarchy for reasoning) into the default graph.
                if (ontologies.isNotEmpty()) {
                    conn.begin()
                    for (o in ontologies) {
                        o.open().use { ins -> conn.add(ins, "", o.format) }
                    }
                    conn.commit()
                }

                // 3. Add the data under bulk validation; commit triggers validation.
                conn.begin(ShaclSail.TransactionSettings.ValidationApproach.Bulk)
                data.open().use { ins -> conn.add(ins, "", data.format) }

                // Determine shape coverage while both shapes and data are visible to this
                // transaction, so a vacuous pass can be reported alongside the result.
                val coverage = measureCoverage(conn, targetClasses)

                return try {
                    conn.commit()
                    ValidationOutcome(conforms = true, coverage = coverage)
                } catch (e: RepositoryException) {
                    val cause = e.cause
                    if (cause is ValidationException) {
                        ValidationOutcome(
                            conforms = false,
                            report = cause.validationReportAsModel(),
                            coverage = coverage
                        )
                    } else {
                        throw e
                    }
                }
            }
        } finally {
            repo.shutDown()
        }
    }

    /**
     * Counts how many of the shapes' [targetClasses] have at least one instance in the
     * currently loaded data. Inferred types are included so RDFS subclass reasoning counts.
     */
    private fun measureCoverage(conn: RepositoryConnection, targetClasses: Set<IRI>): ShapeCoverage {
        if (targetClasses.isEmpty()) return ShapeCoverage(0, 0)
        val matched = targetClasses.count { cls ->
            conn.hasStatement(null, RDF.TYPE, cls, true)
        }
        return ShapeCoverage(declaredTargetClasses = targetClasses.size, matchedTargetClasses = matched)
    }
}
