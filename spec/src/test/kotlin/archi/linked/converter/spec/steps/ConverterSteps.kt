package archi.linked.converter.spec.steps

import io.cucumber.datatable.DataTable
import io.cucumber.java.After
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import org.eclipse.rdf4j.model.IRI
import io.cucumber.java.en.When
import org.eclipse.rdf4j.model.vocabulary.DCTERMS
import org.eclipse.rdf4j.model.vocabulary.PROV
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.model.vocabulary.SKOS
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Step definitions for the converter features.
 *
 * Kept deliberately thin: each step does one observable thing — write a file, run a command,
 * assert on the emitted graph. Anything cleverer belongs in [ConverterWorld] so the steps stay
 * readable next to the Gherkin.
 */
class ConverterSteps(private val world: ConverterWorld) {

    private val archNs = "https://meta.linked.archi/core#"
    private val archvisNs = "https://meta.linked.archi/core-vis#"

    // ── Given ────────────────────────────────────────────────────────────────

    @Given("a file {string} containing:")
    fun a_file_containing(path: String, content: String) {
        world.writeFile(path, content)
    }

    @When("the index {string} is replaced with:")
    fun the_index_is_replaced_with(path: String, content: String) {
        world.writeFile(path, content)
    }

    @Then("{string} records the view {string} for {string}")
    fun lock_records_view(lockPath: String, viewId: String, sourceKey: String) {
        val lock = java.io.File(world.workspace, lockPath)
        assertTrue(lock.isFile, "Expected $lockPath to exist")
        val text = lock.readText()
        val entry = text.substringAfter("$sourceKey:", "")
        assertTrue(entry.isNotEmpty(), "No entry for '$sourceKey' in:\n$text")
        assertContains(entry.lineSequence().take(3).joinToString("\n"), "view: $viewId", message = text)
    }

    @Given("a copy of {string} as {string} with {string} renamed to {string}")
    fun a_copy_with_replacement(source: String, target: String, from: String, to: String) {
        val original = world.writeFile(target, java.io.File(world.workspace, source).readText())
        original.writeText(original.readText().replace(from, to))
    }

    // ── When ─────────────────────────────────────────────────────────────────

    @When("I convert {string} with the index {string}")
    fun i_convert_with_index(inputs: String, index: String) {
        val notation = notationOf(inputs)
        world.run(
            notation,
            listOf("convert") + inputs.split(" ") + listOf(
                "--diagrams-index", index,
                "--diagrams-root", ".",
                "--base-iri", world.baseIri,
                "--format", "TRIG",
                "-o", "out.trig",
            ) + formatArgsFor(notation),
        )
        world.loadGraph("out.trig")
    }

    @When("I convert {string} with the index {string} and {string}")
    fun i_convert_with_index_and_options(inputs: String, index: String, extra: String) {
        val notation = notationOf(inputs)
        world.run(
            notation,
            listOf("convert") + inputs.split(" ") + listOf(
                "--diagrams-index", index,
                "--diagrams-root", ".",
                "--base-iri", world.baseIri,
                "--format", "TRIG",
                "-o", "out.trig",
            ) + extra.split(" ") + formatArgsFor(notation),
        )
        world.loadGraph("out.trig")
    }

    @When("I convert {string}")
    fun i_convert(inputs: String) {
        i_convert_with_options(inputs, "")
    }

    @When("I convert {string} with {string}")
    fun i_convert_with_options(inputs: String, extra: String) {
        val notation = notationOf(inputs)
        world.run(
            notation,
            listOf("convert") + inputs.split(" ") + listOf(
                "--base-iri", world.baseIri,
                "--format", "TRIG",
                "-o", "out.trig",
            ) + extra.split(" ").filter { it.isNotBlank() } + formatArgsFor(notation),
        )
        world.loadGraph("out.trig")
    }

    /**
     * `leanix2linkedarchi mapping-report`, which writes no graph.
     *
     * Its own step rather than a variant of `I convert`, because the whole point of the command is that it
     * reports without converting: an exit code and a table, and nothing on disk to load.
     */
    @When("I report the mapping of {string}")
    fun i_report_the_mapping_of(inputs: String) {
        i_report_the_mapping_of_with(inputs, "")
    }

    @When("I report the mapping of {string} with {string}")
    fun i_report_the_mapping_of_with(inputs: String, extra: String) {
        world.run(
            "leanix",
            listOf("mapping-report") + inputs.split(" ") +
                extra.split(" ").filter { it.isNotBlank() },
        )
    }

    @When("I render {string} with the index {string}")
    fun i_render_with_index(inputs: String, index: String) {
        i_render_with_index_and_options(inputs, index, "")
    }

    @When("I render {string} with the index {string} and {string}")
    fun i_render_with_index_and_options(inputs: String, index: String, extra: String) {
        world.run(
            notationOf(inputs),
            listOf("render") + inputs.split(" ") + listOf(
                "--diagrams-index", index,
                "--diagrams-root", ".",
                "--base-iri", world.baseIri,
                "-o", "svg",
            ) + extra.split(" ").filter { it.isNotBlank() },
        )
    }

    // ── Then: outcome of the run ─────────────────────────────────────────────

