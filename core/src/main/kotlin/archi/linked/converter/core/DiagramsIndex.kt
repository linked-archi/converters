package archi.linked.converter.core

import archi.linked.converter.core.extension.ExtensionAssertion
import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * One source file's place in the graph, resolved from a diagram-index entry.
 *
 * A source file becomes an `arch:View` inside an `arch:Model`, so identity has two levels:
 * [modelId] names the model that holds the elements, [viewId] names the diagram surface
 * inside it. They are different things and a converter needs both.
 *
 * @param modelId the `arch:Model` this file contributes to — one IRI namespace and one set
 *   of named graphs, shared by every view of the model
 * @param viewId the `arch:View` this file becomes, unique within [modelId]. Null only in the
 *   legacy flat schema, where the converter falls back to a notation-specific view id
 * @param modelTitle model-level title, from the enclosing `model:` / `models:` entry
 */
data class ModelMetadata(
    val modelId: String,
    val fileName: String,
    /**
     * The `status:` this entry declared, or null when it declared none.
     *
     * Null is not the same as [LifecycleState.PUBLISH]. Both are selected, but only a declared
     * state is published as `adms:status`: asserting that a diagram is `Completed` because
     * nobody said otherwise would put a claim in the graph that no author made. Read
     * [effectiveState] to decide whether to process the entry, this field to decide what to
     * emit about it.
     */
    val state: LifecycleState? = null,
    /**
     * The temporal reality this view describes, from `architectureState:` on the view entry.
     *
     * Not defaulted, unlike [state]: a repository that has never distinguished baseline from target
     * is not asserting that everything is baseline, so silence emits nothing. And not inherited from
     * the model either — see [modelArchitectureState].
     */
    val architectureState: ArchitectureState? = null,
    /**
     * The temporal reality the *model* describes, from `architectureState:` on the `model:` entry.
     *
     * A separate field rather than a default for its views, which is where this differs from
     * [state]. A `status:` on a model is only ever a default, because the ontology puts publication
     * status on the diagram; `arch:architectureState` is defined on a Model as readily as on a view,
     * and the core ontology's own example uses a Model as the subject. So each level states its own,
     * and a consumer asking about a view that says nothing follows `dct:isPartOf` to its model.
     */
    val modelArchitectureState: ArchitectureState? = null,
    val viewId: String? = null,
    val title: String? = null,
    val author: String? = null,
    val version: String? = null,
    val created: String? = null,
    val modified: String? = null,
    val description: String? = null,
    val modelTitle: String? = null,
    /**
     * Model IDs this model was previously published under, from `formerIds:` on the `model:` entry.
     *
     * In the flat schema the entry `id` is the model id, so its `formerIds:` land here.
     */
    val formerModelIds: List<String> = emptyList(),
    /**
     * View IDs this view was previously published under, from `formerIds:` on the view entry.
     *
     * The two levels are kept apart because a former ID is minted into an IRI and used as a
     * `render` filename, and the two levels produce different ones: a former model ID aliases
     * the model IRI, a former view ID aliases the view IRI and names a superseded SVG.
     *
     * A superseded ID is emitted as an alias of the current one, never minted for new content.
     * See [ADR 0003](../../../../../../../docs/architecture/decisions/0003-identity-change.md).
     */
    val formerViewIds: List<String> = emptyList(),
    /**
     * The id of the entry that replaces this one, from `supersededBy:`.
     *
     * Only meaningful on a superseded state: `deprecated` and `archived` say a diagram is on its
     * way out, and this says what to read instead. It is the useful half of a deprecation, and
     * without it a consumer can see that something is retired but not where to go.
     *
     * Read at the level the entry is, like [formerViewIds]: a view entry names another view of the
     * same model, a flat entry names another model.
     *
     * Distinct from [formerViewIds] in a way that matters for the triples emitted. A former id is
     * the *same* resource under a previous name, so it is aliased with `owl:sameAs`. A successor is
     * a *different* resource, so it gets `dct:isReplacedBy` and nothing that asserts identity.
     */
    val supersededBy: String? = null,
    /**
     * Prefix to namespace, from `prefixes:` at index or model level.
     *
     * Extension assertions written in the index are CURIEs, and YAML resolves nothing, so the
     * table has to be declared. Model-level entries override index-level ones.
     */
    val prefixes: Map<String, String> = emptyMap(),
    /**
     * Statements the index makes about individual elements, from `elements:` on the view entry.
     *
     * The index route to extension data, for a team that owns the pipeline rather than the source
     * files — see [ExtensionAssertion].
     */
    val assertions: List<ExtensionAssertion> = emptyList(),
    /**
     * Statements about the view itself, from `links:` / `data:` on the view entry.
     *
     * Separate from [assertions] because the subject is a different resource, not a different
     * element: these attach to the `arch:View` the entry selected, and the converter resolves them
     * against the view IRI rather than looking for an element of that name.
     *
     * This is the route for anything true of the diagram as a whole rather than of something drawn
     * in it — which architecture state it depicts, which viewpoint it conforms to, which decision
     * option it articulates.
     */
    val viewAssertions: List<ExtensionAssertion> = emptyList(),
    /**
     * Statements about the model, from `links:` / `data:` on the `model:` entry.
     *
     * Kept apart from [viewAssertions] for the same reason [formerModelIds] is kept apart from
     * [formerViewIds]: the two levels are different resources, and merging them would attach a
     * model-wide claim to every view under it. A model-level statement is written once, in the one
     * place the model is named.
     */
    val modelAssertions: List<ExtensionAssertion> = emptyList(),
) {
    /**
     * The view id to mint IRIs with, or null when the notation must supply its own.
     *
     * Prefer this over reading [viewId]: it keeps the "index wins, notation fills the gap"
     * rule in one place.
     */
    val effectiveViewId: String? get() = viewId

    /** The state that governs selection: the declared one, or the default when none was. */
    val effectiveState: LifecycleState get() = state ?: LifecycleState.DEFAULT

    /**
     * Previous names of the resource that names the rendered SVG.
     *
     * `render` writes `<viewId>.svg`, falling back to `<modelId>.svg` in the flat schema where
     * there is no view id. Whichever of the two supplies the name is the one whose former ids are
     * former filenames, so only those are worth writing a superseded copy for.
     */
    val formerOutputNames: List<String>
        get() = if (viewId != null) formerViewIds else formerModelIds
}

