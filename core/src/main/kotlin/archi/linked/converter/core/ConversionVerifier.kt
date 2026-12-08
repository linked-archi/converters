package archi.linked.converter.core

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF

/**
 * Shared verification utilities for validating converter output against
 * the Linked.Archi foundational ontology contract.
 *
 * These checks correspond to the SPARQL queries in the converter development guide
 * but operate directly on the in-memory RDF4J [Model] for fast validation
 * without requiring a SPARQL engine.
 */
object ConversionVerifier {

    private val vf = SimpleValueFactory.getInstance()

    data class VerificationResult(
        val passed: Boolean,
        val issues: List<String>
    ) {
        companion object {
            fun pass() = VerificationResult(true, emptyList())
            fun fail(issues: List<String>) = VerificationResult(false, issues)
        }
    }

    /**
     * Runs all standard verification checks on a converter output model.
     *
     * @param model the RDF model produced by a converter
     * @param nsCore core namespace (default: https://meta.linked.archi/core#)
     * @param nsCoreVis core-vis namespace (default: https://meta.linked.archi/core-vis#)
     * @return aggregated verification result
     */
    fun verify(
        model: Model,
        nsCore: String = ConversionOptions.NS_CORE_DEFAULT,
        nsCoreVis: String = ConversionOptions.NS_CORE_VIS_DEFAULT
    ): VerificationResult {
        val issues = mutableListOf<String>()

        issues.addAll(checkRelationshipsHaveEndpoints(model, nsCore))
        issues.addAll(checkViewNodesHaveView(model, nsCoreVis))
        issues.addAll(checkViewLinksHaveSourceTarget(model, nsCoreVis))
        issues.addAll(checkNoGeneratedIris(model))
        issues.addAll(checkAllDiagramsHaveNodes(model, nsCore, nsCoreVis))
        issues.addAll(checkNoBlankNodes(model))

        return if (issues.isEmpty()) VerificationResult.pass()
        else VerificationResult.fail(issues)
    }

    /**
     * The subset of [verify] a converter is *wholly* answerable for, run on every conversion.
     *
     * These say that the graph is structurally complete: a relationship has both its ends, a view
     * node belongs to a view, a view link has both of its — and that every node in it is named, no
     * blank node anywhere. No legitimate input can make them fail — if one does, the converter is
     * wrong, not the file. That is what makes them safe to run unasked and worth reporting by name.
     *
     * The other two checks in [verify] are deliberately left out, because both have honest causes:
     *
     * - [checkNoGeneratedIris] flags `_gen_` IRIs, which BPMN mints legitimately for elements a file
     *   left unidentified (see `architecture/identifiers.md`). It is a smell worth looking at in a
     *   test, not a defect worth warning about on every run.
     * - [checkAllDiagramsHaveNodes] flags an empty diagram, which is the author's doing and a
     *   perfectly convertible input.
     *
     * Deliberately *not* a duplicate of SHACL. The shapes check the same endpoint rule and more
     * besides, but they run later, against a merged graph, with the ontology loaded — by which point
     * the answer to "which file caused this" is a search. These run in the process that built the
     * triples, so the report can name the input.
     */
    fun checkOwnContract(
        model: Model,
        nsCore: String = ConversionOptions.NS_CORE_DEFAULT,
        nsCoreVis: String = ConversionOptions.NS_CORE_VIS_DEFAULT,
    ): List<String> =
        checkRelationshipsHaveEndpoints(model, nsCore) +
            checkViewNodesHaveView(model, nsCoreVis) +
            checkViewLinksHaveSourceTarget(model, nsCoreVis) +
            checkNoBlankNodes(model)