    @Then("the run succeeds")
    fun the_run_succeeds() {
        assertEquals(0, world.lastExitCode, "Expected exit 0. Output:\n${world.lastOutput}")
    }

    @Then("the run fails with exit code {int}")
    fun the_run_fails_with_exit_code(expected: Int) {
        assertEquals(expected, world.lastExitCode, "Output:\n${world.lastOutput}")
    }

    @Then("the output mentions {string}")
    fun the_output_mentions(fragment: String) {
        assertContains(world.lastOutput, fragment, message = "Output:\n${world.lastOutput}")
    }

    /** For a diagnostic that should stay quiet when the author has done nothing wrong. */
    @Then("the output does not mention {string}")
    fun the_output_does_not_mention(fragment: String) {
        assertFalse(
            world.lastOutput.contains(fragment),
            "Did not expect \"$fragment\" in output:\n${world.lastOutput}",
        )
    }

    @Then("nothing is written")
    fun nothing_is_written() {
        assertFalse(world.outputFileExists("out.trig"), "out.trig should not exist")
    }

    @Then("the model {string} does not exist")
    fun the_model_does_not_exist(modelPath: String) {
        assertFalse(
            world.graph.contains(world.iri(modelPath), RDF.TYPE, world.iri2(archNs, "Model")),
            "Did not expect <$modelPath> a arch:Model",
        )
    }

    // ── Then: the graph ──────────────────────────────────────────────────────

    @Then("the model {string} exists")
    fun the_model_exists(modelPath: String) {
        assertTrue(
            world.graph.contains(world.iri(modelPath), RDF.TYPE, world.iri2(archNs, "Model")),
            "Expected <$modelPath> a arch:Model. Subjects: ${world.graph.subjects()}",
        )
    }

    @Then("the views are:")
    fun the_views_are(table: DataTable) {
        val expected = table.asList().toSet()
        val actual = world.subjectsTyped(world.iri2(archNs, "View")).map { it.stringValue() }.toSet()
        assertEquals(expected.map { world.iri(it).stringValue() }.toSet(), actual)
    }

    @Then("each view is part of the model {string}")
    fun each_view_is_part_of_model(modelPath: String) {
        val isPartOf = world.iri2("http://purl.org/dc/terms/", "isPartOf")
        val model = world.iri(modelPath)
        val views = world.subjectsTyped(world.iri2(archNs, "View"))
        assertTrue(views.isNotEmpty(), "No arch:View found")
        views.forEach { view ->
            assertTrue(
                world.graph.contains(view, isPartOf, model),
                "<$view> is not dct:isPartOf <$model>",
            )
        }
    }

    /**
     * Counts `arch:QualifiedRelationship` subjects.
     *
     * Needed to say that bounding an id did not merge two arrows: a scheme that only truncated would
     * satisfy every length assertion while quietly collapsing two resources into one.
     */
    @Then("there are exactly {int} relationships")
    fun there_are_exactly_n_relationships(count: Int) {
        val relationships = world.subjectsTyped(world.iri2(archNs, "QualifiedRelationship"))
        assertEquals(count, relationships.size, "Relationships: $relationships")
    }

    /**
     * Counts `arch:View` subjects.
     *
     * Exists to be able to assert **zero**. A converter reading an inventory rather than a diagram has
     * no view to emit, and "no views" is a decision worth holding still rather than an absence nobody
     * would notice being filled in — see the LeanIX features.
     */
    @Then("there are exactly {int} views")
    fun there_are_exactly_n_views(count: Int) {
        val views = world.subjectsTyped(world.iri2(archNs, "View"))
        assertEquals(count, views.size, "Views: $views")
    }

    @Then("there is exactly one element {string}")
    fun exactly_one_element(elementPath: String) {
        val elements = world.subjectsTyped(world.iri2(archNs, "Element"))
            .filter { it.stringValue().endsWith(elementPath.substringAfterLast("/")) }
        assertEquals(
            listOf(world.iri(elementPath).stringValue()),
            elements.map { it.stringValue() },
            "Expected one element IRI",
        )
    }

    @Then("the element {string} is depicted in {int} views")
    fun element_depicted_in_views(elementPath: String, count: Int) {
        val archElement = world.iri2(archvisNs, "archElement")
        val nodes = world.graph.filter(null, archElement, world.iri(elementPath)).subjects()
        assertEquals(count, nodes.size, "Nodes pointing at <$elementPath>: $nodes")
    }

    /**
     * The relationship counterpart of [element_depicted_in_views], counting `archvis:Link`s.
     *
     * Needed because relationship identity is now something the contract has to be able to talk
     * about: one arrow drawn in two diagrams should be one `arch:QualifiedRelationship` with a link
     * in each view, and the only way to say "merged, not duplicated" is to count the links.
     */
    @Then("the relationship {string} is depicted in {int} views")
    fun relationship_depicted_in_views(relationshipPath: String, count: Int) {
        val archRelationship = world.iri2(archvisNs, "archRelationship")
        val links = world.graph.filter(null, archRelationship, world.iri(relationshipPath)).subjects()
        assertEquals(count, links.size, "Links pointing at <$relationshipPath>: $links")
    }