/**
 * Parses a diagram-index YAML file that controls which files are processed and gives each
 * one its model and view identity.
 *
 * A diagram is an `arch:View` inside an `arch:Model`, and the index says so directly. Name
 * the model once and list its views:
 *
 * ```yaml
 * model:
 *   id: order-domain
 *   title: Order Domain
 * views:
 *   - id: order-flow
 *     file: processes/order-flow.puml
 *     status: publish
 *     title: Order Flow
 *   - id: fulfilment-flow
 *     file: processes/fulfilment-flow.puml
 * ```
 *
 * or list several models, each with its own views:
 *
 * ```yaml
 * models:
 *   - id: order-domain
 *     title: Order Domain
 *     views:
 *       - id: order-flow
 *         file: processes/order-flow.puml
 *   - id: payments
 *     views:
 *       - id: payment-authorisation
 *         file: payments/payment-auth.puml
 * ```
 *
 * Every view of a model converts into that model's namespace and named graphs, so an element
 * drawn in two views is one resource.
 *
 * ### Legacy flat schema
 *
 * ```yaml
 * diagrams:
 *   - id: my-model
 *     file: path/to/diagram.ext
 *     status: publish
 * ```
 *
 * Still accepted, and still means one model per file — the `id` is the **model** id and the
 * notation supplies the view id. Kept because changing its meaning would move every IRI in
 * every index that uses it. New indexes should use `model:` / `models:`, where the two ids
 * are named separately.
 *
 * Both ids are validated as slugs ([ID_PATTERN]) because each becomes an unescaped IRI path
 * segment and, for the view id, a `render` filename. Within one index a file may appear once,
 * a model id once, and a view id once per model.
 */
object DiagramsIndex {

    /**
     * Permitted shape of an `id`: lowercase alphanumerics, then `-`, `_` or `.`.
     *
     * The restriction is deliberate rather than cosmetic. An `id` becomes an unescaped
     * IRI path segment in [IriMinting] and an unescaped filename in the `render`
     * commands, so anything outside this set breaks one or both:
     *  - space, `%`: not legal in an IRI, and awkward in a published URL
     *  - `#`, `?`: silently truncate the IRI into a fragment or query
     *  - `/`, `..`: add IRI path segments and escape the SVG output directory
     *  - uppercase: distinct IRIs that collide on case-insensitive filesystems
     */
    val ID_PATTERN = Regex("^[a-z0-9][a-z0-9._-]*$")

    /**
     * Parses [file] and returns the entries whose state is in [included].
     *
     * Unselected entries are dropped only after the whole file has been validated: an id is an
     * identity and a status is a publication decision, so a broken one should surface on the run
     * that introduced it, not on the later run that first tried to publish it.
     */
    fun parse(
        file: File,
        included: Set<LifecycleState> = LifecycleState.DEFAULT_SELECTION,
    ): List<ModelMetadata> {
        require(file.exists()) { "Diagrams index not found: ${file.absolutePath}" }
        @Suppress("UNCHECKED_CAST")
        val root = Yaml().load<Map<String, Any>>(file.readText()) ?: return emptyList()
        val entries = parseGrouped(root, file) ?: parseFlat(root, file)
        validateEntries(entries, file)
        return entries.filter { it.effectiveState in included }
    }

