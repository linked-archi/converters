@extensions
Feature: PlantUML extension data has two routes, because two people own it

  PlantUML has no extension point of its own — nothing like BPMN's `extensionElements` — so there is
  nowhere in the language to hang a statement about an element. Two routes fill the gap, and they
  exist because the work is usually split:

  | Route | Written by | Lives in |
  |---|---|---|
  | `'!la-link` / `'!la-data` comments | whoever authors the diagram | the `.puml` file |
  | `elements:` in the diagram index | whoever owns the pipeline | `diagram-index.yaml` |

  They are **additive**, not alternatives: a platform team's index entry and an author's comment on
  the same element are both wanted, and neither overwrites the other. Only a prefix declared in both
  places has to be resolved one way, and the file wins there — it is the more specific statement,
  and the author editing it can see it.

  Everything else behaves as it does for BPMN: the same CURIE precedence, the same `direction`
  tokens, the same refusal to invent an IRI from a prefix nobody declared.

  Background:
    Given a file "orders.puml" containing:
      """
      '!la-prefix am: https://meta.linked.archi/archimate3/onto#
      '!la-prefix arch: https://meta.linked.archi/core#
      '!la-prefix owl: http://www.w3.org/2002/07/owl#
      '!la-prefix kg: https://example.org/graph/
      '!la-prefix archi: https://example.org/archimate/
      '!la-prefix lx: https://leanix.example.com/factsheet/
      '!la-prefix x: https://example.org/vocab#
      @startuml
      class OrderService
      '!la-link OrderService am:realizes kg:CAP-OrderManagement
      '!la-link OrderService owl:sameAs archi:id-abc123-OrderService
      '!la-data OrderService x:costCentre CC-4711

      class "Payment Gateway" as PayGw
      '!la-link PayGw am:serves lx:APP-payments Backward
      '!la-link "Payment Gateway" arch:refines kg:CAP-Payments

      OrderService --> PayGw
      @enduml
      """

  # ── The gate ──────────────────────────────────────────────────────────────

  Scenario: Nothing is mapped unless asked for
    When I convert "orders.puml"
    Then the run succeeds
    And no IRI in the graph contains "example.org/graph/"
    And no IRI in the graph contains "example.org/vocab#"

  # ── The in-file comment route ─────────────────────────────────────────────

  Scenario: A comment declares a link, with prefixes from the same file
    Nothing is configured on the command line: the file declares its own prefixes, next to the
    statements that use them.

    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/element/OrderService" links to "kg:CAP-OrderManagement" via "am:realizes"

  Scenario: Identity is an ordinary predicate here too
    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/element/OrderService" links to "archi:id-abc123-OrderService" via "owl:sameAs"

  Scenario: Data becomes a literal in the namespace the file declared
    A cost centre has no term in any published architecture ontology, which is what '!la-data is for.

    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/element/OrderService" has the literal "CC-4711" for "vocab:costCentre"

  Scenario: direction Backward writes only the inverse triple
    `am:serves` runs from the application, so a component naming the application that serves it
    needs the inverse triple rather than a newly invented inverse term.

    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "lx:APP-payments" links to "plantuml/orders/element/PayGw" via "am:serves"
    But "plantuml/orders/element/PayGw" does not link to "lx:APP-payments" via "am:serves"

  # ── Naming an element ─────────────────────────────────────────────────────

  Scenario: An element can be named by its source identifier or its display name
    PlantUML gives an element up to three names — the display name, the source identifier, and the
    slug the converter mints from the display name. The minted one is the least likely for an author
    to write, so all three resolve.

    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "lx:APP-payments" links to "plantuml/orders/element/PayGw" via "am:serves"
    And "plantuml/orders/element/PayGw" links to "kg:CAP-Payments" via "arch:refines"

  Scenario: An annotation naming no element is reported with the name it used
    The failure mode of any route that refers to an element instead of containing it, so it is
    reported rather than dropped.

    Given a file "orphan.puml" containing:
      """
      '!la-prefix am: https://meta.linked.archi/archimate3/onto#
      '!la-prefix kg: https://example.org/graph/
      @startuml
      class OrderService
      '!la-link Nowhere am:realizes kg:CAP-Missing
      @enduml
      """
    When I convert "orphan.puml" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "no element 'Nowhere'"
    And the output mentions "orphan.puml:5"

  Scenario: A misspelled directive is reported rather than silently ignored
    Given a file "typo.puml" containing:
      """
      @startuml
      class OrderService
      '!la-lnik OrderService am:realizes kg:CAP-1
      @enduml
      """
    When I convert "typo.puml" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "unknown directive '!la-lnik'"

  # ── The index route ───────────────────────────────────────────────────────

  Scenario: The index annotates elements without touching the source file
    For a team that owns the pipeline rather than the diagrams. The `.puml` here carries no
    annotations at all.

    Given a file "plain.puml" containing:
      """
      @startuml
      class OrderService
      class Ledger
      OrderService --> Ledger
      @enduml
      """
    And a file "index.yaml" containing:
      """
      prefixes:
        am: https://meta.linked.archi/archimate3/onto#
        kg: https://example.org/graph/
        x: https://example.org/vocab#
      model:
        id: orders
      views:
        - id: order-flow
          file: plain.puml
          status: publish
          elements:
            OrderService:
              links:
                am:realizes: kg:CAP-OrderManagement
              data:
                x:costCentre: CC-4711
            Ledger:
              links:
                am:realizes: kg:CAP-Accounting
      """
    When I convert "plain.puml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/element/OrderService" links to "kg:CAP-OrderManagement" via "am:realizes"
    And "plantuml/orders/element/OrderService" has the literal "CC-4711" for "vocab:costCentre"
    And "plantuml/orders/element/Ledger" links to "kg:CAP-Accounting" via "am:realizes"

  Scenario: An index link can declare a direction
    Given a file "plain.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      prefixes:
        am: https://meta.linked.archi/archimate3/onto#
        lx: https://leanix.example.com/factsheet/
      model:
        id: orders
      views:
        - id: order-flow
          file: plain.puml
          elements:
            OrderService:
              links:
                am:serves:
                  target: lx:APP-orders
                  direction: Backward
      """
    When I convert "plain.puml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "lx:APP-orders" links to "plantuml/orders/element/OrderService" via "am:serves"

  Scenario: One predicate can point at several things
    A YAML map cannot repeat a key, so a list is how an author says "and also".

    Given a file "plain.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      prefixes:
        arch: https://meta.linked.archi/core#
        kg: https://example.org/graph/
      model:
        id: orders
      views:
        - id: order-flow
          file: plain.puml
          elements:
            OrderService:
              links:
                arch:partOf:
                  - kg:CAP-Commerce
                  - kg:CAP-Fulfilment
      """
    When I convert "plain.puml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/element/OrderService" links to "kg:CAP-Commerce" via "arch:partOf"
    And "plantuml/orders/element/OrderService" links to "kg:CAP-Fulfilment" via "arch:partOf"

  # ── Both at once ──────────────────────────────────────────────────────────

  Scenario: Both routes apply, and the file wins on a shared prefix
    The index statement and the in-file statement both reach the graph. Where both declare `kg:`,
    the file's declaration is used — it is the more specific one, and its author can see it.

    And a file "index.yaml" containing:
      """
      prefixes:
        arch: https://meta.linked.archi/core#
        kg: https://elsewhere.example.org/
      model:
        id: orders
      views:
        - id: order-flow
          file: orders.puml
          elements:
            OrderService:
              links:
                arch:partOf: kg:CAP-Commerce
      """
    When I convert "orders.puml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/element/OrderService" links to "kg:CAP-OrderManagement" via "am:realizes"
    And "plantuml/orders/element/OrderService" links to "kg:CAP-Commerce" via "arch:partOf"
    And no IRI in the graph contains "elsewhere.example.org"