    /**
     * Asserts the resource carries exactly the given `skos:prefLabel` values, and no others.
     *
     * The contract needs to be able to say "one label" and not merely "no error", because when two
     * views spell one label differently the failure mode is a *valid-looking* graph carrying two
     * `skos:prefLabel` literals in one language — which SKOS forbids and which no exit code reveals.
     */
    @Then("the resource {string} has labels:")
    fun resource_has_labels(resourcePath: String, table: DataTable) {
        val subject = world.iri(resourcePath)
        val actual = world.graph.filter(subject, SKOS.PREF_LABEL, null)
            .objects().map { it.stringValue() }.sorted()
        assertEquals(table.asList().sorted(), actual, "skos:prefLabel values on <$subject>")
    }

    /**
     * The notation-native counterpart of [resource_has_labels], for any `…#name` / `…/name` predicate.
     *
     * BPMN keeps the label in `bpmn:name`, so reducing a duplicate spelling only in `skos:prefLabel`
     * would leave the native predicate carrying both — the same defect, one predicate along.
     */
    @Then("the resource {string} has native names:")
    fun resource_has_native_names(resourcePath: String, table: DataTable) {
        val subject = world.iri(resourcePath)
        val actual = world.graph.filter(subject, null, null)
            .filter { it.predicate.localName == "name" }
            .map { it.`object`.stringValue() }.sorted()
        assertEquals(table.asList().sorted(), actual, "native name values on <$subject>")
    }

    @Then("the named graphs are:")
    fun the_named_graphs_are(table: DataTable) {
        val expected = table.asList().map { world.iri(it).stringValue() }.toSet()
        assertEquals(expected, world.namedGraphs())
    }

    @Then("every folder IRI starts with {string}")
    fun every_folder_iri_starts_with(prefix: String) {
        val folders = world.subjectsTyped(world.iri2(archNs, "Folder"))
        assertTrue(folders.isNotEmpty(), "No arch:Folder found in the output")
        val expected = world.iri(prefix).stringValue()
        val wrong = folders.filterNot { it.stringValue().startsWith(expected) }
        assertTrue(wrong.isEmpty(), "Folders outside <$expected>: $wrong")
    }

    @Then("the folders are:")
    fun the_folders_are(table: DataTable) {
        val folders = world.subjectsTyped(world.iri2(archNs, "Folder"))
        assertTrue(folders.isNotEmpty(), "No arch:Folder found in the output")
        val names = folders.flatMap { folder ->
            world.statementsAbout(folder)
                .filter { it.predicate.stringValue() == "https://schema.org/name" }
                .map { it.`object`.stringValue() }
        }.toSet()
        assertEquals(table.asList().toSet(), names)
    }

    @Then("the named graphs include {string}")
    fun the_named_graphs_include(graphPath: String) {
        assertContains(world.namedGraphs(), world.iri(graphPath).stringValue())
    }

    @Then("the named graphs do not include {string}")
    fun the_named_graphs_do_not_include(graphPath: String) {
        val unwanted = world.iri(graphPath).stringValue()
        assertFalse(unwanted in world.namedGraphs(), "Named graphs: ${world.namedGraphs()}")
    }

    // ── Then: which graph a fact is in, and what that graph came from ────────

    /**
     * The graphs [subjectPath] is described in, provenance aside.
     *
     * Provenance is excluded because a concept is a subject there too — it carries
     * `prov:wasDerivedFrom` — and that is not what a scenario asking where a fact lives means.
     */
    private fun graphsHolding(subject: org.eclipse.rdf4j.model.IRI): Set<String> =
        world.graph.filter(subject, null, null).contexts()
            .filterNotNull().map { it.stringValue() }
            .filterNot { it.endsWith("/graph/provenance") }
            .toSet()

    private fun assertGraphsHolding(subject: org.eclipse.rdf4j.model.IRI, table: DataTable) {
        val expected = table.asList().map { world.iri(it).stringValue() }.toSet()
        assertEquals(expected, graphsHolding(subject), "graphs holding <$subject>")
    }

    @Then("{string} is stated in the graphs:")
    fun subject_is_stated_in_graphs(subjectPath: String, table: DataTable) =
        assertGraphsHolding(world.iri(subjectPath), table)

    @Then("the relationship noted {string} is stated in the graphs:")
    fun relationship_noted_is_stated_in_graphs(notation: String, table: DataTable) =
        assertGraphsHolding(world.relationshipNoted(notation), table)

    /**
     * That the named graph is described as a `prov:Bundle` derived from exactly the listed files.
     *
     * Files are named by their `schema:name` — the repository-relative path — not by the IRI of the
     * entity describing them: that IRI carries a commit sha, so a scenario cannot write it down. Same
     * reasoning as `the source entity`. Not `dct:source` either, which holds the forge blob IRI
     * whenever the run can build one and so varies with whether git provenance was asked for.
     */
    @Then("the graph {string} was lifted from:")
    fun graph_was_lifted_from(graphPath: String, table: DataTable) {
        val graph = world.iri(graphPath).stringValue()
        val sources = world.bundleSources()[graph]
        assertTrue(sources != null, "<$graph> is not described as a prov:Bundle. Described: ${world.bundleSources().keys}")
        val vf = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        val paths = sources.flatMap { entity ->
            world.statementsAbout(vf.createIRI(entity))
                .filter { it.predicate.stringValue() == "https://schema.org/name" }
                .map { it.`object`.stringValue() }
        }.toSet()
        assertEquals(table.asList().toSet(), paths, "what <$graph> was derived from")
    }

