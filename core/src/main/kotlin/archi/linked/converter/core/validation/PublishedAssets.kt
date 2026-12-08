package archi.linked.converter.core.validation

/**
 * Registry of the ontology and SHACL shape documents published on `meta.linked.archi`.
 *
 * All metamodel artefacts are fetched from here at runtime — none are bundled in the
 * converter JARs. Keeping every URL in one file means a published document can be
 * repointed without touching converter code.
 *
 * Each entry has a **short name** that users pass to `--shapes` / `--ontology`, so the
 * shape set of a run can be customised without typing full URLs.
 */
object PublishedAssets {

    /** Base URL of the Linked.Archi metamodel registry. */
    const val BASE = "https://meta.linked.archi"

    /**
     * A published RDF document: a stable short [name] plus the [url] it is served from.
     *
     * @property description shown in `--list-assets` output.
     */
    data class Asset(
        val name: String,
        val url: String,
        val description: String
    )

    // ── Core ────────────────────────────────────────────────────────────────────

    val CORE_ONTOLOGY = Asset("core", "$BASE/core", "Linked.Archi core ontology")
    val CORE_SHAPES = Asset("core-shapes", "$BASE/core-shapes", "Linked.Archi core SHACL shapes")

    /**
     * The notation-independent viewpoint catalogue — `archvp:Roadmap` and the rest.
     *
     * Registered because the annotation routes let an author write
     * `arch:viewConformsToViewpoint archvp:Roadmap` (see `docs/converters/plantuml.md`), and until now
     * nothing loaded the document that defines those individuals. A shape constraining the property
     * with `sh:class arch:Viewpoint` reports a violation for a value nothing types, so the author's
     * annotation was unvalidatable rather than valid.
     */
    val CORE_VIEWPOINTS =
        Asset("core-viewpoints", "$BASE/core-viewpoints", "Linked.Archi notation-independent viewpoints")

    // ── Architecture processes ──────────────────────────────────────────────────

    /**
     * The Architecture Processes extension, which owns the lifecycle stage vocabulary.
     *
     * Registered because it is a *range* another metamodel points into rather than a notation of its own:
     * `ap:atLifecycleStage` and the five stages of `ap:ApplicationLifecycle` (`ap:Plan`, `ap:PhaseIn`,
     * `ap:Active`, `ap:PhaseOut`, `ap:Retired`) are what the LeanIX ontology reuses instead of minting its
     * own lifecycle terms. Each stage carries a `skos:closeMatch` to the LeanIX lifecycle documentation,
     * which is what makes the token mapping a transcription rather than a guess.
     *
     * Part of [LEANIX_DEFAULT_ONTOLOGIES] for that reason. Not in any default *shape* set — it is a
     * vocabulary, not a set of constraints.
     */
    val ARCH_PROCESSES_ONTOLOGY =
        Asset("arch-processes", "$BASE/arch-processes", "Architecture processes and lifecycle stages")

    // ── Architecture decisions ──────────────────────────────────────────────────

    /**
     * The decision extension: `ad:Decision`, `ad:Option`, `ad:hasSelectedOption` and the rest.
     *
     * Deliberately **not** in any converter's default shape set. A decision record is authored
     * outside the diagrams — the converters only ever link to one — so a graph converted from
     * `.puml` or `.bpmn` normally contains no `ad:` subject at all, and loading shapes that target
     * classes nothing instantiates costs a download to validate nothing. Add it with
     * `--shapes arch-decision-shapes` when validating a graph that does hold decision records.
     */
    val ARCH_DECISION_ONTOLOGY =
        Asset("arch-decision", "$BASE/arch-decision", "Architecture decision ontology")
    val ARCH_DECISION_SHAPES = Asset(
        "arch-decision-shapes", "$BASE/arch-decision-shapes",
        "Architecture decision SHACL shapes",
    )

    // ── UML (PlantUML output) ───────────────────────────────────────────────────

