# Linked.Archi Converters

A unified multi-module Gradle project for converting modelling notations to
**RDF datasets aligned to the Linked.Archi foundational ontology**.

Each converter reads a source notation (ArchiMate, BPMN, PlantUML) and produces
a named-graph RDF dataset (TriG/Turtle/JSON-LD) consumable by `rdf2docs` and
SPARQL-based tooling without any notation-specific logic on the consumer side.

---

## Architecture

```mermaid
graph TB
    subgraph core["core"]
        UriUtil
        IriMinting
        TypeMapping
        OutputFormat
        RdfIo
        LinkedArchiVocab
        BaseLinkedArchiEmitter
        ConversionVerifier
        DiagramsIndex
        BaseConvertCommand
        BaseValidateCommand
    end

    subgraph svg-core["svg-core"]
        BaseRenderCommand
    end

    subgraph converters["Notation Converters"]
        subgraph am["converter-archimate"]
            ExchangeParser
            ExchangeModel
            AM_Emitter["LinkedArchiEmitter"]
            AM_Convert["ConvertCommand"]
            ValidateCommand
        end
        subgraph bpmn["converter-bpmn"]
            MetaModel
            BpmnXmlToRdfConverter
            BPMN_Emitter["LinkedArchiEmitter"]
            FolderStructure
            BpmnSvgRenderer
            BPMN_Convert["ConvertCommand"]
        end
        subgraph puml["converter-plantuml"]
            PlantUmlParser
            PumlModel
            PUML_Emitter["LinkedArchiEmitter"]
            PumlSvgRenderer
            PUML_Convert["ConvertCommand"]
        end
    end

    core --> am
    core --> bpmn
    core --> puml
    svg-core --> bpmn
    svg-core --> puml
```

### Data flow (per converter)

```mermaid
flowchart LR
    A["Source file\n(XML / BPMN / .puml)"] --> B["Parser\n(notation-specific)"]
    B --> C["Intermediate model\n(Kotlin data classes)"]
    C --> D["LinkedArchiEmitter\n(extends BaseLinkedArchiEmitter)"]
    D --> E["RDF Model\n(RDF4J in-memory)"]
    E --> F["RdfIo\nserialization"]
    F --> G["Output file\n(TriG / Turtle / JSON-LD)"]
```

### Component interactions

```mermaid
flowchart TB
    subgraph CLI["CLI Layer (Picocli)"]
        ConvertCmd["ConvertCommand\n(extends BaseConvertCommand)"]
        ValidateCmd["ValidateCommand\n(extends BaseValidateCommand)"]
        RenderCmd["RenderCommand\n(extends BaseRenderCommand)"]
    end

    subgraph Parsing["Parsing Layer"]
        Parser["Parser\n(ExchangeParser / BpmnXmlToRdf / PlantUmlParser)"]
        TypeMap["TypeMapping\n(loads YAML config)"]
    end

    subgraph Emission["Emission Layer"]
        Emitter["LinkedArchiEmitter\n(extends BaseLinkedArchiEmitter)"]
        Vocab["LinkedArchiVocab\n(pre-resolved IRIs)"]
        Minting["IriMinting\n(notation + modelId → stable IRIs)"]
        BaseEmitter["BaseLinkedArchiEmitter\n• emitStandardFolders()\n• emitFolderMember()\n• emitProvenance()"]
    end

    subgraph Output["Output Layer"]
        RdfIo["RdfIo\n(writer factory + serialization)"]
        Format["OutputFormat\n(TRIG / TURTLE / JSONLD / ...)"]
    end

    subgraph Verification["Verification Layer (tests)"]
        Verifier["ConversionVerifier\n• checkRelationshipsHaveEndpoints()\n• checkViewNodesHaveView()\n• checkNoGeneratedIris()\n• countEntities()"]
    end

    subgraph SVG["SVG Rendering"]
        SvgRend["SvgRenderer\n(BpmnSvgRenderer / PumlSvgRenderer)"]
    end

    ConvertCmd -->|"loads"| TypeMap
    ConvertCmd -->|"invokes"| Parser
    ConvertCmd -->|"passes model to"| Emitter
    ConvertCmd -->|"writes via"| RdfIo
    ValidateCmd -->|"loads shapes + data"| RdfIo
    RenderCmd -->|"delegates to"| SvgRend

    Parser -->|"produces"| Emitter
    Emitter -->|"inherits"| BaseEmitter
    Emitter -->|"uses"| Vocab
    Emitter -->|"uses"| Minting
    Emitter -->|"reads overrides from"| TypeMap
    BaseEmitter -->|"uses"| Vocab
    BaseEmitter -->|"uses"| Minting

    RdfIo -->|"resolves"| Format

    Verifier -.->|"validates output of"| Emitter
```

**How the components collaborate at runtime:**

1. **ConvertCommand** (CLI entry point) parses CLI args, loads `TypeMapping` from YAML, creates the notation-specific `Parser`
2. **Parser** reads the source file → produces an intermediate model (data classes)
3. **LinkedArchiEmitter** receives the model + options and:
   - Creates `IriMinting` (parameterized by notation slug + model ID)
   - Creates `LinkedArchiVocab` (resolves `arch:`, `archvis:`, `dct:`, `schema:` IRIs once)
   - Calls `BaseLinkedArchiEmitter.emitStandardFolders()` for the folder hierarchy
   - Emits elements/relationships using `TypeMapping` for type resolution and `IriMinting` for IRI construction
   - Calls `BaseLinkedArchiEmitter.emitFolderMember()` for ordered membership
   - Calls `BaseLinkedArchiEmitter.emitProvenance()` for the provenance graph