    /**
     * Runs [checkOwnContract] and hands each issue to [warn], as a converter's last act before it
     * writes.
     *
     * A warning rather than a failure, because these report a defect in the *converter*. The author
     * of the input cannot fix one, so stopping their pipeline would withhold output they can still
     * use in exchange for a problem only we can repair. Loud enough to raise a bug, quiet enough not
     * to hold a build hostage.
     *
     * @param sourceDescription what was converted, so the warning names it
     * @return the issues found, for a caller that wants to do more than warn
     */
    fun reportOwnContract(
        model: Model,
        sourceDescription: String,
        nsCore: String = ConversionOptions.NS_CORE_DEFAULT,
        nsCoreVis: String = ConversionOptions.NS_CORE_VIS_DEFAULT,
        warn: (String) -> Unit,
    ): List<String> {
        val issues = checkOwnContract(model, nsCore, nsCoreVis)
        if (issues.isNotEmpty()) {
            warn(
                "$sourceDescription produced ${issues.size} structurally incomplete " +
                    "resource(s) — this is a converter defect, please report it: " +
                    issues.take(MAX_REPORTED).joinToString("; ") +
                    if (issues.size > MAX_REPORTED) " (and ${issues.size - MAX_REPORTED} more)" else ""
            )
        }
        return issues
    }

    /** Enough to diagnose, few enough to read. */
    private const val MAX_REPORTED = 10

    /**
     * Verify every relationship has exactly one `arch:source` and one `arch:target`.
     *
     * Both directions of "exactly one" are worth checking, and the second catches a different fault
     * from the first. A missing endpoint is an incomplete emission. **Two** endpoints under one
     * predicate means two distinct edges were minted onto one IRI, so the graph holds one resource
     * asserting it runs between two different pairs — and a consumer reading it gets an edge that was
     * never authored.
     *
     * That happens whenever a relationship's local id does not distinguish the edges it is derived
     * from, and it is the fault [ADR 0005](../../../../../../../docs/architecture/decisions/0005-plantuml-relationship-identity.md)
     * settled for PlantUML. A per-file counter is the usual cause: the id namespace is per model, so
     * two files contributing to one model each restart at 1 and their first relationships collide.
     * Checking here catches it in any converter, over the merged model, on the run that produced it.
     */
    fun checkRelationshipsHaveEndpoints(model: Model, nsCore: String): List<String> {
        val qualRel = vf.createIRI(nsCore, "QualifiedRelationship")
        val source = vf.createIRI(nsCore, "source")
        val target = vf.createIRI(nsCore, "target")

        val issues = mutableListOf<String>()
        val rels = model.filter(null, RDF.TYPE, qualRel).subjects()
        for (rel in rels) {
            if (rel !is IRI) continue
            val sources = model.filter(rel, source, null).objects()
            val targets = model.filter(rel, target, null).objects()
            if (sources.isEmpty()) issues.add("Relationship ${rel.localName} missing arch:source")
            if (targets.isEmpty()) issues.add("Relationship ${rel.localName} missing arch:target")
            if (sources.size > 1) issues.add(
                "Relationship ${rel.localName} has ${sources.size} arch:source values " +
                    "(${sources.joinToString(", ") { shortName(it) }}) — two relationships were " +
                    "minted onto one IRI, so its local id does not tell them apart"
            )
            if (targets.size > 1) issues.add(
                "Relationship ${rel.localName} has ${targets.size} arch:target values " +
                    "(${targets.joinToString(", ") { shortName(it) }}) — two relationships were " +
                    "minted onto one IRI, so its local id does not tell them apart"
            )
        }
        return issues
    }

    /** The tail of an IRI, or the value itself, for naming an endpoint in a message. */
    private fun shortName(value: org.eclipse.rdf4j.model.Value): String =
        (value as? IRI)?.localName ?: value.stringValue()

    /**
     * Verify all archvis:ArchNode instances have archvis:view pointing to a valid IRI.
     */
    fun checkViewNodesHaveView(model: Model, nsCoreVis: String): List<String> {
        val archNode = vf.createIRI(nsCoreVis, "ArchNode")
        val archVisView = vf.createIRI(nsCoreVis, "view")

        val issues = mutableListOf<String>()
        val nodes = model.filter(null, RDF.TYPE, archNode).subjects()
        for (node in nodes) {
            if (node !is IRI) continue
            val hasView = model.contains(node, archVisView, null)
            if (!hasView) issues.add("ArchNode ${node.localName} missing archvis:view")
        }
        return issues
    }