    /**
     * UML 2.5.1, which is what `plantuml2linkedarchi` emits: a PlantUML keyword maps to
     * `uml:Class`, `uml:Interface`, `uml:Association` and the rest (see `UmlTypeDefaults`).
     * PlantUML is a syntax, not a metamodel, so UML is the notation its output is typed in.
     */
    val UML_ONTOLOGY = Asset("uml", "$BASE/uml/onto", "UML 2.5.1 ontology")
    val UML_SHAPES = Asset("uml-shapes", "$BASE/uml/shapes", "UML 2.5.1 SHACL shapes")

    /**
     * The fourteen UML diagram types as `arch:Viewpoint` individuals — `umlvp:SequenceDiagram`,
     * `umlvp:ClassDiagram` and the rest.
     *
     * These are the objects of `arch:viewConformsToViewpoint` in PlantUML output — ADR 0006. A
     * viewpoint carries `arch:includesConcept` naming the metaclasses its diagram kind may draw, so
     * this document is also what a future conformance check would read.
     */
    val UML_VIEWPOINTS = Asset("uml-viewpoints", "$BASE/uml/viewpoints", "UML 2.5.1 diagram-type viewpoints")

    // There is no separate `uml-reference-data` asset. UML-DD-12 moved the nine UML Enumerations
    // into [UML_ONTOLOGY] as `owl:NamedIndividual`s closed with `owl:oneOf` and retired the
    // `uml/reference-data` namespace, which now redirects to `uml/onto`. The values a converter
    // emits — `uml:SynchCall` and the rest of `uml:MessageSort` — therefore arrive with the
    // ontology, which every `validate` run already loads. That is what lets `umlsh:MessageShape`
    // constrain them with `sh:class uml:MessageSort` at no extra fetch.

    // ── C4 (Structurizr output) ─────────────────────────────────────────────────

    /**
     * C4, which is what `structurizr2linkedarchi` emits: a workspace's people, software systems,
     * containers and components map to `c4:Person`, `c4:SoftwareSystem`, `c4:Container`,
     * `c4:Component`, and every relationship to `c4:Using`.
     */
    val C4_ONTOLOGY = Asset("c4", "$BASE/c4/onto", "C4 model ontology")
    val C4_SHAPES = Asset("c4-shapes", "$BASE/c4/shapes", "C4 model SHACL shapes")

    /** C4's view kinds as viewpoints — `c4vp:SystemContext`, `c4vp:ContainerDiagram` and the rest. */
    val C4_VIEWPOINTS = Asset("c4-viewpoints", "$BASE/c4/viewpoints", "C4 view-kind viewpoints")

    /**
     * Structurizr's deployment extension to C4 — `structurizr:DeploymentNode`,
     * `structurizr:InfrastructureNode`, `structurizr:Deployment`, `structurizr:instances` and
     * `structurizr:environment` — which C4 itself does not define. The C4 ontology says as much in
     * its own description and points here.
     *
     * Registered because `structurizr2linkedarchi` now emits those classes. It was not before: the
     * shape set already carried [STRUCTURIZR_SHAPES], whose `structsh:StructurizrElementLabelShape`
     * targets `structurizr:DeploymentNode`, but nothing loaded the document that declares
     * `structurizr:InfrastructureNode rdfs:subClassOf structurizr:DeploymentNode`. Without it an
     * infrastructure node is not reached by the shape through `rdfs:subClassOf` reasoning, so the
     * one rule that applies to it silently validated nothing.
     */
    val STRUCTURIZR_ONTOLOGY = Asset(
        "structurizr", "$BASE/c4/structurizr",
        "Structurizr deployment extension ontology",
    )

    /**
     * Structurizr's deployment extension to C4 — `structurizr:Deployment`,
     * `structurizr:DeploymentNode` — which C4 itself does not define.
     *
     * Published under `c4/structurizr-shapes`, not `structurizr/shapes`: the shapes live in the
     * C4 namespace family because Structurizr is a C4 tool. The short name stays
     * `structurizr-shapes`, which is what a user of that converter would look for.
     */
    val STRUCTURIZR_SHAPES = Asset(
        "structurizr-shapes", "$BASE/c4/structurizr-shapes",
        "Structurizr deployment extension SHACL shapes",
    )