    @Then("{string} has {string} {string}")
    fun subject_has_predicate_value(subjectPath: String, predicate: String, value: String) {
        val statements = world.statementsAbout(world.iri(subjectPath))
            .filter { it.predicate.localName == predicate.substringAfterLast(":") }
            .map { it.`object`.stringValue() }
        assertContains(statements, value, "Statements about <$subjectPath>: $statements")
    }

    // ── Then: relationships, named by notation rather than by address ────────
    //
    // A relationship IRI is synthesised, and the synthesised segment is bounded: truncated with a
    // digest appended, because a name composed from two endpoint ids and a label has no length limit
    // and a filename does. A digest is not something a scenario can write down or a reader can check,
    // so these steps name the arrow by its published `skos:notation` instead. That is the better
    // specification regardless — it says which arrow is meant, not where it happens to live.

    @Then("the relationship noted {string} has {string} {string}")
    fun relationship_noted_has(notation: String, predicate: String, value: String) =
        relationshipHas(world.relationshipNoted(notation), predicate, value)

    @Then("the relationship noted {string} is not an {string}")
    fun relationship_noted_is_not_an(notation: String, type: String) =
        relationshipIsNotAn(world.relationshipNoted(notation), type)

    // The same, for a source that identifies its relationships itself: a LeanIX relation has an id,
    // published as `dcterms:identifier`, where a PlantUML arrow has only the name composed for it
    // (ADR 0012).

    @Then("the relationship identified {string} has {string} {string}")
    fun relationship_identified_has(identifier: String, predicate: String, value: String) =
        relationshipHas(world.relationshipIdentified(identifier), predicate, value)

    @Then("the relationship identified {string} is not an {string}")
    fun relationship_identified_is_not_an(identifier: String, type: String) =
        relationshipIsNotAn(world.relationshipIdentified(identifier), type)

    private fun relationshipHas(subject: IRI, predicate: String, value: String) {
        val statements = world.statementsAbout(subject)
            .filter { it.predicate.localName == predicate.substringAfterLast(":") }
            .map { it.`object`.stringValue() }
        assertContains(statements, value, "Statements about <$subject>: $statements")
    }

    private fun relationshipIsNotAn(subject: IRI, type: String) {
        val types = world.statementsAbout(subject)
            .filter { it.predicate == RDF.TYPE }
            .map { it.`object`.stringValue() }
        assertFalse(type in types, "<$subject> is typed $type; types: $types")
    }

    @Then("the relationship noted {string} is depicted in {int} views")
    fun relationship_noted_depicted_in_views(notation: String, count: Int) {
        val subject = world.relationshipNoted(notation)
        val archRelationship = world.iri2(archvisNs, "archRelationship")
        val links = world.graph.filter(null, archRelationship, subject).subjects()
        assertEquals(count, links.size, "Links pointing at <$subject>: $links")
    }

    /**
     * The notation-subject counterpart of [links_to_via].
     *
     * [relationship_noted_has] compares the object's `stringValue()` against the literal written in
     * the feature, which cannot express "the view this run minted" — a relative path would have to be
     * spelled out as an absolute IRI, pinning the base IRI into the scenario. This resolves the object
     * through [term] the way every other link assertion does.
     */
    @Then("the relationship noted {string} links to {string} via {string}")
    fun relationship_noted_links_to_via(notation: String, obj: String, predicate: String) {
        val subject = world.relationshipNoted(notation)
        assertTrue(
            world.graph.contains(subject, term(predicate), term(obj)),
            "Expected <$subject> <${term(predicate)}> <${term(obj)}>.\n" +
                "Statements about the subject: ${world.statementsAbout(subject)}",
        )
    }

    @Then("the relationship noted {string} has labels:")
    fun relationship_noted_has_labels(notation: String, table: DataTable) {
        val subject = world.relationshipNoted(notation)
        val actual = world.graph.filter(subject, SKOS.PREF_LABEL, null)
            .objects().map { it.stringValue() }.sorted()
        assertEquals(table.asList().sorted(), actual, "skos:prefLabel values on <$subject>")
    }

    /**
     * Asserts the id is bounded, and that the notation it was derived from is published.
     *
     * The pair is the whole point of the scheme: the address has to fit a filename, and the composed
     * name has to remain recoverable from the graph. Asserting only the first would let the converter
     * satisfy the length limit by discarding what the id meant.
     */
    @Then("the relationship noted {string} has an id within the filename limit")
    fun relationship_noted_id_is_bounded(notation: String) {
        val subject = world.relationshipNoted(notation)
        val segment = subject.stringValue().substringAfterLast("/")
        val bytes = segment.toByteArray().size
        assertTrue(bytes <= 255, "IRI segment is $bytes bytes: $segment")
        assertTrue(
            segment.startsWith(notation.take(40)),
            "the id should still be greppable from the notation: $segment",
        )
    }

