package archi.linked.converter.backstage

import org.slf4j.LoggerFactory
import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * Parses Backstage catalog YAML files into a [BackstageModel].
 *
 * Supports both single-entity files and multi-document YAML (separated by `---`).
 *
 * Backstage YAML structure:
 * ```yaml
 * apiVersion: backstage.io/v1alpha1
 * kind: Component
 * metadata:
 *   name: payment-service
 *   title: Payment Service
 *   description: Handles payment processing
 *   tags: [java, spring]
 * spec:
 *   type: service
 *   lifecycle: production
 *   owner: team-payments
 *   system: payment-platform
 *   providesApis: [payment-api]
 *   consumesApis: [fraud-api]
 *   dependsOn: [resource:default/payment-db]
 * ```
 *
 * Every `spec` field above is a reference, read by [BackstageEntityRef] rather than taken as a
 * string, so the entity a reference names is the one the relationship reaches.
 *
 * `spec.dependsOn` is read leniently: Backstage requires the kind there, because a dependency may be
 * a Component or a Resource and neither is the default, while this parser assumes `Resource` when the
 * kind is missing. A bare name meant as a component therefore resolves to a resource that does not
 * exist, and the emitter reports it as an unresolved reference.
 *
 * Backstage materialises every relation in both directions (`ownedBy`/`ownerOf`,
 * `childOf`/`parentOf`, `dependsOn`/`dependencyOf`, …), and the ontology declares exactly one
 * canonical direction per pair. Every field is therefore read onto that one direction, whichever end
 * the catalog wrote it from:
 *
 * - `spec.owner`, `spec.system`, `spec.parent`, `spec.dependsOn` and the rest already run the
 *   canonical way and are read as written.
 * - `spec.children`, `spec.members` and `spec.dependencyOf` are declared on the *other* entity, so
 *   each is read with source and target **swapped** onto the canonical property — a Group's children
 *   become `childOf` edges from each child, its members `memberOf` edges from each member, and a
 *   `dependencyOf` list becomes `dependsOn` edges from each dependent.
 *
 * No inverse property is minted for any of them, because the ontology declares none. The swap is what
 * makes both spellings of one fact compose the same relationship notation and merge onto a single IRI,
 * rather than yielding two edges pointing opposite ways.
 */
class BackstageParser {

    private val log = LoggerFactory.getLogger(BackstageParser::class.java)

    fun parse(file: File, modelId: String): BackstageModel {
        val yaml = Yaml()
        val entities = mutableListOf<BackstageEntity>()
        val relations = mutableListOf<BackstageRelation>()

        // Multi-document YAML support
        yaml.loadAll(file.readText()).forEach { doc ->
            if (doc is Map<*, *>) {
                parseEntity(doc, entities, relations, file)
            }
        }

        log.info("Parsed: {} entities, {} relationships from {}", entities.size, relations.size, file.name)

        return BackstageModel(
            modelId = modelId,
            sourceFile = file.name,
            entities = entities,
            relationships = relations
        )
    }

    /**
     * Every catalog file under [dir], as one model.
     *
     * One model rather than one per file, because this is the only input mode in which a reference
     * from one file to an entity in another resolves: the entities are merged before anything is
     * looked up. An index-driven run converts each file separately and reports a cross-file reference
     * as unresolved.
     *
     * Each entity and relationship records the file it was read from
     * ([BackstageEntity.sourceFile]), which is what lets the emitter describe the origin of each one
     * rather than only of the model. That field is the reason the file is threaded through
     * [parseEntity] instead of the documents being merged first.
     */
    fun parseDirectory(dir: File, modelId: String): BackstageModel {
        val entities = mutableListOf<BackstageEntity>()
        val relations = mutableListOf<BackstageRelation>()
        val yaml = Yaml()

        dir.walkTopDown()
            .filter { it.isFile && (it.extension == "yaml" || it.extension == "yml") }
            .forEach { file ->
                yaml.loadAll(file.readText()).forEach { doc ->
                    if (doc is Map<*, *>) parseEntity(doc, entities, relations, file)
                }
            }

        log.info("Parsed directory: {} entities, {} relationships", entities.size, relations.size)

        return BackstageModel(modelId = modelId, sourceFile = dir.name, entities = entities, relationships = relations)
    }