    // ── Backstage ───────────────────────────────────────────────────────────────

    val BACKSTAGE_ONTOLOGY = Asset("backstage", "$BASE/backstage/onto", "Backstage catalog ontology")
    val BACKSTAGE_SHAPES =
        Asset("backstage-shapes", "$BASE/backstage/shapes", "Backstage catalog SHACL shapes")

    // ── LeanIX ──────────────────────────────────────────────────────────────────

    /**
     * SAP LeanIX Meta Model v4 — what `leanix2linkedarchi` types its output in.
     *
     * Twelve default fact sheet types plus the optional `System`, all rooted at `lmm:FactSheet`, which
     * is a subclass of `arch:Element`. Relationships follow the core qualified-relationship pattern with
     * `arch:domainIncludes` / `arch:rangeIncludes` declaring which way each one runs.
     */
    val LEANIX_ONTOLOGY = Asset("leanix", "$BASE/leanix/onto", "LeanIX Meta Model v4 ontology")

    /**
     * LeanIX Meta Model v3, a separate live namespace with a different set of fact sheet types
     * (`UserGroup`, `Project`, `TechPlatform`).
     *
     * Loaded by default alongside v4 because [LEANIX_SHAPES] targets `lmm3:FactSheet` as well as
     * `lmm:FactSheet`, and a shape whose target class the graph cannot resolve validates nothing.
     */
    val LEANIX_V3_ONTOLOGY = Asset("leanix-v3", "$BASE/leanix/v3/onto", "LeanIX Meta Model v3 ontology")

    /**
     * LeanIX shapes — `lmmsh:LeanIXFactSheetLabelShape`, the naming rule for fact sheets.
     *
     * Every LeanIX fact sheet is addressed by name in the portal and LeanIX has no unnamed-by-design
     * construct, so the shape requires a language-tagged `skos:prefLabel` on all of them. It targets the
     * two `FactSheet` roots rather than `arch:Element`, so it does not impose LeanIX's naming policy on
     * other notations in a merged graph.
     */
    val LEANIX_SHAPES = Asset("leanix-shapes", "$BASE/leanix/shapes", "LeanIX Meta Model SHACL shapes")

    /** LeanIX view kinds as viewpoints — `lmmvp:ApplicationPortfolio`, `lmmvp:CapabilityMap` and the rest. */
    val LEANIX_VIEWPOINTS =
        Asset("leanix-viewpoints", "$BASE/leanix/viewpoints", "LeanIX viewpoints")

    /** The SKOS taxonomy classifying LeanIX concepts by architecture layer. */
    val LEANIX_TAXONOMY = Asset("leanix-tax", "$BASE/leanix/tax", "LeanIX concept taxonomy")

    /**
     * Shapes for `leanix2linkedarchi` output: LeanIX's rules plus the core contracts.
     *
     * The LeanIX set carries the naming rule and the fact sheet attribute rules — the value sets for
     * status, subscription type and lifecycle stage, and the cardinalities the ontology deliberately does
     * not state as OWL axioms (`sh:maxCount` reports a second value; `owl:FunctionalProperty` would
     * silently infer `owl:sameAs` between the two instead).
     *
     * [CORE_SHAPES] carries the endpoint rule — `QualifiedRelationshipShape` requires exactly one
     * `arch:source` and one `arch:target` — which is what catches a relation pointing at a fact sheet the
     * export does not contain.
     */
    val LEANIX_DEFAULT_SHAPES = listOf(LEANIX_SHAPES, CORE_SHAPES)