    /**
     * Reads the model/view schema, or returns null when this file does not use it.
     *
     * Recognised by shape rather than a version marker: `model:` with `views:`, or `models:`
     * whose entries carry `views:`. `models:` without nesting is the legacy flat list under
     * an old alias, so it falls through to [parseFlat].
     */
    @Suppress("UNCHECKED_CAST")
    private fun parseGrouped(root: Map<String, Any>, source: File): List<ModelMetadata>? {
        val singleModel = root["model"] as? Map<String, Any>
        if (singleModel != null) {
            val views = root["views"] as? List<Map<String, Any>>
            require(views != null) {
                "Index ${source.absolutePath} declares 'model:' but no 'views:'. A model is a " +
                    "container: list the diagrams it holds under 'views:'."
            }
            return modelViews(singleModel, views, source, root)
        }
        val models = (root["models"] as? List<Map<String, Any>>)
            ?.takeIf { list -> list.any { it.containsKey("views") } }
            ?: return null
        return models.flatMap { model ->
            val views = model["views"] as? List<Map<String, Any>>
            require(views != null) {
                "Model '${model["id"]}' in ${source.absolutePath} has no 'views:'. Once one entry " +
                    "under 'models:' lists views, the whole file is read that way, so every entry " +
                    "needs them — the flat 'id: … file: …' form cannot be mixed in."
            }
            modelViews(model, views, source, root)
        }
    }

    private fun modelViews(
        model: Map<String, Any>,
        views: List<Map<String, Any>>,
        source: File,
        indexRoot: Map<String, Any>,
    ): List<ModelMetadata> {
        val modelId = model["id"]?.toString()
        require(modelId != null) {
            "A model entry in ${source.absolutePath} has no 'id'. The model id names the " +
                "arch:Model and its IRI namespace, so it cannot be inferred."
        }
        return views.mapNotNull { v ->
            val viewId = v["id"]?.toString() ?: return@mapNotNull null
            val fileName = v["file"]?.toString() ?: return@mapNotNull null
            ModelMetadata(
                modelId = modelId,
                viewId = viewId,
                fileName = fileName,
                // A model-level `status:` is a default for its views, so one setting can retire a
                // whole model without touching every view under it.
                state = state(v["status"] ?: model["status"], fileName, source),
                // Not merged, unlike `status:`: each level describes itself. See ModelMetadata.
                architectureState = architectureState(
                    v["architectureState"], "'$fileName' in ${source.absolutePath}",
                ),
                modelArchitectureState = architectureState(
                    model["architectureState"], "model '$modelId' in ${source.absolutePath}",
                ),
                // View metadata describes the diagram; model metadata is the fallback, so a
                // model-wide author does not have to be repeated on every view.
                title = v["title"]?.toString(),
                author = v["author"]?.toString() ?: model["author"]?.toString(),
                version = v["version"]?.toString() ?: model["version"]?.toString(),
                created = v["created"]?.toString() ?: model["created"]?.toString(),
                modified = v["modified"]?.toString() ?: model["modified"]?.toString(),
                description = v["description"]?.toString() ?: model["description"]?.toString(),
                modelTitle = model["title"]?.toString(),
                // Not merged: `formerIds:` on the model supersedes the model id, on the view the
                // view id. Merging them would alias a model IRI with a view's previous name.
                formerModelIds = formerIds(model),
                formerViewIds = formerIds(v),
                supersededBy = v["supersededBy"]?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                // Declared once for the whole index, refined per model. A view does not get its
                // own table: prefixes are a vocabulary, and a vocabulary that changed per diagram
                // would make the same CURIE mean different things in one model's graph.
                prefixes = prefixes(indexRoot) + prefixes(model),
                assertions = elementAssertions(v, "${source.name} (view '$viewId')"),
                // About the diagram, not about anything drawn in it.
                viewAssertions = ownAssertions(v, viewId, "${source.name} (view '$viewId')"),
                // Written once on `model:`, and carried on every view of it so a converter that
                // only ever sees one view still has the model-level statements to emit. The
                // subject is the model, so emitting them from each view is idempotent.
                modelAssertions = ownAssertions(model, modelId, "${source.name} (model '$modelId')"),
            )
        }
    }

