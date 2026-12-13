# ADR 0012 — An identifier a source gives is a `dcterms:identifier`

**Status:** Accepted, implemented

**Scope:** the term a converter writes the identifier its source gives a thing under, what
`skos:notation` is left for, and the option that controls both. All six converters.

**Depends on:** [ADR 0005](0005-plantuml-relationship-identity.md), for the name a converter
composes where a source identifies nothing; [ADR 0010](0010-plantuml-element-identity.md), for what
a PlantUML element's id is; [ADR 0003](0003-identity-change.md), whose concern is a published IRI:
this decision moves none.

## Context

Up to release 1.3.0 a converter wrote one literal beside a thing's IRI, `skos:notation "{id}"`, and
the one term carried two different things:

- **The identifier the source gives.** An ArchiMate exchange file's `identifier`, a LeanIX fact
  sheet's id, a Structurizr view's `key`, a Backstage entity's `metadata.name`, a BPMN `id`.
- **A name the converter composes**, because the source gives none. PlantUML gives an arrow no
  identifier, so its relationship is named `ClientApp__OrderService__create_order` (ADR 0005). A
  Backstage relation is named `ownedBy--component-default-payment-api--group-default-team-payments`
  the same way.

A reader could not tell which of the two it held, and three things depend on telling:

1. **Writing a source file back from the graph.** An export identifies each thing as its source
   did. It needs the identifier the file gave, and a composed name is not one. The IRI is not a
   place to read it from: a segment is escaped and bounded (`IriSegment`), and a part's IRI is
   minted under its owner, not from its own id alone.
2. **Two values under one term.** A Structurizr workspace gives an element a number and, from the
   DSL, a name. The name was published as `dct:identifier` and not as a second `skos:notation`,
   because two values under one term on one subject cannot be told apart. The same reasoning
   applies to an identifier and a composed name.
3. **What the terms mean.** A `dcterms:identifier` is an unambiguous reference to a resource in a
   context, which is what a source's own id is. A `skos:notation` is a code for a concept: a fair
   term for a name composed to find a thing by, and a loose one for an identifier.

## Options

### A. `skos:notation` for both

As released. One term to query, and no way to know what the value is.

### B. Both terms on every identified thing

The identifier as `dcterms:identifier` and again as `skos:notation`, so that a query written
against either still matches. Every identifier is then said twice. An export has to choose one and
ignore the other, and a graph edited between an import and an export can come to hold two that
disagree.

### C. One term each

`dcterms:identifier` for the identifier a source gives. `skos:notation` for a name a converter
composes.

## Decision

**C.** An identifier a source gives a thing is its `dcterms:identifier`, and it is said once: no
identifier is a `skos:notation` as well. A `skos:notation` is left where a converter composes a name
for a thing its source does not identify.

| Converter | `dcterms:identifier` | `skos:notation` |
|---|---|---|
| ArchiMate | the model's `identifier`; an element's, a relationship's and a view's; a folder's `<item identifier>`; a node's and a connection's | the `--model-id`, on the model; a folder's path, which names its IRI |
| BPMN | with `--emit-identifiers`, an element's and a diagram's `id`, in place of `bpmn:id` | none |
| PlantUML | an element's id, which is its code (ADR 0010); a view's id | a relationship's composed name (ADR 0005) |
| Structurizr | a view's `key`; a decision's `id`; an element's or a relationship's `structurizr.dsl.identifier`, where the workspace has one | the number the workspace gives an element or a relationship |
| Backstage | an entity's `metadata.name` | a relation's composed name; the token of an individual minted for a well-known value |
| LeanIX | a fact sheet's id; each id of a relation; a tag's id; a diagram's id | a stakeholder's key, made from the address |

A PlantUML element's identifier is its id as the converter holds it: the code, with the characters
an IRI segment cannot hold replaced (ADR 0010).

### Structurizr gives an element two

A workspace numbers its elements and relationships (`"id": "2"`), and an export assigns the numbers
anew. A workspace written from the DSL also records the name its author gave
(`structurizr.dsl.identifier`), which does not change between exports.

The name is the `dcterms:identifier`, as it has been since release 1.3.0. The number stays a
`skos:notation`. Writing the number as a second `dcterms:identifier` would put two values under one
term, which is what this decision removes elsewhere; and moving the name to make room for the
number would give two published terms new meanings on the same resource, in one release. A reader
that wants the number reads `skos:notation`, as before.

The number is an identifier of the file's, and by the rule's wording alone it would be a
`dcterms:identifier`: it is the one exception, and a settled one. Should a workspace's number ever
be wanted under the shared term, the DSL name needs another term first, and both moves belong in
one release with a note for readers of each.

### One option

`--emit-identifiers` switches both on and off, as `--emit-skos-notation` did: the identifier, and the
composed name where there is one. `--emit-skos-notation` is accepted as another name for it in this
release, and is removed in the one after. In the BPMN converter the option is off by default, as it
was, and an id is then written as `bpmn:id`.

## Consequences

**A reader of `skos:notation` finds fewer things.** In a graph converted after this decision, a
query for an element by its `skos:notation` finds none from an ArchiMate, a LeanIX, a Backstage or a
PlantUML source, and none for a view, a LeanIX relationship or tag, or a Structurizr decision. Read
`dcterms:identifier`. A reader that takes graphs converted before and after reads the identifier
first, and the notation where there is none:

```sparql
OPTIONAL { ?thing dcterms:identifier ?given }
OPTIONAL { ?thing skos:notation ?noted }
BIND(COALESCE(?given, ?noted) AS ?id)
```

**No IRI moves.** An IRI is minted from the same id as before. Only the literal beside it changes
its term.

**Validation is as it was.** The converters' own validation, as their tests and features run it,
reports nothing new.

**A source file can be written back.** Each thing a file identifies carries that identifier as a
statement of its own, so an export does not read it out of an IRI.

**Earlier records stand as written.** ADR 0002, ADR 0005 and ADR 0010 speak of `skos:notation`. For
a PlantUML relationship's composed name that is still the term. Where one of them names an
element's or a view's id as its notation, this record says what it is now.

## Open questions

**A composed name on a thing that also has an identifier.** No converter writes both on one subject
today. If one comes to, the rule already covers it: they are two statements under two terms.