    /**
     * Ontologies loaded with LeanIX output: v4, v3, arch-processes and core.
     *
     * Two of those four are easy to leave out and both are load-bearing, which is why the LeanIX shapes
     * document names the set it needs in its own header:
     *
     * - **v3**, because the naming shape targets `lmm3:FactSheet` as well as `lmm:FactSheet`.
     * - **[ARCH_PROCESSES_ONTOLOGY]**, because the lifecycle stage values a fact sheet carries are *its*
     *   individuals, not LeanIX's. Without it `sh:in ( ap:Plan … )` compares against terms the graph
     *   cannot resolve.
     *
     * A shape whose target class or value set the graph cannot resolve validates nothing and reports
     * nothing, which is indistinguishable from conformance.
     */
    val LEANIX_DEFAULT_ONTOLOGIES =
        listOf(LEANIX_ONTOLOGY, LEANIX_V3_ONTOLOGY, ARCH_PROCESSES_ONTOLOGY, CORE_ONTOLOGY)

    // ── ArchiMate ───────────────────────────────────────────────────────────────

    val ARCHIMATE_ONTOLOGY = Asset("archimate3", "$BASE/archimate3/onto", "ArchiMate 3 ontology")
    val ARCHIMATE_RELATIONSHIP_SHAPES =
        Asset("relationships", "$BASE/archimate3/shapes", "ArchiMate permitted source/target pairs")
    val ARCHIMATE_ELEMENT_SHAPES =
        Asset("elements", "$BASE/archimate3/element-shapes", "ArchiMate element shapes")

    /** ArchiMate 3.2's viewpoints — the objects of `arch:viewConformsToViewpoint` for `<view viewpoint="…">`. */
    val ARCHIMATE_VIEWPOINTS =
        Asset("archimate3-viewpoints", "$BASE/archimate3/viewpoints", "ArchiMate 3.2 viewpoints")

    /**
     * The shapes that enforce ADR 0006: exactly one `arch:viewConformsToViewpoint` per `arch:View`,
     * and a view's `rdf:type` compatible with its viewpoint's `arch:viewType`.
     *
     * Registered but **opt-in**, and not because it is expensive. `ViewConformsToViewpointShape`
     * declares `sh:targetClass arch:View` while living in the ArchiMate namespace, so loading it against
     * a merged graph applies ArchiMate's viewpoint policy to PlantUML, BPMN and C4 views as well — the
     * cross-notation leak P-10 argues against for label rules. Opt in with
     * `--shapes archimate3-viewpoint-shapes` when validating ArchiMate alone, or when you do want the
     * rule applied to everything.
     */
    val ARCHIMATE_VIEWPOINT_SHAPES = Asset(
        "archimate3-viewpoint-shapes", "$BASE/archimate3/viewpoint-shapes",
        "ArchiMate viewpoint conformance SHACL shapes",
    )

    // ── BPMN ────────────────────────────────────────────────────────────────────

    val BPMN_ONTOLOGY = Asset("bpmn", "$BASE/bpmn/onto", "BPMN 2.0.2 semantic ontology")

    /** BPMN's diagram kinds as viewpoints — `bpmnvp:ProcessFlow`, `bpmnvp:CollaborationDiagram` and the rest. */
    val BPMN_VIEWPOINTS = Asset("bpmn-viewpoints", "$BASE/bpmn/viewpoints", "BPMN diagram-kind viewpoints")

    val BPMN_DI_ONTOLOGY = Asset("bpmn-di", "$BASE/bpmn/di", "BPMN diagram interchange ontology")
    val BPMN_DI_CORE_ONTOLOGY = Asset("bpmn-di-core", "$BASE/bpmn/di-core", "OMG DI abstract ontology")
    val BPMN_DC_ONTOLOGY = Asset("bpmn-dc", "$BASE/bpmn/dc", "OMG DC datatypes ontology")
    val BPMN_INFRA_ONTOLOGY = Asset("bpmn-infra", "$BASE/bpmn/infra", "BPMN infrastructure ontology")
    /**
     * The BPMN suite aggregator: an `owl:imports`-only document naming the five BPMN ontology
     * packages.
     *
     * It carries **no axioms of its own**, and SHACL processors do not dereference
     * `owl:imports`, so loading it contributes nothing to a validation run. It is registered
     * so `--ontology bpmn-suite` still resolves, but it is deliberately absent from
     * [BPMN_ALL_ONTOLOGIES] — including it would cost a fetch per run to add zero triples.
     *
     * It used to hold the BPMN-to-core alignment (`bpmn:BaseElement rdfs:subClassOf arch:Element`
     * and the connector classes). Those axioms now live in `bpmn/onto` itself, declared on the
     * classes they describe, so the alignment arrives with the ontology that defines them.
     */
    val BPMN_SUITE_IMPORTS =
        Asset("bpmn-suite", "$BASE/bpmn/suite", "BPMN suite owl:imports aggregator (no axioms of its own)")