    @Then("{string} has no {string}")
    fun subject_has_no_predicate(subjectPath: String, predicate: String) {
        val statements = world.statementsAbout(world.iri(subjectPath))
            .filter { it.predicate.localName == predicate.substringAfterLast(":") }
        assertTrue(statements.isEmpty(), "Expected no $predicate, found: $statements")
    }

    // ── Then: provenance nodes, named by role rather than by address ──────────
    //
    // The same reasoning as the relationship steps above. A provenance node's IRI carries a digest —
    // of the CI job or start time for a run, of the image reference for an agent, of the repository,
    // commit and path for a source — so it is not something a scenario can write down. ADR 0008 §3
    // declares these IRIs opaque and puts identity in the triples, so a scenario that pinned one would
    // be depending on exactly what the ADR tells consumers not to.

    private fun assertHas(role: String, subject: IRI, predicate: String, value: String) {
        val statements = world.statementsAbout(subject)
            .filter { it.predicate.localName == predicate.substringAfterLast(":") }
            .map { it.`object`.stringValue() }
        assertContains(statements, value, "Statements about $role <$subject>: $statements")
    }

    private fun assertHasNo(role: String, subject: IRI, predicate: String) {
        val statements = world.statementsAbout(subject)
            .filter { it.predicate.localName == predicate.substringAfterLast(":") }
        assertTrue(statements.isEmpty(), "Expected no $predicate on $role <$subject>, found: $statements")
    }

    @Then("the conversion run has {string} {string}")
    fun run_has(predicate: String, value: String) =
        assertHas("the conversion run", world.provenanceRun(), predicate, value)

    @Then("the conversion run has no {string}")
    fun run_has_no(predicate: String) =
        assertHasNo("the conversion run", world.provenanceRun(), predicate)

    @Then("the software agent has {string} {string}")
    fun agent_has(predicate: String, value: String) =
        assertHas("the software agent", world.provenanceAgent(), predicate, value)

    @Then("the software agent has no {string}")
    fun agent_has_no(predicate: String) =
        assertHasNo("the software agent", world.provenanceAgent(), predicate)

    @Then("the source entity has {string} {string}")
    fun source_has(predicate: String, value: String) =
        assertHas("the source entity", world.provenanceSource(), predicate, value)

    @Then("the source entity has no {string}")
    fun source_has_no(predicate: String) =
        assertHasNo("the source entity", world.provenanceSource(), predicate)

    @Then("{string} links to the conversion run via {string}")
    fun links_to_run_via(subject: String, predicate: String) = assertTrue(
        world.graph.contains(term(subject), term(predicate), world.provenanceRun()),
        "Expected <${term(subject)}> <${term(predicate)}> the conversion run.\n" +
            "Statements about the subject: ${world.statementsAbout(term(subject))}",
    )

    @Then("{string} links to the source entity via {string}")
    fun links_to_source_via(subject: String, predicate: String) = assertTrue(
        world.graph.contains(term(subject), term(predicate), world.provenanceSource()),
        "Expected <${term(subject)}> <${term(predicate)}> the source entity.\n" +
            "Statements about the subject: ${world.statementsAbout(term(subject))}",
    )

    @Then("the conversion provenance for {string} is in {string}")
    fun conversion_provenance_is_in(modelPath: String, graphPath: String) {
        val context = world.iri(graphPath)
        val model = world.iri(modelPath)
        val run = world.provenanceRun()
        val agent = world.provenanceAgent()
        val source = world.provenanceSource()
        val provenance = world.graph.filter(null, null, null, context)

        assertTrue(provenance.contains(run, RDF.TYPE, PROV.ACTIVITY))
        assertTrue(provenance.contains(run, PROV.WAS_ASSOCIATED_WITH, agent))
        assertTrue(provenance.contains(run, PROV.USED, source))
        assertTrue(provenance.contains(agent, RDF.TYPE, PROV.SOFTWARE_AGENT))
        assertTrue(provenance.contains(agent, world.iri2("https://schema.org/", "softwareVersion"), null))
        assertTrue(provenance.contains(source, RDF.TYPE, PROV.ENTITY))
        assertTrue(provenance.contains(model, PROV.WAS_GENERATED_BY, run))
        assertTrue(provenance.contains(model, PROV.WAS_DERIVED_FROM, source))
        assertTrue(provenance.contains(model, DCTERMS.SOURCE, null))
        for (resource in listOf(run, agent, source)) {
            assertEquals(setOf(context), world.graph.filter(resource, null, null).contexts())
        }
    }

    // ── Then: extension data ─────────────────────────────────────────────────
    //
    // These steps take terms rather than paths, because extension data is about IRIs that come
    // from *outside* the converter's own namespace. [term] resolves a CURIE against the prefixes
    // the feature's BPMN document declares, an absolute IRI as itself, and anything else against
    // the base IRI — which is what lets a scenario put a minted element IRI and a LeanIX factsheet
    // in the same sentence.

    // ── Then: the qualified relation pattern ─────────────────────────────────

