# converter-plantuml

Converts **PlantUML diagrams** (class, component, sequence, use case) to RDF
datasets aligned to the Linked.Archi foundational ontology.

---

## Subcommands

The CLI (`plantuml2linkedarchi`) exposes two independent subcommands:

| Subcommand | Purpose | Pipeline |
|------------|---------|----------|
| `convert` | Parse `.puml` files → emit RDF (TriG/Turtle/JSON-LD) | `PlantUmlParser` → `PumlModel` → `LinkedArchiEmitter` → `RdfIo` |
| `render` | Render `.puml` files → produce SVG diagrams | `PumlSvgRenderer` (delegates to PlantUML layout engine) |

The two pipelines share **core utilities** (diagrams-index filtering, IRI
normalization, CLI conventions) but are otherwise independent — `render` never
touches the parser or RDF emitter.

---

## Why `render` lives here

The `render` subcommand is a thin wrapper (~100 lines) around PlantUML's
built-in SVG generation. It exists in this codebase rather than as a standalone
`plantuml -tsvg` call for the following reasons:

1. **Unified CLI surface** — users get `convert` and `render` in a single tool.
   No need to install PlantUML separately or maintain shell scripts.

2. **Diagrams-index integration** — the render command respects the same
   `--diagrams-index` / `--diagrams-root` / `--include-drafts` flags as
   `convert`, so CI pipelines process the exact same set of files with
   consistent model IDs and output paths.

3. **IRI-linked SVGs** — passing `--base-iri` embeds clickable `<a href>`
   hyperlinks in the generated SVG that point to knowledge-graph IRIs. This
   bridges the visual diagram and the semantic layer — something vanilla
   PlantUML cannot provide.

4. **Single Docker image** — one container ships both conversion and rendering,
   simplifying CI/CD pipelines and reducing image sprawl.

---

## Usage

### Convert (PlantUML → RDF)

```bash
java -jar plantuml2linkedarchi.jar convert \
  diagram.puml \
  --base-iri https://example.org/la/ \
  --model-id demo \
  -o demo.trig
```

### Render (PlantUML → SVG)

```bash
java -jar plantuml2linkedarchi.jar render \
  diagram.puml \
  --output-dir out/ \
  --base-iri https://example.org/la/
```

### Batch mode (with diagrams-index)

```bash
java -jar plantuml2linkedarchi.jar convert \
  src/diagrams/*.puml \
  --diagrams-index src/diagrams/diagram-index.yaml \
  --diagrams-root src/diagrams \
  --base-iri https://example.org/la/ \
  -o out/plantuml.trig

java -jar plantuml2linkedarchi.jar render \
  src/diagrams/*.puml \
  --diagrams-index src/diagrams/diagram-index.yaml \
  --diagrams-root src/diagrams \
  --base-iri https://example.org/la/ \
  -o out/svg/
```

---

## Source files

```
converter-plantuml/src/main/kotlin/archi/linked/converter/plantuml/
├── Main.kt                 CLI root (picocli, registers subcommands)
├── ConvertCommand.kt       convert subcommand (puml → RDF)
├── RenderCommand.kt        render subcommand (puml → SVG)
├── PlantUmlParser.kt       Parses .puml into PumlModel via PlantUML AST
├── PumlModel.kt            Intermediate model (elements, relationships, views)
├── LinkedArchiEmitter.kt   Emits RDF from PumlModel (extends BaseLinkedArchiEmitter)
├── ConversionOptions.kt    Options data class for the emitter
├── UmlTypeDefaults.kt      Default stereotype → UML ontology mappings
└── svg/
    └── PumlSvgRenderer.kt  Delegates to PlantUML's SourceFileReader for SVG output
```

---

## Supported diagram types

- Class diagrams (classes, interfaces, enums, packages, relationships)
- Component diagrams (components, interfaces, dependencies)
- Sequence diagrams (participants, messages)
- Use case diagrams (actors, use cases, include/extend)

---

## Type mapping

See the root [README](../README.md#plantuml-converter-plantuml) for the full
stereotype-to-ontology mapping table and custom `--type-mapping` YAML examples.
