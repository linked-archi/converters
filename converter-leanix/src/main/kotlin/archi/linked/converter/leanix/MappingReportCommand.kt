package archi.linked.converter.leanix

import archi.linked.converter.core.TypeMapping
import org.slf4j.LoggerFactory
import picocli.CommandLine.Command
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import java.io.File
import java.util.concurrent.Callable

@Command(
    name = "mapping-report",
    mixinStandardHelpOptions = true,
    description = [
        "Report which fact sheet types, subtypes and relations in an export reach a published class, and " +
            "which fall back.",
        "",
        "The other half of 'leanix-pull introspect'. That says what a workspace declares; this says what this",
        "converter will do with it — without writing a graph, so it can be run before a first conversion and",
        "in CI as a gate.",
        "",
        "  leanix2linkedarchi mapping-report models/leanix/factsheets.json",
        "",
        "Exit code 0 when everything maps, 1 when anything falls back, so --fail-on-unmapped can hold a",
        "pipeline. Reading an export rather than a pull configuration is deliberate: the export is what gets",
        "converted, so this reports on the data that will actually reach the graph.",
    ],
)
class MappingReportCommand : Callable<Int> {

    private val log = LoggerFactory.getLogger(MappingReportCommand::class.java)

    @Parameters(arity = "1..*", description = ["LeanIX export JSON file(s) or directory."])
    lateinit var inputs: List<File>

    @Option(names = ["--type-mapping"], description = [
        "Type mapping to take into account, so an entry that resolves a fall-back is reported as resolved.",
    ])
    var typeMappingFile: File? = null

    @Option(
        names = ["--meta-model"],
        defaultValue = "v4",
        description = [
            "Report against this published meta model: v4 | v3 (default: \${DEFAULT-VALUE}). Must match " +
                "what the conversion will use, or the report describes a run that will not happen.",
        ],
    )
    var metaModel: String = LeanIxMetaModel.DEFAULT.token

    @Option(
        names = ["--fail-on-unmapped"],
        defaultValue = "false",
        description = [
            "Exit 1 when any type or relation falls back. For a pipeline that should not publish a graph " +
                "with untyped edges in it.",
        ],
    )
    var failOnUnmapped: Boolean = false

    override fun call(): Int {
        val typeMapping = TypeMapping.loadOrEmpty(typeMappingFile)
        val selected = requireNotNull(LeanIxMetaModel.fromToken(metaModel)) {
            "Unknown --meta-model '$metaModel'. Accepted: ${LeanIxMetaModel.TOKENS}"
        }
        val files = inputs.flatMap { input ->
            if (input.isDirectory) {
                input.walkTopDown().filter { it.isFile && it.extension.equals("json", true) }.toList()
            } else listOf(input)
        }
        require(files.isNotEmpty()) { "No export file found in: ${inputs.joinToString(", ")}" }

        // Counted across every file, because the question is about the workspace rather than about one export.
        val types = sortedMapOf<String, Int>()
        val relations = sortedMapOf<String, Int>()
        // Keyed `Type/subtype`, which is the qualified form a mapping entry can use and the only form that
        // is unambiguous: two types can carry the same subtype token.
        val subTypes = sortedMapOf<String, Int>()

        for (file in files) {
            // Warnings are the report's subject, so they are collected rather than printed here.
            val model = LeanIxExportParser {}.parse(file, "mapping-report")
            for (sheet in model.factSheets) {
                types.merge(sheet.type, 1, Int::plus)
                sheet.subType?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    subTypes.merge("${sheet.type}/$it", 1, Int::plus)
                }
            }
            for (relation in model.relations) {
                relation.declaredTypes.forEach { relations.merge(it, 1, Int::plus) }
            }
        }

        val typeRows = types.map { (name, count) -> classify(name, count, typeMapping, selected, isType = true) }
        val relationRows =
            relations.map { (name, count) -> classify(name, count, typeMapping, selected, isType = false) }
        val subTypeRows = subTypes.map { (name, count) -> classifySubType(name, count, typeMapping, selected) }

        println("Read ${files.size} export file(s): ${files.joinToString(", ") { it.name }}")
        println("Reporting against LeanIX Meta Model ${selected.token} (${selected.prefix}:)")
        println()
        section("Fact sheet types", typeRows)
        section("Fact sheet subtypes", subTypeRows)
        section("Relations", relationRows)

