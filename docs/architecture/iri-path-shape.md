# IRI path shape, for graph consumers

For anything that turns this graph into an artefact with a shape of its own — a documentation site,
one file per resource, a static export, a rendered diagram. `rdf2docs` is the case this page was
written for, but every consumer that maps an IRI onto a filename, a route or a directory hits the same
questions.

If you only read one thing: **a local ID may contain a `/`, and it is not a filename.**

## The pattern

Every converter mints through `IriMinting`, in the layout every Linked.Archi tool mints — la-gram and the
derivation rules included ([DD-41](https://meta.linked.archi/docs/guide/design-decisions/#dd-41-one-iri-layout-for-every-tool-resources-by-kind-shapes-in-their-view),
[IRI Minting](https://meta.linked.archi/docs/guide/iri-minting/)):

```
{base}{notation}/{modelId}/        the model namespace, {ns}, which the model states
{ns}model                          the arch:Model
{ns}{kind}/{id}                    a resource with an identity of its own
{view}#{node|link}-{id}            a shape drawn in a view, named in the view's IRI
{owner}/{part}[/{key}]             a part of another resource; a shape's: {shape}-{part}[-{key}]
```

| Resource | IRI |
|----------|-----|
| Model | `{ns}model`, stating `vann:preferredNamespaceUri "{ns}"` and `vann:preferredNamespacePrefix "m"` |
| Named graphs | `{ns}graph/semantic` · `/graph/model` · `/graph/views` · `/graph/provenance` |
| Per-source semantic graph | `{ns}graph/semantic/{repo}/{path}` |
| Element | `{ns}element/{elementId}` |
| Relationship | `{ns}relationship/{relationshipId}` |
| View | `{ns}view/{viewId}`, or, for a BPMN collaboration diagram no index names, its process, `{ns}element/{processId}` |
| Node | `{view}#node-{nodeId}` |
| Link | `{view}#link-{linkId}` |
| Folder | `{ns}folder/{name}`; the root folder `{ns}folder/am-root` |
| Decision record (Structurizr) | `{ns}decision/{adrId}` |
| Documentation section (Structurizr) | `{ns}documentation/{ownerId}/{file}`, by position only when it has no file |
| Stakeholder (LeanIX) | `{ns}stakeholder/{email-slug}` |

`{ns}` is `{base}{notation}/{modelId}/` (the ArchiMate converter's `{notation}` is its `--path-model`,
`model` by default). A shape's parts stay in its fragment, `{view}#link-{id}-point-0`, so an IRI holds at
most one `#`. After the `#` everything is joined with `-`, which a Turtle prefixed name holds as it is:
with a prefix bound to `{view}#`, a node is `mv3ef7da72:node-{id}`, where a `/` would be written `\/`. The
base is an `https:` or `http:` IRI with no `#` or `?`; any other is refused.

Where those IDs come from, per notation, is [Identifiers](identifiers.md). This page is only about the
*shape* of the result. What a resource is made of — a folder's entries, a style, a route — is named under
it: see [Parts of a resource](#parts-of-a-resource).

!!! note "The model IRI before DD-41"
    The model was `{base}{notation}/{modelId}` until DD-41. Every run says that IRI is replaced, in the
    provenance graph: `owl:sameAs` and `dct:isReplacedBy` from it, `dct:replaces` from `{ns}model`, as for
    a model whose id changes ([ADR 0003](decisions/0003-identity-change.md)).

## Parts of a resource

No converter writes a blank node. A node that exists only as part of another resource — a folder's
ordered entry, a placement's style, the cells and points of a line's route, a property pair, a tag — has
an IRI under its **owner**, the resource it belongs to (`PartIri` in `core`):

```
{owner}/{segment}/{key}      the owner is named by a path
{shape}-{segment}-{key}      the owner is a shape, named in its view's fragment
```

| Part | IRI | Keyed by |
|------|-----|----------|
| Folder entry, `schema:ListItem` | `{folder}/item/{digest}` | the member it lists |
| Style, `arch-vis:Style` | `{node}-style`, `{link}-style` | nothing: a placement has one |
| Route cell, the `rdf:List` of `arch-vis:points` | `{link}-points-{i}` | its position, from 0 |
| Route point, `arch-vis:Point` | `{link}-point-{i}` | its position, from 0 |
| BPMN label, the `arch-vis:LabelNode` a shape's or edge's `arch-vis:label` names | `{node}-label`, `{link}-label` | nothing: a shape or an edge has one |
| Property pair, `schema:PropertyValue` (ArchiMate, Structurizr) | `{owner}/property/{digest}` | its id, key, value and description, and its value's language where it has one |
| Amount of a property pair, `schema:MonetaryAmount` (ArchiMate) | `{pair}/value/{digest}` | the amount and its currency |
| BPMN extension group | `{element}/extension/{digest}` | everything it holds; a group inside it under the group |
| Backstage `bs:Link`, status item | `{entity}/link/{digest}`, `{entity}/status/{digest}` | what it says |
| LeanIX `lmm:Tag` | `{element}/tag/{digest}` | the tag's id; its group and name when it has none |
| LeanIX `lmm:Subscription` | `{element}/subscription/{digest}` | the subscriber's email and the type; the type and roles when there is no email |

The `{digest}` is the 20-character SHA-256 digest described under
[Length limits](#length-limits-are-per-segment), taken over the owner, the part's kind and its key. So:

- **Two runs name a part the same.** A blank node was relabelled on every parse, so two conversions of
  one file differed on every one of them, and a three-way merge of two versions of a model could not
  match a triple about one — it kept both copies. la-gram asks before saving a model with blank nodes to
  Git for that reason.
- **A part keyed by content changes its IRI when its content does.** A property pair whose value is
  edited is a new pair, and the old one is gone. A part with a key of its own in the source — a LeanIX
  tag's id, a subscriber — keeps its IRI and changes its values.
- **Two parts that say exactly the same thing are one.** A folder lists a member once, at its first
  position, however many views of the model place it; two identical property pairs on one element are one
  pair. As blank nodes they were redundant copies of one statement.
- **A digest does not spell its key.** No email address reaches an IRI, and a person's subscriptions on
  two fact sheets do not share a segment, since the owner is part of what is digested.

Under a path, slashes: the owner's IRI is already a path, so a part sits a level below its owner and
cannot take the IRI of a resource beside it.

In a fragment, dashes. Which shape a part belongs to is read from the triples (`arch-vis:style`,
`arch-vis:points`, `rdf:first`, `rdf:rest`, `arch-vis:label`), not from its name. A dash can run a part
into another shape's name: point 0 of link `c1` is `#link-c1-point-0`, the IRI of a link whose id is
`c1-point-0`. So a view that draws link `c1` and link `c1-point-0`, or node `n1` and node `n1-style`, fails
the conversion and names both shapes (`ShapeRegistry`), whether or not the first has that part.

## A local ID may contain slashes

`{localId}` is one or more path segments, not one. Three cases produce more than one today:

| Converter | Example | Why |
|-----------|---------|-----|
| **Backstage** | `element/component/default/payments-service` | The Backstage entity reference is `kind:namespace/name`, and all three parts are the identity — a name is unique only per kind within a namespace. Written as a path it splits back unambiguously, which a single segment cannot do because a Backstage name may itself contain `-`, `_` and `.` |
| **BPMN** | `element/StartEvent_1/messageEventDefinition` | Definitions the XML leaves without an `id` (`<bpmn:messageEventDefinition />`) are anonymous composites of their parent. Nesting under the parent's IRI gives them a stable address without inventing one |
| **Structurizr** | `documentation/5/README.md` | A documentation section is named by its owner and its file |

A shape is not one of them: it is named in its view's fragment, `view/order-flow#node-OrderService`, so
the path is the view's and the fragment is the shape's. A browser given the shape's IRI fetches the view
and keeps the fragment.

A named graph does the same. Where a model is built from several inputs, `graph/semantic` gains the
input's slug — `graph/semantic/group-orders/catalog-info-yaml` — so the depth under `graph/` is not
fixed either. Match on the `graph/semantic` prefix rather than on the whole segment, and reach a graph
through `?g prov:wasDerivedFrom ?src` rather than by composing its name.

So do not assume `localId` is the last segment, and do not assume depth. Take everything after
`/{modelId}/{segment}/` as the ID, or better, treat the whole IRI as the key and read what you need
from triples.

!!! tip "For a file-per-resource consumer"
    A nested ID maps naturally onto nested directories —
    `element/component/default/payments-service.html` — and that is the intended reading. What breaks
    is treating the ID as a single filename: `component/default/payments-service.html` written into one
    directory either fails or silently creates paths you did not plan for. Create the intermediate
    directories, or flatten with a separator of your own choosing; just do not assume the converter
    picked one for you.

## Length limits are per segment

Filesystem limits apply to a single name, not to the whole path: mainstream filesystems cap one
component at **255 bytes** while allowing a much longer path. `IriSegment` bounds each generated
segment to a 180-character readable head plus a 20-character SHA-256 digest, leaving roughly 50 bytes
of headroom for an extension or prefix a consumer adds.

Two consequences:

- A nested ID is *safer* than a concatenated one. Three 60-character parts as three segments are fine;
  as one segment they would be truncated and digested, costing legibility.
- The digest suffix (`…__a1b2c3d4e5f6a7b8c9d0`) is content-addressed, not a counter. Equal input gives
  an equal segment in every run and every process, which is what lets two views of one model mint the
  same IRI for the same arrow.

## Escaping: an ID that is not a plain segment is encoded

`IriMinting` writes an ID as it is when it is a plain IRI path segment — unreserved characters,
sub-delimiters, `:`, `@`, a `%` escape and characters beyond ASCII — and percent-encodes it otherwise,
as `URLEncoder.encode(…, UTF_8)` does with `+` rewritten to `%20` (`IriSegment.pathSegment`). A plain ID
is therefore never changed, and an ID that is not one gets an IRI rather than an invalid one.

| Converter | Local IDs percent-encoded |
|-----------|---------------------------|
| ArchiMate | Every segment, as it always has — `URLEncoder.encode(…, UTF_8)` with `+` rewritten to `%20` — so that la-gram's Exchange import, which encodes the same way, gives the same local names. A folder's path is the exception: it is written as it is, because it has only letters, digits and hyphens |
| BPMN | Never needed: BPMN `id` values are XML `NCName`s |
| PlantUML | Never needed: `slugify()` restricts IDs to `[A-Za-z0-9_\-.]`, and it is applied to the code as well as to a display name, since an entity written without an `as` clause takes the display text as its code |
| Structurizr | A view `key` of `System Landscape` becomes `view/System%20Landscape` |
| Backstage | Never needed: Backstage constrains a name to `[a-z0-9A-Z]` separated by `[-_.]`, so no part of a reference can contain a character that needs encoding |
| LeanIX | Never needed: a fact sheet ID is a UUID |

A consumer that builds a filename from an IRI should still decode before it writes, and expect `%`.

## Identity travels in triples, not in the path

The path is designed to be *legible*, not to be parsed. Everything a consumer needs is stated
explicitly:

| You want | Read this, not the IRI |
|----------|------------------------|
| what kind of thing it is | `rdf:type` — `arch:Element`, `arch:QualifiedRelationship`, `arch:View`, plus the notation class |
| its name for display | `skos:prefLabel`, with `skos:definition` for a description |
| the source system's own identifier | `dct:identifier` ([ADR 0012](decisions/0012-source-identifiers.md); `skos:notation` in a graph converted by release 1.3.0 or before), and for Backstage the four retained fields `bs:kind`, `bs:namespace`, `bs:name`, `bs:entityRef` |
| the name composed for a relationship its source does not identify | `skos:notation` |
| which model it belongs to | [`arch:inModel`](https://meta.linked.archi/core#inModel), asserted on every element, relationship and view — and `dct:isPartOf` for its folder. A shape or a part, which carries none, is in the model whose `vann:preferredNamespaceUri` its IRI starts with |
| which view a shape is drawn in | `archvis:view` |
| which view depicts it | `archvis:archElement` from the view node back to the element |
| where it came from | the provenance graph — `prov:wasDerivedFrom`, `prov:wasGeneratedBy`, `prov:qualifiedDerivation` |

## `provenance/` is reserved

One top-level segment beside the notation slugs is reserved: `{base}provenance/{kind}/…` holds the
source-file, commit, person, run, agent and derivation nodes. A notation may not be called `provenance`.

These nodes sit outside `{base}{notation}/{modelId}/` because they are identified by their content — a
file at a commit, a commit, a run — so one of them is one node across every model and every run. That is
what lets an aggregated graph ask "everything derived from this file" against a single subject. Only the
statements about them are per-model. See
[ADR 0008 §2](decisions/0008-provenance-prov-o-and-source-commit.md).

The IRIs are legible but still opaque in the sense above: every component is also asserted as a triple,
so nothing needs to parse one.

The one exception in this repo is `ConceptCollisions`, which decides element-vs-relationship by testing
the path for `/element/` or `/relationship/`. It does that deliberately, because `--ns-core` can
repoint the core namespace and make an `rdf:type` test miss — and note that it uses a *substring* test,
so it is indifferent to how deep the ID goes. That is the pattern to copy if you must read the path at
all: match a segment, never assume a position or a count.

## What is stable and what is not

**Stable.** Re-converting an unchanged source file gives byte-identical IRIs, the
[parts of a resource](#parts-of-a-resource) included. No IRI is derived from a timestamp or an ordering
that varies between runs. A BPMN element with no `id` and nothing to sit in is named by a digest of its
file's name and its place in the file, so it too is the same in every run.

**Not stable.**

- **Backstage element IRIs.** They are the entity reference, and a Backstage entity has nothing but
  its name, so renaming one or moving it between namespaces or kinds relocates every address derived
  from it. BPMN, ArchiMate, Structurizr and LeanIX carry tool-assigned identifiers that survive a
  rename; PlantUML mints from the code — the name the source refers to an entity by — so retitling a
  shape moves its label and not its IRI ([ADR 0010](decisions/0010-plantuml-element-identity.md)).
- **PlantUML relationship IRIs.** An arrow has no identifier of its own, so its ID is composed from
  its endpoints and its label — rewording the label moves it
  ([ADR 0005](decisions/0005-plantuml-relationship-identity.md)).
- **Backstage relationship IRIs.** The ID is composed from the relationship's type and its two entity
  references, so it does not depend on the order of a catalog file, but renaming either entity moves it
  ([Identifiers](identifiers.md#a-backstage-relationship-is-named-after-the-edge)).
- **Model IDs across repositories.** Enforced within one index, unchecked across the repos an
  aggregation graph pulls from.

A consumer that caches by IRI, or publishes an IRI as a permalink, should expect the first three to move
and plan for a redirect. Changing a published identity deliberately is
[ADR 0003](decisions/0003-identity-change.md); `IdentityLock` is what makes an accidental change fail
the run instead of silently republishing.

## Related

- [Identifiers](identifiers.md) — where each notation's IDs come from, and the three levels of "ID"
- [ADR 0001: Where model identity lives](decisions/0001-model-identity-ownership.md)
- [ADR 0003: Changing a published identity](decisions/0003-identity-change.md)
- [Aggregation graph](../workflow/aggregation-graph.md) — how models are merged and overwritten
