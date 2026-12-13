@leanix
Feature: A LeanIX export converts to a graph whose gaps are visible

  A LeanIX export is a snapshot of somebody else's system, pulled by a separate tool. Three things
  follow, and all three are things the CLI has to make visible rather than paper over:

  - **The metamodel is configured per workspace**, so a type or a relation the published ontology does
    not declare is normal. It is emitted, reported, and mappable — never invented into `lmm:`.
  - **A pull is scoped to fact sheet types**, so a relation pointing outside that scope is normal too.
    The far end's IRI is minted anyway, since a fact sheet id is stable and widening the pull later
    joins the two sides up without moving an address.
  - **The published ontology declares no term for a workspace-defined field**, by design — they are per
    tenant. `--ns-vocab` gives them a home the author owns; without it the run says how many were
    dropped.

  Background:
    Given a file "factsheets.json" containing:
      """
      {
        "leanixExport": "v1",
        "exportedAt": "2026-08-15T09:12:00Z",
        "workspace": { "name": "acme", "url": "https://acme.leanix.net/acme/" },
        "factSheetTypes": ["BusinessCapability", "Application"],
        "factSheets": [
          { "id": "bc-1", "type": "BusinessCapability", "displayName": "Order Management",
            "status": "ACTIVE",
            "relations": [
              { "id": "h1", "type": "relToChild", "targetId": "bc-2", "targetType": "BusinessCapability" },
              { "id": "s1", "type": "relBusinessCapabilityToApplication",
                "targetId": "app-1", "targetType": "Application" }
            ] },
          { "id": "bc-2", "type": "BusinessCapability", "displayName": "Order Capture",
            "status": "ACTIVE" },
          { "id": "app-1", "type": "Application", "subType": "businessApplication",
            "name": "payments-gateway",
            "displayName": "Payments Gateway", "description": "Authorises card payments.",
            "status": "ACTIVE",
            "fields": { "functionalSuitability": "adequate" },
            "subscriptions": [
              { "email": "Accountable@example.org", "type": "ACCOUNTABLE", "roles": ["Application Owner"] }
            ],
            "relations": [
              { "id": "o1", "type": "relApplicationToOrganization",
                "targetId": "org-1", "targetType": "Organization" }
            ] }
        ]
      }
      """

  # ── Identity ──────────────────────────────────────────────────────────────

  Scenario: An element IRI is minted from the fact sheet id, so a rename does not move it
    The one place LeanIX is easier than the other sources: a fact sheet id is stable across renames,
    where a Backstage catalog has only names and a rename moves a published IRI. Names are labels here
    and nothing else.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And the model "leanix/acme/model" exists
    And there is exactly one element "leanix/acme/element/app-1"
    And "leanix/acme/element/app-1" has "skos:prefLabel" "Payments Gateway"
    And "leanix/acme/element/app-1" has "skos:altLabel" "payments-gateway"
    And "leanix/acme/element/app-1" has "dct:identifier" "app-1"
    And "leanix/acme/element/app-1" has "dct:type" "Application"

  Scenario: One export is one model, so the model id names the whole namespace
    Splitting an export per fact sheet type would put the two ends of a relation in different
    namespaces and turn every internal reference into a dangling one.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And the named graphs include "leanix/acme/graph/semantic"
    And the named graphs include "leanix/acme/graph/provenance"
    And every folder IRI starts with "leanix/acme/folder"

  Scenario: The workspace is described once on the model, not on every fact sheet
    It is one fact about the whole export. Repeating it per element would say it thousands of times.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And "leanix/acme/model" has "schema:name" "acme"
    And "leanix/acme/model" has "dct:type" "BusinessCapability"
    And "leanix/acme/model" has "dct:type" "Application"
    And "leanix/acme/element/app-1" has no "schema:name"

  # ── An inventory is not a view ─────────────────────────────────────────────

  Scenario: An inventory export emits no view, because it is not a diagram
    LeanIX does have diagrams — Free Draw, Data Flow — and those are views. This file is not one of
    them. It is the answer to "what fact sheets are in the workspace", which is a set of elements and
    a set of edges between them, with no statement about what was drawn, where, or by whom.

    Minting an `arch:View` for it would be the tempting mistake: every other converter reads a
    diagram, so the shape of the code invites one. But a view whose contents are "everything that was
    pulled" says nothing a query over the model does not already say, and it would make
    `arch:viewConformsToViewpoint` a guess — the published `lmmvp:` viewpoints are report archetypes,
    and two of them declare identical concept sets, so nothing in an export could pick between them.

    Diagrams reach the graph through their own pull and their own export. This scenario is here so
    that stays a decision rather than an oversight.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And there are exactly 0 views
    And the named graphs do not include "leanix/acme/graph/views"

  # ── The hierarchy ─────────────────────────────────────────────────────────

  Scenario: The fact sheet hierarchy is a relationship and a taxonomy
    `skos:broader` goes out alongside the relationship resource because a capability breakdown is also
    a taxonomy. The ontology asks for it and is precise that it is additive rather than a substitute:
    it carries no resource, so it cannot be typed, annotated or validated. Note it runs the opposite
    way to the resource, which is parent → child.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And the relationship identified "h1" has "rdf:type" "https://meta.linked.archi/leanix/onto#FactSheetHierarchy"
    And the relationship identified "h1" has "arch:source" "https://example.org/la/leanix/acme/element/bc-1"
    And the relationship identified "h1" has "arch:target" "https://example.org/la/leanix/acme/element/bc-2"
    And "leanix/acme/element/bc-2" links to "leanix/acme/element/bc-1" via "skos:broader"

  Scenario: A hierarchy edge crossing fact sheet types is reported and emitted as declared
    A LeanIX hierarchy never crosses types, and the published shape deliberately hands the rule back
    here: the two ends need not share a *class*, so a shape comparing `rdf:type` would reject a
    correct model. The rule is about the workspace's own type token, which only the export has.

    A warning rather than a refusal — the edge is what the workspace exported, so dropping it would
    hide data. Naming both types is what makes the usual cause findable.

    Given a file "crossing.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "bc-1", "type": "BusinessCapability", "displayName": "Order Management",
            "relations": [
              { "id": "x1", "type": "relToChild", "targetId": "app-1", "targetType": "Application" }
            ] },
          { "id": "app-1", "type": "Application", "displayName": "Payments" }
        ]
      }
      """
    When I convert "crossing.json" with "--model-id acme"
    Then the run succeeds
    And the output mentions "A LeanIX hierarchy does not cross fact sheet types"
    And there are exactly 1 relationships

  # ── Leaving the pulled scope ──────────────────────────────────────────────

  Scenario: A relation naming a type outside the pull mints the IRI and says so once
    Pulling a subset of types is the normal case, so this is not an error. The IRI the absent fact
    sheet *would* have is minted, because the id is stable — widening the pull later joins the two
    sides without moving an address. Until then the node carries no type, which is the honest state of
    the graph.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And the output mentions "which this export does not contain"
    And "leanix/acme/element/org-1" is in the graph
    And "leanix/acme/element/org-1" is not an "arch:Element"

  # ── Workspace-defined fields ──────────────────────────────────────────────

  Scenario: Without --ns-vocab a workspace-defined field is dropped, and counted
    The published ontology declares no term for these on purpose: they are defined per tenant, so
    there is no set to publish. Minting `lmm:functionalSuitability` would put an undeclared term in a
    namespace this converter reads rather than owns.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And the output mentions "workspace-defined field value(s) were not emitted"
    And nothing in the graph has "vocab:functionalSuitability"

  Scenario: With --ns-vocab it lands in a namespace the author owns
    When I convert "factsheets.json" with "--model-id acme --ns-vocab https://example.org/vocab#"
    Then the run succeeds
    And "leanix/acme/element/app-1" has the literal "adequate" for "vocab:functionalSuitability"
    And the output does not mention "workspace-defined field value(s) were not emitted"

  # ── Subtypes ──────────────────────────────────────────────────────────────
  #
  # A subtype is not a fact sheet type. LeanIX models a Business Application as an `Application` whose
  # `category` is `businessApplication`, so `type` always reports the parent and the subtype rides on a
  # field the pull has to ask for. Once it is in the export it is a statement of *kind*, so it reaches
  # `rdf:type` rather than a string.

  Scenario: A subtype the ontology declares is a class, emitted alongside its parent
    Both, not just the narrower one. The subclass axiom entails `lmm:Application` anyway, so asserting
    it is what lets a query for every application still find this fact sheet with no reasoner in the
    loop — the difference between adding the distinction and breaking every query that predates it.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And "leanix/acme/element/app-1" links to "lmm:BusinessApplication" via "rdf:type"
    And "leanix/acme/element/app-1" links to "lmm:Application" via "rdf:type"
    And "leanix/acme/element/app-1" links to "lmm:FactSheet" via "rdf:type"

  Scenario: dct:type stays the parent type alone
    Two type tokens under one predicate with nothing to tell them apart is a collision this project has
    unpicked once already, so the subtype token gets its own predicate rather than a second dct:type.

    When I convert "factsheets.json" with "--model-id acme --ns-vocab https://example.org/vocab#"
    Then the run succeeds
    And "leanix/acme/element/app-1" has "dct:type" "Application"
    And "leanix/acme/element/app-1" does not have the literal "businessApplication" for "dct:type"
    And "leanix/acme/element/app-1" has the literal "businessApplication" for "vocab:subType"

  Scenario: A subtype LeanIX ships reaches its published class, however LeanIX spells it
    Every subtype of the v4 meta model has a class, matched under its own type only, ignoring case and
    anything but letters and digits: `software` is `lmm:Software`, `mcpServer` is `lmm:MCPServer`.

    Given a file "sub.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "itc-1", "type": "ITComponent", "subType": "software",
            "displayName": "PostgreSQL 16" },
          { "id": "if-1", "type": "Interface", "subType": "mcpServer",
            "displayName": "Catalogue MCP" }
        ]
      }
      """
    When I convert "sub.json" with "--model-id acme"
    Then the run succeeds
    And "leanix/acme/element/itc-1" links to "lmm:Software" via "rdf:type"
    And "leanix/acme/element/itc-1" links to "lmm:ITComponent" via "rdf:type"
    And "leanix/acme/element/if-1" links to "lmm:MCPServer" via "rdf:type"
    And the output does not mention "reach no class"

  Scenario: A subtype the ontology has no class for is minted under --ns-vocab
    A workspace can add subtypes of its own, and the published ontology declares a class only for those
    LeanIX ships. A class in a namespace the author owns is a claim they can stand behind; one in `lmm:`
    would not be.

    Given a file "sub.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "itc-1", "type": "ITComponent", "subType": "middleware",
            "displayName": "Message Broker" }
        ]
      }
      """
    When I convert "sub.json" with "--model-id acme --ns-vocab https://example.org/vocab#"
    Then the run succeeds
    And "leanix/acme/element/itc-1" links to "vocab:Middleware" via "rdf:type"
    And "leanix/acme/element/itc-1" links to "lmm:ITComponent" via "rdf:type"
    And "leanix/acme/element/itc-1" is not an "lmm:Middleware"
    And the output does not mention "reach no class"

  Scenario: With neither a mapping nor a namespace the subtype is reported, not silently flattened
    The fact sheet is still typed as its parent, so it stays findable — but nothing distinguishes it
    from the rest of that type, and the run has to say so.

    Given a file "sub.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "itc-1", "type": "ITComponent", "subType": "middleware",
            "displayName": "Message Broker" }
        ]
      }
      """
    When I convert "sub.json" with "--model-id acme"
    Then the run succeeds
    And "leanix/acme/element/itc-1" links to "lmm:ITComponent" via "rdf:type"
    And the output mentions "subtype 'middleware' reach no class"
    And the output mentions "keyed 'ITComponent/middleware'"
    And the output mentions "reached neither a class nor a literal"

  Scenario: A subtype mapping is keyed by the qualified name, or by the bare token
    Qualified is the form to prefer: `service` is an IT Component subtype in the standard metamodel, and
    nothing stops a workspace using the same word under another type meaning something else.

    Given a file "sub.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "itc-1", "type": "ITComponent", "subType": "software",
            "displayName": "PostgreSQL 16" },
          { "id": "app-1", "type": "Application", "subType": "businessApplication",
            "displayName": "Payments Gateway" }
        ]
      }
      """
    And a file "mapping.yml" containing:
      """
      elements:
        ITComponent/software: https://example.org/am#SystemSoftware
        businessApplication: https://example.org/house#CoreBusinessApp
      """
    When I convert "sub.json" with "--model-id acme --type-mapping mapping.yml"
    Then the run succeeds
    And "leanix/acme/element/itc-1" links to "https://example.org/am#SystemSoftware" via "rdf:type"
    And "leanix/acme/element/app-1" links to "https://example.org/house#CoreBusinessApp" via "rdf:type"
    And "leanix/acme/element/app-1" is not an "lmm:BusinessApplication"
    And "leanix/acme/element/app-1" links to "lmm:Application" via "rdf:type"
    And the output does not mention "reach no class"

  Scenario: mapping-report lists subtypes, and says when an export carries none
    A workspace with no subtypes and a pull that never asked for them look identical from here, and the
    second is the more likely of the two — so the report says which it cannot tell.

    Given a file "nosub.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "app-1", "type": "Application", "displayName": "Payments Gateway" }
        ]
      }
      """
    When I report the mapping of "factsheets.json"
    Then the run succeeds
    And the output mentions "Fact sheet subtypes"
    And the output mentions "Application/businessApplication"
    When I report the mapping of "nosub.json"
    Then the run succeeds
    And the output mentions "No fact sheet in this export carries a subtype"
    And the output mentions "subType: category"

  # ── Stakeholders ──────────────────────────────────────────────────────────

  Scenario: Nothing about people is emitted unless asked for
    The flag creates resources for **people** out of an inventory export, and the only identity an
    export carries is an email address — which then appears in an IRI as well as in the literal it
    already occupied. That is a disclosure decision rather than a modelling one.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And nothing in the graph has "arch:conceptOwner"
    And nothing in the graph has "lmm:subscriber"
    And the output does not mention "arch:Stakeholder resource"
    # The subscription still stands, on the address the workspace holds — which the shapes accept as
    # the identification a subscription needs.
    And "leanix/acme/element/app-1" has a "lmm:hasSubscription" node with:
      | rdf:type             | https://meta.linked.archi/leanix/onto#Subscription |
      | lmm:subscriberEmail  | Accountable@example.org                              |
      | lmm:subscriptionType | https://meta.linked.archi/leanix/onto#Accountable  |
      | lmm:subscriptionRole | Application Owner                                  |
    # The subscription node has an IRI, from a digest of the fact sheet, the address and the type: the
    # address is in the literal above and nowhere in an IRI.
    And no node in the graph is a blank node
    And no IRI in the graph contains "Accountable@"

  Scenario: --emit-stakeholders makes ownership a notation-agnostic question
    The ontology invites exactly this: `lmm:subscriber` ranges over `arch:Stakeholder`, and
    `lmm:Accountable` is documented as the natural source for `arch:conceptOwner`. The pay-off is that
    "who owns this application" stops being a LeanIX question.

    One resource per person, keyed on the lower-cased address, so `Accountable@` and `accountable@` are
    one stakeholder rather than two.

    When I convert "factsheets.json" with "--model-id acme --emit-stakeholders"
    Then the run succeeds
    And "leanix/acme/stakeholder/accountable-example.org" links to "arch:Stakeholder" via "rdf:type"
    And "leanix/acme/element/app-1" links to "leanix/acme/stakeholder/accountable-example.org" via "arch:conceptOwner"
    And "leanix/acme/stakeholder/accountable-example.org" has the literal "accountable@example.org" for "skos:notation"
    And "leanix/acme/stakeholder/accountable-example.org" is not an "lmm:FactSheet"

  # ── mapping-report ────────────────────────────────────────────────────────

  Scenario: mapping-report says what the converter will do, without writing a graph
    The other half of `leanix-pull introspect`. That says what a workspace declares; this says what
    the converter will do with it, so it can run before a first conversion and in CI as a gate.

    When I report the mapping of "factsheets.json"
    Then the run succeeds
    And the output mentions "lmm:Application"
    And the output mentions "lmm:FactSheetHierarchy"
    And nothing is written

  Scenario: A custom type is named with the key to map it under
    Given a file "custom.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "pf-1", "type": "ProductFamily", "displayName": "Cards" }
        ]
      }
      """
    When I report the mapping of "custom.json"
    Then the run succeeds
    And the output mentions "FALLBACK"
    And the output mentions "map it under 'elements:' keyed 'ProductFamily'"

  Scenario: --fail-on-unmapped holds a pipeline, and its absence does not
    A fall-back is *emitted*, not dropped — the resource is reachable, it just carries no LeanIX class
    — so exiting 0 without the flag is the right default.

    Given a file "custom.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "pf-1", "type": "ProductFamily", "displayName": "Cards" }
        ]
      }
      """
    When I report the mapping of "custom.json"
    Then the run succeeds
    When I report the mapping of "custom.json" with "--fail-on-unmapped"
    Then the run fails with exit code 1