    val BPMN_SHAPES = Asset("bpmn-shapes", "$BASE/bpmn/onto-shapes", "BPMN semantic SHACL shapes")
    val BPMN_DI_SHAPES = Asset("bpmn-di-shapes", "$BASE/bpmn/di-shapes", "BPMN DI SHACL shapes")
    val BPMN_DI_CORE_SHAPES =
        Asset("bpmn-di-core-shapes", "$BASE/bpmn/di-core-shapes", "OMG DI SHACL shapes")
    val BPMN_DC_SHAPES = Asset("bpmn-dc-shapes", "$BASE/bpmn/dc-shapes", "OMG DC SHACL shapes")
    val BPMN_INFRA_SHAPES =
        Asset("bpmn-infra-shapes", "$BASE/bpmn/infra-shapes", "BPMN infrastructure SHACL shapes")

    /**
     * Shapes that apply to the **normalized** BPMN output the converter emits by default:
     * the semantic model, the `bpmn:definitions` infrastructure, and the core shapes.
     *
     * [CORE_SHAPES] belongs here because the BPMN shapes deliberately do not restate what core
     * already covers: `bpmn/onto` declares SequenceFlow, MessageFlow and the other connectors to
     * be `arch:QualifiedRelationship`, and `core-shapes#QualifiedRelationshipShape` is what then
     * checks that each one has exactly one `arch:source` and `arch:target`. Without it that
     * contract goes unchecked. Naming is not affected — the core label shapes were withdrawn, and
     * BPMN's own `RequiredNameShape` in [BPMN_SHAPES] is the authoritative rule.
     */
    val BPMN_DEFAULT_SHAPES = listOf(BPMN_SHAPES, BPMN_INFRA_SHAPES, CORE_SHAPES)

    /**
     * Diagram-interchange shapes. These constrain the *raw* DI structures (`di:bounds`
     * pointing at a `dc:Bounds` node, `di:waypoint`, `di:rootElement`). The converter
     * flattens geometry into `archvis:bounds-*` unless `--emit-raw-di-geometry` is set,
     * so these are not part of the default set — add them with
     * `--shapes di` when converting with raw DI geometry.
     */
    val BPMN_DI_ALL_SHAPES = listOf(BPMN_DI_SHAPES, BPMN_DI_CORE_SHAPES, BPMN_DC_SHAPES)

    /** Every BPMN shape document. */
    val BPMN_ALL_SHAPES = BPMN_DEFAULT_SHAPES + BPMN_DI_ALL_SHAPES

    /**
     * Every BPMN ontology that carries axioms, loaded so SHACL can resolve the class hierarchy —
     * including the alignment to `arch:Element` / `arch:QualifiedRelationship`, which `bpmn/onto`
     * now declares itself. [BPMN_SUITE_IMPORTS] is excluded: see its own note.
     */
    val BPMN_ALL_ONTOLOGIES = listOf(
        BPMN_ONTOLOGY, BPMN_DI_ONTOLOGY, BPMN_DI_CORE_ONTOLOGY,
        BPMN_DC_ONTOLOGY, BPMN_INFRA_ONTOLOGY
    )

    // ── Metamodel manifests ─────────────────────────────────────────────────────