4. **RdfIo** takes the in-memory model + `OutputFormat` and serializes to file
5. **ConversionVerifier** (used in tests) validates the emitted model against the foundational ontology contract

### Output dataset structure

Every converter produces four named graphs per model:

| Graph | Content |
|-------|---------|
| `{base}{notation}/{modelId}/graph/semantic` | Facts lifted from an input: elements, relationships, and the `arch:View` resources themselves — typed with both notation-specific and `arch:` foundational types. Split one graph per input — `graph/semantic/{repo}/{path}` — where a model is built from several |
| `{base}{notation}/{modelId}/graph/model` | The curated model: the `arch:Model`, its metamodel conformance, its folders and their ordering. Its input is the diagram index |
| `{base}{notation}/{modelId}/graph/views` | Presentation only: `archvis:ArchNode`, `archvis:Link` with geometry for diagram rendering |
| `{base}{notation}/{modelId}/graph/provenance` | The conversion run, the image that performed it, each source at its commit, and each of the graphs above as a `prov:Bundle` |

The `semantic`/`views` boundary falls around **geometry**, not around diagrams: a view is a model
concept, so the view resource with its name and viewpoint lives in `semantic`, and only where its boxes
are drawn lives in `views`. Nothing is split across the two, which is what makes the views graph safe to
drop when you want the model without the pictures.

The `semantic`/`model` boundary falls around **where the content came from**, which is what lets
`semantic` be attributed to a source: curated content has no source to attribute it to. Every concept
carries `arch:inModel`, so the pieces reassemble from the triples alone — in Turtle as well as TriG.
Splitting `semantic` per input makes "everything this file produced" one `GRAPH` clause; only
`backstage2linkedarchi` does that today.

### Ontology alignment

Each converter maps source notation types to the corresponding published Linked.Archi ontology:

