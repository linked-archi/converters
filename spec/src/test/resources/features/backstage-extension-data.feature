@extensions
Feature: A Backstage catalog can be annotated from the diagram index

  A Backstage catalog file is another product's schema. BPMN has `extensionElements` and PlantUML has
  comments no renderer touches, but a `.yaml` owned by Backstage has neither — and adding a key to it
  would be a claim on a format this converter only reads. So the index is the whole route here.

  It is the same index route every other converter has: `elements:` for a statement about an entity,
  `links:` and `data:` on the entry for a statement about the model. Same prefixes, same
  scalar-or-list-or-map values, same `direction` tokens, same `--emit-extension-data` gate.

  There is no `arch:View` — a catalog is not a diagram — so a view-level statement lands on the
  model, the same collapse the flat index schema makes for every entry-level field.

  Background:
    Given a file "catalog.yaml" containing:
      """
      apiVersion: backstage.io/v1alpha1
      kind: Component
      metadata:
        name: order-service
        namespace: default
        title: Order Service
        description: Handles the order lifecycle
      spec:
        type: service
        lifecycle: production
        owner: group:default/commerce
      ---
      apiVersion: backstage.io/v1alpha1
      kind: Component
      metadata:
        name: payment-service
        namespace: default
        title: Payment Service
      spec:
        type: service
        lifecycle: production
      """
    And a file "index.yaml" containing:
      """
      prefixes:
        am: https://meta.linked.archi/archimate3/onto#
        arch: https://meta.linked.archi/core#
        kg: https://example.org/graph/
        x: https://example.org/vocab#
      diagrams:
        - id: catalog
          file: catalog.yaml
          links:
            arch:architectureState: arch:Baseline
          data:
            x:reviewedBy: Jane Doe
          elements:
            order-service:
              links:
                am:realizes: kg:CAP-OrderManagement
              data:
                x:costCentre: CC-4711
      """

  # ── The gate ──────────────────────────────────────────────────────────────

  Scenario: Nothing is mapped unless asked for
    The flag exists so this converter behaves like the others, rather than being the one where index
    annotations apply unasked.

    When I convert "catalog.yaml" with the index "index.yaml"
    Then the run succeeds
    And no IRI in the graph contains "example.org/graph/"
    And nothing in the graph has "vocab:costCentre"

  # ── Statements about an entity ────────────────────────────────────────────

  Scenario: An entity named by its bare name gets the link
    When I convert "catalog.yaml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "backstage/catalog/element/component/default/order-service" links to "kg:CAP-OrderManagement" via "am:realizes"

  Scenario: Data becomes a literal in the namespace the index declared
    When I convert "catalog.yaml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "backstage/catalog/element/component/default/order-service" has the literal "CC-4711" for "vocab:costCentre"
    And no node in the graph is a blank node

  Scenario Outline: An entity resolves by any of the names it is known under
    A Backstage entity has several usable names and an author reaches for whichever they have in
    front of them: the bare name, the entity ref, or the id the converter minted.

    Given a file "refs.yaml" containing:
      """
      prefixes:
        am: https://meta.linked.archi/archimate3/onto#
        kg: https://example.org/graph/
      diagrams:
        - id: catalog
          file: catalog.yaml
          elements:
            "<name>":
              links:
                am:realizes: kg:CAP-OrderManagement
      """
    When I convert "catalog.yaml" with the index "refs.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "backstage/catalog/element/component/default/order-service" links to "kg:CAP-OrderManagement" via "am:realizes"

    Examples:
      | name                             |
      | order-service                    |
      | Component:default/order-service   |
      | component:default/order-service   |
      | component/default/order-service   |

  Scenario: An entity the catalog does not hold is reported, not silently dropped
    The failure mode of every route that refers to an element rather than containing it: a rename
    leaves the reference behind.

    Given a file "missing.yaml" containing:
      """
      prefixes:
        am: https://meta.linked.archi/archimate3/onto#
        kg: https://example.org/graph/
      diagrams:
        - id: catalog
          file: catalog.yaml
          elements:
            nowhere-service:
              links:
                am:realizes: kg:CAP-OrderManagement
      """
    When I convert "catalog.yaml" with the index "missing.yaml" and "--emit-extension-data"
    Then the run succeeds
    And the output mentions "no element 'nowhere-service' in this model"

  # ── Statements about the model ────────────────────────────────────────────

  Scenario: links and data on the entry describe the model
    When I convert "catalog.yaml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "backstage/catalog/model" links to "arch:Baseline" via "arch:architectureState"
    And "backstage/catalog/model" has the literal "Jane Doe" for "vocab:reviewedBy"

  Scenario: A statement about the model does not land on its entities
    When I convert "catalog.yaml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "backstage/catalog/element/component/default/order-service" has no "vocab:reviewedBy"

  # ── Shared behaviour ──────────────────────────────────────────────────────

  Scenario: An undeclared prefix is reported rather than emitted as a link
    Given a file "undeclared.yaml" containing:
      """
      diagrams:
        - id: catalog
          file: catalog.yaml
          elements:
            order-service:
              links:
                nowhere:realizes: nowhere:CAP-1
      """
    When I convert "catalog.yaml" with the index "undeclared.yaml" and "--emit-extension-data"
    Then the run succeeds
    And the output mentions "nowhere"
    And "backstage/catalog/element/component/default/order-service" has no IRI-valued "vocab:realizes"

  Scenario: direction Backward writes the inverse triple
    Given a file "backward.yaml" containing:
      """
      prefixes:
        am: https://meta.linked.archi/archimate3/onto#
        lx: https://leanix.example.com/factsheet/
      diagrams:
        - id: catalog
          file: catalog.yaml
          elements:
            order-service:
              links:
                am:serves:
                  target: lx:APP-order-api
                  direction: Backward
      """
    When I convert "catalog.yaml" with the index "backward.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "lx:APP-order-api" links to "backstage/catalog/element/component/default/order-service" via "am:serves"
    And "backstage/catalog/element/component/default/order-service" does not link to "lx:APP-order-api" via "am:serves"