    /** The `prefixes:` table on [owner], or empty when it declares none. */
    @Suppress("UNCHECKED_CAST")
    private fun prefixes(owner: Map<String, Any>?): Map<String, String> =
        (owner?.get("prefixes") as? Map<Any?, Any?>)
            ?.entries
            ?.mapNotNull { (k, v) ->
                val prefix = k?.toString()?.trim()?.removeSuffix(":")?.takeIf { it.isNotEmpty() }
                val namespace = v?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                if (prefix == null || namespace == null) null else prefix to namespace
            }
            ?.toMap()
            .orEmpty()

    /**
     * The `elements:` block on a view entry, as assertions.
     *
     * ```yaml
     * elements:
     *   OrderService:
     *     links:
     *       am:realizes: kg:CAP-OrderManagement
     *       am:serves: { target: lx:APP-order-api, direction: Backward }
     *     data:
     *       x:costCentre: CC-4711
     * ```
     *
     * `links:` and `data:` are separate because the difference is not inferable: `CC-4711` is a
     * literal and `CAP-1` is an element id, and both are bare strings. Saying which is meant is
     * one word from the author and removes a guess from the converter.
     *
     * A block of the wrong shape is refused rather than skipped, for the reason spelled out in
     * [linksAndData]: an index key the converter silently discarded is indistinguishable from one it
     * never had, and that is the failure mode hardest to notice in a graph. `elements:` written as a
     * list is the common way to get here, because a list of records is what most YAML schemas use
     * and nothing said this one is keyed by subject.
     */
    @Suppress("UNCHECKED_CAST")
    private fun elementAssertions(
        view: Map<String, Any>,
        origin: String,
    ): List<ExtensionAssertion> {
        val raw = view["elements"] ?: return emptyList()
        val elements = raw as? Map<Any?, Any?>
        require(elements != null) {
            "Malformed 'elements:' in $origin: expected a mapping keyed by element, got " +
                "${describeShape(raw)}. Write:\n" +
                "  elements:\n" +
                "    OrderService:\n" +
                "      links:\n" +
                "        am:realizes: kg:CAP-OrderManagement\n" +
                "      data:\n" +
                "        x:costCentre: CC-4711"
        }

        return elements.flatMap { (rawSubject, rawBody) ->
            val subject = rawSubject?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@flatMap emptyList()
            val body = rawBody as? Map<Any?, Any?>
            require(body != null) {
                "Malformed entry for '$subject' under 'elements:' in $origin: expected 'links:' " +
                    "and/or 'data:', got ${describeShape(rawBody)}."
            }
            linksAndData(body, subject, origin)
        }
    }

    /**
     * What arrived, in the words an author would use, for a message about the wrong shape.
     *
     * Naming the shape rather than the Kotlin type: someone reading this wrote YAML and has never
     * heard of `ArrayList`, and "a list" is the word that points at the line to change.
     */
    private fun describeShape(value: Any?): String = when (value) {
        null -> "nothing"
        is List<*> -> "a list of ${value.size} item(s)"
        is Map<*, *> -> "a mapping"
        else -> "a single value ('$value')"
    }

    /**
     * The `links:` / `data:` blocks written directly on [owner], about [owner] itself.
     *
     * ```yaml
     * views:
     *   - id: target-payments
     *     file: target-payments.puml
     *     links:
     *       arch:architectureState: arch:Target
     *       arch:inView: { target: kg:ReadReplicas, direction: Backward }
     *     data:
     *       x:reviewedBy: Jane Doe
     * ```
     *
     * The same two blocks `elements:` uses, one level up, so a statement about the diagram is
     * written the same way as a statement about something in it. [subject] is the entry's own id
     * rather than an element name; the converter resolves it to the view or model IRI, so nothing
     * here has to know how those are minted.
     */
    private fun ownAssertions(
        owner: Map<String, Any>?,
        subject: String,
        origin: String,
    ): List<ExtensionAssertion> {
        @Suppress("UNCHECKED_CAST")
        val body = owner as? Map<Any?, Any?> ?: return emptyList()
        return linksAndData(body, subject, origin)
    }

