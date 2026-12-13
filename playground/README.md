# Playground

Self-contained examples for each converter. Copy this directory anywhere, point at
the JARs, and run.

## Structure

```
playground/
├── archimate/
│   └── payment-platform.xml             Sample ArchiMate Exchange XML
├── bpmn/
│   ├── diagram-index.yaml               Model `order-domain` with both processes as views
│   ├── order-fulfillment.bpmn           Sample BPMN 2.0 process
│   └── returns-handling.bpmn            Second process — second view of the same model
├── plantuml/
│   ├── diagram-index.yaml               Model `shop` with all three diagrams as views
│   ├── inventory-domain.puml            Class diagram (domain model)
│   ├── stock-replenishment.puml         Second view — shares Warehouse / StockItem / Supplier
│   └── checkout-sequence.puml           Sequence diagram (service calls)
├── structurizr/
│   └── sample-workspace.json            Structurizr workspace (C4 model)
├── config/
│   ├── type-mapping-archimate.yml       ArchiMate reference config (predicates)
│   ├── type-mapping-bpmn-full.yml       BPMN full reference config (predicates)
│   ├── type-mapping-bpmn-lite.yml       BPMN → BPMN Lite ontology override
│   ├── type-mapping-c4.yml             C4/Structurizr reference config
│   ├── type-mapping-plantuml.yml        PlantUML → UML ontology reference
│   ├── type-mapping-plantuml-custom.yml Example: custom domain ontology mapping
│   └── shape-config-bpmn.yml            BPMN SVG shape styling (render command)
├── run-archimate-trig.sh                ArchiMate → TriG (named graphs)
├── run-archimate-ttl.sh                 ArchiMate → Turtle (flat)
├── run-archisurance.sh                  ArchiSurance reference model (downloaded on first run)
├── run-archimetal.sh                    ArchiMetal reference model (downloaded on first run)
├── run-bpmn-full-trig.sh               BPMN full → TriG (named graphs)
├── run-bpmn-full-ttl.sh                BPMN full → Turtle (flat)
├── run-bpmn-lite-trig.sh               BPMN Lite → TriG (uses config)
├── run-bpmn-render-svg.sh              BPMN → SVG (hyperlinked, uses shape config)
├── run-plantuml-class-trig.sh          PlantUML class → TriG (one view of the shop model)
├── run-plantuml-class-ttl.sh           PlantUML class → Turtle (flat)
├── run-plantuml-sequence-trig.sh       PlantUML sequence → TriG (one view of the shop model)
├── run-plantuml-views.sh               Three diagrams → ONE model, shared elements
├── run-structurizr-trig.sh             Structurizr/C4 → TriG (named graphs)
├── run-structurizr-ttl.sh              Structurizr/C4 → Turtle (flat)
├── run-all.sh                           Runs everything
└── out/                                 Generated output (gitignored)
```

## Quick start

```bash
# 1. Build the converters (from project root)
./gradlew build

# 2. Run all examples
bash playground/run-all.sh

# 3. Or run individually
bash playground/run-archimate-trig.sh
bash playground/run-bpmn-full-ttl.sh
bash playground/run-plantuml-class-trig.sh
```

## TriG vs Turtle

Every converter emits three named graphs per model:

```
{base}{notation}/{modelId}/graph/semantic    ← elements, relationships, folders, views
{base}{notation}/{modelId}/graph/views       ← archvis: nodes, links, geometry
{base}{notation}/{modelId}/graph/provenance  ← timestamp, source file, converter
```

The `arch:View` resource is in `semantic` with the rest of the model content; `graph/views` holds only
where that view's boxes are drawn. So dropping `graph/views` leaves you the model and its diagrams
without the geometry.

### What you get with TriG

TriG wraps each graph in a `<graphIRI> { ... }` block. This preserves graph
boundaries so downstream tools can:

- **Load selectively**: import only the semantic graph, skip views/provenance
- **Query by graph**: `GRAPH <.../graph/semantic> { ?s ?p ?o }` in SPARQL
- **Drop provenance**: delete conversion metadata without touching model data
- **Merge multiple models**: each model's graphs stay separate in the same file

```trig
@prefix arch: <https://meta.linked.archi/core#> .
@prefix bpmn: <https://meta.linked.archi/bpmn/onto#> .

<https://example.org/la/bpmn/order-fulfillment/graph/semantic> {

    <.../element/Task_ValidateOrder> a bpmn:UserTask, arch:Element ;
        bpmn:name "Validate Order" .

    <.../relationship/Flow_1> a bpmn:SequenceFlow, arch:QualifiedRelationship ;
        arch:source <.../element/Start_OrderReceived> ;
        arch:target <.../element/Task_ValidateOrder> .
}

<https://example.org/la/bpmn/order-fulfillment/graph/views> {

    <.../view/...#node-Shape_Validate> a archvis:ArchNode ;
        archvis:view <.../view/BPMNDiagram_1> ;
        archvis:archElement <.../element/Task_ValidateOrder> ;
        archvis:bounds-x "270"^^xsd:double ;
        archvis:bounds-y "190"^^xsd:double .
}

<https://example.org/la/bpmn/order-fulfillment/graph/provenance> {

    <.../bpmn/order-fulfillment> 
        dct:created "2026-06-06T07:33:..." ;
        dct:source "order-fulfillment.bpmn" ;
        dct:creator "bpmn2linkedarchi" .
}
```