    /**
     * That every relationship resource can be reached from the element it leaves.
     *
     * `arch:source` points *out* of a relationship, so without a predicate pointing *in* the resource
     * — and everything only it carries: its class, its labels, its lifecycle, its provenance — is
     * reachable only by scanning every `arch:source` in the graph. Core calls the inbound predicate one
     * of the representations every relationship gets, with `arch:hasQualifiedRelationship` as the
     * fallback where the metamodel names none, so "unreachable" is always a defect rather than a
     * consequence of a sparse mapping.
     *
     * Stated once, generically, because this is the invariant that decayed silently: converters were
     * added over time and each decided for itself whether to emit the hop, so four of six did not.
     */
    @Then("every relationship is reachable from its source")
    fun every_relationship_is_reachable() {
        val relationships = world.subjectsTyped(world.iri2(archNs, "QualifiedRelationship"))
        val unreachable = relationships.filter { world.inboundPredicatesOf(it).isEmpty() }
        assertTrue(
            unreachable.isEmpty(),
            "These relationships carry arch:source but nothing points at them, so they are " +
                "reachable only by scanning: $unreachable",
        )
    }

    /**
     * That the RDF 1.2 bridge is a genuine triple term and hangs off the relationship.
     *
     * Two failures this catches. A bridge written as an opaque `urn:rdf4j:triple:…` IRI — RDF4J's
     * pre-1.2 serialisation — parses without complaint and is unreadable by anything else. And a
     * bridge whose subject is not the relationship resource says nothing useful: `rdf:reifies` is what
     * ties the shortcut triple to the resource that describes it, so on any other subject it is noise.
     */
    @Then("every direct triple is bridged to its relationship")
    fun every_direct_triple_is_bridged() {
        val reifies = world.graph.filter(null, world.iri2(RDF.NAMESPACE, "reifies"), null).toList()
        assertTrue(reifies.isNotEmpty(), "No rdf:reifies statements found at all")
        val qualifiedRelationship = world.iri2(archNs, "QualifiedRelationship")
        val notTripleTerms = reifies.filterNot { it.`object` is org.eclipse.rdf4j.model.TripleTerm }
        assertTrue(
            notTripleTerms.isEmpty(),
            "rdf:reifies must carry an RDF 1.2 triple term, not an opaque IRI: $notTripleTerms",
        )
        val wrongSubject = reifies.filterNot {
            world.graph.contains(it.subject, RDF.TYPE, qualifiedRelationship)
        }
        assertTrue(
            wrongSubject.isEmpty(),
            "rdf:reifies must hang off the relationship resource: $wrongSubject",
        )
    }

    /**
     * The inbound half of the qualified relation pattern, with the relationship named by its notation.
     *
     * The mirror of `the relationship noted … links to … via …`. Needed as its own step because the
     * subject here is an *element* and the object is the relationship, and a relationship IRI is
     * synthesised and length-bounded so a feature cannot write it down — see [ConverterWorld.relationshipNoted].
     */
    @Then("{string} links to the relationship noted {string} via {string}")
    fun links_to_relationship_noted_via(subject: String, notation: String, predicate: String) =
        linksToRelationship(subject, world.relationshipNoted(notation), predicate)

    @Then("{string} does not link to the relationship noted {string} via {string}")
    fun does_not_link_to_relationship_noted_via(subject: String, notation: String, predicate: String) =
        doesNotLinkToRelationship(subject, world.relationshipNoted(notation), predicate)

    @Then("{string} links to the relationship identified {string} via {string}")
    fun links_to_relationship_identified_via(subject: String, identifier: String, predicate: String) =
        linksToRelationship(subject, world.relationshipIdentified(identifier), predicate)

    @Then("{string} does not link to the relationship identified {string} via {string}")
    fun does_not_link_to_relationship_identified_via(subject: String, identifier: String, predicate: String) =
        doesNotLinkToRelationship(subject, world.relationshipIdentified(identifier), predicate)

    private fun linksToRelationship(subject: String, relationship: IRI, predicate: String) {
        assertTrue(
            world.graph.contains(term(subject), term(predicate), relationship),
            "Expected <${term(subject)}> <${term(predicate)}> <$relationship>.\n" +
                "Statements about the subject: ${world.statementsAbout(term(subject))}",
        )
    }

    private fun doesNotLinkToRelationship(subject: String, relationship: IRI, predicate: String) {
        assertFalse(
            world.graph.contains(term(subject), term(predicate), relationship),
            "Did not expect <${term(subject)}> <${term(predicate)}> <$relationship>",
        )
    }

    @Then("{string} links to {string} via {string}")
    fun links_to_via(subject: String, obj: String, predicate: String) {
        assertTrue(
            world.graph.contains(term(subject), term(predicate), term(obj)),
            "Expected <${term(subject)}> <${term(predicate)}> <${term(obj)}>.\n" +
                "Statements about the subject: ${world.statementsAbout(term(subject))}",
        )
    }

    @Then("{string} does not link to {string} via {string}")
    fun does_not_link_to_via(subject: String, obj: String, predicate: String) {
        assertFalse(
            world.graph.contains(term(subject), term(predicate), term(obj)),
            "Did not expect <${term(subject)}> <${term(predicate)}> <${term(obj)}>",
        )
    }