    /**
     * Reads a `links:` / `data:` pair out of [body] as assertions about [subject].
     *
     * Shared by `elements:`, view entries and `model:` entries, so a direction token or a
     * multi-valued predicate behaves identically wherever it is written. `links:` and `data:` stay
     * separate because the difference is not inferable: `CC-4711` is a literal and `CAP-1` is an
     * element id, and both are bare strings. Saying which is meant is one word from the author and
     * removes a guess from the converter.
     */
    private fun linksAndData(
        body: Map<Any?, Any?>,
        subject: String,
        origin: String,
    ): List<ExtensionAssertion> {
        val assertions = mutableListOf<ExtensionAssertion>()
        for ((kind, isLiteral) in listOf("links" to false, "data" to true)) {
            val raw = body[kind] ?: continue
            // Refused rather than skipped, on the same reasoning as the malformed value below. A
            // `links:` written as a list of `{predicate, target}` records reads perfectly well to a
            // person and matched nothing here, so the run emitted the file's other triples and said
            // nothing about the statements it had dropped.
            val statements = raw as? Map<Any?, Any?>
            require(statements != null) {
                "Malformed '$kind:' on '$subject' in $origin: expected a mapping of predicate to " +
                    "target, got ${describeShape(raw)}. Write:\n" +
                    "  $kind:\n" +
                    (if (isLiteral) "    x:costCentre: CC-4711" else "    am:realizes: kg:CAP-1") +
                    "\nOne predicate may repeat by giving it a list of targets."
            }
            for ((rawPredicate, rawTarget) in statements) {
                val predicate = rawPredicate?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: continue
                // One predicate can point at several things, so a value may be a list. A map
                // carries a direction alongside the target.
                val targets = when (rawTarget) {
                    is List<*> -> rawTarget
                    else -> listOf(rawTarget)
                }
                for (target in targets) {
                    // A map is the `{ target: …, direction: … }` form. One without `target:` is
                    // refused rather than skipped, because the shape it is usually reached by is a
                    // value YAML read as a mapping when the author meant a literal — `{n/a}`, or
                    // anything else starting with `{`. Skipping it drops the statement and says
                    // nothing, which is the failure mode hardest to notice in a graph.
                    if (target is Map<*, *>) require(target["target"] != null) {
                        "Malformed value for '$predicate' on '$subject' in $origin: a mapping with " +
                            "no 'target:' — got ${target.keys}. Write " +
                            "'$predicate: { target: …, direction: … }', or quote the value if it " +
                            "was meant as a literal: YAML reads anything starting with '{' as a " +
                            "mapping."
                    }
                    val (value, direction) = when (target) {
                        is Map<*, *> -> target["target"]?.toString() to target["direction"]?.toString()
                        else -> target?.toString() to null
                    }
                    val resolved = value?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    assertions += ExtensionAssertion.of(
                        subject = subject,
                        predicate = predicate,
                        target = resolved,
                        rawDirection = direction,
                        objectIsLiteral = isLiteral,
                        origin = origin,
                    )
                }
            }
        }
        return assertions
    }