| Converter | Source notation | Target ontology | Namespace |
|-----------|----------------|-----------------|-----------|
| `converter-archimate` | ArchiMate Exchange `xsi:type` | [ArchiMate 3.2 Ontology](https://meta.linked.archi/archimate3/onto#) | `am:` |
| `converter-bpmn` | BPMN XML element names (CMOF) | [BPMN 2.0.2 Ontology](https://meta.linked.archi/bpmn/onto#) | `bpmn:` |
| `converter-plantuml` | PlantUML keywords/types | [UML 2.5.1 Ontology](https://meta.linked.archi/uml/onto#) | `uml:` |
| `converter-structurizr` | Structurizr workspace JSON | [C4 Model Ontology](https://meta.linked.archi/c4/onto#) | `c4:` |
| `converter-backstage` | Backstage catalog YAML | [Backstage Ontology](https://meta.linked.archi/backstage/onto#) | `bs:` |
| `converter-leanix` | LeanIX fact sheet export | [LeanIX Meta Model v4 Ontology](https://meta.linked.archi/leanix/onto#) | `lmm:` |

All converters additionally emit `arch:Element` / `arch:QualifiedRelationship` from the [Core Ontology](https://meta.linked.archi/core#) for notation-agnostic querying.

LeanIX is the one source whose metamodel is configured **per tenant** rather than fixed by a
specification: fact sheet types can be renamed or added, and a relation is a field whose name is derived
from the type pair. The converter keys on the names your workspace uses and never invents a class for one
the published ontology does not declare — such a fact sheet keeps `lmm:FactSheet`, and `--type-mapping`
gives it a real class. See [the LeanIX converter](docs/converters/leanix.md).

### Output serialization (`--format`)

All converters support the same `--format` flag:

| Value | Extension | Named graphs | Description |
|-------|-----------|-------------|-------------|
| `TRIG` | `.trig` | ✓ preserved | **Recommended.** W3C TriG — superset of Turtle that wraps triples in `<graphIRI> { ... }` blocks. Use for triplestores, SPARQL, and any tool-chain that loads named graphs. |
| `TURTLE` | `.ttl` | ✗ merged | W3C Turtle — all named graphs flattened into a single default graph. Use for human reading, simple tooling, and validators that don't support TriG. |
| `JSONLD` | `.jsonld` | ✓ preserved | JSON-LD — JSON-based RDF serialization. Named graphs expressed via `@graph`. |
| `RDFXML` | `.rdf` | ✗ merged | RDF/XML — legacy XML serialization. No named graph support. |
| `NTRIPLES` | `.nt` | ✗ merged | N-Triples — one triple per line, no prefixes. Good for streaming/line-processing. |
| `NQUADS` | `.nq` | ✓ preserved | N-Quads — N-Triples plus a graph term. One quad per line, no prefixes, named graphs intact. Use for streaming, `grep`/`awk` pipelines and bulk loading where TriG's nesting is inconvenient. |

**TriG is the default** because a conversion produces several named graphs. `NQUADS` and `JSONLD`
preserve them too; `TURTLE`, `RDFXML` and `NTRIPLES` flatten them:

```trig
# Semantic graph — facts lifted from the input
<https://example.org/la/bpmn/demo/graph/semantic> {
    <.../element/UserTask_1> a bpmn:UserTask, arch:Element, arch:ModelConcept ;
        arch:inModel <.../bpmn/demo/model> ;
        bpmn:name "Validate Order" .
    <.../relationship/Flow_1> a bpmn:SequenceFlow, arch:QualifiedRelationship, arch:ModelConcept ;
        arch:inModel <.../bpmn/demo/model> ;
        arch:source <.../element/Start_1> ;
        arch:target <.../element/UserTask_1> .

    # The diagram is a model concept, so it lives here — not with its geometry
    <.../view/Diagram_1> a arch:View, arch:Diagram, arch:ModelConcept ;
        arch:inModel <.../bpmn/demo/model> ;
        skos:prefLabel "Order Fulfillment"@en ;
        arch:viewConformsToViewpoint bpmnvp:ProcessFlow .
}

# Model graph — the curated model, which no input carries
<https://example.org/la/bpmn/demo/graph/model> {
    <.../bpmn/demo/model> a arch:Model ;
        arch:modelConformsToMetamodel <https://meta.linked.archi/bpmn/metamodel#BPMN2> .
    <.../view/Diagram_1> dct:isPartOf <.../bpmn/demo/folder/Views> .
}

# Views graph — where the boxes are drawn, and nothing else
<https://example.org/la/bpmn/demo/graph/views> {
    <.../view/...#node-Shape_1> a archvis:ArchNode ;
        archvis:view <.../view/Diagram_1> ;
        archvis:archElement <.../element/UserTask_1> ;
        archvis:bounds-x "270"^^xsd:double .
}

# Provenance graph — the run, and each graph it wrote
<https://example.org/la/bpmn/demo/graph/provenance> {
    <.../bpmn/demo/model>
        dct:source "process.bpmn" ;
        prov:wasGeneratedBy <https://example.org/la/provenance/run/8d5a6e38> ;
        prov:wasDerivedFrom <https://example.org/la/provenance/source/group-models/8c44d1a4e9f0/models-bpmn-process-bpmn> .

    <.../bpmn/demo/graph/semantic> a prov:Bundle ;
        prov:wasGeneratedBy <https://example.org/la/provenance/run/8d5a6e38> ;
        prov:wasDerivedFrom <https://example.org/la/provenance/source/group-models/8c44d1a4e9f0/models-bpmn-process-bpmn> .
}
```

With **Turtle**, the same triples exist but without graph boundaries — you cannot distinguish semantic
triples from provenance triples after the fact, nor tell which input asserted a given fact.
`arch:inModel` and the provenance statements survive, so the model is still reassemblable and the
run is still identifiable.

Usage:

```bash
# Explicit format (recommended — no ambiguity)
java -jar bpmn2linkedarchi.jar convert process.bpmn \
  --format TRIG --base-iri https://example.org/la/ -o out.trig

# Format is also inferred from extension if --format is omitted (fallback)
java -jar bpmn2linkedarchi.jar convert process.bpmn \
  --base-iri https://example.org/la/ -o out.ttl   # infers TURTLE
```

---

## Modules

| Module | Purpose | Output JAR | Source files |
|--------|---------|------------|-------------|
| `core` | Shared library: IRI minting, type mapping, RDF I/O, vocab, base emitter, CLI, verifier | (library JAR) | 12 |
| `svg-core` | SVG rendering interface and base render CLI | (library JAR) | 2 |
| `converter-archimate` | ArchiMate Exchange XML → RDF | `archimate2linkedarchi-all.jar` | 8 |
| `converter-bpmn` | BPMN 2.0 XML → RDF (CMOF-driven) | `bpmn2linkedarchi.jar` | 18 |
| `converter-plantuml` | PlantUML diagrams → RDF | `plantuml2linkedarchi.jar` | 9 |
| `converter-structurizr` | Structurizr workspace JSON → RDF | `structurizr2linkedarchi.jar` | 6 |
| `converter-backstage` | Backstage catalog YAML → RDF | `backstage2linkedarchi.jar` | 6 |
| `converter-leanix` | LeanIX fact sheet and diagram exports → RDF, plus `mapping-report` for coverage against the published vocabulary | `leanix2linkedarchi.jar` | 10 |
| `leanix-pull` | LeanIX workspace → fact sheet export over GraphQL, and diagram export over REST. **Not a converter** — it produces no RDF, and is separate so that fetching and converting fail, and are scheduled, independently | `leanix-pull.jar` | 12 |

---

## Core Components

### `archi.linked.converter.core`

| Component | Role |
|-----------|------|
| `UriUtil` | IRI normalization (`ensureTrailingSlash`) and path joining |
| `IriMinting` | Mints stable IRIs following `{base}{notation}/{modelId}/{segment}/{id}` pattern |
| `TypeMapping` | Loads YAML type-mapping files; unified superset of all sections (`elements`, `relationships`, `predicates`, `qualifiedPredicates`, `views`, `namespaces`, `vocab`, `metadata-predicates`) |
| `OutputFormat` | Enum of supported RDF serialization formats with file-extension inference |
| `RdfIo` | Writes RDF models to files/streams with explicit writer factory registration (works around shadow JAR ServiceLoader issues) |
| `LinkedArchiVocab` | Pre-resolved IRI constants for `arch:`, `archvis:`, `dct:`, `schema:` predicates |
| `BaseLinkedArchiEmitter` | Abstract base providing folder structure emission, ordered membership, provenance graph, namespace registration |
| `ConversionVerifier` | Validation checks for converter output (no missing endpoints, no `_gen_` IRIs, all diagrams have nodes) |
| `DiagramsIndex` | Parses `diagram-index.yaml` for batch conversion with stable model IDs |
| `ConversionOptions` | Base class for converter options (base IRI, model ID, namespaces, type mapping) |
| `BaseConvertCommand` | Picocli mixin with shared CLI flags (`--base-iri`, `--model-id`, `--format`, `--type-mapping`, etc.) |
| `BaseValidateCommand` | Picocli mixin for SHACL validation commands |

### `archi.linked.converter.svg`

| Component | Role |
|-----------|------|
| `BaseRenderCommand` | The whole `render` command bar the drawing: shared CLI flags, diagram-index selection, model/view identity, output paths (including superseded names), logging and exit codes. A converter supplies the `notation` slug and a `renderOne(input, output, elementBaseIri, metadata)` implementation |

---

## Converter Details

### ArchiMate (`converter-archimate`)

Converts **ArchiMate Model Exchange XML** (Open Group standard) to RDF.

- **Parser**: `ExchangeParser` — StAX-based two-pass reader (property definitions resolved on second pass)
- **Model**: `ExchangeModel` — elements, relationships, views, folder tree with ordered membership
- **Emitter**: `LinkedArchiEmitter` — direct streaming emitter producing TriG/Turtle via RDF4J Rio
- **Type mapping**: Uses core `TypeMapping` (shared YAML loader and field structure)
- **CLI**: `convert`, `validate` (SHACL against published shapes on meta.linked.archi)

```bash
java -jar archimate2linkedarchi-all.jar convert \
  --input model.xml --output model.trig \
  --base https://example.org/la/ --model-id demo
```

### BPMN (`converter-bpmn`)

Converts **BPMN 2.0 XML** to RDF using the OMG CMOF metamodel for type resolution.

- **Parser**: `BpmnXmlToRdfConverter` — CMOF-driven StAX parser producing a raw RDF model
- **Metamodel**: `MetaModel` + `CmofParser` — loads OMG CMOF spec files at runtime for complete type resolution
- **Emitter**: `LinkedArchiEmitter` — two-stage: IRI remapping from fragment IRIs to model-scoped path IRIs, then named-graph emission with `arch:`/`archvis:` dual-typing
- **Ontology**: Types align to the published [BPMN 2.0.2 ontology](https://meta.linked.archi/bpmn/onto#) — all 144 CMOF classes emitted in `bpmn:` namespace
- **BPMN Lite**: Pass `--type-mapping config/type-mapping-bpmn-lite.yml` to emit the simplified [BPMN Lite ontology](https://meta.linked.archi/bpmn-lite/onto#) (~28 EA-level classes) instead
- **SVG**: `BpmnSvgRenderer` + `ShapeRendererRegistry` — renders BPMN diagrams using Camunda BPMN model library for geometry extraction
- **CLI**: `convert`, `validate`, `render`, `ontology`

```bash
# Full BPMN 2.0.2 output (default — all 144 CMOF classes)
java -jar bpmn2linkedarchi.jar convert \
  process.bpmn --base-iri https://example.org/la/ \
  --model-id demo --include-di -o demo.trig

# BPMN Lite output (simplified — ~28 EA-level classes)
java -jar bpmn2linkedarchi.jar convert \
  process.bpmn --base-iri https://example.org/la/ \
  --model-id demo --include-di \
  --type-mapping config/type-mapping-bpmn-lite.yml -o demo-lite.trig
```

BPMN ontology package namespaces (all published on meta.linked.archi):

| Package | Namespace | Prefix |
|---------|-----------|--------|
| BPMN core semantics | `https://meta.linked.archi/bpmn/onto#` | `bpmn:` |
| BPMN Diagram Interchange | `https://meta.linked.archi/bpmn/di#` | `bpmndi:` |
| DI core (abstract) | `https://meta.linked.archi/bpmn/di-core#` | `di:` |
| DC (Bounds, Point, Font) | `https://meta.linked.archi/bpmn/dc#` | `dc:` |
| Infrastructure (Definitions) | `https://meta.linked.archi/bpmn/infra#` | `infra:` |
| BPMN Lite (EA subset) | `https://meta.linked.archi/bpmn-lite/onto#` | `bpmnl:` |

### PlantUML (`converter-plantuml`)

Converts **PlantUML diagrams** (class, component, sequence, use case) to RDF.

- **Parser**: `PlantUmlParser` — uses the PlantUML MIT library's internal AST for element/relationship extraction
- **Model**: `PumlModel` — elements with their PlantUML keyword, relationships with types, views
- **Emitter**: `LinkedArchiEmitter` — extends `BaseLinkedArchiEmitter`; cleanest reference implementation of the shared pattern
- **Ontology**: Types align to the published [UML 2.5.1 ontology](https://meta.linked.archi/uml/onto#) (`uml:Class`, `uml:Interface`, `uml:Component`, etc.)
- **SVG**: `PumlSvgRenderer` — delegates to PlantUML's built-in layout engine
- **CLI**: `convert`, `render`

Default type mapping (PlantUML keyword → UML ontology class). In a **sequence** diagram every
participant is `uml:Lifeline` whichever keyword asked for it — see
[ADR 0007](docs/architecture/decisions/0007-notation-keywords-and-element-typing.md):

| PlantUML keyword | UML ontology type |
|-------|------|
| `class` | `uml:Class` |
| `interface` | `uml:Interface` |
| `enum` | `uml:Enumeration` |
| `abstract` | `uml:Class` + `uml:isAbstract true` |
| `component` | `uml:Component` |
| `package` | `uml:Package` |
| `actor` | `uml:Actor` |
| `usecase` | `uml:UseCase` |
| `node` / `device` / `artifact` | `uml:Node` / `uml:Device` / `uml:Artifact` |
| `database` | `uml:Node` |
| `state` | `uml:State` |

Relationship type mapping:

| PlantUML type | UML ontology type |
|-------|------|
| Association (`-->`) | `uml:Association` |
| Composition (`*--`) | `uml:Composition` |
| Aggregation (`o--`) | `uml:Aggregation` |
| Generalization (`--|>`) | `uml:Generalization` |
| Realization (`..|>`) | `uml:Realization` |
| Dependency (`..>`) | `uml:Dependency` |
| Include (`<<include>>`) | `uml:Include` |
| Extend (`<<extend>>`) | `uml:Extend` |
| Sequence messages | `uml:Message` |
| Uses | `uml:Usage` |

Override any mapping with `--type-mapping`:

```yaml
elements:
  class: https://vocab.example.org/ont#DomainClass
  component: https://vocab.example.org/ont#Microservice
relationships:
  Association: https://vocab.example.org/ont#References
```

```bash
java -jar plantuml2linkedarchi.jar convert \
  diagram.puml --base-iri https://example.org/la/ \
  --model-id demo -o demo.ttl
```

---

## Foundational Ontology Contract

Every converter emits these types and predicates (the interface between converters and consumers):

```turtle
# Element
<element/{id}> a arch:Element, <domain-type> ;
    dct:identifier "{id}" ;
    skos:prefLabel "{name}"@en ;
    dct:isPartOf <folder/{category}> .

# Relationship — the identifier its source gives it, or, where the source gives none,
# the name composed for it
<relationship/{id}> a arch:QualifiedRelationship, <domain-type> ;
    arch:source <element/{src}> ;
    arch:target <element/{tgt}> ;
    dct:identifier "{id}" .          # or: skos:notation "{composed name}"

# View / Diagram
<view/{id}> a arch:Diagram ;
    dct:identifier "{id}" ;
    skos:prefLabel "{name}"@en .

# View node, named in its view
<view/{v}#node-{n}> a archvis:ArchNode ;
    archvis:view <view/{v}> ;
    archvis:archElement <element/{e}> .

# View link
<view/{v}#link-{l}> a archvis:Link ;
    archvis:view <view/{v}> ;
    archvis:source <view/{v}#node-{src}> ;
    archvis:target <view/{v}#node-{tgt}> .

# Folder — its entries named after the member they list; no converter writes a blank node
<folder/{path}> a arch:Folder ;
    schema:name "{display}" ;
    schema:itemListElement <folder/{path}/item/{digest}> .
<folder/{path}/item/{digest}> a schema:ListItem ; schema:position N ; schema:item <member> .
```

The identifier a source gives a thing is its `dct:identifier` (`dcterms:identifier`), said once. A
`skos:notation` is a name a converter composes for a thing its source does not identify: a PlantUML or a
Backstage relationship. Releases up to 1.3.0 wrote both as `skos:notation "{id}"`; a reader of graphs converted
before and after reads the identifier first, and the notation where there is none
([ADR 0012](docs/architecture/decisions/0012-source-identifiers.md), which lists each converter's).

---

## Type-Mapping YAML

All converters support a `--type-mapping` YAML file to override how source types map to your domain ontology:

```yaml
namespaces:
  ont: https://custom.linked.archi/ont#

elements:
  BusinessActor: https://custom.linked.archi/ont#BusinessActor
  process:       https://custom.linked.archi/ont#BusinessProcess

relationships:
  Serving:       https://custom.linked.archi/ont#Serving

predicates:
  Serving:       https://custom.linked.archi/ont#serves

qualifiedPredicates:
  Serving:       https://custom.linked.archi/ont#qualifiedServing

vocab:
  arch:Element:  https://custom.linked.archi/ont#Element
```

---

## Build

Requires **JDK 25+** (RDF4J 6.x is compiled for Java 25).

The build requests a Java 25 toolchain and resolves it from the JDKs installed on your
machine. It deliberately does **not** download one, so a missing prerequisite fails fast
rather than being papered over:

```
Cannot find a Java installation on your machine matching: {languageVersion=25, ...}.
Toolchain auto-provisioning is not enabled.
```

If you have JDK 25 installed but Gradle reports this anyway, it is installed somewhere
Gradle does not scan (Homebrew, for example). Point Gradle at it in your **user**
`~/.gradle/gradle.properties`, keeping the machine-specific path out of the repository:

```properties
org.gradle.java.installations.paths=/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home
```

Alternatively, let Gradle provision the JDK itself by applying the
[foojay resolver](https://github.com/gradle/foojay-toolchains) in `settings.gradle.kts`:

```kotlin
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
```

and setting `org.gradle.java.installations.auto-download=true` in `gradle.properties`. That
trades an explicit prerequisite for a JDK download during the build.

```bash
# Build everything (compile + test + shadow JARs)
./gradlew build

# Individual converter JARs
./gradlew :converter-archimate:shadowJar
./gradlew :converter-bpmn:shadowJar
./gradlew :converter-plantuml:shadowJar

# Run tests only
./gradlew test
```

### Distribution Package

The project produces a standalone distribution archive (tar/zip) containing all
converter JARs, wrapper scripts, example config files, and user documentation.
This is the recommended way to deploy the converters outside Docker.

#### Building the distribution

```bash
# Build the distribution tarball
./gradlew distTar

# Or zip
./gradlew distZip
```

Output: `build/distributions/linked-archi-converters-<version>.tar` (or `.zip`)

#### What's inside

```
linked-archi-converters-<version>/
├── bin/                              Shell wrapper scripts (call java -jar)
│   ├── archimate2linkedarchi
│   ├── bpmn2linkedarchi
│   ├── plantuml2linkedarchi
│   ├── structurizr2linkedarchi
│   └── backstage2linkedarchi
├── lib/                              Self-contained fat JARs (no external deps)
│   ├── archimate2linkedarchi.jar
│   ├── bpmn2linkedarchi.jar
│   ├── plantuml2linkedarchi.jar
│   ├── structurizr2linkedarchi.jar
│   └── backstage2linkedarchi.jar
├── config/                           Example type-mapping YAML files
│   ├── type-mapping-archimate.yml
│   ├── type-mapping-bpmn-full.yml
│   ├── type-mapping-bpmn-lite.yml
│   ├── type-mapping-plantuml.yml
│   ├── type-mapping-plantuml-custom.yml
│   ├── type-mapping-backstage.yml
│   └── type-mapping-c4.yml
└── docs/                             User documentation (CLI, config, CI)
    ├── archimate.md
    ├── bpmn.md
    ├── plantuml.md
    ├── structurizr.md
    ├── backstage.md
    ├── type-mapping.md
    ├── ontology-alignment.md
    └── ci-usage.md
```

#### Installing from the distribution

```bash
# Extract
tar -xf linked-archi-converters-1.4.0.tar

# Add to PATH
export PATH="$PWD/linked-archi-converters-1.4.0/bin:$PATH"

# Verify (prints the version the JARs were built from)
bpmn2linkedarchi --version
bpmn2linkedarchi --help
plantuml2linkedarchi --help
```

#### Requirements on the target machine

- **JRE 25+** (e.g. Eclipse Temurin, Amazon Corretto, or any OpenJDK 25 distribution)
- No other dependencies — all libraries are bundled in the fat JARs

#### Using the example configs

The `config/` directory contains ready-to-use type-mapping files. Copy and
customize for your domain ontology:

```bash
# Use BPMN Lite mapping (28 EA-level types instead of 144 full CMOF types)
bpmn2linkedarchi convert process.bpmn \
  --type-mapping config/type-mapping-bpmn-lite.yml \
  --base-iri https://example.org/la/ --format TRIG -o out.trig

# Use custom PlantUML mapping aligned to your domain
plantuml2linkedarchi convert diagram.puml \
  --type-mapping config/type-mapping-plantuml-custom.yml \
  --base-iri https://example.org/la/ --format TRIG -o out.trig
```

See `docs/type-mapping.md` in the distribution for the full YAML schema.

#### Published artifacts (GitHub Actions)

[GitHub Releases](https://github.com/linked-archi/converters/releases) provide
versioned TAR and ZIP bundles, all eight executable JARs, checksums and source
metadata. The public container image is `ghcr.io/linked-archi/converters`.

```bash
VERSION=1.4.0
assets="https://github.com/linked-archi/converters/releases/download/v$VERSION"
curl -fLO "$assets/linked-archi-converters-$VERSION.tar"
tar -xf "linked-archi-converters-$VERSION.tar"
export PATH="$PWD/linked-archi-converters-$VERSION/bin:$PATH"
bpmn2linkedarchi --version
```

[GitHub Pages downloads](https://linked-archi.github.io/converters/downloads/)
carry the latest `main` build. Use a tagged release or a container digest when
you need a fixed version. See [Downloads](docs/downloads.md) for all eight tools,
checksum verification and the `SOURCE_REVISION`, `SOURCE_URL` and `IMAGE_REF`
metadata files.

#### Versioning and cutting a release

The version lives in one place: `converterVersion` in `gradle.properties`. It
drives the distribution tarball name, `Implementation-Version` in every JAR
manifest, and therefore what each CLI prints for `--version` (read at runtime by
`core/.../cli/ManifestVersionProvider.kt` — no hardcoded version strings).

On a tagged build, CI passes `-PconverterVersion=<tag without leading v>`, so the
git tag is authoritative for the artifacts even if `gradle.properties` has
drifted. A tag `v1.4.0` produces:

| Artifact | Value |
|----------|-------|
| Tarball | `linked-archi-converters-1.4.0.tar` |
| JAR manifest / `--version` | `1.4.0` |
| GitHub Release | `v1.4.0` |
| Container image | `:1.4.0` and `:v1.4.0`; main builds use `:latest` and `:<short-sha>` |

To cut a release, prepare the CHANGELOG heading and the `docs/downloads.md`
current-release block, then run:

```bash
scripts/release.sh 1.4.0            # prepare locally, print the push commands
scripts/release.sh 1.4.0 --push     # ... and push the branch and the tag
scripts/release.sh 1.4.0 --dry-run  # show what would happen, change nothing
scripts/release.sh 1.4.0 --manual   # print the equivalent commands to run by hand
```

The script verifies the release is ready (clean tree, correct branch, unused tag
locally *and* on `origin`, changelog and downloads page updated), asserts the
build really produces that version, commits and tags it, then bumps
`converterVersion` to the next `-SNAPSHOT`. That last step keeps default-branch
builds clearly identified as development snapshots. Nothing is pushed
without `--push`, and no command rewrites history — `scripts/release.sh --help`
lists the options.

Full process, including the manual equivalent and what each CI job does on a tag:
[Releasing](docs/development/releasing.md).

For custom GitLab instances, see `.gitlab-ci.custom-registry.yml` for a
minimal pipeline that builds both the distribution and Docker image.

### Docker

All eight tools ship in `ghcr.io/linked-archi/converters`, with a Java 25 runtime.
The GitHub workflow publishes version tags for releases and `:latest` for `main`.

| Tag | Content |
|-----|---------|
| `:1.4.0` / `:v1.4.0` | The 1.4.0 release |
| `:latest` | Most recent default-branch build |
| `:<commit-sha>` | A main build identified by its eight-character SHA |

#### Pulling the published image

The release's `IMAGE_REF` file identifies the exact published image by digest:

```bash
assets=https://github.com/linked-archi/converters/releases/download/v1.4.0
IMAGE_REF="$(curl -fsSL "$assets/IMAGE_REF")"
docker pull "$IMAGE_REF"
docker run --rm -v "$PWD:/work" -w /work "$IMAGE_REF" \
  bpmn2linkedarchi convert process.bpmn --base-iri https://example.org/la/ -o out.trig
```

#### Building the image locally

```bash
# Fine for development. An image built without build args cannot name itself in the provenance
# of the graphs it converts — see docs/ci-usage.md, "Recording provenance", to build one that can.
docker build -t linkedarchi-converters .
docker run --rm -v "$PWD:/work" -w /work linkedarchi-converters \
  bpmn2linkedarchi convert process.bpmn --base-iri https://example.org/la/ -o out.trig
```

The Dockerfile uses the same shadow JARs as the distribution — it's effectively
the distribution pre-installed in an Alpine JRE container.

---

## Testing

The project uses **JUnit 5** with the shared `ConversionVerifier` from core:

```kotlin
val result = ConversionVerifier.verify(rdfModel)
assertTrue(result.passed, "Issues: ${result.issues}")

val counts = ConversionVerifier.countEntities(rdfModel, nsCore, nsCoreVis)
assertEquals(expectedElements, counts.elements)
```

Available verification checks:
- `checkRelationshipsHaveEndpoints` — no relationships missing `arch:source`/`arch:target`
- `checkViewNodesHaveView` — all `archvis:ArchNode` instances point to a diagram
- `checkViewLinksHaveSourceTarget` — all `archvis:Link` instances have source + target
- `checkNoGeneratedIris` — no `_gen_` UUID fallback IRIs in output
- `checkAllDiagramsHaveNodes` — every `arch:Diagram` has at least one view node

---

## Adding a New Converter

To add support for a new notation (e.g. ServiceNow CMDB, ADOIT, a home-grown inventory):

1. Create `converter-{notation}/` module with `build.gradle.kts`
2. Add the module to `settings.gradle.kts`
3. Implement a **Parser** that reads the source format into Kotlin data classes
4. Implement a **LinkedArchiEmitter** extending `BaseLinkedArchiEmitter`:
   - Call `emitStandardFolders()` for the folder hierarchy
   - Call `emitFolderMember()` for ordered membership
   - Call `emitProvenance()` for the provenance graph
   - Use `LinkedArchiVocab` for pre-resolved IRIs
5. Create a `ConvertCommand` (optionally extending `BaseConvertCommand`)
6. Add test(s) using `ConversionVerifier`
7. Follow the [converter development guide](../_general-docs/converter-development-guide.md)

---

## Dependency Versions

Centralized in `gradle.properties`:

| Dependency | Version |
|-----------|---------|
| Kotlin | 2.3.0 |
| RDF4J | 6.0.0 |
| Picocli | 4.7.7 |
| SnakeYAML | 2.5 |
| SLF4J | 2.0.16 |
| Logback | 1.5.16 |
| JUnit 5 | 5.11.4 |
| Jackson 3 (brought in by RDF4J) | 3.3.1 |
| Jackson 2 (brought in by RDF4J) | 2.23.1 |
| Apache HttpClient (brought in by RDF4J) | 5.6.4 |
| Guava (brought in by RDF4J) | 33.8.0-jre |
| zstd-jni (brought in by RDF4J) | 1.6.0-3 |
| brotli4j (brought in by RDF4J) | 1.24.0 |
| PlantUML MIT | 1.2026.0 |
| Camunda BPMN Model | 7.22.0 |

---

## Project Structure

```
linked-archi-converters/
├── build.gradle.kts              Root build (plugins, allprojects, distribution)
├── settings.gradle.kts           Module includes
├── gradle.properties             Centralized dependency versions
├── gradlew                       Gradle wrapper
│
├── dist/                         Distribution packaging
│   └── bin/                      Shell wrapper scripts (included in tarball)
│
├── core/                         Shared library
│   └── src/main/kotlin/archi/linked/converter/core/
│       ├── UriUtil.kt
│       ├── IriMinting.kt
│       ├── TypeMapping.kt
│       ├── OutputFormat.kt
│       ├── RdfIo.kt
│       ├── LinkedArchiVocab.kt
│       ├── BaseLinkedArchiEmitter.kt
│       ├── ConversionVerifier.kt
│       ├── ConversionOptions.kt
│       ├── DiagramsIndex.kt      Index parsing, validation and file selection
│       ├── DeclaredIdentity.kt   Model/view id resolution and validation
│       ├── IdentityAgreement.kt  Reconciles in-file, index and CLI declarations
│       ├── IdentityLock.kt       Detects a silent change of a published identity
│       ├── IdentityAliases.kt    Keeps a superseded id resolving
│       ├── ConceptCollisions.kt
│       ├── ModelIdOption.kt
│       └── cli/
│           ├── BaseConvertCommand.kt
│           ├── BaseValidateCommand.kt
│           ├── CliRunner.kt              User error vs defect, for the exit code
│           └── ManifestVersionProvider.kt  --version, read from the JAR manifest
│
├── svg-core/                     Shared `render` command (1 source file)
│   └── src/main/kotlin/archi/linked/converter/svg/
│       └── BaseRenderCommand.kt
│
├── converter-archimate/          ArchiMate converter (10 source files)
│   └── src/main/kotlin/archi/linked/converter/archimate/
│       ├── Main.kt, ConvertCommand.kt, ValidateCommand.kt
│       ├── exchange/   ExchangeParser.kt, ExchangeModel.kt
│       └── rdf/        LinkedArchiEmitter.kt, ConverterConfig.kt, ConversionStats.kt
│
├── converter-bpmn/               BPMN converter (18 source files)
│   ├── src/main/kotlin/archi/linked/converter/bpmn/
│   │   ├── Main.kt, ConvertCommand.kt, ValidateCommand.kt
│   │   ├── RenderCommand.kt, OntologyCommand.kt
│   │   ├── BpmnXmlToRdfConverter.kt, MetaModel.kt
│   │   ├── LinkedArchiEmitter.kt, FolderStructure.kt
│   │   ├── ConversionOptions.kt, ConversionStats.kt, StatsCollector.kt
│   │   └── svg/  BpmnSvgRenderer.kt, ShapeRenderer.kt, ShapeRendererRegistry.kt,
│   │             DefaultShapeRenderers.kt, ShapeConfigLoader.kt, BpmnMetadataReader.kt
│   └── src/main/resources/
│       ├── specs/omg/            CMOF metamodel files (BPMN20, DI, DC, BPMNDI, Infrastructure)
│       └── ontologies/           OWL + SHACL TTL files for BPMN suite
│
├── converter-plantuml/           PlantUML converter (8 source files)
│   ├── src/main/kotlin/archi/linked/converter/plantuml/
│   │   ├── Main.kt, ConvertCommand.kt, RenderCommand.kt
│   │   ├── PlantUmlParser.kt, PumlModel.kt
│   │   ├── LinkedArchiEmitter.kt, ConversionOptions.kt
│   │   └── svg/  PumlSvgRenderer.kt
│   └── src/test/
│       ├── kotlin/  PlantUmlConverterTest.kt (5 tests)
│       └── resources/  sample-component.puml
│
├── spec/                         Executable specifications (no production code)
│   └── src/test/
│       ├── kotlin/    RunCucumberTest.kt, steps/  (drives the built fat JARs)
│       └── resources/features/  Gherkin describing the CLI contract:
│                                declared-identity, index-validation,
│                                models-hold-views, cli-flags
│
├── playground/                   Local development examples
│   ├── config/                   Example type-mapping + shape-config YAMLs (copied into distribution)
│   └── run-*.sh                  Quick-run scripts per converter
│
├── docs/                         Full documentation (MkDocs source)
│   ├── converters/               Per-converter usage docs (copied into distribution)
│   ├── config/                   Configuration docs (copied into distribution)
│   └── ci-usage.md              Docker & CI usage (copied into distribution)
│
└── README.md                     This file
```

---

## License

Linked.Archi Converters is licensed under [Apache-2.0](LICENSE).
See [NOTICE](NOTICE) and [third-party notices](third-party/README.md) for bundled
dependencies.