    /**
     * Verify all archvis:Link instances have archvis:source and archvis:target.
     */
    fun checkViewLinksHaveSourceTarget(model: Model, nsCoreVis: String): List<String> {
        val archLink = vf.createIRI(nsCoreVis, "Link")
        val archVisSource = vf.createIRI(nsCoreVis, "source")
        val archVisTarget = vf.createIRI(nsCoreVis, "target")

        val issues = mutableListOf<String>()
        val links = model.filter(null, RDF.TYPE, archLink).subjects()
        for (link in links) {
            if (link !is IRI) continue
            val hasSrc = model.contains(link, archVisSource, null)
            val hasTgt = model.contains(link, archVisTarget, null)
            if (!hasSrc) issues.add("Link ${link.localName} missing archvis:source")
            if (!hasTgt) issues.add("Link ${link.localName} missing archvis:target")
        }
        return issues
    }

    /**
     * Verify no `_gen_` IRIs remain in the output (all anonymous elements should have parent-derived IRIs).
     */
    fun checkNoGeneratedIris(model: Model): List<String> {
        val genIris = model.subjects()
            .filterIsInstance<IRI>()
            .filter { it.stringValue().contains("_gen_") }
            .take(10) // limit reporting

        return if (genIris.isEmpty()) emptyList()
        else genIris.map { "Generated IRI found: ${it.stringValue()}" }
    }

    /**
     * Verify no statement has a blank node — as subject, object, graph, or inside a triple term.
     *
     * Every node a converter writes as part of another resource has an IRI ([PartIri]): a blank node
     * is relabelled on every parse, so a merge cannot match a triple about one and two runs of one
     * conversion differ on every one of them.
     */
    fun checkNoBlankNodes(model: Model): List<String> {
        fun blank(v: org.eclipse.rdf4j.model.Value?): Boolean = when (v) {
            is org.eclipse.rdf4j.model.BNode -> true
            is org.eclipse.rdf4j.model.TripleTerm -> blank(v.subject) || blank(v.`object`)
            else -> false
        }
        return model.asSequence()
            .filter { blank(it.subject) || blank(it.`object`) || blank(it.context) }
            .take(10) // limit reporting
            .map { "blank node in ${it.subject} ${it.predicate} ${it.`object`} — every node needs an IRI" }
            .toList()
    }

    /**
     * Verify all arch:Diagram instances have at least one archvis:ArchNode pointing to them.
     */
    fun checkAllDiagramsHaveNodes(model: Model, nsCore: String, nsCoreVis: String): List<String> {
        val diagram = vf.createIRI(nsCore, "Diagram")
        val archVisView = vf.createIRI(nsCoreVis, "view")

        val issues = mutableListOf<String>()
        val diagrams = model.filter(null, RDF.TYPE, diagram).subjects()
        for (d in diagrams) {
            if (d !is IRI) continue
            val hasNodes = model.contains(null, archVisView, d)
            if (!hasNodes) issues.add("Diagram ${d.localName} has no view nodes")
        }
        return issues
    }

    /**
     * Counts of key entity types in the model, useful for smoke-test assertions.
     */
    fun countEntities(model: Model, nsCore: String, nsCoreVis: String): EntityCounts {
        val element = vf.createIRI(nsCore, "Element")
        val qualRel = vf.createIRI(nsCore, "QualifiedRelationship")
        val diagram = vf.createIRI(nsCore, "Diagram")
        val folder = vf.createIRI(nsCore, "Folder")
        val archNode = vf.createIRI(nsCoreVis, "ArchNode")
        val link = vf.createIRI(nsCoreVis, "Link")

        return EntityCounts(
            elements = model.filter(null, RDF.TYPE, element).subjects().size,
            relationships = model.filter(null, RDF.TYPE, qualRel).subjects().size,
            diagrams = model.filter(null, RDF.TYPE, diagram).subjects().size,
            folders = model.filter(null, RDF.TYPE, folder).subjects().size,
            viewNodes = model.filter(null, RDF.TYPE, archNode).subjects().size,
            viewLinks = model.filter(null, RDF.TYPE, link).subjects().size,
            totalTriples = model.size
        )
    }

    data class EntityCounts(
        val elements: Int,
        val relationships: Int,
        val diagrams: Int,
        val folders: Int,
        val viewNodes: Int,
        val viewLinks: Int,
        val totalTriples: Int
    )
}
