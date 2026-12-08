package archi.linked.converter.structurizr

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.slf4j.LoggerFactory
import java.io.File

/**
 * Parses a Structurizr workspace JSON file into a [StructurizrModel].
 *
 * Structurizr workspace JSON structure:
 * ```json
 * {
 *   "name": "...",
 *   "description": "...",
 *   "model": {
 *     "people": [...],
 *     "softwareSystems": [
 *       { "id": "1", "name": "...", "containers": [
 *         { "id": "2", "name": "...", "components": [...] }
 *       ]}
 *     ],
 *     "deploymentNodes": [
 *       { "id": "20", "name": "AWS", "environment": "Production",
 *         "children": [ { "id": "21", "name": "eu-west-1", "instances": "3",
 *           "infrastructureNodes": [...],
 *           "containerInstances": [ { "id": "22", "containerId": "3" } ] } ] }
 *     ],
 *     "customElements": [
 *       { "id": "30", "name": "Amazon S3", "metadata": "Infrastructure" }
 *     ]
 *   },
 *   "views": {
 *     "systemLandscapeViews": [...],
 *     "systemContextViews": [...],
 *     "containerViews": [...],
 *     "componentViews": [...],
 *     "deploymentViews": [...]
 *   }
 * }
 * ```
 *
 * @param report where to send a message a user needs to see, not only a log reader. Used for the
 *   constructs the published vocabulary cannot express yet, which are silently absent from the
 *   output otherwise.
 */