    @Then("{string} has the literal {string} for {string}")
    fun has_literal_for(subject: String, value: String, predicate: String) {
        val objects = world.graph.filter(term(subject), term(predicate), null).objects()
        assertTrue(
            objects.any { it is org.eclipse.rdf4j.model.Literal && it.stringValue() == value },
            "Expected literal \"$value\" for <${term(predicate)}>, found: $objects",
        )
    }

    /**
     * Asserts a specific literal is absent while the predicate itself may still have a value.
     *
     * Distinct from "has no <predicate>": the interesting case is a predicate that *is* populated,
     * with the wrong thing — a label of `NULL`, say, where a real title was expected.
     */
    @Then("{string} does not have the literal {string} for {string}")
    fun has_not_literal_for(subject: String, value: String, predicate: String) {
        val objects = world.graph.filter(term(subject), term(predicate), null).objects()
        assertFalse(
            objects.any { it is org.eclipse.rdf4j.model.Literal && it.stringValue() == value },
            "Did not expect literal \"$value\" for <${term(predicate)}>, found: $objects",
        )
    }

    /**
     * Asserts the predicate has no IRI object — the shape of a value that could not be resolved.
     *
     * Distinct from having no statement at all: an unresolvable target is deliberately kept as a
     * literal so nothing authored is lost, and what matters is that it is not a link.
     */
    @Then("{string} has no IRI-valued {string}")
    fun has_no_iri_valued(subject: String, predicate: String) {
        val iris = world.graph.filter(term(subject), term(predicate), null).objects()
            .filterIsInstance<org.eclipse.rdf4j.model.IRI>()
        assertTrue(iris.isEmpty(), "Expected no IRI object for <${term(predicate)}>, found: $iris")
    }

    /** Asserts a predicate links to a node carrying exactly the given predicate/value pairs. */
    @Then("{string} has a {string} node with:")
    fun has_a_node_with(subject: String, predicate: String, table: DataTable) {
        val nodes = world.graph.filter(term(subject), term(predicate), null).objects()
        assertEquals(1, nodes.size, "Expected one <${term(predicate)}> node, found: $nodes")
        val node = nodes.single()
        assertTrue(
            node is org.eclipse.rdf4j.model.Resource,
            "A group should be a node so its parts stay together, was: $node",
        )
        val actual = world.graph.filter(node as org.eclipse.rdf4j.model.Resource, null, null)
            .associate { it.predicate.stringValue() to it.`object`.stringValue() }
        val expected = table.asLists().associate { (p, v) -> term(p).stringValue() to v }
        assertEquals(expected, actual, "Contents of the <${term(predicate)}> node")
    }

    /** A folder's ordered entries name [member] exactly once, at one position. */
    @Then("the folder {string} lists {string} once")
    fun folder_lists_once(folder: String, member: String) {
        val entries = world.graph.filter(term(folder), term("https://schema.org/itemListElement"), null).objects()
            .filterIsInstance<org.eclipse.rdf4j.model.Resource>()
            .filter { world.graph.contains(it, term("https://schema.org/item"), term(member)) }
        assertEquals(1, entries.size, "entries of <${term(folder)}> listing <${term(member)}>: $entries")
        val positions = world.graph.filter(entries.single(), term("https://schema.org/position"), null).objects()
        assertEquals(1, positions.size, "positions of ${entries.single()}: $positions")
    }

    /**
     * Every node has an IRI: a blank node is relabelled on every parse, so a merge cannot match a
     * triple about one and two runs of one conversion differ on every one of them.
     */
    @Then("no node in the graph is a blank node")
    fun no_blank_nodes() {
        fun blank(v: org.eclipse.rdf4j.model.Value?): Boolean = when (v) {
            is org.eclipse.rdf4j.model.BNode -> true
            is org.eclipse.rdf4j.model.TripleTerm -> blank(v.subject) || blank(v.`object`)
            else -> false
        }
        val offenders = world.graph.filter { blank(it.subject) || blank(it.`object`) || blank(it.context) }
        assertTrue(offenders.isEmpty(), "Statements with a blank node: ${offenders.take(5)}")
    }

    @Then("no IRI in the graph contains {string}")
    fun no_iri_contains(fragment: String) {
        val offenders = (world.graph.subjects() + world.graph.predicates() + world.graph.objects())
            .filterIsInstance<org.eclipse.rdf4j.model.IRI>()
            .map { it.stringValue() }
            .filter { it.contains(fragment) }
            .distinct()
        assertTrue(offenders.isEmpty(), "IRIs containing '$fragment': $offenders")
    }

    @Then("nothing in the graph has {string}")
    fun nothing_has_predicate(predicate: String) {
        val statements = world.graph.filter(null, term(predicate), null).toList()
        assertTrue(statements.isEmpty(), "Expected no <${term(predicate)}>, found: $statements")
    }

    @Then("{string} is in the graph")
    fun is_in_the_graph(subject: String) {
        assertTrue(
            world.graph.contains(term(subject), null, null),
            "Expected <${term(subject)}> to be a subject in the graph",
        )
    }

