# ArchiMate Converter

Converts **ArchiMate Model Exchange XML** (Open Group standard) to RDF.

## Ontology

Types align to the published [ArchiMate 3.2 Ontology](https://meta.linked.archi/archimate3/onto#) (`am:` prefix).

Type derivation is automatic from `xsi:type` — no configuration needed:

- `xsi:type="BusinessActor"` → `am:BusinessActor`
- `xsi:type="ServingRelationship"` → `am:Serving` (suffix stripped)
- `xsi:type="Access"` → the kind its `accessType` states: `Read` → `am:ReadAccess`, `Write` (the format's default,
  when the attribute is absent) → `am:WriteAccess`, `ReadWrite` → `am:ReadWriteAccess`, `Access` → `am:Access`
  (no kind stated). The kinds are subclasses of `am:Access`; the deprecated `am:accessType` literal is not written.
  A `relationships:` entry for `Access` wins
- `xsi:type="AndJunction"` → `am:Junction_And`, `xsi:type="OrJunction"` → `am:Junction_Or`: the ontology's names
  for the two junctions

A 2.1 file (`archimate_v2p1.xsd`, as the Open Group's ArchiSurance and ArchiMetal case studies are written) names
the types ArchiMate 3 renamed by their old names; each reaches the class it became:

| 2.1 `xsi:type` | Class |
|---|---|
| `UsedByRelationship` | `am:Serving` |
| `RealisationRelationship` | `am:Realization` |
| `SpecialisationRelationship` | `am:Specialization` |
| `InfrastructureService`, `InfrastructureFunction`, `InfrastructureInterface` | `am:TechnologyService`, `am:TechnologyFunction`, `am:TechnologyInterface` |
| `Network` | `am:CommunicationNetwork` |
| `CommunicationPath` | `am:Path` |
| `Junction` | `am:Junction_And` |

A type mapping keyed by either name applies: the ontology's name (`Serving`) is looked up first, then the file's
(`UsedByRelationship`).

## Names and documentation

A `<name>` becomes a `skos:prefLabel` and a `<documentation>` a `skos:definition`, on the model, an element, a
relationship and a view alike, each in the language its `xml:lang` says:

- A file may give a name or a documentation once for each language. Each is written: the first in each
  language, in the file's order.
- A text with no `xml:lang` is in `--label-language` (`en` unless set). One after it that says that language
  outright is the second in it and is left out.
- A text that says nothing is none. `<name></name>`, as a file may write an element or a relationship that has
  no name, gives no `skos:prefLabel`.

For example, converted with `--base https://example.org/la/ --model-id texts`:

```xml
<element identifier="id-desk" xsi:type="BusinessActor">
  <name xml:lang="en">Front desk</name>
  <name xml:lang="nl">Balie</name>
  <documentation xml:lang="en">Hands out the bicycles.</documentation>
  <documentation xml:lang="nl">Geeft de fietsen uit.</documentation>
</element>
```

```turtle
<https://example.org/la/model/texts/element/id-desk>
    skos:prefLabel "Front desk"@en, "Balie"@nl ;
    skos:definition "Hands out the bicycles."@en, "Geeft de fietsen uit."@nl .
```

The model's own `<properties>` are written on the model resource by the routes a concept's take
([How each property key is emitted](#how-each-property-key-is-emitted)), in the model's graph, beside its names
and its documentation.

A folder — an `<item>` of `<organizations>` that names nothing — is named by its first `<label>` that says
something: its `schema:name`, in that label's language where the file says one, plain text where it says none.
Each other label is a `schema:name` of the folder too, in its language, the first in each language; the first
alone names the folder's IRI and its path.

A folder none of whose labels says anything — every label empty, as some tools write all their folders, or no
label at all — is a folder with no name: it holds what it holds, and has no `schema:name`. Its part of the path
is its place among the folders with no name beside it, `untitled`, then `untitled-2`, as la-gram's import names
it. Converted with `--base https://example.org/la/ --model-id rental`:

```xml
<organizations>
  <item>
    <label xml:lang="en"></label>
    <item identifierRef="e-desk"/>
  </item>
  <item>
    <label xml:lang="en">Business</label>
    <item>
      <item identifierRef="e-mechanic"/>
    </item>
  </item>
</organizations>
```

```turtle
<https://example.org/la/model/rental/folder/untitled>
    a arch:Folder ;
    skos:notation "untitled" ;
    dcterms:isPartOf <https://example.org/la/model/rental/model> .

<https://example.org/la/model/rental/folder/business--untitled>
    a arch:Folder ;
    skos:notation "business--untitled" ;
    dcterms:isPartOf <https://example.org/la/model/rental/folder/business> .
```

An item that names something (`identifierRef`) lists it in the folder that item is in, and holds nothing
itself. What a file lists inside one — some tools list an element's parts under it — is read as listed beside
it, to any depth: an item that names something is in the same folder, after it in the folder's list, and a
folder is a folder of that folder. At the top, where such an item is in no folder, what it lists is in none,
and a folder under it is a folder at the top. la-gram's import reads them alike.

```xml
<organizations>
  <item>
    <label xml:lang="en">Business</label>
    <item identifierRef="e-desk">
      <item identifierRef="e-helmet"/>
      <item>
        <label xml:lang="en">Spares</label>
        <item identifierRef="e-pump"/>
      </item>
    </item>
  </item>
</organizations>
```

```turtle
<https://example.org/la/model/rental/element/e-helmet>
    dcterms:isPartOf <https://example.org/la/model/rental/folder/business> .

<https://example.org/la/model/rental/folder/business--spares>
    a arch:Folder ;
    schema:name "Spares"@en ;
    skos:notation "business--spares" ;
    dcterms:isPartOf <https://example.org/la/model/rental/folder/business> .

<https://example.org/la/model/rental/element/e-pump>
    dcterms:isPartOf <https://example.org/la/model/rental/folder/business--spares> .
```

## Identifiers

What a file identifies a thing by is kept as the file gives it, as a `dcterms:identifier`, so that a file written
from the graph can identify it the same way without reading it out of an IRI:

| In the file | In the graph |
|---|---|
| `<model identifier>` | the model's `dcterms:identifier`, where the file gives one. `--model-id` names the model's IRI and is its `skos:notation` |
| `<element identifier>`, `<relationship identifier>`, `<view identifier>` | its `dcterms:identifier`, and the last part of its IRI |
| `<item identifier>` of a folder | the folder's `dcterms:identifier`, where the file gives one. A folder's `skos:notation` is its path (`business--people`), which names its IRI |
| `<node identifier>`, `<connection identifier>` | its `dcterms:identifier`, and the last part of its IRI after `node-` or `link-` |

An identifier of the file's is said once: none is a `skos:notation` as well. Releases up to 1.3.0 wrote an
element's, a relationship's, a view's, a node's and a connection's as its `skos:notation`.
[ADR 0012](../architecture/decisions/0012-source-identifiers.md) has the rule, and what each of the other
converters writes.

Folders of one name side by side are one folder, which keeps the first identifier given.

A folder's path has the names of the folders it is in, from the top, and its own, joined with `--`. Each name is in
lower case and keeps the letters and digits of every script, and each run of other characters becomes one hyphen. The
folder *Kunden & Märkte* in the folder *Geschäft* has the path `geschäft--kunden-märkte`. A folder with no name has
`untitled` in place of its name, the next one beside it `untitled-2`, and so on
([Names and documentation](#names-and-documentation)).

Releases up to 1.4.1 kept only the letters `a` to `z` and the digits `0` to `9`. The path of the same folder was
`gesch-ft--kunden-m-rkte`, and folders side by side with names in another script, such as Greek or Cyrillic, became
one folder. When you convert a file again, the IRIs of such folders change.

For example, converted with `--base https://example.org/la/ --model-id rental`:

```xml
<model xmlns="http://www.opengroup.org/xsd/archimate/3.0/" identifier="id-rental">
  …
  <organizations>
    <item identifier="f-business">
      <label xml:lang="en">Business</label>
      <item identifierRef="e-desk"/>
    </item>
  </organizations>
</model>
```

```turtle
<https://example.org/la/model/rental/model>
    skos:notation "rental" ;
    dcterms:identifier "id-rental" .

<https://example.org/la/model/rental/folder/business>
    schema:name "Business"@en ;
    skos:notation "business" ;
    dcterms:identifier "f-business" .

<https://example.org/la/model/rental/element/e-desk>
    dcterms:identifier "e-desk" .
```

## Usage

```bash
# TriG output (named graphs preserved)
java -jar archimate2linkedarchi-all.jar convert \
  --input model.xml \
  --output model.trig \
  --base https://example.org/la/ \
  --model-id demo \
  --format trig

# Turtle output (flat)
java -jar archimate2linkedarchi-all.jar convert \
  --input model.xml \
  --output model.ttl \
  --base https://example.org/la/ \
  --model-id demo \
  --format ttl

# With direct relationship triples and a type mapping. Views are emitted by default.
java -jar archimate2linkedarchi-all.jar convert \
  --input model.xml \
  --output model.trig \
  --base https://example.org/la/ \
  --model-id demo \
  --format trig \
  --emit-direct-rel-triples \
  --type-mapping config/type-mapping-archimate.yml

# The model without its diagrams — elements, relationships, folders and provenance only
java -jar archimate2linkedarchi-all.jar convert \
  --input model.xml \
  --output model-only.ttl \
  --base https://example.org/la/ \
  --model-id demo \
  --format ttl \
  --no-include-views
```

## CLI options

| Option | Default | Description |
|--------|---------|-------------|
| `--input`, `-i` | required | ArchiMate Exchange XML file |
| `--output`, `-o` | required | Output artifact, `path[:FORMAT[:PROFILE]]`. **Repeatable** — several artifacts are written from one conversion, which is faster than re-running the converter and is what makes them share one `prov:generatedAtTime`. PROFILE is `full` (default), `no-geometry`, `no-views` or `no-diagrams`; see [output serialization](../architecture/serialization.md) |
| `--base` | required | Base IRI for minting resource IRIs |
| `--model-id` | filename | Model identifier in minted IRIs, and the model's `skos:notation`; the identifier its file gives it is its `dcterms:identifier` ([Identifiers](#identifiers)). There is no diagram index here — one file is one whole model — so this or the filename is the only source, and neither is validated. Pass a slug explicitly for anything published; see [where a model ID comes from](../architecture/diagram-index.md#where-a-model-id-comes-from) |
| `--format` | inferred | Default format for any `--output` that names none: `TRIG` / `TURTLE` / `JSONLD` / `RDFXML` / `NTRIPLES` / `NQUADS`. A file extension such as `ttl` is also understood |
| `--ns-core` | `https://meta.linked.archi/core#` | Core namespace |
| `--ns-archimate` | `https://meta.linked.archi/archimate3/onto#` | ArchiMate namespace |
| `--ns-core-vis` | `https://meta.linked.archi/core-vis#` | Core-vis namespace |
| `--type-mapping` | none | YAML type/predicate overrides |
| `--include-views` | `true` | Emit view/diagram content. `--no-include-views` drops the views **entirely** — no `arch:View`, not merely no geometry |
| `--skip-visual-triples` | `false` | Keep the views and their nodes but omit geometry (bounds, points) and styles. The narrower cut: use this when a consumer needs to know what is drawn on which diagram but not where |
| `--skip-no-element-ref` | `false` | With views enabled, skip view nodes that reference no element (groups, notes, references to other views); what was nested in one is nested in its own container |
| `--[no-]emit-direct-rel-triples` | `true` | Emit `{src} {pred} {tgt}` shortcuts, each bridged back to its relationship with `rdf:reifies`. `--no-emit-direct-rel-triples` leaves them out |
| `--emit-qualified-rel-triples` | — | **Deprecated and ignored.** `{src} {qualPred} {relNode}` is now always emitted, as it is by every other converter. Still accepted so existing command lines keep working |
| `--emit-core-triples` | `true` | Emit `arch:Element` / `arch:QualifiedRelationship` and `arch:source` / `arch:target`. Also gates the qualified predicate, whose fallback `arch:hasQualifiedRelationship` has domain `arch:ModelConcept` |
| `--[no-]emit-line-ends` | `true` | Write each connection's two ends as the first and last points of its route, placed where its neighbouring points put them (see [Diagram geometry](#diagram-geometry)). `--no-emit-line-ends` writes the bendpoints only, leaving each reader to place the ends |
| `--strict-type-mapping` | `false` | Fail on unmapped types |
| `--skip-unmapped` | `false` | Skip unmapped elements and relationships, including relationships that depend on skipped concepts |
| `--validate-refs` | `true` | Skip relationships with unresolved element or relationship endpoints, including relationships that depend on them |
| `--pretty-print` | `false` | Human-readable output |
| `--label-language` | `en` | BCP-47 tag applied to `skos:prefLabel` / `skos:definition` when the source `<name>`/`<documentation>` has no `xml:lang`. An explicit `xml:lang` in the Exchange XML always wins |

Relationship endpoints retain the identity of the referenced concept: an element uses its element IRI,
and a relationship uses its relationship IRI. Forward references and cycles are resolved independently
of XML order. This applies equally to `arch:source` / `arch:target`, direct triples, `rdf:reifies` and
qualified predicates. View identifiers are not accepted as relationship endpoints. Disabling reference
validation retains the legacy element-IRI fallback for genuinely missing identifiers; it does not
change the IRIs of references to existing relationships.

### IRI path segments

The minted IRIs follow `{base}{pathModel}/{modelId}/{pathX}/{id}`. Each segment is
configurable, and an empty string omits it.

| Option | Default | Segment for |
|--------|---------|-------------|
| `--path-model` | `model` | The model resource |
| `--path-element` | `element` | Element resources |
| `--path-relationship` | `relationship` | Relationship resources |
| `--path-view` | `view` | View resources |

### Property and cross-model namespaces

| Option | Default | Description |
|--------|---------|-------------|
| `--ns-vocab` | none | Base IRI for colon-prefixed property keys. With it set, a property named `:leanixUrl` becomes a direct `vocab:leanixUrl` predicate instead of a `schema:PropertyValue` pair. Also resolves a bare `@type` value |
| `--ns-global-id` | none | Base IRI of a cross-model graph. A property keyed `@id` is then emitted as `owl:sameAs <nsGlobalId><value>`, linking the element to its canonical IRI across notations |
| `--archi-base-url` | none | Base URL of a published Archi HTML report. Emits `vocab:archiUrl` linking each resource to its page: views to `{base}index.html?view={id}`, elements and relationships to `{base}{xmlModelId}/elements/{id}.html` |

#### How each property key is emitted

A property of the model, an element, a relationship or a view takes exactly one of these routes, decided by its key:

| Key | Emitted as | Object | Requires | When the requirement is absent |
|-----|-----------|--------|----------|--------------------------------|
| `@id` | `owl:sameAs <nsGlobalId + value>` | **IRI** | `--ns-global-id` | `schema:additionalProperty` pair |
| `@type` | an additional `rdf:type` | **IRI** | a resolvable value — see below | `schema:additionalProperty` pair |
| `prefix:local` | `<namespace(prefix)>local` | literal | `prefix` under `namespaces:` in `--type-mapping` | `schema:additionalProperty` pair |
| `:local` | `vocab:local` | literal | `--ns-vocab` | `schema:additionalProperty` pair |
| anything else | `schema:additionalProperty` pair | literal | — | — |

A value in the `schema:additionalProperty` form is a `schema:PropertyValue` carrying `schema:name` and
`schema:value`, so the key and value both survive but are not queryable as a predicate. **No property is
dropped**, whichever route it takes. The pair is named under what it describes and by what it says,
`{element}/property/{digest}`, so a re-conversion names it the same — see
[Parts of a resource](../architecture/iri-path-shape.md#parts-of-a-resource).

A pair says what its `<property>` says, each `<value>` of it:

- **Each value, once.** A property may give its value once for each language, or several values. The pair has
  a `schema:value` for each. A value said twice, the same text in the same language, is written once, and one
  with no text is none.
- **In its language.** `<value xml:lang="nl">` is `"…"@nl`. A value with no `xml:lang` is plain text:
  `--label-language` is for names and documentation, not for values.
- **An amount with its unit.** Where the property's definition is of type `currency`, a value written as a
  `unit` and a `value` field is the amount in that currency: a `schema:MonetaryAmount` under the pair,
  `{pair}/value/{digest}`, with the amount as its `schema:value` and the unit as its `schema:currency`. An
  amount has no language.
- **Other fields as one text.** Any other value written as `<field>`s is its fields' texts, joined with `, `.
- **Named by its last value.** The digest is of the property's last value that says something, with its
  language where it has one. A pair whose value has a language is therefore not named as the same text in no
  language is.

A property that takes another route — a promoted key, `@id`, `@type`, a link — gives that route its last value,
as plain text.

For example, converted with `--base https://example.org/la/ --model-id values`:

```xml
<element identifier="id-bike" xsi:type="Equipment">
  <name xml:lang="en">City bicycle</name>
  <properties>
    <property propertyDefinitionRef="pd-segment">
      <value xml:lang="en">Tourist</value>
      <value xml:lang="nl">Toerist</value>
    </property>
    <property propertyDefinitionRef="pd-price">
      <value>
        <field fieldRef="unit">EUR</field>
        <field fieldRef="value">450.50</field>
      </value>
    </property>
  </properties>
</element>
…
<propertyDefinition identifier="pd-segment" type="string"><name xml:lang="en">Segment</name></propertyDefinition>
<propertyDefinition identifier="pd-price" type="currency"><name xml:lang="en">Purchase price</name></propertyDefinition>
```

```turtle
<https://example.org/la/model/values/element/id-bike>
    schema:additionalProperty <https://example.org/la/model/values/element/id-bike/property/bf3d485f1316667b3770>,
        <https://example.org/la/model/values/element/id-bike/property/72148ad2a871f5e6672f> .

<https://example.org/la/model/values/element/id-bike/property/bf3d485f1316667b3770> a schema:PropertyValue ;
    schema:propertyID "pd-segment" ;
    schema:name "Segment" ;
    schema:value "Tourist"@en, "Toerist"@nl .

<https://example.org/la/model/values/element/id-bike/property/72148ad2a871f5e6672f> a schema:PropertyValue ;
    schema:propertyID "pd-price" ;
    schema:name "Purchase price" ;
    schema:value <https://example.org/la/model/values/element/id-bike/property/72148ad2a871f5e6672f/value/7c7ee91ff2aa977cbde0> .

<https://example.org/la/model/values/element/id-bike/property/72148ad2a871f5e6672f/value/7c7ee91ff2aa977cbde0> a schema:MonetaryAmount ;
    schema:value "450.50" ;
    schema:currency "EUR" .
```

##### Making a property value a link

By default a promoted property carries a **literal**, which is right for a cost centre and wrong for
anything that names another resource. A value that looks like a reference is still a string:

```turtle
# arch:architectureState = arch:Target
arch:architectureState "arch:Target" .
```

That violates `arch:architectureState`'s `rdfs:range arch:ArchitectureState`, and it loses the IRI join,
so no query can follow it into the state vocabulary.

Declare the key under `object-properties:` in `--type-mapping` and the value is resolved to an IRI
instead:

```yaml
namespaces:
  arch: https://meta.linked.archi/core#

object-properties:
  - arch:architectureState
```

```turtle
<…/relationship/id-rel> a arch:QualifiedRelationship, arch:ModelConcept, am:Realization ;
    arch:source <…/element/id-a> ;
    arch:target <…/element/id-b> ;
    arch:architectureState arch:Target .          # an IRI, not "arch:Target"
```

This is what lets an ArchiMate model populate a published `owl:ObjectProperty` — `arch:architectureState`,
`arch:approvalState`, `ap:atLifecycleStage` — instead of forking the term into a local datatype property.
It works on elements, relationships and views alike; core permits it on a relationship, since
`arch:architectureState` declares only a range and a converted relationship is an `arch:ModelConcept`.

!!! note "This is ArchiMate's only route to architecture state"

    The other notations declare it as a checked field in a diagram index, where a typo fails the run.
    ArchiMate has no index, and the converter promotes no property on the model, so here the value is
    unchecked and **model level is not reachable at all**. See
    [Architecture state](../architecture/architecture-state.md).

**The value resolves the same three ways `@type` does:**

| Value | Resolves to |
|---|---|
| `https://…` | itself |
| `prefix:local` | `namespaces[prefix]`, falling back to `--ns-vocab` |
| `local` | `--ns-vocab` |

A declared prefix beats the `--ns-vocab` fallback, because the author's own declaration is better
evidence than a default.

**A value that resolves to none of those emits no link.** It is kept as a `schema:additionalProperty`
pair and reported — never emitted as a literal on the predicate, which would satisfy the shape of the
triple and contradict the property's range:

```
[WARN] 1 value(s) of a key declared under 'object-properties:' resolve to no IRI, so no link was
emitted: arch:architectureState = Target. The value is kept as a schema:additionalProperty pair rather
than emitted as a literal, which would contradict the property's range. Write an absolute IRI, a
prefixed name whose prefix --type-mapping declares, or a bare local name with --ns-vocab set.
```

**Keys are matched as authored.** A key written `:realizes` is declared `':realizes'`; one written
`arch:architectureState` is declared as that. There is no normalisation, because two spellings of a key
are two keys everywhere else in a type mapping.

**Why declared rather than detected.** Whether a predicate is an `owl:ObjectProperty` is in the ontology,
and this deliberately does not read it: conversion is offline — only `validate` fetches ontologies — so
detection would make the same model convert differently depending on whether a network was reachable, it
could not work for an unpublished in-house vocabulary, and it contradicts the rule every other extension
route follows, that [links and literals are stated, not inferred](../architecture/extension-data.md).

`@id` and `@type` remain the two reserved keys, and are not a substitute: their predicates are fixed at
`owl:sameAs` and `rdf:type`, so they say "this is the same as that" and "it is also of this class", not
"it realizes that capability".

##### When a `@type` value resolves

`@type` is the one key whose *value* has to resolve rather than its key. It becomes an extra `rdf:type`
when the value is one of:

- an absolute IRI — `https://vocab.example.org/tam#RevenueSystem`
- a prefixed name whose prefix `--type-mapping` declares under `namespaces:`, falling back to
  `--ns-vocab` when the prefix is undeclared
- a bare local name, with `--ns-vocab` set

A value that resolves to none of those claims no class — inventing one would put an undeclared term in
the graph — and is kept as a `schema:additionalProperty` pair instead, so the value is not lost. The run
reports it:

```
[WARN] 1 '@type' value(s) resolve to no class IRI, so no extra rdf:type was emitted: ManagedService.
The value is kept as a schema:additionalProperty pair. Write an absolute IRI, a prefixed name whose
prefix --type-mapping declares, or a bare local name with --ns-vocab set.
```

Before this release `@type` was the one key with no fallback: a value that resolved to nothing was
discarded entirely, with no `rdf:type`, no pair and no message. So a model authoring
`@type: ManagedService` and converted without `--ns-vocab` lost that property silently. Worth counting
the `@type` properties in a model that has been converted without `--ns-vocab`, since those values were
never in the graph.

##### What each run reports

Keys that reached the graph as pairs are reported at the end of a run, bucketed by remedy, because the
three have different fixes and one message would send most readers to the wrong option:

| Situation | Remedy reported |
|---|---|
| a plain key, e.g. `gitUrl` | prefix it with `:` and pass `--ns-vocab` |
| a prefixed key whose prefix nothing declares | declare it under `namespaces:` in `--type-mapping` |
| a `@type` value that resolves to no class | write it as an IRI, a declared prefixed name, or set `--ns-vocab` |

These were previously collected into `ConversionStats` and read by nothing, so a property arriving as an
unqueryable pair was as silent as one that had been dropped.

## Relationship predicates

Each relationship is a resource typed with its ArchiMate class, reached from its source by the type's
own qualified predicate, as the published ontology declares it — `am:qualifiedRealization` for a
Realization, `am:qualifiedServing` for a Serving, `am:qualifiedAccess` for every kind of access — and, with
unless `--no-emit-direct-rel-triples`, also stated directly (`am:realizes`, `am:accesses`). A `qualifiedPredicates:` entry in the type mapping wins. A relationship that
`relationships:` retypes is reached by `arch:hasQualifiedRelationship` unless `qualifiedPredicates:`
names a predicate for it: the published one's range is the class the retyping replaced. The run warns
and names the key to add — see [Retyping a relationship carries its predicates with it](../config/type-mapping.md#retyping-a-relationship-carries-its-predicates-with-it).

## Viewpoints

A view's `viewpoint` attribute names the viewpoint the view conforms to, its `arch:viewConformsToViewpoint`
([ADR 0006](../architecture/decisions/0006-diagram-and-model-conformance.md)). The name is read by its letters
and digits, in any case, with or without a closing *Viewpoint*: `Application Cooperation`,
`application_cooperation` and `Business Process Co-operation` each reach the viewpoint of that name.

| The name is | The view conforms to |
|---|---|
| one of ArchiMate 3.2's twenty-five viewpoints | that viewpoint of the [published catalogue](https://meta.linked.archi/archimate3/viewpoints#) (`amvp:`): `Layered` is `amvp:LayeredViewpoint` |
| one the exchange format lists that ArchiMate 3.2 has no viewpoint of | a viewpoint of the model's own, `{model}/viewpoint/{Name}Viewpoint` |
| any other | none: the run warns once, with each such name and how many views use it |

The names the format lists that ArchiMate 3.2 has no viewpoint of:

| Listed by | Names |
|---|---|
| the 3.x format, from ArchiMate 3.0 | *Application Platform*, *Goal Contribution*, *Principles* |
| ArchiMate 2.1's (`archimate_v2p1.xsd`) | *Introductory*, *Actor Co-operation*, *Business Function*, *Business Process*, *Application Behavior*, *Infrastructure*, *Infrastructure Usage*, *Landscape Map* |

The model's own viewpoint for one is an `arch:Viewpoint` in the semantic graph, beside the views that name it.
Its `skos:prefLabel` is the name as the format lists it, in English as the format's names are, and it says
nothing else: no concepts it allows and no purpose. It is stated once, however many views name it, and the run
says how many views conform to each:

```turtle
<https://example.org/la/model/rental/viewpoint/IntroductoryViewpoint> a arch:Viewpoint ;
    skos:prefLabel "Introductory"@en .

<https://example.org/la/model/rental/view/id-overview>
    arch:viewConformsToViewpoint <https://example.org/la/model/rental/viewpoint/IntroductoryViewpoint> .
```

Nothing is translated across versions of the specification: *Infrastructure* is not read as ArchiMate 3.2's
Technology viewpoint. The view conforms to the viewpoint its file names. la-gram's import of an Exchange file
keeps such a name the same way, under the same IRI.

With the viewpoint conformance shapes (`archimate3/viewpoint-shapes`, which are the core shapes'), such a view
declares its one viewpoint, and nothing is checked of what it shows: its viewpoint names no concepts and no kind
of view to check it against. The viewpoint itself is reported as incomplete, at `sh:Info`
(`ViewpointCompletenessShape`), which is what it is.

## Diagram geometry

Each view node becomes, with its bounds in the view's coordinates as the exchange format has them:

| Exchange node | Becomes | Its text |
|---|---|---|
| `xsi:type="Element"` (with `elementRef`) | `arch-vis:ArchNode`, its `arch-vis:archElement` the element | the element's name |
| `xsi:type="Container"` (a visual group) | `arch-vis:ContainerNode` | its first `<label>`, as `skos:prefLabel` |
| `xsi:type="Label"` (a note) | `arch-vis:LabelNode` | its first `<label>`, as `skos:prefLabel` |
| `xsi:type="Label"` with a `<viewRef>` (a reference to another view) | `arch-vis:ViewReferenceNode`, its `arch-vis:referencesView` the view it opens | its first `<label>`, as `skos:prefLabel` |
| `xsi:type="Label"` with `<node>`s in it | `arch-vis:ContainerNode`: the group it draws | its first `<label>`, as `skos:prefLabel` |
| any other `xsi:type` with no element | `arch-vis:Node` | — |

A group and a note are drawing only: neither names a model concept or puts anything in
the view's `arch:inView`. Their `<style>` becomes their `arch-vis:style`, as a view reference's does. A reference
to another view is not a note: it stands for the view it opens, as an element's node stands for the element, and
that view gets the view holding the reference in its `arch:inView`, in the semantic graph, so
`--views-profile no-views` keeps which views an index view presents. A view referencing itself gets nothing. A
`<viewRef>` that names no view in the file is warned of and left out, and its `Label` stays a note. One on any
other node, a drill-down some tools write on an element's box, is not read.

A 2.1 file (`archimate_v2p1.xsd`) has no `xsi:type` on a node. A node that says none is read by what it names
and holds:

| Exchange node with no `xsi:type` | Becomes | Its text |
|---|---|---|
| with an `elementref` | `arch-vis:ArchNode`, its `arch-vis:archElement` the element | the element's name |
| marked a group, `type="group"` | `arch-vis:ContainerNode` | its first `<label>`, as `skos:prefLabel` |
| with `<node>`s in it | `arch-vis:ContainerNode`: only a group or an element's node holds nodes | its first `<label>`, as `skos:prefLabel` |
| any other | `arch-vis:LabelNode`: a note | its first `<label>`, as `skos:prefLabel` |

The mark is read exactly as 2.1 writes it. A plain `type` that says anything else, on a node that names no
element, is no kind the format has: the node stays an `arch-vis:Node`.

The exchange format lets a `Container` and an element's node hold nodes, and no `Label`; core-vis nests
nothing in a `LabelNode`. A file whose `Label` holds nodes all the same is read as the group it draws: the
`Label` becomes a `ContainerNode`, and what is in it names it with `arch-vis:inNode`. A `<viewRef>` on such a
`Label` is not read.

A node nested in another — a
child `<node>` of its container — names that container with `arch-vis:inNode`; its bounds stay in the
view's coordinates. When the container is not emitted (`--skip-no-element-ref` drops groups, notes and view references),
the node names the nearest container that is.

A `<connection>` with a `relationshipRef` becomes an `arch-vis:Link` whose `arch-vis:archRelationship`
is the relationship. One with none — a line from a note to what it is about — becomes a Link with no
`arch-vis:archRelationship`, which stands for no relationship. What such a line says, its first `<label>`, is
its `skos:prefLabel`; a relationship's line is drawn with its relationship's name, and a `<label>` on it is not
read.

A connection's route, its `arch-vis:points`, is its `<bendpoint>`s between its two ends, and the route's
first and last points are what core-vis reads as the line's ends. An end the file gives — a
`<sourceAttachment x y>` or a `<targetAttachment x y>` — is written as given. Where the file gives none, the
tool that wrote it places the ends when it draws, and the converter places each end by where the connection's
next point is:

| The next point is | The end is |
|---|---|
| beside the node, within its height | on the facing side, level with it: the line leaves straight across |
| above or below the node, within its width | on the facing side, in line with it: the line leaves straight up or down |
| diagonally off the node | at its nearest corner |
| inside the node | on the sides nearer to it |

The next point is the bend next to that end. For a connection with no bendpoints it is, on each axis, the
middle of what the two nodes' bounds share, or of the gap between them where they share nothing, halved
toward zero: two nodes side by side are joined by one straight line through the middle of the height they
share. A range holds its left or top edge, not its right or bottom one. An end on another connection has
none unless the file gives it — a reader docks it on that line — and neither does a connection with no
bendpoints between nodes that overlap on both axes, one inside the other. `--no-emit-line-ends` writes the
bendpoints alone, an end the file gives left out with the others.

For example, a connection from a node at `x="0" y="0" w="120" h="55"` with one bendpoint at `180,20` leaves
the node at `120,20`, straight across to the bend. la-gram's import of an Exchange file places the ends the
same way, so the file imported there and the same file converted hold the same routes.

The route is an `rdf:List` whose cells are `{connection}-points-{i}` and whose `arch-vis:Point`s are
`{connection}-point-{i}`, counting from 0, the start included.

A node's or a connection's `<style>` becomes its `arch-vis:style`, `{node}-style` or
`{connection}-style`, as core-vis 0.7 has a style:

| Exchange `<style>` | `arch-vis:` |
|---|---|
| `<fillColor r g b a>`, `<lineColor …>`, `<font><color …>` | `fillColor`, `lineColor`, `fontColor`: a CSS colour, `#rrggbb` — or `#rrggbbaa` when `a`, the format's percentage, is below 100 |
| `lineWidth` | `lineWidth`, an `xsd:integer` |
| `<font name size style>` | `fontName`; `fontSize`, an `xsd:integer`; `fontStyle`, the `style`'s `bold`, `italic` and `underline` (`plain` is none) |

A `<fillColor>` written straight in a `<node>`, with no `<style>` around it, is the node's fill too, as some
tools write a 2.1 file: neither schema has a place for one there. Where the node's `<style>` gives a fill, that
one is the node's; where the node has several of its own, the first.

The exchange format carries no gradient, icon colour or text alignment — Archi keeps those in its own
files — so a converted style has none.

## Architecture

```
ArchiMate Exchange XML
  → ExchangeParser (StAX, two-pass)
  → ExchangeModel (elements, relationships, views, folder tree)
  → LinkedArchiEmitter (streaming RDF4J Rio writer)
  → TriG / Turtle output
```

## Validate

Runs SHACL validation on converted output. Shapes and ontologies are fetched from
`meta.linked.archi` at runtime.

Default shapes are `relationships`, `elements` and `core-shapes`:

- **`relationships`** — the source/target pairs the ArchiMate specification permits.
- **`elements`** — the element shapes, including `amelsh:ArchiMateElementShape`, this
  notation's naming rule. Junctions are excluded from it, as connectors drawn as a dot or a
  bar that carry no name. This was previously reachable only through `--shapes all`, which
  left ArchiMate output with its relationship rules enforced and nothing checking the
  elements.
- **`core-shapes`** — the contracts that are not notation-specific: a
  `QualifiedRelationship` having exactly one `arch:source` and `arch:target`, and
  `arch:conceptOwner` pointing at a `Stakeholder`.

```bash
java -jar archimate2linkedarchi.jar validate --input model.trig

# Just the permitted source/target pairs
java -jar archimate2linkedarchi.jar validate --input model.trig --shapes relationships
```

Shape names: `relationships`, `elements`, `core-shapes`, or `all` for every set. Run
`validate --list-assets` to see them, along with where fetched documents are stored.
The `archimate3` and `core` ontologies are always loaded for reasoning. Switch the naming
rule off for a run with `--without-shape labels`.

Exits `0` when the data conforms, `1` when violations are found, `2` on error.

The `relationships` shapes enforce the ArchiMate specification's permitted source/target
pairs, so they report violations for relationships that ArchiMate does not allow between
the given element types. Validate against `core` alone to check only the foundational
Linked.Archi contract:

```bash
java -jar archimate2linkedarchi.jar validate -i model.trig --shapes core-shapes
```

See [Validation](../validation.md) for the shared engine, all options, shape resolution,
coverage reporting and report format.