    /**
     * The `arch:Metamodel` manifests — the objects of `arch:modelConformsToMetamodel` (ADR 0006).
     *
     * A manifest is the discovery entry point for a modelling language: it aggregates the ontology,
     * taxonomy, shapes, viewpoints and reference data of one *version* of one language, and declares
     * `arch:basedOnFramework`. Converters emit the IRI without needing the document, so these are
     * registered for the consumer side — a query that reads a metamodel's label, or takes the
     * `arch:basedOnFramework` hop, needs the manifest in the graph.
     *
     * Deliberately absent from every default set. A manifest carries no axioms a shape can use; it is
     * navigation metadata, so loading it during validation costs a fetch to add nothing. Add with
     * `--ontology uml-metamodel` when the merged graph is meant to be browsable by language.
     *
     * One per version, which is the whole of issue 6 in `todo/UPSTREAM-ISSUES-meta.md`: ArchiMate
     * has two and nothing upstream relates them, so "every ArchiMate model" is not yet a single query.
     */
    val UML_METAMODEL = Asset("uml-metamodel", "$BASE/uml/metamodel", "UML 2.5.1 metamodel manifest")
    val C4_METAMODEL = Asset("c4-metamodel", "$BASE/c4/metamodel", "C4 metamodel manifest")
    val BPMN_METAMODEL = Asset("bpmn-metamodel", "$BASE/bpmn/metamodel", "BPMN 2.0.2 metamodel manifest")
    val BPMN_LITE_METAMODEL =
        Asset("bpmn-lite-metamodel", "$BASE/bpmn-lite/metamodel", "BPMN Lite metamodel manifest")
    val ARCHIMATE3_METAMODEL =
        Asset("archimate3-metamodel", "$BASE/archimate3/metamodel", "ArchiMate 3.2 metamodel manifest")
    val ARCHIMATE4_METAMODEL =
        Asset("archimate4-metamodel", "$BASE/archimate4/metamodel", "ArchiMate 4.0 metamodel manifest")
    val BACKSTAGE_METAMODEL =
        Asset("backstage-metamodel", "$BASE/backstage/metamodel", "Backstage catalog metamodel manifest")

    /**
     * The LeanIX Meta Model v4 manifest, declaring `lmmmm:LeanIXv4` and `lmmmm:LeanIXFramework`.
     *
     * Also the one manifest that aggregates deliverable templates
     * (`lmmmm:...deliverable-templates#ApplicationPortfolioReport`), which nothing here reads yet.
     */
    val LEANIX_METAMODEL =
        Asset("leanix-metamodel", "$BASE/leanix/metamodel", "LeanIX Meta Model v4 metamodel manifest")

    /**
     * The LeanIX Meta Model v3 manifest, declaring `lmm3mm:LeanIXv3`.
     *
     * Shares `lmmmm:LeanIXFramework` with v4 rather than minting a second framework individual — the two
     * are versions of one product, and this is the case [Metamodels] issue 6 asks the ArchiMate manifests
     * to follow. Registered for a consumer reading a v3-shaped graph; this converter emits v4.
     */
    val LEANIX_V3_METAMODEL =
        Asset("leanix-v3-metamodel", "$BASE/leanix/v3/metamodel", "LeanIX Meta Model v3 metamodel manifest")

    /** Every metamodel manifest, for `--ontology metamodels` on a merged multi-notation graph. */
    val ALL_METAMODELS = listOf(
        UML_METAMODEL, C4_METAMODEL, BPMN_METAMODEL, BPMN_LITE_METAMODEL,
        ARCHIMATE3_METAMODEL, ARCHIMATE4_METAMODEL, BACKSTAGE_METAMODEL,
        LEANIX_METAMODEL, LEANIX_V3_METAMODEL,
    )

    /** Every viewpoint catalogue, the range of `arch:viewConformsToViewpoint` across all notations. */
    val ALL_VIEWPOINTS = listOf(
        CORE_VIEWPOINTS, UML_VIEWPOINTS, C4_VIEWPOINTS, BPMN_VIEWPOINTS, ARCHIMATE_VIEWPOINTS,
        LEANIX_VIEWPOINTS,
    )