class StructurizrParser(
    private val report: (String) -> Unit = {},
) {

    private val log = LoggerFactory.getLogger(StructurizrParser::class.java)
    private val gson = Gson()

    fun parse(file: File, modelId: String): StructurizrModel {
        val root = gson.fromJson(file.readText(), JsonObject::class.java)
        val model = root.getAsJsonObject("model") ?: JsonObject()
        val views = root.getAsJsonObject("views") ?: JsonObject()

        val elements = mutableListOf<C4Element>()
        val relationships = mutableListOf<C4Relationship>()

        // Parse people
        model.getAsJsonArray("people")?.forEach { p ->
            val person = p.asJsonObject
            elements.add(parseElement(person, C4ElementType.PERSON, null))
            parseRelationships(person, relationships)
        }

        // Parse software systems (with nested containers and components)
        model.getAsJsonArray("softwareSystems")?.forEach { s ->
            val system = s.asJsonObject
            val systemId = system.get("id")?.asString ?: return@forEach
            elements.add(parseElement(system, C4ElementType.SOFTWARE_SYSTEM, null))
            parseRelationships(system, relationships)

            // Containers
            system.getAsJsonArray("containers")?.forEach { c ->
                val container = c.asJsonObject
                val containerId = container.get("id")?.asString ?: return@forEach
                elements.add(parseElement(container, C4ElementType.CONTAINER, systemId))
                parseRelationships(container, relationships)

                // Components
                container.getAsJsonArray("components")?.forEach { comp ->
                    val component = comp.asJsonObject
                    elements.add(parseElement(component, C4ElementType.COMPONENT, containerId))
                    parseRelationships(component, relationships)
                }
            }
        }

        // Parse custom elements — the DSL's `element` keyword.
        //
        // Flat: a custom element has no parent and holds no children, so there is nothing to recurse
        // through. Its relationships are read like any other element's. Which class they get is the
        // emitter's call: C4's Using relates C4's elements only, so a relationship with a custom element
        // at either end is written as the core's Association unless a mapping gives the element a C4
        // class (see `LinkedArchiEmitter`).
        model.getAsJsonArray("customElements")?.forEach { c ->
            val custom = c.asJsonObject
            elements.add(parseElement(custom, C4ElementType.CUSTOM, null))
            parseRelationships(custom, relationships)
        }

        // Parse the deployment tree.
        //
        // Only top-level nodes were read before, with no recursion and no relationships, so a
        // workspace that models its infrastructure — the ordinary case for anything deployed —
        // contributed one flat element per root and lost everything beneath it. `children`,
        // `infrastructureNodes` and `containerInstances` are all one level down from a root that was
        // being read, so the deeper the deployment model the less of it survived.
        val instanceToContainer = mutableMapOf<String, String>()
        model.getAsJsonArray("deploymentNodes")?.forEach { d ->
            parseDeploymentNode(d.asJsonObject, null, elements, relationships, instanceToContainer)
        }

        // Parse views
        val c4Views = mutableListOf<C4View>()
        parseViews(views, "systemLandscapeViews", C4ViewType.SYSTEM_LANDSCAPE, c4Views)
        parseViews(views, "systemContextViews", C4ViewType.SYSTEM_CONTEXT, c4Views)
        parseViews(views, "containerViews", C4ViewType.CONTAINER, c4Views)
        parseViews(views, "componentViews", C4ViewType.COMPONENT, c4Views)
        parseViews(views, "deploymentViews", C4ViewType.DEPLOYMENT, c4Views)
        parseViews(views, "dynamicViews", C4ViewType.DYNAMIC, c4Views)
        parseViews(views, "filteredViews", C4ViewType.FILTERED, c4Views)
        parseViews(views, "customViews", C4ViewType.CUSTOM, c4Views)

        val resolved = resolveInstanceEndpoints(relationships, instanceToContainer)

        // The workspace's own `!docs` and `!adrs`, which sit at the root rather than under `model`.
        // The DSL puts ADRs here by default, so this is the common case rather than the exotic one.
        val workspaceSections = parseSections(root)
        val workspaceDecisions = parseDecisions(root, null)

        reportSkippedImages(countImages(root) + model.imageCountAcrossElements())

        log.info("Parsed: {} elements, {} relationships, {} views, {} doc section(s), {} decision(s)",
            elements.size, resolved.size, c4Views.size,
            workspaceSections.size + elements.sumOf { it.sections.size },
            workspaceDecisions.size + elements.sumOf { it.decisions.size })

        return StructurizrModel(
            modelId = modelId,
            sourceFile = file.name,
            name = root.get("name")?.asString,
            description = root.get("description")?.asString,
            elements = elements,
            relationships = resolved,
            views = c4Views,
            sections = workspaceSections,
            decisions = workspaceDecisions,
        )
    }

    /** Total `documentation.images[]` under every element of a model object, at any depth. */
    private fun JsonObject.imageCountAcrossElements(): Int {
        var total = 0
        fun walk(obj: JsonObject) {
            total += countImages(obj)
            for (key in listOf(
                "people", "softwareSystems", "containers", "components", "customElements",
                "deploymentNodes", "children", "infrastructureNodes",
            )) {
                getAsJsonArrayOrNull(obj, key)?.forEach { walk(it.asJsonObject) }
            }
        }
        walk(this)
        return total
    }

    private fun getAsJsonArrayOrNull(obj: JsonObject, key: String) =
        if (obj.has(key) && obj.get(key).isJsonArray) obj.getAsJsonArray(key) else null

    /** Says how many embedded images were left out, and why. See [countImages]. */
    private fun reportSkippedImages(count: Int) {
        if (count == 0) return
        val message = "$count embedded documentation image(s) were not emitted. Structurizr stores an " +
            "image's bytes base64-encoded in the workspace, so publishing one would put the whole file " +
            "in a single literal — not queryable, not dereferenceable, and megabytes per screenshot. " +
            "The prose sections around them are emitted in full."
        log.info(message)
        report(message)
    }

    /**
     * Reads one deployment node and everything under it, recursing through `children`.
     *
     * Four kinds of child, three of which reach the graph:
     *
     * - `children` — nested deployment nodes. Emitted as elements with [C4Element.parentId] set, which
     *   the emitter turns into `arch:hasPart`. The published Structurizr extension declares no
     *   parent/child predicate of its own, so the generic core one is used rather than an invented
     *   `structurizr:` term.
     * - `infrastructureNodes` — `structurizr:InfrastructureNode`, a published subclass of
     *   `structurizr:DeploymentNode`.
     * - `containerInstances` — a `structurizr:Deployment` **relationship** from the container the
     *   instance names to this node, because the extension publishes no `ContainerInstance` class. See
     *   [C4RelationshipType.DEPLOYMENT].
     * - `softwareSystemInstances` — skipped, and said out loud. See [reportUnexpressibleInstances].
     *
     * @param instanceToContainer collects instance id → container id, so relationships drawn between
     *   instances can be redirected onto elements. See [resolveInstanceEndpoints].
     */
    private fun parseDeploymentNode(
        node: JsonObject,
        parentId: String?,
        elements: MutableList<C4Element>,
        relationships: MutableList<C4Relationship>,
        instanceToContainer: MutableMap<String, String>,
    ) {
        val nodeId = node.get("id")?.asString ?: return
        elements.add(parseElement(node, C4ElementType.DEPLOYMENT_NODE, parentId))
        parseRelationships(node, relationships)

        node.getAsJsonArray("infrastructureNodes")?.forEach { i ->
            val infra = i.asJsonObject
            elements.add(parseElement(infra, C4ElementType.INFRASTRUCTURE_NODE, nodeId))
            parseRelationships(infra, relationships)
        }

        node.getAsJsonArray("containerInstances")?.forEach { c ->
            val instance = c.asJsonObject
            val instanceId = instance.get("id")?.asString ?: return@forEach
            val containerId = instance.get("containerId")?.asString ?: return@forEach
            instanceToContainer[instanceId] = containerId
            relationships.add(
                C4Relationship(
                    id = instanceId,
                    sourceId = containerId,
                    targetId = nodeId,
                    // A container instance has no description of its own in a workspace; the
                    // container it instantiates carries that.
                    description = null,
                    technology = null,
                    tags = parseTags(instance),
                    type = C4RelationshipType.DEPLOYMENT,
                    properties = parseProperties(instance),
                    url = instance.get("url")?.asString?.takeIf { it.isNotBlank() },
                    perspectives = parsePerspectives(instance),
                )
            )
            parseRelationships(instance, relationships)
        }

        reportUnexpressibleInstances(node, nodeId)

        node.getAsJsonArray("children")?.forEach { child ->
            parseDeploymentNode(child.asJsonObject, nodeId, elements, relationships, instanceToContainer)
        }
    }

    /**
     * Says that a `softwareSystemInstances` entry was left out, and why.
     *
     * The published `structurizr:Deployment` constrains `arch:source` to `c4:Container`, and
     * `structsh:DeploymentShape` enforces it. A software system instance's source is a
     * `c4:SoftwareSystem`, so emitting one as a `structurizr:Deployment` would make correct input
     * produce a graph that fails its own validation — the converter would be manufacturing violations
     * for an author to explain.
     *
     * Left out rather than emitted, following what the LeanIX converter does with a lifecycle phase
     * the ontology declares no stage for. Reported rather than logged, because a silent omission is
     * indistinguishable from a workspace that had none. The fix is upstream: widen the domain to
     * include `c4:SoftwareSystem` — see `todo/UPSTREAM-ISSUES-meta.md`.
     */
    private fun reportUnexpressibleInstances(node: JsonObject, nodeId: String) {
        val count = node.getAsJsonArray("softwareSystemInstances")?.size() ?: 0
        if (count == 0) return
        val message = "deployment node $nodeId: $count softwareSystemInstance(s) were not emitted. " +
            "The published structurizr:Deployment relationship constrains its source to c4:Container " +
            "and structsh:DeploymentShape enforces it, so a software system instance has no valid " +
            "form in the current vocabulary. Container instances on the same node are unaffected."
        log.info(message)
        report(message)
    }

    /**
     * Redirects a relationship endpoint that names a container instance onto the container itself.
     *
     * Structurizr draws deployment-view relationships between *instances*, so their `sourceId` and
     * `destinationId` are instance ids. An instance is emitted as a relationship rather than an
     * element ([C4RelationshipType.DEPLOYMENT]), so left alone those endpoints would make
     * `arch:source` point at a `structurizr:Deployment` instead of an `arch:Element` — which the core
     * endpoint contract rejects, and which no query for "what talks to what" would follow.
     *
     * Redirecting loses the *which* instance and keeps the *what*. That trade is worth naming: when a
     * container is deployed twice and both instances talk to the same peer, two relationships now
     * arrive with identical endpoints under distinct ids. Redundant, not wrong — and the alternative
     * is a dangling endpoint.
     *
     * Done after the whole walk rather than inline, because a relationship may name an instance that
     * sits in a deployment node parsed later.
     */
    private fun resolveInstanceEndpoints(
        relationships: List<C4Relationship>,
        instanceToContainer: Map<String, String>,
    ): List<C4Relationship> {
        if (instanceToContainer.isEmpty()) return relationships
        return relationships.map { rel ->
            if (rel.type == C4RelationshipType.DEPLOYMENT) return@map rel
            val source = instanceToContainer[rel.sourceId] ?: rel.sourceId
            val target = instanceToContainer[rel.targetId] ?: rel.targetId
            if (source == rel.sourceId && target == rel.targetId) rel
            else rel.copy(sourceId = source, targetId = target)
        }
    }

    private fun parseElement(obj: JsonObject, type: C4ElementType, parentId: String?): C4Element {
        return C4Element(
            id = obj.get("id")?.asString ?: "unknown",
            name = obj.get("name")?.asString ?: "",
            description = obj.get("description")?.asString,
            type = type,
            technology = obj.get("technology")?.asString,
            tags = parseTags(obj),
            parentId = parentId,
            properties = parseProperties(obj),
            environment = obj.get("environment")?.asString,
            instances = obj.get("instances")?.asString,
            // Only a custom element has one, and reading it unconditionally would let an unrelated
            // `metadata` key on some other element silently become a type token.
            metadata = if (type == C4ElementType.CUSTOM) obj.get("metadata")?.asString else null,
            url = obj.get("url")?.asString?.takeIf { it.isNotBlank() },
            perspectives = parsePerspectives(obj),
            sections = parseSections(obj),
            decisions = parseDecisions(obj, obj.get("id")?.asString),
        )
    }

    private fun parseRelationships(obj: JsonObject, out: MutableList<C4Relationship>) {
        obj.getAsJsonArray("relationships")?.forEach { r ->
            val rel = r.asJsonObject
            out.add(C4Relationship(
                id = rel.get("id")?.asString ?: "rel-unknown",
                sourceId = rel.get("sourceId")?.asString ?: "",
                targetId = rel.get("destinationId")?.asString ?: "",
                description = rel.get("description")?.asString,
                technology = rel.get("technology")?.asString,
                tags = parseTags(rel),
                properties = parseProperties(rel),
                url = rel.get("url")?.asString?.takeIf { it.isNotBlank() },
                perspectives = parsePerspectives(rel),
            ))
        }
    }

    private fun parseViews(viewsObj: JsonObject, key: String, type: C4ViewType, out: MutableList<C4View>) {
        viewsObj.getAsJsonArray(key)?.forEach { v ->
            val view = v.asJsonObject
            val elemIds = view.getAsJsonArray("elements")?.mapNotNull {
                it.asJsonObject.get("id")?.asString
            } ?: emptyList()
            val relIds = view.getAsJsonArray("relationships")?.mapNotNull {
                it.asJsonObject.get("id")?.asString
            } ?: emptyList()

            out.add(C4View(
                id = view.get("key")?.asString ?: "view-${out.size}",
                title = view.get("title")?.asString ?: view.get("description")?.asString,
                type = type,
                elementIds = elemIds,
                relationshipIds = relIds,
                properties = parseProperties(view),
            ))
        }
    }

    /**
     * A `perspectives` block as a list, or empty when there is none.
     *
     * A perspective with no name is skipped: the name is the only part that identifies which
     * perspective this is, so a nameless one carries a value with nothing to say what it measures.
     */
    private fun parsePerspectives(obj: JsonObject): List<Perspective> {
        val arr = obj.getAsJsonArray("perspectives") ?: return emptyList()
        return arr.mapNotNull { p ->
            val perspective = p.asJsonObject
            val name = perspective.get("name")?.asString?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            Perspective(
                name = name,
                description = perspective.get("description")?.asString?.takeIf { it.isNotBlank() },
                value = perspective.get("value")?.asString?.takeIf { it.isNotBlank() },
            )
        }
    }

    /**
     * The `documentation.sections[]` of [obj], or empty when it has no documentation.
     *
     * A section with no content is skipped — there is nothing to publish, and an empty
     * `schema:CreativeWork` would claim a document exists where the author wrote none.
     */
    private fun parseSections(obj: JsonObject): List<DocSection> {
        val docs = obj.getAsJsonObject("documentation") ?: return emptyList()
        val arr = docs.getAsJsonArray("sections") ?: return emptyList()
        return arr.mapNotNull { s ->
            val section = s.asJsonObject
            val content = section.get("content")?.asString?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            DocSection(
                content = content,
                format = section.get("format")?.asString?.takeIf { it.isNotBlank() },
                filename = section.get("filename")?.asString?.takeIf { it.isNotBlank() },
                order = section.get("order")?.asString?.trim()?.toIntOrNull(),
            )
        }
    }

    /**
     * The `documentation.decisions[]` of [obj], or empty when it has none.
     *
     * @param aboutElementId the element the decisions hang off, or null for the workspace's own. Taken
     *   from the owning object rather than from the entry's `elementId` field, which a workspace does
     *   not always fill in — the containment is the reliable statement of what a decision is about.
     */
    private fun parseDecisions(obj: JsonObject, aboutElementId: String?): List<Decision> {
        val docs = obj.getAsJsonObject("documentation") ?: return emptyList()
        val arr = docs.getAsJsonArray("decisions") ?: return emptyList()
        return arr.mapNotNull { d ->
            val decision = d.asJsonObject
            // The id is the ADR's own identifier and becomes the IRI segment, so one without it has
            // no address to be published at.
            val id = decision.get("id")?.asString?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            Decision(
                id = id,
                title = decision.get("title")?.asString?.takeIf { it.isNotBlank() },
                date = decision.get("date")?.asString?.takeIf { it.isNotBlank() },
                status = decision.get("status")?.asString?.takeIf { it.isNotBlank() },
                content = decision.get("content")?.asString?.takeIf { it.isNotBlank() },
                format = decision.get("format")?.asString?.takeIf { it.isNotBlank() },
                links = decision.getAsJsonArray("links")?.mapNotNull { l ->
                    val link = l.asJsonObject
                    val target = link.get("id")?.asString?.trim()?.takeIf { it.isNotEmpty() }
                        ?: return@mapNotNull null
                    DecisionLink(target, link.get("description")?.asString?.takeIf { it.isNotBlank() })
                } ?: emptyList(),
                aboutElementId = aboutElementId,
            )
        }
    }

    /**
     * Counts `documentation.images[]`, which are deliberately not emitted.
     *
     * An image's `content` is the file **base64-encoded**, so publishing it would put a megabyte of
     * one literal in the semantic graph for every screenshot an author embedded — and a base64 blob is
     * not queryable, not dereferenceable, and not something any consumer of this graph asked for. The
     * name alone would be a reference to a file that is not published anywhere, which is worse than an
     * absence. Reported so the omission is visible.
     */
    private fun countImages(obj: JsonObject): Int =
        obj.getAsJsonObject("documentation")?.getAsJsonArray("images")?.size() ?: 0

    /** Structurizr writes tags as one comma-separated string, automatic entries first. */
    private fun parseTags(obj: JsonObject): List<String> =
        obj.get("tags")?.asString?.split(",")?.map { it.trim() } ?: emptyList()

    /**
     * The `properties` object as a map, or empty when there is none.
     *
     * Values are read as strings because that is what Structurizr writes — the DSL's `properties`
     * block takes name/value pairs of text. A non-string that reached the file anyway is read for its
     * lexical form rather than skipped, so a number an export wrote unquoted still arrives.
     */
    private fun parseProperties(obj: JsonObject): Map<String, String> {
        val props = obj.getAsJsonObject("properties") ?: return emptyMap()
        val out = LinkedHashMap<String, String>(props.size())
        for ((key, value) in props.entrySet()) {
            if (value == null || value.isJsonNull) continue
            if (!value.isJsonPrimitive) continue
            out[key] = value.asString
        }
        return out
    }
}
