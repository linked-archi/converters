@extensions
Feature: A statement can be about the diagram, not only about something drawn in it

  Extension data attaches to an element by name: `'!la-link OrderService …` needs an
  `OrderService` in the diagram. But some things are true of the diagram as a whole and of no
  element in it — which architecture state it depicts, which viewpoint it conforms to, which
  decision option it articulates. Those have no element to hang on.

  So the subject can also be the view or the model:

  | Route | Written by | Subject |
  |---|---|---|
  | `'!la-view-link` / `'!la-view-data` comments | whoever authors the diagram | the view |
  | `links:` / `data:` on a view entry | whoever owns the pipeline | the view |
  | `links:` / `data:` on the `model:` entry | whoever owns the pipeline | the model |

  The view directives take **no subject**, because a `.puml` file is one view and there is nothing
  else they could be about. There is deliberately no in-file route for the *model*: a model spans
  several files, so a model-wide claim written in one of them would have no evident owner. The index
  names a model exactly once, which is where those go.

  Background:
    Given a file "orders.puml" containing:
      """
      '!la-prefix arch: https://meta.linked.archi/core#
      '!la-prefix kg: https://example.org/graph/
      '!la-prefix x: https://example.org/vocab#
      '!la-view-link arch:architectureState arch:Target
      '!la-view-data x:reviewedBy Jane Doe
      @startuml
      class OrderService
      @enduml
      """

  # ── The gate ──────────────────────────────────────────────────────────────

  Scenario: Nothing is mapped unless asked for
    The same gate the element route has: `--emit-extension-data`.

    When I convert "orders.puml"
    Then the run succeeds
    And "plantuml/orders/view/orders" has no "arch:architectureState"

  # ── The in-file route ─────────────────────────────────────────────────────

  Scenario: A view directive attaches to the view, with no subject written
    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/view/orders" links to "arch:Target" via "arch:architectureState"

  Scenario: View data becomes a literal on the view
    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/view/orders" has the literal "Jane Doe" for "vocab:reviewedBy"

  Scenario: The statement lands on the view and not on any element
    The point of the route: there is no element this could have been about.

    When I convert "orders.puml" with "--emit-extension-data"
    Then the run succeeds
    And "plantuml/orders/element/OrderService" has no "arch:architectureState"

  Scenario: Backward gives the inverse triple, for a predicate that points at the view
    `arch:inView` runs from a concept to the view, so articulating a decision option needs
    the statement the other way round. The same `Backward` token the element route uses.

    Given a file "option-b.puml" containing:
      """
      '!la-prefix arch: https://meta.linked.archi/core#
      '!la-prefix kg: https://example.org/graph/
      '!la-view-link arch:inView kg:ReadReplicas Backward
      @startuml
      class ReadReplica1
      @enduml
      """
    When I convert "option-b.puml" with "--emit-extension-data"
    Then the run succeeds
    And "kg:ReadReplicas" links to "plantuml/option-b/view/option-b" via "arch:inView"

  Scenario: A malformed view directive is reported with the subjectless shape
    Given a file "broken.puml" containing:
      """
      '!la-prefix arch: https://meta.linked.archi/core#
      '!la-view-link arch:architectureState
      @startuml
      class A
      @enduml
      """
    When I convert "broken.puml" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "no subject"

  Scenario: A misspelled view directive is not silently ignored
    Given a file "typo.puml" containing:
      """
      '!la-prefix arch: https://meta.linked.archi/core#
      '!la-veiw-link arch:architectureState arch:Target
      @startuml
      class A
      @enduml
      """
    When I convert "typo.puml" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "unknown directive '!la-veiw-link'"

  # ── The index route ───────────────────────────────────────────────────────

  Scenario: links on a view entry attach to that view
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
        x: https://example.org/vocab#
      model:
        id: order-domain
      views:
        - id: target-payments
          file: plain.puml
          links:
            arch:architectureState: arch:Target
          data:
            x:reviewedBy: Jane Doe
      """
    When I convert "plain.puml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "plantuml/order-domain/view/target-payments" links to "arch:Target" via "arch:architectureState"
    And "plantuml/order-domain/view/target-payments" has the literal "Jane Doe" for "vocab:reviewedBy"

  Scenario: links on the model entry attach to the model, not to its views
    A model-wide claim is written once. Attaching it to every view would say something about each
    diagram that the author said about the whole model.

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
      model:
        id: order-domain
        links:
          arch:architectureState: arch:Baseline
      views:
        - id: one
          file: plain.puml
      """
    When I convert "plain.puml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "plantuml/order-domain/model" links to "arch:Baseline" via "arch:architectureState"
    And "plantuml/order-domain/view/one" has no "arch:architectureState"

  Scenario: The two routes are additive, like the element routes
    Neither overwrites the other: they exist because different people own them.

    Given a file "index.yaml" containing:
      """
      prefixes:
        arch: https://meta.linked.archi/core#
        x: https://example.org/vocab#
      model:
        id: order-domain
      views:
        - id: orders-view
          file: orders.puml
          data:
            x:owner: Platform Team
      """
    When I convert "orders.puml" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "plantuml/order-domain/view/orders-view" links to "arch:Target" via "arch:architectureState"
    And "plantuml/order-domain/view/orders-view" has the literal "Platform Team" for "vocab:owner"
    And "plantuml/order-domain/view/orders-view" has the literal "Jane Doe" for "vocab:reviewedBy"
