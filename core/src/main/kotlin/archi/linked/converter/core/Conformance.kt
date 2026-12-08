package archi.linked.converter.core

import archi.linked.converter.core.extension.ExtensionAssertion
import archi.linked.converter.core.extension.ExtensionValue
import archi.linked.converter.core.extension.Resolution
import archi.linked.converter.core.extension.ValueResolver

/**
 * The published vocabularies a converter points at when it says what a model and a view *are*.
 *
 * Two facts, two properties, both declared in the core ontology and both with a published range:
 *
 * - `arch:modelConformsToMetamodel` → an `arch:Metamodel` individual from [Metamodels]
 * - `arch:viewConformsToViewpoint` → an `arch:Viewpoint` individual from a notation's viewpoint
 *   catalogue, whose namespace is in [ViewpointNamespaces]
 *
 * See ADR 0006 for why these are IRIs from an upstream document rather than converter-minted classes
 * or strings, and `PublishedAssets` for the documents that define them.
 *
 * Everything here is a plain `String` rather than an RDF4J `IRI`: emitters hold a `ValueFactory` and
 * resolve on use, exactly as `UmlTypeDefaults` does for its class and individual IRIs.
 */
object Conformance {

    /** Base URL of the Linked.Archi metamodel registry, matching `PublishedAssets.BASE`. */
    const val BASE = "https://meta.linked.archi"

    /**
     * The `arch:Metamodel` individuals, one per version of one modelling language.
     *
     * A converter emits the metamodel of the **language it types its output in**, which is not always
     * the language of its input syntax. PlantUML is a syntax whose output is typed in UML, and
     * Structurizr is a tool whose output is typed in C4 — the same reasoning `PublishedAssets` records
     * for why those converters load UML and C4 shapes.
     *
     * These are version-specific on purpose: a model conforms to ArchiMate 3.2, not to ArchiMate in
     * general. Grouping them by language needs an upstream fix — issue 6 in
     * `todo/UPSTREAM-ISSUES-meta.md` — because each version's manifest declares
     * `arch:basedOnFramework` against a Framework individual minted in its own namespace, so the
     * language-level hop resolves to two unrelated IRIs.
     */
    object Metamodels {
        /** UML 2.5.1 — emitted by `plantuml2linkedarchi`. */
        const val UML2 = "$BASE/uml/metamodel#UML2"

        /** C4 — emitted by `structurizr2linkedarchi`. */
        const val C4 = "$BASE/c4/metamodel#C4Model"

        /** BPMN 2.0.2 — emitted by `bpmn2linkedarchi` for a full BPMN conversion. */
        const val BPMN2 = "$BASE/bpmn/metamodel#BPMN2"

        /**
         * BPMN Lite — the reduced profile selected by `config/type-mapping-bpmn-lite.yml`.
         *
         * A profile of the same specification, but a different metamodel with its own manifest and its
         * own concept set, so a model converted under it conforms to this rather than to [BPMN2].
         */
        const val BPMN_LITE = "$BASE/bpmn-lite/metamodel#BPMNLite"

        /** ArchiMate 3.2. */
        const val ARCHIMATE_3_2 = "$BASE/archimate3/metamodel#ArchiMate3.2"

        /** ArchiMate 4.0. */
        const val ARCHIMATE_4 = "$BASE/archimate4/metamodel#ArchiMate4"

        /** The Backstage software catalog — emitted by `backstage2linkedarchi`. */
        const val BACKSTAGE = "$BASE/backstage/metamodel#BackstageCatalog"

        /**
         * SAP LeanIX Meta Model v4 — emitted by `leanix2linkedarchi`.
         *
         * Declared by the published manifest at `leanix/metamodel`, which also declares
         * `lmmmm:LeanIXFramework` and reaches the ontology, shapes, viewpoints and taxonomy through
         * `arch:modelConcepts`, `arch:formalRules`, `arch:architectureViewpoints` and
         * `arch:conceptClassification`.
         *
         * Version-specific like the rest, and here the versions genuinely differ: v3 declares
         * `UserGroup`, `Project` and `TechPlatform` where v4 declares `Organization`, `Initiative` and
         * `Platform`, so a model conforms to one or the other. v3 has its own live namespace
         * (`leanix/v3/onto#`); a converter reading a v3-shaped workspace would need [LEANIX_V3] once a
         * v3 manifest exists to point at.
         */
        const val LEANIX = "$BASE/leanix/metamodel#LeanIXv4"