    /**
     * The `status:` on an entry as a [LifecycleState], or null when it declared none.
     *
     * Failing here rather than in [validateEntries] keeps the raw token out of [ModelMetadata]:
     * downstream code should never see a status it has to interpret for itself, which is how the
     * free string went unnoticed for so long.
     */
    private fun state(raw: Any?, fileName: String, source: File): LifecycleState? =
        raw?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
            LifecycleState.parse(token) { "'$fileName' in ${source.absolutePath}" }
        }

    /**
     * The `architectureState:` on an entry as an [ArchitectureState], or null when it declared none.
     *
     * Parsed here for the same reason [state] is: a closed vocabulary should reach the rest of the
     * converter as a type, never as a token someone downstream has to interpret.
     *
     * @param describe what to name in a failure — an entry's file, or a model's id
     */
    private fun architectureState(raw: Any?, describe: String): ArchitectureState? =
        raw?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
            ArchitectureState.parse(token) { describe }
        }

    /** The legacy flat schema: one entry per file, and the entry `id` is the model id. */
    @Suppress("UNCHECKED_CAST")
    private fun parseFlat(root: Map<String, Any>, source: File): List<ModelMetadata> {
        val diagrams = (root["diagrams"] ?: root["models"]) as? List<Map<String, Any>>
            ?: return emptyList()
        return diagrams.mapNotNull { m ->
            val modelId = m["id"]?.toString() ?: return@mapNotNull null
            val fileName = m["file"]?.toString() ?: return@mapNotNull null
            ModelMetadata(
                modelId = modelId,
                // No view id: one file is one model here, so the notation names the view.
                viewId = null,
                fileName = fileName,
                state = state(m["status"], fileName, source),
                // One file is one model here, so the entry's own value is the model's. Nothing
                // lands in `architectureState`: there is no view for the index to describe.
                modelArchitectureState = architectureState(
                    m["architectureState"], "'$fileName' in ${source.absolutePath}",
                ),
                title = m["title"]?.toString(),
                author = m["author"]?.toString(),
                version = m["version"]?.toString(),
                created = m["created"]?.toString(),
                modified = m["modified"]?.toString(),
                description = m["description"]?.toString(),
                // The entry id is the model id here, so its former ids are former model ids.
                formerModelIds = formerIds(m),
                supersededBy = m["supersededBy"]?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                prefixes = prefixes(root) + prefixes(m),
                assertions = elementAssertions(m, "${source.name} (entry '$modelId')"),
                // One file is one model here and there is no view entry, so `links:`/`data:` on the
                // entry are statements about the model. Nothing lands in viewAssertions: the
                // notation names the view, so this schema has no view for the index to describe.
                modelAssertions = ownAssertions(m, modelId, "${source.name} (model '$modelId')"),
            )
        }
    }

    /** `formerIds: [a, b]` or a single `formerIds: a`, on a view or on its model. */
    private fun formerIds(entry: Map<String, Any>): List<String> =
        when (val raw = entry["formerIds"]) {
            null -> emptyList()
            is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            else -> listOf(raw.toString().trim()).filter { it.isNotEmpty() }
        }

    private fun validateEntries(entries: List<ModelMetadata>, source: File) {
        val malformed = entries.filter { e ->
            !ID_PATTERN.matches(e.modelId) || (e.viewId != null && !ID_PATTERN.matches(e.viewId))
        }
        require(malformed.isEmpty()) {
            "Invalid id(s) in ${source.absolutePath}: " +
                malformed.joinToString(", ") { e ->
                    val bad = if (ID_PATTERN.matches(e.modelId)) "view id '${e.viewId}'"
                              else "model id '${e.modelId}'"
                    "$bad (file: ${e.fileName})"
                } +
                ". Model and view ids become IRI path segments, and a view id also names the " +
                "rendered SVG, so both must match ${ID_PATTERN.pattern} — lowercase letters and " +
                "digits, optionally with '-', '_' or '.'."
        }
        // A former id is minted into an alias IRI and, for a view, written as a superseded SVG
        // filename, so it is held to the same shape as a current one. An unchecked '../x' here
        // would write outside the render output directory.
        val malformedFormer = entries.flatMap { e ->
            (e.formerModelIds + e.formerViewIds).filterNot(ID_PATTERN::matches).map { it to e }
        }
        require(malformedFormer.isEmpty()) {
            "Invalid formerIds in ${source.absolutePath}: " +
                malformedFormer.joinToString(", ") { (bad, e) -> "'$bad' (file: ${e.fileName})" } +
                ". A former id is published as an alias IRI and as a superseded SVG name, so it " +
                "must match ${ID_PATTERN.pattern} like any other id."
        }
        // In the grouped schema a model id repeats across its own views, which is the point.
        // What must not repeat is a view id within one model, or a model id used as a whole
        // model by one entry and as a shared container by another.
        val duplicateViewIds = entries
            .filter { it.viewId != null }
            .groupBy { it.modelId to it.viewId }
            .filterValues { it.size > 1 }
        require(duplicateViewIds.isEmpty()) {
            "Duplicate view id(s) in ${source.absolutePath}: " +
                duplicateViewIds.entries.joinToString(", ") { (key, dupes) ->
                    "'${key.second}' in model '${key.first}' (files: ${dupes.joinToString(", ") { it.fileName }})"
                } +
                ". A view id must be unique within its model: two views sharing one collapse onto " +
                "the same IRIs and overwrite each other's SVG."
        }
        val duplicateModelIds = entries
            .filter { it.viewId == null }
            .groupBy { it.modelId }
            .filterValues { it.size > 1 }
        require(duplicateModelIds.isEmpty()) {
            "Duplicate model id(s) in ${source.absolutePath}: " +
                duplicateModelIds.entries.joinToString(", ") { (id, dupes) ->
                    "'$id' (files: ${dupes.joinToString(", ") { it.fileName }})"
                } +
                ". In the flat schema each entry is its own model, so an id cannot repeat. To put " +
                "several diagrams in one model, list them as views of it under 'model:'/'models:'."
        }
        validateSuccession(entries, source)
        // No check for "a model declared both ways" is needed: an index is read as grouped or as
        // flat, never both, so every entry from one parse has a view id or none of them does.
        // Mixing the schemas in one file is caught earlier, when the flat-looking entry turns
        // out to have no `views:`.
        // The index is keyed by file, so a repeated file keeps only the last entry: the
        // earlier one would render nothing and mint nothing.
        val duplicateFiles = entries.groupBy { normalizePath(it.fileName) }.filterValues { it.size > 1 }
        require(duplicateFiles.isEmpty()) {
            "Duplicate file(s) in ${source.absolutePath}: " +
                duplicateFiles.entries.joinToString(", ") { (_, dupes) ->
                    "'${dupes.first().fileName}' (ids: ${dupes.joinToString(", ") { it.describeId() }})"
                } +
                ". Each file must appear once: only the last entry for a file takes effect, so " +
                "the other ids would be silently ignored. To publish one diagram under a second " +
                "name, copy or link the rendered SVG instead."
        }
    }

    /**
     * Checks every `supersededBy:` against the index it sits in.
     *
     * A successor is published as `dct:isReplacedBy`, which consumers follow to find what to read
     * instead. All four rules below exist so that following it terminates somewhere real: an
     * unresolvable, self-referential or circular successor is worse than none, because it sends a
     * consumer looking for a resource that is not there or never stops.
     */
    private fun validateSuccession(entries: List<ModelMetadata>, source: File) {
        val declared = entries.filter { it.supersededBy != null }
        if (declared.isEmpty()) return

        // The level rule: a view entry's successor is another view of the same model, a flat
        // entry's successor is another model. Keyed accordingly so a lookup cannot cross levels.
        val byKey = entries.associateBy { it.successionKey() }

        val malformed = declared.filterNot { ID_PATTERN.matches(it.supersededBy!!) }
        require(malformed.isEmpty()) {
            "Invalid supersededBy in ${source.absolutePath}: " +
                malformed.joinToString(", ") { "'${it.supersededBy}' (file: ${it.fileName})" } +
                ". A successor id is minted into an IRI like any other, so it must match " +
                "${ID_PATTERN.pattern}."
        }

        val selfReferential = declared.filter { it.supersededBy == (it.viewId ?: it.modelId) }
        require(selfReferential.isEmpty()) {
            "Self-referential supersededBy in ${source.absolutePath}: " +
                selfReferential.joinToString(", ") { "'${it.supersededBy}' (file: ${it.fileName})" } +
                ". An entry cannot replace itself. To rename one, declare the previous id under " +
                "formerIds: — that is the same resource, this is a different one."
        }

        val unresolved = declared.filterNot { it.successorKey() in byKey }
        require(unresolved.isEmpty()) {
            "Unresolved supersededBy in ${source.absolutePath}: " +
                unresolved.joinToString(", ") { e ->
                    "'${e.supersededBy}' (file: ${e.fileName})"
                } +
                ". The successor must be another entry in the same index, at the same level — a " +
                "view is replaced by a view of its model, a flat entry by another flat entry. " +
                "Without that the emitted dct:isReplacedBy would point at an IRI nothing mints."
        }

        // Only a retired entry has a successor. "Current, and also replaced" is not a state a
        // consumer can act on, and it usually means the two entries are the wrong way round.
        val notRetired = declared.filterNot { it.effectiveState.retired }
        require(notRetired.isEmpty()) {
            "supersededBy on a current entry in ${source.absolutePath}: " +
                notRetired.joinToString(", ") { e ->
                    "'${e.fileName}' is '${e.effectiveState.id}'"
                } +
                ". Only a retired diagram has a successor, so the entry needs " +
                LifecycleState.entries.filter { it.retired }.joinToString(" or ") { "'${it.id}'" } +
                ". Did the two entries get swapped?"
        }

        // The successor has to be something that has actually been released. It is converted either
        // way now, so this is not about a dangling IRI — it is about the advice being wrong:
        // "read this instead" pointing at unfinished work sends a reader somewhere its own author
        // is not ready to stand behind.
        val unpublishedSuccessor = declared.mapNotNull { e ->
            byKey[e.successorKey()]?.takeIf { !it.effectiveState.published }?.let { e to it }
        }
        require(unpublishedSuccessor.isEmpty()) {
            "supersededBy points at an unpublished entry in ${source.absolutePath}: " +
                unpublishedSuccessor.joinToString(", ") { (from, to) ->
                    "'${from.fileName}' -> '${to.supersessionName()}' which is '${to.effectiveState.id}'"
                } +
                ". A successor is what a consumer is sent to instead, so it has to be released: " +
                "'${LifecycleState.PUBLISHED.joinToString("', '") { it.id }}'."
        }

        detectSuccessionCycle(declared, byKey, source)
    }

    /**
     * Refuses a `supersededBy:` chain that loops back on itself.
     *
     * A consumer following `dct:isReplacedBy` to the current resource would never stop, and the
     * cycle means no entry in it is actually current.
     */
    private fun detectSuccessionCycle(
        declared: List<ModelMetadata>,
        byKey: Map<String, ModelMetadata>,
        source: File,
    ) {
        declared.forEach { start ->
            val path = mutableListOf(start)
            var step = start
            val seen = mutableSetOf(step.successionKey())
            while (true) {
                val next = byKey[step.successorKey()] ?: return@forEach
                if (!seen.add(next.successionKey())) {
                    require(false) {
                        "Circular supersededBy in ${source.absolutePath}: " +
                            (path + next).joinToString(" -> ") { it.viewId ?: it.modelId } +
                            ". Following dct:isReplacedBy would never reach a current entry."
                    }
                }
                path += next
                step = next.takeIf { it.supersededBy != null } ?: return@forEach
            }
        }
    }

    /** Identity of an entry for succession lookup, at the level succession is declared. */
    private fun ModelMetadata.successionKey(): String =
        if (viewId != null) "$modelId/$viewId" else modelId

    /** The id an entry is referred to by in a `supersededBy:`. */
    private fun ModelMetadata.supersessionName(): String = viewId ?: modelId

    /** The key [supersededBy] refers to, at the same level as [successionKey]. */
    private fun ModelMetadata.successorKey(): String =
        if (viewId != null) "$modelId/$supersededBy" else supersededBy.orEmpty()

    private fun ModelMetadata.describeId(): String =
        if (viewId != null) "$modelId/$viewId" else modelId

    /** Collapses equivalent spellings of one path (`./a/x.bpmn`, `a/./x.bpmn`) onto one key. */
    internal fun normalizePath(path: String): String =
        try {
            File(path).toPath().normalize().toString()
        } catch (_: Exception) {
            path
        }

    /**
     * The single entry point every command uses: parses [index] (if given) and binds it to
     * the [root] its `file:` paths are relative to.
     *
     * Going through one factory is what keeps `convert` and `render` agreeing on which
     * files an index selects and which `id` each one gets. A null [index] yields a
     * selection that includes everything and supplies no metadata, which is the
     * no-index case.
     */
    fun select(
        index: File?,
        root: File?,
        included: Set<LifecycleState> = LifecycleState.DEFAULT_SELECTION,
    ): DiagramSelection {
        if (index == null) return DiagramSelection.unindexed()
        val all = parse(index, LifecycleState.entries.toSet())
        val (selected, withheld) = all.partition { it.effectiveState in included }
        return DiagramSelection(selected, withheld, root ?: index.parentFile)
    }
}