    /** Shapes for `plantuml2linkedarchi` output: UML plus the core contracts. */
    val UML_DEFAULT_SHAPES = listOf(UML_SHAPES, CORE_SHAPES)

    /** Shapes for `structurizr2linkedarchi` output: C4, its deployment extension, plus core. */
    val C4_DEFAULT_SHAPES = listOf(C4_SHAPES, STRUCTURIZR_SHAPES, CORE_SHAPES)

    /**
     * Ontologies for `structurizr2linkedarchi` output, so `rdfs:subClassOf` reasoning resolves all
     * three class hierarchies the converter emits into.
     *
     * [STRUCTURIZR_ONTOLOGY] is what carries `structurizr:InfrastructureNode rdfs:subClassOf
     * structurizr:DeploymentNode` and both classes' alignment to `arch:Element`. Loading C4 and core
     * alone left every deployment element unreachable from the shapes that target it.
     *
     * [ARCH_DECISION_ONTOLOGY] is here because a Structurizr workspace's `!adrs` block holds decision
     * records **inline**, so this converter emits `ad:Decision` subjects rather than merely linking to
     * one. The ontology declares `ad:Decision rdfs:subClassOf arch:Element` and types the five
     * `ad:DecisionState` individuals, so without it a decision is unreachable from anything targeting
     * `arch:Element` and its state is an untyped IRI.
     *
     * The decision *shapes* stay out of [C4_DEFAULT_SHAPES] deliberately, as they do everywhere else —
     * most workspaces carry no ADRs, and the constraints are worth a download only for one that does.
     * `validate --shapes arch-decision-shapes` adds them.
     */
    val C4_DEFAULT_ONTOLOGIES =
        listOf(C4_ONTOLOGY, STRUCTURIZR_ONTOLOGY, ARCH_DECISION_ONTOLOGY, CORE_ONTOLOGY)

    /** All registered assets, used to resolve short names and to power `--list-assets`. */
    val ALL: List<Asset> = listOf(
        CORE_ONTOLOGY, CORE_SHAPES, CORE_VIEWPOINTS,
        ARCH_PROCESSES_ONTOLOGY,
        ARCH_DECISION_ONTOLOGY, ARCH_DECISION_SHAPES,
        UML_ONTOLOGY, UML_SHAPES, UML_VIEWPOINTS,
        C4_ONTOLOGY, C4_SHAPES, STRUCTURIZR_ONTOLOGY, STRUCTURIZR_SHAPES, C4_VIEWPOINTS,
        BACKSTAGE_ONTOLOGY, BACKSTAGE_SHAPES,
        LEANIX_ONTOLOGY, LEANIX_V3_ONTOLOGY, LEANIX_SHAPES, LEANIX_VIEWPOINTS, LEANIX_TAXONOMY,
        ARCHIMATE_ONTOLOGY, ARCHIMATE_RELATIONSHIP_SHAPES, ARCHIMATE_ELEMENT_SHAPES,
        ARCHIMATE_VIEWPOINTS, ARCHIMATE_VIEWPOINT_SHAPES,
        BPMN_ONTOLOGY, BPMN_DI_ONTOLOGY, BPMN_DI_CORE_ONTOLOGY, BPMN_DC_ONTOLOGY,
        BPMN_INFRA_ONTOLOGY, BPMN_SUITE_IMPORTS, BPMN_VIEWPOINTS,
        BPMN_SHAPES, BPMN_DI_SHAPES, BPMN_DI_CORE_SHAPES, BPMN_DC_SHAPES, BPMN_INFRA_SHAPES
    ) + ALL_METAMODELS

    private val byName: Map<String, Asset> = ALL.associateBy { it.name }

    /** Looks up a registered asset by short name, or null when the name is unknown. */
    fun byName(name: String): Asset? = byName[name]

    /** Short names of all registered assets, sorted for stable help output. */
    fun names(): List<String> = byName.keys.sorted()
}