        /**
         * The v3 metamodel individual, for a workspace still on Meta Model v3.
         *
         * Reserved rather than emitted: `leanix/v3/onto#` is published but no v3 *manifest* is, so this
         * IRI has nothing behind it yet and the converter never emits it. Recorded in
         * `todo/UPSTREAM-REQUEST-leanix-attributes.md`.
         */
        const val LEANIX_V3 = "$BASE/leanix/v3/metamodel#LeanIXv3"
    }

    /**
     * Default namespaces of the viewpoint catalogues, each overridable by its own CLI option.
     *
     * Separate options rather than derived from the ontology namespace: `--ns-puml` points at
     * `uml/onto#` and the viewpoints live in `uml/viewpoints#`, so deriving one from the other would
     * mean string surgery on a value a user is allowed to repoint anywhere.
     */
    object ViewpointNamespaces {
        /** `umlvp:` — the fourteen UML 2.5.1 diagram types. */
        const val UML = "$BASE/uml/viewpoints#"

        /** `c4vp:` — C4's view kinds. */
        const val C4 = "$BASE/c4/viewpoints#"

        /** `bpmnvp:` — BPMN's diagram kinds. */
        const val BPMN = "$BASE/bpmn/viewpoints#"

        /** `amvp:` — ArchiMate 3.2's viewpoints. */
        const val ARCHIMATE = "$BASE/archimate3/viewpoints#"

        /** `archvp:` — the notation-independent catalogue, which authors reach for in annotations. */
        const val CORE = "$BASE/core-viewpoints#"
    }

    /**
     * The assertion by which an author already declared [predicateIri] about the view, or null.
     *
     * A converter detects the diagram kind from syntax and asserts a viewpoint from it, but both
     * annotation routes let an author state `arch:viewConformsToViewpoint` directly — the index
     * `links:` block and PlantUML's `'!la-view-link`. The declared value wins and the detected one is
     * suppressed, which is the precedence `DeclaredTitle.forView` applies to titles: whoever wrote it
     * down beats whatever was inferred.
     *
     * This is not merely tidy. Both values land on the same predicate, and
     * `archimate3.2-viewpoint-shapes.ttl` constrains it with `sh:maxCount 1`, so emitting both would
     * give the view two viewpoints and turn an author's annotation into a validation failure.
     *
     * Predicates are resolved through the same [ValueResolver] path the emitter uses, so a prefix the
     * author bound themselves is honoured and an absolute IRI matches a CURIE naming the same term.
     * A predicate that does not resolve is not this function's problem — it is reported later, by the
     * emitter that tries to write it — so it simply does not match.
     *
     * @param prefixes the author's prefix table, most local declaration already winning
     */
    /**
     * The BPMN metamodel a conversion typed its output in: [Metamodels.BPMN2] or
     * [Metamodels.BPMN_LITE].
     *
     * Inferred from where [typeMapping] points its types rather than from a flag, because there is no
     * flag — BPMN Lite is selected by passing `--type-mapping config/type-mapping-bpmn-lite.yml`, which
     * is an ordinary type mapping whose values happen to be `bpmn-lite/onto#` IRIs. Reading the
     * destination namespace is therefore reading the actual decision rather than a proxy for it.
     *
     * A partial mapping counts as Lite: the mapping redirects only the types it names, so a file using
     * a construct the profile omits still leaves `bpmn:` types in the graph. The model is nonetheless
     * being expressed in the profile, and it is the profile a reader needs to know about.
     */
    fun bpmnMetamodel(typeMapping: TypeMapping): String {
        val mapped = typeMapping.elements.values + typeMapping.relationships.values
        val lite = mapped.any { it.startsWith("$BASE/bpmn-lite/") }
        return if (lite) Metamodels.BPMN_LITE else Metamodels.BPMN2
    }

    fun declaredAssertion(
        assertions: List<ExtensionAssertion>,
        prefixes: Map<String, String>,
        predicateIri: String,
    ): ExtensionAssertion? = assertions.firstOrNull { assertion ->
        val resolved = ValueResolver.resolve(
            ExtensionValue.of(assertion.predicate) { prefixes[it] },
            bareNameBase = null,
            bareNameOption = "--ns-global-id",
        )
        resolved is Resolution.AsIri && resolved.iri == predicateIri
    }
}