### What you get with Turtle

All triples are merged into a single default graph. The graph IRIs are lost:

```turtle
@prefix arch: <https://meta.linked.archi/core#> .
@prefix bpmn: <https://meta.linked.archi/bpmn/onto#> .

<.../element/Task_ValidateOrder> a bpmn:UserTask, arch:Element ;
    bpmn:name "Validate Order" .

<.../relationship/Flow_1> a bpmn:SequenceFlow, arch:QualifiedRelationship ;
    arch:source <.../element/Start_OrderReceived> ;
    arch:target <.../element/Task_ValidateOrder> .

<.../view/...#node-Shape_Validate> a archvis:ArchNode ;
    archvis:view <.../view/BPMNDiagram_1> ;
    archvis:archElement <.../element/Task_ValidateOrder> .

<.../bpmn/order-fulfillment> dct:created "2026-06-06T07:33:..." .
```

### When to use which

| Scenario | Format |
|----------|--------|
| Loading into Apache Jena / Fuseki / GraphDB / Oxigraph | **TRIG** |
| SPARQL queries that filter by graph (e.g. "semantic only") | **TRIG** |
| Merging output from multiple converters into one dataset | **TRIG** |
| Simple inspection / diffing / grepping | **TURTLE** |
| Tools that only accept Turtle (some validators, simple parsers) | **TURTLE** |
| Human reading in a text editor | **TURTLE** |

### SPARQL examples (TriG-loaded data)

```sparql
# All elements in the semantic graph only (excludes view nodes, provenance)
SELECT ?elem ?type ?label
FROM NAMED <https://example.org/la/bpmn/order-fulfillment/graph/semantic>
WHERE {
    GRAPH <https://example.org/la/bpmn/order-fulfillment/graph/semantic> {
        ?elem a arch:Element, ?type .
        OPTIONAL { ?elem bpmn:name ?label }
    }
}

# Provenance: when was this model converted?
SELECT ?created ?source
WHERE {
    GRAPH <https://example.org/la/bpmn/order-fulfillment/graph/provenance> {
        ?model dct:created ?created ; dct:source ?source .
    }
}

# All view nodes with their geometry (views graph only)
SELECT ?node ?x ?y ?w ?h
WHERE {
    GRAPH <https://example.org/la/bpmn/order-fulfillment/graph/views> {
        ?node a archvis:ArchNode ;
            archvis:bounds-x ?x ; archvis:bounds-y ?y ;
            archvis:bounds-w ?w ; archvis:bounds-h ?h .
    }
}
```

## Output examples

### ArchiMate TriG (named graphs)

```trig
<https://example.org/la/model/payment-platform/graph/semantic> {
  <.../element/id-ac-gateway> a am:ApplicationComponent, arch:Element ;
      dct:identifier "id-ac-gateway" ;
      skos:prefLabel "Payment Gateway"@en .

  <.../relationship/id-rel-1> a am:Serving, arch:QualifiedRelationship ;
      arch:source <.../element/id-ac-gateway> ;
      arch:target <.../element/id-bs-payment> .
}

<https://example.org/la/model/payment-platform/graph/provenance> {
  <.../model/payment-platform> a arch:Model ;
      prov:generatedAtTime "2026-06-06T..." ;
      skos:notation "payment-platform" .
}
```

### BPMN Full TriG

```trig
<https://example.org/la/bpmn/order-fulfillment/graph/semantic> {
  <.../element/Task_ValidateOrder> a bpmn:UserTask, arch:Element ;
      bpmn:name "Validate Order" ;
      bpmn:id "Task_ValidateOrder" .

  <.../relationship/Flow_1> a bpmn:SequenceFlow, arch:QualifiedRelationship ;
      arch:source <.../element/Start_OrderReceived> ;
      arch:target <.../element/Task_ValidateOrder> .
}
```

### BPMN Lite TriG (same data, simplified types)

```trig
<.../element/Task_ValidateOrder> a bpmnl:UserTask, arch:Element .
<.../relationship/Flow_1> a bpmnl:SequenceFlow, arch:QualifiedRelationship .
```

### PlantUML Turtle (flat)

```turtle
<.../element/Warehouse> a uml:Class, arch:Element ;
    dct:identifier "Warehouse" ;
    skos:prefLabel "Warehouse"@en .

<.../element/StockItem> a uml:Class, arch:Element ;
    dct:identifier "StockItem" ;
    skos:prefLabel "StockItem"@en .

<.../relationship/Warehouse__StockItem> a uml:Composition, arch:QualifiedRelationship ;
    arch:source <.../element/Warehouse> ;
    arch:target <.../element/StockItem> .
```

