@leanix
Feature: A LeanIX diagram becomes a view; an inventory does not

  LeanIX has diagrams — Free Draw, Data Flow — and those are views: somebody chose what to put on a
  canvas, and for whom. A fact sheet export is not one. It answers "what is in the workspace", which is
  a set of elements and the edges between them, with no statement about what was drawn.

  So the two arrive as two files from two halves of the API, and `--diagrams-export` is the only route
  to an `arch:View`. Converting them together is what makes a view worth having: its nodes point at the
  elements the inventory describes, so "which diagrams show this application" becomes one query.

  What a LeanIX view deliberately does **not** carry is connectors and coordinates. A line between two
  boxes only means something as a *relationship*, and nothing in a LeanIX layout says which of the
  relationships joining two fact sheets it stands for — an application and an interface can be joined
  by `lmm:Provides` and `lmm:Consumes` at once. Guessing would draw arrows nobody drew.

  Background:
    Given a file "factsheets.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "app-1", "type": "Application", "displayName": "Payments", "status": "ACTIVE" },
          { "id": "bc-1", "type": "BusinessCapability", "displayName": "Order Management",
            "status": "ACTIVE",
            "relations": [
              { "id": "s1", "type": "relBusinessCapabilityToApplication",
                "targetId": "app-1", "targetType": "Application" }
            ] }
        ]
      }
      """
    And a file "diagrams.json" containing:
      """
      {
        "leanixDiagramExport": "v1",
        "exportedAt": "2026-08-16T09:12:00Z",
        "bookmarkType": "VISUALIZER",
        "diagrams": [
          { "id": "diag-1", "name": "Payments landscape",
            "description": "How payments hang together.",
            "diagramKind": "FreeDraw",
            "createdAt": "2026-01-02T10:00:00Z", "updatedAt": "2026-08-01T12:00:00Z",
            "url": "https://acme.leanix.net/diagrams/diag-1",
            "factSheetIds": ["app-1", "bc-1"] },
          { "id": "diag-2", "name": "Whiteboard sketch", "factSheetIds": [] }
        ]
      }
      """

  # ── The gate ──────────────────────────────────────────────────────────────

  Scenario: Without the diagram export there is no view at all
    Not "an empty view", and not a views graph with nothing in it: nothing. A consumer can therefore
    tell "this workspace has no diagrams" from "the diagrams were not pulled", which is the same
    distinction the fact sheet types on the model draw for elements.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And there are exactly 0 views
    And the named graphs do not include "leanix/acme/graph/views"

  Scenario: The diagram index alone does nothing, and says so
    When I convert "factsheets.json" with "--model-id acme --diagram-index nothing.yaml"
    Then the run succeeds
    And the output mentions "--diagram-index is ignored without --diagrams-export"
    And there are exactly 0 views

  # ── A diagram is a view ───────────────────────────────────────────────────

  Scenario: The editor TriG keeps conversion provenance in the model's partitions
    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json"
    Then the run succeeds
    And the named graphs are:
      | leanix/acme/graph/model      |
      | leanix/acme/graph/semantic   |
      | leanix/acme/graph/views      |
      | leanix/acme/graph/provenance |
    And the conversion provenance for "leanix/acme/model" is in "leanix/acme/graph/provenance"
    And the source entity has "name" "factsheets.json"

  Scenario: Each diagram becomes a view carrying what the workspace knows about it
    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json"
    Then the run succeeds
    And there are exactly 2 views
    And "leanix/acme/view/diag-1" links to "arch:View" via "rdf:type"
    And "leanix/acme/view/diag-1" links to "arch:Diagram" via "rdf:type"
    And "leanix/acme/view/diag-1" links to "leanix/acme/model" via "dct:isPartOf"
    And "leanix/acme/view/diag-1" has "skos:prefLabel" "Payments landscape"
    And "leanix/acme/view/diag-1" has "dct:identifier" "diag-1"
    And "leanix/acme/view/diag-1" has "dct:type" "FreeDraw"
    And "leanix/acme/view/diag-1" has "schema:url" "https://acme.leanix.net/diagrams/diag-1"

  Scenario: A member becomes a node pointing at the element the inventory describes
    This is the whole point of converting the two files together. A view whose nodes pointed at nothing
    would answer no question at all.

    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json"
    Then the run succeeds
    And "leanix/acme/view/diag-1#node-app-1" links to "archvis:ArchNode" via "rdf:type"
    And "leanix/acme/view/diag-1#node-app-1" links to "leanix/acme/view/diag-1" via "archvis:view"
    And "leanix/acme/view/diag-1#node-app-1" links to "leanix/acme/element/app-1" via "archvis:archElement"
    And the named graphs include "leanix/acme/graph/views"

  Scenario: No connector and no coordinate is invented
    Both are places where a plausible guess would put something in the graph that nobody drew. A
    Structurizr view carries no geometry either, so a view without it is an established shape rather
    than a degraded one.

    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json"
    Then the run succeeds
    And nothing in the graph has "archvis:archRelationship"
    And nothing in the graph has "archvis:bounds-x"

  Scenario: A diagram nothing could be read out of is reported rather than silently empty
    An empty canvas and a layout format this tool cannot read produce the same output, and only the
    person looking at the workspace can tell which. So the run says how many, and how to find out.

    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json"
    Then the run succeeds
    And the output mentions "1 of 2 diagram(s) reference no fact sheet"
    And the output mentions "--retain-state"

  # ── The viewpoint is declared, never inferred ─────────────────────────────

  Scenario: With no index entry a view claims no viewpoint
    `lmmvp:ApplicationPortfolio` and `lmmvp:CapabilityMap` declare identical `arch:includesConcept`
    sets, so no examination of a canvas can pick between them. Silence is the honest answer.

    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json"
    Then the run succeeds
    And nothing in the graph has "arch:viewConformsToViewpoint"

  Scenario: A viewpoint declared in the index reaches the view, and so does its status
    Given a file "diagram-index.yaml" containing:
      """
      diagrams:
        - id: diag-1
          viewpoint: CapabilityMap
          title: Capability map, board edition
          status: draft
      """
    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json --diagram-index diagram-index.yaml"
    Then the run succeeds
    And "leanix/acme/view/diag-1" links to "lmmvp:CapabilityMap" via "arch:viewConformsToViewpoint"
    And "leanix/acme/view/diag-1" has "skos:prefLabel" "Capability map, board edition"
    And "leanix/acme/view/diag-1" has "adms:status" "http://purl.org/adms/status/UnderDevelopment"

  Scenario: A viewpoint the published catalogue does not declare is refused, not minted
    Same rule as every other term here: `lmmvp:` is a published namespace this converter reads and does
    not own, so an undeclared term in it is one a reader cannot dereference.

    Given a file "diagram-index.yaml" containing:
      """
      diagrams:
        - id: diag-1
          viewpoint: PaymentsFlow
      """
    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json --diagram-index diagram-index.yaml"
    Then the run succeeds
    And the output mentions "'PaymentsFlow' is not a viewpoint the published LeanIX catalogue declares"
    And nothing in the graph has "arch:viewConformsToViewpoint"

  Scenario: A full IRI is used as written, so a team can name its own viewpoint
    Given a file "diagram-index.yaml" containing:
      """
      diagrams:
        - id: diag-1
          viewpoint: https://example.org/viewpoints#PaymentsFlow
      """
    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json --diagram-index diagram-index.yaml"
    Then the run succeeds
    And "leanix/acme/view/diag-1" links to "https://example.org/viewpoints#PaymentsFlow" via "arch:viewConformsToViewpoint"

  Scenario: A misspelled status fails the run rather than publishing a draft
    The rule every other index already follows: reading an unknown value as the default is how a typo
    in `status:` publishes work in progress.

    Given a file "diagram-index.yaml" containing:
      """
      diagrams:
        - id: diag-1
          status: publsh
      """
    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json --diagram-index diagram-index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Unknown status 'publsh'"
    And nothing is written

  # ── Gaps between the two exports ──────────────────────────────────────────

  Scenario: A diagram showing a fact sheet outside the pulled scope still gets a node, and says so
    A diagram can show a type the inventory pull did not include. The node is emitted against the IRI
    that fact sheet *would* have — the id is stable, so widening the pull joins the two sides without
    any published address moving — and it is reported, because until then the view has a member nothing
    describes.

    Given a file "wider.json" containing:
      """
      {
        "leanixDiagramExport": "v1",
        "diagrams": [
          { "id": "diag-3", "name": "With an outsider", "factSheetIds": ["app-1", "org-9"] }
        ]
      }
      """
    When I convert "factsheets.json" with "--model-id acme --diagrams-export wider.json"
    Then the run succeeds
    And the output mentions "not in the inventory export"
    And "leanix/acme/view/diag-3#node-org-9" links to "leanix/acme/element/org-9" via "archvis:archElement"
    And "leanix/acme/element/org-9" is not an "arch:Element"

  Scenario: An index entry for a diagram somebody deleted is reported, not conjured into a view
    Given a file "stale.yaml" containing:
      """
      diagrams:
        - id: diag-gone
          viewpoint: CapabilityMap
      """
    When I convert "factsheets.json" with "--model-id acme --diagrams-export diagrams.json --diagram-index stale.yaml"
    Then the run succeeds
    And the output mentions "the diagram index annotates 1 diagram(s) the export does not contain"
    And there are exactly 2 views

  Scenario: A diagram export from a newer format is refused rather than misread
    Given a file "future.json" containing:
      """
      { "leanixDiagramExport": "v2", "diagrams": [] }
      """
    When I convert "factsheets.json" with "--model-id acme --diagrams-export future.json"
    Then the run fails with exit code 2
    And the output mentions "declares diagram export format 'v2'"
    And nothing is written