/**
 * A parsed diagram index bound to the directory its `file:` paths resolve against.
 *
 * Resolving an input file to its entry is subtle enough to be worth having in one place:
 * an index may spell a path relative to the root (`processes/order.bpmn`) or as a bare
 * file name (`order.bpmn`), and every command has to accept both. Before this existed,
 * BPMN `convert` matched bare names only, PlantUML `convert` relative paths only, and
 * `render` both — so the same index file selected different diagrams depending on which
 * command read it, and a non-match was silently "nothing to do".
 */
class DiagramSelection private constructor(
    private val byPath: Map<String, ModelMetadata>,
    private val byUniqueName: Map<String, ModelMetadata>,
    private val root: File?,
    /** True when an index was supplied, i.e. when the index decides which files are processed. */
    val isIndexed: Boolean,
    /**
     * Entries the index lists but this run's state selection left out.
     *
     * Kept rather than discarded because "not selected" is sometimes worth saying out loud. An
     * entry that was published before and is withheld now is a link about to break, and only the
     * excluded set knows which entries those are.
     */
    val withheld: List<ModelMetadata> = emptyList(),
) {

    internal constructor(
        entries: List<ModelMetadata>,
        withheld: List<ModelMetadata>,
        root: File?,
    ) : this(
        byPath = entries.associateBy { DiagramsIndex.normalizePath(it.fileName) },
        // A bare name is only a safe fallback key while it identifies one entry: two
        // entries named x.bpmn in different directories must not resolve to either.
        byUniqueName = entries.groupBy { File(it.fileName).name }
            .filterValues { it.size == 1 }
            .mapValues { (_, single) -> single.first() },
        root = root,
        isIndexed = true,
        withheld = withheld,
    )

    /** The entries the index selected, in file order. Empty when no index was supplied. */
    val entries: Collection<ModelMetadata> get() = byPath.values

    /**
     * Path of [file] relative to the index root, or its bare name when it lies outside
     * the root. Also used to mirror the index layout in the `render` output directory.
     */
    fun pathOf(file: File): String {
        val base = root ?: return file.name
        return try {
            base.toPath().toAbsolutePath().normalize()
                .relativize(file.toPath().toAbsolutePath().normalize())
                .toString()
        } catch (_: Exception) {
            file.name
        }
    }

    /** The index entry for [file], matched by relative path first, then by bare name. */
    fun metadataFor(file: File): ModelMetadata? =
        byPath[DiagramsIndex.normalizePath(pathOf(file))] ?: byUniqueName[file.name]

    /** Whether [file] should be processed: everything when unindexed, listed entries otherwise. */
    fun includes(file: File): Boolean = !isIndexed || metadataFor(file) != null

    companion object {
        internal fun unindexed() = DiagramSelection(emptyMap(), emptyMap(), null, isIndexed = false)
    }
}