    /**
     * @param sourceFile the file [doc] was read from, recorded on everything this produces. Needed
     *   because [parseDirectory] merges many files into one model, so the model's own source file
     *   names a directory and cannot say where any individual entity came from.
     */
    @Suppress("UNCHECKED_CAST")
    private fun parseEntity(
        doc: Map<*, *>,
        entities: MutableList<BackstageEntity>,
        relations: MutableList<BackstageRelation>,
        sourceFile: File,
    ) {
        val kind = doc["kind"]?.toString() ?: return
        val metadata = doc["metadata"] as? Map<String, Any?> ?: return
        val spec = doc["spec"] as? Map<String, Any?> ?: emptyMap()

        val name = metadata["name"]?.toString() ?: return
        val namespace = metadata["namespace"]?.toString() ?: "default"
        val title = metadata["title"]?.toString()
        val description = metadata["description"]?.toString()
        val tags = (metadata["tags"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        val uid = metadata["uid"]?.toString()
        val etag = metadata["etag"]?.toString()

        val annotations = (metadata["annotations"] as? Map<*, *>)
            ?.entries
            ?.mapNotNull { (k, v) -> k?.toString()?.let { key -> v?.toString()?.let { value -> key to value } } }
            ?.toMap()
            ?: emptyMap()

        // metadata.labels — key/value pairs, both sides strings by the descriptor format's own rule.
        val labels = (metadata["labels"] as? Map<*, *>)
            ?.entries
            ?.mapNotNull { (k, v) -> k?.toString()?.let { key -> v?.toString()?.let { value -> key to value } } }
            ?.toMap()
            ?: emptyMap()

        // Every other metadata key, kept as written — the same treatment spec's house fields get, since
        // Backstage leaves this object open for extension too.
        val customMetadataFields = metadata.entries
            .filter { (key, _) -> key !in KNOWN_METADATA_KEYS }
            .associate { (key, value) -> key to customSpecValues(value) }

        val links = (metadata["links"] as? List<*>)
            ?.mapNotNull { it as? Map<String, Any?> }
            ?.mapNotNull { link ->
                val url = link["url"]?.toString() ?: return@mapNotNull null
                BackstageLink(
                    url = url,
                    title = link["title"]?.toString(),
                    icon = link["icon"]?.toString(),
                    type = link["type"]?.toString(),
                )
            }
            ?: emptyList()

        val type = spec["type"]?.toString()
        val lifecycle = spec["lifecycle"]?.toString()
        val owner = spec["owner"]?.toString()
        val system = spec["system"]?.toString()
        val domain = spec["domain"]?.toString()
        val definition = spec["definition"]?.toString()
        val subcomponentOf = spec["subcomponentOf"]?.toString()
        val subdomainOf = spec["subdomainOf"]?.toString()
        val parent = spec["parent"]?.toString()
        // Not in the published JSON Schema for API entities today — the descriptor format's own
        // "APIs have a visibility" language in the system model has no spec field behind it yet —
        // but the ontology already publishes bs:apiVisibility, so this is read defensively in case
        // an organisation's own tooling (or a future Backstage release) populates it.
        val visibility = spec["visibility"]?.toString()

        // A Location's own fields, read on a Location only: on any other kind a `target` or a
        // `presence` is a house field like any other, and goes where `--type-mapping` sends it.
        val isLocation = kind == LOCATION_KIND
        val locationTargets = if (!isLocation) emptyList() else
            listOfNotNull(spec["target"]?.toString()) +
                ((spec["targets"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList())
        val presence = if (isLocation) spec["presence"]?.toString() else null

        // Every other spec key, kept as written. Which of them mean anything is the emitter's
        // question, because `--type-mapping` is what answers it — see BackstageEntity.customSpecFields.
        val customSpecFields = spec.entries
            .filter { (key, _) -> key !in KNOWN_SPEC_KEYS && !(isLocation && key in LOCATION_SPEC_KEYS) }
            .associate { (key, value) -> key to customSpecValues(value) }

        // status.items — present only in a catalog API dump, never in an authored descriptor.
        val statusItems = ((doc["status"] as? Map<*, *>)?.get("items") as? List<*>)
            ?.mapNotNull { it as? Map<*, *> }
            ?.map {
                BackstageStatusItem(
                    type = it["type"]?.toString(),
                    level = it["level"]?.toString(),
                    message = it["message"]?.toString(),
                )
            }
            ?: emptyList()

        val profile = (spec["profile"] as? Map<String, Any?>)?.let {
            BackstageProfile(
                displayName = it["displayName"]?.toString(),
                email = it["email"]?.toString(),
                picture = it["picture"]?.toString(),
            )
        }

        entities.add(BackstageEntity(
            kind = kind, name = name, namespace = namespace,
            title = title, description = description,
            type = type, lifecycle = lifecycle,
            owner = owner, system = system, domain = domain, tags = tags,
            uid = uid, etag = etag, annotations = annotations, labels = labels,
            profile = profile, definition = definition, links = links,
            customMetadataFields = customMetadataFields,
            statusItems = statusItems,
            subcomponentOf = subcomponentOf, subdomainOf = subdomainOf, parent = parent,
            visibility = visibility,
            locationTargets = locationTargets, presence = presence,
            customSpecFields = customSpecFields,
            sourceFile = sourceFile,
        ))

        // A reference that omits the namespace takes the referring entity's own, which is what
        // Backstage does — not a hardcoded "default".
        val self = BackstageEntityRef(kind, namespace, name)

        // Derive relationships from spec fields. The default kind for each is the one the descriptor
        // format documents for that field.
        fun relate(type: String, raw: String, defaultKind: String, source: BackstageEntityRef = self, target: BackstageEntityRef? = null, attributes: Map<String, String> = emptyMap()) {
            val resolvedTarget = target ?: BackstageEntityRef.parse(raw, defaultKind, defaultNamespace = source.namespace)
            if (resolvedTarget == null) {
                log.warn("{}: ignoring an unreadable {} reference: '{}'", self.ref, type, raw)
                return
            }
            relations.add(BackstageRelation(type, source, resolvedTarget, attributes, sourceFile))
        }

        owner?.let { relate("ownedBy", it, "Group") }
        system?.let { relate("partOfSystem", it, "System") }
        domain?.let { relate("belongsToDomain", it, "Domain") }
        subcomponentOf?.let { relate("subcomponentOf", it, "Component") }
        subdomainOf?.let { relate("subdomainOf", it, "Domain") }
        parent?.let { relate("childOf", it, "Group") }

        (spec["providesApis"] as? List<*>)?.forEach { api ->
            api?.toString()?.let { relate("providesAPI", it, "API") }
        }
        (spec["consumesApis"] as? List<*>)?.forEach { api ->
            api?.toString()?.let { relate("consumesAPI", it, "API") }
        }
        // 0.3.0 promotes the general dependency relation, spec.dependsOn, to its own term
        // (bs:dependsOn) declared on Component and Resource alike. The emitter additionally types a
        // Resource-targeted edge with bs:usesResource, so component-to-resource dependencies stay
        // reachable through the older, narrower property without this parser choosing between them.
        (spec["dependsOn"] as? List<*>)?.forEach { dep ->
            dep?.toString()?.let { relate("dependsOn", it, "Resource") }
        }
        // spec.dependencyOf is the reverse of spec.dependsOn — "these entities depend on me" — and the
        // ontology publishes only the canonical direction. Normalised the way spec.children and
        // spec.members are: the listed entity becomes the source, this entity the target, so both
        // spellings of one dependency compose the same relationship notation and merge onto one IRI
        // rather than producing two edges pointing opposite ways.
        //
        // Default kind Component rather than dependsOn's Resource, because the two fields point at
        // different populations: a dependency is often a Resource, while the thing depending on it is
        // usually a Component. Backstage requires the kind in both, so either default is a leniency.
        (spec["dependencyOf"] as? List<*>)?.forEach { dependent ->
            dependent?.toString()?.let { raw ->
                val dependentRef = BackstageEntityRef.parse(raw, "Component", defaultNamespace = namespace)
                if (dependentRef == null) {
                    log.warn("{}: ignoring an unreadable dependencyOf reference: '{}'", self.ref, raw)
                } else {
                    relations.add(BackstageRelation("dependsOn", dependentRef, self, sourceFile = sourceFile))
                }
            }
        }

        (spec["memberOf"] as? List<*>)?.forEach { grp ->
            grp?.toString()?.let { relate("memberOf", it, "Group") }
        }

        // spec.children lists this Group's immediate children — the reverse of childOf. Each entry
        // is normalised onto the canonical child->parent direction: source is the child, target is
        // this Group.
        (spec["children"] as? List<*>)?.forEach { child ->
            child?.toString()?.let { raw ->
                val childRef = BackstageEntityRef.parse(raw, "Group", defaultNamespace = namespace)
                if (childRef == null) {
                    log.warn("{}: ignoring an unreadable childOf reference: '{}'", self.ref, raw)
                } else {
                    relations.add(BackstageRelation("childOf", childRef, self, sourceFile = sourceFile))
                }
            }
        }

        // spec.members lists this Group's direct members — the reverse of memberOf. Normalised the
        // same way: source is the member, target is this Group.
        (spec["members"] as? List<*>)?.forEach { member ->
            member?.toString()?.let { raw ->
                val memberRef = BackstageEntityRef.parse(raw, "User", defaultNamespace = namespace)
                if (memberRef == null) {
                    log.warn("{}: ignoring an unreadable memberOf reference: '{}'", self.ref, raw)
                } else {
                    relations.add(BackstageRelation("memberOf", memberRef, self, sourceFile = sourceFile))
                }
            }
        }

        // The read-only `relations` array, which only a catalog API dump carries — Backstage states that
        // a descriptor file is not supposed to contain it, and that where relations are produced they are
        // the authoritative source. Read for that reason: a dump's array includes edges a custom
        // processor derived, which no spec field states and which would otherwise be lost.
        //
        // Every entry is normalised onto the ontology's canonical direction, so the array's two halves
        // (`ownedBy` on the component, `ownerOf` on the group) converge on one edge, and so an entry
        // duplicating a spec-derived relation merges with it rather than doubling it.
        (doc["relations"] as? List<*>)?.forEach { entry ->
            val relation = entry as? Map<*, *> ?: return@forEach
            val rawType = relation["type"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            val rawTarget = relation["targetRef"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (rawTarget == null) {
                log.warn("{}: ignoring a '{}' relation with no targetRef", self.ref, rawType)
                return@forEach
            }
            // A targetRef is a full reference, so its kind is always stated; the defaults are a formality.
            val targetRef = BackstageEntityRef.parse(rawTarget, kind, defaultNamespace = namespace)
            if (targetRef == null) {
                log.warn("{}: ignoring an unreadable '{}' targetRef: '{}'", self.ref, rawType, rawTarget)
                return@forEach
            }

            val canonical = BackstageWellKnown.CANONICAL_RELATIONS[rawType]
            if (canonical == null) {
                // A house relation type from a custom processor. Recorded so the emitter can report it
                // and so `relationships:` / `predicates:` can name it, exactly as for a custom spec field.
                relations.add(BackstageRelation(rawType, self, targetRef, sourceFile = sourceFile))
                return@forEach
            }

            val (source, target) = if (canonical.swap) targetRef to self else self to targetRef
            val relationType = canonical.relationType
                ?: BackstageWellKnown.partOfRelation(source.kind, target.kind)
                ?: run {
                    log.warn(
                        "{}: '{}' from {} to {} matches no published relation, so it was not emitted",
                        self.ref, rawType, source.ref, target.ref,
                    )
                    return@forEach
                }
            relations.add(BackstageRelation(relationType, source, target, sourceFile = sourceFile))
        }

        // backstage.io/techdocs-entity is the one well-known annotation whose value is an entity ref
        // rather than a literal — it delegates this entity's TechDocs to another entity's build. The
        // companion …-entity-path annotation deep-links into that build and is meaningless without
        // the delegation edge, so it rides as an attribute of the relationship rather than a property
        // of either entity.
        annotations[BackstageWellKnown.TECHDOCS_ENTITY_ANNOTATION]?.let { raw ->
            val pathAttr = annotations[BackstageWellKnown.TECHDOCS_ENTITY_PATH_ANNOTATION]
                ?.let { mapOf("techdocsEntityPath" to it) }
                ?: emptyMap()
            // No documented default kind for this annotation — the examples all spell it out
            // (`component:default/example`) — so this parser defaults to the declaring entity's own
            // kind, the least surprising guess when an author omits it.
            relate("techdocsDelegatedTo", raw, kind, attributes = pathAttr)
        }
    }

    companion object {

        /**
         * Every `spec` key this parser reads, whether onto the entity or as a relationship.
         *
         * Anything else is a house field, captured verbatim into
         * [BackstageEntity.customSpecFields]. Kept as one list here rather than inferred from the
         * reads above, so adding a documented field to the parser without adding it here would show
         * up as that field being reported as custom — a visible mistake rather than a silent one.
         */
        /**
         * Every `metadata` key this parser reads.
         *
         * Anything else is captured into [BackstageEntity.customMetadataFields]. `uid` and `etag` are
         * output-only fields the catalog assigns, present in an API dump rather than an authored file,
         * and read where they appear.
         */
        private val KNOWN_METADATA_KEYS = setOf(
            "name", "namespace", "title", "description", "tags",
            "uid", "etag", "annotations", "labels", "links",
        )

        /** The kind token of a Location, as the descriptor format writes it. */
        private const val LOCATION_KIND = "Location"

        /** A Location's own `spec` fields: read as such on a Location, and as house fields elsewhere. */
        private val LOCATION_SPEC_KEYS = setOf("target", "targets", "presence")

        private val KNOWN_SPEC_KEYS = setOf(
            "type", "lifecycle", "owner", "system", "domain", "definition",
            "subcomponentOf", "subdomainOf", "parent", "visibility", "profile",
            "providesApis", "consumesApis", "dependsOn", "dependencyOf",
            "memberOf", "children", "members",
        )

        /**
         * The values of a custom `spec` key, as the YAML loader resolved them.
         *
         * A list yields one entry per item, which is the case this exists for: `deployedTo` naming two
         * accounts is two statements, not one string. A scalar yields one entry, so both shapes read
         * the same downstream.
         *
         * **Types are preserved rather than flattened to text.** An earlier version called
         * `toString()` here, which cost nothing while these fields could only become references — a
         * reference is textual — and would now throw away exactly what a literal field needs, since
         * `42` and `"42"` are the same string and different RDF literals. See
         * [BackstageEntity.customSpecFields].
         *
         * A nested mapping and an empty value both yield **none**, deliberately. `toString()` on a
         * mapping produces `{a=b}`, which is a Java rendering of a YAML node and not a fact about
         * anything. The key survives with an empty list so the emitter can report it, since a value the
         * converter could not use is worth a word.
         */
        private fun customSpecValues(raw: Any?): List<Any> = when (raw) {
            null -> emptyList()
            is List<*> -> raw.mapNotNull { scalarOrNull(it) }
            is Map<*, *> -> emptyList()
            else -> listOfNotNull(scalarOrNull(raw))
        }

        /**
         * [raw] if it is a usable scalar, or null.
         *
         * A string is trimmed and dropped when blank, matching how every other value this parser reads
         * is treated. Anything structural — a nested mapping, a list inside a list — is dropped, since
         * neither a reference nor a literal can be made of it.
         */
        private fun scalarOrNull(raw: Any?): Any? = when (raw) {
            null -> null
            is String -> raw.trim().takeIf { it.isNotEmpty() }
            is Map<*, *>, is Collection<*> -> null
            else -> raw
        }
    }
}