        if (subTypes.isEmpty() && types.isNotEmpty()) {
            // Worth saying, because an export with no subtypes in it looks identical to a pull that never
            // asked for them — and the second is the more likely of the two.
            println(
                "No fact sheet in this export carries a subtype. If the workspace has any, the pull did " +
                    "not ask: a subtype rides on a field (conventionally 'category'), so it needs " +
                    "'subType: category' on the type in the pull configuration. 'leanix-pull introspect' " +
                    "writes that wherever the schema has the field."
            )
            println()
        }

        val unmapped = (typeRows + subTypeRows + relationRows).filter { it.state == State.FALLBACK }
        summarise(typeRows, subTypeRows, relationRows, unmapped, selected)

        return if (failOnUnmapped && unmapped.isNotEmpty()) 1 else 0
    }

    /** How one name in the export resolves. */
    private enum class State {
        /** A published LeanIX class carries it. */
        PUBLISHED,

        /** A `--type-mapping` entry carries it. */
        MAPPED,

        /**
         * There is no class to reach, and no mapping would be missing.
         *
         * Only Meta Model v3 relations: v3 publishes fact sheet classes only, so a relation with no LeanIX
         * class is v3 working as documented rather than something the author left unmapped. Reported
         * separately so `--fail-on-unmapped` stays usable for a v3 workspace instead of always failing.
         */
        NOT_APPLICABLE,

        /** Nothing carries it: emitted with no LeanIX class. */
        FALLBACK,
    }

    private data class Row(val name: String, val count: Int, val state: State, val note: String)

    private fun classify(
        name: String,
        count: Int,
        typeMapping: TypeMapping,
        metaModel: LeanIxMetaModel,
        isType: Boolean,
    ): Row {
        val mapped = if (isType) {
            typeMapping.elementClassIriOrNull(name)
        } else {
            typeMapping.relationshipClassIriOrNull(name)
                ?: typeMapping.relationshipClassIriOrNull(LeanIxRelation.resolve(name).canonicalType)
        }
        if (mapped != null) return Row(name, count, State.MAPPED, shorten(mapped))

        return if (isType) {
            if (name in metaModel.factSheetTypes) {
                Row(name, count, State.PUBLISHED, "${metaModel.prefix}:$name")
            } else {
                // A type the other version declares is the version-mismatch case, and the note is where a
                // reader will look for it.
                val note = if (name in metaModel.other.factSheetTypes) {
                    "${metaModel.prefix}:FactSheet only — a ${metaModel.other.token} type"
                } else {
                    "${metaModel.prefix}:FactSheet only"
                }
                Row(name, count, State.FALLBACK, note)
            }
        } else if (!metaModel.declaresRelationships) {
            Row(name, count, State.NOT_APPLICABLE, "Meta Model ${metaModel.token} publishes no relationships")
        } else {
            val published = LeanIxRelation.resolve(name).published
            if (published != null) {
                Row(name, count, State.PUBLISHED, "${metaModel.prefix}:${published.qualifiedClass}")
            } else {
                Row(name, count, State.FALLBACK, "no LeanIX class")
            }
        }
    }

    /**
     * How a subtype resolves, mirroring `LinkedArchiEmitter.subTypeClass` step for step.
     *
     * A separate function rather than a third mode of [classify], because it is the only one of the three
     * that resolves from **two** names — the qualified `Type/subtype` and the bare token — and threading
     * that through a boolean flag would obscure both.
     *
     * The `--ns-vocab` route the emitter has as its last step is deliberately *not* treated as resolved.
     * This command takes no `--ns-vocab`, and a minted class in the author's own namespace is a different
     * claim from a published one — a report that called it "ok" would hide the fact that
     * `lmm:BusinessApplication` was available and something pointed elsewhere. The note says the option
     * exists.
     */
    private fun classifySubType(
        qualified: String,
        count: Int,
        typeMapping: TypeMapping,
        metaModel: LeanIxMetaModel,
    ): Row {
        val subType = qualified.substringAfter('/')
        val capitalised = subType.replaceFirstChar { it.uppercaseChar() }

        val mapped = typeMapping.elementClassIriOrNull(qualified)
            ?: typeMapping.elementClassIriOrNull(subType)
            ?: typeMapping.elementClassIriOrNull(capitalised)
        if (mapped != null) return Row(qualified, count, State.MAPPED, shorten(mapped))

        if (metaModel == LeanIxMetaModel.V4) {
            LeanIxVocabulary.subTypeClassFor(qualified.substringBefore('/'), subType)
                ?.let { return Row(qualified, count, State.PUBLISHED, "${metaModel.prefix}:$it") }
        }
        if (capitalised in metaModel.factSheetClasses) {
            return Row(qualified, count, State.PUBLISHED, "${metaModel.prefix}:$capitalised")
        }
        return Row(
            qualified, count, State.FALLBACK,
            "no ${metaModel.prefix}:$capitalised — map it, or --ns-vocab mints one",
        )
    }

    private fun section(title: String, rows: List<Row>) {
        if (rows.isEmpty()) return
        println("$title (${rows.size}):")
        val width = rows.maxOf { it.name.length }
        for (row in rows) {
            val marker = when (row.state) {
                State.PUBLISHED -> "ok      "
                State.MAPPED -> "mapped  "
                State.NOT_APPLICABLE -> "n/a     "
                State.FALLBACK -> "FALLBACK"
            }
            println("  $marker ${row.name.padEnd(width)}  ${row.count.toString().padStart(5)}  ${row.note}")
        }
        println()
    }

    private fun summarise(
        typeRows: List<Row>,
        subTypeRows: List<Row>,
        relationRows: List<Row>,
        unmapped: List<Row>,
        metaModel: LeanIxMetaModel,
    ) {
        val all = typeRows + subTypeRows + relationRows
        val published = all.count { it.state == State.PUBLISHED }
        val mapped = all.count { it.state == State.MAPPED }
        val notApplicable = all.count { it.state == State.NOT_APPLICABLE }

        println(
            "$published published, $mapped mapped by --type-mapping, ${unmapped.size} falling back." +
                if (notApplicable > 0) " $notApplicable with no class to reach." else ""
        )

        if (unmapped.isEmpty()) {
            println(
                if (notApplicable > 0) {
                    "Nothing is unmapped. The n/a rows are not gaps to close: Meta Model " +
                        "${metaModel.token} publishes no relationships, so those edges carry their field " +
                        "name on dct:type and nothing else. Point them at a vocabulary with " +
                        "--type-mapping if you want them typed."
                } else {
                    "Everything in this export reaches a class. Nothing to do."
                }
            )
            return
        }

        println()
        println("What falls back, and what it costs:")
        val subTypeNames = subTypeRows.map { it.name }.toSet()
        val relationNames = relationRows.map { it.name }.toSet()
        for (row in unmapped) {
            val remedy = when {
                // A type the other version declares is a wrong --meta-model, not a missing mapping, and a
                // mapping entry would be the wrong fix to reach for.
                row.name in metaModel.other.factSheetTypes ->
                    "re-run with --meta-model ${metaModel.other.token}"
                // Checked before relations and types: a subtype row's name is the qualified `Type/subtype`,
                // which is also the mapping key, and both other branches would key the entry wrongly.
                row.name in subTypeNames ->
                    "map it under 'elements:' keyed '${row.name}' — or keyed " +
                        "'${row.name.substringAfter('/')}' to catch it under any type — or --ns-vocab"
                row.name in relationNames ->
                    "map it under 'relationships:' keyed '${LeanIxRelation.resolve(row.name).canonicalType}'"
                else -> "map it under 'elements:' keyed '${row.name}'"
            }
            println("  ${row.name}: ${row.note} — $remedy")
        }
        println()
        println(
            "A fall-back is emitted, not dropped: the resource carries arch:QualifiedRelationship or " +
                "${metaModel.prefix}:FactSheet and is reachable, but nothing says what kind of thing it is."
        )
        if (unmapped.any { it.name in subTypeNames }) {
            println(
                "An unmapped subtype is the narrower loss: the fact sheet is still typed as its parent, so " +
                    "it is findable, but nothing distinguishes it from the rest of that type."
            )
        }
        if (metaModel.declaresRelationships) {
            println(
                "Every relationship the documented LeanIX v4 metamodel has is published, so a fall-back " +
                    "here means this workspace renamed something or added its own."
            )
        }
        log.info("{} name(s) fall back", unmapped.size)
    }

    /** `https://…/onto#Serving` as `onto#Serving`, so a table of them stays readable. */
    private fun shorten(iri: String): String =
        iri.substringAfterLast('/').ifEmpty { iri }
}