    @Then("{string} is not in the graph")
    fun is_not_in_the_graph(resource: String) {
        val iri = term(resource)
        assertFalse(
            world.graph.contains(iri, null, null) || world.graph.contains(null, null, iri),
            "Did not expect <$iri> in the graph",
        )
    }

    @Then("{string} is not an {string}")
    fun is_not_a_type(subject: String, type: String) {
        assertFalse(
            world.graph.contains(term(subject), RDF.TYPE, term(type)),
            "Did not expect <${term(subject)}> a <${term(type)}>",
        )
    }

    // ── Then: rendered files ─────────────────────────────────────────────────

    @Then("the rendered files are:")
    fun the_rendered_files_are(table: DataTable) {
        assertEquals(table.asList().sorted(), world.filesIn("svg"))
    }

    @After
    fun tearDown() {
        world.cleanUp()
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /**
     * Which converter a scenario's inputs belong to, from their extension.
     *
     * Only the *inputs* are inspected, never the index — a diagram index is always `.yaml` and is
     * passed as its own argument, so it cannot be mistaken for a Backstage catalog.
     *
     * `.json` is LeanIX: it is the only source here whose input is a JSON export, and its index is a
     * `.yaml` passed separately like every other converter's.
     */
    private fun notationOf(inputs: String) = when {
        inputs.contains(".bpmn") -> "bpmn"
        inputs.contains(".json") -> "leanix"
        inputs.contains(".yaml") || inputs.contains(".yml") -> "backstage"
        else -> "plantuml"
    }

    /** BPMN needs no extra flags; PlantUML labels are on by default in both. */
    private fun formatArgsFor(notation: String): List<String> = emptyList()

    /**
     * A term written in a feature, as an IRI.
     *
     * Three forms, so a scenario can name the converter's own IRIs and foreign ones in one
     * sentence without either being unreadable:
     *
     * - `skos:broader` — a CURIE, expanded against [PREFIXES]
     * - `https://leanix.example.com/factsheet/APP-x` — an absolute IRI, used as written
     * - `bpmn/geo/element/Task_Map` — a path, resolved against the base IRI
     *
     * [PREFIXES] deliberately duplicates the `xmlns` declarations in the feature's BPMN document
     * rather than reading them from it. The specs are checking that the converter resolved those
     * declarations correctly, so the expectation has to be stated independently — reading the
     * document for both sides would assert only that the converter agrees with itself.
     */
    private fun term(value: String): org.eclipse.rdf4j.model.IRI {
        val prefix = value.substringBefore(':', missingDelimiterValue = "")
        PREFIXES[prefix]?.let { return world.iri2(it, value.substringAfter(':')) }
        val vf = org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance()
        if (value.contains("://") || prefix == "urn") return vf.createIRI(value)
        return world.iri(value)
    }

    private companion object {
        /**
         * Prefixes the features use, mirroring what their BPMN documents declare.
         *
         * The first group is published vocabulary — the ontologies on `meta.linked.archi` and the
         * W3C ones — and is what the features link with. The second group is example graphs and a
         * consumer's own extension namespace, which stand in for whatever a real deployment uses.
         */
        val PREFIXES = mapOf(
            "arch" to "https://meta.linked.archi/core#",
            "archvis" to "https://meta.linked.archi/core-vis#",
            "am" to "https://meta.linked.archi/archimate3/onto#",
            "bpmn" to "https://meta.linked.archi/bpmn/onto#",
            // The DI half of the BPMN vocabulary is a separate namespace from the semantic half, and a
            // scenario needs it to talk about diagram interchange — a label's owner, for one.
            "bpmndi" to "https://meta.linked.archi/bpmn/di#",
            "skos" to "http://www.w3.org/2004/02/skos/core#",
            "owl" to "http://www.w3.org/2002/07/owl#",
            "rdf" to "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "dct" to "http://purl.org/dc/terms/",
            "bs" to "https://meta.linked.archi/backstage/onto#",
            // LeanIX publishes two live meta models and two metamodel manifests, so a scenario about
            // --meta-model needs all four to be able to say which one a run picked.
            "lmm" to "https://meta.linked.archi/leanix/onto#",
            "lmm3" to "https://meta.linked.archi/leanix/v3/onto#",
            "lmmmm" to "https://meta.linked.archi/leanix/metamodel#",
            // The published viewpoint catalogue, reached only by a diagram — an inventory export is not
            // a view, so it never names one.
            "lmmvp" to "https://meta.linked.archi/leanix/viewpoints#",
            "lmm3mm" to "https://meta.linked.archi/leanix/v3/metamodel#",
            // Not a LeanIX namespace: the LeanIX ontology reuses the Architecture Processes lifecycle
            // stages rather than minting its own, so they appear in converted output.
            "ap" to "https://meta.linked.archi/arch-processes#",
            "kg" to "https://example.org/graph/",
            "archi" to "https://example.org/archimate/",
            "lx" to "https://leanix.example.com/factsheet/",
            "vocab" to "https://example.org/vocab#",
        )
    }
}

/** Small helper so steps can name a vocabulary IRI without importing a value factory. */
private fun ConverterWorld.iri2(namespace: String, localName: String) =
    org.eclipse.rdf4j.model.impl.SimpleValueFactory.getInstance().createIRI(namespace, localName)