## Configuration

All configs live in `config/` — each script references them by relative path.

| Config file | Purpose |
|-------------|---------|
| `type-mapping-archimate.yml` | Documents ArchiMate defaults + adds predicate/qualifiedPredicate mappings |
| `type-mapping-bpmn-full.yml` | Documents BPMN full defaults + adds predicates |
| `type-mapping-bpmn-lite.yml` | **Overrides** BPMN types → BPMN Lite ontology |
| `type-mapping-plantuml.yml` | Documents PlantUML → UML defaults |
| `type-mapping-plantuml-custom.yml` | Example: maps PlantUML → hypothetical domain ontology |

---

## Using external reference models

The playground ships small, purpose-built sample files for quick testing. For
more comprehensive validation you can use well-known public reference models.

### ArchiSurance (ArchiMate)

The [ArchiSurance Case Study](https://publications.opengroup.org/more-categories/case-studies/archimate/y121)
is the canonical ArchiMate example published by The Open Group. It's a rich model
(~120 elements, ~176 relationships across all ArchiMate layers) useful for
stress-testing the converter with real-world complexity.

**Runnable script:** `run-archisurance.sh` fetches the Exchange XML from The Open
Group on first use and converts the cached copy to both
Turtle and TriG.

```bash
bash playground/run-archisurance.sh
# Output: out/archisurance.ttl, out/archisurance.trig

bash playground/run-archimetal.sh
# Output: out/archimetal.ttl, out/archimetal.trig
```

To update the local copies from upstream:

```bash
bash playground/update-external-models.sh
```

**Source repositories:**

| Repository | Format | Views | Notes |
|---|---|---|---|
| [Open Group — ArchiSurance](https://www.opengroup.org/xsd/archimate/examples/Case_Studies/Archisurance.xml) | Open Group Exchange XML (v2.1) | ✅ 17 views | **Used by `run-archisurance.sh`** — official source with full diagram data |
| [Open Group — ArchiMetal](https://www.opengroup.org/xsd/archimate/examples/Case_Studies/ArchiMetal.xml) | Open Group Exchange XML (v2.1) | ✅ 83 views | **Used by `run-archimetal.sh`** — larger model (562 elements, 760 relationships) |
| [archimatetool/ArchiModels](https://github.com/archimatetool/ArchiModels) (archived) | Open Group Exchange XML (v2.1) | ❌ | Older export without views |
| [yasenstar/ArchiSurance_Practice](https://github.com/yasenstar/ArchiSurance_Practice) | Archi native `.archimate` | ✅ | Practice examples with TOGAF ADM phases — requires Archi export to Exchange XML |
| [archimate-models/archisurance](https://github.com/archimate-models/archisurance) | Archi coArchi (split XML) | ✅ | Collaboration-ready format with diagrams — requires Archi export to Exchange XML |

> **Note:** Only the Open Group Exchange XML format is supported by the converter.
> To use models from the Archi-native repos, export them to Exchange format from
> [Archi](https://www.archimatetool.com) first (File → Export → Open Exchange XML).
> Check "Include diagram information" to include views with coordinates.

> **Views and `archvis:` output:** The converter emits `archvis:ArchNode` geometry
> (bounds, styles) only when the input Exchange XML contains `<views>` with `<node>`
> elements. The v2.1 ArchiSurance export lacks views; use the btotr gist or export
> from Archi with diagrams to get full visual output.

> **Licensing:** The ArchiSurance model originates from The Open Group. The
> `archimatetool/ArchiModels` repo is published under the MIT license (Archi tool).
> The `yasenstar/ArchiSurance_Practice` repo is GPL-3.0. None are bundled in this
> repo — the script fetches on demand.

---

## Ontology references

| Prefix | Namespace | Asset |
|--------|-----------|-------|
| `arch:` | `https://meta.linked.archi/core#` | [Core ontology](https://meta.linked.archi/core#) |
| `archvis:` | `https://meta.linked.archi/core-vis#` | [Core-Vis ontology](https://meta.linked.archi/core-vis#) |
| `am:` | `https://meta.linked.archi/archimate3/onto#` | [ArchiMate 3.2](https://meta.linked.archi/archimate3/onto#) |
| `bpmn:` | `https://meta.linked.archi/bpmn/onto#` | [BPMN 2.0.2 full](https://meta.linked.archi/bpmn/onto#) |
| `bpmnl:` | `https://meta.linked.archi/bpmn-lite/onto#` | [BPMN Lite](https://meta.linked.archi/bpmn-lite/onto#) |
| `uml:` | `https://meta.linked.archi/uml/onto#` | [UML 2.5.1](https://meta.linked.archi/uml/onto#) |
| `c4:` | `https://meta.linked.archi/c4/onto#` | [C4 Model](https://meta.linked.archi/c4/onto#) |
